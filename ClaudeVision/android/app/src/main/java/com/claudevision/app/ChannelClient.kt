package com.claudevision.app

import android.util.Log
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.util.Base64
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * Talks to the VisionClaude channel on the Mac (ClaudeVision/channel/server.ts) the way
 * ClaudeBridge.swift does: a WebSocket at /ws carries messages both ways, and frames over
 * 100 KB go to POST /upload instead. Listener calls arrive on [callbacks].
 */
class ChannelClient(
    private val http: OkHttpClient,
    private val callbacks: Executor,
    private val scheduler: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor(),
) {
    interface Listener {
        fun onConnected()

        /** [willRetry] false means the client stopped trying; [reason] then says why. */
        fun onDisconnected(willRetry: Boolean, reason: String?)

        fun onReply(id: String?, text: String, audioUrl: String?)

        fun onThinking(text: String) {}
    }

    data class Health(val status: String, val mode: String?, val clients: Int?, val tts: Boolean?)

    /** The upload surely didn't reach Claude: there's no address, or the channel answered with an error. */
    class UploadNotDeliveredException(message: String) : IOException(message)

    var listener: Listener? = null

    @Volatile
    var isConnected: Boolean = false
        private set

    private val lock = Any()
    private var config = ClaudeConfig()
    private var socket: WebSocket? = null
    private var manualDisconnect = false
    private var attempts = 0
    private var pendingReconnect: ScheduledFuture<*>? = null
    private val seq = AtomicLong()

    // A WebSocket must not hit the read timeout while the channel is quiet; pings keep it alive.
    private val wsHttp: OkHttpClient = http.newBuilder()
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .pingInterval(30, TimeUnit.SECONDS)
        .build()

    fun connect(config: ClaudeConfig) {
        synchronized(lock) {
            this.config = config
            manualDisconnect = false
            attempts = 0
            pendingReconnect?.cancel(false)
            pendingReconnect = null
            socket?.cancel()
            socket = null
            isConnected = false
            openLocked()
        }
    }

    fun disconnect() {
        synchronized(lock) {
            manualDisconnect = true
            pendingReconnect?.cancel(false)
            pendingReconnect = null
            socket?.close(1001, "going away")
            socket = null
            isConnected = false
        }
    }

    fun shutdown() {
        disconnect()
        scheduler.shutdownNow()
    }

    /** Sends a message over the WebSocket, with the frame as base64. False if there is no socket. */
    fun send(text: String, image: ByteArray?, source: String): Boolean {
        val ws = synchronized(lock) { socket } ?: return false
        val payload = JSONObject()
            .put("id", nextMessageId())
            .put("text", text)
            .put("source", source)
        if (image != null) payload.put("image", Base64.getEncoder().encodeToString(image))
        return ws.send(payload.toString())
    }

    /**
     * Posts a message with its frame as multipart form data. Blocking: call off the main thread.
     * The channel passes the message to Claude before it answers 204, so other IOExceptions
     * (a timeout, a dropped connection) don't say whether Claude got it.
     */
    @Throws(IOException::class)
    fun upload(config: ClaudeConfig, text: String, image: ByteArray, source: String) {
        val url = config.endpoint("/upload") ?: throw UploadNotDeliveredException("No server address")
        val body = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("id", nextMessageId())
            .addFormDataPart("text", text)
            .addFormDataPart("source", source)
            .addFormDataPart("image", "frame.jpg", image.toRequestBody(JPEG))
            .build()
        val request = Request.Builder().url(url).withAuth(config).post(body).build()
        http.newCall(request).execute().use { response ->
            if (response.code != 204) throw UploadNotDeliveredException("Upload failed (HTTP ${response.code})")
        }
    }

    /** GET /health, which needs no token. Blocking. */
    @Throws(IOException::class)
    fun health(config: ClaudeConfig): Health {
        val url = config.endpoint("/health") ?: throw IOException("No server address")
        http.newCall(Request.Builder().url(url).build()).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            val json = try {
                JSONObject(response.body?.string().orEmpty())
            } catch (e: JSONException) {
                throw IOException("That address doesn't answer like VisionClaude")
            }
            return Health(
                status = json.optString("status"),
                mode = json.optString("mode").takeIf { it.isNotEmpty() },
                clients = if (json.has("clients")) json.optInt("clients") else null,
                tts = if (json.has("tts")) json.optBoolean("tts") else null,
            )
        }
    }

    /**
     * Checks the token against GET /activity, which the channel protects with it.
     * True if accepted, false if rejected, null if the answer says neither. Blocking.
     */
    @Throws(IOException::class)
    fun checkToken(config: ClaudeConfig): Boolean? {
        val url = config.endpoint("/activity") ?: throw IOException("No server address")
        http.newCall(Request.Builder().url(url).withAuth(config).build()).execute().use { response ->
            return when (response.code) {
                200 -> true
                401, 403 -> false
                else -> null
            }
        }
    }

    private fun openLocked() {
        val url = config.webSocketUrl()
        if (url == null) {
            callbacks.execute { listener?.onDisconnected(false, "Enter the Mac's IP address in Settings") }
            return
        }
        val request = Request.Builder().url(url).withAuth(config).build()
        socket = wsHttp.newWebSocket(request, SocketListener())
    }

    private inner class SocketListener : WebSocketListener() {
        override fun onMessage(webSocket: WebSocket, text: String) {
            if (isCurrent(webSocket)) handleMessage(text)
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(1000, null)
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            lost(webSocket, rejected = false)
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            Log.i(TAG, "WebSocket failed (HTTP ${response?.code}): ${t.message}")
            lost(webSocket, rejected = response?.code == 401 || response?.code == 403)
        }
    }

    private fun isCurrent(ws: WebSocket) = synchronized(lock) { ws === socket }

    private fun lost(ws: WebSocket, rejected: Boolean) {
        var willRetry = false
        val address: String
        synchronized(lock) {
            if (ws !== socket) return
            socket = null
            isConnected = false
            address = config.displayAddress
            willRetry = !rejected && !manualDisconnect && attempts < MAX_RECONNECT_ATTEMPTS
            if (willRetry) {
                attempts++
                val delaySec = minOf(attempts * 2L, 10L)
                pendingReconnect = scheduler.schedule({
                    synchronized(lock) { if (!manualDisconnect && socket == null) openLocked() }
                }, delaySec, TimeUnit.SECONDS)
            }
        }
        val reason = when {
            willRetry -> null
            rejected -> "The Mac rejected the channel token. Copy it again from the dashboard."
            else -> "Can't reach $address. Check that Claude Code is running with the visionclaude channel and that the phone is on the same network."
        }
        callbacks.execute { listener?.onDisconnected(willRetry, reason) }
    }

    private fun handleMessage(text: String) {
        val json = try {
            JSONObject(text)
        } catch (e: JSONException) {
            Log.w(TAG, "Ignoring a message that isn't JSON")
            return
        }
        when (json.optString("type")) {
            "status" -> if (json.optString("status") == "connected") {
                synchronized(lock) {
                    isConnected = true
                    attempts = 0
                }
                callbacks.execute { listener?.onConnected() }
            }

            "reply" -> {
                val id = json.optString("id").takeIf { it.isNotEmpty() }
                val body = json.optString("text")
                val audio = if (json.isNull("audio_url")) null else json.optString("audio_url").takeIf { it.isNotEmpty() }
                callbacks.execute { listener?.onReply(id, body, audio) }
            }

            "thinking" -> {
                val body = json.optString("text")
                callbacks.execute { listener?.onThinking(body) }
            }
        }
    }

    private fun Request.Builder.withAuth(config: ClaudeConfig): Request.Builder {
        val token = config.channelToken.trim()
        if (token.isNotEmpty()) header("Authorization", "Bearer $token")
        return this
    }

    private fun nextMessageId() = "android-${System.currentTimeMillis()}-${seq.incrementAndGet()}"

    companion object {
        private const val TAG = "ChannelClient"
        const val MAX_RECONNECT_ATTEMPTS = 5
        private val JPEG = "image/jpeg".toMediaType()
    }
}
