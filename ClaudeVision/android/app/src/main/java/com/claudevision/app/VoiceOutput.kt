package com.claudevision.app

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Speaks Claude's replies: the MP3 the Mac made with ElevenLabs, ElevenLabs called from the
 * phone, or the phone's own text-to-speech. Use from the main thread only. [stop] cancels
 * the pending completion callback.
 */
class VoiceOutput(private val context: Context, private val http: OkHttpClient) {
    private val handler = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private val audioManager = context.getSystemService(AudioManager::class.java)
    private val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()
    private val focusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        .setAudioAttributes(attributes)
        .build()

    private var generation = 0
    private var onDone: (() -> Unit)? = null
    private var player: MediaPlayer? = null
    private var playerFile: File? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var pendingUtterance: Pair<String, Int>? = null

    val isSpeaking: Boolean get() = onDone != null

    /** BCP 47 tag for the phone's voice, e.g. "ru-RU". Empty uses the phone's language. */
    var languageTag: String = ""

    /** Plays audio from the channel. If it can't be played, says [fallbackText] with the phone's voice. */
    fun playUrl(url: String, fallbackText: String?, onDone: () -> Unit) {
        val gen = begin(onDone)
        startPlayer(gen, null, fallbackText) { setDataSource(url) }
    }

    fun speak(text: String, elevenLabsKey: String, voiceId: String, onDone: () -> Unit) {
        val gen = begin(onDone)
        if (elevenLabsKey.isBlank()) {
            speakWithSystem(text, gen)
            return
        }
        io.execute {
            val file = try {
                synthesize(text, elevenLabsKey, voiceId)
            } catch (e: IOException) {
                Log.w(TAG, "ElevenLabs failed, using the phone's voice", e)
                null
            }
            handler.post {
                if (gen != generation) {
                    file?.delete()
                } else if (file != null) {
                    startPlayer(gen, file, text) { setDataSource(file.path) }
                } else {
                    speakWithSystem(text, gen)
                }
            }
        }
    }

    fun stop() {
        generation++
        onDone = null
        pendingUtterance = null
        releasePlayer()
        tts?.stop()
        audioManager.abandonAudioFocusRequest(focusRequest)
    }

    fun release() {
        stop()
        tts?.shutdown()
        tts = null
        io.shutdown()
    }

    private fun begin(callback: () -> Unit): Int {
        stop()
        onDone = callback
        audioManager.requestAudioFocus(focusRequest)
        return generation
    }

    private fun finished(gen: Int) {
        if (gen != generation) return
        val callback = onDone
        onDone = null
        releasePlayer()
        audioManager.abandonAudioFocusRequest(focusRequest)
        callback?.invoke()
    }

    private fun startPlayer(gen: Int, file: File?, fallbackText: String?, setSource: MediaPlayer.() -> Unit) {
        val mp = MediaPlayer()
        player = mp
        playerFile = file
        mp.setAudioAttributes(attributes)
        mp.setOnPreparedListener { if (gen == generation) it.start() }
        mp.setOnCompletionListener { finished(gen) }
        mp.setOnErrorListener { _, what, extra ->
            Log.w(TAG, "Playback error $what/$extra")
            playbackFailed(gen, fallbackText)
            true
        }
        try {
            mp.setSource()
            mp.prepareAsync()
        } catch (e: Exception) {
            Log.w(TAG, "Playback failed", e)
            playbackFailed(gen, fallbackText)
        }
    }

    private fun playbackFailed(gen: Int, fallbackText: String?) {
        if (gen != generation) return
        releasePlayer()
        if (fallbackText.isNullOrBlank()) finished(gen) else speakWithSystem(fallbackText, gen)
    }

    private fun releasePlayer() {
        player?.let {
            runCatching { it.reset() }
            it.release()
        }
        player = null
        playerFile?.delete()
        playerFile = null
    }

    private fun speakWithSystem(text: String, gen: Int) {
        val engine = tts
        when {
            engine == null -> {
                pendingUtterance = text to gen
                tts = TextToSpeech(context) { status ->
                    handler.post { onTtsInit(status == TextToSpeech.SUCCESS) }
                }.also { it.setOnUtteranceProgressListener(progress) }
            }

            !ttsReady -> pendingUtterance = text to gen
            else -> utter(engine, text, gen)
        }
    }

    private fun onTtsInit(ok: Boolean) {
        ttsReady = ok
        val pending = pendingUtterance
        pendingUtterance = null
        val engine = tts
        if (!ok) {
            Log.w(TAG, "The phone's text-to-speech didn't start")
            engine?.shutdown()
            tts = null
            pending?.let { finished(it.second) }
            return
        }
        if (pending != null && engine != null) utter(engine, pending.first, pending.second)
    }

    private fun utter(engine: TextToSpeech, text: String, gen: Int) {
        if (gen != generation) return
        engine.setAudioAttributes(attributes)
        val locale = if (languageTag.isEmpty()) Locale.getDefault() else Locale.forLanguageTag(languageTag)
        val result = engine.setLanguage(locale)
        if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
            Log.w(TAG, "The phone's voice has no ${locale.toLanguageTag()} (result $result)")
        }
        val clipped = text.take(TextToSpeech.getMaxSpeechInputLength() - 1)
        if (engine.speak(clipped, TextToSpeech.QUEUE_FLUSH, null, "vc-$gen") != TextToSpeech.SUCCESS) {
            finished(gen)
        }
    }

    private val progress = object : UtteranceProgressListener() {
        override fun onStart(utteranceId: String?) {}

        override fun onDone(utteranceId: String?) = done(utteranceId)

        @Deprecated("Deprecated in Java")
        override fun onError(utteranceId: String?) = done(utteranceId)

        override fun onError(utteranceId: String?, errorCode: Int) = done(utteranceId)

        private fun done(utteranceId: String?) {
            val gen = utteranceId?.removePrefix("vc-")?.toIntOrNull() ?: return
            handler.post { finished(gen) }
        }
    }

    @Throws(IOException::class)
    private fun synthesize(text: String, apiKey: String, voiceId: String): File {
        val body = JSONObject()
            .put("text", text)
            .put("model_id", "eleven_flash_v2_5")
            .put(
                "voice_settings",
                JSONObject()
                    .put("stability", 0.5)
                    .put("similarity_boost", 0.75)
                    .put("style", 0.0)
                    .put("use_speaker_boost", true),
            )
            .toString()
            .toRequestBody("application/json".toMediaType())
        val request = Request.Builder()
            .url("https://api.elevenlabs.io/v1/text-to-speech/$voiceId/stream")
            .header("xi-api-key", apiKey.trim())
            .header("Accept", "audio/mpeg")
            .post(body)
            .build()
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("ElevenLabs HTTP ${response.code}")
            val source = response.body ?: throw IOException("ElevenLabs sent no audio")
            val file = File(context.cacheDir, "tts-${System.nanoTime()}.mp3")
            source.byteStream().use { input -> file.outputStream().use { input.copyTo(it) } }
            return file
        }
    }

    companion object {
        private const val TAG = "VoiceOutput"
    }
}
