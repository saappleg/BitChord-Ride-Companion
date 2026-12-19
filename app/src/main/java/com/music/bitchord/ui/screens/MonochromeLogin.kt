package com.music.bitchord.ui.screens

import android.annotation.SuppressLint
import android.webkit.WebResourceRequest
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
internal fun MonochromeLogin(onDismiss: () -> Unit, onSession: (String) -> Unit) {
    var browser by remember { mutableStateOf<WebView?>(null) }
    var host by remember { mutableStateOf("monochrome.st") }
    var message by remember { mutableStateOf("Sign in, then tap Use session. Start a song if needed.") }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.safeDrawingPadding().imePadding()) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(onClick = onDismiss) { Text("Cancel") }
                    TextButton(onClick = { browser?.reload() }) { Text("Reload") }
                    TextButton(onClick = {
                        val view = browser ?: return@TextButton
                        if (!isMonochromePage(view.url)) {
                            message = "Finish signing in and return to monochrome.st."
                            return@TextButton
                        }
                        view.evaluateJavascript(playbackIdScript) { result ->
                            if (browser === view && isMonochromePage(view.url)) {
                                val id = runCatching { JSONArray(result).getString(0) }.getOrNull()
                                if (id.isNullOrBlank()) message = "No playback session yet. Play a song here, then tap Use session again."
                                else onSession(id)
                            }
                        }
                    }) { Text("Use session") }
                }
                Text(host, Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.labelMedium)
                Text(message, Modifier.padding(16.dp, 8.dp), style = MaterialTheme.typography.bodySmall)
                AndroidView(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    factory = { context ->
                        WebView(context).apply {
                            browser = this
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            settings.allowFileAccess = false
                            settings.allowContentAccess = false
                            settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                            webViewClient = object : WebViewClient() {
                                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) =
                                    request.url.scheme != "https"

                                override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) {
                                    host = url?.toHttpUrlOrNull()?.host.orEmpty()
                                }
                            }
                            loadUrl("https://monochrome.st/")
                        }
                    },
                    onRelease = { browser = null; it.stopLoading(); it.destroy() }
                )
            }
        }
    }
}

internal fun isMonochromePage(raw: String?): Boolean {
    val url = raw?.toHttpUrlOrNull() ?: return false
    return url.isHttps && url.host == "monochrome.st" && url.port == 443
}
