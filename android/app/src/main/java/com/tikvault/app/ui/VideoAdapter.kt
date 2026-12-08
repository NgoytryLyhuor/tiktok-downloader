package com.tikvault.app.ui

import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.RecyclerView
import coil.load
import coil.transform.CircleCropTransformation
import com.tikvault.app.data.VaultRepository
import com.tikvault.app.data.VideoItem
import com.tikvault.app.databinding.ItemVideoCardBinding
import com.tikvault.app.databinding.ItemVideoGridBinding
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.max

class VideoAdapter(
    private val repo: VaultRepository,
    private val onPlayOrRestore: (Int, VideoItem) -> Unit,
    private val onFav: (VideoItem) -> Unit,
    private val onDelete: (VideoItem) -> Unit,
    private val onProfile: (VideoItem) -> Unit,
    private val onAvatar: (VideoItem) -> Unit,
    private val onSelectionChanged: (Int) -> Unit = {},
    private val onLongPressItem: (VideoItem) -> Unit = {}
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    companion object {
        private const val TYPE_LIST = 0
        private const val TYPE_GRID = 1
        private const val PHOTO = "PHOTO"
    }

    private var items: List<VideoItem> = emptyList()
    private var trashMode: Boolean = false
    private var gridMode: Boolean = false
    private var selectionMode: Boolean = false
    private val selectedIds = linkedSetOf<String>()

    private val thumbCache = object : LruCache<String, Bitmap>(16 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }
    private val thumbExecutor = Executors.newFixedThreadPool(4)
    private val mainHandler = Handler(Looper.getMainLooper())

    init {
        setHasStableIds(true)
    }

    override fun getItemId(position: Int): Long {
        val base = items[position].id.toLongOrNull() ?: items[position].id.hashCode().toLong()
        return if (gridMode) base xor 0x5A5A5A5AL else base
    }

    fun submitList(list: List<VideoItem>, isTrash: Boolean) {
        val oldList = items
        val oldTrash = trashMode
        val oldSelectionMode = selectionMode
        items = list
        trashMode = isTrash
        val validIds = list.map { it.id }.toSet()
        selectedIds.retainAll(validIds)
        if (selectionMode && selectedIds.isEmpty()) selectionMode = false
        if (oldTrash != isTrash || oldList.isEmpty() || oldSelectionMode != selectionMode) {
            notifyDataSetChanged()
        } else {
            val diff = DiffUtil.calculateDiff(object : DiffUtil.Callback() {
                override fun getOldListSize(): Int = oldList.size
                override fun getNewListSize(): Int = list.size
                override fun areItemsTheSame(oldPos: Int, newPos: Int): Boolean =
                    oldList[oldPos].id == list[newPos].id
                override fun areContentsTheSame(oldPos: Int, newPos: Int): Boolean =
                    oldList[oldPos] == list[newPos]
            })
            diff.dispatchUpdatesTo(this)
        }
        onSelectionChanged(selectedIds.size)
    }

    fun setGridMode(enabled: Boolean) {
        if (gridMode == enabled) return
        gridMode = enabled
        notifyDataSetChanged()
    }

    fun isGridMode(): Boolean = gridMode

    fun setSelectionMode(enabled: Boolean) {
        selectionMode = enabled
        if (!enabled) selectedIds.clear()
        notifyDataSetChanged()
        onSelectionChanged(selectedIds.size)
    }

    fun isSelectionMode(): Boolean = selectionMode

    fun toggleSelection(item: VideoItem) {
        val oldSelectionMode = selectionMode
        if (!selectedIds.remove(item.id)) selectedIds.add(item.id)
        if (selectedIds.isEmpty()) selectionMode = false
        if (oldSelectionMode != selectionMode) {
            notifyItemRangeChanged(0, items.size)
        } else {
            val idx = items.indexOfFirst { it.id == item.id }
            if (idx >= 0) notifyItemChanged(idx) else notifyDataSetChanged()
        }
        onSelectionChanged(selectedIds.size)
    }

    fun selectAll() {
        selectedIds.clear()
        selectedIds.addAll(items.map { it.id })
        selectionMode = selectedIds.isNotEmpty()
        notifyDataSetChanged()
        onSelectionChanged(selectedIds.size)
    }

    fun selectedItems(): List<VideoItem> = items.filter { selectedIds.contains(it.id) }

    fun selectedCount(): Int = selectedIds.size

    fun release() {
        thumbExecutor.shutdownNow()
        thumbCache.evictAll()
    }

    override fun getItemViewType(position: Int): Int = if (gridMode) TYPE_GRID else TYPE_LIST

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return if (viewType == TYPE_GRID) {
            GridVH(ItemVideoGridBinding.inflate(inflater, parent, false))
        } else {
            ListVH(ItemVideoCardBinding.inflate(inflater, parent, false))
        }
    }

    override fun getItemCount(): Int = items.size

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        val item = items[position]
        when (holder) {
            is ListVH -> bindList(holder, item, position)
            is GridVH -> bindGrid(holder, item, position)
        }
    }

    private fun bindList(holder: ListVH, item: VideoItem, position: Int) {
        val b = holder.binding
        bindCommon(b.root, b.cardThumb, b.cardPhotoBadge, b.cardWmBadge, b.cardSelectCheck, b.cardAvatar, item)

        b.cardAuthor.text = item.author
        if (trashMode && item.deletedAt != null) {
            val msLeft = (item.deletedAt + VaultRepository.SEVEN_DAYS_MS) - System.currentTimeMillis()
            val daysLeft = max(1L, TimeUnit.MILLISECONDS.toDays(msLeft) + 1L)
            b.cardMeta.text = "${daysLeft}d left • ${item.title}"
            b.cardPrimaryBtn.text = "Restore"
            b.cardFavBtn.visibility = View.GONE
        } else {
            b.cardMeta.text = "${item.quality} • ${sizeLabel(item.sizeBytes)} • ${item.title}"
            b.cardPrimaryBtn.text = "Play"
            b.cardFavBtn.visibility = View.VISIBLE
            b.cardFavBtn.alpha = if (item.favorite) 1.0f else 0.4f
        }

        b.cardAuthor.setOnClickListener { onProfile(item) }
        b.cardPrimaryBtn.setOnClickListener {
            if (selectionMode) toggleSelection(item) else onPlayOrRestore(position, item)
        }
        b.cardFavBtn.setOnClickListener { onFav(item) }
        b.cardDeleteBtn.setOnClickListener { onDelete(item) }
        b.cardThumb.setOnClickListener { handleCardClick(position, item) }
        b.root.setOnClickListener { handleCardClick(position, item) }
        b.root.setOnLongClickListener {
            handleLongPress(item)
            true
        }
    }

    private fun bindGrid(holder: GridVH, item: VideoItem, position: Int) {
        val b = holder.binding
        bindCommon(b.root, b.cardThumb, b.cardPhotoBadge, b.cardWmBadge, b.cardSelectCheck, b.cardAvatar, item)

        b.cardAuthor.text = item.author
        if (trashMode && item.deletedAt != null) {
            val msLeft = (item.deletedAt + VaultRepository.SEVEN_DAYS_MS) - System.currentTimeMillis()
            val daysLeft = max(1L, TimeUnit.MILLISECONDS.toDays(msLeft) + 1L)
            b.cardMeta.text = "${daysLeft}d left"
            b.cardPrimaryBtn.text = "↺"
            b.cardFavBtn.visibility = View.GONE
        } else {
            b.cardMeta.text = "${item.quality} • ${sizeLabel(item.sizeBytes)}"
            b.cardPrimaryBtn.text = "▶"
            b.cardFavBtn.visibility = View.VISIBLE
            b.cardFavBtn.alpha = if (item.favorite) 1.0f else 0.4f
        }

        b.cardAuthor.setOnClickListener { onProfile(item) }
        b.cardPrimaryBtn.setOnClickListener {
            if (selectionMode) toggleSelection(item) else onPlayOrRestore(position, item)
        }
        b.cardFavBtn.setOnClickListener { onFav(item) }
        b.cardDeleteBtn.setOnClickListener { onDelete(item) }
        b.cardThumb.setOnClickListener { handleCardClick(position, item) }
        b.root.setOnClickListener { handleCardClick(position, item) }
        b.root.setOnLongClickListener {
            handleLongPress(item)
            true
        }
    }

    private fun handleCardClick(position: Int, item: VideoItem) {
        if (selectionMode) toggleSelection(item) else onPlayOrRestore(position, item)
    }

    private fun handleLongPress(item: VideoItem) {
        if (selectionMode) toggleSelection(item) else onLongPressItem(item)
    }

    private fun bindCommon(
        root: View,
        thumb: ImageView,
        photoBadge: TextView,
        wmBadge: TextView,
        check: TextView,
        avatar: ImageView,
        item: VideoItem
    ) {
        photoBadge.visibility = if (item.quality.equals(PHOTO, true)) View.VISIBLE else View.GONE
        wmBadge.visibility = if (item.watermarked) View.VISIBLE else View.GONE

        val selected = selectedIds.contains(item.id)
        check.visibility = if (selectionMode) View.VISIBLE else View.GONE
        check.text = if (selected) "✓" else ""
        root.alpha = if (selectionMode && !selected) 0.55f else 1.0f

        bindThumb(thumb, item)
        bindAvatar(avatar, item)
    }

    private fun bindAvatar(imageView: ImageView, item: VideoItem) {
        val avFile = repo.avatarFile(item)
        if (avFile != null) {
            imageView.load(avFile) {
                size(96, 96)
                placeholder(android.R.drawable.sym_def_app_icon)
                error(android.R.drawable.sym_def_app_icon)
                transformations(CircleCropTransformation())
            }
            imageView.setOnClickListener {
                if (avFile.exists()) onAvatar(item) else onProfile(item)
            }
        } else {
            imageView.setImageResource(android.R.drawable.sym_def_app_icon)
            imageView.setOnClickListener { onProfile(item) }
        }
    }

    private fun bindThumb(thumb: ImageView, item: VideoItem) {
        val key = item.filename
        thumb.tag = key

        if (item.quality.equals(PHOTO, true)) {
            val cover = item.cover.takeIf { it.isNotBlank() }
                ?: item.avatarUrl.takeIf { it.isNotBlank() }
            if (cover != null) {
                thumb.load(cover) {
                    size(360, 480)
                    crossfade(120)
                }
            } else {
                thumb.setImageResource(android.R.drawable.ic_menu_gallery)
            }
            return
        }

        val cached = thumbCache.get(key)
        if (cached != null && !cached.isRecycled) {
            thumb.setImageBitmap(cached)
            return
        }

        thumb.setImageResource(android.R.drawable.ic_menu_gallery)
        if (thumbExecutor.isShutdown) return

        val file = repo.videoFile(item)
        thumbExecutor.execute {
            val bitmap = runCatching {
                if (!file.exists()) return@runCatching null
                val retriever = MediaMetadataRetriever()
                try {
                    retriever.setDataSource(file.absolutePath)
                    val raw = retriever.getFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                    raw?.let { scaleThumbnail(it) }
                } finally {
                    retriever.release()
                }
            }.getOrNull()

            mainHandler.post {
                if (bitmap != null) {
                    thumbCache.put(key, bitmap)
                    if (thumb.tag == key) thumb.setImageBitmap(bitmap)
                } else if (thumb.tag == key) {
                    val fallback = item.cover.takeIf { it.isNotBlank() }
                        ?: item.avatarUrl.takeIf { it.isNotBlank() }
                    if (fallback != null) {
                        thumb.load(fallback) {
                            size(360, 480)
                            crossfade(120)
                        }
                    }
                }
            }
        }
    }

    private fun scaleThumbnail(src: Bitmap): Bitmap {
        val targetWidth = 320
        if (src.width <= targetWidth) return src
        val ratio = targetWidth.toFloat() / src.width.toFloat()
        val targetHeight = (src.height * ratio).toInt().coerceAtLeast(1)
        val scaled = Bitmap.createScaledBitmap(src, targetWidth, targetHeight, true)
        if (scaled !== src) src.recycle()
        return scaled
    }

    private fun sizeLabel(bytes: Long): String {
        val mb = bytes / (1024.0 * 1024.0)
        return if (mb >= 1.0) String.format("%.1f MB", mb) else "${bytes / 1024} KB"
    }

    class ListVH(val binding: ItemVideoCardBinding) : RecyclerView.ViewHolder(binding.root)
    class GridVH(val binding: ItemVideoGridBinding) : RecyclerView.ViewHolder(binding.root)
}


