package com.music.bitchord.playback

import com.music.bitchord.data.model.ArtistRef
import com.music.bitchord.data.model.Song
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ArtistBlocksTest {
    private val blocks = mapOf("a" to "Artist")
    private val song = Song(videoId = "track", title = "Example", artist = "Artist", thumbnailUrl = null)

    @Test fun idSurvivesRenameAndDistinguishesNamesakes() {
        assertTrue(matchesArtist(song.copy(artistId = "a", artist = "New name"), blocks))
        assertFalse(matchesArtist(song.copy(artistId = "b"), blocks))
    }

    @Test fun checksFeaturedCredits() {
        assertTrue(matchesArtist(song.copy(artistId = "b", artists = listOf(
            ArtistRef(name = "Other", browseId = "b"),
            ArtistRef(name = "Artist", browseId = "a"),
        )), blocks))
    }

    @Test fun missingIdsUseExactNamesOnly() {
        assertTrue(matchesArtist(song.copy(artist = " ARTIST "), blocks))
        assertFalse(matchesArtist(song.copy(artist = "Artist Two"), blocks))
        assertFalse(matchesArtist(song, emptyMap()))
    }
}
