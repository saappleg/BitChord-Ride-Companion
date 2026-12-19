package com.music.bitchord.playback

import com.music.bitchord.data.model.QueueTier
import com.music.bitchord.data.model.Song
import org.junit.Assert.*
import org.junit.Test

class RideRequestsTest {
    private val original = Song("one", "Song", "Artist", null)

    @Test fun onlyTheRequestedEntryIsExcluded() {
        val request = original.asRideRequest()
        assertTrue(request.excludedFromTaste(true))
        assertFalse(request.excludedFromTaste(false))
        assertFalse(original.excludedFromTaste(true))
        assertNotEquals(request.queueEntryId, original.asRideRequest().queueEntryId)
    }

    @Test fun sourceChangesAndQueueMovesKeepOrigin() {
        val moved = original.asRideRequest().copy(videoId = "new-copy", queueTier = QueueTier.USER_QUEUE)
        assertTrue(moved.excludedFromTaste(true))
        assertFalse(original.copy(queueEntryId = "smart:123").excludedFromTaste(true))
    }
}
