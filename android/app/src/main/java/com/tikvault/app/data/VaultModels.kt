package com.tikvault.app.data

data class VideoItem(
    val id: String,
    val author: String,
    val nickname: String,
    val title: String,
    val quality: String = "HD",
    val filename: String,
    val avatarFile: String? = null,
    val sourceUrl: String = "",
    val sizeBytes: Long = 0L,
    val favorite: Boolean = false,
    val savedAt: Long = System.currentTimeMillis(),
    val deletedAt: Long? = null
)

data class ResolvedTikTok(
    val id: String,
    val author: String,
    val nickname: String,
    val title: String,
    val quality: String,
    val videoUrl: String,
    val avatarUrl: String,
    val filename: String,
    val sourceUrl: String
)

object LinkExtractor {
    private val URL_REGEX = Regex("""https?://[^\s"'<>]+tiktok\.com[^\s"'<>]*""", RegexOption.IGNORE_CASE)
    private val VIDEO_ID_REGEX = Regex("""/video/(\d+)""")

    fun extractLinks(raw: String): List<String> {
        return URL_REGEX.findAll(raw).map { it.value.trim() }.distinct().toList()
    }

    fun extractVideoId(url: String): String? {
        return VIDEO_ID_REGEX.find(url)?.groupValues?.getOrNull(1)
    }
}
