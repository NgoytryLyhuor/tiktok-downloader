package com.tikvault.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.tikvault.app.data.LinkExtractor
import com.tikvault.app.databinding.ActivityMainBinding
import com.tikvault.app.ui.DownloadFragment
import com.tikvault.app.ui.SavedFragment
import com.tikvault.app.ui.TikTokBrowserFragment
import com.tikvault.app.worker.DownloadWorker
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit

class MainActivity : AppCompatActivity() {

    companion object {
        const val DOWNLOAD_UNIQUE_WORK = "tikvault_download_batch"
    }

    private lateinit var binding: ActivityMainBinding
    private val downloadFragment = DownloadFragment()
    private val browserFragment = TikTokBrowserFragment()
    private val savedFragment = SavedFragment()

    /** The most recently enqueued batch, for queue/progress UI. */
    var lastWorkId: UUID? = null

    /** True after [cancelDownload] until the next batch is enqueued. */
    var lastDownloadCancelled: Boolean = false
        private set

    private val notifLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {}

    override fun onCreate(savedInstanceState: Bundle?) {
        SettingsActivity.applySavedTheme(this)
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.settingsIconBtn.setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }

        if (savedInstanceState == null) {
            switchFragment(downloadFragment)
        }

        binding.bottomNav.setOnItemSelectedListener { item ->
            when (item.itemId) {
                R.id.nav_download -> switchFragment(downloadFragment)
                R.id.nav_browser -> switchFragment(browserFragment)
                R.id.nav_saved -> {
                    savedFragment.reloadVault()
                    switchFragment(savedFragment)
                }
            }
            true
        }

        handleShareIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleShareIntent(intent)
    }

    fun enqueueBackgroundDownload(urls: List<String>) {
        if (urls.isEmpty()) return
        val queueDir = File(filesDir, "vault").apply { mkdirs() }
        val queueFile = File(queueDir, "queue_${UUID.randomUUID()}.txt")
        queueFile.writeText(urls.joinToString("\n"))

        val wifiOnly = SettingsActivity.isWifiOnly(this)
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
            .build()

        val req = OneTimeWorkRequestBuilder<DownloadWorker>()
            .setInputData(workDataOf(DownloadWorker.KEY_QUEUE_FILE to queueFile.absolutePath))
            .setConstraints(constraints)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()

        // APPEND_OR_REPLACE keeps batches serial: a new batch waits behind the current one.
        WorkManager.getInstance(this).enqueueUniqueWork(
            DOWNLOAD_UNIQUE_WORK,
            ExistingWorkPolicy.APPEND_OR_REPLACE,
            req
        )
        lastWorkId = req.id
        lastDownloadCancelled = false
        Toast.makeText(this, "Queued ${urls.size} video(s) in background", Toast.LENGTH_SHORT).show()
        downloadFragment.observeWork(req.id)
    }

    /** Cancel the active download batch and every batch queued behind it. */
    fun cancelDownload() {
        WorkManager.getInstance(this).cancelUniqueWork(DOWNLOAD_UNIQUE_WORK)
        lastDownloadCancelled = true
        Toast.makeText(this, "Download cancelled", Toast.LENGTH_SHORT).show()
    }

    fun openSavedFilteredByAuthor(author: String) {
        binding.bottomNav.selectedItemId = R.id.nav_saved
        savedFragment.setAuthorFilter(author)
    }

    private fun handleShareIntent(intent: Intent?) {
        if (intent?.action == Intent.ACTION_SEND && intent.type == "text/plain") {
            val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
            val links = LinkExtractor.extractLinks(sharedText)
            if (links.isNotEmpty()) {
                enqueueBackgroundDownload(links)
                binding.bottomNav.selectedItemId = R.id.nav_download
            }
        }
    }

    private fun switchFragment(target: Fragment) {
        supportFragmentManager.beginTransaction()
            .setCustomAnimations(R.anim.tab_enter, R.anim.tab_exit)
            .replace(R.id.fragmentContainer, target)
            .commit()
    }
}
