package com.tikvault.app.ui

import android.annotation.SuppressLint
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.fragment.app.Fragment
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.tikvault.app.MainActivity
import com.tikvault.app.databinding.FragmentTiktokBrowserBinding

class TikTokBrowserFragment : Fragment() {

    private var _binding: FragmentTiktokBrowserBinding? = null
    private val binding get() = _binding!!
    private val handler = Handler(Looper.getMainLooper())
    private var autoScrolling = false
    private val gson = Gson()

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

        binding.tiktokWebView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            userAgentString = "Mozilla/5.0 (Linux; Android 14; OPPO Find X6) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"
        }
        binding.tiktokWebView.webViewClient = WebViewClient()
        binding.tiktokWebView.webChromeClient = WebChromeClient()

        if (binding.tiktokWebView.url.isNullOrBlank()) {
            binding.tiktokWebView.loadUrl("https://www.tiktok.com/")
        }

        binding.autoScrollBtn.setOnClickListener {
            autoScrolling = !autoScrolling
            binding.autoScrollBtn.text = if (autoScrolling) "Stop" else "Scroll"
            if (autoScrolling) handler.post(scrollRunnable)
            else handler.removeCallbacks(scrollRunnable)
        }

        binding.grabLinksBtn.setOnClickListener {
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
                val unquoted = gson.fromJson(resultJson, String::class.java) ?: "[]"
                val type = object : TypeToken<List<String>>() {}.type
                val urls: List<String> = runCatching { gson.fromJson<List<String>>(unquoted, type) }.getOrDefault(emptyList())
                binding.browserCountText.text = "Found ${urls.size} video link(s)"
                if (urls.isNotEmpty()) {
                    (activity as? MainActivity)?.enqueueBackgroundDownload(urls)
                }
            }
        }
    }

    override fun onDestroyView() {
        autoScrolling = false
        handler.removeCallbacks(scrollRunnable)
        _binding = null
        super.onDestroyView()
    }
}
