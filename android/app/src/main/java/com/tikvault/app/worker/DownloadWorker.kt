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
import kotlinx.coroutines.delay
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

        var done = 0
        var saved = 0
        var skipped = 0
        var failed = 0
        var transientFailure = false
        var keepQueueFileForRetry = false
        val failedUrls = mutableListOf<String>()

        try {
            runCatching { setForeground(createForegroundInfo(0, urls.size, "Starting download...")) }

            for (url in urls) {
                if (isStopped) break

                val urlId = LinkExtractor.extractVideoId(url)
                if (urlId != null && savedIds.contains(urlId)) {
                    skipped++
                    done++
                    reportProgress(done, urls.size, saved, skipped, failed, "Skipped duplicate")
                    continue
                }

                runCatching { setForeground(createForegroundInfo(done, urls.size, "Fetching ${done + 1}/${urls.size}...")) }

                val resolveResult = TikTokApi.resolveVideo(url)
                val resolved = resolveResult.getOrNull()
                if (resolved == null) {
                    failed++
                    done++
                    failedUrls.add(url)
                    if (TikTokApi.isTransientFailure(resolveResult.exceptionOrNull())) {
                        transientFailure = true
                    }
                    reportProgress(done, urls.size, saved, skipped, failed, "Failed: $url")
                    continue
                }

                if (savedIds.contains(resolved.id)) {
                    skipped++
                    done++
                    reportProgress(done, urls.size, saved, skipped, failed, "Skipped duplicate")
                    continue
                }

                val videoFile = File(repo.videosDir, resolved.filename)
                val download = TikTokApi.downloadToFileDetailed(resolved.videoUrl, videoFile)
                if (!download.success) {
                    videoFile.delete()
                    failed++
                    done++
                    failedUrls.add(url)
                    if (download.transient) transientFailure = true
                    reportProgress(done, urls.size, saved, skipped, failed, "Download failed")
                    continue
                }

                val avatarName = avatarNameFor(resolved.author)
                var avatarFileName: String? = null
                if (resolved.avatarUrl.isNotBlank()) {
                    val avDest = File(repo.avatarsDir, avatarName)
                    if (avDest.exists() && avDest.length() > 0L) {
                        // Reuse the author-based avatar (deduped across videos from the same author).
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
                savedIds.add(resolved.id)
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
                if (urls.size > 5 && done < urls.size && !isStopped) {
                    delay(if (done % chunkSize == 0) 1500L else 350L)
                }
            }

            val cancelled = isStopped
            val willRetry = transientFailure && !cancelled && saved == 0 && skipped == 0 && urls.size <= 5 && runAttemptCount < MAX_ATTEMPTS - 1
            if (willRetry) {
                keepQueueFileForRetry = true
                reportProgress(
                    done,
                    urls.size,
                    saved,
                    skipped,
                    failed,
                    "Retrying (${runAttemptCount + 2}/$MAX_ATTEMPTS)..."
                )
                return Result.retry()
            }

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
            if (!keepQueueFileForRetry) queueFile?.delete()
        }
    }

    private fun reportProgress(done: Int, total: Int, saved: Int, skipped: Int, failed: Int, current: String) {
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
