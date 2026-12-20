package com.music.bitchord.playback

import com.music.bitchord.data.model.BrowseItem
import com.music.bitchord.data.model.BrowseType
import com.music.bitchord.data.model.SearchResult
import com.music.bitchord.data.model.Song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaSessionAuthorizationTest {

    @Test
    fun `own app and system media controllers are allowed`() {
        assertTrue(isControllerAllowed("com.music.bitchord", "com.music.bitchord", false, false, false))
        assertTrue(isControllerAllowed("com.android.systemui", "com.music.bitchord", false, false, false))
        assertTrue(isControllerAllowed("com.google.android.projection.gearhead", "com.music.bitchord", false, false, false))
    }

    @Test
    fun `automotive and trusted controllers keep working`() {
        assertTrue(isControllerAllowed("vendor.car", "com.music.bitchord", false, true, false))
        assertTrue(isControllerAllowed("vendor.companion", "com.music.bitchord", false, false, true))
        assertTrue(isControllerAllowed("vendor.trusted", "com.music.bitchord", true, false, false))
    }

    @Test
    fun `an app granted media control by the user is allowed`() {
        // Dynamic Island / game-booster apps with notification access, which
        // Media3 reports as untrusted under package visibility.
        assertTrue(isControllerAllowed("app.island", "com.music.bitchord", false, false, false, mediaControlGranted = true))
    }

    @Test
    fun `an unknown third-party app is rejected`() {
        assertFalse(isControllerAllowed("com.example.malware", "com.music.bitchord", false, false, false))
    }

    @Test
    fun `only the Ride Companion package is allowed as an external browser`() {
        assertTrue(isControllerAllowed("com.ridecompanion.app", "com.ridecompanion.bitchord", false, false, false))
        assertFalse(isControllerAllowed("com.ridecompanion.app.debug", "com.ridecompanion.bitchord", false, false, false))
    }

    @Test
    fun `only the exact Ride Companion package may append a passenger track`() {
        assertTrue(isRideCompanionController("com.ridecompanion.app"))
        assertFalse(isRideCompanionController("com.ridecompanion.app.debug"))
        assertFalse(isRideCompanionController("com.ridecompanion.bitchord"))
        assertFalse(isRideCompanionController("com.google.android.projection.gearhead"))
        assertFalse(isRideCompanionController("com.android.systemui"))
    }

    @Test
    fun `search indexing makes returned tracks and collections selectable`() {
        val song = testSong("song-1")
        val topSong = testSong("top-song-1")
        val collection = testBrowseItem("browse-1")
        val results = listOf(SearchResult.Track(song), SearchResult.TopTrack(topSong), SearchResult.Browse(collection))
        val indexedSongs = rideCompanionSearchSongs(results)
        val indexedCollections = rideCompanionSearchBrowseItems(results)

        assertEquals(listOf(song, topSong), indexedSongs)
        assertEquals(listOf(collection), indexedCollections)
        assertSame(song, findRideCompanionSearchSong("song-1", listOf(indexedSongs), emptyList(), emptyMap()))
        assertSame(topSong, findRideCompanionSearchSong("top-song-1", listOf(indexedSongs), emptyList(), emptyMap()))
        assertNull(findRideCompanionSearchSong("not-returned", listOf(indexedSongs), emptyList(), emptyMap()))
        assertTrue(hasRideCompanionSearchBrowseResult("browse-1", listOf(indexedCollections)))
        assertFalse(hasRideCompanionSearchBrowseResult("not-returned", listOf(indexedCollections)))
    }

    @Test
    fun `only tracks from a returned and opened collection are selectable`() {
        val collection = testBrowseItem("playlist-1")
        val child = testSong("song-in-playlist")
        val browseSongs = mapOf(collection.browseId to listOf(child))
        val browseResults = listOf(listOf(collection))

        assertSame(child, findRideCompanionSearchSong("song-in-playlist", emptyList(), browseResults, browseSongs))
        assertNull(findRideCompanionSearchSong("song-not-in-playlist", emptyList(), browseResults, browseSongs))
        assertFalse(hasRideCompanionSearchBrowseResult("unrelated-playlist", browseResults))
    }

    private fun testSong(id: String) = Song(id, "Title $id", "Artist", null)

    private fun testBrowseItem(id: String) = BrowseItem(
        browseId = id,
        title = "Collection $id",
        subtitle = "Artist",
        thumbnailUrl = null,
        type = BrowseType.PLAYLIST,
    )
}
