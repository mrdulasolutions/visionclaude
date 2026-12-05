package com.claudevision.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.os.SystemClock
import android.util.Log
import android.util.Size
import androidx.camera.core.CameraSelector
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors

data class DetectedCode(val type: String, val value: String, val timestamp: Long)

sealed interface FrameStatus {
    data object Off : FrameStatus
    data object Starting : FrameStatus
    data object On : FrameStatus
    data class Error(val message: String) : FrameStatus
}

/**
 * The phone camera (CameraManager.swift on iOS): a 1080p preview, an upright JPEG of the
 * latest frame every [frameIntervalMs] for Claude, and QR/barcode detection with ML Kit.
 */
class CameraController(private val context: Context) {
    @Volatile
    var frameIntervalMs: Long = 1000

    @Volatile
    var jpegQuality: Int = 85

    /** The latest frame as JPEG; null while the camera is off. */
    @Volatile
    var latestJpeg: ByteArray? = null
        private set

    /** Called on the main thread. */
    var onStatus: ((FrameStatus) -> Unit)? = null

    /** Called on the main thread. */
    var onCodeDetected: ((DetectedCode) -> Unit)? = null

    private val mainExecutor = ContextCompat.getMainExecutor(context)
    private val analysisExecutor = Executors.newSingleThreadExecutor()
    private val scanner = BarcodeScanning.getClient(
        BarcodeScannerOptions.Builder()
            .setBarcodeFormats(
                Barcode.FORMAT_QR_CODE,
                Barcode.FORMAT_EAN_13,
                Barcode.FORMAT_EAN_8,
                Barcode.FORMAT_UPC_A,
                Barcode.FORMAT_UPC_E,
                Barcode.FORMAT_CODE_128,
                Barcode.FORMAT_CODE_39,
                Barcode.FORMAT_PDF417,
                Barcode.FORMAT_AZTEC,
                Barcode.FORMAT_DATA_MATRIX,
            )
            .build()
    )
    private var provider: ProcessCameraProvider? = null

    // Analysis thread only.
    private var lastFrameAt = 0L
    private var lastScanAt = 0L

    // Main thread only.
    private var lastCodeValue: String? = null
    private var lastCodeSeenAt = 0L

    // Main thread only. Every bind and unbind moves it on, so a camera provider that arrives
    // after an unbind (Settings opened right away) or a newer bind doesn't start the camera.
    private var bindGeneration = 0

    fun bind(owner: LifecycleOwner, surfaceProvider: Preview.SurfaceProvider, lensFacing: Int) {
        val generation = ++bindGeneration
        onStatus?.invoke(FrameStatus.Starting)
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener({
            if (generation != bindGeneration) return@addListener
            try {
                val cameraProvider = future.get()
                provider = cameraProvider
                val selector = CameraSelector.Builder().requireLensFacing(lensFacing).build()
                if (!cameraProvider.hasCamera(selector)) {
                    val which = if (lensFacing == CameraSelector.LENS_FACING_FRONT) "front" else "back"
                    onStatus?.invoke(FrameStatus.Error("This phone has no $which camera"))
                    return@addListener
                }
                // Preview and analysis share the 16:9 shape so Claude sees what the screen shows.
                val sixteenByNine = ResolutionSelector.Builder()
                    .setAspectRatioStrategy(AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY)
                    .setResolutionStrategy(
                        ResolutionStrategy(Size(1920, 1080), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER)
                    )
                    .build()
                val preview = Preview.Builder()
                    .setResolutionSelector(sixteenByNine)
                    .build()
                    .also { it.setSurfaceProvider(surfaceProvider) }
                val analysis = ImageAnalysis.Builder()
                    .setResolutionSelector(sixteenByNine)
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()
                analysis.setAnalyzer(analysisExecutor, ::analyze)
                cameraProvider.unbindAll()
                latestJpeg = null
                cameraProvider.bindToLifecycle(owner, selector, preview, analysis)
                onStatus?.invoke(FrameStatus.On)
            } catch (e: Exception) {
                Log.e(TAG, "Camera failed to start", e)
                onStatus?.invoke(FrameStatus.Error(e.message ?: "Camera failed to start"))
            }
        }, mainExecutor)
    }

    fun unbind() {
        bindGeneration++
        provider?.unbindAll()
        latestJpeg = null
        onStatus?.invoke(FrameStatus.Off)
    }

    fun release() {
        provider?.unbindAll()
        scanner.close()
        analysisExecutor.shutdown()
    }

    @androidx.annotation.OptIn(ExperimentalGetImage::class)
    private fun analyze(image: ImageProxy) {
        val now = SystemClock.elapsedRealtime()
        val rotation = image.imageInfo.rotationDegrees
        if (now - lastFrameAt >= frameIntervalMs) {
            lastFrameAt = now
            try {
                latestJpeg = encodeJpeg(image.toBitmap(), rotation, jpegQuality)
            } catch (e: Exception) {
                Log.w(TAG, "Couldn't encode a frame", e)
            }
        }
        val mediaImage = image.image
        if (mediaImage != null && now - lastScanAt >= SCAN_INTERVAL_MS) {
            lastScanAt = now
            scanner.process(InputImage.fromMediaImage(mediaImage, rotation))
                .addOnSuccessListener(mainExecutor) { codes ->
                    codes.firstOrNull { !it.rawValue.isNullOrEmpty() }?.let(::report)
                }
                .addOnCompleteListener { image.close() }
            return
        }
        image.close()
    }

    private fun report(barcode: Barcode) {
        val value = barcode.rawValue ?: return
        val now = SystemClock.elapsedRealtime()
        val repeat = value == lastCodeValue && now - lastCodeSeenAt < CODE_DEBOUNCE_MS
        // Counting every sighting means a code held in view is reported once, not every 3 s.
        lastCodeValue = value
        lastCodeSeenAt = now
        if (!repeat) onCodeDetected?.invoke(DetectedCode(formatName(barcode.format), value, now))
    }

    private fun encodeJpeg(bitmap: Bitmap, rotation: Int, quality: Int): ByteArray {
        val upright = if (rotation == 0) bitmap else Bitmap.createBitmap(
            bitmap, 0, 0, bitmap.width, bitmap.height,
            Matrix().apply { postRotate(rotation.toFloat()) }, true,
        )
        val bytes = ByteArrayOutputStream(256 * 1024).use { out ->
            upright.compress(Bitmap.CompressFormat.JPEG, quality.coerceIn(10, 100), out)
            out.toByteArray()
        }
        if (upright !== bitmap) upright.recycle()
        bitmap.recycle()
        return bytes
    }

    private fun formatName(format: Int): String = when (format) {
        Barcode.FORMAT_QR_CODE -> "QR"
        Barcode.FORMAT_EAN_13 -> "EAN-13"
        Barcode.FORMAT_EAN_8 -> "EAN-8"
        Barcode.FORMAT_UPC_A -> "UPC-A"
        Barcode.FORMAT_UPC_E -> "UPC-E"
        Barcode.FORMAT_CODE_128 -> "Code 128"
        Barcode.FORMAT_CODE_39 -> "Code 39"
        Barcode.FORMAT_PDF417 -> "PDF417"
        Barcode.FORMAT_AZTEC -> "Aztec"
        Barcode.FORMAT_DATA_MATRIX -> "Data Matrix"
        else -> "barcode"
    }

    companion object {
        private const val TAG = "CameraController"
        private const val SCAN_INTERVAL_MS = 300L
        private const val CODE_DEBOUNCE_MS = 3000L
    }
}
