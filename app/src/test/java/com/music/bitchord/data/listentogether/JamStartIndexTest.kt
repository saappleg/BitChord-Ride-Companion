package com.music.bitchord.data.listentogether

import org.junit.Assert.assertEquals
import org.junit.Test

class JamStartIndexTest {
    private val tracks = listOf("a", "b", "a", "c").map { PartyTrack(videoId = it) }
    private val queue = PartyQueue(seq = 9, index = 0, items = tracks)

    @Test fun playbackCanAdvanceWithoutResendingQueue() {
        assertEquals(3, jamStartIndex(queue, PartyPlayback(track = tracks[2], queueSeq = 9, queueIndex = 2)))
    }

    @Test fun stalePlaybackIndexCannotHideRequests() {
        assertEquals(1, jamStartIndex(queue, PartyPlayback(track = tracks[0], queueSeq = 8, queueIndex = 2)))
    }

    @Test fun idleAndEmptyQueuesAreSafe() {
        assertEquals(0, jamStartIndex(PartyQueue(), PartyPlayback()))
        assertEquals(0, jamStartIndex(queue.copy(index = -1), PartyPlayback()))
        assertEquals(4, jamStartIndex(queue.copy(index = 3), PartyPlayback()))
    }
}
