package com.claudevision.app

import android.app.Activity
import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.graphics.Bitmap
import android.util.Log
import android.widget.Toast
import androidx.camera.core.CameraSelector
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

enum class SessionState(val label: String) {
    Disconnected("Disconnected"),
    Connecting("Connecting"),
    Ready("Ready"),
    Listening("Listening"),
    Thinking("Thinking"),
    Speaking("Speaking"),
}

data class TranscriptMessage(
    val key: Long,
    val fromUser: Boolean,
    val text: String,
    /** The channel's message id, so an edit_message can replace the text. */
    val replyId: String? = null,
)

/**
 * Runs a conversation (SessionViewModel.swift): listen, send what was said with the latest
 * camera frame to the Mac, wait for Claude's reply, speak it, listen again.
 */
class SessionViewModel(app: Application) : AndroidViewModel(app) {
    var config by mutableStateOf(ClaudeConfig.load(app))
        private set
    var state by mutableStateOf(SessionState.Disconnected)
        private set
    val transcript = mutableStateListOf<TranscriptMessage>()
    var liveTranscription by mutableStateOf("")
        private set
    var isConnected by mutableStateOf(false)
        private set
    var errorMessage by mutableStateOf<String?>(null)
    var isProcessing by mutableStateOf(false)
        private set
    var frameStatus by mutableStateOf<FrameStatus>(FrameStatus.Off)
        private set
    var codeToast by mutableStateOf<DetectedCode?>(null)
        private set
    var glassesStatus by mutableStateOf<GlassesStatus>(GlassesStatus.Off)
        private set

    /** What the glasses see now, for the screen. */
    var glassesView by mutableStateOf<Bitmap?>(null)
        private set

    /** The last photo from the glasses, for the screen: what Claude was shown. */
    var glassesPhoto by mutableStateOf<ByteArray?>(null)
        private set
    var lensFacing by mutableStateOf(CameraSelector.LENS_FACING_BACK)
        private set

    val modes = ModeManager(app)
    val camera = CameraController(app)
    private val glasses = GlassesCamera(app, viewModelScope)

    private val http = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .build()
    private val channel = ChannelClient(http, ContextCompat.getMainExecutor(app))
    private val speech = SpeechController(app)
    private val voice = VoiceOutput(app, http)
    private var reconnecting = false
    private var nextKey = 0L

    /** The settings the channel connected with; Settings may have changed [config] since. */
    private var channelConfig: ClaudeConfig? = null

    /** Between the activity's ON_START and ON_STOP. */
    private var inForeground = true

    /** Ends a wait for Claude that has gone on too long. */
    private var waitTimeout: Job? = null

    /** Fetches a photo from the glasses for the message being sent. */
    private var photoJob: Job? = null

    val speechAvailable: Boolean get() = speech.isAvailable()
    val headsetConnected: Boolean get() = speech.isHeadsetConnected()

    init {
        applyCaptureSettings(config)
        channel.listener = object : ChannelClient.Listener {
            override fun onConnected() {
                isConnected = true
                reconnecting = false
                errorMessage = null
                if (state == SessionState.Disconnected || state == SessionState.Connecting) {
                    state = SessionState.Ready
                }
            }

            override fun onDisconnected(willRetry: Boolean, reason: String?) {
                isConnected = false
                reconnecting = willRetry
                if (!willRetry) {
                    // The reply to a pending question can't arrive any more.
                    if (isProcessing) endWait()
                    if (state == SessionState.Thinking) state = idleState()
                    if (reason != null) errorMessage = reason
                }
                if (state == SessionState.Ready || state == SessionState.Connecting) state = idleState()
            }

            override fun onReply(id: String?, text: String, audioUrl: String?) = handleReply(id, text, audioUrl)
        }
        speech.listener = object : SpeechController.Listener {
            override fun onPartial(text: String) {
                liveTranscription = text
            }

            override fun onUtterance(text: String) {
                liveTranscription = ""
                handleUserMessage(text, fromScanner = false)
            }

            override fun onStopped() {
                liveTranscription = ""
                if (state == SessionState.Listening) state = idleState()
            }

            override fun onError(message: String) {
                liveTranscription = ""
                errorMessage = message
                if (state == SessionState.Listening) state = idleState()
            }
        }
        camera.onStatus = { status ->
            // The camera pauses while Settings is open; keep a camera error on show through that.
            if (!(status == FrameStatus.Off && frameStatus is FrameStatus.Error)) frameStatus = status
        }
        camera.onCodeDetected = ::onCodeDetected
        glasses.onStatus = { glassesStatus = it }
        glasses.onFrame = { glassesView = it }
    }

