package com.music.bitchord

import com.music.bitchord.data.model.Song
import com.music.bitchord.data.sources.TrackMatcher
import com.music.bitchord.data.sources.addon.AddonTrack
import com.music.bitchord.data.sources.module.ModuleSearchResult
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class VocalMatchingTest {
    private val target = TrackMatcher.Target("Midnight", "Artist", 180)
    private val studio = Song("studio", "Midnight", "Artist", null, durationText = "3:00")

    @Test fun alternateLabelsAreRejectedEvenWhenTheOnlyResultHasIdenticalTiming() {
        for (label in listOf("Instrumentals", "Instrumental Edition", "Inst.", "Off-Vocal", "No Vocals", "Backing Track")) {
            val twin = studio.copy(videoId = "other", albumName = "Midnight $label Collection")
            assertNull(label, TrackMatcher.best(listOf(twin), target))
            assertNull(label, TrackMatcher.bestOfficialAudioForVideo(listOf(twin), target))
            assertEquals(studio, TrackMatcher.best(listOf(twin, studio), target))
        }
    }

    @Test fun separateAddonVersionAndSubtitleReachTheMatcher() {
        for (field in listOf("version", "versionTitle", "version_title", "subtitle", "instrumental", "isInstrumental")) {
            val value = if (field.endsWith("instrumental", true)) "true" else "\"Instrumental\""
            val row = Json.decodeFromString<AddonTrack>("""{"title":"Midnight","$field":$value}""")
            val module = Json.decodeFromString<ModuleSearchResult>("""{"title":"Midnight","$field":$value}""")
            assertEquals(row.matchingTitle, module.matchingTitle)
            val twin = studio.copy(title = row.matchingTitle)
            assertNull(field, TrackMatcher.score(twin, target))
            assertNotNull(field, TrackMatcher.score(twin, target.copy(title = "Midnight (Instrumental)")))
        }
    }

    @Test fun explicitInstrumentalsStillMatchAndWholeWordsMatter() {
        val request = target.copy(title = "Midnight (Instrumental)")
        assertNull(TrackMatcher.score(studio, request))
        assertNotNull(TrackMatcher.score(studio.copy(title = "Midnight (Inst.)"), request))
        assertNotNull(TrackMatcher.score(studio.copy(albumName = "Instrumentalists"), target))
    }

    @Test fun arianaGrandeVocalWinsOverTheSameLengthInstrumentalSingle() {
        val title = "we can't be friends (wait for your love)"
        val vocal = Song("vocal", title, "Ariana Grande", null, durationText = "3:48", albumName = "eternal sunshine")
        val single = vocal.copy(videoId = "single", albumName = "$title - Single")
        val variants = listOf(
            single.copy(title = "$title – instrumental"),
            single.copy(title = "$title (Instrumental Version)"),
            single.copy(albumName = "$title - Instrumental Edition"),
            single.copy(title = Json.decodeFromString<AddonTrack>(
                """{"title":"$title","version":"instrumental","audioQuality":"HI_RES_LOSSLESS"}"""
            ).matchingTitle),
        )
        for (requested in listOf(title, "We Can’t Be Friends")) {
            val request = TrackMatcher.Target(requested, "Ariana Grande", 228)
            assertTrue(TrackMatcher.ranked(variants, request).isEmpty())
            assertNull(TrackMatcher.bestOfficialAudioForVideo(variants, request))
            assertEquals(vocal, TrackMatcher.best(variants + vocal, request))
        }
        val explicit = TrackMatcher.targetOf(vocal).copy(title = "$title (Instrumental)")
        assertEquals(variants.first(), TrackMatcher.best(listOf(vocal, variants.first()), explicit))
    }
}
