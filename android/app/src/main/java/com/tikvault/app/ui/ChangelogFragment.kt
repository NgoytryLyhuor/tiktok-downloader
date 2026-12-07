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

        binding.roadmapText.text = """
            • Per-creator folders — Group saved videos by creator.
            • Auto-scroll carousel slides — Swipe horizontally through multi-photo posts.
        """.trimIndent()

        binding.changelogText.text = """
            v1.2.2 (Latest)
            • Simplified Watch Feed top bar: removed Shuffle, Auto, Sound, and Delete buttons; added Random: ON/OFF toggle to scroll & play videos in random order.
            • Removed Share button from Saved Library cards for a cleaner UI.

            v1.2.1
            • Clean Watch Feed: Moved top & bottom controls outside the video frame so zero buttons or text block the video on Oppo Find X6.
            • Added PHOTO slide viewer inside Watch Feed.
            • Renamed Info tab to Changelog with Roadmap & Version History cards matching the web app.

            v1.2.0
            • Added Grid/List toggle, local MP4 thumbnails, and PHOTO/WM badges.
            • Added Bulk Select (Select All, Favorite, Move to Trash, Export .txt) & Sort (Newest, Oldest, Author, Largest).
            • Added Queue Dashboard, Cancel batch, Retry Failed, Playback Resume, Shuffle & Auto-Next, and Share Out.
            • Added creator avatar dedupe & full-screen pinch-to-zoom profile image viewer.
            • Hardened .zip Backup & Restore with Zip-Slip protection.

            v1.1.0
            • Added 7-day Trash with Restore & automatic expiration.
            • Added thin Seek Bar, double-tap heart animation, and @username Go bar in TikTok WebView.

            v1.0.0
            • Initial native release: WorkManager screen-off downloads, private internal storage, ExoPlayer vertical feed, and Android Share Target.
        """.trimIndent()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
