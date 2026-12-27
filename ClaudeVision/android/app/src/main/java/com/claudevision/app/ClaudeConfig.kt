package com.claudevision.app

import android.content.Context
import okhttp3.HttpUrl

/** Connection, capture and voice settings, saved on the phone (ClaudeConfig.swift on iOS). */
data class ClaudeConfig(
    val host: String = "",
    val port: Int = DEFAULT_PORT,
    val channelToken: String = "",
    val frameIntervalSec: Float = 1.0f,
    val jpegQuality: Float = 0.85f,
    val pauseThresholdSec: Float = 1.5f,
    /** BCP 47 tag for listening and the phone's voice, e.g. "ru-RU". Empty follows the phone's language. */
    val speechLanguage: String = "",
    /** Look through Ray-Ban Meta glasses instead of the phone's camera. */
    val useGlasses: Boolean = false,
    /** Listen through a connected Bluetooth headset, such as the glasses. */
    val useHeadsetMic: Boolean = false,
    val elevenLabsApiKey: String = "",
    val elevenLabsVoiceId: String = ElevenLabsVoice.DEFAULT_ID,
) {
    /**
     * `http://host:port/`, or null while the host is empty or not a valid address. An address
     * typed with https:// (or wss://), such as one from `tailscale serve`, keeps its encryption
     * and uses port 443 unless it names another.
     */
    fun baseUrl(): HttpUrl? {
        val secure = host.trim().substringBefore("://", "").lowercase() in setOf("https", "wss")
        var h = host.trim().substringAfter("://").substringBefore('/')
        if (h.isEmpty()) return null
        var p = if (secure) 443 else port
        // Accept "192.168.1.20:18790" pasted in one piece.
        if (h.count { it == ':' } == 1) {
            h.substringAfter(':').toIntOrNull()?.let { p = it }
            h = h.substringBefore(':')
        }
        return try {
            HttpUrl.Builder().scheme(if (secure) "https" else "http").host(h).port(p).build()
        } catch (e: IllegalArgumentException) {
            null
        }
    }

    /** The channel's WebSocket. OkHttp opens ws:// connections from an http:// URL. */
    fun webSocketUrl(): HttpUrl? {
        val builder = baseUrl()?.newBuilder()?.addPathSegment("ws") ?: return null
        if (channelToken.isNotBlank()) builder.addQueryParameter("token", channelToken.trim())
        return builder.build()
    }

    fun endpoint(path: String): HttpUrl? = baseUrl()?.resolve(path)

    /** The server sends reply audio as a path such as `/files/tts-1.mp3`. */
    fun resolveAudioUrl(audioUrl: String): String? =
        if (audioUrl.startsWith("http://") || audioUrl.startsWith("https://")) audioUrl
        else baseUrl()?.resolve(audioUrl)?.toString()

    val displayAddress: String
        get() = baseUrl()?.let { "${it.host}:${it.port}" } ?: "no address set"

    fun save(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_HOST, host)
            .putInt(KEY_PORT, port)
            .putString(KEY_TOKEN, channelToken)
            .putFloat(KEY_FRAME_INTERVAL, frameIntervalSec)
            .putFloat(KEY_JPEG_QUALITY, jpegQuality)
            .putFloat(KEY_PAUSE, pauseThresholdSec)
            .putString(KEY_SPEECH_LANGUAGE, speechLanguage)
            .putBoolean(KEY_USE_GLASSES, useGlasses)
            .putBoolean(KEY_HEADSET_MIC, useHeadsetMic)
            .putString(KEY_ELEVEN_KEY, elevenLabsApiKey)
            .putString(KEY_ELEVEN_VOICE, elevenLabsVoiceId)
            .apply()
    }

    companion object {
        const val DEFAULT_PORT = 18790
        private const val PREFS = "visionclaude_config"
        private const val KEY_HOST = "host"
        private const val KEY_PORT = "port"
        private const val KEY_TOKEN = "channel_token"
        private const val KEY_FRAME_INTERVAL = "frame_interval_sec"
        private const val KEY_JPEG_QUALITY = "jpeg_quality"
        private const val KEY_PAUSE = "pause_threshold_sec"
        private const val KEY_SPEECH_LANGUAGE = "speech_language"
        private const val KEY_USE_GLASSES = "use_glasses"
        private const val KEY_HEADSET_MIC = "headset_mic"
        private const val KEY_ELEVEN_KEY = "elevenlabs_api_key"
        private const val KEY_ELEVEN_VOICE = "elevenlabs_voice_id"

        fun load(context: Context): ClaudeConfig {
            val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val d = ClaudeConfig()
            return ClaudeConfig(
                host = p.getString(KEY_HOST, d.host) ?: d.host,
                port = p.getInt(KEY_PORT, d.port),
                channelToken = p.getString(KEY_TOKEN, d.channelToken) ?: d.channelToken,
                frameIntervalSec = p.getFloat(KEY_FRAME_INTERVAL, d.frameIntervalSec),
                jpegQuality = p.getFloat(KEY_JPEG_QUALITY, d.jpegQuality),
                pauseThresholdSec = p.getFloat(KEY_PAUSE, d.pauseThresholdSec),
                speechLanguage = p.getString(KEY_SPEECH_LANGUAGE, d.speechLanguage) ?: d.speechLanguage,
                useGlasses = p.getBoolean(KEY_USE_GLASSES, d.useGlasses),
                useHeadsetMic = p.getBoolean(KEY_HEADSET_MIC, d.useHeadsetMic),
                elevenLabsApiKey = p.getString(KEY_ELEVEN_KEY, d.elevenLabsApiKey) ?: d.elevenLabsApiKey,
                elevenLabsVoiceId = p.getString(KEY_ELEVEN_VOICE, d.elevenLabsVoiceId) ?: d.elevenLabsVoiceId,
            )
        }
    }
}

