package com.tikvault.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.lifecycle.lifecycleScope
import com.tikvault.app.data.PublicStorageHelper
import com.tikvault.app.data.VaultRepository
import com.tikvault.app.databinding.ActivitySettingsBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class SettingsActivity : AppCompatActivity() {

    companion object {
        const val PREFS_THEME = "tikvault_theme_prefs"
        const val KEY_DARK_MODE = "dark_mode"
        const val KEY_WIFI_ONLY = "wifi_only"

        fun isWifiOnly(context: Context): Boolean =
            context.getSharedPreferences(PREFS_THEME, Context.MODE_PRIVATE).getBoolean(KEY_WIFI_ONLY, false)

        fun applySavedTheme(context: Context) {
            val prefs = context.getSharedPreferences(PREFS_THEME, Context.MODE_PRIVATE)
            val dark = prefs.getBoolean(KEY_DARK_MODE, true)
            val target = if (dark) AppCompatDelegate.MODE_NIGHT_YES else AppCompatDelegate.MODE_NIGHT_NO
            if (AppCompatDelegate.getDefaultNightMode() != target) {
                AppCompatDelegate.setDefaultNightMode(target)
            }
        }
    }

    private lateinit var binding: ActivitySettingsBinding
    private lateinit var repo: VaultRepository

    private val backupLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip")
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        lifecycleScope.launch {
            setBackupBusy(true, "Preparing backup...", 0, 1)
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    contentResolver.openOutputStream(uri)?.use { out ->
                        repo.exportBackupZip(out) { done, total ->
                            runOnUiThread {
                                setBackupBusy(true, "Backing up $done / $total...", done, total)
                            }
                        }
                    } ?: error("Could not open destination file")
                }
            }
            if (result.isSuccess) {
                setBackupBusy(false, "Backup complete!", 100, 100)
                Toast.makeText(this@SettingsActivity, "Backup saved!", Toast.LENGTH_SHORT).show()
            } else {
                setBackupBusy(false, "Backup failed: ${result.exceptionOrNull()?.message}", 0, 1)
            }
        }
    }

    private val restoreLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        lifecycleScope.launch {
            setBackupBusy(true, "Reading backup ZIP...", 0, 1)
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    contentResolver.openInputStream(uri)?.use { input ->
                        repo.importBackupZip(input) { done, total ->
                            runOnUiThread {
                                setBackupBusy(true, "Restoring $done / $total...", done, total)
                            }
                        }
                    } ?: 0
                }
            }
            if (result.isSuccess) {
                val restored = result.getOrDefault(0)
                setBackupBusy(false, "Restored $restored new video(s)!", 100, 100)
                refreshSummary()
                Toast.makeText(this@SettingsActivity, "Restored $restored video(s)", Toast.LENGTH_SHORT).show()
            } else {
                setBackupBusy(false, "Restore failed: ${result.exceptionOrNull()?.message}", 0, 1)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        applySavedTheme(this)
        super.onCreate(savedInstanceState)
        binding = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        repo = VaultRepository(filesDir)
        binding.settingsBackBtn.setOnClickListener { finish() }

        val prefs = getSharedPreferences(PREFS_THEME, MODE_PRIVATE)
        val isDark = prefs.getBoolean(KEY_DARK_MODE, true)
        binding.darkModeSwitch.isChecked = isDark
        binding.themeModeSubtitle.text = if (isDark) "Dark theme enabled" else "Light theme enabled"

        binding.darkModeSwitch.setOnCheckedChangeListener { _, checked ->
            prefs.edit().putBoolean(KEY_DARK_MODE, checked).apply()
            binding.themeModeSubtitle.text = if (checked) "Dark theme enabled" else "Light theme enabled"
            AppCompatDelegate.setDefaultNightMode(
                if (checked) AppCompatDelegate.MODE_NIGHT_YES else AppCompatDelegate.MODE_NIGHT_NO
            )
        }

        binding.settingsBackupBtn.setOnClickListener {
            val active = repo.listActive()
            if (active.isEmpty()) {
                Toast.makeText(this, "No saved videos to backup.", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val dateStr = SimpleDateFormat("yyyy-MM-dd_HHmm", Locale.US).format(Date())
            val filename = "tikvault_backup_$dateStr.zip"
            lifecycleScope.launch {
                setBackupBusy(true, "Preparing backup...", 0, 1)
                val result = withContext(Dispatchers.IO) {
                    PublicStorageHelper.saveToDownloadsFolder(
                        this@SettingsActivity,
                        PublicStorageHelper.SUBFOLDER_BACKUPS,
                        filename,
                        "application/zip"
                    ) { out ->
                        repo.exportBackupZip(out) { done, total ->
                            runOnUiThread {
                                setBackupBusy(true, "Backing up $done / $total...", done, total)
                            }
                        }
                    }
                }
                val savedPath = result.getOrNull()
                if (savedPath != null) {
                    setBackupBusy(false, "Saved to $savedPath", 100, 100)
                    Toast.makeText(this@SettingsActivity, "Saved to $savedPath", Toast.LENGTH_LONG).show()
                } else {
                    setBackupBusy(false, "Backup failed: ${result.exceptionOrNull()?.message}", 0, 1)
                }
            }
        }

        binding.settingsRestoreBtn.setOnClickListener {
            restoreLauncher.launch(arrayOf("application/zip"))
        }

        binding.checkUpdateBtn.setOnClickListener { checkForAppUpdate() }
        bindVersionInfo()

        val wifiOnly = prefs.getBoolean(KEY_WIFI_ONLY, false)
        binding.wifiOnlySwitch.isChecked = wifiOnly
        updateWifiSubtitle(wifiOnly)
        binding.wifiOnlySwitch.setOnCheckedChangeListener { _, checked ->
            prefs.edit().putBoolean(KEY_WIFI_ONLY, checked).apply()
            updateWifiSubtitle(checked)
            Toast.makeText(this, if (checked) "New downloads will wait for Wi-Fi" else "Downloads can use mobile data", Toast.LENGTH_SHORT).show()
        }

        binding.emptyTrashBtn.setOnClickListener {
            val count = repo.listTrash().size
            if (count == 0) {
                Toast.makeText(this, "Trash is already empty.", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            android.app.AlertDialog.Builder(this)
                .setTitle("Empty Trash?")
                .setMessage("Permanently delete $count item(s) in Trash? This cannot be undone.")
                .setPositiveButton("Delete Forever") { _, _ ->
                    lifecycleScope.launch {
                        val removed = withContext(Dispatchers.IO) { repo.emptyTrash() }
                        Toast.makeText(this@SettingsActivity, "Deleted $removed item(s) forever", Toast.LENGTH_SHORT).show()
                        refreshSummary()
                    }
                }
                .setNegativeButton("Cancel", null)
                .show()
        }

        binding.settingsRoadmapText.text = """
            • Biometric / PIN App Lock — Lock private vault on app open.
            • Export selected videos to Download/TikVault/Exports/.
        """.trimIndent()

        binding.settingsChangelogText.text = """
            v1.5.0 (Current)
            • Long-press 2x Speed: Hold any playing video in Watch Feed for 2x playback speed; release to return to 1x.
            • Per-Creator Folders: Tap "Creators" in Saved to browse and filter videos grouped by creator.
            • Auto-Scroll Carousel Slides: Multi-photo posts auto-advance every ~2.2s and pause when you swipe.
            • Download/TikVault/ Folders: Backups save directly to Download/TikVault/Backups/ and exported .txt links save to Download/TikVault/Links/ while keeping your main vault private.

            v1.4.0 build 48+ (2026-12-08)
            - Version info: Settings now shows app version name + build number inside the APK.
            - Stability fix: resolved Download screen build crash ("unresolved b references") and restored APK build.
            - Feed fix: deleting a video no longer leaves a black screen; next video reattaches/plays safely.
            - Download fix: TXT picker fallback added (OpenDocument -> GetContent) and real error shown instead of false "no file picker".
            - Download fix: app reattaches to running background download job after reopen (notification/UI stay in sync).
            - Smoothness: Saved library loads off main thread; search is debounced (less lag while typing).
            - Smoothness: download progress/notification updates throttled to reduce UI churn.
            - Performance: faster big-batch imports with pre-scan (skip already-saved/known links before queueing).
            - Performance: persistent sourceUrl -> videoId cache so re-uploaded TXT lists skip faster next time.
            - Performance: dedupe repeated links during pre-scan.
            - Data safety: atomic URL-cache save (temp file + rename).
            - Data saving: HTTP Range resume for interrupted downloads (.part) to avoid re-downloading from 0.

            v1.0.0 build 45
            - Android CI build fix (compile stability after smoothness patch).

            v1.0.0 build 44
            - Smoothness pass: UI/background handling improvements for library, download progress, and feed playback.

            v1.0.0 build 39
            - Feed UI polish: improved feed button layout and added Delete action in Feed.

            v1.0.0 build 38
            - Multi-photo swipe in feed, Wi-Fi only downloads option, and Empty Trash Now.

            v1.0.0 build 35-36
            - 15-feature batch: retry/cancel/queue status, photo/carousel support, thumbnails/grid/list, bulk actions/export/share,
              sort/filters, avatar dedupe, playback resume, shuffle/auto-next, zip-slip guard, backup metadata parity,
              grabber reliability, watermark honesty, stable signing/versioning setup.

            v1.0.0 build 33-34
            - Feed UI declutter (caption toggle) and OPPO/edge-to-edge inset handling fixes.

            v1.0.0 build 32
            - Android CI setup fix (GitHub Actions build pipeline).

            v1.0.0 build 31
            - Parallel 4x download speed test build.

            v1.0.0 build 28-30
            - Package name refactor (com.example -> com.tikvault), launcher icon, and Play Store/internal testing setup.

            v1.0.0 build 27 and earlier
            - Initial TikVault app foundation: download queue, offline vault, feed/player, browser grabber, backup/restore, settings.
        """.trimIndent()

        refreshSummary()
    }

    private fun bindVersionInfo() {
        val pkgInfo = runCatching { packageManager.getPackageInfo(packageName, 0) }.getOrNull()
        val versionName = pkgInfo?.versionName ?: "1.0.0"
        val versionCode = if (android.os.Build.VERSION.SDK_INT >= 28) {
            pkgInfo?.longVersionCode ?: 0L
        } else {
            @Suppress("DEPRECATION")
            (pkgInfo?.versionCode ?: 0).toLong()
        }
        binding.settingsVersionText.text = "Version $versionName (build $versionCode) • ${packageName}"
    }

    private fun checkForAppUpdate() {
        val pkgInfo = runCatching { packageManager.getPackageInfo(packageName, 0) }.getOrNull()
        val currentCode = if (android.os.Build.VERSION.SDK_INT >= 28) {
            pkgInfo?.longVersionCode ?: 1L
        } else {
            @Suppress("DEPRECATION")
            (pkgInfo?.versionCode ?: 1).toLong()
        }
        binding.checkUpdateBtn.isEnabled = false
        binding.updateStatusText.text = "Checking GitHub for updates (current build #$currentCode)..."

        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val client = okhttp3.OkHttpClient()
                    val req = okhttp3.Request.Builder()
                        .url("https://api.github.com/repos/NgoytryLyhuor/tiktok-downloader/actions/runs?branch=main&status=success&per_page=1")
                        .header("Accept", "application/vnd.github+json")
                        .build()
                    client.newCall(req).execute().use { res ->
                        if (!res.isSuccessful) error("HTTP ${res.code}")
                        val raw = res.body?.string().orEmpty()
                        val root = com.google.gson.JsonParser.parseString(raw).asJsonObject
                        val runs = root.getAsJsonArray("workflow_runs")
                        val latest = runs?.firstOrNull()?.asJsonObject ?: error("No builds found")
                        val runNumber = latest.get("run_number")?.asLong ?: 0L
                        val htmlUrl = latest.get("html_url")?.asString.orEmpty()
                        Pair(2L + runNumber, htmlUrl)
                    }
                }
            }
            binding.checkUpdateBtn.isEnabled = true
            val pair = result.getOrNull()
            if (pair == null) {
                binding.updateStatusText.text = "Update check failed: ${result.exceptionOrNull()?.message}"
                return@launch
            }
            val (latestCode, url) = pair
            if (latestCode > currentCode && url.isNotBlank()) {
                binding.updateStatusText.text = "New build #$latestCode available! Opening download page..."
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
            } else {
                binding.updateStatusText.text = "You are on the latest build (#$currentCode)."
            }
        }
    }

    private fun updateWifiSubtitle(wifiOnly: Boolean) {
        binding.wifiOnlySubtitle.text = if (wifiOnly) "Downloads wait for Wi-Fi (saves mobile data)" else "Downloads use Wi-Fi or mobile data"
    }

    private fun refreshSummary() {
        val active = repo.listActive()
        val mb = active.sumOf { it.sizeBytes } / (1024.0 * 1024.0)
        binding.backupVaultSummary.text = String.format("%d video(s) • %.1f MB ready to backup", active.size, mb)
        val trashCount = repo.listTrash().size
        val trashMb = repo.trashSizeBytes() / (1024.0 * 1024.0)
        binding.trashSummaryText.text = if (trashCount == 0) {
            "Trash is empty"
        } else {
            String.format("%d item(s) • %.1f MB • auto-deletes after 7 days", trashCount, trashMb)
        }
        binding.emptyTrashBtn.isEnabled = trashCount > 0
    }

    private fun setBackupBusy(busy: Boolean, text: String, done: Int, total: Int) {
        binding.settingsBackupBtn.isEnabled = !busy
        binding.settingsRestoreBtn.isEnabled = !busy
        binding.backupProgressBar.visibility = View.VISIBLE
        binding.backupProgressText.visibility = View.VISIBLE
        binding.backupProgressBar.max = total.coerceAtLeast(1)
        binding.backupProgressBar.progress = done.coerceIn(0, total.coerceAtLeast(1))
        binding.backupProgressText.text = text
    }
}
