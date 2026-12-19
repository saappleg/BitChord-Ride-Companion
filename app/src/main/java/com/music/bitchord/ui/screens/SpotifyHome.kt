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
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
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
private val playlistPath = Regex("/playlist/([a-zA-Z0-9]{22})(?:/|$)")

internal enum class HomeSource { Spotify, YouTube, Blended }

internal class SpotifyHome(val source: HomeSource, val connected: Boolean) {
    var library by mutableStateOf<List<SpotifyPlaylist>>(emptyList())
    var mixes by mutableStateOf<List<SpotifyPlaylist>>(emptyList())
    var refreshing by mutableStateOf(connected && source != HomeSource.YouTube)
    var attempt by mutableIntStateOf(0)
    val onlySpotify get() = source == HomeSource.Spotify
    fun refresh() { if (source != HomeSource.YouTube && connected) attempt++ }

    @Composable
    fun feed(youtube: UiState<List<HomeShelf>>): UiState<List<HomeShelf>> {
        if (source == HomeSource.YouTube) return youtube
        if (!connected) return if (onlySpotify) UiState.Error("Connect Spotify in Library, then retry.") else youtube
        return remember(source, youtube, library, mixes, refreshing) {
            val ids = mixes.mapTo(hashSetOf()) { it.id }
            fun SpotifyPlaylist.card() = ShelfItem(name, owner ?: "Spotify", imageUrl, null, SPOTIFY_PAGE_PREFIX + id)
            val shelves = buildList {
                if (mixes.isNotEmpty()) add(HomeShelf("Made For You · Spotify", mixes.map { it.card() }))
                if (mixes.isEmpty() && !refreshing) {
                    add(HomeShelf("Made For You · Spotify", listOf(
                        ShelfItem("Browse Made For You", "Open Spotify mixes", library.firstOrNull()?.imageUrl,
                            null, "spotify:made-for-you")
                    )))
                }
                val saved = library.filterNot { it.id in ids }
                if (saved.isNotEmpty()) add(HomeShelf("Your Spotify Library", saved.map { it.card() }))
            }
            if (onlySpotify) return@remember if (shelves.isEmpty() && refreshing) UiState.Loading else UiState.Success(shelves)
            if (shelves.isEmpty()) return@remember youtube
            val other = (youtube as? UiState.Success)?.data.orEmpty()
            UiState.Success(shelves.take(1) + other.take(1) + shelves.drop(1) + other.drop(1))
        }
    }
}

@Composable
internal fun rememberSpotifyHome(): SpotifyHome {
    val context = LocalContext.current
    val source by AppSettings.homeSource.collectAsStateWithLifecycle()
    val account by AppSettings.spotifySpdcToken.collectAsStateWithLifecycle()
    val state = remember(source, account) {
        SpotifyHome(HomeSource.entries.firstOrNull { it.name == source } ?: HomeSource.YouTube, account.isNotBlank())
    }
    LaunchedEffect(state, state.attempt) {
        if (!state.connected || state.source == HomeSource.YouTube) return@LaunchedEffect
        state.refreshing = true
        try {
            supervisorScope {
                launch {
                    runCatching { SpotifyLibrary.playlists() }.onSuccess { state.library = it }
                }
                launch {
                    runCatching {
                        // Let the existing login finish setting up the Spotify web session.
                        if (SpotifyToken.accessToken() != null) readMixes(context) else emptyList()
                    }.onSuccess { state.mixes = it }
                }
            }
        } finally {
            state.refreshing = false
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

@Composable
internal fun MixBrowser(onClose: () -> Unit, open: (String) -> Unit) {
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.systemBarsPadding()) {
                TextButton(onClick = onClose) { Text("Close") }
                AndroidView(
                    factory = { context -> hubView(context, open) },
                    modifier = Modifier.fillMaxSize(),
                    onRelease = { it.destroy() },
                )
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
private fun hubView(context: Context, open: ((String) -> Unit)? = null) = WebView(context).apply {
    settings.javaScriptEnabled = true
    settings.domStorageEnabled = true
    settings.userAgentString = CANVAS_UA
    settings.allowFileAccess = false
    settings.allowContentAccess = false
    settings.mediaPlaybackRequiresUserGesture = true
    webViewClient = object : WebViewClient() {
        override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
            val uri = android.net.Uri.parse(url ?: return)
            if (uri.scheme == "https" && uri.host == "open.spotify.com") {
                playlistPath.find(uri.path.orEmpty())?.let { open?.invoke(it.groupValues[1]) }
            }
        }
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val uri = request.url
            if (uri.scheme != "https" || uri.host != "open.spotify.com") return true
            val id = playlistPath.find(uri.path.orEmpty())?.groupValues?.get(1) ?: return false
            open?.invoke(id)
            return true
        }
    }
    loadUrl(HUB)
}

// The personalized hub is separate from libraryV3. Read only playlist links and
// artwork in its main content, excluding the web player's saved-library sidebar.
private val cards = """
    (() => {
      if (location.origin !== 'https://open.spotify.com' || !location.pathname.includes('/genre/')) return [];
      const main = document.querySelector('main, [role="main"]');
      if (!main) return [];
      const links = Array.from(main.querySelectorAll('a[href*="/playlist/"]'));
      const result = links.map(a => {
        const card = a.closest('[data-testid="card-container"],[data-encore-id="card"],article') || a.parentElement;
        const img = card.querySelector('img');
        const title = a.innerText || a.getAttribute('aria-label') || card.getAttribute('aria-label') ||
          card.querySelector('[data-encore-id="cardTitle"]')?.textContent || img?.alt || card.innerText;
        return [a.pathname,(title || '').trim().split('\n')[0],img?.currentSrc || img?.src || ''];
      });
      if (links.length) links[links.length-1].scrollIntoView({block:'start'});
      return result;
    })()
""".trimIndent()

private suspend fun readMixes(context: Context): List<SpotifyPlaylist> = withContext(Dispatchers.Main) {
    val found = linkedMapOf<String, SpotifyPlaylist>()
    val view = hubView(context)
    try {
        view.measure(android.view.View.MeasureSpec.makeMeasureSpec(1440, android.view.View.MeasureSpec.EXACTLY),
            android.view.View.MeasureSpec.makeMeasureSpec(2400, android.view.View.MeasureSpec.EXACTLY))
        view.layout(0, 0, 1440, 2400)
        withTimeoutOrNull(18000L) {
            var stable = 0
            while (stable < 4) {
                delay(750)
                val before = found.size
                val result = suspendCancellableCoroutine<String> { continuation ->
                    view.evaluateJavascript(cards) { if (continuation.isActive) continuation.resume(it ?: "[]") }
                }
                if (!result.startsWith("[")) continue
                val links = JSONArray(result)
                for (i in 0 until links.length()) {
                    val link = links.optJSONArray(i) ?: continue
                    val id = playlistPath.find(link.optString(0))?.groupValues?.get(1) ?: continue
                    val title = link.optString(1).takeIf { it.isNotBlank() } ?: continue
                    val image = link.optString(2).takeIf { it.startsWith("https://") }
                    if (found[id]?.imageUrl == null) found[id] = SpotifyPlaylist(id, title, "Spotify", image)
                }
                stable = if (found.isNotEmpty() && before == found.size) stable + 1 else 0
            }
        }
        found.values.toList()
    } finally {
        view.stopLoading()
        view.destroy()
    }
}
