package com.dshaness.coursetable

import android.annotation.SuppressLint
import android.os.Bundle
import android.content.Intent
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.view.View
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import com.dshaness.coursetable.data.JwSession
import com.dshaness.coursetable.jw.JwLoginRequired
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * 「我的」页里「在教务页打开」的通用网页页。
 *
 * 协议层先验证会话，再把 Cookie 交给尚未原生化的交互页面；登录回到原生账号页。
 *
 * 只是把网页显示出来，**不做任何自动点击/提交**。
 */
class JwWebActivity : ComponentActivity() {

    private lateinit var webView: WebView

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContentView(R.layout.activity_jw_web)

        val root = findViewById<View>(R.id.jw_web_root)
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout(),
            )
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            WindowInsetsCompat.CONSUMED
        }

        val title = intent.getStringExtra(EXTRA_TITLE).orEmpty()
        findViewById<TextView>(R.id.jw_web_title).text = title.ifBlank { "教务系统" }
        findViewById<View>(R.id.jw_web_back).setOnClickListener { finish() }

        val url = intent.getStringExtra(EXTRA_URL).orEmpty()
        if (url.isBlank()) {
            finish()
            return
        }

        webView = findViewById(R.id.jw_web_webview)
        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            loadWithOverviewMode = true
            useWideViewPort = true
        }
        val container = (application as ScheduleApp).container
        val base = container.store.current.settings.jwBaseUrl
        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                if (JwSession.isLoginUrl(request.url.toString())) { openNativeLogin(); return true }
                return false
            }
            override fun onPageFinished(view: WebView, pageUrl: String) {
                if (JwSession.isLoginUrl(pageUrl)) { openNativeLogin(); return }
                val header = CookieManager.getInstance().getCookie(pageUrl).orEmpty()
                lifecycleScope.launch { container.jwClient.acceptBrowserCookies(base, pageUrl, header) }
            }
        }
        lifecycleScope.launch {
            try {
                val shared = container.jwClient.browserCookies(base, url, container.jwRunner.credentials())
                // 只把统一协议会话交给展示页，不沿用上一个账号遗留的 WebView Cookie。
                val manager = CookieManager.getInstance()
                suspendCancellableCoroutine { continuation -> manager.removeAllCookies { if (continuation.isActive) continuation.resume(Unit) } }
                for ((origin, cookie) in shared) suspendCancellableCoroutine { continuation ->
                    manager.setCookie(origin, cookie) { if (continuation.isActive) continuation.resume(Unit) }
                }
                manager.flush()
                webView.loadUrl(url)
            } catch (e: CancellationException) { throw e
            } catch (e: JwLoginRequired) { openNativeLogin()
            } catch (e: Exception) {
                android.app.AlertDialog.Builder(this@JwWebActivity).setMessage(e.message ?: "教务页面暂时不可用")
                    .setPositiveButton("返回") { _, _ -> finish() }.setOnCancelListener { finish() }.show()
            }
        }
    }

    private fun openNativeLogin() {
        startActivity(Intent(this, JwImportActivity::class.java))
        finish()
    }

    override fun onDestroy() {
        if (this::webView.isInitialized) { webView.stopLoading(); webView.destroy() }
        super.onDestroy()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (this::webView.isInitialized && webView.canGoBack()) {
            webView.goBack()
        } else {
            @Suppress("DEPRECATION")
            super.onBackPressed()
        }
    }

    companion object {
        const val EXTRA_URL = "url"
        const val EXTRA_TITLE = "title"
    }
}
