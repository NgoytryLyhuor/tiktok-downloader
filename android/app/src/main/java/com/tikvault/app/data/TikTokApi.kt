package com.tikvault.app.data

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/** A network/server error that is likely to succeed on a later attempt. */
class TransientNetworkException(message: String, cause: Throwable? = null) : IOException(message, cause)

/** Result of a single file download attempt. */
data class DownloadResult(val success: Boolean, val transient: Boolean = false)

object TikTokApi {
    private val pool = okhttp3.ConnectionPool(8, 5, TimeUnit.MINUTES)

    private val apiClient = OkHttpClient.Builder()
        .connectionPool(pool)
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build()

    private val client = OkHttpClient.Builder()
        .connectionPool(pool)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    fun resolveVideo(url: String): Result<ResolvedTikTok> {
        return runCatching {
            var lastError: Throwable? = null
            for (attempt in 0..2) {
                try {
                    val body = FormBody.Builder()
                        .add("url", url)
                        .add("hd", "1")
                        .build()

                    val req = Request.Builder()
                        .url("https://www.tikwm.com/api/")
                        .post(body)
                        .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36")
                        .build()

                    apiClient.newCall(req).execute().use { res ->
                        if (!res.isSuccessful) {
                            if (isTransientHttpCode(res.code)) {
                                throw TransientNetworkException("HTTP ${res.code}")
                            }
                            error("HTTP ${res.code}")
                        }
                        val raw = res.body?.string() ?: error("Empty response")
                        return@runCatching parseResolveJson(raw, url)
                    }
                } catch (e: TransientNetworkException) {
                    lastError = e
                    if (attempt < 2) Thread.sleep(1400L * (attempt + 1))
                } catch (e: IOException) {
                    lastError = e
                    if (attempt < 2) Thread.sleep(1200L * (attempt + 1))
                }
            }
            throw (lastError ?: TransientNetworkException("Resolve failed"))
        }
    }

    internal fun parseResolveJson(raw: String, sourceUrl: String): ResolvedTikTok {
        val root = JsonParser.parseString(raw).asJsonObject
        if (root.get("code")?.asInt != 0 || !root.has("data") || root.get("data").isJsonNull) {
            val msg = root.get("msg")?.asString ?: "Could not resolve video"
            val lower = msg.lowercase()
            if (lower.contains("limit") || lower.contains("frequency") || lower.contains("busy") || lower.contains("too many") || lower.contains("try again")) {
                throw TransientNetworkException(msg)
            }
            error(msg)
        }
        val d = root.getAsJsonObject("data")
        val images = allImageUrls(d)
        val firstImage = images.firstOrNull().orEmpty()
        // TikTok photo/carousel posts often include background audio (.mp3) in `play`,
        // so check `images` first before treating `play` as a video stream.
        val isPhoto = images.isNotEmpty()
        val hdPlay = d.get("hdplay")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
        val play = d.get("play")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
        val wmPlay = d.get("wmplay")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
        val videoUrl = if (isPhoto) "" else hdPlay.ifBlank { play }.ifBlank { wmPlay }
        if (videoUrl.isBlank() && !isPhoto) error("No downloadable stream found")

        val authorObj = runCatching { d.getAsJsonObject("author") }.getOrNull()
        val uniqueId = authorObj?.get("unique_id")?.takeIf { !it.isJsonNull }?.asString ?: "tiktok"
        val nickname = authorObj?.get("nickname")?.takeIf { !it.isJsonNull }?.asString ?: uniqueId
        val avatarUrl = authorObj?.get("avatar")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
        val id = d.get("id")?.takeIf { !it.isJsonNull }?.asString ?: System.currentTimeMillis().toString()
        val title = d.get("title")?.takeIf { !it.isJsonNull }?.asString?.ifBlank { "TikTok Video" } ?: "TikTok Video"
        val safeAuthor = uniqueId.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        val cover = stringField(d, "cover")
            .ifBlank { stringField(d, "origin_cover") }
            .ifBlank { firstImage }

        return ResolvedTikTok(
            id = id,
            author = "@$uniqueId",
            nickname = nickname,
            title = title,
            quality = when {
                isPhoto -> "PHOTO"
                hdPlay.isNotBlank() -> "HD"
                else -> "SD"
            },
            videoUrl = if (isPhoto) firstImage else videoUrl,
            avatarUrl = avatarUrl,
            filename = if (isPhoto) "${safeAuthor}_${id}.jpg" else "${safeAuthor}_${id}.mp4",
            sourceUrl = sourceUrl,
            cover = cover,
            watermarked = !isPhoto && hdPlay.isBlank() && play.isBlank() && wmPlay.isNotBlank(),
            images = if (isPhoto) images else emptyList()
        )
    }

