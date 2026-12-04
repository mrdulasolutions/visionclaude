package com.claudevision.app

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.io.IOException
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
    var lensFacing by mutableStateOf(CameraSelector.LENS_FACING_BACK)
        private set

    val modes = ModeManager(app)
    val camera = CameraController(app)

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

    val speechAvailable: Boolean get() = speech.isAvailable()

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
                    if (isProcessing) isProcessing = false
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
        channel.connect(config)
    }

    fun disconnect() {
        channel.disconnect()
        speech.stop()
        voice.stop()
        isConnected = false
        reconnecting = false
        isProcessing = false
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
        if (!isConnected && state == SessionState.Disconnected && config.webSocketUrl() != null) connect()
    }

    fun onAppStopped() {
        // Android doesn't let a backgrounded app keep the microphone without a foreground service.
        if (speech.isListening) speech.stop()
    }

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
        isProcessing = false
        state = idleState()
    }

    // Messages

    fun sendText(text: String) = handleUserMessage(text, fromScanner = false)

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

    private fun handleUserMessage(raw: String, fromScanner: Boolean) {
        val text = raw.trim()
        if (text.isEmpty()) return
        if (isProcessing) {
            if (!fromScanner) errorMessage = "Still waiting for Claude. Tap the round button to stop waiting."
            return
        }
        if (!isConnected) {
            errorMessage = "Not connected to the Mac. Tap the round button to connect."
            if (state == SessionState.Listening) state = idleState()
            return
        }
        transcript += TranscriptMessage(++nextKey, fromUser = true, text = text)
        liveTranscription = ""
        errorMessage = null
        isProcessing = true
        state = SessionState.Thinking

        val mode = modes.activeMode
        // The mode prompts are English; without this Claude tends to answer Russian speech in English.
        val fullText = "[Mode: ${mode.name}] ${mode.systemPrompt} $REPLY_LANGUAGE\n\nUser: $text"
        val image = camera.latestJpeg
        val target = config
        if (image != null && image.size > UPLOAD_THRESHOLD_BYTES) {
            // Large frames go as multipart, like the iOS app, to avoid base64 over the socket.
            viewModelScope.launch {
                val upload = withContext(Dispatchers.IO) {
                    runCatching { channel.upload(target, fullText, image, SOURCE) }
                }
                upload.exceptionOrNull()?.let { e ->
                    Log.w(TAG, "Upload failed, sending over the WebSocket", e)
                    if (!channel.send(fullText, image, SOURCE)) sendFailed()
                }
            }
        } else if (!channel.send(fullText, image, SOURCE)) {
            sendFailed()
        }
    }

    private fun sendFailed() {
        isProcessing = false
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
        isProcessing = false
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
        // As on iOS, the conversation goes on: listen again once the reply has been said.
        if (isConnected) startListening() else state = idleState()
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
    }

    companion object {
        private const val TAG = "SessionViewModel"

        /** What the channel sees as the message's source (the iOS app sends "iphone"). */
        const val SOURCE = "android"
        private const val UPLOAD_THRESHOLD_BYTES = 100_000
        private const val REPLY_LANGUAGE = "Reply in the language the user speaks."
    }
}
