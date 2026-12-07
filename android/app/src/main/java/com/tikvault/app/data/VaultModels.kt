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
    val deletedAt: Long? = null,
    val cover: String = "",
    val avatarUrl: String = "",
    val watermarked: Boolean = false,
    val extraImages: List<String> = emptyList()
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
    val sourceUrl: String,
    val cover: String = "",
    val watermarked: Boolean = false,
    val images: List<String> = emptyList()
)

object LinkExtractor {
    private val URL_REGEX = Regex("""https?://[^\s"'<>]+tiktokv?\.com[^\s"'<>]*""", RegexOption.IGNORE_CASE)
    private val VIDEO_ID_REGEX = Regex("""/(?:video|photo)/(\d+)""")

    fun extractLinks(raw: String): List<String> {
        return URL_REGEX.findAll(raw).map { it.value.trim() }.distinct().toList()
    }

    fun extractVideoId(url: String): String? {
        return VIDEO_ID_REGEX.find(url)?.groupValues?.getOrNull(1)
    }
}
