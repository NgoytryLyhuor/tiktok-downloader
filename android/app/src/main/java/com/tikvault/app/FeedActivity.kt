package com.tikvault.app

import android.app.AlertDialog
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.GestureDetector
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.SeekBar
import androidx.appcompat.app.AppCompatActivity
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import coil.load
import coil.transform.CircleCropTransformation
import com.tikvault.app.data.VaultRepository
import com.tikvault.app.data.VideoItem
import com.tikvault.app.databinding.ActivityFeedBinding
import com.tikvault.app.databinding.DialogProfileBinding
import com.tikvault.app.databinding.ItemFeedSlideBinding
import com.tikvault.app.ui.AvatarViewer

class FeedActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_IDS = "ids"
        const val EXTRA_START_INDEX = "start_index"
    }

    private lateinit var binding: ActivityFeedBinding
    private lateinit var repo: VaultRepository
    private lateinit var player: ExoPlayer
    private var items: MutableList<VideoItem> = mutableListOf()
    private var currentIdx = 0
    private var isMuted = false
    private val seekHandler = Handler(Looper.getMainLooper())
    private var currentHolder: FeedAdapter.SlideVH? = null

    private val seekRunnable = object : Runnable {
        override fun run() {
            val holder = currentHolder
            if (holder != null && player.duration > 0) {
                val pct = ((player.currentPosition * 1000L) / player.duration).toInt().coerceIn(0, 1000)
                holder.binding.feedSeekBar.progress = pct
            }
            seekHandler.postDelayed(this, 100L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityFeedBinding.inflate(layoutInflater)
        setContentView(binding.root)

        repo = VaultRepository(filesDir)
        val ids = intent.getStringArrayListExtra(EXTRA_IDS).orEmpty()
        val allActive = repo.listActive().associateBy { it.id }
        items = ids.mapNotNull { allActive[it] }.toMutableList()
        if (items.isEmpty()) {
            finish()
            return
        }

        player = ExoPlayer.Builder(this).build().apply {
            repeatMode = Player.REPEAT_MODE_ONE
        }

        val startIdx = intent.getIntExtra(EXTRA_START_INDEX, 0).coerceIn(0, items.lastIndex)
        val adapter = FeedAdapter()
        binding.feedPager.adapter = adapter
        binding.feedPager.offscreenPageLimit = 2
        binding.feedPager.setCurrentItem(startIdx, false)

        binding.feedPager.registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
            override fun onPageSelected(position: Int) {
                playAt(position)
            }
        })

        binding.feedCloseBtn.setOnClickListener { finish() }

        binding.feedMuteBtn.setOnClickListener {
            isMuted = !isMuted
            player.volume = if (isMuted) 0f else 1f
            binding.feedMuteBtn.text = if (isMuted) "Sound: OFF" else "Sound: ON"
        }

        binding.feedLikeBtn.setOnClickListener {
            val item = items.getOrNull(currentIdx) ?: return@setOnClickListener
            val fav = repo.toggleFavorite(item.id)
            items[currentIdx] = item.copy(favorite = fav)
            updateTopLike(fav)
        }

        binding.feedDeleteBtn.setOnClickListener {
            val item = items.getOrNull(currentIdx) ?: return@setOnClickListener
            AlertDialog.Builder(this)
                .setTitle("Move to Trash?")
                .setMessage("Move ${item.author} video to Trash? (Auto-deletes after 7 days)")
                .setPositiveButton("Move") { _, _ ->
                    repo.softDelete(item.id)
                    items.removeAt(currentIdx)
                    if (items.isEmpty()) {
                        finish()
                    } else {
                        adapter.notifyDataSetChanged()
                        val nextIdx = currentIdx.coerceAtMost(items.lastIndex)
                        binding.feedPager.setCurrentItem(nextIdx, false)
                        playAt(nextIdx)
                    }
                }
                .setNegativeButton("Cancel", null)
                .show()
        }

        binding.feedPager.post { playAt(startIdx) }
    }

    private fun playAt(position: Int) {
        currentIdx = position
        val item = items.getOrNull(position) ?: return
        binding.feedCounterText.text = "${position + 1} / ${items.size}"
        updateTopLike(item.favorite)

        val rv = binding.feedPager.getChildAt(0) as? RecyclerView
        val holder = rv?.findViewHolderForAdapterPosition(position) as? FeedAdapter.SlideVH
        currentHolder?.binding?.playerView?.player = null
        currentHolder = holder

        holder?.let {
            it.binding.playerView.player = player
            it.binding.pauseIndicator.visibility = View.GONE
        }

        val file = repo.videoFile(item)
        player.setMediaItem(MediaItem.fromUri(Uri.fromFile(file)))
        player.prepare()
        player.volume = if (isMuted) 0f else 1f
        player.playWhenReady = true
        seekHandler.removeCallbacks(seekRunnable)
        seekHandler.post(seekRunnable)
    }

    private fun updateTopLike(fav: Boolean) {
        binding.feedLikeBtn.alpha = if (fav) 1.0f else 0.45f
    }

    private fun showProfilePopup(item: VideoItem) {
        val dlg = DialogProfileBinding.inflate(layoutInflater)
        val avFile = repo.avatarFile(item)
        val hasAvatar = avFile != null && avFile.exists()
        if (hasAvatar) {
            dlg.dialogAvatar.load(avFile) { transformations(CircleCropTransformation()) }
        }
        dlg.dialogAvatarHint.visibility = if (hasAvatar) View.VISIBLE else View.GONE
        dlg.dialogNickname.text = item.nickname
        dlg.dialogHandle.text = item.author
        val count = items.count { it.author == item.author }
        dlg.dialogCount.text = "$count video(s) in current feed"

        val dialog = AlertDialog.Builder(this)
            .setView(dlg.root)
            .setNegativeButton("Close", null)
            .show()

        dlg.dialogAvatar.setOnClickListener {
            if (!hasAvatar) return@setOnClickListener
            dialog.dismiss()
            showAvatarViewer(item)
        }
    }

    private fun showAvatarViewer(item: VideoItem) {
        val wasPlaying = player.isPlaying
        if (wasPlaying) player.pause()
        AvatarViewer.show(this, repo.avatarFile(item), item.nickname, item.author) {
            if (wasPlaying) player.play()
        }
    }

    override fun onDestroy() {
        seekHandler.removeCallbacks(seekRunnable)
        player.release()
        super.onDestroy()
    }

    inner class FeedAdapter : RecyclerView.Adapter<FeedAdapter.SlideVH>() {
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): SlideVH {
            val b = ItemFeedSlideBinding.inflate(LayoutInflater.from(parent.context), parent, false)
            return SlideVH(b)
        }

        override fun getItemCount(): Int = items.size

        override fun onBindViewHolder(holder: SlideVH, position: Int) {
            val item = items[position]
            val b = holder.binding
            b.feedAuthorText.text = item.author
            b.feedCaptionText.text = item.title
            b.feedSeekBar.progress = 0

            val avFile = repo.avatarFile(item)
            if (avFile != null && avFile.exists()) {
                b.feedAvatar.load(avFile) { transformations(CircleCropTransformation()) }
                b.feedAvatar.setOnClickListener { showAvatarViewer(item) }
            } else {
                b.feedAvatar.setImageResource(android.R.drawable.sym_def_app_icon)
                b.feedAvatar.setOnClickListener { showProfilePopup(item) }
            }

            b.feedAuthorRow.setOnClickListener { showProfilePopup(item) }

            val detector = GestureDetector(
                this@FeedActivity,
                object : GestureDetector.SimpleOnGestureListener() {
                    override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                        if (player.isPlaying) {
                            player.pause()
                            b.pauseIndicator.visibility = View.VISIBLE
                        } else {
                            player.play()
                            b.pauseIndicator.visibility = View.GONE
                        }
                        return true
                    }

                    override fun onDoubleTap(e: MotionEvent): Boolean {
                        b.heartPopView.visibility = View.VISIBLE
                        b.heartPopView.scaleX = 0.5f
                        b.heartPopView.scaleY = 0.5f
                        b.heartPopView.alpha = 1f
                        b.heartPopView.animate()
                            .scaleX(1.25f)
                            .scaleY(1.25f)
                            .alpha(0f)
                            .setDuration(450L)
                            .withEndAction { b.heartPopView.visibility = View.GONE }
                            .start()

                        if (!items[position].favorite) {
                            repo.toggleFavorite(item.id)
                            items[position] = items[position].copy(favorite = true)
                            if (position == currentIdx) updateTopLike(true)
                        }
                        return true
                    }
                }
            )

            b.playerView.setOnTouchListener { _, event ->
                detector.onTouchEvent(event)
                true
            }

            b.feedSeekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (fromUser && player.duration > 0) {
                        player.seekTo((progress * player.duration) / 1000L)
                    }
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }

        inner class SlideVH(val binding: ItemFeedSlideBinding) : RecyclerView.ViewHolder(binding.root)
    }
}
