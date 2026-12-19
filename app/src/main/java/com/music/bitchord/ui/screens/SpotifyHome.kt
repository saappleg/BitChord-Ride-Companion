package com.music.bitchord.ui.screens

import android.annotation.SuppressLint
import android.content.Context
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.semantics.Role
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.music.bitchord.data.stats.ListeningStats
import com.music.bitchord.data.stats.ReplayPeriod
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.music.bitchord.data.canvas.CANVAS_UA
import com.music.bitchord.data.canvas.SpotifyToken
import com.music.bitchord.data.model.*
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.data.spotify.*
import kotlinx.coroutines.*
import org.json.JSONArray
import kotlin.coroutines.resume

private const val HUB = "https://open.spotify.com/genre/0JQ5DAt0tbjZptfcdMSKl3"

internal enum class HomeSource { Spotify, YouTube, Blended }

internal class SpotifyHome(val source: HomeSource, val connected: Boolean) {
    var library by mutableStateOf<List<SpotifyPlaylist>>(emptyList())
    var live by mutableStateOf<List<SpotifySection>>(emptyList())
    var replay by mutableStateOf<List<ShelfItem>>(emptyList())
    var covers by mutableStateOf<Map<String, String>>(emptyMap())
    var selected by mutableStateOf<HomeChip?>(null)
    val chips get() = buildList {
        if (live.isNotEmpty() || replay.isNotEmpty()) add(HomeChip("For You", "personal"))
        add(HomeChip("Discover", "discover"))
        if (library.isNotEmpty()) add(HomeChip("Playlists", "library"))
    }
    var refreshing by mutableStateOf(false)
    var attempt by mutableIntStateOf(0)
    val onlySpotify get() = source == HomeSource.Spotify
    fun refresh() { if (source != HomeSource.YouTube && connected) attempt++ }

    @Composable
    fun feed(youtube: UiState<List<HomeShelf>>): UiState<List<HomeShelf>> {
        if (source == HomeSource.YouTube) return youtube
        if (!connected) return if (onlySpotify) UiState.Error("Connect Spotify in Library, then retry.") else youtube
        val category = selected?.params
        val shelves = remember(live, library, replay, covers, category) {
            spotifyRows(live, library, replay, covers, category)
        }
        if (onlySpotify) return UiState.Success(shelves)
        return remember(shelves, youtube) {
            UiState.Success(blendRows(shelves, (youtube as? UiState.Success)?.data.orEmpty()))
        }
    }
}

private val coverCache = mutableMapOf<String, String>()

@Composable
internal fun rememberSpotifyHome(): SpotifyHome {
    val context = LocalContext.current
    val source by AppSettings.homeSource.collectAsStateWithLifecycle()
    val account by AppSettings.spotifySpdcToken.collectAsStateWithLifecycle()
    val hideRecents by AppSettings.hideRecents.collectAsStateWithLifecycle()
    val state = remember(source, account) {
        SpotifyHome(HomeSource.entries.firstOrNull { it.name == source } ?: HomeSource.YouTube, account.isNotBlank())
    }
    LaunchedEffect(state, state.attempt, hideRecents) {
        if (!state.connected || !state.onlySpotify || hideRecents) {
            state.replay = emptyList()
        } else {
            state.replay = runCatching {
                ListeningStats.summary(ReplayPeriod.THIS_WEEK).songs.map { it.song }
                    .filter { !it.isPodcast && it.videoId.isNotBlank() }.take(16)
                    .map { ShelfItem(it.title, it.artist, it.thumbnailUrl, it.videoId, null) }
            }.getOrDefault(emptyList())
        }
    }
    LaunchedEffect(state, state.attempt) {
        if (!state.connected || state.source == HomeSource.YouTube) return@LaunchedEffect
        state.refreshing = state.attempt > 0
        try {
            supervisorScope {
                launch { runCatching { SpotifyLibrary.playlists() }.onSuccess { state.library = it } }
                launch {
                    state.covers = coverCache.toMap()
                    editorialRows.flatMap { it.playlists }.filterNot { it.id in coverCache }.chunked(3).forEach { batch ->
                        batch.map { playlist -> async {
                            runCatching { SpotifyLibrary.cover(playlist.id) }.getOrNull()?.let { coverCache[playlist.id] = it }
                        } }.awaitAll()
                        state.covers = coverCache.toMap()
                    }
                }
                launch {
                    if (runCatching { SpotifyToken.accessToken() }.getOrNull() == null) return@launch
                    val hub = runCatching { readSpotifyPage(context, true) }.getOrDefault(emptyList())
                    if (hub.isNotEmpty()) state.live = hub
                    val home = runCatching { readSpotifyPage(context, false) }.getOrDefault(emptyList())
                    if (home.isNotEmpty()) state.live = (hub + home).groupBy { it.title }.map { (title, rows) ->
                        SpotifySection(title, rows.flatMap { it.playlists })
                    }
                }
            }
        } finally {
            state.refreshing = false
            if (state.chips.none { it == state.selected }) state.selected = null
        }
    }
    return state
}

