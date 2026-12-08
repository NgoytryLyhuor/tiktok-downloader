package com.tikvault.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.ServerSocket
import kotlin.concurrent.thread

class TikTokApiTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun parseResolveJson_extractsHdVideo() {
        val raw = """
            {
              "code": 0,
              "data": {
                "id": "12345",
                "title": "Test HD",
                "hdplay": "https://cdn.example/hd.mp4",
                "play": "https://cdn.example/sd.mp4",
                "author": { "unique_id": "alice", "nickname": "Alice", "avatar": "https://cdn.example/a.jpg" }
              }
            }
        """.trimIndent()
        val res = TikTokApi.parseResolveJson(raw, "https://www.tiktok.com/@alice/video/12345")
        assertEquals("12345", res.id)
        assertEquals("@alice", res.author)
        assertEquals("HD", res.quality)
        assertEquals("https://cdn.example/hd.mp4", res.videoUrl)
        assertEquals("alice_12345.mp4", res.filename)
        assertFalse(res.watermarked)
    }

    @Test
    fun parseResolveJson_marksWatermarkedFallback() {
        val raw = """
            {
              "code": 0,
              "data": {
                "id": "555",
                "wmplay": "https://cdn.example/wm.mp4",
                "author": { "unique_id": "bob" }
              }
            }
        """.trimIndent()
        val res = TikTokApi.parseResolveJson(raw, "https://www.tiktok.com/@bob/video/555")
        assertEquals("SD", res.quality)
        assertTrue(res.watermarked)
    }

    @Test
    fun parseResolveJson_extractsAllCarouselImagesEvenWhenPlayAudioIsPresent() {
        val raw = """
            {
              "code": 0,
              "data": {
                "id": "777",
                "play": "https://cdn.example/slideshow_music.mp3",
                "images": ["https://cdn.example/1.jpg", "https://cdn.example/2.jpg", "https://cdn.example/3.jpg"],
                "author": { "unique_id": "carol" }
              }
            }
        """.trimIndent()
        val res = TikTokApi.parseResolveJson(raw, "https://www.tiktokv.com/share/video/777/")
        assertEquals("PHOTO", res.quality)
        assertEquals("carol_777.jpg", res.filename)
        assertEquals(3, res.images.size)
        assertEquals("https://cdn.example/1.jpg", res.videoUrl)
    }

    @Test(expected = IllegalStateException::class)
    fun parseResolveJson_throwsOnApiError() {
        val raw = """{"code": -1, "msg": "Video unavailable"}"""
        TikTokApi.parseResolveJson(raw, "https://www.tiktok.com/@x/video/1")
    }

    @Test(expected = TransientNetworkException::class)
    fun parseResolveJson_throwsTransientOnRateLimitMessage() {
        val raw = """{"code": -1, "msg": "Free Api Limit: 1 request/second"}"""
        TikTokApi.parseResolveJson(raw, "https://www.tiktok.com/@x/video/1")
    }

    @Test
    fun downloadToFileDetailed_resumesFromPartFileUsingRangeHeader() {
        val dir = tempFolder.newFolder("rangeDl")
        val dest = File(dir, "video.mp4")
        val part = File(dir, "video.mp4.part")
        part.writeBytes("HELLO_".toByteArray())

        var seenRangeHeader = ""
        val server = ServerSocket(0)
        val port = server.localPort
        val t = thread {
            server.accept().use { sock ->
                val reader = sock.getInputStream().bufferedReader()
                while (true) {
                    val line = reader.readLine() ?: break
                    if (line.isEmpty()) break
                    if (line.startsWith("Range:", ignoreCase = true)) {
                        seenRangeHeader = line.substringAfter(":").trim()
                    }
                }
                val body = "WORLD".toByteArray()
                val headers = "HTTP/1.1 206 Partial Content\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n"
                sock.getOutputStream().write(headers.toByteArray())
                sock.getOutputStream().write(body)
                sock.getOutputStream().flush()
            }
            server.close()
        }

        val result = TikTokApi.downloadToFileDetailed("http://127.0.0.1:$port/video.mp4", dest)
        t.join(3000)

        assertTrue(result.success)
        assertEquals("bytes=6-", seenRangeHeader)
        assertEquals("HELLO_WORLD", dest.readText())
        assertFalse(part.exists())
    }
}
