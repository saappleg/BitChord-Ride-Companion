package com.music.bitchord.playback

import android.content.Context
import com.music.bitchord.data.LikeState
import com.music.bitchord.data.YtMusicRepository
import com.music.bitchord.data.model.LikeStatus
import com.music.bitchord.data.model.QueueTier
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.stats.ArtistFacts
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.data.stats.ListeningStats
import com.music.bitchord.data.stats.ReplayPeriod
import kotlinx.coroutines.*
import kotlin.math.ln

/** Refit from Replay and explicit feedback; never learn from guest requests or a queued suggestion alone. */
internal object PersonalMix {
    fun skipped(context: Context, song: Song) {
        if (!TasteRanking.eligible(song)) return
        val prefs = context.getSharedPreferences("mix_feedback", Context.MODE_PRIVATE)
        val entries = prefs.all.entries.sortedByDescending { it.value as? Long ?: 0L }
        val edit = prefs.edit()
        entries.drop(199).forEach { edit.remove(it.key) }
        edit.putLong("song:" + song.videoId, System.currentTimeMillis()).apply()
    }

    fun blocked(context: Context): (Song) -> Boolean {
        val filter = SmartExclusions(AppSettings.smartExclusions.value, ArtistFacts::genresFor)
        val feedback = context.getSharedPreferences("mix_feedback", Context.MODE_PRIVATE).all
        val ratings = LikeState.overrides.value
        val now = System.currentTimeMillis()
        return { song ->
            val skipped = feedback["song:" + song.videoId] as? Long
            val shouldBlock = !TasteRanking.eligible(song) || song.excludedFromTaste() || filter.blocks(song) ||
                ratings[song.videoId] == LikeStatus.DISLIKE ||
                (skipped != null && now - skipped in 0..172800000L && ratings[song.videoId] != LikeStatus.LIKE)
            shouldBlock
        }
    }

    suspend fun ranked(
        context: Context, played: List<Song>, previous: List<Song>, queued: List<Song> = emptyList(),
    ): List<Song> = withContext(Dispatchers.IO) {
        val blocked = blocked(context)
        val session = TasteRanking.distinct((played.take(1) +
            queued.filter { it.queueTier == QueueTier.CONTEXT }.take(12) + played.drop(1))
            .filterNot { it.isSmartSuggestion || blocked(it) }).take(8)
        val week = ListeningStats.summary(ReplayPeriod.THIS_WEEK).songs.take(80)
        val month = ListeningStats.summary(ReplayPeriod.THIS_MONTH).songs.take(150)
        val history = if (week.isEmpty() && month.isEmpty() && session.isEmpty()) {
            withTimeoutOrNull(3500L) { YtMusicRepository.recentHistory().getOrNull() }.orEmpty().take(30)
        } else emptyList()
        val likes = LikeState.overrides.value
        val taste = buildList {
            for ((rows, bias) in listOf(month to 0.45, week to 1.0)) {
                for (row in rows) if (!blocked(row.song)) add(TasteRanking.Signal(
                    row.song, bias * (ln(1.0 + row.plays) + ln(1.0 + row.ms / 120000.0)) +
                        (if (likes[row.song.videoId] == LikeStatus.LIKE) 3.0 else 0.0)
                ))
            }
            history.filterNot(blocked).forEachIndexed { i, song -> add(TasteRanking.Signal(song, 1.0 / (1 + i / 8.0))) }
            session.forEachIndexed { i, song -> add(TasteRanking.Signal(song, 6.0 / (1 + i / 2.0))) }
        }
        // Current selection gets a dedicated radio; other seeds cover the active queue, then taste.
        val seeds = (session.distinctBy(TasteRanking::artist).take(3) + TasteRanking.seeds(taste, 4))
            .distinctBy(TasteRanking::artist).take(4)
        val excluded = played + previous + queued
        val stations = seeds.map { seed ->
            async {
                val tracks = withTimeoutOrNull(7500L) {
                    loadAutoplayTracks(excluded, seed, 32).getOrNull()
                }.orEmpty()
                TasteRanking.Station(seed, tracks.filterNot(blocked))
            }
        }.awaitAll()
        TasteRanking.rank(taste, stations, session = session, exclude = excluded,
            blocked = blocked, genres = ArtistFacts::genresFor, limit = 30, artistCap = 2)
    }
}
