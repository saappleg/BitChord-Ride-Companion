package com.music.bitchord.playback

import com.music.bitchord.data.model.Song
import org.junit.Assert.*
import org.junit.Test
import kotlin.random.Random

class TasteRankingTest {
    private fun track(id: String, artist: String, title: String = id) = Song(id, title, artist, null)
    private val anchor = track("anchor", "A")
    private val other = track("other", "B")
    private val profile = listOf(TasteRanking.Signal(anchor, 8.0), TasteRanking.Signal(other, 2.0))

    @Test fun selectedQueueBeatsUnrelatedGlobalTaste() {
        val current = track("current", "C")
        val relevant = track("relevant", "D")
        val global = track("global", "A")
        val output = TasteRanking.rank(profile, listOf(
            TasteRanking.Station(current, listOf(relevant)),
            TasteRanking.Station(anchor, listOf(global)),
        ), session = listOf(current), random = Random(1))
        assertEquals(listOf(relevant), output)
    }

    @Test fun corroborationAndEarlyRadioPositionsBeatIncidentalMatches() {
        val supported = track("supported", "C")
        val incidental = track("incidental", "D")
        val output = TasteRanking.rank(profile, listOf(
            TasteRanking.Station(anchor, listOf(supported, incidental)),
            TasteRanking.Station(other, listOf(supported)),
        ), random = Random(4))
        assertEquals(supported, output.first())
    }

    @Test fun noRejectedOrAlreadyHeardRecordingsEvenInShortResults() {
        val seen = track("seen", "C", "Heard it")
        val alias = track("alias", "C", "Heard it (Official Audio)")
        val blocked = track("blocked", "D")
        val good = track("good", "E")
        val output = TasteRanking.rank(profile, listOf(TasteRanking.Station(anchor,
            listOf(seen, alias, blocked, good, good.copy(isPodcast = true)))),
            exclude = listOf(seen), blocked = { it.videoId == blocked.videoId },
            random = Random(1))
        assertEquals(listOf(good), output)
    }

    @Test fun diverseArtistsAndNoRepeatedRecording() {
        val candidates = (1..12).map { track("a$it", "A") } +
            (1..8).map { track("b$it", "B") } + (1..6).map { track("c$it", "C") }
        val output = TasteRanking.rank(profile, listOf(TasteRanking.Station(anchor, candidates)),
            artistCap = 3, random = Random(2))
        assertTrue(output.groupingBy(TasteRanking::artist).eachCount().values.all { it <= 3 })
        assertEquals(9, output.size)
        assertEquals(output.size, output.distinctBy { it.videoId }.size)
        assertTrue(output.take(4).map(TasteRanking::artist).distinct().size >= 2)
    }

    @Test fun knownGenreMismatchDoesNotBeatRelevantRadio() {
        val incompatible = track("bad", "Novelty")
        val fit = track("fit", "C")
        val output = TasteRanking.rank(profile, listOf(TasteRanking.Station(anchor, listOf(incompatible, fit))),
            genres = { if (it == "Novelty") listOf("novelty") else listOf("rock") }, random = Random(3))
        assertEquals(listOf(fit), output)
    }

    @Test fun recordingIndexPreservesDistinctArtistsAndRemixes() {
        val original = track("original", "A", "Common title")
        val index = TasteRanking.RecordingIndex(listOf(original))
        assertTrue(index.contains(track("alternate", "A", "Common title (Official Video)")))
        assertFalse(index.contains(track("unrelated", "B", "Common title")))
        assertFalse(index.contains(track("remix", "A", "Common title (Remix)")))
    }

    @Test fun highAffinitySeedsAreDistinctAndNotRandom() {
        val duplicate = track("more", "A")
        val ranked = TasteRanking.seeds(profile + TasteRanking.Signal(duplicate, 3.0), 3)
        assertEquals(listOf(anchor, other), ranked)
    }
}
