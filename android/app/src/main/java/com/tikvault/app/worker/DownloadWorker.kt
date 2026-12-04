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
        private const val CHANNEL_ID = "tikvault_downloads"
        private const val NOTIF_ID = 1001
    }

    override suspend fun doWork(): Result {
        val queuePath = inputData.getString(KEY_QUEUE_FILE)
        val urls = if (!queuePath.isNullOrBlank()) {
            val f = File(queuePath)
            val lines = if (f.exists()) f.readLines().map { it.trim() }.filter { it.isNotBlank() } else emptyList()
            f.delete()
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

        setForeground(createForegroundInfo(0, urls.size, "Starting download..."))

        for (url in urls) {
            if (isStopped) break

            val urlId = LinkExtractor.extractVideoId(url)
            if (urlId != null && savedIds.contains(urlId)) {
                skipped++
                done++
                reportProgress(done, urls.size, saved, skipped, failed, "Skipped duplicate")
                continue
            }

            setForeground(createForegroundInfo(done, urls.size, "Fetching ${done + 1}/${urls.size}..."))

            val resolved = TikTokApi.resolveVideo(url).getOrNull()
            if (resolved == null) {
                failed++
                done++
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
            val ok = TikTokApi.downloadToFile(resolved.videoUrl, videoFile)
            if (!ok) {
                videoFile.delete()
                failed++
                done++
                reportProgress(done, urls.size, saved, skipped, failed, "Download failed")
                continue
            }

            var avatarFileName: String? = null
            if (resolved.avatarUrl.isNotBlank()) {
                val avName = "${resolved.id}.jpg"
                val avDest = File(repo.avatarsDir, avName)
                if (TikTokApi.downloadToFile(resolved.avatarUrl, avDest)) {
                    avatarFileName = avName
                } else {
                    avDest.delete()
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
                    sizeBytes = videoFile.length()
                )
            )
            savedIds.add(resolved.id)
            saved++
            done++
            reportProgress(done, urls.size, saved, skipped, failed, "Saved ${resolved.author}")
        }

        val summary = workDataOf(
            KEY_DONE to done,
            KEY_TOTAL to urls.size,
            KEY_SAVED to saved,
            KEY_SKIPPED to skipped,
            KEY_FAILED to failed,
            KEY_CURRENT to "Done: $saved saved, $skipped skipped, $failed failed"
        )
        return Result.success(summary)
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

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(NOTIF_ID, notif)
        }
    }
}
