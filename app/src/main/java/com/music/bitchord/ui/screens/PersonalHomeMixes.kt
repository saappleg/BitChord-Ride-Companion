package com.music.bitchord.ui.screens

import com.music.bitchord.data.LocalGroup
import com.music.bitchord.data.model.*
import com.music.bitchord.data.stats.ListeningStats
import com.music.bitchord.playback.QueueBuilder
import kotlin.random.Random

internal const val MIX_PREFIX = "local:mix:"
internal data class MixFeed(val groups: List<LocalGroup>, val rows: List<HomeShelf>)

internal fun mixArtist(song: Song) = ListeningStats.primaryArtist(song.artist) ?: song.artist

internal fun buildMixFeed(
    recent: List<Song>, archive: List<Song>, stations: List<Pair<Song, List<Song>>>,
    day: Int, week: Int, genres: (String) -> List<String>
): MixFeed {
    val groups = mutableListOf<LocalGroup>()
    val rows = mutableListOf<HomeShelf>()
    val usedArt = mutableSetOf<String>()
    fun row(title: String, create: () -> Unit) {
        val start = groups.size
        create()
        val cards = groups.drop(start).map { ShelfItem(it.title, it.subtitle, it.thumbnailUrl, null, it.browseId) }
        if (cards.isNotEmpty()) rows += HomeShelf(title, cards)
    }
    fun mix(id: String, name: String, caption: String, pool: List<Song>) {
        val tracks = mutableListOf<Song>()
        for (song in pool) {
            if (tracks.none { QueueBuilder.isSameRecording(it, song) }) {
                tracks += song.copy(queueTier = QueueTier.CONTEXT, queueEntryId = null, radioName = null, setVideoId = null)
            }
            if (tracks.size == 30) break
        }
        if (tracks.isEmpty() || groups.any { it.songs.map(Song::videoId).toSet() == tracks.map(Song::videoId).toSet() }) return
        val art = tracks.mapNotNull { it.thumbnailUrl }.firstOrNull { usedArt.add(it) } ?: tracks.first().thumbnailUrl
        groups += LocalGroup(MIX_PREFIX + id, name, caption, art, BrowseType.PLAYLIST, tracks)
    }
    val known = (recent + archive).distinctBy { it.videoId }
    val knownIds = known.mapTo(hashSetOf()) { it.videoId }
    val knownTitles = known.groupBy { QueueBuilder.normalisedTitle(it.title) }
    val fresh = stations.flatMap { it.second }.distinctBy { it.videoId }
        .filter { candidate ->
            candidate.videoId !in knownIds && knownTitles[QueueBuilder.normalisedTitle(candidate.title)]
                .orEmpty().none { QueueBuilder.isSameRecording(it, candidate) }
        }
    val familiar = known.take(55).shuffled(Random(day))
    val discovery = fresh.shuffled(Random(week))
    row("Made For You") {
        mix("daily", "Daily Blend", "Favorites and new finds", buildList {
            familiar.chunked(2).forEachIndexed { i, pair ->
                addAll(pair)
                discovery.getOrNull(i)?.let { add(it) }
            }
        })
        mix("discover", "Weekly Discovery", "Beyond your recent rotation", discovery)
        mix("repeat", "On Repeat", "Your recent favorites", recent.take(20))
        val older = archive.filter { old -> recent.none { it.videoId == old.videoId } }
        mix("rewind", "Rewind", "Old favorites worth another spin", older.shuffled(Random(week + 1)))
    }
    row("Artist mixes") {
        for ((seed, related) in stations) {
            val artist = mixArtist(seed)
            if (artist.isBlank()) continue
            val favorites = known.filter { mixArtist(it).equals(artist, true) }
            if (related.isEmpty() && favorites.size < 2) continue
            mix("artist:" + seed.videoId, "$artist Mix", "Featuring $artist and more",
                listOf(seed) + related.take(3) + favorites + related.drop(3))
        }
    }
    row("Your genres") {
        known.flatMap { song -> genres(mixArtist(song)).take(3).map { it to song } }
            .groupBy({ it.first }, { it.second }).filterValues { it.size >= 3 }
            .entries.sortedByDescending { it.value.size }.take(6).forEach { (genre, songs) ->
                mix("genre:$genre", genre.replaceFirstChar { it.uppercase() } + " Mix",
                    "From your listening history", songs.shuffled(Random(day)))
            }
    }
    return MixFeed(groups, rows)
}

internal fun blendRows(personal: List<HomeShelf>, youtube: List<HomeShelf>): List<HomeShelf> = buildList {
    for (i in 0 until maxOf(personal.size, youtube.size)) {
        personal.getOrNull(i)?.let { add(it) }
        youtube.getOrNull(i)?.let { add(it) }
    }
}
