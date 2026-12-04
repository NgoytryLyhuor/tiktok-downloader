package com.tikvault.app.ui

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import coil.load
import coil.transform.CircleCropTransformation
import com.tikvault.app.data.VaultRepository
import com.tikvault.app.data.VideoItem
import com.tikvault.app.databinding.ItemVideoCardBinding
import java.util.concurrent.TimeUnit
import kotlin.math.max

class VideoAdapter(
    private val repo: VaultRepository,
    private val onPlayOrRestore: (Int, VideoItem) -> Unit,
    private val onFav: (VideoItem) -> Unit,
    private val onDelete: (VideoItem) -> Unit,
    private val onProfile: (VideoItem) -> Unit,
    private val onAvatar: (VideoItem) -> Unit
) : RecyclerView.Adapter<VideoAdapter.VH>() {

    private var items: List<VideoItem> = emptyList()
    private var trashMode: Boolean = false

    fun submitList(list: List<VideoItem>, isTrash: Boolean) {
        items = list
        trashMode = isTrash
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val binding = ItemVideoCardBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return VH(binding)
    }

    override fun getItemCount(): Int = items.size

    override fun onBindViewHolder(holder: VH, position: Int) {
        val item = items[position]
        val b = holder.binding
        b.cardAuthor.text = item.author
        val mb = item.sizeBytes / (1024.0 * 1024.0)
        val sizeStr = if (mb >= 1.0) String.format("%.1f MB", mb) else "${item.sizeBytes / 1024} KB"

        if (trashMode && item.deletedAt != null) {
            val msLeft = (item.deletedAt + VaultRepository.SEVEN_DAYS_MS) - System.currentTimeMillis()
            val daysLeft = max(1L, TimeUnit.MILLISECONDS.toDays(msLeft) + 1L)
            b.cardMeta.text = "${daysLeft}d left • ${item.title}"
            b.cardPrimaryBtn.text = "Restore"
            b.cardFavBtn.visibility = android.view.View.GONE
        } else {
            b.cardMeta.text = "${item.quality} • $sizeStr • ${item.title}"
            b.cardPrimaryBtn.text = "Play"
            b.cardFavBtn.visibility = android.view.View.VISIBLE
            b.cardFavBtn.alpha = if (item.favorite) 1.0f else 0.4f
        }

        val avFile = repo.avatarFile(item)
        if (avFile != null && avFile.exists()) {
            b.cardAvatar.load(avFile) {
                transformations(CircleCropTransformation())
            }
            b.cardAvatar.setOnClickListener { onAvatar(item) }
        } else {
            b.cardAvatar.setImageResource(android.R.drawable.sym_def_app_icon)
            b.cardAvatar.setOnClickListener { onProfile(item) }
        }

        b.cardAuthor.setOnClickListener { onProfile(item) }
        b.cardPrimaryBtn.setOnClickListener { onPlayOrRestore(position, item) }
        b.cardFavBtn.setOnClickListener { onFav(item) }
        b.cardDeleteBtn.setOnClickListener { onDelete(item) }
    }

    class VH(val binding: ItemVideoCardBinding) : RecyclerView.ViewHolder(binding.root)
}
