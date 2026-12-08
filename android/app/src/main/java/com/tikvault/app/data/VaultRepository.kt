package com.tikvault.app.data

import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.reflect.TypeToken
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

class VaultRepository(private val rootDir: File) {
    private val vaultDir = File(rootDir, "vault").apply { mkdirs() }
    val videosDir = File(vaultDir, "videos").apply { mkdirs() }
    val avatarsDir = File(vaultDir, "avatars").apply { mkdirs() }
    private val indexFile = File(vaultDir, "vault_index.json")
    private val urlIdCacheFile = File(vaultDir, "url_id_cache.json")
    private val gson: Gson = GsonBuilder().setPrettyPrinting().create()

    companion object {
        const val SEVEN_DAYS_MS = 7L * 24L * 60L * 60L * 1000L

        fun normalizeCacheKey(rawUrl: String): String {
            val cleaned = rawUrl.trim()
                .substringBefore('#')
                .substringBefore('?')
                .trimEnd('/')
            val schemeIdx = cleaned.indexOf("://")
            if (schemeIdx <= 0) return cleaned
            val hostStart = schemeIdx + 3
            val pathStart = cleaned.indexOf('/', hostStart)
            return if (pathStart < 0) {
                cleaned.lowercase()
            } else {
                // Lowercase only scheme+host; TikTok short-link paths (e.g. ZSN12345) are case-sensitive.
                cleaned.substring(0, pathStart).lowercase() + cleaned.substring(pathStart)
            }
        }
    }

    @Synchronized
    private fun loadAllRaw(): MutableList<VideoItem> {
        if (!indexFile.exists()) return mutableListOf()
        val type = object : TypeToken<MutableList<VideoItem>>() {}.type
        return runCatching {
            val parsed = gson.fromJson<MutableList<VideoItem>>(indexFile.readText(), type) ?: mutableListOf()
            // Older JSON indexes have no cover/avatarUrl fields; Gson leaves those strings null.
            parsed.map {
                it.copy(cover = it.cover.orEmpty(), avatarUrl = it.avatarUrl.orEmpty())
            }.toMutableList()
        }.getOrDefault(mutableListOf())
    }

    @Synchronized
    private fun saveAllRaw(items: List<VideoItem>) {
        indexFile.writeText(gson.toJson(items))
    }

    @Synchronized
    fun purgeExpiredTrash(now: Long = System.currentTimeMillis()): Int {
        val items = loadAllRaw()
        val cutoff = now - SEVEN_DAYS_MS
        var removed = 0
        val kept = mutableListOf<VideoItem>()
        val removedItems = mutableListOf<VideoItem>()
        for (item in items) {
            if (item.deletedAt != null && item.deletedAt <= cutoff) {
                deleteMediaFiles(item)
                removedItems.add(item)
                removed++
            } else {
                kept.add(item)
            }
        }
        if (removed > 0) {
            removedItems.forEach { deleteAvatarIfUnused(it.avatarFile, kept) }
            saveAllRaw(kept)
        }
        return removed
    }

    @Synchronized
    fun listActiveAndTrash(now: Long = System.currentTimeMillis()): Pair<List<VideoItem>, List<VideoItem>> {
        purgeExpiredTrash(now)
        val all = loadAllRaw()
        val active = all.filter { it.deletedAt == null }.sortedByDescending { it.savedAt }
        val trash = all.filter { it.deletedAt != null }.sortedByDescending { it.deletedAt }
        return active to trash
    }

    @Synchronized
    fun listActive(now: Long = System.currentTimeMillis()): List<VideoItem> {
        purgeExpiredTrash(now)
        return loadAllRaw().filter { it.deletedAt == null }.sortedByDescending { it.savedAt }
    }

    @Synchronized
    fun listTrash(now: Long = System.currentTimeMillis()): List<VideoItem> {
        purgeExpiredTrash(now)
        return loadAllRaw().filter { it.deletedAt != null }.sortedByDescending { it.deletedAt }
    }

    @Synchronized
    fun getActiveIdSet(): Set<String> {
        return loadAllRaw().filter { it.deletedAt == null }.map { it.id }.toSet()
    }

    @Synchronized
    fun getActiveSourceUrlSet(): Set<String> {
        return loadAllRaw()
            .filter { it.deletedAt == null && it.sourceUrl.isNotBlank() }
            .map { normalizeCacheKey(it.sourceUrl) }
            .filter { it.isNotBlank() }
            .toSet()
    }

