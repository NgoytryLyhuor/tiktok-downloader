package com.tikvault.app.ui

import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import coil.load
import coil.transform.CircleCropTransformation
import com.tikvault.app.FeedActivity
import com.tikvault.app.data.VaultRepository
import com.tikvault.app.data.VideoItem
import com.tikvault.app.databinding.DialogProfileBinding
import com.tikvault.app.databinding.FragmentSavedBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class SavedFragment : Fragment() {

    private var _binding: FragmentSavedBinding? = null
    private val binding get() = _binding!!
    private lateinit var repo: VaultRepository
    private lateinit var adapter: VideoAdapter

    private var activeItems: List<VideoItem> = emptyList()
    private var trashItems: List<VideoItem> = emptyList()
    private var filteredItems: List<VideoItem> = emptyList()
    private var favOnly = false
    private var trashMode = false
    private var pendingAuthorFilter: String? = null

    private val backupLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip")
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        viewLifecycleOwner.lifecycleScope.launch {
            binding.backupBtn.isEnabled = false
            withContext(Dispatchers.IO) {
                requireContext().contentResolver.openOutputStream(uri)?.use { out ->
                    repo.exportBackupZip(out)
                }
            }
            binding.backupBtn.isEnabled = true
            Toast.makeText(requireContext(), "Backup saved!", Toast.LENGTH_SHORT).show()
        }
    }

    private val restoreLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        viewLifecycleOwner.lifecycleScope.launch {
            binding.restoreBtn.isEnabled = false
            val count = runCatching {
                withContext(Dispatchers.IO) {
                    requireContext().contentResolver.openInputStream(uri)?.use { input ->
                        repo.importBackupZip(input)
                    } ?: 0
                }
            }.getOrDefault(0)
            binding.restoreBtn.isEnabled = true
            reloadVault()
            Toast.makeText(requireContext(), "Restored $count video(s)", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentSavedBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        repo = VaultRepository(requireContext().filesDir)

        adapter = VideoAdapter(
            repo = repo,
            onPlayOrRestore = { pos, item ->
                if (trashMode) {
                    repo.restore(item.id)
                    reloadVault()
                } else {
                    openFeed(pos)
                }
            },
            onFav = { item ->
                repo.toggleFavorite(item.id)
                reloadVault()
            },
            onDelete = { item ->
                if (trashMode) {
                    AlertDialog.Builder(requireContext())
                        .setTitle("Delete forever?")
                        .setMessage("Permanently delete ${item.author} video?")
                        .setPositiveButton("Delete") { _, _ ->
                            repo.deleteForever(item.id)
                            reloadVault()
                        }
                        .setNegativeButton("Cancel", null)
                        .show()
                } else {
                    AlertDialog.Builder(requireContext())
                        .setTitle("Move to Trash?")
                        .setMessage("Video stays in Trash for 7 days before permanent deletion.")
                        .setPositiveButton("Move to Trash") { _, _ ->
                            repo.softDelete(item.id)
                            reloadVault()
                        }
                        .setNegativeButton("Cancel", null)
                        .show()
                }
            },
            onProfile = { item -> showProfilePopup(item) },
            onAvatar = { item ->
                AvatarViewer.show(requireContext(), repo.avatarFile(item), item.nickname, item.author)
            }
        )

        binding.savedRecycler.layoutManager = LinearLayoutManager(requireContext())
        binding.savedRecycler.adapter = adapter

        binding.watchFeedBtn.setOnClickListener {
            if (filteredItems.isNotEmpty()) openFeed(0)
        }

        binding.backupBtn.setOnClickListener {
            val dateStr = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
            backupLauncher.launch("tikvault_backup_$dateStr.zip")
        }

        binding.restoreBtn.setOnClickListener {
            restoreLauncher.launch(arrayOf("application/zip"))
        }

        binding.clearVaultBtn.setOnClickListener {
            if (trashMode) {
                if (trashItems.isEmpty()) return@setOnClickListener
                AlertDialog.Builder(requireContext())
                    .setTitle("Empty Trash?")
                    .setMessage("Permanently delete all videos in Trash?")
                    .setPositiveButton("Delete All") { _, _ ->
                        repo.emptyTrash()
                        reloadVault()
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
            } else {
                if (activeItems.isEmpty()) return@setOnClickListener
                AlertDialog.Builder(requireContext())
                    .setTitle("Move all to Trash?")
                    .setMessage("All saved videos will stay in Trash for 7 days.")
                    .setPositiveButton("Move All") { _, _ ->
                        repo.softDeleteAll()
                        reloadVault()
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
            }
        }

        binding.favOnlyBtn.setOnClickListener {
            trashMode = false
            favOnly = !favOnly
            applyFilters()
        }

        binding.trashToggleBtn.setOnClickListener {
            trashMode = !trashMode
            if (trashMode) favOnly = false
            applyFilters()
        }

        binding.searchSavedInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { applyFilters() }
            override fun afterTextChanged(s: Editable?) {}
        })

        pendingAuthorFilter?.let {
            binding.searchSavedInput.setText(it)
            pendingAuthorFilter = null
        }
        reloadVault()
    }

    override fun onResume() {
        super.onResume()
        if (_binding != null) reloadVault()
    }

    fun setAuthorFilter(author: String) {
        if (_binding != null) {
            trashMode = false
            binding.searchSavedInput.setText(author)
            reloadVault()
        } else {
            pendingAuthorFilter = author
        }
    }

    fun reloadVault() {
        if (_binding == null || !isAdded) return
        activeItems = repo.listActive()
        trashItems = repo.listTrash()
        val totalMb = activeItems.sumOf { it.sizeBytes } / (1024.0 * 1024.0)
        binding.vaultStatsText.text = String.format("%d saved • %.1f MB private storage", activeItems.size, totalMb)
        binding.trashToggleBtn.text = "Trash (${trashItems.size})"
        applyFilters()
    }

    private fun applyFilters() {
        val q = binding.searchSavedInput.text?.toString()?.trim()?.lowercase().orEmpty()
        val source = if (trashMode) trashItems else activeItems
        filteredItems = source.filter { item ->
            if (!trashMode && favOnly && !item.favorite) return@filter false
            if (q.isNotBlank()) {
                val hay = "${item.author} ${item.nickname} ${item.title}".lowercase()
                if (!hay.contains(q)) return@filter false
            }
            true
        }
        binding.favOnlyBtn.alpha = if (favOnly) 1.0f else 0.5f
        binding.trashToggleBtn.alpha = if (trashMode) 1.0f else 0.6f
        binding.watchFeedBtn.isEnabled = !trashMode && filteredItems.isNotEmpty()
        binding.clearVaultBtn.text = if (trashMode) "Empty" else "Clear"
        adapter.submitList(filteredItems, trashMode)
    }

    private fun openFeed(startIdx: Int) {
        val intent = Intent(requireContext(), FeedActivity::class.java).apply {
            putStringArrayListExtra(FeedActivity.EXTRA_IDS, ArrayList(filteredItems.map { it.id }))
            putExtra(FeedActivity.EXTRA_START_INDEX, startIdx)
        }
        startActivity(intent)
    }

    private fun showProfilePopup(item: VideoItem) {
        val dlgBinding = DialogProfileBinding.inflate(layoutInflater)
        val avFile = repo.avatarFile(item)
        val hasAvatar = avFile != null && avFile.exists()
        if (hasAvatar) {
            dlgBinding.dialogAvatar.load(avFile) { transformations(CircleCropTransformation()) }
        }
        dlgBinding.dialogAvatarHint.visibility = if (hasAvatar) View.VISIBLE else View.GONE
        dlgBinding.dialogNickname.text = item.nickname
        dlgBinding.dialogHandle.text = item.author
        val count = activeItems.count { it.author == item.author }
        dlgBinding.dialogCount.text = "$count saved video(s) offline"

        val dialog = AlertDialog.Builder(requireContext())
            .setView(dlgBinding.root)
            .setPositiveButton("View Their Videos") { _, _ -> setAuthorFilter(item.author) }
            .setNegativeButton("Close", null)
            .show()

        dlgBinding.dialogAvatar.setOnClickListener {
            if (!hasAvatar) return@setOnClickListener
            dialog.dismiss()
            AvatarViewer.show(requireContext(), avFile, item.nickname, item.author)
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
