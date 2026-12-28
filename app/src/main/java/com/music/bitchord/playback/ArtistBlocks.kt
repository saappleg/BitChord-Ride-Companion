package com.music.bitchord.playback

import android.content.Context
import android.content.SharedPreferences
import com.music.bitchord.data.model.Song
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal object ArtistBlocks {
    private lateinit var prefs: SharedPreferences
    private val entries = MutableStateFlow<Map<String, String>>(emptyMap())
    val state = entries.asStateFlow()

    @Synchronized
    fun init(context: Context) {
        if (::prefs.isInitialized) return
        prefs = context.applicationContext.getSharedPreferences("blocked_artists", Context.MODE_PRIVATE)
        entries.value = prefs.all.mapValues { it.value.toString() }
    }

    fun toggle(id: String, name: String) {
        if (id.isBlank()) return
        if (id in entries.value) {
            prefs.edit().remove(id).apply()
            entries.value = entries.value - id
        } else {
            prefs.edit().putString(id, name.trim()).apply()
            entries.value = entries.value + (id to name.trim())
        }
    }

    fun matches(song: Song): Boolean = matchesArtist(song, entries.value)
}

internal fun matchesArtist(song: Song, blocked: Map<String, String>): Boolean {
    if (blocked.isEmpty()) return false
    fun match(id: String?, name: String): Boolean =
        if (!id.isNullOrBlank()) id in blocked
        else name.isNotBlank() && blocked.values.any { it.equals(name.trim(), ignoreCase = true) }

    if (song.artistId?.let { it in blocked } == true) return true
    if (song.artists.isNotEmpty()) return song.artists.any { match(it.browseId, it.name) }
    return match(song.artistId, song.artist)
}
