package com.music.bitchord.ui.screens

import android.annotation.SuppressLint
import android.view.ViewGroup
import androidx.core.view.doOnLayout
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import android.webkit.CookieManager
import android.webkit.WebResourceError
import android.webkit.WebResourceResponse
import android.webkit.WebResourceRequest
import com.music.bitchord.data.web.QuietWebChromeClient
import kotlinx.coroutines.delay
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONArray

// Read only the playback ID on an explicit confirmation, after any account redirects.
// A recent playback request also works when the site keeps the ID in memory.
private val playbackIdScript = """
    (() => {
      if (location.origin !== 'https://monochrome.st') return [];
      for (const entry of performance.getEntriesByType('resource').reverse()) {
        try {
          const url = new URL(entry.name);
          if (url.origin === 'https://conductor.monochrome.st' &&
              (url.pathname.startsWith('/v2/play/') || url.pathname.startsWith('/v2/lyrics/'))) {
            const id = url.searchParams.get('s');
            if (id && id.trim()) return [id.trim()];
          }
        } catch (_) {}
      }
      for (const store of ['sessionStorage', 'localStorage']) {
        try {
          const data = JSON.parse(window[store].getItem('playback-session'));
          if (typeof data?.session === 'string' && data.session.trim()) return [data.session.trim()];
        } catch (_) {}
      }
      return [];
    })()
""".trimIndent()