    // Connection

    fun connect() {
        if (config.webSocketUrl() == null) {
            errorMessage = "Enter your Mac's IP address in Settings"
            return
        }
        errorMessage = null
        isConnected = false
        reconnecting = true
        if (state == SessionState.Disconnected || state == SessionState.Ready) state = SessionState.Connecting
        channelConfig = config
        channel.connect(config)
    }

    fun disconnect() {
        channel.disconnect()
        speech.stop()
        voice.stop()
        isConnected = false
        reconnecting = false
        endWait()
        liveTranscription = ""
        state = SessionState.Disconnected
    }

    fun onPermissionsChecked(cameraAllowed: Boolean, micAllowed: Boolean) {
        errorMessage = when {
            !cameraAllowed && !micAllowed -> "Camera and microphone access are off"
            !cameraAllowed -> "Camera access is off, so Claude can't see"
            !micAllowed -> "Microphone access is off. You can still type."
            else -> errorMessage
        }
        if (!isConnected && state == SessionState.Disconnected && config.webSocketUrl() != null) connect()
    }

    fun onSettingsClosed() {
        val channelUp = isConnected || reconnecting
        // Settings saves the address and token as they are typed; the open connection (and its
        // reconnects) still uses the old ones until it is made again.
        val settingsChanged = channelConfig?.webSocketUrl() != config.webSocketUrl()
        when {
            channelUp && settingsChanged -> connect()
            !channelUp && state == SessionState.Disconnected && config.webSocketUrl() != null -> connect()
        }
    }

    fun onAppStarted() {
        inForeground = true
        if (config.useGlasses && glassesAllowed) glasses.start()
    }

    fun onAppStopped() {
        inForeground = false
        // Android doesn't let a backgrounded app keep the microphone without a foreground service.
        if (speech.isListening) speech.stop()
        // Streaming in the background would drain the glasses for photos nobody can ask for.
        glasses.stop()
    }

    // Glasses

    /** Android's permission to talk to Bluetooth devices, which the glasses need. */
    private var glassesAllowed = false

    fun onBluetoothChecked(allowed: Boolean) {
        glassesAllowed = allowed
        if (!config.useGlasses) return
        if (allowed) glasses.start()
        else errorMessage = "Allow nearby devices for VisionClaude in Android's settings to use the glasses"
    }

    fun setUseGlasses(on: Boolean) {
        // The glasses are a headset too, so talking through them is the natural start.
        updateConfig(config.copy(useGlasses = on, useHeadsetMic = on || config.useHeadsetMic))
        glassesPhoto = null
        if (!on) glasses.stop()
    }

    fun connectGlasses(activity: Activity) = glasses.register(activity)

    fun updateGlasses(activity: Activity) = glasses.update(activity)

    fun retryGlasses() = glasses.retry()

    suspend fun testConnection(): String {
        val candidate = config
        if (candidate.baseUrl() == null) return "Enter the Mac's IP address first"
        return withContext(Dispatchers.IO) {
            try {
                val health = channel.health(candidate)
                if (health.mode != "channel") {
                    return@withContext "${candidate.displayAddress} answers, but it isn't the VisionClaude channel (mode: ${health.mode ?: "none"}). Start Claude Code with the channel."
                }
                val voiceNote = if (health.tts == true) "The Mac speaks with ElevenLabs." else "The Mac has no ElevenLabs key, so the phone's voice will be used."
                when (channel.checkToken(candidate)) {
                    true -> "Channel OK and token accepted. $voiceNote"
                    false -> "The channel is up but rejected the token. Copy it again from the dashboard."
                    null -> "The channel is up, but the token check gave no clear answer."
                }
            } catch (e: IOException) {
                "Can't reach ${candidate.displayAddress}: ${e.message}"
            }
        }
    }

    // Settings

    fun updateConfig(newConfig: ClaudeConfig) {
        config = newConfig
        newConfig.save(getApplication())
        applyCaptureSettings(newConfig)
    }