    @Synchronized
    fun loadUrlIdCache(): MutableMap<String, String> {
        if (!urlIdCacheFile.exists()) return mutableMapOf()
        val type = object : TypeToken<MutableMap<String, String>>() {}.type
        return runCatching {
            gson.fromJson<MutableMap<String, String>>(urlIdCacheFile.readText(), type) ?: mutableMapOf()
        }.getOrDefault(mutableMapOf())
    }

    @Synchronized
    fun saveUrlIdCache(cache: Map<String, String>) {
        runCatching {
            val tmp = File(vaultDir, "url_id_cache.json.tmp")
            tmp.writeText(gson.toJson(cache))
            if (!tmp.renameTo(urlIdCacheFile)) {
                tmp.copyTo(urlIdCacheFile, overwrite = true)
                tmp.delete()
            }
        }
    }

    @Synchronized
    fun upsertVideo(item: VideoItem) {
        val items = loadAllRaw()
        items.removeAll { it.id == item.id }
        items.add(item.copy(deletedAt = null))
        saveAllRaw(items)
    }

    @Synchronized
    fun toggleFavorite(id: String): Boolean {
        val items = loadAllRaw()
        var newState = false
        val updated = items.map {
            if (it.id == id) {
                newState = !it.favorite
                it.copy(favorite = newState)
            } else it
        }
        saveAllRaw(updated)
        return newState
    }

    @Synchronized
    fun softDelete(id: String, now: Long = System.currentTimeMillis()) {
        val items = loadAllRaw().map {
            if (it.id == id) it.copy(deletedAt = now) else it
        }
        saveAllRaw(items)
    }

    @Synchronized
    fun softDeleteAll(now: Long = System.currentTimeMillis()) {
        val items = loadAllRaw().map {
            if (it.deletedAt == null) it.copy(deletedAt = now) else it
        }
        saveAllRaw(items)
    }

    @Synchronized
    fun restore(id: String) {
        val items = loadAllRaw().map {
            if (it.id == id) it.copy(deletedAt = null) else it
        }
        saveAllRaw(items)
    }

    @Synchronized
    fun deleteForever(id: String) {
        val items = loadAllRaw()
        val target = items.find { it.id == id }
        val remaining = items.filterNot { it.id == id }
        target?.let {
            deleteMediaFiles(it)
            deleteAvatarIfUnused(it.avatarFile, remaining)
        }
        saveAllRaw(remaining)
    }

    private fun deleteMediaFiles(item: VideoItem) {
        File(videosDir, item.filename).delete()
        item.extraImages.forEach { File(videosDir, it).delete() }
    }

    @Synchronized
    fun trashSizeBytes(): Long {
        return loadAllRaw().filter { it.deletedAt != null }.sumOf { item ->
            File(videosDir, item.filename).length() +
                item.extraImages.sumOf { File(videosDir, it).length() }
        }
    }

    /** Permanently deletes every item in Trash. Returns the number of items removed. */
    @Synchronized
    fun emptyTrash(): Int {
        val items = loadAllRaw()
        val kept = mutableListOf<VideoItem>()
        val removedItems = mutableListOf<VideoItem>()
        for (it in items) {
            if (it.deletedAt != null) {
                deleteMediaFiles(it)
                removedItems.add(it)
            } else {
                kept.add(it)
            }
        }
        if (removedItems.isNotEmpty()) {
            removedItems.forEach { deleteAvatarIfUnused(it.avatarFile, kept) }
        }
        saveAllRaw(kept)
        return removedItems.size
    }

    fun videoFile(item: VideoItem): File = File(videosDir, item.filename)

    fun avatarFile(item: VideoItem): File? = item.avatarFile?.let { File(avatarsDir, it) }

    fun exportBackupZip(out: OutputStream, onProgress: (Int, Int) -> Unit = { _, _ -> }) {
        val active = listActive()
        ZipOutputStream(out).use { zos ->
            val writtenAvatars = mutableSetOf<String>()
            active.forEachIndexed { idx, item ->
                onProgress(idx + 1, active.size)
                val vFile = videoFile(item)
                if (vFile.exists()) {
                    zos.putNextEntry(ZipEntry("videos/${item.filename}"))
                    vFile.inputStream().use { it.copyTo(zos) }
                    zos.closeEntry()
                }
                val avFile = avatarFile(item)
                if (avFile != null && avFile.exists() && writtenAvatars.add(avFile.name)) {
                    zos.putNextEntry(ZipEntry("avatars/${avFile.name}"))
                    avFile.inputStream().use { it.copyTo(zos) }
                    zos.closeEntry()
                }
            }
            zos.putNextEntry(ZipEntry("manifest.json"))
            zos.write(gson.toJson(active).toByteArray(Charsets.UTF_8))
            zos.closeEntry()
        }
    }

