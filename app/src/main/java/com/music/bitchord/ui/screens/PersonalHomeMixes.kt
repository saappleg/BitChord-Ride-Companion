package com.music.bitchord.ui.screens

import com.music.bitchord.data.LocalGroup
import com.music.bitchord.data.model.*
import com.music.bitchord.data.stats.ListeningStats
import com.music.bitchord.playback.QueueBuilder
import com.music.bitchord.playback.TasteRanking
import kotlin.random.Random

internal const val MIX_PREFIX = "local:mix:"
internal data class MixFeed(val groups: List<LocalGroup>, val rows: List<HomeShelf>)

internal fun mixArtist(song: Song) = ListeningStats.primaryArtist(song.artist) ?: song.artist

internal fun buildMixFeed(
    recent: List<Song>, archive: List<Song>, stations: List<Pair<Song, List<Song>>>,
    day: Int, week: Int,
    taste: List<TasteRanking.Signal> = emptyList(),
    favorites: List<Song> = emptyList(),
    genres: (String) -> List<String>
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
            if (TasteRanking.eligible(song) && tracks.none { QueueBuilder.isSameRecording(it, song) }) {
                tracks += song.copy(queueTier = QueueTier.CONTEXT, queueEntryId = null, radioName = null, setVideoId = null, playbackSource = null, playbackSourceId = null, playbackSourceType = null)
            }
            if (tracks.size == 30) break
        }
        if (tracks.isEmpty() || groups.any { it.songs.map(Song::videoId).toSet() == tracks.map(Song::videoId).toSet() }) return
        val art = tracks.mapNotNull { it.thumbnailUrl }.firstOrNull { usedArt.add(it) } ?: tracks.first().thumbnailUrl
        groups += LocalGroup(MIX_PREFIX + id, name, caption, art, BrowseType.PLAYLIST, tracks)
    }
    val known = TasteRanking.distinct(recent + favorites + archive)
    val profile = taste.ifEmpty {
        recent.mapIndexed { index, song -> TasteRanking.Signal(song, 2.0 / (1 + index / 12.0)) } +
            archive.map { TasteRanking.Signal(it, 0.25) }
    }
    val radios = stations.map { TasteRanking.Station(it.first, it.second) }
    val familiar = TasteRanking.rank(profile, emptyList(), known, genres = genres, limit = 30,
        artistCap = 5, random = Random(day))
    val fresh = radios.flatMap { it.tracks }
    fun discovery(seed: Int) = TasteRanking.rank(profile, radios, fresh, exclude = known,
        genres = genres, artistCap = 3, random = Random(seed))
    val discoveries = discovery(week)
    row("Made For You") {
        // Rotate close neighbors without throwing away the affinity-ranked order.
        val rotation = familiar.chunked(4).flatMapIndexed { i, band -> band.shuffled(Random(day + i)) }
        mix("daily", "Daily Blend", "Favorites and new finds", buildList {
            rotation.chunked(3).forEachIndexed { i, band ->
                addAll(band)
                discoveries.getOrNull(i)?.let { add(it) }
            }
            // Small libraries should not silently produce a one-track blend.
            addAll(discoveries)
        })
        mix("discover", "Weekly Discovery", "New finds from your favorite artists and their radios", discoveries)
        mix("repeat", "On Repeat", "Your recent favorites", TasteRanking.distinct(recent).take(20))
        val older = archive.filter { old -> recent.none { QueueBuilder.isSameRecording(it, old) } }
        mix("rewind", "Rewind", "Old favorites worth another spin",
            TasteRanking.rank(profile, emptyList(), older, genres = genres, random = Random(week), artistCap = 5))
    }
    row("Artist mixes") {
        for ((seed, related) in stations) {
            val artist = mixArtist(seed)
            if (artist.isBlank()) continue
            val favorites = known.filter { TasteRanking.artist(it) == TasteRanking.artist(seed) }
            if (related.isEmpty() && favorites.size < 2) continue
            val relatedRanked = TasteRanking.rank(profile, listOf(TasteRanking.Station(seed, related)),
                related, session = listOf(seed), exclude = favorites + seed, genres = genres,
                random = Random(day), artistCap = 3)
            mix("artist:" + seed.videoId, "$artist Mix", "Featuring $artist and more", buildList {
                add(seed)
                val preferred = TasteRanking.distinct(favorites).filterNot { QueueBuilder.isSameRecording(it, seed) }
                relatedRanked.chunked(3).forEachIndexed { index, band ->
                    preferred.getOrNull(index)?.let { add(it) }
                    addAll(band)
                }
                addAll(preferred.take(6))
            })
        }
    }
    row("Your genres") {
        known.flatMap { song -> genres(mixArtist(song)).take(3).map { it to song } }
            .groupBy({ it.first }, { it.second }).filterValues { it.size >= 3 }
            .entries.sortedByDescending { it.value.size }.take(6).forEach { (genre, songs) ->
                val related = fresh.filter { candidate -> genres(mixArtist(candidate)).any { it.equals(genre, true) } }
                val ranked = TasteRanking.rank(profile, radios, songs + related, session = songs.take(5),
                    genres = genres, random = Random(day), artistCap = 4)
                mix("genre:$genre", genre.replaceFirstChar { it.uppercase() } + " Mix",
                    "Favorites and discoveries in $genre", ranked)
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
