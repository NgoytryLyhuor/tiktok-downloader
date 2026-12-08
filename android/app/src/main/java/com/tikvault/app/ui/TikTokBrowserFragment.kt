package com.tikvault.app.ui

import android.annotation.SuppressLint
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.tikvault.app.MainActivity
import com.tikvault.app.data.PublicStorageHelper
import com.tikvault.app.databinding.FragmentTiktokBrowserBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class TikTokBrowserFragment : Fragment() {

    private var _binding: FragmentTiktokBrowserBinding? = null
    private val binding get() = _binding!!
    private val handler = Handler(Looper.getMainLooper())
    private var autoScrolling = false
    private var desktopMode = true
    private val gson = Gson()
    private var pendingGrabUrls: List<String> = emptyList()
    private val accumulatedLinks = linkedSetOf<String>()

    private val saveTxtLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        val urls = pendingGrabUrls
        pendingGrabUrls = emptyList()
        if (uri != null && urls.isNotEmpty()) {
            requireContext().contentResolver.openOutputStream(uri)?.use { out ->
                out.write(urls.joinToString("\n").toByteArray(Charsets.UTF_8))
            }
            Toast.makeText(requireContext(), "Saved ${urls.size} links to .txt!", Toast.LENGTH_SHORT).show()
        }
    }

    companion object {
        private const val UA_DESKTOP = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"
        private const val UA_MOBILE = "Mozilla/5.0 (Linux; Android 14; OPPO Find X6) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"
    }

    private val scrollRunnable = object : Runnable {
        override fun run() {
            if (!autoScrolling || _binding == null) return
            binding.tiktokWebView.evaluateJavascript("window.scrollBy(0, 750);", null)
            handler.postDelayed(this, 900L)
        }
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentTiktokBrowserBinding.inflate(inflater, container, false)
        return binding.root
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val cm = CookieManager.getInstance()
        cm.setAcceptCookie(true)
        cm.setAcceptThirdPartyCookies(binding.tiktokWebView, true)

        fun applyWebMode() {
            binding.tiktokWebView.settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                setSupportZoom(true)
                builtInZoomControls = true
                displayZoomControls = false
                useWideViewPort = desktopMode
                loadWithOverviewMode = desktopMode
                userAgentString = if (desktopMode) UA_DESKTOP else UA_MOBILE
            }
            binding.modeToggleBtn.text = if (desktopMode) "Desktop" else "Mobile"
        }
        applyWebMode()

        binding.tiktokWebView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val scheme = request?.url?.scheme?.lowercase().orEmpty()
                if (scheme != "http" && scheme != "https") return true
                return false
            }
        }
        binding.tiktokWebView.webChromeClient = WebChromeClient()

        fun navigateToInput() {
            val raw = binding.usernameGoInput.text?.toString()?.trim().orEmpty()
            if (raw.isBlank()) return
            val targetUrl = if (raw.startsWith("http://") || raw.startsWith("https://")) {
                raw
            } else {
                val handle = raw.removePrefix("@")
                "https://www.tiktok.com/@$handle"
            }
            binding.tiktokWebView.loadUrl(targetUrl)
        }

        if (binding.tiktokWebView.url.isNullOrBlank()) {
            navigateToInput()
        }

        seedAccumulatedLinks()
        updateAccumulatedCount()
        binding.browserCountText.setOnLongClickListener {
            clearAccumulatedLinks()
            true
        }

        binding.modeToggleBtn.setOnClickListener {
            desktopMode = !desktopMode
            applyWebMode()
            binding.tiktokWebView.reload()
        }

        binding.usernameGoBtn.setOnClickListener { navigateToInput() }
        binding.usernameGoInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_GO) {
                navigateToInput()
                true
            } else false
        }

        binding.browserBackBtn.setOnClickListener {
            if (binding.tiktokWebView.canGoBack()) binding.tiktokWebView.goBack()
        }

        binding.autoScrollBtn.setOnClickListener {
            autoScrolling = !autoScrolling
            binding.autoScrollBtn.text = if (autoScrolling) "Stop" else "Scroll"
            if (autoScrolling) handler.post(scrollRunnable)
            else handler.removeCallbacks(scrollRunnable)
        }

        fun extractVisibleLinks(startDownload: Boolean) {
            autoScrolling = false
            handler.removeCallbacks(scrollRunnable)
            binding.autoScrollBtn.text = "Scroll"

            val js = """
                (function() {
                  const seen = new Set();
                  const out = [];
                  const anchors = Array.from(document.querySelectorAll('a[href*="/video/"], a[href*="/photo/"]'));
                  for (const a of anchors) {
                    try {
                      const u = new URL(a.href, location.href);
                      const host = u.hostname || '';
                      if (host !== 'tiktok.com' && !host.endsWith('.tiktok.com')) continue;
                      u.search = '';
                      u.hash = '';
                      const href = u.href;
                      if (href.indexOf('/video/') === -1 && href.indexOf('/photo/') === -1) continue;
                      if (!seen.has(href)) {
                        seen.add(href);
                        out.push(href);
                      }
                    } catch (e) {}
                  }
                  return JSON.stringify(out);
                })();
            """.trimIndent()

            binding.tiktokWebView.evaluateJavascript(js) { resultJson ->
                if (_binding == null || !isAdded) return@evaluateJavascript
                val unquoted = runCatching { gson.fromJson(resultJson, String::class.java) }.getOrNull() ?: "[]"
                val type = object : TypeToken<List<String>>() {}.type
                val found: List<String> = runCatching {
                    gson.fromJson<List<String>>(unquoted, type)
                }.getOrDefault(emptyList())

                found.mapNotNull { normalizeUrl(it) }.forEach { accumulatedLinks.add(it) }
                persistAccumulatedLinks()
                updateAccumulatedCount()

                if (accumulatedLinks.isEmpty()) {
                    Toast.makeText(requireContext(), "No video or photo links found on page yet.", Toast.LENGTH_SHORT).show()
                    return@evaluateJavascript
                }

                val urls = accumulatedLinks.toList()
                if (startDownload) {
                    (activity as? MainActivity)?.enqueueBackgroundDownload(urls)
                    Toast.makeText(requireContext(), "Queued ${urls.size} accumulated link(s)", Toast.LENGTH_SHORT).show()
                } else {
                    val stamp = SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date())
                    val filename = "tiktok_links_${urls.size}_$stamp.txt"
                    viewLifecycleOwner.lifecycleScope.launch {
                        val saved = withContext(Dispatchers.IO) {
                            PublicStorageHelper.saveToDownloadsFolder(
                                requireContext().applicationContext,
                                PublicStorageHelper.SUBFOLDER_LINKS,
                                filename,
                                "text/plain"
                            ) { out ->
                                out.bufferedWriter().use { w ->
                                    urls.forEach { u -> w.write(u); w.newLine() }
                                }
                            }
                        }
                        if (!isAdded) return@launch
                        val path = saved.getOrNull()
                        if (path != null) {
                            Toast.makeText(requireContext(), "Saved ${urls.size} link(s) to $path", Toast.LENGTH_LONG).show()
                        } else {
                            pendingGrabUrls = urls
                            saveTxtLauncher.launch(filename)
                        }
                    }
                }
            }
        }

        binding.saveTxtBtn.setOnClickListener { extractVisibleLinks(startDownload = false) }
        binding.grabLinksBtn.setOnClickListener { extractVisibleLinks(startDownload = true) }
    }

    private fun backupFile(): File =
        File(File(requireContext().filesDir, "vault").apply { mkdirs() }, "last_grabbed.txt")

    private fun normalizeUrl(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isBlank()) return null
        val withoutHash = trimmed.substringBefore('#')
        val withoutQuery = withoutHash.substringBefore('?')
        if (!withoutQuery.contains("/video/") && !withoutQuery.contains("/photo/")) return null
        return withoutQuery
    }

    private fun seedAccumulatedLinks() {
        val seeded = runCatching {
            backupFile().takeIf { it.exists() }?.readLines().orEmpty()
        }.getOrDefault(emptyList())
        seeded.mapNotNull { normalizeUrl(it) }.forEach { accumulatedLinks.add(it) }
    }

    private fun persistAccumulatedLinks() {
        runCatching {
            backupFile().writeText(accumulatedLinks.joinToString("\n"))
        }
    }

    private fun updateAccumulatedCount() {
        if (_binding == null) return
        binding.browserCountText.text = if (accumulatedLinks.isEmpty()) {
            "Open Liked/Videos tab, then Grab & Save"
        } else {
            "Accumulated ${accumulatedLinks.size} link(s) • hold to clear"
        }
    }

    private fun clearAccumulatedLinks() {
        accumulatedLinks.clear()
        runCatching { backupFile().delete() }
        updateAccumulatedCount()
        Toast.makeText(requireContext(), "Cleared accumulated links.", Toast.LENGTH_SHORT).show()
    }

    override fun onPause() {
        if (_binding != null) {
            binding.tiktokWebView.onPause()
        }
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        if (_binding != null) {
            binding.tiktokWebView.onResume()
        }
    }

    override fun onDestroyView() {
        autoScrolling = false
        handler.removeCallbacks(scrollRunnable)
        _binding = null
        super.onDestroyView()
    }
}

