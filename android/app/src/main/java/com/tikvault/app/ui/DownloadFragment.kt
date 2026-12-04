package com.tikvault.app.ui

import android.app.AlertDialog
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.Fragment
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.tikvault.app.MainActivity
import com.tikvault.app.data.LinkExtractor
import com.tikvault.app.databinding.FragmentDownloadBinding
import com.tikvault.app.worker.DownloadWorker
import java.util.UUID

class DownloadFragment : Fragment() {

    private var _binding: FragmentDownloadBinding? = null
    private val binding get() = _binding!!
    private var observedWorkId: UUID? = null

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

        observedWorkId?.let { observeWork(it) }
    }

    fun observeWork(workId: UUID) {
        observedWorkId = workId
        if (_binding == null || !isAdded) return

        WorkManager.getInstance(requireContext())
            .getWorkInfoByIdLiveData(workId)
            .observe(viewLifecycleOwner) { info ->
                if (info == null) return@observe
                val data = if (info.state == WorkInfo.State.SUCCEEDED) info.outputData else info.progress
                val done = data.getInt(DownloadWorker.KEY_DONE, 0)
                val total = data.getInt(DownloadWorker.KEY_TOTAL, 0)
                val current = data.getString(DownloadWorker.KEY_CURRENT).orEmpty()

                binding.downloadProgress.visibility = View.VISIBLE
                binding.downloadStatusText.visibility = View.VISIBLE
                if (total > 0) {
                    binding.downloadProgress.max = total
                    binding.downloadProgress.progress = done
                }
                if (current.isNotBlank()) {
                    binding.downloadStatusText.text = "$done/$total • $current"
                }
                val running = info.state == WorkInfo.State.RUNNING || info.state == WorkInfo.State.ENQUEUED
                binding.startDownloadBtn.isEnabled = !running
                binding.clearInputBtn.isEnabled = !running
            }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
