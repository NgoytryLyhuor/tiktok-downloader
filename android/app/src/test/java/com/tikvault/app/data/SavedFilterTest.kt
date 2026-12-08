package com.tikvault.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SavedFilterTest {

    private val items = listOf(
        VideoItem(id = "1", author = "@zoe", nickname = "Zoe", title = "Dance clip", filename = "1.mp4", sizeBytes = 500L, favorite = false, savedAt = 100L),
        VideoItem(id = "2", author = "@alice", nickname = "Alice", title = "Sunset view", filename = "2.mp4", sizeBytes = 3000L, favorite = true, savedAt = 300L),
        VideoItem(id = "3", author = "@bob", nickname = "Bobby", title = "Funny cat", filename = "3.mp4", sizeBytes = 1500L, favorite = true, savedAt = 200L)
    )

    @Test
    fun sortModes_orderDeterministically() {
        assertEquals(listOf("2", "3", "1"), SavedFilter.apply(items, false, false, "", SortMode.NEWEST).map { it.id })
        assertEquals(listOf("1", "3", "2"), SavedFilter.apply(items, false, false, "", SortMode.OLDEST).map { it.id })
        assertEquals(listOf("2", "3", "1"), SavedFilter.apply(items, false, false, "", SortMode.AUTHOR).map { it.id })
        assertEquals(listOf("2", "3", "1"), SavedFilter.apply(items, false, false, "", SortMode.LARGEST).map { it.id })
    }

    @Test
    fun favOnly_filtersInActiveModeAndIsIgnoredInTrashMode() {
        val activeFavs = SavedFilter.apply(items, trashMode = false, favOnly = true, query = "", sortMode = SortMode.NEWEST)
        assertEquals(listOf("2", "3"), activeFavs.map { it.id })

        val trashAll = SavedFilter.apply(items, trashMode = true, favOnly = true, query = "", sortMode = SortMode.NEWEST)
        assertEquals(listOf("2", "3", "1"), trashAll.map { it.id })
    }

    @Test
    fun search_matchesAuthorNicknameAndTitleCaseInsensitively() {
        assertEquals(listOf("3"), SavedFilter.apply(items, false, false, "  BOBBY ", SortMode.NEWEST).map { it.id })
        assertEquals(listOf("2"), SavedFilter.apply(items, false, false, "sunset", SortMode.NEWEST).map { it.id })
        assertEquals(listOf("1"), SavedFilter.apply(items, false, false, "@ZOE", SortMode.NEWEST).map { it.id })
        assertTrue(SavedFilter.apply(items, false, false, "nomatch", SortMode.NEWEST).isEmpty())
    }

    @Test
    fun combinedFavAndSearch_returnsExactSubsetSorted() {
        val res = SavedFilter.apply(items, trashMode = false, favOnly = true, query = "cat", sortMode = SortMode.LARGEST)
        assertEquals(listOf("3"), res.map { it.id })
    }
}
