package com.tikvault.app

import android.app.AlertDialog
import android.content.SharedPreferences
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.GestureDetector
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.SeekBar
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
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
import java.io.File
import kotlin.random.Random

class FeedActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_IDS = "ids"
        const val EXTRA_START_INDEX = "start_index"
        private const val PREFS_NAME = "feed_positions"
        private const val SAVE_INTERVAL_MS = 5000L
    }

    private lateinit var binding: ActivityFeedBinding
    private lateinit var repo: VaultRepository
    private lateinit var player: ExoPlayer
    private lateinit var prefs: SharedPreferences
    private lateinit var adapter: FeedAdapter
    private var originalItems: List<VideoItem> = emptyList()
    private var items: MutableList<VideoItem> = mutableListOf()
    private var currentIdx = 0
    private var randomMode = false
    private var lastPositionSaveMs = 0L
    private var playingItemId: String? = null
    private var holding2x = false
    private val seekHandler = Handler(Looper.getMainLooper())
    private var autoSlideRunnable: Runnable? = null
    private var currentHolder: FeedAdapter.SlideVH? = null

    private val seekRunnable = object : Runnable {
        override fun run() {
            if (!this@FeedActivity::player.isInitialized) return
            val holder = currentHolder
            if (holder != null && player.duration > 0) {
                val pct = ((player.currentPosition * 1000L) / player.duration).toInt().coerceIn(0, 1000)
                holder.binding.feedSeekBar.progress = pct
            }
            val now = System.currentTimeMillis()
            if (player.isPlaying && now - lastPositionSaveMs > SAVE_INTERVAL_MS) {
                saveCurrentPosition()
            }
            seekHandler.postDelayed(this, 100L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityFeedBinding.inflate(layoutInflater)
        setContentView(binding.root)

        // OPPO Find X6 / edge-to-edge: keep controls clear of status bar + gesture area.
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val baseTop = (8 * resources.displayMetrics.density).toInt()
            binding.feedTopBar.updatePadding(top = baseTop + bars.top)
            binding.feedPager.updatePadding(bottom = bars.bottom)
            insets
        }
        ViewCompat.requestApplyInsets(binding.root)

        prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
        repo = VaultRepository(filesDir)
        val ids = intent.getStringArrayListExtra(EXTRA_IDS).orEmpty()
        val allActive = repo.listActive().associateBy { it.id }
        originalItems = ids.mapNotNull { allActive[it] }
        items = originalItems.toMutableList()
        if (items.isEmpty()) {
            finish()
            return
        }

        player = ExoPlayer.Builder(this).build().apply {
            repeatMode = Player.REPEAT_MODE_ONE
        }

        val startIdx = intent.getIntExtra(EXTRA_START_INDEX, 0).coerceIn(0, items.lastIndex)
        adapter = FeedAdapter()
        binding.feedPager.adapter = adapter
        binding.feedPager.offscreenPageLimit = 2
        binding.feedPager.setCurrentItem(startIdx, false)

        binding.feedPager.registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
            override fun onPageSelected(position: Int) {
                saveCurrentPosition()
                playAt(position)
            }
        })

        binding.feedCloseBtn.setOnClickListener { finish() }

        binding.feedRandomBtn.alpha = 0.6f
        binding.feedRandomBtn.setOnClickListener { toggleRandomMode() }

        binding.feedLikeBtn.setOnClickListener {
            val item = items.getOrNull(currentIdx) ?: return@setOnClickListener
            val fav = repo.toggleFavorite(item.id)
            items[currentIdx] = item.copy(favorite = fav)
            originalItems = originalItems.map { if (it.id == item.id) it.copy(favorite = fav) else it }
            updateTopLike(fav)
        }

        binding.feedDeleteBtn.setOnClickListener {
            val item = items.getOrNull(currentIdx) ?: return@setOnClickListener
            AlertDialog.Builder(this)
                .setTitle("Move to Trash?")
                .setMessage("Move this post by ${item.author} to Trash? (Auto-deletes after 7 days)")
                .setPositiveButton("Delete") { _, _ ->
                    val removePos = currentIdx
                    saveCurrentPosition()
                    runCatching { player.pause() }
                    runCatching { player.clearMediaItems() }
                    seekHandler.removeCallbacks(seekRunnable)
                    currentHolder?.binding?.playerView?.player = null
                    currentHolder = null
                    repo.softDelete(item.id)
                    items.removeAt(removePos)
                    originalItems = originalItems.filterNot { it.id == item.id }
                    Toast.makeText(this, "Moved to Trash", Toast.LENGTH_SHORT).show()
                    if (items.isEmpty()) {
                        finish()
                        return@setPositiveButton
                    }
                    adapter.notifyItemRemoved(removePos)
                    adapter.notifyItemRangeChanged(removePos, (items.size - removePos).coerceAtLeast(0))
                    val nextPos = removePos.coerceAtMost(items.lastIndex)
                    currentIdx = nextPos
                    playingItemId = null
                    binding.feedCounterText.text = "${nextPos + 1} / ${items.size}"
                    binding.feedPager.setCurrentItem(nextPos, false)
                    binding.feedPager.post {
                        if (!isFinishing && !isDestroyed) playAt(nextPos)
                    }
                }
                .setNegativeButton("Cancel", null)
                .show()
        }

        binding.feedPager.post { playAt(startIdx) }
    }

    private fun playAt(position: Int) {
        stopAutoSlide()
        resetSpeed()
        currentIdx = position
        val item = items.getOrNull(position) ?: return
        binding.feedCounterText.text = "${position + 1} / ${items.size}"
        updateTopLike(item.favorite)

        val rv = binding.feedPager.getChildAt(0) as? RecyclerView
        val holder = rv?.findViewHolderForAdapterPosition(position) as? FeedAdapter.SlideVH
        if (currentHolder !== holder) {
            currentHolder?.binding?.playerView?.player = null
        }
        currentHolder = holder

        val file = repo.videoFile(item)
        if (!file.exists() || file.length() == 0L) {
            player.pause()
            player.clearMediaItems()
            seekHandler.removeCallbacks(seekRunnable)
            holder?.binding?.playerView?.player = null
            AlertDialog.Builder(this)
                .setTitle("Media file missing")
                .setMessage("The file for ${item.author} is missing or empty on disk.")
                .setPositiveButton("Move to Trash") { _, _ ->
                    repo.softDelete(item.id)
                    val removePos = position
                    if (removePos in items.indices) items.removeAt(removePos)
                    originalItems = originalItems.filterNot { it.id == item.id }
                    if (items.isEmpty()) {
                        finish()
                    } else {
                        adapter.notifyItemRemoved(removePos)
                        val nextPos = removePos.coerceAtMost(items.lastIndex)
                        currentIdx = nextPos
                        playingItemId = null
                        binding.feedPager.setCurrentItem(nextPos, false)
                        binding.feedPager.post { if (!isFinishing && !isDestroyed) playAt(nextPos) }
                    }
                }
                .setNegativeButton("Skip", null)
                .show()
            return
        }
        val isPhoto = item.quality == "PHOTO" || file.extension.equals("jpg", true) || file.extension.equals("jpeg", true) || file.extension.equals("png", true)

        holder?.let { vh ->
            if (isPhoto) {
                vh.binding.playerView.player = null
                vh.binding.playerView.visibility = View.GONE
                vh.binding.feedSeekBar.visibility = View.GONE
                val slides = (listOf(file) + item.extraImages.map { name -> File(repo.videosDir, name) })
                    .filter { f -> f.exists() && f.length() > 0L }
                    .ifEmpty { listOf(file) }
                val pager = vh.binding.feedPhotoPager
                pager.visibility = View.VISIBLE
                pager.adapter = PhotoPagerAdapter(slides)
                pager.offscreenPageLimit = 1
                val indicator = vh.binding.feedPhotoIndicator
                if (slides.size > 1) {
                    indicator.visibility = View.VISIBLE
                    indicator.text = "1 / ${slides.size}  ← swipe →"
                    startAutoSlide(pager, slides.size)
                } else {
                    indicator.visibility = View.GONE
                }
                (pager.getTag(R.id.feedPhotoPager) as? ViewPager2.OnPageChangeCallback)?.let { pager.unregisterOnPageChangeCallback(it) }
                val cb = object : ViewPager2.OnPageChangeCallback() {
                    override fun onPageSelected(p: Int) {
                        if (slides.size > 1) indicator.text = "${p + 1} / ${slides.size}"
                    }

                    override fun onPageScrollStateChanged(state: Int) {
                        if (state == ViewPager2.SCROLL_STATE_DRAGGING) {
                            stopAutoSlide()
                        } else if (state == ViewPager2.SCROLL_STATE_IDLE && slides.size > 1) {
                            startAutoSlide(pager, slides.size)
                        }
                    }
                }
                pager.registerOnPageChangeCallback(cb)
                pager.setTag(R.id.feedPhotoPager, cb)
            } else {
                vh.binding.feedPhotoPager.adapter = null
                vh.binding.feedPhotoPager.visibility = View.GONE
                vh.binding.feedPhotoIndicator.visibility = View.GONE
                vh.binding.playerView.visibility = View.VISIBLE
                vh.binding.feedSeekBar.visibility = View.VISIBLE
                vh.binding.playerView.player = player
            }
            vh.binding.pauseIndicator.visibility = View.GONE
            vh.binding.feedCaptionText.visibility = View.GONE
        }

        if (isPhoto) {
            player.pause()
            player.clearMediaItems()
            seekHandler.removeCallbacks(seekRunnable)
            playingItemId = item.id
            return
        }

        // If the ViewPager2 view holder isn't ready yet (common after delete/page switch),
        // prepare/play now and retry attaching the PlayerView on the next layout pass.
        if (holder == null) {
            if (playingItemId != item.id) {
                val resumeMs = prefs.getLong(positionKey(item.id), 0L)
                player.setMediaItem(MediaItem.fromUri(Uri.fromFile(file)))
                player.prepare()
                if (resumeMs > 0L) player.seekTo(resumeMs)
                player.volume = 1f
                player.repeatMode = Player.REPEAT_MODE_ONE
                player.playWhenReady = true
                playingItemId = item.id
                lastPositionSaveMs = System.currentTimeMillis()
                seekHandler.removeCallbacks(seekRunnable)
                seekHandler.post(seekRunnable)
            }
            binding.feedPager.post {
                if (!isFinishing && !isDestroyed && currentIdx == position) {
                    val h = (binding.feedPager.getChildAt(0) as? RecyclerView)
                        ?.findViewHolderForAdapterPosition(position) as? FeedAdapter.SlideVH
                    if (h != null) {
                        currentHolder?.binding?.playerView?.player = null
                        currentHolder = h
                        h.binding.feedPhotoPager.adapter = null
                        h.binding.feedPhotoPager.visibility = View.GONE
                        h.binding.feedPhotoIndicator.visibility = View.GONE
                        h.binding.playerView.visibility = View.VISIBLE
                        h.binding.feedSeekBar.visibility = View.VISIBLE
                        h.binding.playerView.player = player
                        h.binding.pauseIndicator.visibility = View.GONE
                        h.binding.feedCaptionText.visibility = View.GONE
                    }
                }
            }
            return
        }

        if (playingItemId == item.id) {
            // Already prepared (e.g. re-attach after layout). Just ensure it's playing/attached.
            holder.binding.playerView.player = player
            if (!player.isPlaying && player.playbackState != Player.STATE_IDLE) {
                player.playWhenReady = true
            }
            return
        }

        val resumeMs = prefs.getLong(positionKey(item.id), 0L)
        player.setMediaItem(MediaItem.fromUri(Uri.fromFile(file)))
        player.prepare()
        if (resumeMs > 0L) {
            player.seekTo(resumeMs)
        }
        player.volume = 1f
        player.repeatMode = Player.REPEAT_MODE_ONE
        player.playWhenReady = true
        playingItemId = item.id
        lastPositionSaveMs = System.currentTimeMillis()
        seekHandler.removeCallbacks(seekRunnable)
        seekHandler.post(seekRunnable)
    }

    private fun toggleRandomMode() {
        randomMode = !randomMode
        binding.feedRandomBtn.text = if (randomMode) "Random: ON" else "Random: OFF"
        binding.feedRandomBtn.alpha = if (randomMode) 1.0f else 0.6f
        if (items.size < 2) return

        saveCurrentPosition()
        val currentId = items.getOrNull(currentIdx)?.id
        if (randomMode) {
            val shuffled = originalItems.toMutableList()
            for (i in shuffled.lastIndex downTo 1) {
                val j = Random.nextInt(i + 1)
                val tmp = shuffled[i]
                shuffled[i] = shuffled[j]
                shuffled[j] = tmp
            }
            items = shuffled
            adapter.notifyDataSetChanged()
            binding.feedPager.setCurrentItem(0, false)
            playAt(0)
            Toast.makeText(this, "Random order ON", Toast.LENGTH_SHORT).show()
        } else {
            items = originalItems.toMutableList()
            adapter.notifyDataSetChanged()
            val newIdx = currentId?.let { id -> items.indexOfFirst { it.id == id } }?.takeIf { it >= 0 } ?: 0
            binding.feedPager.setCurrentItem(newIdx, false)
            playAt(newIdx)
            Toast.makeText(this, "Normal order", Toast.LENGTH_SHORT).show()
        }
    }

    private fun positionKey(id: String): String = "pos_$id"

    private fun resetSavedPosition(item: VideoItem?) {
        if (item == null) return
        prefs.edit().putLong(positionKey(item.id), 0L).apply()
    }

    private fun saveCurrentPosition() {
        if (!this::player.isInitialized) return
        val item = items.getOrNull(currentIdx) ?: return
        if (player.mediaItemCount == 0) return
        val pos = runCatching { player.currentPosition }.getOrDefault(0L)
        if (pos >= 0L) {
            prefs.edit().putLong(positionKey(item.id), pos).apply()
        }
        lastPositionSaveMs = System.currentTimeMillis()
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
        if (wasPlaying) {
            player.pause()
            saveCurrentPosition()
        }
        AvatarViewer.show(this, repo.avatarFile(item), item.nickname, item.author) {
            if (wasPlaying) player.play()
        }
    }

    override fun onPause() {
        stopAutoSlide()
        resetSpeed()
        saveCurrentPosition()
        seekHandler.removeCallbacks(seekRunnable)
        if (this::player.isInitialized) {
            player.playWhenReady = false
            player.pause()
        }
        super.onPause()
    }

    override fun onDestroy() {
        stopAutoSlide()
        saveCurrentPosition()
        seekHandler.removeCallbacks(seekRunnable)
        if (this::player.isInitialized) player.release()
        super.onDestroy()
    }

    private fun startAutoSlide(pager: ViewPager2, count: Int) {
        stopAutoSlide()
        if (count <= 1) return
        val r = object : Runnable {
            override fun run() {
                if (isFinishing || isDestroyed || pager.visibility != View.VISIBLE) return
                val next = (pager.currentItem + 1) % count
                pager.setCurrentItem(next, true)
                seekHandler.postDelayed(this, 2200L)
            }
        }
        autoSlideRunnable = r
        seekHandler.postDelayed(r, 2200L)
    }

    private fun stopAutoSlide() {
        autoSlideRunnable?.let { seekHandler.removeCallbacks(it) }
        autoSlideRunnable = null
    }

    private fun resetSpeed() {
        holding2x = false
        if (this::binding.isInitialized) {
            binding.feedPager.isUserInputEnabled = true
        }
        currentHolder?.binding?.speedIndicator?.visibility = View.GONE
        if (this::player.isInitialized) {
            runCatching { player.setPlaybackSpeed(1.0f) }
        }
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
            b.feedWmBadge.visibility = if (item.watermarked) View.VISIBLE else View.GONE
            b.feedSeekBar.progress = 0
            b.speedIndicator.visibility = View.GONE
            b.feedPhotoPager.adapter = null
            b.feedPhotoPager.visibility = View.GONE
            b.feedPhotoIndicator.visibility = View.GONE

            val avFile = repo.avatarFile(item)
            if (avFile != null && avFile.exists()) {
                b.feedAvatar.load(avFile) { transformations(CircleCropTransformation()) }
                b.feedAvatar.setOnClickListener { showAvatarViewer(item) }
            } else {
                b.feedAvatar.setImageResource(android.R.drawable.sym_def_app_icon)
                b.feedAvatar.setOnClickListener { showProfilePopup(item) }
            }

            b.feedAuthorRow.setOnClickListener { showProfilePopup(item) }
            b.feedCaptionText.visibility = View.GONE
            b.feedInfoBtn.setOnClickListener {
                b.feedCaptionText.visibility = if (b.feedCaptionText.visibility == View.VISIBLE) View.GONE else View.VISIBLE
            }

            val detector = GestureDetector(
                this@FeedActivity,
                object : GestureDetector.SimpleOnGestureListener() {
                    override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                        if (player.isPlaying) {
                            player.pause()
                            saveCurrentPosition()
                            b.pauseIndicator.animate().cancel()
                            b.pauseIndicator.alpha = 0f
                            b.pauseIndicator.scaleX = 0.85f
                            b.pauseIndicator.scaleY = 0.85f
                            b.pauseIndicator.visibility = View.VISIBLE
                            b.pauseIndicator.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(150L).start()
                        } else {
                            player.play()
                            b.pauseIndicator.animate().cancel()
                            b.pauseIndicator.animate().alpha(0f).scaleX(0.9f).scaleY(0.9f).setDuration(130L)
                                .withEndAction { b.pauseIndicator.visibility = View.GONE }
                                .start()
                        }
                        return true
                    }

                    override fun onLongPress(e: MotionEvent) {
                        if (!player.isPlaying) return
                        holding2x = true
                        binding.feedPager.isUserInputEnabled = false
                        player.setPlaybackSpeed(2.0f)
                        b.speedIndicator.visibility = View.VISIBLE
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
                if ((event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) && holding2x) {
                    resetSpeed()
                    return@setOnTouchListener true
                }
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

    private class PhotoPagerAdapter(private val files: List<File>) : RecyclerView.Adapter<PhotoPagerAdapter.PhotoVH>() {
        class PhotoVH(val image: ImageView) : RecyclerView.ViewHolder(image)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): PhotoVH {
            val iv = ImageView(parent.context).apply {
                layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                scaleType = ImageView.ScaleType.FIT_CENTER
                contentDescription = "Saved photo"
            }
            return PhotoVH(iv)
        }

        override fun getItemCount(): Int = files.size

        override fun onBindViewHolder(holder: PhotoVH, position: Int) {
            holder.image.load(files[position]) {
                size(1440, 2560)
                crossfade(100)
            }
        }
    }
}




