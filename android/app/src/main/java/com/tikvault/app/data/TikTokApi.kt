package com.tikvault.app.data

import com.google.gson.JsonParser
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit

object TikTokApi {
    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    fun resolveVideo(url: String): Result<ResolvedTikTok> {
        return runCatching {
            val body = FormBody.Builder()
                .add("url", url)
                .add("hd", "1")
                .build()

            val req = Request.Builder()
                .url("https://www.tikwm.com/api/")
                .post(body)
                .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36")
                .build()

            client.newCall(req).execute().use { res ->
                if (!res.isSuccessful) error("HTTP ${res.code}")
                val raw = res.body?.string() ?: error("Empty response")
                val root = JsonParser.parseString(raw).asJsonObject
                if (root.get("code")?.asInt != 0 || !root.has("data") || root.get("data").isJsonNull) {
                    val msg = root.get("msg")?.asString ?: "Could not resolve video"
                    error(msg)
                }
                val d = root.getAsJsonObject("data")
                val hdPlay = d.get("hdplay")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
                val play = d.get("play")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
                val wmPlay = d.get("wmplay")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
                val videoUrl = hdPlay.ifBlank { play }.ifBlank { wmPlay }
                if (videoUrl.isBlank()) error("No downloadable stream found")

                val authorObj = d.getAsJsonObject("author")
                val uniqueId = authorObj?.get("unique_id")?.takeIf { !it.isJsonNull }?.asString ?: "tiktok"
                val nickname = authorObj?.get("nickname")?.takeIf { !it.isJsonNull }?.asString ?: uniqueId
                val avatarUrl = authorObj?.get("avatar")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
                val id = d.get("id")?.takeIf { !it.isJsonNull }?.asString ?: System.currentTimeMillis().toString()
                val title = d.get("title")?.takeIf { !it.isJsonNull }?.asString?.ifBlank { "TikTok Video" } ?: "TikTok Video"
                val safeAuthor = uniqueId.replace(Regex("[^a-zA-Z0-9._-]"), "_")

                ResolvedTikTok(
                    id = id,
                    author = "@$uniqueId",
                    nickname = nickname,
                    title = title,
                    quality = if (hdPlay.isNotBlank()) "HD" else "SD",
                    videoUrl = videoUrl,
                    avatarUrl = avatarUrl,
                    filename = "${safeAuthor}_${id}.mp4",
                    sourceUrl = url
                )
            }
        }
    }

    fun downloadToFile(url: String, dest: File): Boolean {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36")
            .header("Referer", "https://www.tiktok.com/")
            .build()

        client.newCall(req).execute().use { res ->
            if (!res.isSuccessful) return false
            val stream = res.body?.byteStream() ?: return false
            dest.outputStream().use { out ->
                stream.copyTo(out)
            }
            return dest.exists() && dest.length() > 0L
        }
    }
}
