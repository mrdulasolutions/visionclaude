package com.claudevision.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GlassesTest {
    @Test
    fun `an https address keeps its encryption and uses its own port`() {
        val config = ClaudeConfig(host = " https://my-pc.tail1234.ts.net/ ", channelToken = "abc")
        assertEquals("https://my-pc.tail1234.ts.net/", config.baseUrl().toString())
        // OkHttp opens wss:// from an https:// address.
        assertTrue(config.webSocketUrl()!!.isHttps)
        assertEquals("/ws", config.webSocketUrl()!!.encodedPath)
        assertEquals(8443, ClaudeConfig(host = "wss://my-pc.ts.net:8443").baseUrl()!!.port)
    }

    @Test
    fun `a plain address works as before`() {
        assertEquals("http://192.168.1.20:18790/", ClaudeConfig(host = "192.168.1.20").baseUrl().toString())
        assertEquals("http://192.168.1.20:9000/", ClaudeConfig(host = "http://192.168.1.20:9000").baseUrl().toString())
        assertNull(ClaudeConfig(host = "").baseUrl())
        assertNull(ClaudeConfig(host = "https://").baseUrl())
    }

    @Test
    fun `photos are made to fit without changing their shape`() {
        assertEquals(1176 to 1568, GlassesCamera.fit(3024, 4032))
        assertEquals(1568 to 1176, GlassesCamera.fit(4032, 3024))
        assertEquals(504 to 896, GlassesCamera.fit(504, 896))
        assertEquals(1 to 1568, GlassesCamera.fit(1, 40000))
    }

    @Test
    fun `raw video becomes the right colors`() {
        // A 2x2 picture: white, black, black, white, without color. Then one that is all red.
        val gray = byteArrayOf(235.toByte(), 16, 16, 235.toByte(), 128.toByte(), 128.toByte())
        assertEquals(listOf(-1, 0xff shl 24, 0xff shl 24, -1), GlassesCamera.i420ToArgb(gray, 2, 2)!!.toList())
        val red = byteArrayOf(81, 81, 81, 81, 90, 240.toByte())
        val pixel = GlassesCamera.i420ToArgb(red, 2, 2)!!.first()
        assertTrue((pixel shr 16 and 0xff) > 250 && (pixel shr 8 and 0xff) < 5 && (pixel and 0xff) < 5)
        assertNull(GlassesCamera.i420ToArgb(ByteArray(5), 2, 2))
    }

    @Test
    fun `a sideways photo is turned the way its EXIF note says`() {
        assertEquals(listOf(0, 0, 180, 90, 270), listOf(0, 1, 3, 6, 8).map(GlassesCamera::degrees))
    }
}
