package com.claudevision.app

import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.media.ExifInterface
import android.os.SystemClock
import android.util.Log
import com.meta.wearable.dat.camera.Camera
import com.meta.wearable.dat.camera.addCamera
import com.meta.wearable.dat.camera.types.PhotoData
import com.meta.wearable.dat.camera.types.StreamConfiguration
import com.meta.wearable.dat.camera.types.StreamState
import com.meta.wearable.dat.camera.types.VideoFrame
import com.meta.wearable.dat.camera.types.VideoQuality
import com.meta.wearable.dat.core.Wearables
import com.meta.wearable.dat.core.selectors.AutoDeviceSelector
import com.meta.wearable.dat.core.session.DeviceSession
import com.meta.wearable.dat.core.session.DeviceSessionState
import com.meta.wearable.dat.core.types.DeviceSessionError
import com.meta.wearable.dat.core.types.Permission
import com.meta.wearable.dat.core.types.PermissionError
import com.meta.wearable.dat.core.types.PermissionStatus
import com.meta.wearable.dat.core.types.RegistrationState
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import kotlin.math.max
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Where the glasses are on the way to being usable, and what the person has to do next. */
sealed interface GlassesStatus {
    data object Off : GlassesStatus

    /** The app isn't connected in the Meta AI app yet. */
    data object NeedsMetaAi : GlassesStatus

    /** Meta AI has to allow this app to use the glasses' camera. */
    data object NeedsCamera : GlassesStatus

    /** Meta's software on the glasses is too old for this app; Meta AI updates it. */
    data object NeedsUpdate : GlassesStatus
    data object Connecting : GlassesStatus
    data object Ready : GlassesStatus

    /** Paused on the glasses, for example by a tap on the touchpad or by taking them off. */
    data object Paused : GlassesStatus
    data class Problem(val message: String) : GlassesStatus
}

/**
 * The camera of Ray-Ban Meta glasses, through Meta's Wearables Device Access Toolkit
 * (RayBanManager.swift on iOS). A photo can only be taken while the camera streams, so a small,
 * slow stream runs while the glasses are in use, and each question takes one full photo.
 * Use from the main thread only.
 */
class GlassesCamera(private val context: Context, private val scope: CoroutineScope) {
    var onStatus: ((GlassesStatus) -> Unit)? = null

    /** What the glasses see now, for the screen; null once they stop. Called on the main thread. */
    var onFrame: ((Bitmap?) -> Unit)? = null

    var status: GlassesStatus = GlassesStatus.Off
        private set(value) {
            if (field == value) return
            field = value
            onStatus?.invoke(value)
        }

    private var initialized = false
    private var registration: Job? = null
    private var search: Job? = null
    private var findUntil = 0L
    private var session: DeviceSession? = null
    private var camera: Camera? = null
    private val sessionJobs = mutableListOf<Job>()

    /** Follows the setup from wherever it is. Needs the BLUETOOTH_CONNECT permission on Android 12+. */
    fun start() {
        if (registration != null) return
        if (!initialized) {
            val error = Wearables.initialize(context.applicationContext).errorOrNull()
            if (error != null) {
                status = GlassesStatus.Problem(error.description)
                return
            }
            initialized = true
        }
        status = GlassesStatus.Connecting
        findUntil = SystemClock.elapsedRealtime() + FIND_TIMEOUT_MS
        registration = scope.launch {
            Wearables.registrationState.collect { state ->
                when (state) {
                    RegistrationState.REGISTERED -> if (session == null) connect()
                    RegistrationState.REGISTERING -> status = GlassesStatus.Connecting
                    else -> {
                        search?.cancel()
                        closeSession()
                        status = GlassesStatus.NeedsMetaAi
                    }
                }
            }
        }
    }

    fun stop() {
        registration?.cancel()
        registration = null
        search?.cancel()
        closeSession()
        status = GlassesStatus.Off
    }

    /** Starts over after a problem. */
    fun retry() {
        stop()
        start()
    }

    /** Opens the Meta AI app, where the person connects this app to their glasses. */
    fun register(activity: Activity) {
        if (initialized) Wearables.startRegistration(activity)
    }

    /** Opens the page in Meta AI that updates Meta's software on the glasses. */
    fun update(activity: Activity) {
        if (!initialized) return
        val error = Wearables.openDATGlassesAppUpdate(activity).errorOrNull()
        if (error != null) {
            Log.w(TAG, "Couldn't open the glasses' update: $error")
            status = GlassesStatus.Problem("Meta AI didn't open its update page. Update Meta AI, then tap Reconnect.")
        }
    }

