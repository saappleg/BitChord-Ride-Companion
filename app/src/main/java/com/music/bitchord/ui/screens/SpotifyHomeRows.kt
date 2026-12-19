package com.music.bitchord.ui.screens

import com.music.bitchord.data.model.*
import com.music.bitchord.data.spotify.*

internal data class SpotifySection(val title: String, val playlists: List<SpotifyPlaylist>)

private fun editorial(title: String, vararg entries: Pair<String, String>) =
    SpotifySection(title, entries.map { (name, id) -> SpotifyPlaylist(id, name, "Spotify", null) })

internal val editorialRows = listOf(
    editorial("Trending now",
        "New Music Friday" to "37i9dQZF1DX4JAvHpjipBk",
        "Top 50 • Global" to "37i9dQZEVXbMDoHDwVN2tF",
        "Top 50 • USA" to "37i9dQZEVXbLRQDuF5jeBp"),
    editorial("Explore genres",
        "Hot Country" to "37i9dQZF1DX1lVhptIYRda",
        "Rock Classics" to "37i9dQZF1DWXRqgorJj26U",
        "RapCaviar" to "37i9dQZF1DX0XUsuxWHRQd",
        "mint" to "37i9dQZF1DX4dyzvuaRJ0n"),
    editorial("Through the decades",
        "All Out 2010s" to "37i9dQZF1DX5Ejj0EkURtP",
        "All Out 90s" to "37i9dQZF1DXbTxeAdrVG2l",
        "All Out 80s" to "37i9dQZF1DX4UtSsGT1Sbe")
)

internal fun spotifyRows(
    live: List<SpotifySection>, library: List<SpotifyPlaylist>, replay: List<ShelfItem>,
    covers: Map<String, String>, category: String?
): List<HomeShelf> = buildList {
    val seen = hashSetOf<String>()
    fun section(row: SpotifySection) {
        val items = row.playlists.filter { seen.add(it.id) }.map {
            ShelfItem(it.name, it.owner ?: "Spotify", it.imageUrl ?: covers[it.id], null, SPOTIFY_PAGE_PREFIX + it.id)
        }
        if (items.isNotEmpty()) add(HomeShelf(row.title, items))
    }
    if (category == null || category == "personal") {
        live.take(1).forEach(::section)
        if (replay.isNotEmpty()) add(HomeShelf("On repeat this week", replay, "From your BitChord Replay", layout = ShelfLayout.LIST))
        live.drop(1).forEach(::section)
    }
    if (category == null || category == "discover") editorialRows.forEach(::section)
    if (category == null || category == "library") section(SpotifySection("Your Spotify Library", library))
}

internal fun blendRows(spotify: List<HomeShelf>, youtube: List<HomeShelf>): List<HomeShelf> = buildList {
    for (i in 0 until maxOf(spotify.size, youtube.size)) {
        spotify.getOrNull(i)?.let { add(it) }
        youtube.getOrNull(i)?.let { add(it) }
    }
}
