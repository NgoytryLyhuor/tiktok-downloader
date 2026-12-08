package com.tikvault.app.data

import java.util.Locale

enum class SortMode(val label: String) {
    NEWEST("Newest"),
    OLDEST("Oldest"),
    AUTHOR("Author"),
    LARGEST("Largest");

    fun next(): SortMode = values()[(ordinal + 1) % values().size]
}

object SavedFilter {
    fun apply(
        items: List<VideoItem>,
        trashMode: Boolean,
        favOnly: Boolean,
        query: String,
        sortMode: SortMode
    ): List<VideoItem> {
        val q = query.trim().lowercase(Locale.ROOT)
        val filtered = items.filter { item ->
            if (!trashMode && favOnly && !item.favorite) return@filter false
            if (q.isNotBlank()) {
                val hay = "${item.author} ${item.nickname} ${item.title}".lowercase(Locale.ROOT)
                if (!hay.contains(q)) return@filter false
            }
            true
        }
        return when (sortMode) {
            SortMode.NEWEST -> filtered.sortedWith(
                compareByDescending<VideoItem> { it.savedAt }.thenByDescending { it.id }
            )
            SortMode.OLDEST -> filtered.sortedWith(
                compareBy<VideoItem> { it.savedAt }.thenBy { it.id }
            )
            SortMode.AUTHOR -> filtered.sortedWith(
                compareBy<VideoItem> { it.author.lowercase(Locale.ROOT) }
                    .thenByDescending { it.savedAt }
                    .thenByDescending { it.id }
            )
            SortMode.LARGEST -> filtered.sortedWith(
                compareByDescending<VideoItem> { it.sizeBytes }.thenByDescending { it.savedAt }
            )
        }
    }
}
