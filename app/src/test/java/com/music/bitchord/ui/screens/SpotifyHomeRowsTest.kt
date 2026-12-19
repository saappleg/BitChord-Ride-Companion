package com.music.bitchord.ui.screens

import com.music.bitchord.data.model.*
import com.music.bitchord.data.spotify.*
import org.junit.Assert.*
import org.junit.Test

class SpotifyHomeRowsTest {
    private val saved = SpotifyPlaylist("liked", "Liked Songs", null, "heart")
    private val mix = SpotifyPlaylist("daily", "Daily Mix", "Spotify", "mix-art")
    private val live = listOf(SpotifySection("Made For You", listOf(mix)))

    @Test fun missingMixDataStillShowsDiscoveryWithoutBrowserShortcut() {
        val rows = spotifyRows(emptyList(), listOf(saved), emptyList(), emptyMap(), null)
        assertTrue(rows.size >= 4)
        assertTrue(rows.none { it.title == "Made For You" })
        assertTrue(rows.dropLast(1).flatMap { it.items }.none { it.thumbnailUrl == "heart" })
        assertTrue(rows.flatMap { it.items }.all { it.browseId?.startsWith(SPOTIFY_PAGE_PREFIX) == true })
    }

    @Test fun unsavedMixOpensNativePlaylistAndSavedDuplicateAppearsOnce() {
        val rows = spotifyRows(live, listOf(saved), emptyList(), emptyMap(), null)
        val item = rows.first().items.single()
        assertEquals("mix-art", item.thumbnailUrl)
        assertEquals(SPOTIFY_PAGE_PREFIX + "daily", item.browseId)
        val both = spotifyRows(live, listOf(saved, mix), emptyList(), emptyMap(), null)
        assertEquals(1, both.flatMap { it.items }.count { it.browseId == item.browseId })
        assertEquals(2, spotifyRows(live, listOf(saved, mix), emptyList(), emptyMap(), "library").single().items.size)
    }

    @Test fun blendedFeedAlternatesRowsWithoutDroppingTheTail() {
        val rows = spotifyRows(live, listOf(saved), emptyList(), emptyMap(), null)
        val youtube = listOf(HomeShelf("One", emptyList()), HomeShelf("Two", emptyList()))
        val blended = blendRows(rows, youtube)
        assertEquals(listOf(rows[0], youtube[0], rows[1], youtube[1]), blended.take(4))
        assertEquals(rows.last(), blended.last())
    }
}
