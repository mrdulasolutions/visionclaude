package com.claudevision.app

import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException
import java.util.Base64
import java.util.concurrent.Executor
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/** Checks the wire format against what ClaudeVision/channel/server.ts expects and sends. */
class ChannelClientTest {
    private lateinit var server: MockWebServer
    private val http = OkHttpClient()
    private val direct = Executor { it.run() }

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun config(token: String = "secret-token") =
        ClaudeConfig(host = server.hostName, port = server.port, channelToken = token)

    private class Recorder : ChannelClient.Listener {
        val events = LinkedBlockingQueue<String>()
        override fun onConnected() {
            events.add("connected")
        }

        override fun onDisconnected(willRetry: Boolean, reason: String?) {
            events.add("disconnected retry=$willRetry reason=$reason")
        }

        override fun onReply(id: String?, text: String, audioUrl: String?) {
            events.add("reply id=$id text=$text audio=$audioUrl")
        }

        fun next(): String = events.poll(10, TimeUnit.SECONDS) ?: throw AssertionError("no event")
    }

    /** Server side of the socket: says "connected" like server.ts and records what it receives. */
    private class ChannelServer : WebSocketListener() {
        val socket = AtomicReference<WebSocket>()
        val received = LinkedBlockingQueue<String>()
        override fun onOpen(webSocket: WebSocket, response: Response) {
            socket.set(webSocket)
            webSocket.send("""{"type":"status","status":"connected"}""")
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            received.add(text)
        }

        // Answer the client's close frame, as Bun does, so the server can shut down.
        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(1000, null)
        }
    }

    @Test
    fun `connects with the token and exchanges messages`() {
        val channel = ChannelServer()
        server.enqueue(MockResponse().withWebSocketUpgrade(channel))
        val client = ChannelClient(http, direct)
        val recorder = Recorder()
        client.listener = recorder

        client.connect(config())
        assertEquals("connected", recorder.next())
        assertTrue(client.isConnected)

        val handshake = server.takeRequest()
        assertEquals("/ws?token=secret-token", handshake.path)
        assertEquals("Bearer secret-token", handshake.getHeader("Authorization"))

        val jpeg = byteArrayOf(-1, -40, -1, 1, 2, 3)
        assertTrue(client.send("what is this", jpeg, "android"))
        val sent = JSONObject(channel.received.poll(10, TimeUnit.SECONDS)!!)
        assertEquals("what is this", sent.getString("text"))
        assertEquals("android", sent.getString("source"))
        assertEquals(Base64.getEncoder().encodeToString(jpeg), sent.getString("image"))
        assertTrue(sent.getString("id").startsWith("android-"))

        assertTrue(client.send("text only", null, "android"))
        val textOnly = JSONObject(channel.received.poll(10, TimeUnit.SECONDS)!!)
        assertTrue(!textOnly.has("image"))

        // server.ts: broadcast({ type: 'reply', id, text, audio_url }); audio_url is left out without TTS.
        channel.socket.get().send("""{"type":"reply","id":"vc1-1","text":"A red mug","audio_url":"/files/tts-1.mp3"}""")
        assertEquals("reply id=vc1-1 text=A red mug audio=/files/tts-1.mp3", recorder.next())
        channel.socket.get().send("""{"type":"reply","id":"vc1-2","text":"No audio"}""")
        assertEquals("reply id=vc1-2 text=No audio audio=null", recorder.next())

        client.disconnect()
        assertTrue(!client.isConnected)
        assertTrue("disconnect() must not report a drop", recorder.events.poll(500, TimeUnit.MILLISECONDS) == null)
    }

    @Test
    fun `a rejected token is reported and not retried`() {
        server.enqueue(MockResponse().setResponseCode(401).setBody("""{"error":"unauthorized"}"""))
        val client = ChannelClient(http, direct)
        val recorder = Recorder()
        client.listener = recorder

        client.connect(config("wrong"))
        val event = recorder.next()
        assertTrue(event, event.startsWith("disconnected retry=false"))
        assertTrue(event, event.contains("token"))
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `a dropped connection is retried`() {
        server.enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                webSocket.close(1001, "restarting")
            }
        }))
        server.enqueue(MockResponse().withWebSocketUpgrade(ChannelServer()))
        val client = ChannelClient(http, direct)
        val recorder = Recorder()
        client.listener = recorder

        client.connect(config())
        assertEquals("disconnected retry=true reason=null", recorder.next())
        assertEquals("connected", recorder.next())
        client.disconnect()
    }

    @Test
    fun `upload posts the frame as multipart with the token`() {
        server.enqueue(MockResponse().setResponseCode(204))
        val client = ChannelClient(http, direct)

        client.upload(config(), "read this label", byteArrayOf(9, 8, 7), "android")

        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/upload", request.path)
        assertEquals("Bearer secret-token", request.getHeader("Authorization"))
        assertTrue(request.getHeader("Content-Type")!!.startsWith("multipart/form-data"))
        val body = request.body.readUtf8()
        assertTrue(body.contains("name=\"text\""))
        assertTrue(body.contains("read this label"))
        assertTrue(body.contains("name=\"source\""))
        assertTrue(body.contains("android"))
        assertTrue(body.contains("name=\"image\"; filename=\"frame.jpg\""))
        assertTrue(body.contains("Content-Type: image/jpeg"))
    }

    @Test(expected = ChannelClient.UploadNotDeliveredException::class)
    fun `upload fails unless the server answers 204`() {
        server.enqueue(MockResponse().setResponseCode(401))
        ChannelClient(http, direct).upload(config(), "x", byteArrayOf(1), "android")
    }

    @Test
    fun `health and token check`() {
        server.enqueue(MockResponse().setBody("""{"status":"ok","mode":"channel","clients":0,"tts":false,"auth":"required"}"""))
        server.enqueue(MockResponse().setResponseCode(401))
        server.enqueue(MockResponse().setBody("""{"activity":[]}"""))
        val client = ChannelClient(http, direct)

        val health = client.health(config())
        assertEquals("ok", health.status)
        assertEquals("channel", health.mode)
        assertEquals(false, health.tts)
        assertEquals("/health", server.takeRequest().path)

        assertEquals(false, client.checkToken(config("wrong")))
        assertEquals("Bearer wrong", server.takeRequest().getHeader("Authorization"))
        assertEquals(true, client.checkToken(config()))
        assertEquals("/activity", server.takeRequest().path)
    }
}

