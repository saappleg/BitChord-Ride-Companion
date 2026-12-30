package com.music.bitchord.data.listentogether

internal val rideAvatars = listOf("🐱", "🐶", "🦊", "🐼", "🐸", "🐨", "🐯", "🐧")

// Round-robin across guests. Only alternatives by an artist already requested
// are eligible. The current ride never reads the host's likes or history.
internal fun ridePicks(
    candidates: List<List<PartyTrack>>,
    excluded: Set<String>,
): List<PartyTrack> {
    val seen = excluded.toMutableSet()
    val result = mutableListOf<PartyTrack>()
    val groups = candidates.map { list -> list.filterNot { it.videoId in excluded } }
    for (i in 0 until (groups.maxOfOrNull { it.size } ?: 0)) {
        for (group in groups) {
            val track = group.getOrNull(i) ?: continue
            if (seen.add(track.videoId)) result.add(track)
            if (result.size == 5) return result
        }
    }
    return result
}