    fun importBackupZip(input: InputStream, onProgress: (Int, Int) -> Unit = { _, _ -> }): Int {
        val tempDir = File(vaultDir, "restore_tmp").apply {
            deleteRecursively()
            mkdirs()
        }
        try {
            var manifestText: String? = null
            ZipInputStream(input).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    if (entry.name == "manifest.json") {
                        if (!entry.isDirectory) {
                            manifestText = zis.readBytes().toString(Charsets.UTF_8)
                        }
                    } else {
                        // Canonical-path check prevents Zip Slip ("../" or absolute entries).
                        val dest = safeEntryFile(tempDir, entry.name)
                        if (!entry.isDirectory) {
                            dest.parentFile?.mkdirs()
                            dest.outputStream().use { zis.copyTo(it) }
                        }
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }
            val json = manifestText
                ?: throw IllegalArgumentException("Invalid backup ZIP (missing manifest.json)")
            val type = object : TypeToken<List<VideoItem>>() {}.type
            val imported = (gson.fromJson<List<VideoItem>>(json, type) ?: emptyList()).map {
                it.copy(cover = it.cover.orEmpty(), avatarUrl = it.avatarUrl.orEmpty())
            }
            val existingIds = getActiveIdSet()
            var count = 0
            imported.forEachIndexed { idx, item ->
                onProgress(idx + 1, imported.size)
                if (existingIds.contains(item.id)) return@forEachIndexed
                val srcVid = resolveWithin(tempDir, "videos/${item.filename}") ?: return@forEachIndexed
                if (!srcVid.exists()) return@forEachIndexed
                val dstVid = resolveWithin(videosDir, item.filename) ?: return@forEachIndexed
                dstVid.parentFile?.mkdirs()
                srcVid.copyTo(dstVid, overwrite = true)
                item.avatarFile?.let { av ->
                    val srcAv = resolveWithin(tempDir, "avatars/$av")
                    val dstAv = resolveWithin(avatarsDir, av)
                    if (srcAv != null && dstAv != null && srcAv.exists()) {
                        dstAv.parentFile?.mkdirs()
                        srcAv.copyTo(dstAv, overwrite = true)
                    }
                }
                upsertVideo(item.copy(deletedAt = null, sizeBytes = dstVid.length()))
                count++
            }
            return count
        } finally {
            tempDir.deleteRecursively()
        }
    }

    /** Delete an avatar only when no remaining vault item still references it. */
    private fun deleteAvatarIfUnused(avatarName: String?, remainingItems: Collection<VideoItem>) {
        val name = avatarName ?: return
        if (remainingItems.any { it.avatarFile == name }) return
        File(avatarsDir, name).delete()
    }

    /** Validate a ZIP entry name and resolve it inside [baseDir]. */
    private fun safeEntryFile(baseDir: File, entryName: String): File {
        val normalized = entryName.replace('\\', '/')
        require(normalized.isNotBlank()) { "Unsafe ZIP entry (empty name)" }
        require(!normalized.startsWith("/") && !normalized.contains(':')) {
            "Unsafe ZIP entry: $entryName"
        }
        require(normalized.split('/').none { it == ".." }) {
            "Unsafe ZIP entry: $entryName"
        }
        val base = baseDir.canonicalFile
        val target = File(baseDir, normalized).canonicalFile
        require(target != base && target.path.startsWith(base.path + File.separator)) {
            "Unsafe ZIP entry: $entryName"
        }
        return target
    }

    /** Resolve a manifest-provided relative path, or return null when it escapes [baseDir]. */
    private fun resolveWithin(baseDir: File, relative: String): File? {
        if (relative.isBlank()) return null
        return try {
            val base = baseDir.canonicalFile
            val target = File(baseDir, relative).canonicalFile
            if (target != base && target.path.startsWith(base.path + File.separator)) target else null
        } catch (e: IOException) {
            null
        }
    }
}
