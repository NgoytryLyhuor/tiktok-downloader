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

    private val pickTxtLauncher = registerForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        val text = requireContext().contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }.orEmpty()
        val links = LinkExtractor.extractLinks(text)
        binding.linksInput.setText(links.joinToString("\n"))
        binding.downloadStatusText.visibility = View.VISIBLE
        binding.downloadStatusText.text = "Loaded ${links.size} TikTok link(s) from file."
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentDownloadBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        binding.pasteBtn.setOnClickListener { pasteFromClipboard() }

        binding.pickTxtBtn.setOnClickListener {
            pickTxtLauncher.launch("text/plain")
        }

        binding.clearInputBtn.setOnClickListener {
            if (binding.linksInput.text.isNullOrBlank()) return@setOnClickListener
            AlertDialog.Builder(requireContext())
                .setTitle("Clear links?")
                .setMessage("Clear the input box? (Already saved videos stay in Saved.)")
                .setPositiveButton("Clear") { _, _ -> binding.linksInput.setText("") }
                .setNegativeButton("Cancel", null)
                .show()
        }

        binding.startDownloadBtn.setOnClickListener {
            val links = LinkExtractor.extractLinks(binding.linksInput.text?.toString().orEmpty())
            if (links.isEmpty()) {
                binding.downloadStatusText.visibility = View.VISIBLE
                binding.downloadStatusText.text = "No valid TikTok links found."
                return@setOnClickListener
            }
            (activity as? MainActivity)?.enqueueBackgroundDownload(links)
        }

        binding.downloadCancelBtn.setOnClickListener {
            (activity as? MainActivity)?.cancelDownload()
            binding.downloadCancelBtn.isEnabled = false
            binding.downloadStatusText.visibility = View.VISIBLE
            binding.downloadStatusText.text = "Cancelling downloads..."
        }

        binding.downloadRetryFailedBtn.setOnClickListener { retryFailed() }

        val workId = observedWorkId ?: (activity as? MainActivity)?.lastWorkId
        workId?.let { observeWork(it) }
        observeUniqueQueue()
    }

    private fun observeUniqueQueue() {
        if (_binding == null || !isAdded) return
        WorkManager.getInstance(requireContext())
            .getWorkInfosForUniqueWorkLiveData(MainActivity.DOWNLOAD_UNIQUE_WORK)
            .observe(viewLifecycleOwner) { infos ->
                if (_binding == null || infos.isNullOrEmpty()) return@observe
                val active = infos.firstOrNull { it.state == WorkInfo.State.RUNNING }
                    ?: infos.firstOrNull { it.state == WorkInfo.State.ENQUEUED }
                    ?: infos.lastOrNull()
                    ?: return@observe
                if (observedWorkId != active.id) {
                    applyWorkInfo(active, infos.count { it.state == WorkInfo.State.ENQUEUED })
                } else {
                    applyWorkInfo(active, infos.count { it.state == WorkInfo.State.ENQUEUED })
                }
            }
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
            if (lines.isEmpty()) {
                Toast.makeText(requireContext(), "No failed links to retry.", Toast.LENGTH_SHORT).show()
                return@launch
            }
            (activity as? MainActivity)?.enqueueBackgroundDownload(lines)
            binding.downloadStatusText.visibility = View.VISIBLE
            binding.downloadStatusText.text = "Retrying ${lines.size} failed link(s)..."
        }
    }

    fun observeWork(workId: UUID) {
        observedWorkId = workId
        if (_binding == null || !isAdded) return

        WorkManager.getInstance(requireContext())
            .getWorkInfoByIdLiveData(workId)
            .observe(viewLifecycleOwner) { info ->
                if (info == null) return@observe
                applyWorkInfo(info, 0)
            }
    }

    private fun applyWorkInfo(info: WorkInfo, queuedCount: Int) {
        if (_binding == null) return
        val data = if (info.state == WorkInfo.State.SUCCEEDED) info.outputData else info.progress
        val done = data.getInt(DownloadWorker.KEY_DONE, 0)
        val total = data.getInt(DownloadWorker.KEY_TOTAL, 0)
        val saved = data.getInt(DownloadWorker.KEY_SAVED, 0)
        val skipped = data.getInt(DownloadWorker.KEY_SKIPPED, 0)
        val failed = data.getInt(DownloadWorker.KEY_FAILED, 0)
        val current = data.getString(DownloadWorker.KEY_CURRENT).orEmpty()

        binding.downloadProgress.visibility = View.VISIBLE
        binding.downloadStatusText.visibility = View.VISIBLE
        if (total > 0) {
            binding.downloadProgress.max = total
            binding.downloadProgress.progress = done
        }
        val queueSuffix = if (queuedCount > 0 && info.state == WorkInfo.State.RUNNING) " (+$queuedCount queued)" else ""
        if (current.isNotBlank()) {
            binding.downloadStatusText.text = "$done/$total • $current$queueSuffix"
        } else if (info.state == WorkInfo.State.ENQUEUED) {
            binding.downloadStatusText.text = "Waiting in queue (tap Cancel to clear old queue)..."
        }
        binding.downloadCountsText.visibility = View.VISIBLE
        binding.downloadCountsText.text = "Saved $saved • Skipped $skipped • Failed $failed"

        val running = info.state == WorkInfo.State.RUNNING || info.state == WorkInfo.State.ENQUEUED
        binding.startDownloadBtn.isEnabled = !running
        binding.clearInputBtn.isEnabled = !running
        binding.downloadCancelBtn.visibility = if (running) View.VISIBLE else View.GONE
        binding.downloadCancelBtn.isEnabled = running

        val failedFile = info.outputData.getString(DownloadWorker.KEY_FAILED_FILE)
        if (!failedFile.isNullOrBlank() && File(failedFile).exists()) {
            lastFailedFile = failedFile
        }
        val finished = info.state == WorkInfo.State.SUCCEEDED || info.state == WorkInfo.State.FAILED
        val retryPath = lastFailedFile
        binding.downloadRetryFailedBtn.visibility = if (
            finished && failed > 0 && retryPath != null && File(retryPath).exists()
        ) View.VISIBLE else View.GONE
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
