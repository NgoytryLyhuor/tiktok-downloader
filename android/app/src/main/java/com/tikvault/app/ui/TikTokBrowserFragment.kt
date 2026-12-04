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
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.tikvault.app.MainActivity
import com.tikvault.app.databinding.FragmentTiktokBrowserBinding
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
    private var downloadAfterTxtSave = false

    private val saveTxtLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        val urls = pendingGrabUrls
        val shouldDownload = downloadAfterTxtSave
        pendingGrabUrls = emptyList()
        downloadAfterTxtSave = false
        if (uri != null && urls.isNotEmpty()) {
            requireContext().contentResolver.openOutputStream(uri)?.use { out ->
                out.write(urls.joinToString("\n").toByteArray(Charsets.UTF_8))
            }
            Toast.makeText(requireContext(), "Saved ${urls.size} links to .txt!", Toast.LENGTH_SHORT).show()
        }
        if (shouldDownload && urls.isNotEmpty()) {
            (activity as? MainActivity)?.enqueueBackgroundDownload(urls)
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
                  const urls = [...new Set(
                    Array.from(document.querySelectorAll('a[href*="/video/"]'))
                      .map(a => a.href.split('?')[0])
                  )];
                  return JSON.stringify(urls);
                })();
            """.trimIndent()

            binding.tiktokWebView.evaluateJavascript(js) { resultJson ->
                if (_binding == null || !isAdded) return@evaluateJavascript
                val unquoted = runCatching { gson.fromJson(resultJson, String::class.java) }.getOrNull() ?: "[]"
                val type = object : TypeToken<List<String>>() {}.type
                val urls: List<String> = runCatching { gson.fromJson<List<String>>(unquoted, type) }.getOrDefault(emptyList())
                binding.browserCountText.text = "Found ${urls.size} video link(s)"
                if (urls.isEmpty()) {
                    Toast.makeText(requireContext(), "No video links found on page yet.", Toast.LENGTH_SHORT).show()
                    return@evaluateJavascript
                }
                // Always back up links internally first so they are never lost
                val backupFile = File(File(requireContext().filesDir, "vault").apply { mkdirs() }, "last_grabbed.txt")
                backupFile.writeText(urls.joinToString("\n"))

                pendingGrabUrls = urls
                downloadAfterTxtSave = startDownload
                val stamp = SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date())
                saveTxtLauncher.launch("tiktok_links_${urls.size}_$stamp.txt")
            }
        }

        binding.saveTxtBtn.setOnClickListener { extractVisibleLinks(startDownload = false) }
        binding.grabLinksBtn.setOnClickListener { extractVisibleLinks(startDownload = true) }
    }

    override fun onDestroyView() {
        autoScrolling = false
        handler.removeCallbacks(scrollRunnable)
        _binding = null
        super.onDestroyView()
    }
}
