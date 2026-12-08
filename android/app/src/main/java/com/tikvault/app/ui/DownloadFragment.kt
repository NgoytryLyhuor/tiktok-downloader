package com.tikvault.app.ui

import android.app.AlertDialog
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.tikvault.app.MainActivity
import com.tikvault.app.data.LinkExtractor
import com.tikvault.app.data.VaultRepository
import com.tikvault.app.databinding.FragmentDownloadBinding
import com.tikvault.app.worker.DownloadWorker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

class DownloadFragment : Fragment() {

    private var _binding: FragmentDownloadBinding? = null
    private val binding get() = _binding!!
    private var observedWorkId: UUID? = null
    private var lastFailedFile: String? = null
    private var pendingFileLinks: List<String> = emptyList()

    private val pickTxtLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri -> handlePickedTxtUri(uri) }

    private val pickTxtFallbackLauncher = registerForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri -> handlePickedTxtUri(uri) }

    private fun handlePickedTxtUri(uri: android.net.Uri?) {
        if (uri == null || !isAdded) return
        val appCtx = requireContext().applicationContext
        viewLifecycleOwner.lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val text = appCtx.contentResolver.openInputStream(uri)
                        ?.bufferedReader()
                        ?.use { it.readText() }
                        .orEmpty()
                    LinkExtractor.extractLinks(text)
                }
            }
            if (_binding == null || !isAdded) return@launch
            val links = result.getOrNull()
            if (links == null) {
                Toast.makeText(requireContext(), "Could not read file: ${result.exceptionOrNull()?.message}", Toast.LENGTH_SHORT).show()
                return@launch
            }
            if (links.size > 100) {
                // Keep huge lists out of EditText to prevent TransactionTooLargeException / UI freeze.
                pendingFileLinks = links
                binding.linksInput.setText(links.take(5).joinToString("\n") + "\n... (+${links.size - 5} more links loaded)")
            } else {
                pendingFileLinks = emptyList()
                binding.linksInput.setText(links.joinToString("\n"))
            }
            binding.downloadStatusText.visibility = View.VISIBLE
            binding.downloadStatusText.text = "Loaded ${links.size} TikTok link(s) from file. Tap Fetch & Save."
        }
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentDownloadBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        binding.pasteBtn.setOnClickListener { pasteFromClipboard() }

        binding.pickTxtBtn.setOnClickListener {
            val openDoc = runCatching {
                pickTxtLauncher.launch(arrayOf("text/plain", "text/*", "*/*"))
            }
            if (openDoc.isSuccess) return@setOnClickListener

            val getContent = runCatching { pickTxtFallbackLauncher.launch("text/*") }
            if (getContent.isSuccess) return@setOnClickListener

            val msg = openDoc.exceptionOrNull()?.message ?: getContent.exceptionOrNull()?.message ?: "unknown error"
            Toast.makeText(requireContext(), "Could not open file picker. Please install/enable a Files app. ($msg)", Toast.LENGTH_LONG).show()
        }

        binding.clearInputBtn.setOnClickListener {
            if (binding.linksInput.text.isNullOrBlank() && pendingFileLinks.isEmpty()) return@setOnClickListener
            AlertDialog.Builder(requireContext())
                .setTitle("Clear links?")
                .setMessage("Clear the input box? (Already saved videos stay in Saved.)")
                .setPositiveButton("Clear") { _, _ ->
                    pendingFileLinks = emptyList()
                    binding.linksInput.setText("")
                }
                .setNegativeButton("Cancel", null)
                .show()
        }

        binding.startDownloadBtn.setOnClickListener {
            val links = if (pendingFileLinks.isNotEmpty()) {
                pendingFileLinks
            } else {
                LinkExtractor.extractLinks(binding.linksInput.text?.toString().orEmpty())
            }
            if (links.isEmpty()) {
                binding.downloadStatusText.visibility = View.VISIBLE
                binding.downloadStatusText.text = "No valid TikTok links found."
                return@setOnClickListener
            }
            pendingFileLinks = emptyList()
            lastFailedFile = null
            binding.downloadRetryFailedBtn.visibility = View.GONE
            binding.startDownloadBtn.isEnabled = false
            binding.downloadStatusText.visibility = View.VISIBLE
            binding.downloadStatusText.text = "Scanning ${links.size} link(s) against Saved vault..."
            val appCtx = requireContext().applicationContext
            viewLifecycleOwner.lifecycleScope.launch {
                val (remaining, skippedCount) = withContext(Dispatchers.IO) {
                    val repo = VaultRepository(appCtx.filesDir)
                    val savedIds = repo.getActiveIdSet()
                    val savedSourceUrls = repo.getActiveSourceUrlSet()
                    val urlIdCache = repo.loadUrlIdCache()
                    val deduped = links.distinctBy { VaultRepository.normalizeCacheKey(it) }
                    val filtered = deduped.filter { rawUrl ->
                        val urlId = LinkExtractor.extractVideoId(rawUrl)
                        val normKey = VaultRepository.normalizeCacheKey(rawUrl)
                        val cachedId = urlIdCache[normKey]
                        val alreadySaved = (urlId != null && savedIds.contains(urlId)) ||
                            savedSourceUrls.contains(normKey) ||
                            (cachedId != null && savedIds.contains(cachedId))
                        !alreadySaved
                    }
                    filtered to (links.size - filtered.size)
                }
                if (_binding == null || !isAdded) return@launch
                binding.startDownloadBtn.isEnabled = true
                if (remaining.isEmpty()) {
                    binding.downloadStatusText.text = "All ${links.size} link(s) are already in Saved (0 new to download)."
                    return@launch
                }
                if (skippedCount > 0) {
                    binding.downloadStatusText.text = "Skipped $skippedCount already saved • Queued ${remaining.size} new link(s)."
                }
                (activity as? MainActivity)?.enqueueBackgroundDownload(remaining)
            }
        }

        binding.downloadCancelBtn.setOnClickListener {
            (activity as? MainActivity)?.cancelDownload()
            binding.downloadCancelBtn.isEnabled = false
            binding.downloadStatusText.visibility = View.VISIBLE
            binding.downloadStatusText.text = "Cancelling downloads..."
        }

        binding.downloadRetryFailedBtn.setOnClickListener {
            val path = lastFailedFile
            if (path == null || !File(path).exists()) {
                binding.downloadRetryFailedBtn.visibility = View.GONE
                Toast.makeText(requireContext(), "No failed links to retry.", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            retryFailed()
        }

        val workId = observedWorkId ?: (activity as? MainActivity)?.lastWorkId
        workId?.let { observeWork(it) }
    }

    private fun pasteFromClipboard() {
        val clipboard = requireContext().getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        val clipText = clipboard?.primaryClip?.getItemAt(0)?.coerceToText(requireContext())?.toString()?.trim().orEmpty()
        if (clipText.isBlank()) {
            Toast.makeText(requireContext(), "Clipboard is empty.", Toast.LENGTH_SHORT).show()
            return
        }
        val pastedLinks = LinkExtractor.extractLinks(clipText)
        if (pastedLinks.isNotEmpty()) {
            val existingLinks = LinkExtractor.extractLinks(binding.linksInput.text?.toString().orEmpty())
            val merged = (existingLinks + pastedLinks).distinct()
            binding.linksInput.setText(merged.joinToString("\n"))
            binding.downloadStatusText.visibility = View.VISIBLE
            binding.downloadStatusText.text = "Pasted ${pastedLinks.size} TikTok link(s)."
        } else {
            val current = binding.linksInput.text?.toString()?.trim().orEmpty()
            binding.linksInput.setText(if (current.isEmpty()) clipText else "$current\n$clipText")
            binding.downloadStatusText.visibility = View.VISIBLE
            binding.downloadStatusText.text = "Pasted clipboard text (no TikTok URL detected yet)."
        }
    }

    private fun retryFailed() {
        val path = lastFailedFile ?: return
        viewLifecycleOwner.lifecycleScope.launch {
            val lines = withContext(Dispatchers.IO) {
                runCatching {
                    File(path).readLines().map { it.trim() }.filter { it.isNotBlank() }
                }.getOrDefault(emptyList())
            }
            if (_binding == null || !isAdded) return@launch
            if (lines.isEmpty()) {
                Toast.makeText(requireContext(), "No failed links to retry.", Toast.LENGTH_SHORT).show()
                return@launch
            }
            (activity as? MainActivity)?.enqueueBackgroundDownload(lines)
            binding.downloadStatusText.visibility = View.VISIBLE
            binding.downloadStatusText.text = "Retrying ${lines.size} failed link(s)..."
        }
    }

    override fun onResume() {
        super.onResume()
        if (_binding == null) return
        val knownId = observedWorkId ?: (activity as? MainActivity)?.lastWorkId
        if (knownId != null) {
            observeWork(knownId)
            return
        }
        val appCtx = context?.applicationContext ?: return
        viewLifecycleOwner.lifecycleScope.launch {
            val active = withContext(Dispatchers.IO) {
                runCatching {
                    WorkManager.getInstance(appCtx)
                        .getWorkInfosForUniqueWork(MainActivity.DOWNLOAD_UNIQUE_WORK)
                        .get()
                        .firstOrNull { it.state == WorkInfo.State.RUNNING || it.state == WorkInfo.State.ENQUEUED || it.state == WorkInfo.State.BLOCKED }
                }.getOrNull()
            }
            if (_binding == null || !isAdded || active == null) return@launch
            (activity as? MainActivity)?.lastWorkId = active.id
            observeWork(active.id)
        }
    }

    fun observeWork(workId: UUID) {
        observedWorkId = workId
        if (_binding == null || !isAdded) return

        val liveData = WorkManager.getInstance(requireContext()).getWorkInfoByIdLiveData(workId)
        liveData.removeObservers(viewLifecycleOwner)
        liveData.observe(viewLifecycleOwner) { info ->
                val b = _binding ?: return@observe
                if (info == null) return@observe
                val data = if (info.state == WorkInfo.State.SUCCEEDED) info.outputData else info.progress
                val done = data.getInt(DownloadWorker.KEY_DONE, 0)
                val total = data.getInt(DownloadWorker.KEY_TOTAL, 0)
                val saved = data.getInt(DownloadWorker.KEY_SAVED, 0)
                val skipped = data.getInt(DownloadWorker.KEY_SKIPPED, 0)
                val failed = data.getInt(DownloadWorker.KEY_FAILED, 0)
                val current = data.getString(DownloadWorker.KEY_CURRENT).orEmpty()

                b.downloadProgress.visibility = View.VISIBLE
                b.downloadStatusText.visibility = View.VISIBLE
                if (total > 0) {
                    b.downloadProgress.max = total
                    b.downloadProgress.progress = done
                }
                if (current.isNotBlank()) {
                    b.downloadStatusText.text = "$done/$total • $current"
                }
                b.downloadCountsText.visibility = View.VISIBLE
                b.downloadCountsText.text = "Saved $saved • Skipped $skipped • Failed $failed"

                val running = info.state == WorkInfo.State.RUNNING || info.state == WorkInfo.State.ENQUEUED
                b.startDownloadBtn.isEnabled = !running
                b.clearInputBtn.isEnabled = !running
                b.downloadCancelBtn.visibility = if (running) View.VISIBLE else View.GONE
                b.downloadCancelBtn.isEnabled = running

                val failedFile = info.outputData.getString(DownloadWorker.KEY_FAILED_FILE)
                if (!failedFile.isNullOrBlank() && File(failedFile).exists()) {
                    lastFailedFile = failedFile
                }
                val finished = info.state == WorkInfo.State.SUCCEEDED || info.state == WorkInfo.State.FAILED
                val retryPath = lastFailedFile
                b.downloadRetryFailedBtn.visibility = if (
                    finished && failed > 0 && retryPath != null && File(retryPath).exists()
                ) View.VISIBLE else View.GONE
            }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
