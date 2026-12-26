package com.music.bitchord.ui.screens

import com.music.bitchord.data.model.*
import com.music.bitchord.playback.SmartExclusions
import org.junit.Assert.*
import org.junit.Test

class PersonalHomeTest {
    private fun track(i: Int) = Song("id$i", "Song $i", "Artist ${i % 4}", "art$i")
    private val history = (0..20).map(::track)
    private val radio = listOf(track(0) to (21..40).map(::track))
    private fun feed(day: Int) = buildMixFeed(history, (0..32).map(::track), radio, day, 7) { listOf("rock") }

    @Test fun dailyRotatesAndWeeklyDiscoveryAvoidsKnownTracks() {
        val first = feed(9)
        fun MixFeed.ids(name: String) = groups.first { it.title == name }.songs.map { it.videoId }
        assertNotEquals(first.ids("Daily Blend"), feed(10).ids("Daily Blend"))
        assertEquals(first.ids("Weekly Discovery"), feed(10).ids("Weekly Discovery"))
        assertEquals((33..40).map { "id$it" }.toSet(), first.ids("Weekly Discovery").toSet())
        assertEquals(3, first.rows.size)
        assertTrue(first.rows.flatMap { it.items }.all { card -> first.groups.any { it.browseId == card.browseId } })
    }

    @Test fun offlineListsDeduplicateAndClearQueueMetadata() {
        val old = track(1).copy(queueEntryId = "smart:old", queueTier = QueueTier.AUTOPLAY)
        val result = buildMixFeed(listOf(old, old), emptyList(), emptyList(), 1, 1) { emptyList() }
        val song = result.groups.single().songs.single()
        assertEquals(QueueTier.CONTEXT, song.queueTier)
        assertNull(song.queueEntryId)
    }

    @Test fun excludedHistoryDoesNotGenerateCards() {
        val filter = SmartExclusions(setOf("Disney")) { emptyList() }
        val songs = listOf(track(1).copy(albumName = "Disney")).filterNot(filter::blocks)
        assertTrue(buildMixFeed(songs, emptyList(), emptyList(), 1, 1) { emptyList() }.rows.isEmpty())
    }

    @Test fun weeklyDiscoveryAndArtistMixesRejectKnownAliasesAndPodcasts() {
        val seed = Song("seed", "Favorite", "Anchor", null)
        val alternate = seed.copy(videoId = "alternate", title = "Favorite (Official Audio)")
        val related = Song("new", "New", "Related", null)
        val unrelated = Song("off", "Off", "Novelty", null)
        val podcast = related.copy(videoId = "episode", isPodcast = true)
        val feed = buildMixFeed(listOf(seed), emptyList(),
            listOf(seed to listOf(alternate, podcast, unrelated, related)), 9, 7) {
            if (it == "Novelty") listOf("novelty") else listOf("rock")
        }
        val discovery = feed.groups.first { it.browseId == MIX_PREFIX + "discover" }
        assertEquals(listOf(related.videoId), discovery.songs.map { it.videoId })
        assertTrue(feed.groups.flatMap { it.songs }.none { it.videoId in setOf("alternate", "episode", "off") })
    }

    @Test fun favoritesCanSeedColdStartWithoutPretendingTheyWerePlayed() {
        val seeds = listOf(track(1), track(2))
        val feed = buildMixFeed(emptyList(), emptyList(), emptyList(), 9, 7, favorites = seeds) { emptyList() }
        assertEquals(seeds.map { it.videoId }.toSet(), feed.groups.first().songs.map { it.videoId }.toSet())
        assertFalse(feed.groups.any { it.title == "On Repeat" || it.title == "Rewind" })
    }

    @Test fun blendedPreservesBothFeeds() {
        val personal = feed(9).rows
        val yt = HomeShelf("YouTube picks", emptyList())
        assertEquals(listOf(personal.first(), yt) + personal.drop(1), blendRows(personal, listOf(yt)))
    }
}
