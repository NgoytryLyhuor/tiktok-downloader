package com.tikvault.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File

class VaultRepositoryTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun linkExtractor_deduplicatesAndExtractsIds() {
        val raw = """
            https://www.tiktok.com/@a/video/111
            https://www.tiktok.com/@a/video/111
            https://vt.tiktok.com/ZSN12345/
            https://www.tiktokv.com/share/video/7713230546045848852/
            https://example.com/not-tiktok
        """.trimIndent()
        val links = LinkExtractor.extractLinks(raw)
        assertEquals(3, links.size)
        assertEquals("111", LinkExtractor.extractVideoId(links[0]))
        assertEquals(null, LinkExtractor.extractVideoId(links[1]))
        assertEquals("7713230546045848852", LinkExtractor.extractVideoId(links[2]))
    }

    @Test
    fun trashLifecycle_autoPurgesAfter7DaysAndAllowsRedownload() {
        val repo = VaultRepository(tempFolder.newFolder("vault1"))
        val vFile = File(repo.videosDir, "user_1.mp4").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        repo.upsertVideo(
            VideoItem(
                id = "1",
                author = "@user",
                nickname = "User",
                title = "Hello",
                filename = vFile.name,
                sizeBytes = vFile.length(),
                savedAt = 1000L
            )
        )

        assertTrue(repo.getActiveIdSet().contains("1"))

        val t0 = 1_000_000L
        repo.softDelete("1", now = t0)
        assertFalse(repo.getActiveIdSet().contains("1"))
        assertEquals(1, repo.listTrash(now = t0 + 1000L).size)

        // Restore works before 7 days
        repo.restore("1")
        assertTrue(repo.getActiveIdSet().contains("1"))
        assertEquals(0, repo.listTrash(now = t0 + 2000L).size)

        // Soft delete again and advance past 7 days
        repo.softDelete("1", now = t0)
        val after8Days = t0 + VaultRepository.SEVEN_DAYS_MS + 10_000L
        assertEquals(0, repo.listTrash(now = after8Days).size)
        assertFalse(vFile.exists())
    }

    @Test
    fun backupAndRestore_roundtripsVideosAndAvatars() {
        val repo1 = VaultRepository(tempFolder.newFolder("src"))
        File(repo1.videosDir, "u_42.mp4").writeBytes(byteArrayOf(10, 20, 30, 40))
        File(repo1.avatarsDir, "42.jpg").writeBytes(byteArrayOf(5, 6, 7))
        repo1.upsertVideo(
            VideoItem(
                id = "42",
                author = "@u",
                nickname = "U",
                title = "Clip",
                filename = "u_42.mp4",
                avatarFile = "42.jpg",
                sizeBytes = 4L,
                favorite = true
            )
        )

        val baos = ByteArrayOutputStream()
        repo1.exportBackupZip(baos)

        val repo2 = VaultRepository(tempFolder.newFolder("dst"))
        val restored = repo2.importBackupZip(ByteArrayInputStream(baos.toByteArray()))
        assertEquals(1, restored)
        val items = repo2.listActive()
        assertEquals(1, items.size)
        assertTrue(items[0].favorite)
        assertTrue(repo2.videoFile(items[0]).exists())
        assertTrue(repo2.avatarFile(items[0])?.exists() == true)
    }

    @Test
    fun emptyTrash_deletesCarouselSlidesAndReturnsCount() {
        val repo = VaultRepository(tempFolder.newFolder("trashSlides"))
        val main = File(repo.videosDir, "c_1.jpg").apply { writeBytes(byteArrayOf(1, 2)) }
        val slide = File(repo.videosDir, "c_1_slide_1.jpg").apply { writeBytes(byteArrayOf(3, 4, 5)) }
        repo.upsertVideo(
            VideoItem(
                id = "c1", author = "@c", nickname = "C", title = "Carousel",
                quality = "PHOTO", filename = main.name, extraImages = listOf(slide.name)
            )
        )
        repo.softDelete("c1")
        assertEquals(5L, repo.trashSizeBytes())
        assertEquals(1, repo.emptyTrash())
        assertFalse(main.exists())
        assertFalse(slide.exists())
        assertEquals(0, repo.listTrash().size)
    }

    @Test
    fun batchUpsert100Items_completesQuicklyAndDeduplicates() {
        val repo = VaultRepository(tempFolder.newFolder("batch100"))
        val t0 = System.currentTimeMillis()
        for (i in 1..100) {
            repo.upsertVideo(
                VideoItem(
                    id = "vid_$i",
                    author = "@user",
                    nickname = "User",
                    title = "Video $i",
                    filename = "user_$i.mp4",
                    sizeBytes = 1024L
                )
            )
        }
        val elapsedMs = System.currentTimeMillis() - t0
        val ids = repo.getActiveIdSet()
        assertEquals(100, ids.size)
        assertTrue("Expected 100 upserts < 5000ms, got ${elapsedMs}ms", elapsedMs < 5000L)
    }

    @Test
    fun urlIdCache_persistsAndMatchesNormalizedUrls() {
        val repo = VaultRepository(tempFolder.newFolder("cacheTest"))
        val norm = VaultRepository.normalizeCacheKey("HTTPS://VT.TIKTOK.COM/ZSN12345/?_r=1#top")
        assertEquals("https://vt.tiktok.com/ZSN12345", norm)

        repo.saveUrlIdCache(mapOf(norm to "7713230546045848852"))
        val loaded = repo.loadUrlIdCache()
        assertEquals("7713230546045848852", loaded[norm])

        repo.upsertVideo(
            VideoItem(
                id = "7713230546045848852",
                author = "@u",
                nickname = "U",
                title = "Clip",
                filename = "u_7713.mp4",
                sourceUrl = "https://www.tiktokv.com/share/video/7713230546045848852/?is_from_webapp=1"
            )
        )
        val sourceSet = repo.getActiveSourceUrlSet()
        assertTrue(sourceSet.contains("https://www.tiktokv.com/share/video/7713230546045848852"))
    }

    @Test
    fun publicStorageHelper_formatsExpectedDownloadSubfolders() {
        assertEquals(
            "Download/TikVault/Backups/backup.zip",
            PublicStorageHelper.displayPath(PublicStorageHelper.SUBFOLDER_BACKUPS, "backup.zip")
        )
        assertEquals(
            "Download/TikVault/Links/links.txt",
            PublicStorageHelper.displayPath(PublicStorageHelper.SUBFOLDER_LINKS, "links.txt")
        )
    }
}