@Composable
internal fun HomeSourceSetting() {
    val current by AppSettings.homeSource.collectAsStateWithLifecycle()
    var choosing by remember { mutableStateOf(false) }
    SettingsRow(icon = com.music.bitchord.ui.icons.SfIcons.Apps, title = "Home source",
        value = current, onClick = { choosing = true })
    if (choosing) AlertDialog(
        onDismissRequest = { choosing = false },
        title = { Text("Home source") },
        text = {
            Column {
                HomeSource.entries.forEach { choice ->
                    val selected = current == choice.name
                    Row(
                        Modifier.fillMaxWidth().selectable(selected = selected, role = Role.RadioButton) {
                            AppSettings.setHomeSource(choice.name)
                            choosing = false
                        }.padding(vertical = 12.dp),
                        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                    ) {
                        RadioButton(selected, onClick = null)
                        Spacer(Modifier.width(12.dp))
                        Column {
                            Text(choice.name, style = MaterialTheme.typography.titleMedium)
                            Text(when (choice) {
                                HomeSource.Spotify -> "Made For You, Liked Songs and playlists"
                                HomeSource.YouTube -> "Your YouTube Music feed"
                                HomeSource.Blended -> "Spotify mixes and playlists alongside YouTube Music"
                            }, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { choosing = false }) { Text("Cancel") } },
    )
}

// Spotify's cards are virtualized. Collect playlist metadata from the page's own
// Home and Browse sections, including cards outside the visible carousel.
private val collectSections = """
(() => {
  if (location.origin !== 'https://open.spotify.com' || window.__bcRows) return;
  const rows = window.__bcRows = [];
  const record = window.__bcRecord = (heading, id, name, image) => {
    if (!name || !/^[a-zA-Z0-9]{22}$/.test(id) || rows.length >= 180) return;
    const existing = rows.find(r => r[1] === id);
    if (existing) { if (!existing[3] && image) existing[3] = image; return; }
    rows.push([heading || '', id, name, image || '']);
  };
  function visit(node, title, depth) {
    if (!node || typeof node !== 'object' || depth > 16) return;
    if (Array.isArray(node)) { node.forEach(n => visit(n, title, depth+1)); return; }
    if (node.uri?.startsWith?.('spotify:playlist:') && node.name) {
      const sources = node.images?.items?.[0]?.sources || node.images?.[0]?.sources || [];
      record(title, node.uri.split(':')[2], node.name, sources[0]?.url);
      return;
    }
    const label = node.title?.text || node.title?.transformedLabel || node.heading?.text ||
      (typeof node.title === 'string' ? node.title : title);
    Object.values(node).forEach(n => visit(n, label, depth+1));
  }
  const original = window.fetch;
  window.fetch = async function(...args) {
    const response = await original.apply(this, args);
    try {
      if (new URL(response.url).hostname === 'api-partner.spotify.com') {
        response.clone().json().then(body => {
          for (const [key, value] of Object.entries(body.data || {})) {
            if (/^(home|browse|genre)/i.test(key)) visit(value, '', 0);
          }
        }).catch(() => {});
      }
    } catch (_) {}
    return response;
  };
})()
""".trimIndent()

private val cards = """
(() => {
  if (location.origin !== 'https://open.spotify.com' || !window.__bcRows) return [];
  const main = document.querySelector('main, [role="main"], .main-view-container');
  if (main) {
    const links = main.querySelectorAll('a[href*="/playlist/"]');
    for (const a of links) {
      const card = a.closest('[data-testid="card-container"],[data-encore-id="card"],article') || a.parentElement;
      const img = card.querySelector('img');
      const title = a.innerText || a.getAttribute('aria-label') || card.getAttribute('aria-label') ||
        card.querySelector('[data-encore-id="cardTitle"]')?.textContent || img?.alt || card.innerText;
      const heading = a.closest('section,[role="region"]')?.querySelector('h2,h3')?.innerText;
      window.__bcRecord(heading, a.pathname.split('/playlist/')[1].split('/')[0],
        (title || '').trim().split('\n')[0], img?.currentSrc || img?.src);
    }
    main.querySelectorAll('section').item(window.__bcScroll || 0)?.scrollIntoView();
    window.__bcScroll = (window.__bcScroll || 0) + 1;
  }
  return window.__bcRows;
})()
""".trimIndent()

@SuppressLint("SetJavaScriptEnabled")
private suspend fun readSpotifyPage(context: Context, hub: Boolean): List<SpotifySection> {
    val view = WebView(context)
    try {
        view.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            userAgentString = CANVAS_UA
            allowFileAccess = false
            allowContentAccess = false
            mediaPlaybackRequiresUserGesture = true
        }
        view.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) =
                request.url.scheme != "https" || request.url.host != "open.spotify.com"

            override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) {
                view.evaluateJavascript(collectSections, null)
            }
            override fun onPageFinished(view: WebView, url: String?) {
                view.evaluateJavascript(collectSections, null)
            }
        }
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            WebViewCompat.addDocumentStartJavaScript(view, collectSections, setOf("https://open.spotify.com"))
        }
        view.measure(android.view.View.MeasureSpec.makeMeasureSpec(1440, android.view.View.MeasureSpec.EXACTLY),
            android.view.View.MeasureSpec.makeMeasureSpec(2400, android.view.View.MeasureSpec.EXACTLY))
        view.layout(0, 0, 1440, 2400)
        view.loadUrl(if (hub) HUB else "https://open.spotify.com/")
        val found = linkedMapOf<String, Pair<String, SpotifyPlaylist>>()
        var stable = 0
        withTimeoutOrNull(14000L) {
            while (stable < 4) {
                delay(700)
                val result = suspendCancellableCoroutine<String> { continuation ->
                    view.evaluateJavascript(cards) { if (continuation.isActive) continuation.resume(it ?: "[]") }
                }
                if (!result.startsWith("[")) continue
                val links = JSONArray(result)
                val before = found.size
                for (i in 0 until links.length()) {
                    val link = links.optJSONArray(i) ?: continue
                    val id = link.optString(1).takeIf { it.length == 22 && it.all(Char::isLetterOrDigit) } ?: continue
                    val title = link.optString(2).trim().takeIf { it.isNotEmpty() } ?: continue
                    val image = link.optString(3).takeIf { it.startsWith("https://") }
                    val label = link.optString(0).trim().take(80)
                    val heading = when {
                        hub -> "Made For You"
                        label.isBlank() -> "Recommended on Spotify"
                        else -> label
                    }
                    found[id] = heading to SpotifyPlaylist(id, title, "Spotify", image)
                }
                stable = if (found.isNotEmpty() && before == found.size) stable + 1 else 0
            }
        }
        return found.values.groupBy({ it.first }, { it.second }).map { SpotifySection(it.key, it.value.take(24)) }.take(10)
    } finally {
        view.stopLoading()
        view.destroy()
    }
}