/** Languages offered for speaking to the app. The iOS app listens in US English only. */
data class SpeechLanguage(val tag: String, val name: String) {
    companion object {
        val all = listOf(
            SpeechLanguage("ru-RU", "Русский"),
            SpeechLanguage("uk-UA", "Українська"),
            SpeechLanguage("en-US", "English (US)"),
            SpeechLanguage("en-GB", "English (UK)"),
            SpeechLanguage("en-IN", "English (India)"),
            SpeechLanguage("hi-IN", "हिन्दी"),
            SpeechLanguage("te-IN", "తెలుగు"),
            SpeechLanguage("de-DE", "Deutsch"),
            SpeechLanguage("fr-FR", "Français"),
            SpeechLanguage("es-ES", "Español"),
            SpeechLanguage("it-IT", "Italiano"),
            SpeechLanguage("pt-BR", "Português (Brasil)"),
            SpeechLanguage("pl-PL", "Polski"),
            SpeechLanguage("tr-TR", "Türkçe"),
            SpeechLanguage("ja-JP", "日本語"),
            SpeechLanguage("zh-CN", "中文（简体）"),
        )

        fun nameFor(tag: String): String = all.firstOrNull { it.tag == tag }?.name ?: tag
    }
}

/** The ElevenLabs voices the iOS app offers. */
data class ElevenLabsVoice(val id: String, val name: String, val description: String) {
    companion object {
        const val DEFAULT_ID = "21m00Tcm4TlvDq8ikWAM"

        val all = listOf(
            ElevenLabsVoice("21m00Tcm4TlvDq8ikWAM", "Rachel", "Calm & warm"),
            ElevenLabsVoice("29vD33N1CtxCmqQRPOHJ", "Drew", "Well-rounded"),
            ElevenLabsVoice("2EiwWnXFnvU5JabPnv8n", "Clyde", "Deep & strong"),
            ElevenLabsVoice("5Q0t7uMcjvnagumLfvZi", "Paul", "Ground news"),
            ElevenLabsVoice("AZnzlk1XvdvUeBnXmlld", "Domi", "Assertive"),
            ElevenLabsVoice("CYw3kZ02Hs0563khs1Fj", "Dave", "British conversational"),
            ElevenLabsVoice("D38z5RcWu1voky8WS1ja", "Fin", "Irish"),
            ElevenLabsVoice("EXAVITQu4vr4xnSDxMaL", "Sarah", "Soft & young"),
            ElevenLabsVoice("ErXwobaYiN019PkySvjV", "Antoni", "Well-rounded"),
            ElevenLabsVoice("MF3mGyEYCl7XYWbV9V6O", "Elli", "Young & emotional"),
        )

        fun forId(id: String): ElevenLabsVoice = all.firstOrNull { it.id == id } ?: all.first()
    }
}
