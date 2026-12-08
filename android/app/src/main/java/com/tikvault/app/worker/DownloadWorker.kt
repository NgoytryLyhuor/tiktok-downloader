package com.tikvault.app.worker

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.tikvault.app.data.LinkExtractor
import com.tikvault.app.data.TikTokApi
import com.tikvault.app.data.VaultRepository
import com.tikvault.app.data.VideoItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import java.io.File

class DownloadWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    companion object {
        const val KEY_URLS = "urls"
        const val KEY_QUEUE_FILE = "queue_file"
        const val KEY_DONE = "done"
        const val KEY_TOTAL = "total"
        const val KEY_SAVED = "saved"
        const val KEY_SKIPPED = "skipped"
        const val KEY_FAILED = "failed"
        const val KEY_CURRENT = "current"
        const val KEY_FAILED_FILE = "failed_file"
        const val KEY_CANCELLED = "cancelled"
        private const val CHANNEL_ID = "tikvault_downloads"
        private const val MAX_ATTEMPTS = 3
    }

    override suspend fun doWork(): Result {
        val queuePath = inputData.getString(KEY_QUEUE_FILE)
        val queueFile = queuePath?.takeIf { it.isNotBlank() }?.let { File(it) }
        val urls = if (queueFile != null) {
            val lines = runCatching {
                if (queueFile.exists()) queueFile.readLines() else emptyList()
            }.getOrDefault(emptyList())
                .map { it.trim() }
                .filter { it.isNotBlank() }
            if (lines.isEmpty()) queueFile.delete()
            lines
        } else {
            inputData.getStringArray(KEY_URLS)?.toList().orEmpty()
        }
        if (urls.isEmpty()) return Result.success()

        ensureChannel()
        val repo = VaultRepository(applicationContext.filesDir)
        val savedIds = repo.getActiveIdSet().toMutableSet()
        val savedSourceUrls = repo.getActiveSourceUrlSet().toMutableSet()
        val urlIdCache = repo.loadUrlIdCache()

        val stateMutex = Mutex()
        val resolveMutex = Mutex()
        var lastResolveAtMs = 0L
        var cacheDirtyCount = 0
        var done = 0
        var saved = 0
        var skipped = 0
        var failed = 0
        val failedUrls = mutableListOf<String>()

        try {
            setForeground(createForegroundInfo(0, urls.size, "Starting fast parallel download..."))

            val concurrency = Semaphore(3)
            coroutineScope {
                urls.map { url ->
                    async(Dispatchers.IO) {
                        concurrency.withPermit {
                            if (isStopped) return@withPermit

                            val urlId = LinkExtractor.extractVideoId(url)
                            val normKey = VaultRepository.normalizeCacheKey(url)
                            val alreadySavedLocally = stateMutex.withLock {
                                val cachedId = urlIdCache[normKey]
                                (urlId != null && savedIds.contains(urlId)) ||
                                    savedSourceUrls.contains(normKey) ||
                                    (cachedId != null && savedIds.contains(cachedId))
                            }
                            if (alreadySavedLocally) {
                                stateMutex.withLock {
                                    skipped++
                                    done++
                                    reportProgress(done, urls.size, saved, skipped, failed, "Skipped duplicate")
                                }
                                return@withPermit
                            }

                            // Pace tikwm API resolves to ~1 req/s to respect its free-tier rate limit,
                            // while up to 4 MP4 downloads still stream concurrently.
                            resolveMutex.withLock {
                                val waitMs = 1100L - (System.currentTimeMillis() - lastResolveAtMs)
                                if (waitMs > 0L) delay(waitMs)
                                lastResolveAtMs = System.currentTimeMillis()
                            }

                            val resolveResult = TikTokApi.resolveVideo(url)
                            val resolved = resolveResult.getOrNull()
                            if (resolved == null) {
                                stateMutex.withLock {
                                    failed++
                                    done++
                                    failedUrls.add(url)
                                    reportProgress(done, urls.size, saved, skipped, failed, "Failed: $url")
                                }
                                return@withPermit
                            }

                            val duplicateByResolvedId = stateMutex.withLock {
                                urlIdCache[normKey] = resolved.id
                                cacheDirtyCount++
                                if (cacheDirtyCount % 25 == 0) {
                                    repo.saveUrlIdCache(urlIdCache.toMap())
                                }
                                if (savedIds.contains(resolved.id)) {
                                    skipped++
                                    done++
                                    reportProgress(done, urls.size, saved, skipped, failed, "Skipped duplicate")
                                    true
                                } else {
                                    savedIds.add(resolved.id)
                                    savedSourceUrls.add(normKey)
                                    false
                                }
                            }
                            if (duplicateByResolvedId) return@withPermit

                            val videoFile = File(repo.videosDir, resolved.filename)
                            val download = TikTokApi.downloadToFileDetailed(resolved.videoUrl, videoFile)
                            if (!download.success) {
                                videoFile.delete()
                                stateMutex.withLock {
                                    savedIds.remove(resolved.id)
                                    failed++
                                    done++
                                    failedUrls.add(url)
                                    reportProgress(done, urls.size, saved, skipped, failed, "Download failed")
                                }
                                return@withPermit
                            }

                            val avatarName = avatarNameFor(resolved.author)
                            var avatarFileName: String? = null
                            if (resolved.avatarUrl.isNotBlank()) {
                                val avDest = File(repo.avatarsDir, avatarName)
                                if (avDest.exists() && avDest.length() > 0L) {
                                    avatarFileName = avatarName
                                } else if (TikTokApi.downloadToFile(resolved.avatarUrl, avDest)) {
                                    avatarFileName = avatarName
                                } else {
                                    avDest.delete()
                                }
                            }

                            val extraImageFiles = mutableListOf<String>()
                            if (resolved.images.size > 1) {
                                val base = resolved.filename.substringBeforeLast(".")
                                resolved.images.drop(1).forEachIndexed { idx, imgUrl ->
                                    val slideName = "${base}_slide_${idx + 1}.jpg"
                                    val slideDest = File(repo.videosDir, slideName)
                                    if (TikTokApi.downloadToFile(imgUrl, slideDest)) {
                                        extraImageFiles.add(slideName)
                                    } else {
                                        slideDest.delete()
                                    }
                                }
                            }

                            repo.upsertVideo(
                                VideoItem(
                                    id = resolved.id,
                                    author = resolved.author,
                                    nickname = resolved.nickname,
                                    title = resolved.title,
                                    quality = resolved.quality,
                                    filename = resolved.filename,
                                    avatarFile = avatarFileName,
                                    sourceUrl = resolved.sourceUrl,
                                    sizeBytes = videoFile.length(),
                                    cover = resolved.cover,
                                    avatarUrl = resolved.avatarUrl,
                                    watermarked = resolved.watermarked,
                                    extraImages = extraImageFiles
                                )
                            )

                            val progressSnapshot = stateMutex.withLock {
                                saved++
                                done++
                                val chunkSize = 50
                                val chunkTotal = ((urls.size + chunkSize - 1) / chunkSize).coerceAtLeast(1)
                                val chunkNum = ((done - 1) / chunkSize) + 1
                                val label = if (urls.size > chunkSize) {
                                    "Chunk $chunkNum/$chunkTotal • Saved ${resolved.author}"
                                } else {
                                    "Saved ${resolved.author}"
                                }
                                reportProgress(done, urls.size, saved, skipped, failed, label)
                                Triple(done, label, done % 3 == 0 || done == urls.size)
                            }
                            if (progressSnapshot.third) {
                                setForeground(createForegroundInfo(progressSnapshot.first, urls.size, progressSnapshot.second))
                            }
                        }
                    }
                }.awaitAll()
            }

            val cancelled = isStopped
            val failedFile = writeFailedFile(failedUrls)
            val current = when {
                cancelled -> "Cancelled: $saved saved, $skipped skipped, $failed failed"
                else -> "Done: $saved saved, $skipped skipped, $failed failed"
            }
            return Result.success(
                workDataOf(
                    KEY_DONE to done,
                    KEY_TOTAL to urls.size,
                    KEY_SAVED to saved,
                    KEY_SKIPPED to skipped,
                    KEY_FAILED to failed,
                    KEY_CURRENT to current,
                    KEY_FAILED_FILE to failedFile,
                    KEY_CANCELLED to cancelled
                )
            )
        } finally {
            if (cacheDirtyCount > 0) {
                repo.saveUrlIdCache(urlIdCache.toMap())
            }
            queueFile?.delete()
        }
    }

    private var lastProgressAtMs: Long = 0L

    private fun reportProgress(done: Int, total: Int, saved: Int, skipped: Int, failed: Int, current: String) {
        val now = System.currentTimeMillis()
        val finished = total > 0 && done >= total
        if (!finished && now - lastProgressAtMs < 350L) return
        lastProgressAtMs = now
        setProgressAsync(
            workDataOf(
                KEY_DONE to done,
                KEY_TOTAL to total,
                KEY_SAVED to saved,
                KEY_SKIPPED to skipped,
                KEY_FAILED to failed,
                KEY_CURRENT to current
            )
        )
        // Keep the foreground notification in sync with the latest state.
        runCatching { setForegroundAsync(createForegroundInfo(done, total, current)) }
    }

    private fun writeFailedFile(failedUrls: List<String>): String {
        if (failedUrls.isEmpty()) return ""
        return runCatching {
            val vaultDir = File(applicationContext.filesDir, "vault").apply { mkdirs() }
            val failedFile = File(vaultDir, "failed_$id.txt")
            failedFile.writeText(failedUrls.joinToString("\n"))
            failedFile.absolutePath
        }.getOrDefault("")
    }

    private fun avatarNameFor(author: String): String {
        val base = author.trim()
            .removePrefix("@")
            .replace(Regex("[^a-zA-Z0-9._-]"), "_")
            .ifBlank { "author" }
        return "$base.jpg"
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val ch = NotificationChannel(
                CHANNEL_ID,
                "Background Video Downloads",
                NotificationManager.IMPORTANCE_LOW
            )
            nm.createNotificationChannel(ch)
        }
    }

    private fun createForegroundInfo(done: Int, total: Int, text: String): ForegroundInfo {
        val notif = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("TikVault Downloading ($done/$total)")
            .setContentText(text)
            .setOngoing(true)
            .setProgress(total, done, total == 0)
            .build()

        val notificationId = id.hashCode() and 0x7fffffff
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(notificationId, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(notificationId, notif)
        }
    }
}
