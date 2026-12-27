package com.claudevision.app

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log

/**
 * Speech to text with Android's SpeechRecognizer, shaped like SpeechManager.swift: partial
 * results stream in, and [pauseThresholdMs] without new words ends the utterance.
 *
 * Android's recognizer also ends a session by itself after a few seconds of silence. While
 * nothing has been said yet it is restarted, for up to [LISTEN_WINDOW_MS], so listening
 * stays open about as long as it does on iOS. Use from the main thread only.
 */
class SpeechController(private val context: Context) {
    interface Listener {
        fun onPartial(text: String)
        fun onUtterance(text: String)

        /** Listening ended with nothing to send. */
        fun onStopped()
        fun onError(message: String)
    }

    var listener: Listener? = null
    var pauseThresholdMs: Long = 1500

    /** BCP 47 tag to listen in, e.g. "ru-RU". Empty uses the phone's language. */
    var languageTag: String = ""

    /** Listen through a connected Bluetooth headset, such as the glasses. */
    var useHeadset = false

    var isListening = false
        private set

    private val handler = Handler(Looper.getMainLooper())
    private val headset = HeadsetMicrophone(context)
    private var recognizer: SpeechRecognizer? = null
    private var partial = ""
    private var startedAt = 0L
    private var quickFailures = 0
    private val finishOnPause = Runnable { finish() }
    private val restart = Runnable { if (isListening) startRecognizer() }

    fun isHeadsetConnected(): Boolean = headset.isConnected()

    fun isAvailable(): Boolean = SpeechRecognizer.isRecognitionAvailable(context)

    fun start() {
        if (!isAvailable()) {
            listener?.onError("This phone has no speech recognition service. Turn on the Google app, or type instead.")
            return
        }
        halt()
        isListening = true
        partial = ""
        quickFailures = 0
        startedAt = SystemClock.elapsedRealtime()
        if (useHeadset) headset.open { if (isListening) startRecognizer() } else startRecognizer()
    }

    /** Stops without sending anything. */
    fun stop() {
        if (!isListening) return
        halt()
        listener?.onStopped()
    }

    fun destroy() {
        halt()
        recognizer?.destroy()
        recognizer = null
    }

    private fun startRecognizer() {
        val r = recognizer ?: SpeechRecognizer.createSpeechRecognizer(context).also {
            it.setRecognitionListener(callbacks)
            recognizer = it
        }
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            .putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
            .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, pauseThresholdMs)
            .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, pauseThresholdMs)
        if (languageTag.isNotEmpty()) intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, languageTag)
        Log.i(TAG, "Listening in ${languageTag.ifEmpty { "the phone's language" }}")
        r.startListening(intent)
    }

    private fun halt() {
        handler.removeCallbacks(finishOnPause)
        handler.removeCallbacks(restart)
        isListening = false
        recognizer?.cancel()
        headset.close()
    }

    private fun finish() {
        if (!isListening) return
        val text = partial.trim()
        halt()
        if (text.isEmpty()) listener?.onStopped() else listener?.onUtterance(text)
    }

    private fun restartOrStop() {
        if (SystemClock.elapsedRealtime() - startedAt < LISTEN_WINDOW_MS) {
            handler.removeCallbacks(restart)
            handler.postDelayed(restart, RESTART_DELAY_MS)
        } else {
            halt()
            listener?.onStopped()
        }
    }

    private fun fail(message: String) {
        halt()
        listener?.onError(message)
    }

    private val callbacks = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {
            quickFailures = 0
        }

        override fun onPartialResults(partialResults: Bundle?) {
            if (!isListening) return
            val text = partialResults.firstResult()
            // Some recognizers repeat the same partial during silence; only new words count.
            if (text.isBlank() || text == partial) return
            partial = text
            listener?.onPartial(text)
            handler.removeCallbacks(finishOnPause)
            handler.postDelayed(finishOnPause, pauseThresholdMs)
        }

        override fun onResults(results: Bundle?) {
            if (!isListening) return
            val text = results.firstResult()
            if (text.isNotBlank()) partial = text
            if (partial.isNotBlank()) finish() else restartOrStop()
        }

        override fun onError(error: Int) {
            if (!isListening) return
            Log.i(TAG, "Recognizer error $error")
            when (error) {
                SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT ->
                    if (partial.isNotBlank()) finish() else restartOrStop()

                SpeechRecognizer.ERROR_RECOGNIZER_BUSY, SpeechRecognizer.ERROR_CLIENT -> {
                    recognizer?.cancel()
                    if (++quickFailures > MAX_QUICK_FAILURES) {
                        fail("Speech recognition keeps failing (error $error). Try again in a moment.")
                    } else {
                        restartOrStop()
                    }
                }

                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ->
                    fail("Microphone permission is off")

                SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT, SpeechRecognizer.ERROR_SERVER ->
                    fail("Speech recognition couldn't reach its server")

                ERROR_LANGUAGE_NOT_SUPPORTED, ERROR_LANGUAGE_UNAVAILABLE -> fail(
                    if (languageTag.isEmpty()) {
                        "Speech recognition isn't available for this phone's language. Pick one in Settings → Voice."
                    } else {
                        "Speech recognition isn't available for ${SpeechLanguage.nameFor(languageTag)}. Pick another in Settings → Voice."
                    }
                )

                else -> fail("Speech recognition failed (error $error)")
            }
        }

        override fun onBeginningOfSpeech() {}
        override fun onRmsChanged(rmsdB: Float) {}
        override fun onBufferReceived(buffer: ByteArray?) {}
        override fun onEndOfSpeech() {}
        override fun onEvent(eventType: Int, params: Bundle?) {}
    }

    private fun Bundle?.firstResult(): String =
        this?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()

    companion object {
        private const val TAG = "SpeechController"
        const val LISTEN_WINDOW_MS = 30_000L
        private const val RESTART_DELAY_MS = 150L
        private const val MAX_QUICK_FAILURES = 3

        // SpeechRecognizer constants added in API 31; the app runs from API 26.
        private const val ERROR_LANGUAGE_NOT_SUPPORTED = 12
        private const val ERROR_LANGUAGE_UNAVAILABLE = 13
    }
}