    private fun applyCaptureSettings(c: ClaudeConfig) {
        camera.frameIntervalMs = (c.frameIntervalSec * 1000).toLong()
        camera.jpegQuality = (c.jpegQuality * 100).roundToInt()
        speech.pauseThresholdMs = (c.pauseThresholdSec * 1000).toLong()
        speech.languageTag = c.speechLanguage
        voice.languageTag = c.speechLanguage
        speech.useHeadset = c.useHeadsetMic
    }

    fun flipCamera() {
        lensFacing = if (lensFacing == CameraSelector.LENS_FACING_BACK) CameraSelector.LENS_FACING_FRONT else CameraSelector.LENS_FACING_BACK
    }

    // Voice

    /** The big round button: stop speaking, stop waiting, listen, or connect. */
    fun onMicPressed() {
        when {
            state == SessionState.Speaking -> interruptSpeaking()
            isProcessing -> stopWaiting()
            isConnected -> toggleListening()
            else -> connect()
        }
    }

    fun toggleListening() {
        if (speech.isListening) speech.stop() else startListening()
    }

    fun startListening() {
        if (voice.isSpeaking) voice.stop()
        errorMessage = null
        speech.start()
        state = if (speech.isListening) SessionState.Listening else idleState()
    }

    fun interruptSpeaking() {
        voice.stop()
        state = idleState()
        viewModelScope.launch {
            delay(300)
            if (isConnected && state == SessionState.Ready) startListening()
        }
    }

    /** Stops waiting for a reply. If Claude answers later, the reply still shows and is spoken. */
    fun stopWaiting() {
        endWait()
        state = idleState()
    }

    private fun endWait() {
        isProcessing = false
        waitTimeout?.cancel()
        waitTimeout = null
        photoJob?.cancel()
        photoJob = null
    }

    // Messages

    /** False if the message wasn't sent (still waiting for Claude, or not connected). */
    fun sendText(text: String): Boolean = handleUserMessage(text, fromScanner = false)

    fun resetConversation() {
        transcript.clear()
        errorMessage = null
    }

    fun sendCodeToChat(code: DetectedCode) {
        codeToast = null
        sendText(scanMessage(code))
    }

    fun copyCode(code: DetectedCode) {
        val app = getApplication<Application>()
        app.getSystemService(ClipboardManager::class.java)
            .setPrimaryClip(ClipData.newPlainText(code.type, code.value))
        codeToast = null
        Toast.makeText(app, "Copied", Toast.LENGTH_SHORT).show()
    }

    fun dismissCode() {
        codeToast = null
    }

    /** True if the message went out (or is on its way). */
    private fun handleUserMessage(raw: String, fromScanner: Boolean): Boolean {
        val text = raw.trim()
        if (text.isEmpty()) return false
        if (isProcessing) {
            if (!fromScanner) errorMessage = "Still waiting for Claude. Tap the round button to stop waiting."
            return false
        }
        if (!isConnected) {
            errorMessage = "Not connected to the Mac. Tap the round button to connect."
            if (state == SessionState.Listening) state = idleState()
            return false
        }
        transcript += TranscriptMessage(++nextKey, fromUser = true, text = text)
        liveTranscription = ""
        errorMessage = null
        isProcessing = true
        state = SessionState.Thinking
        // Claude may never answer (a permission prompt nobody approves, a session that stopped).
        // Waiting keeps the screen on, so it ends on its own; a late reply still shows.
        waitTimeout?.cancel()
        waitTimeout = viewModelScope.launch {
            delay(WAIT_TIMEOUT_MS)
            if (isProcessing) {
                errorMessage = "Claude hasn't answered in ${WAIT_TIMEOUT_MS / 60_000} minutes, so the app stopped waiting. A later reply will still show."
                stopWaiting()
            }
        }

        val mode = modes.activeMode
        // The mode prompts are English; without this Claude tends to answer Russian speech in English.
        val fullText = "[Mode: ${mode.name}] ${mode.systemPrompt} $REPLY_LANGUAGE\n\nUser: $text"
        if (!config.useGlasses) {
            deliver(fullText, camera.latestJpeg, SOURCE)
            return true
        }
        photoJob = viewModelScope.launch {
            val photo = glasses.takePhoto((config.jpegQuality * 100).roundToInt())
            photoJob = null
            glassesPhoto = photo
            // Said outright, or Claude may describe something it was never shown.
            deliver(if (photo != null) fullText else "$fullText\n\n$NO_PHOTO", photo, SOURCE_GLASSES)
        }
        return true
    }

