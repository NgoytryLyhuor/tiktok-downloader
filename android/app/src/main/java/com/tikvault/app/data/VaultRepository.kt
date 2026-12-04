package com.tikvault.app.data

import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.reflect.TypeToken
import java.io.File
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
    private val gson: Gson = GsonBuilder().setPrettyPrinting().create()

    companion object {
        const val SEVEN_DAYS_MS = 7L * 24L * 60L * 60L * 1000L
    }

    @Synchronized
    private fun loadAllRaw(): MutableList<VideoItem> {
        if (!indexFile.exists()) return mutableListOf()
        val type = object : TypeToken<MutableList<VideoItem>>() {}.type
        return runCatching {
            gson.fromJson<MutableList<VideoItem>>(indexFile.readText(), type) ?: mutableListOf()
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
        for (item in items) {
            if (item.deletedAt != null && item.deletedAt <= cutoff) {
                File(videosDir, item.filename).delete()
                item.avatarFile?.let { File(avatarsDir, it).delete() }
                removed++
            } else {
                kept.add(item)
            }
        }
        if (removed > 0) saveAllRaw(kept)
        return removed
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
        target?.let {
            File(videosDir, it.filename).delete()
            it.avatarFile?.let { av -> File(avatarsDir, av).delete() }
        }
        saveAllRaw(items.filterNot { it.id == id })
    }

    @Synchronized
    fun emptyTrash() {
        val items = loadAllRaw()
        val kept = mutableListOf<VideoItem>()
        for (it in items) {
            if (it.deletedAt != null) {
                File(videosDir, it.filename).delete()
                it.avatarFile?.let { av -> File(avatarsDir, av).delete() }
            } else {
                kept.add(it)
            }
        }
        saveAllRaw(kept)
    }

    fun videoFile(item: VideoItem): File = File(videosDir, item.filename)

    fun avatarFile(item: VideoItem): File? = item.avatarFile?.let { File(avatarsDir, it) }

    fun exportBackupZip(out: OutputStream, onProgress: (Int, Int) -> Unit = { _, _ -> }) {
        val active = listActive()
        ZipOutputStream(out).use { zos ->
            active.forEachIndexed { idx, item ->
                onProgress(idx + 1, active.size)
                val vFile = videoFile(item)
                if (vFile.exists()) {
                    zos.putNextEntry(ZipEntry("videos/${item.filename}"))
                    vFile.inputStream().use { it.copyTo(zos) }
                    zos.closeEntry()
                }
                val avFile = avatarFile(item)
                if (avFile != null && avFile.exists()) {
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

    fun importBackupZip(input: InputStream): Int {
        val tempDir = File(vaultDir, "restore_tmp").apply {
            deleteRecursively()
            mkdirs()
        }
        var manifestText: String? = null
        ZipInputStream(input).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                if (!entry.isDirectory) {
                    if (entry.name == "manifest.json") {
                        manifestText = zis.readBytes().toString(Charsets.UTF_8)
                    } else {
                        val dest = File(tempDir, entry.name)
                        dest.parentFile?.mkdirs()
                        dest.outputStream().use { zis.copyTo(it) }
                    }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
        val json = manifestText ?: run {
            tempDir.deleteRecursively()
            throw IllegalArgumentException("Invalid backup ZIP (missing manifest.json)")
        }
        val type = object : TypeToken<List<VideoItem>>() {}.type
        val imported = gson.fromJson<List<VideoItem>>(json, type) ?: emptyList()
        val existingIds = getActiveIdSet()
        var count = 0
        for (item in imported) {
            if (existingIds.contains(item.id)) continue
            val srcVid = File(tempDir, "videos/${item.filename}")
            if (!srcVid.exists()) continue
            val dstVid = File(videosDir, item.filename)
            srcVid.copyTo(dstVid, overwrite = true)
            item.avatarFile?.let { av ->
                val srcAv = File(tempDir, "avatars/$av")
                if (srcAv.exists()) srcAv.copyTo(File(avatarsDir, av), overwrite = true)
            }
            upsertVideo(item.copy(deletedAt = null, sizeBytes = dstVid.length()))
            count++
        }
        tempDir.deleteRecursively()
        return count
    }
}