@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun ProviderLogin(qobuz: Boolean, onDismiss: () -> Unit, onSession: (String) -> Unit) {
    val origin = if (qobuz) "play.qobuz.com" else "monochrome.st"
    val script = if (qobuz) """
        (() => {
          if (location.origin !== 'https://play.qobuz.com') return [];
          const user = localStorage.getItem('localuser') || sessionStorage.getItem('localuser');
          return user ? [user] : [];
        })()
    """.trimIndent() else playbackIdScript
    val startUrl = if (qobuz) "https://play.qobuz.com/login" else "https://monochrome.st/"
    var attempt by remember { mutableIntStateOf(0) }
    var progress by remember { mutableIntStateOf(0) }
    var issue by remember { mutableStateOf<String?>(null) }
    var browser by remember { mutableStateOf<WebView?>(null) }
    var host by remember { mutableStateOf(origin) }
    var message by remember { mutableStateOf(if (qobuz) "Sign in, then tap Use session to link your Qobuz account." else "Sign in, then tap Use session. Start a song if needed.") }
    fun fitLogin(view: WebView) {
        if (!qobuz || view !== browser || !isProviderPage(view.url, origin)) return
        val density = view.resources.displayMetrics.density
        view.evaluateJavascript(qobuzViewport((view.width / density).toInt(), (view.height / density).toInt()), null)
    }
    LaunchedEffect(browser, attempt) {
        val view = browser ?: return@LaunchedEffect
        delay(18000)
        if (issue == null && isProviderPage(view.url, origin)) {
            view.evaluateJavascript("!!(document.body && document.body.getBoundingClientRect().height > 0 && (document.body.innerText.trim() || document.querySelector('input,button,canvas,iframe')))", { visible ->
                if (browser === view && visible != "true") issue = "The page is blank. Reload or update Android System WebView."
            })
        } else if (progress < 100 && issue == null) issue = "Loading is taking longer than expected. Check your connection or reload."
    }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.safeDrawingPadding().imePadding()) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(onClick = onDismiss) { Text("Cancel") }
                    TextButton(onClick = { issue = null; progress = 0; attempt++ }) { Text("Reload") }
                    if (qobuz) TextButton(onClick = { browser?.let(::fitLogin) }) { Text("Fit") }
                    TextButton(onClick = {
                        val view = browser ?: return@TextButton
                        if (!isProviderPage(view.url, origin)) {
                            message = "Finish signing in and return to $origin."
                            return@TextButton
                        }
                        view.evaluateJavascript(script) { result ->
                            if (browser === view && isProviderPage(view.url, origin)) {
                                val id = runCatching { JSONArray(result).getString(0) }.getOrNull()
                                if (qobuz && (id.isNullOrBlank() || qobuzWebAccount(id) == null)) {
                                    message = "No Qobuz session found. Finish sign-in or use the manual fields."
                                } else if (id.isNullOrBlank()) message = "No playback session yet. Play a song here, then tap Use session again."
                                else onSession(id)
                            }
                        }
                    }) { Text("Use session") }
                }
                Text(host, Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.labelMedium)
                Text(issue ?: message, Modifier.padding(16.dp, 8.dp), style = MaterialTheme.typography.bodySmall)
                if (progress < 100 && issue == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                key(attempt) {
                    AndroidView(
                        modifier = Modifier.fillMaxWidth().weight(1f),
                        factory = { context ->
                            WebView(context).apply applyWebView@ {
                                // The web players size their root to 100% of the layout viewport.
                                layoutParams = ViewGroup.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
                                )
                                browser = this
                                settings.useWideViewPort = true
                                settings.loadWithOverviewMode = !qobuz
                                if (qobuz) {
                                    settings.userAgentString = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) " +
                                        "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
                                    settings.setSupportZoom(true)
                                    settings.builtInZoomControls = true
                                    settings.displayZoomControls = false
                                }
                                CookieManager.getInstance().apply {
                                    setAcceptCookie(true)
                                    setAcceptThirdPartyCookies(this@applyWebView, true)
                                }
                                webChromeClient = object : QuietWebChromeClient() {
                                    override fun onProgressChanged(view: WebView, newProgress: Int) {
                                        if (browser === view) progress = newProgress
                                    }
                                }
                                settings.javaScriptEnabled = true
                                settings.domStorageEnabled = true
                                settings.allowFileAccess = false
                                settings.allowContentAccess = false
                                settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                                webViewClient = object : WebViewClient() {
                                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) =
                                        request.url.scheme != "https"

                                    override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) {
                                        if (browser !== view) return
                                        issue = null
                                        host = url?.toHttpUrlOrNull()?.host.orEmpty()
                                    }
                                    override fun onPageFinished(view: WebView, url: String?) {
                                        fitLogin(view)
                                    }

                                    override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                                        if (browser === view && request.isForMainFrame) {
                                            issue = "Page failed to load (network error ${error.errorCode}). Check your connection and reload."
                                        }
                                    }
                                    override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
                                        if (browser === view && request.isForMainFrame) {
                                            issue = "Sign-in page returned HTTP ${response.statusCode}. Try again later."
                                        }
                                    }
                                }
                                doOnLayout {
                                    if (browser !== this) return@doOnLayout
                                    if (qobuz) {
                                        val density = resources.displayMetrics.density
                                        val viewport = qobuzViewport((width / density).toInt(), (height / density).toInt())
                                        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
                                            WebViewCompat.addDocumentStartJavaScript(
                                                this, "document.addEventListener('DOMContentLoaded', () => { " +
                                                    viewport + " }, {once:true});", setOf("https://play.qobuz.com")
                                            )
                                        }
                                        // Refit after a width change, including split screen. An IME
                                        // height change alone must not reset the user's pinch zoom.
                                        addOnLayoutChangeListener { _, l, _, r, _, oldL, _, oldR, _ ->
                                            if (r - l != oldR - oldL) fitLogin(this)
                                        }
                                    }
                                    loadUrl(startUrl)
                                }
                            }
                        },
                        onRelease = { if (browser === it) browser = null; it.stopLoading(); it.destroy() }
                    )
                }
            }
        }
    }
}

internal fun isProviderPage(raw: String?, origin: String): Boolean {
    val url = raw?.toHttpUrlOrNull() ?: return false
    return url.isHttps && url.host == origin && url.port == 443
}