    fun downloadToFile(url: String, dest: File): Boolean = downloadToFileDetailed(url, dest).success

    fun downloadToFileDetailed(url: String, dest: File): DownloadResult {
        if (dest.exists() && dest.length() > 0L) return DownloadResult(true, false)
        val partFile = File(dest.parentFile, "${dest.name}.part")
        return try {
            for (attempt in 0..1) {
                val existingBytes = if (partFile.exists()) partFile.length() else 0L
                val builder = Request.Builder()
                    .url(url)
                    .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36")
                    .header("Referer", "https://www.tiktok.com/")
                if (existingBytes > 0L) {
                    builder.header("Range", "bytes=$existingBytes-")
                }

                client.newCall(builder.build()).execute().use { res ->
                    if (res.code == 416 && existingBytes > 0L && attempt == 0) {
                        partFile.delete()
                        return@use
                    }
                    if (!res.isSuccessful) {
                        return DownloadResult(false, isTransientHttpCode(res.code))
                    }
                    val stream = res.body?.byteStream() ?: return DownloadResult(false, true)
                    val append = res.code == 206 && existingBytes > 0L
                    java.io.FileOutputStream(partFile, append).use { out ->
                        stream.copyTo(out)
                    }
                    if (partFile.exists() && partFile.length() > 0L) {
                        if (dest.exists()) dest.delete()
                        val moved = partFile.renameTo(dest)
                        if (!moved) {
                            partFile.copyTo(dest, overwrite = true)
                            partFile.delete()
                        }
                        return DownloadResult(dest.exists() && dest.length() > 0L, false)
                    }
                    return DownloadResult(false, false)
                }
            }
            DownloadResult(false, false)
        } catch (e: IOException) {
            // Keep .part file on IOException so the next attempt can resume via HTTP Range.
            DownloadResult(false, true)
        } catch (e: Exception) {
            partFile.delete()
            DownloadResult(false, false)
        }
    }

    /** True when a resolution/download failure is likely temporary (network, timeout, 5xx). */
    fun isTransientFailure(error: Throwable?): Boolean {
        var current: Throwable? = error
        var depth = 0
        while (current != null && depth < 8) {
            if (current is TransientNetworkException || current is IOException) return true
            current = current.cause
            depth++
        }
        return false
    }

    private fun isTransientHttpCode(code: Int): Boolean {
        return code >= 500 || code == 408 || code == 429
    }

    private fun stringField(obj: JsonObject?, key: String): String {
        val value = obj?.get(key) ?: return ""
        if (value.isJsonNull) return ""
        return runCatching { value.asString }.getOrDefault("")
    }

    private fun allImageUrls(data: JsonObject): List<String> {
        val images = runCatching { data.getAsJsonArray("images") }.getOrNull() ?: return emptyList()
        val out = mutableListOf<String>()
        for (element in images) {
            if (element == null || element.isJsonNull) continue
            val candidate = when {
                element.isJsonPrimitive -> runCatching { element.asString }.getOrDefault("")
                element.isJsonObject -> {
                    val obj = element.asJsonObject
                    stringField(obj, "url")
                        .ifBlank { stringField(obj, "display_image") }
                        .ifBlank { stringField(obj, "image") }
                }
                else -> ""
            }
            if (candidate.isNotBlank()) out.add(candidate)
        }
        return out
    }
}
