package com.music.bitchord.playback

import com.music.bitchord.data.model.ArtistRef
import com.music.bitchord.data.model.Song
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SmartExclusionsTest {
    private val song = Song("id", "Frozen", "Madonna", null)
    private val filter = SmartExclusions(setOf("Disney", "Nickelodeon")) { emptyList() }

    @Test fun matchesBrandsAndShowCredits() {
        assertTrue(filter.blocks(song.copy(albumName = "Walt Disney’s Frozen")))
        assertTrue(filter.blocks(song.copy(artist = "Nickelodeon")))
        assertTrue(filter.blocks(song.copy(artists = listOf(ArtistRef("Victorious Cast")))))
        assertTrue(filter.blocks(song.copy(title = "SpongeBob SquarePants Theme")))
        assertTrue(filter.blocks(song.copy(albumName = "High School Musical 2")))
    }

    @Test fun avoidsAmbiguousTitlesAndArtistNames() {
        assertFalse(filter.blocks(song))
        assertFalse(filter.blocks(song.copy(artist = "Nick Jonas")))
        assertFalse(filter.blocks(song.copy(artist = "Ariana Grande", title = "Victorious")))
    }

    @Test fun customPhrasesUseWholeWordsAndGenreTags() {
        val custom = SmartExclusions(setOf("K-Pop", "rap", "Kidz Bop")) {
            if (it == "Group") listOf("K pop") else emptyList()
        }
        assertTrue(custom.blocks(song.copy(artist = "Group")))
        assertTrue(custom.blocks(song.copy(artist = "KIDZ BOP Kids")))
        assertFalse(custom.blocks(song.copy(title = "Trap Queen")))
    }

    @Test fun canDisableOneOrAllExclusions() {
        val disney = song.copy(artist = "Disney")
        assertFalse(SmartExclusions(setOf("Nickelodeon")) { emptyList() }.blocks(disney))
        assertFalse(SmartExclusions(emptySet()) { error("No lookup needed") }.blocks(disney))
    }
}
