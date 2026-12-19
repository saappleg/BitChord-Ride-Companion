package com.music.bitchord.playback

import com.music.bitchord.data.model.Song
import com.music.bitchord.data.settings.AppSettings
import java.util.UUID

// Mark the individual queue entry, never the search cache or the recording.
// Entry IDs survive queue persistence, source upgrades and the speaker handoff.
internal fun Song.asRideRequest() = copy(queueEntryId = "ride:" + UUID.randomUUID())

internal fun Song.isRideRequest() = queueEntryId?.startsWith("ride:") == true

internal fun Song.excludedFromTaste(ignoreRide: Boolean = AppSettings.ignoreRideRequests.value) =
    ignoreRide && isRideRequest()
