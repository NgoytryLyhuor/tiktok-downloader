package com.tikvault.app.ui

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.Fragment
import com.tikvault.app.databinding.FragmentChangelogBinding

class ChangelogFragment : Fragment() {
    private var _binding: FragmentChangelogBinding? = null
    private val binding get() = _binding!!

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentChangelogBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        binding.changelogText.text = """
            TikVault Android v1.2.0
            Built for Oppo Find X6 (120Hz)

            Features:
            • In-App TikTok WebView: Log in once, browse your Liked/Saved tabs, auto-scroll, and tap Grab & Save.
            • Smarter Grab: Collects both /video/ and /photo/ links, dedupes them, accumulates across grabs/scrolls, and queues directly without a Save-As dialog (long-press the count to clear).
            • Background Screen-Off Downloader: Uses Android WorkManager + Foreground Service so downloads keep running with screen off.
            • Queue Dashboard: See live progress plus saved/skipped/failed counts. Cancel a running batch or retry only the failed links.
            • Private Internal Storage: Videos & creator avatars stay inside the app (never shown in Phone Gallery).
            • Thumbnail Cards & Grid View: Local MP4 thumbnails, a PHOTO badge, and a one-tap Grid/List switch.
            • 120Hz ExoPlayer Vertical Feed: Swipe up/down, double-tap to Like (♥), single-tap to Pause, thin Seek Bar, Sound toggle, and a WM badge for watermarked sources.
            • Playback Resume: Each video remembers where you stopped and continues from there.
            • Shuffle & Auto-Next: Randomize the feed with Fisher-Yates or let it advance automatically through the next slides.
            • Offline Creator Profile Popup: Tap any creator avatar/@username to view their picture & filter their videos. Tap the photo again for a full-screen, pinch-to-zoom profile image view.
            • Saved Library Tools: Search, favorite-only filter, and sort by Newest / Oldest / Author / Largest.
            • Bulk Select: Long-press a card to select, then Select All, bulk Favorite, Move to Trash, or export the selected TikTok links as .txt.
            • Share Out: Send any saved video (or photo) to another app via Android's share sheet.
            • 7-Day Trash: Deleted videos stay in Trash for 7 days with Restore before permanent deletion.
            • Vault Backup & Restore: Export/import your entire library as a .zip file.
            • Android Share Target: Share any video from TikTok directly to TikVault.
        """.trimIndent()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