    /** Takes a photo and returns it as an upright JPEG, or null if the glasses didn't give one in time. */
    suspend fun takePhoto(jpegQuality: Int): ByteArray? {
        val stream = camera?.stream ?: return null
        if (status != GlassesStatus.Ready) return null
        val photo = withTimeoutOrNull(PHOTO_TIMEOUT_MS) {
            stream.capturePhoto().fold(
                onSuccess = { it },
                onFailure = { error, _ ->
                    Log.w(TAG, "The glasses gave no photo: ${error.description}")
                    null
                },
            )
        } ?: return null
        return withContext(Dispatchers.Default) {
            try {
                encode(photo, jpegQuality)
            } catch (e: Exception) {
                Log.w(TAG, "Couldn't read the glasses' photo", e)
                null
            }
        }
    }

    private suspend fun connect() {
        val permission = Wearables.checkPermissionStatus(Permission.CAMERA)
        val problem = permission.errorOrNull()
        if (problem != null) {
            Log.w(TAG, "Couldn't ask about the camera: $problem")
            when (problem) {
                PermissionError.NO_DEVICE,
                PermissionError.NO_DEVICE_WITH_CONNECTION,
                PermissionError.CONNECTION_ERROR,
                PermissionError.REQUEST_TIMEOUT -> notFound()
                else -> status = GlassesStatus.Problem(problem.description)
            }
            return
        }
        if (permission.getOrNull() != PermissionStatus.Granted) {
            status = GlassesStatus.NeedsCamera
            return
        }
        status = GlassesStatus.Connecting
        Wearables.createSession(AutoDeviceSelector()).fold(
            onSuccess = { created ->
                session = created
                follow(created)
                created.start()
            },
            onFailure = { error, _ -> ended(error) },
        )
    }

    /**
     * Right after the app opens, Meta's toolkit hasn't found the glasses yet and says they are
     * off, so that answer only counts once [findUntil] has passed.
     */
    private fun notFound() {
        if (SystemClock.elapsedRealtime() >= findUntil) {
            status = GlassesStatus.Problem(NOT_FOUND)
            return
        }
        status = GlassesStatus.Connecting
        search?.cancel()
        search = scope.launch {
            delay(FIND_RETRY_MS)
            if (session == null) connect()
        }
    }

    private fun ended(error: DeviceSessionError?) {
        Log.w(TAG, "No session with the glasses: $error")
        when (error) {
            null -> status = GlassesStatus.Problem("The glasses disconnected. Put them on, then tap Reconnect.")
            DeviceSessionError.NO_ELIGIBLE_DEVICE, DeviceSessionError.DEVICE_DISCONNECTED -> notFound()
            else -> status = explain(error)
        }
    }

    private fun explain(error: DeviceSessionError): GlassesStatus =
        if (error == DeviceSessionError.DAT_APP_ON_THE_GLASSES_UPDATE_REQUIRED) GlassesStatus.NeedsUpdate
        else GlassesStatus.Problem(error.description)

    private fun follow(current: DeviceSession) {
        // Subscribed before start(), so no first state or error is missed.
        sessionJobs += scope.launch {
            var problem: DeviceSessionError? = null
            launch { current.errors.collect { problem = it } }
            current.state.collect { state ->
                when (state) {
                    DeviceSessionState.STARTED -> if (camera == null) startCamera(current)
                    DeviceSessionState.PAUSED -> status = GlassesStatus.Paused
                    DeviceSessionState.STOPPED -> {
                        closeSession()
                        ended(problem)
                    }
                    else -> Unit
                }
            }
        }
    }

    private fun startCamera(current: DeviceSession) {
        // The stream is for aiming, so small and slow is enough and spares the glasses' battery;
        // the photo has its own, higher resolution.
        val setup = StreamConfiguration(videoQuality = VideoQuality.LOW, frameRate = 7)
        current.addCamera(setup).fold(
            onSuccess = { added ->
                camera = added
                val stream = added.stream
                sessionJobs += scope.launch {
                    stream.videoStream
                        .mapNotNull { picture(it) }
                        .flowOn(Dispatchers.Default)
                        .conflate()
                        .collect { onFrame?.invoke(it) }
                }
                sessionJobs += scope.launch {
                    stream.errorStream.collect { Log.w(TAG, "Glasses stream: ${it.description}") }
                }
                sessionJobs += scope.launch {
                    stream.state.collect { state ->
                        when (state) {
                            StreamState.STREAMING -> status = GlassesStatus.Ready
                            StreamState.PAUSED -> status = GlassesStatus.Paused
                            StreamState.CLOSED -> status = GlassesStatus.Problem("The glasses' camera stopped. Tap Reconnect.")
                            else -> Unit
                        }
                    }
                }
                val error = stream.start().errorOrNull()
                if (error != null) status = GlassesStatus.Problem(error.description)
            },
            onFailure = { error, _ -> status = GlassesStatus.Problem(error.description) },
        )
    }