class ClaudeConfigTest {
    @Test
    fun `an address pasted with its port wins over the port field`() {
        val config = ClaudeConfig(host = " http://192.168.1.20:18791/ ", port = 18790, channelToken = " abc ")
        assertEquals("http://192.168.1.20:18791/ws?token=abc", config.webSocketUrl().toString())
        assertEquals("http://192.168.1.20:18791/files/tts-1.mp3", config.resolveAudioUrl("/files/tts-1.mp3"))
        assertEquals("https://example.com/a.mp3", config.resolveAudioUrl("https://example.com/a.mp3"))
        assertEquals("192.168.1.20:18791", config.displayAddress)
    }

    @Test
    fun `no token means no token parameter`() {
        assertEquals("http://mac.local:18790/ws", ClaudeConfig(host = "mac.local").webSocketUrl().toString())
    }

    @Test
    fun `speech language names come from the list and fall back to the tag`() {
        assertEquals("", ClaudeConfig().speechLanguage)
        assertEquals("Русский", SpeechLanguage.nameFor("ru-RU"))
        assertEquals("xx-YY", SpeechLanguage.nameFor("xx-YY"))
    }

    @Test
    fun `a blank or invalid address gives no url`() {
        assertNull(ClaudeConfig(host = "").baseUrl())
        assertNull(ClaudeConfig(host = "   ").baseUrl())
        assertNull(ClaudeConfig(host = "not a host").baseUrl())
        assertNull(ClaudeConfig(host = "10.0.2.2", port = 70000).baseUrl())
    }
}