    private fun deliver(fullText: String, image: ByteArray?, source: String) {
        // The server the socket is connected to, even if Settings has a new address since.
        val target = channelConfig ?: config
        if (image != null && image.size > UPLOAD_THRESHOLD_BYTES) {
            // Large frames go as multipart, like the iOS app, to avoid base64 over the socket.
            viewModelScope.launch {
                val upload = withContext(Dispatchers.IO) {
                    runCatching { channel.upload(target, fullText, image, source) }
                }
                val e = upload.exceptionOrNull() ?: return@launch
                if (e.mayHaveReachedMac()) {
                    // Sending it again could give Claude the question twice. If it never arrived,
                    // the wait ends on its own.
                    Log.w(TAG, "Upload failed after it was sent; not sending it again", e)
                    errorMessage = "The Mac may not have received that. If Claude doesn't answer, ask again."
                } else {
                    Log.w(TAG, "Upload failed, sending over the WebSocket", e)
                    if (!channel.send(fullText, image, source)) sendFailed()
                }
            }
        } else if (!channel.send(fullText, image, source)) {
            sendFailed()
        }
    }

    /**
     * False when the upload surely didn't deliver the message: there was no connection, or the
     * channel answered with an error. A timeout or a dropped connection may come after the
     * channel has passed the message to Claude.
     */
    private fun Throwable.mayHaveReachedMac() = when (this) {
        is ChannelClient.UploadNotDeliveredException,
        is ConnectException,
        is UnknownHostException,
        is NoRouteToHostException -> false

        is IOException -> true
        else -> false
    }

    private fun sendFailed() {
        endWait()
        state = idleState()
        errorMessage = "Couldn't send that to the Mac"
    }

    private fun handleReply(id: String?, text: String, audioUrl: String?) {
        if (id != null) {
            val index = transcript.indexOfFirst { it.replyId == id }
            if (index >= 0) {
                // edit_message resends a reply under the same id: update it, don't say it again.
                transcript[index] = transcript[index].copy(text = text)
                return
            }
        }
        transcript += TranscriptMessage(++nextKey, fromUser = false, text = text, replyId = id)
        endWait()
        if (speech.isListening) speech.stop()
        state = SessionState.Speaking
        val url = audioUrl?.let { config.resolveAudioUrl(it) }
        if (url != null) {
            voice.playUrl(url, fallbackText = text, onDone = ::onSpeechDone)
        } else {
            voice.speak(text, config.elevenLabsApiKey, config.elevenLabsVoiceId, ::onSpeechDone)
        }
    }

    private fun onSpeechDone() {
        if (state != SessionState.Speaking) return
        // As on iOS, the conversation goes on: listen again once the reply has been said. Not in
        // the background, where Android doesn't give the app the microphone.
        if (isConnected && inForeground) startListening() else state = idleState()
    }

    private fun onCodeDetected(code: DetectedCode) {
        if (modes.activeMode.id == VisionMode.QR_SCANNER_ID) {
            handleUserMessage(scanMessage(code), fromScanner = true)
            return
        }
        codeToast = code
        viewModelScope.launch {
            delay(5000)
            if (codeToast?.timestamp == code.timestamp) codeToast = null
        }
    }

    private fun scanMessage(code: DetectedCode) = "I scanned a ${code.type} code: ${code.value}. What is this?"

    private fun idleState() = when {
        isConnected -> SessionState.Ready
        reconnecting -> SessionState.Connecting
        else -> SessionState.Disconnected
    }

    override fun onCleared() {
        channel.shutdown()
        speech.destroy()
        voice.release()
        camera.release()
        glasses.stop()
    }

    companion object {
        private const val TAG = "SessionViewModel"

        /** What the channel sees as the message's source (the iOS app sends "iphone"). */
        const val SOURCE = "android"

        /** The same name the iOS app uses for the glasses, which the channel already knows. */
        const val SOURCE_GLASSES = "rayban"
        private const val NO_PHOTO = "(The glasses' camera gave no photo for this message, so there is nothing to look at.)"
        private const val UPLOAD_THRESHOLD_BYTES = 100_000
        private const val WAIT_TIMEOUT_MS = 3 * 60_000L
        private const val REPLY_LANGUAGE = "Reply in the language the user speaks."
    }
}