    private fun closeSession() {
        sessionJobs.forEach { it.cancel() }
        sessionJobs.clear()
        onFrame?.invoke(null)
        camera?.stop()
        camera = null
        session?.stop()
        session = null
    }

    private fun picture(frame: VideoFrame): Bitmap? {
        if (frame.isCompressed || frame.isCodecConfig) return null
        val yuv = ByteArray(frame.buffer.remaining()).also { frame.buffer.duplicate().get(it) }
        val pixels = i420ToArgb(yuv, frame.width, frame.height) ?: return null
        return Bitmap.createBitmap(pixels, frame.width, frame.height, Bitmap.Config.ARGB_8888)
    }

    private fun encode(photo: PhotoData, quality: Int): ByteArray? {
        val bitmap = when (photo) {
            is PhotoData.Bitmap -> shrink(photo.bitmap)
            is PhotoData.HEIC -> decode(photo.data)
        }
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)
        return out.toByteArray()
    }

    /**
     * The glasses store the picture sideways with an EXIF note saying how to turn it.
     * ImageDecoder ignores that note in a HEIC, so it is applied here; without it Claude can't
     * read text.
     */
    private fun decode(heic: ByteBuffer): Bitmap {
        val bytes = ByteArray(heic.remaining()).also { heic.duplicate().get(it) }
        val note = ExifInterface(ByteArrayInputStream(bytes))
            .getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        val picture = decodeAsStored(ByteBuffer.wrap(bytes))
        val turn = degrees(note)
        Log.i(TAG, "Photo ${picture.width}x${picture.height}, turned by $turn")
        if (turn == 0) return picture
        val matrix = Matrix().apply { postRotate(turn.toFloat()) }
        return Bitmap.createBitmap(picture, 0, 0, picture.width, picture.height, matrix, true)
    }

    private fun decodeAsStored(heic: ByteBuffer): Bitmap =
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(heic)) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val (width, height) = fit(info.size.width, info.size.height)
            decoder.setTargetSize(width, height)
        }

    private fun shrink(bitmap: Bitmap): Bitmap {
        val (width, height) = fit(bitmap.width, bitmap.height)
        return if (width == bitmap.width) bitmap else Bitmap.createScaledBitmap(bitmap, width, height, true)
    }

    companion object {
        private const val TAG = "GlassesCamera"
        private const val PHOTO_TIMEOUT_MS = 6_000L
        private const val FIND_TIMEOUT_MS = 20_000L
        private const val FIND_RETRY_MS = 2_000L
        private const val NOT_FOUND =
            "Can't find the glasses. Put them on, then tap Reconnect. If that doesn't help, turn the phone's Bluetooth off and on."

        /** Claude scales larger pictures down to about this, so sending more only costs time. */
        const val MAX_EDGE = 1568

        /** Raw video (I420: brightness, then two quarter-size color planes) as pixels, or null if it is cut short. */
        fun i420ToArgb(yuv: ByteArray, width: Int, height: Int): IntArray? {
            val half = (width + 1) / 2
            val uAt = width * height
            val vAt = uAt + half * ((height + 1) / 2)
            if (yuv.size < vAt + half * ((height + 1) / 2)) return null
            val out = IntArray(width * height)
            for (y in 0 until height) for (x in 0 until width) {
                val color = (y / 2) * half + x / 2
                val light = 298 * ((yuv[y * width + x].toInt() and 0xff) - 16) + 128
                val u = (yuv[uAt + color].toInt() and 0xff) - 128
                val v = (yuv[vAt + color].toInt() and 0xff) - 128
                val r = ((light + 409 * v) shr 8).coerceIn(0, 255)
                val g = ((light - 100 * u - 208 * v) shr 8).coerceIn(0, 255)
                val b = ((light + 516 * u) shr 8).coerceIn(0, 255)
                out[y * width + x] = (0xff shl 24) or (r shl 16) or (g shl 8) or b
            }
            return out
        }

        /** How far to turn a picture clockwise for its EXIF orientation. */
        fun degrees(orientation: Int): Int = when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90
            ExifInterface.ORIENTATION_ROTATE_180 -> 180
            ExifInterface.ORIENTATION_ROTATE_270 -> 270
            else -> 0
        }

        /** The size that keeps the shape with the long edge at most [MAX_EDGE]. */
        fun fit(width: Int, height: Int): Pair<Int, Int> {
            val edge = max(width, height)
            if (edge <= MAX_EDGE) return width to height
            return max(1, width * MAX_EDGE / edge) to max(1, height * MAX_EDGE / edge)
        }
    }
}
