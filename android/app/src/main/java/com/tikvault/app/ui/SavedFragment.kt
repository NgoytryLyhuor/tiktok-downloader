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
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import coil.load
import coil.transform.CircleCropTransformation
import com.tikvault.app.FeedActivity
import com.tikvault.app.data.PublicStorageHelper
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

    private val searchHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private var searchRunnable: Runnable? = null

    private enum class SortMode(val label: String) {
        NEWEST("Newest"),
        OLDEST("Oldest"),
        AUTHOR("Author"),
        LARGEST("Largest");

        fun next(): SortMode = values()[(ordinal + 1) % values().size]
    }

    private var _binding: FragmentSavedBinding? = null
    private val binding get() = _binding!!
    private lateinit var repo: VaultRepository
    private lateinit var adapter: VideoAdapter

    private var activeItems: List<VideoItem> = emptyList()
    private var trashItems: List<VideoItem> = emptyList()
    private var filteredItems: List<VideoItem> = emptyList()
    private var favOnly = false
    private var trashMode = false
    private var gridMode = false
    private var sortMode = SortMode.NEWEST
    private var selectedCreator: String? = null
    private var pendingAuthorFilter: String? = null
    private var pendingExportLines: List<String> = emptyList()

    private val exportLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        val lines = pendingExportLines
        if (lines.isEmpty()) return@registerForActivityResult
        viewLifecycleOwner.lifecycleScope.launch {
            val count = withContext(Dispatchers.IO) {
                runCatching {
                    requireContext().contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { writer ->
                        lines.forEach { line ->
                            writer.write(line)
                            writer.newLine()
                        }
                    }
                    lines.size
                }.getOrDefault(0)
            }
            Toast.makeText(requireContext(), "Exported $count link(s)", Toast.LENGTH_SHORT).show()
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
                    trashItems = trashItems.filterNot { it.id == item.id }
                    activeItems = listOf(item.copy(deletedAt = null)) + activeItems
                    updateStatsHeader()
                    applyFilters()
                    viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
                        repo.restore(item.id)
                    }
                } else {
                    openFeed(pos)
                }
            },
            onFav = { item ->
                val newFav = !item.favorite
                activeItems = activeItems.map { if (it.id == item.id) it.copy(favorite = newFav) else it }
                applyFilters()
                viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
                    repo.toggleFavorite(item.id)
                }
            },
            onDelete = { item ->
                if (trashMode) {
                    AlertDialog.Builder(requireContext())
                        .setTitle("Delete forever?")
                        .setMessage("Permanently delete ${item.author} video?")
                        .setPositiveButton("Delete") { _, _ ->
                            trashItems = trashItems.filterNot { it.id == item.id }
                            updateStatsHeader()
                            applyFilters()
                            viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
                                repo.deleteForever(item.id)
                            }
                        }
                        .setNegativeButton("Cancel", null)
                        .show()
                } else {
                    AlertDialog.Builder(requireContext())
                        .setTitle("Move to Trash?")
                        .setMessage("Video stays in Trash for 7 days before permanent deletion.")
                        .setPositiveButton("Move to Trash") { _, _ ->
                            val now = System.currentTimeMillis()
                            activeItems = activeItems.filterNot { it.id == item.id }
                            trashItems = listOf(item.copy(deletedAt = now)) + trashItems
                            updateStatsHeader()
                            applyFilters()
                            viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
                                repo.softDelete(item.id, now)
                            }
                        }
                        .setNegativeButton("Cancel", null)
                        .show()
                }
            },
            onProfile = { item -> showProfilePopup(item) },
            onAvatar = { item ->
                AvatarViewer.show(requireContext(), repo.avatarFile(item), item.nickname, item.author)
            },
            onSelectionChanged = { if (_binding != null) updateSelectionUi() },
            onLongPressItem = { item -> enterSelection(item) }
        )

        binding.savedRecycler.adapter = adapter
        binding.savedRecycler.setItemViewCacheSize(12)
        applyViewMode()

        binding.watchFeedBtn.setOnClickListener {
            if (filteredItems.isNotEmpty()) openFeed(0)
        }

        binding.clearVaultBtn.setOnClickListener {
            if (trashMode) {
                if (trashItems.isEmpty()) return@setOnClickListener
                AlertDialog.Builder(requireContext())
                    .setTitle("Empty Trash?")
                    .setMessage("Permanently delete all videos in Trash?")
                    .setPositiveButton("Delete All") { _, _ ->
                        trashItems = emptyList()
                        updateStatsHeader()
                        applyFilters()
                        viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
                            repo.emptyTrash()
                        }
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
            } else {
                if (activeItems.isEmpty()) return@setOnClickListener
                AlertDialog.Builder(requireContext())
                    .setTitle("Move all to Trash?")
                    .setMessage("All saved videos will stay in Trash for 7 days.")
                    .setPositiveButton("Move All") { _, _ ->
                        val now = System.currentTimeMillis()
                        val moved = activeItems.map { it.copy(deletedAt = now) }
                        activeItems = emptyList()
                        trashItems = moved + trashItems
                        updateStatsHeader()
                        applyFilters()
                        viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
                            repo.softDeleteAll(now)
                        }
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
            adapter.setSelectionMode(false)
            applyFilters()
        }

        binding.searchSavedInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                searchRunnable?.let { searchHandler.removeCallbacks(it) }
                val r = Runnable { if (_binding != null) applyFilters() }
                searchRunnable = r
                searchHandler.postDelayed(r, 180L)
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        binding.sortBtn.text = "Sort: ${sortMode.label}"
        binding.creatorsBtn.setOnClickListener { showCreatorFoldersDialog() }

        binding.sortBtn.setOnClickListener {
            sortMode = sortMode.next()
            binding.sortBtn.text = "Sort: ${sortMode.label}"
            applyFilters()
        }

        binding.viewToggleBtn.setOnClickListener {
            gridMode = !gridMode
            applyViewMode()
        }

        binding.selectBtn.setOnClickListener {
            if (adapter.isSelectionMode()) {
                adapter.setSelectionMode(false)
            } else {
                adapter.setSelectionMode(true)
            }
            updateSelectionUi()
        }

        binding.selectAllBtn.setOnClickListener {
            adapter.selectAll()
            updateSelectionUi()
        }

        binding.cancelSelectBtn.setOnClickListener {
            adapter.setSelectionMode(false)
            updateSelectionUi()
        }

        binding.bulkFavBtn.setOnClickListener { bulkFavorite() }
        binding.bulkTrashBtn.setOnClickListener { bulkDelete() }
        binding.bulkExportBtn.setOnClickListener { exportSelectedLinks() }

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
        viewLifecycleOwner.lifecycleScope.launch {
            val (active, trash) = withContext(Dispatchers.IO) {
                repo.listActive() to repo.listTrash()
            }
            if (_binding == null || !isAdded) return@launch
            activeItems = active
            trashItems = trash
            updateStatsHeader()
            applyFilters()
        }
    }

    private fun updateStatsHeader() {
        if (_binding == null) return
        val totalMb = activeItems.sumOf { it.sizeBytes } / (1024.0 * 1024.0)
        binding.vaultStatsText.text = String.format(Locale.US, "%d saved • %.1f MB private storage", activeItems.size, totalMb)
        binding.trashToggleBtn.text = "Trash (${trashItems.size})"
    }

    private fun applyFilters() {
        if (_binding == null) return
        val q = binding.searchSavedInput.text?.toString()?.trim()?.lowercase().orEmpty()
        val base = if (trashMode) trashItems else activeItems
        val sorted = when (sortMode) {
            SortMode.NEWEST -> base.sortedByDescending { it.savedAt }
            SortMode.OLDEST -> base.sortedBy { it.savedAt }
            SortMode.AUTHOR -> base.sortedWith(
                compareBy<VideoItem> { it.author.lowercase(Locale.ROOT) }.thenByDescending { it.savedAt }
            )
            SortMode.LARGEST -> base.sortedByDescending { it.sizeBytes }
        }
        filteredItems = sorted.filter { item ->
            if (!trashMode && favOnly && !item.favorite) return@filter false
            val creator = selectedCreator
            if (!trashMode && creator != null && !item.author.equals(creator, ignoreCase = true)) return@filter false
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
        updateSelectionUi()
    }

    private fun showCreatorFoldersDialog() {
        val grouped = activeItems
            .groupBy { it.author.ifBlank { "@unknown" } }
            .entries
            .sortedByDescending { it.value.size }
        if (grouped.isEmpty()) {
            Toast.makeText(requireContext(), "No saved creators yet.", Toast.LENGTH_SHORT).show()
            return
        }
        val labels = mutableListOf("All Creators (${activeItems.size})")
        val authors = mutableListOf<String?>(null)
        grouped.forEach { (author, list) ->
            val mb = list.sumOf { it.sizeBytes } / (1024.0 * 1024.0)
            labels.add(String.format(Locale.US, "%s  •  %d item(s)  •  %.1f MB", author, list.size, mb))
            authors.add(author)
        }
        AlertDialog.Builder(requireContext())
            .setTitle("Creator Folders")
            .setItems(labels.toTypedArray()) { _, which ->
                trashMode = false
                selectedCreator = authors[which]
                binding.creatorsBtn.text = selectedCreator ?: "Creators"
                applyFilters()
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun applyViewMode() {
        if (_binding == null) return
        binding.savedRecycler.layoutManager =
            if (gridMode) GridLayoutManager(requireContext(), 2) else LinearLayoutManager(requireContext())
        adapter.setGridMode(gridMode)
        binding.viewToggleBtn.text = if (gridMode) "List" else "Grid"
    }

    private fun updateSelectionUi() {
        if (_binding == null || !this::adapter.isInitialized) return
        val active = adapter.isSelectionMode()
        binding.selectionBar.visibility = if (active) View.VISIBLE else View.GONE
        binding.selectBtn.text = if (active) "Done" else "Select"
        val count = adapter.selectedCount()
        binding.selectionCountText.text = "$count selected"
        val hasSelection = count > 0
        binding.bulkFavBtn.isEnabled = hasSelection
        binding.bulkTrashBtn.isEnabled = hasSelection
        binding.bulkExportBtn.isEnabled = hasSelection
        binding.bulkTrashBtn.text = if (trashMode) "Delete" else "Trash"
    }

    private fun enterSelection(item: VideoItem) {
        if (!adapter.isSelectionMode()) adapter.setSelectionMode(true)
        adapter.toggleSelection(item)
        updateSelectionUi()
    }

    private fun bulkFavorite() {
        val selected = adapter.selectedItems()
        if (selected.isEmpty()) return
        val targetIds = selected.filter { !it.favorite }.map { it.id }.toSet()
        if (targetIds.isNotEmpty()) {
            activeItems = activeItems.map { if (targetIds.contains(it.id)) it.copy(favorite = true) else it }
        }
        adapter.setSelectionMode(false)
        applyFilters()
        Toast.makeText(requireContext(), "Favorited ${selected.size} video(s)", Toast.LENGTH_SHORT).show()
        if (targetIds.isNotEmpty()) {
            viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
                targetIds.forEach { repo.toggleFavorite(it) }
            }
        }
    }

    private fun bulkDelete() {
        val selected = adapter.selectedItems()
        if (selected.isEmpty()) return
        val deletingForever = trashMode
        val title = if (deletingForever) "Delete ${selected.size} forever?" else "Move ${selected.size} to Trash?"
        val message = if (deletingForever) {
            "Permanently delete the selected videos?"
        } else {
            "Selected videos stay in Trash for 7 days before permanent deletion."
        }
        val positive = if (deletingForever) "Delete" else "Move to Trash"
        AlertDialog.Builder(requireContext())
            .setTitle(title)
            .setMessage(message)
            .setPositiveButton(positive) { _, _ ->
                val targetIds = selected.map { it.id }.toSet()
                val now = System.currentTimeMillis()
                if (deletingForever) {
                    trashItems = trashItems.filterNot { targetIds.contains(it.id) }
                } else {
                    val moved = activeItems.filter { targetIds.contains(it.id) }.map { it.copy(deletedAt = now) }
                    activeItems = activeItems.filterNot { targetIds.contains(it.id) }
                    trashItems = moved + trashItems
                }
                adapter.setSelectionMode(false)
                updateStatsHeader()
                applyFilters()
                viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
                    targetIds.forEach { id ->
                        if (deletingForever) repo.deleteForever(id) else repo.softDelete(id, now)
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun exportSelectedLinks() {
        val selected = adapter.selectedItems()
        if (selected.isEmpty()) {
            Toast.makeText(requireContext(), "Select at least one video first.", Toast.LENGTH_SHORT).show()
            return
        }
        val lines = selected.mapNotNull { item ->
            item.sourceUrl.trim().takeIf { url ->
                url.isNotBlank() && (url.contains("tiktok.com", ignoreCase = true) || url.contains("tiktokv.com", ignoreCase = true))
            }
        }
        if (lines.isEmpty()) {
            Toast.makeText(requireContext(), "No TikTok source links on selected items.", Toast.LENGTH_SHORT).show()
            return
        }
        val stamp = SimpleDateFormat("yyyy-MM-dd_HHmm", Locale.US).format(Date())
        val filename = "tikvault_links_${lines.size}_$stamp.txt"
        val appCtx = requireContext().applicationContext
        viewLifecycleOwner.lifecycleScope.launch {
            val saved = withContext(Dispatchers.IO) {
                PublicStorageHelper.saveToDownloadsFolder(
                    appCtx,
                    PublicStorageHelper.SUBFOLDER_LINKS,
                    filename,
                    "text/plain"
                ) { out ->
                    out.bufferedWriter().use { w ->
                        lines.forEach { line -> w.write(line); w.newLine() }
                    }
                }
            }
            if (!isAdded) return@launch
            val path = saved.getOrNull()
            if (path != null) {
                Toast.makeText(requireContext(), "Exported ${lines.size} link(s) to $path", Toast.LENGTH_LONG).show()
            } else {
                pendingExportLines = lines
                exportLauncher.launch(filename)
            }
        }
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
        searchRunnable?.let { searchHandler.removeCallbacks(it) }
        searchRunnable = null
        if (this::adapter.isInitialized) adapter.release()
        super.onDestroyView()
        _binding = null
    }
}

