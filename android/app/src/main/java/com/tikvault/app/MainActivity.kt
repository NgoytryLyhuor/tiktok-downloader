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
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.tikvault.app.data.LinkExtractor
import com.tikvault.app.databinding.ActivityMainBinding
import com.tikvault.app.ui.ChangelogFragment
import com.tikvault.app.ui.DownloadFragment
import com.tikvault.app.ui.SavedFragment
import com.tikvault.app.ui.TikTokBrowserFragment
import com.tikvault.app.worker.DownloadWorker
import java.io.File
import java.util.UUID

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private val downloadFragment = DownloadFragment()
    private val browserFragment = TikTokBrowserFragment()
    private val savedFragment = SavedFragment()
    private val changelogFragment = ChangelogFragment()

    private val notifLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {}

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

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
                R.id.nav_changelog -> switchFragment(changelogFragment)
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

        val req = OneTimeWorkRequestBuilder<DownloadWorker>()
            .setInputData(workDataOf(DownloadWorker.KEY_QUEUE_FILE to queueFile.absolutePath))
            .build()
        WorkManager.getInstance(this).enqueue(req)
        Toast.makeText(this, "Queued ${urls.size} video(s) in background", Toast.LENGTH_SHORT).show()
        downloadFragment.observeWork(req.id)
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
            .replace(R.id.fragmentContainer, target)
            .commit()
    }
}
