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
            TikVault Android v1.0.0
            Built for Oppo Find X6 (120Hz)

            Features:
            • In-App TikTok WebView: Log in once, browse your Liked/Saved tabs, auto-scroll, and tap Grab & Save.
            • Background Screen-Off Downloader: Uses Android WorkManager + Foreground Service so downloads keep running with screen off.
            • Private Internal Storage: Videos & creator avatars stay inside the app (never shown in Phone Gallery).
            • 120Hz ExoPlayer Vertical Feed: Swipe up/down, double-tap to Like (♥), single-tap to Pause, thin Seek Bar, and Sound toggle.
            • Offline Creator Profile Popup: Tap any creator avatar/@username to view their picture & filter their videos. Tap the photo again for a full-screen, pinch-to-zoom profile image view.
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
