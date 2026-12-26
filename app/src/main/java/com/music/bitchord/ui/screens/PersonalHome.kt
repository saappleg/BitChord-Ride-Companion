package com.music.bitchord.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.music.bitchord.data.YtMusicRepository
import com.music.bitchord.data.LikeState
import com.music.bitchord.playback.PersonalMix
import com.music.bitchord.playback.TasteRanking
import kotlin.math.ln
import com.music.bitchord.data.model.*
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.data.stats.*
import com.music.bitchord.playback.loadAutoplayTracks
import kotlinx.coroutines.*
import java.time.LocalDate

internal enum class HomeSource { BitChord, YouTube, Blended }

internal class PersonalHome(val source: HomeSource) {
    var mixes by mutableStateOf(MixFeed(emptyList(), emptyList()))
    var selected by mutableStateOf<HomeChip?>(null)
    val chips get() = mixes.rows.map { HomeChip(it.title, it.title) }
    var refreshing by mutableStateOf(true)
    var attempt by mutableIntStateOf(0)
    val personalOnly get() = source == HomeSource.BitChord
    fun refresh() { if (source != HomeSource.YouTube) attempt++ }

    @Composable
    fun feed(youtube: UiState<List<HomeShelf>>): UiState<List<HomeShelf>> {
        if (source == HomeSource.YouTube) return youtube
        val rows = mixes.rows
        if (!personalOnly) {
            if (rows.isEmpty()) return youtube
            return remember(rows, youtube) {
                UiState.Success(blendRows(rows, (youtube as? UiState.Success)?.data.orEmpty()))
            }
        }
        if (rows.isEmpty()) return if (refreshing) UiState.Loading
            else UiState.Error("Play some music to build your mixes, then refresh Home. Check Replay and Smart Shuffle exclusions if no tracks appear.")
        val chip = selected
        return UiState.Success(if (chip == null) rows else rows.filter { it.title == chip.params })
    }
}

@Composable
internal fun rememberPersonalHome(accountId: String?, profileId: String?, signedIn: Boolean): PersonalHome {
    val context = androidx.compose.ui.platform.LocalContext.current
    val source by AppSettings.homeSource.collectAsStateWithLifecycle()
    val exclusions by AppSettings.smartExclusions.collectAsStateWithLifecycle()
    val genreTags by AppSettings.replayGenres.collectAsStateWithLifecycle()
    val state = remember(source, exclusions, genreTags, accountId, profileId, signedIn) {
        PersonalHome(HomeSource.entries.firstOrNull { it.name == source } ?: HomeSource.YouTube)
    }
    var today by remember { mutableStateOf(LocalDate.now()) }
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
        today = LocalDate.now()
    }
    LaunchedEffect(state, state.attempt, today) {
        if (state.source == HomeSource.YouTube) {
            state.refreshing = false
            return@LaunchedEffect
        }
        state.refreshing = true
        try {
            val day = today.toEpochDay().toInt()
            val week = day - today.dayOfWeek.value + 1
            val blocked = PersonalMix.blocked(context)
            fun eligible(song: Song) = !blocked(song)
            suspend fun tracks(period: ReplayPeriod) = withContext(Dispatchers.IO) {
                ListeningStats.summary(period).songs.filter { eligible(it.song) }.take(180)
            }
            val favoritesJob = async(Dispatchers.IO) {
                if (!signedIn) emptyList()
                else try {
                    withTimeoutOrNull(5000L) {
                        YtMusicRepository.browseSongs(YtMusicRepository.LIKED_MUSIC).getOrNull()?.songs
                    }.orEmpty().filter(::eligible).take(150)
                } catch (cancel: CancellationException) { throw cancel }
                catch (_: Exception) { emptyList() }
            }
            val weekly = tracks(ReplayPeriod.THIS_WEEK)
            val monthly = tracks(ReplayPeriod.THIS_MONTH)
            val archive = tracks(ReplayPeriod.ALL_TIME).map { it.song }
            val recent = (weekly + monthly).map { it.song }.distinctBy { it.videoId }
            val history = if (recent.isEmpty() && archive.isEmpty()) withTimeoutOrNull(5000) {
                YtMusicRepository.recentHistory().getOrNull()?.filter(::eligible)
            }.orEmpty() else emptyList()
            val favorites = favoritesJob.await()
            val rotation = recent + history
            val library = TasteRanking.distinct(archive + favorites)
            val known = TasteRanking.distinct(rotation + library)
            val ratings = LikeState.overrides.value
            val taste = buildList {
                for ((rows, bias) in listOf(monthly to 0.5, weekly to 1.5)) {
                    for (row in rows) add(TasteRanking.Signal(row.song,
                        bias * (ln(1.0 + row.plays) + ln(1.0 + row.ms / 120000.0))))
                }
                history.forEachIndexed { index, song -> add(TasteRanking.Signal(song, 1.0 / (1 + index / 8.0))) }
                archive.forEach { add(TasteRanking.Signal(it, 0.15)) }
                favorites.forEach { add(TasteRanking.Signal(it, 5.0)) }
                known.filter { ratings[it.videoId] == LikeStatus.LIKE && favorites.none { liked -> liked.videoId == it.videoId } }.forEach { add(TasteRanking.Signal(it, 5.0)) }
            }
            val seeds = TasteRanking.seeds(taste, 6)
            suspend fun update(stations: List<Pair<Song, List<Song>>>) {
                state.mixes = withContext(Dispatchers.Default) {
                    buildMixFeed(rotation, archive, stations, day, week, taste, favorites, ArtistFacts::genresFor)
                }
            }
            if (state.mixes.rows.isEmpty()) update(seeds.map { it to emptyList() })
            val stations = seeds.map { seed ->
                async(Dispatchers.IO) {
                    val songs = try {
                        withTimeoutOrNull(9000L) {
                            loadAutoplayTracks(known, seed, 36).getOrNull()?.filter(::eligible)
                        }.orEmpty()
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (_: Exception) { emptyList() }
                    seed to songs
                }
            }.awaitAll()
            update(stations)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            // Leave any locally generated playlists available when radio is offline.
        } finally {
            state.refreshing = false
            if (state.chips.none { it == state.selected }) state.selected = null
        }
    }
    return state
}

@Composable
internal fun HomeSourceSetting() {
    val current by AppSettings.homeSource.collectAsStateWithLifecycle()
    var choosing by remember { mutableStateOf(false) }
    SettingsRow(icon = com.music.bitchord.ui.icons.SfIcons.Apps, title = "Home source",
        value = current, onClick = { choosing = true })
    if (choosing) AlertDialog(
        onDismissRequest = { choosing = false },
        title = { Text("Home source") },
        text = {
            Column {
                HomeSource.entries.forEach { choice ->
                    val selected = current == choice.name
                    Row(
                        Modifier.fillMaxWidth().selectable(selected = selected, role = Role.RadioButton) {
                            AppSettings.setHomeSource(choice.name)
                            choosing = false
                        }.padding(vertical = 12.dp),
                        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                    ) {
                        RadioButton(selected, onClick = null)
                        Spacer(Modifier.width(12.dp))
                        Column {
                            Text(choice.name, style = MaterialTheme.typography.titleMedium)
                            Text(when (choice) {
                                HomeSource.BitChord -> "Daily Blend, Weekly Discovery and artist mixes based on your listening"
                                HomeSource.YouTube -> "Your YouTube Music feed"
                                HomeSource.Blended -> "BitChord mixes alongside YouTube Music"
                            }, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { choosing = false }) { Text("Cancel") } },
    )
}
