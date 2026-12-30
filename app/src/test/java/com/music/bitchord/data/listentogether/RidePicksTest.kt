package com.music.bitchord.data.listentogether

import org.junit.Assert.assertEquals
import org.junit.Test

class RidePicksTest {
    private fun songs(ids: String) = ids.map { PartyTrack(videoId = it.toString()) }
    @Test fun takesTurnsAndSkipsQueue() {
        assertEquals(songs("axbyc"), ridePicks(listOf(songs("zabcde"), songs("xy")), setOf("z")))
    }
    @Test fun removesDuplicatesAndForgetsEmptyRide() {
        assertEquals(songs("abc"), ridePicks(listOf(songs("ab"), songs("ac")), emptySet()))
        assertEquals(emptyList<PartyTrack>(), ridePicks(emptyList(), emptySet()))
    }
    @Test fun avatarsAreDistinct() {
        assertEquals(8, rideAvatars.toSet().size)
    }
}
