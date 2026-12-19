package com.music.bitchord.playback

import android.content.Context
import com.music.bitchord.data.YtMusicRepository
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.stats.ArtistFacts
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.data.stats.ListeningStats
import com.music.bitchord.data.stats.ReplayPeriod
import kotlinx.coroutines.*
import kotlin.math.ln
import kotlin.random.Random

/** A small implicit-feedback model. Refit from Replay so cleared plays disappear too. */
internal object PersonalMix {
    private fun Song.key() = ListeningStats.primaryArtist(artist)?.lowercase() ?: artist.lowercase()

    // Store only a bounded, expiring dislike signal. An explicit skip is weak evidence.
    fun skipped(context: Context, song: Song) {
        if (song.isPodcast || song.artist.isBlank()) return
        val prefs = context.getSharedPreferences("mix_feedback", Context.MODE_PRIVATE)
        val entries = prefs.all.entries.sortedByDescending { it.value as? Long ?: 0L }
        val edit = prefs.edit()
        entries.drop(98).forEach { edit.remove(it.key) }
        val now = System.currentTimeMillis()
        edit.putLong("song:" + song.videoId, now).putLong("artist:" + song.key(), now).apply()
    }

    suspend fun ranked(
        context: Context, played: List<Song>, previous: List<Song>
    ): List<Song> = withContext(Dispatchers.IO) {
        val filter = SmartExclusions(AppSettings.smartExclusions.value, ArtistFacts::genresFor)
        val historyJob = async {
            withTimeoutOrNull(4000L) { YtMusicRepository.recentHistory().getOrNull() }.orEmpty().take(30)
        }
        val week = ListeningStats.summary(ReplayPeriod.THIS_WEEK).songs.take(80)
        val month = ListeningStats.summary(ReplayPeriod.THIS_MONTH).songs.take(150)
        val history = historyJob.await()
        val feedback = context.getSharedPreferences("mix_feedback", Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        fun penalty(key: String) = (1.0 - (now - feedback.getLong(key, 0L)) / 604800000.0).coerceIn(0.0, 1.0)
        val weights = mutableMapOf<String, Double>()
        fun learn(song: Song, strength: Double) {
            if (filter.blocks(song)) return
            val key = song.key()
            if (key.isNotBlank()) weights[key] = (weights[key] ?: 0.0) + strength
        }
        for ((rows, bias) in listOf(month to 0.45, week to 1.0)) {
            for (row in rows) {
                learn(row.song, bias * (ln(1.0 + row.plays) + ln(1.0 + row.ms / 120000.0)))
            }
        }
        history.forEachIndexed { i, song -> learn(song, 0.65 / (1 + i / 8.0)) }
        played.take(4).forEach { learn(it, 0.4) }
        fun affinity(song: Song) = ln(1.0 + (weights[song.key()] ?: 0.0)) - 1.5 * penalty("artist:" + song.key())
        val replay = (week + month).filter { it.plays > 0 }.map { it.song }
        val pool = (history + played + replay).filterNot { it.isPodcast || it.isSmartSuggestion || filter.blocks(it) }
            .distinctBy { it.videoId }.filter { penalty("song:" + it.videoId) == 0.0 }
        // Sample different artists without replacement, biased toward frequently played music.
        val seeds = pool.shuffled().sortedByDescending { affinity(it) + Random.nextDouble() * 2.5 }
            .distinctBy { it.key() }.take(3)
        val excluded = history + played + previous
        val radios = seeds.map { seed ->
            async {
                withTimeoutOrNull(8000L) {
                    loadAutoplayTracks(excluded, seed, 16).getOrNull()
                }.orEmpty()
            }
        }
        val artist = seeds.firstNotNullOfOrNull { it.artistId?.takeIf { id -> id.startsWith("UC") } }
        val catalog = artist?.let {
            withTimeoutOrNull(5000L) { YtMusicRepository.artistPage(it).getOrNull()?.songs }
        }.orEmpty()
        val lists = radios.awaitAll() + listOf(catalog)
        val candidates = lists.flatten().filterNot { it.isPodcast || it.isVideo || it.videoId.isBlank() || filter.blocks(it) }
        val support = candidates.groupingBy { it.videoId }.eachCount()
        val familiar = replay.mapTo(hashSetOf()) { it.videoId }
        val recentArtists = (played.take(3) + previous.takeLast(4)).map { it.key() }.toSet()
        val explore = Random.nextDouble() < 0.30
        val scored = candidates.distinctBy { it.videoId }
            .filter { penalty("song:" + it.videoId) == 0.0 }
            .filter { candidate -> excluded.none { QueueBuilder.isSameRecording(it, candidate) } }
            .map { song ->
                val discovery = if (explore && song.key() !in weights) 3.0 else 0.0
                val score = affinity(song) + discovery + ln(support.getValue(song.videoId).toDouble()) +
                    Random.nextDouble() * 1.5 - (if (song.key() in recentArtists) 2.5 else 0.0) -
                    (if (song.videoId in familiar) 1.5 else 0.0)
                song to score
            }
        scored.sortedByDescending { it.second }.map { it.first }
    }
}
