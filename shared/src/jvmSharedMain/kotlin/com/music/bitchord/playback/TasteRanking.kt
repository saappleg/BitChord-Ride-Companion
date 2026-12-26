package com.music.bitchord.playback

import com.music.bitchord.data.model.Song
import kotlin.math.ln
import kotlin.random.Random

/**
 * Metadata-only recommendation ranker. Each radio contributes evidence once, with
 * higher positions worth more. A single radio is not a vote for every track equally.
 * Session anchors dominate global taste when a listener deliberately starts a queue.
 */
object TasteRanking {
    data class Signal(val song: Song, val strength: Double)
    data class Station(val anchor: Song, val tracks: List<Song>)

    fun artist(song: Song): String = song.artists.firstOrNull()?.name?.trim()?.lowercase()
        ?.takeIf { it.isNotBlank() } ?: song.artist.substringBefore(" feat.")
        .substringBefore(" ft.").substringBefore(",").trim().lowercase()
    fun eligible(song: Song): Boolean = !song.isPodcast && !song.isVideo &&
        song.videoId.isNotBlank() && song.title.isNotBlank() && artist(song).isNotBlank()

    /** Exact ID or normalized title plus matching credit; index before comparing variants. */
    class RecordingIndex(songs: Iterable<Song> = emptyList()) {
        private val ids = mutableSetOf<String>()
        private val titles = mutableMapOf<String, MutableList<Song>>()
        init { songs.forEach(::add) }

        fun contains(song: Song): Boolean {
            if (song.videoId in ids) return true
            val title = QueueBuilder.normalisedTitle(song.title)
            return title.isNotEmpty() &&
                titles[title].orEmpty().any { QueueBuilder.isSameRecording(it, song) }
        }

        fun add(song: Song) {
            ids.add(song.videoId)
            val title = QueueBuilder.normalisedTitle(song.title)
            if (title.isNotEmpty()) titles.getOrPut(title) { mutableListOf() }.add(song)
        }
    }

    fun distinct(songs: Iterable<Song>): List<Song> {
        val index = RecordingIndex()
        val result = mutableListOf<Song>()
        for (song in songs) if (eligible(song) && !index.contains(song)) {
            index.add(song)
            result += song
        }
        return result
    }

    fun seeds(taste: List<Signal>, limit: Int): List<Song> = taste
        .filter { eligible(it.song) && it.strength > 0 }
        .groupBy { artist(it.song) }.values
        .sortedByDescending { rows -> rows.sumOf { it.strength } }
        .map { rows -> rows.maxBy { it.strength }.song }.take(limit)

    fun rank(
        taste: List<Signal>,
        stations: List<Station>,
        candidates: List<Song> = stations.flatMap { it.tracks },
        session: List<Song> = emptyList(),
        exclude: List<Song> = emptyList(),
        blocked: (Song) -> Boolean = { false },
        genres: (String) -> List<String> = { emptyList() },
        limit: Int = 30,
        artistCap: Int = 3,
        random: Random = Random.Default,
    ): List<Song> {
        val signals = taste.filter { eligible(it.song) && !blocked(it.song) && it.strength > 0 }
        val knownTracks = signals.map { it.song.videoId }.toSet()
        val artistWeights = signals.groupBy { artist(it.song) }.mapValues { (_, rows) -> rows.sumOf { it.strength } }
        val context = distinct(session).take(8)
        val contextArtists = context.map(::artist).toSet()
        fun tags(song: Song) = genres(song.artists.firstOrNull()?.name ?: song.artist.substringBefore(","))
            .map { it.trim().lowercase() }.filter { it.isNotBlank() }.toSet()
        val tagCache = mutableMapOf<String, Set<String>>()
        fun cachedTags(song: Song) = tagCache.getOrPut(artist(song)) { tags(song) }
        val preferredTags = (if (context.isNotEmpty()) context else seeds(signals, 8))
            .flatMap { cachedTags(it) }.toSet()
        val evidence = mutableMapOf<String, Double>()
        val independentSources = mutableMapOf<String, MutableSet<String>>()
        for (station in stations.distinctBy { artist(it.anchor) }) {
            val source = artist(station.anchor)
            val weight = if (source in contextArtists) 2.5 else 1.0 + ln(1.0 + (artistWeights[source] ?: 0.0)) / 2
            for ((index, song) in station.tracks.withIndex()) {
                if (!independentSources.getOrPut(song.videoId) { mutableSetOf() }.add(source)) continue
                evidence[song.videoId] = (evidence[song.videoId] ?: 0.0) + weight / (1.0 + index / 8.0)
            }
        }
        val hasContextEvidence = independentSources.values.any { sources -> sources.any { it in contextArtists } }
        val excluded = RecordingIndex(exclude)
        val scored = distinct(candidates.filterNot(blocked))
            .filterNot(excluded::contains)
            .mapNotNull { song ->
                val key = artist(song)
                val tags = cachedTags(song)
                val supported = independentSources[song.videoId]?.size ?: 0
                val familiar = artistWeights[key] ?: 0.0
                val contextMatch = key in contextArtists
                val supportsContext = independentSources[song.videoId].orEmpty().any { it in contextArtists }
                val genreMatch = tags.any { it in preferredTags }
                // A deliberate session should not be interrupted by an unrelated global favorite.
                if (hasContextEvidence && !contextMatch && !supportsContext && !genreMatch && supported < 2)
                    return@mapNotNull null
                // Known incompatible genres require more than one radio's incidental suggestion.
                if (tags.isNotEmpty() && preferredTags.isNotEmpty() &&
                    tags.none { it in preferredTags } && !contextMatch && supported < 2 &&
                    (context.isNotEmpty() || song.videoId !in knownTracks)) return@mapNotNull null
                val match = if (genreMatch) 1.5 else 0.0
                val score = (evidence[song.videoId] ?: 0.0) * 2.0 +
                    ln(1.0 + familiar) + (if (contextMatch) 3.0 else 0.0) +
                    match + (if (supported >= 2) 1.5 else 0.0) + random.nextDouble() * 0.35
                song to score
            }.toMutableList()
        val out = mutableListOf<Song>()
        val counts = mutableMapOf<String, Int>()
        val recent = context.take(2).map(::artist).toMutableList()
        while (out.size < limit && scored.isNotEmpty()) {
            val allowed = scored.filter { (song, _) -> (counts[artist(song)] ?: 0) < artistCap }
            val choice = allowed.maxByOrNull { (song, score) ->
                val key = artist(song)
                score - 2.0 * (counts[key] ?: 0) - (if (key in recent.takeLast(2)) 3.5 else 0.0)
            } ?: break
            scored.remove(choice)
            val key = artist(choice.first)
            out += choice.first
            counts[key] = (counts[key] ?: 0) + 1
            recent += key
        }
        return out
    }
}
