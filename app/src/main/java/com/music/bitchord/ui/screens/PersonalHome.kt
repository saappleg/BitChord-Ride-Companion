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
import com.music.bitchord.data.model.*
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.data.stats.*
import com.music.bitchord.playback.SmartExclusions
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
internal fun rememberPersonalHome(): PersonalHome {
    val source by AppSettings.homeSource.collectAsStateWithLifecycle()
    val exclusions by AppSettings.smartExclusions.collectAsStateWithLifecycle()
    val genreTags by AppSettings.replayGenres.collectAsStateWithLifecycle()
    val state = remember(source, exclusions, genreTags) {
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
            val week = day - today.dayOfWeek.value
            val filter = SmartExclusions(exclusions, ArtistFacts::genresFor)
            fun eligible(song: Song) = !song.isPodcast && !song.isVideo && song.videoId.isNotBlank() && !filter.blocks(song)
            suspend fun tracks(period: ReplayPeriod) = withContext(Dispatchers.IO) {
                ListeningStats.summary(period).songs.asSequence().map { it.song }.filter(::eligible).take(180).toList()
            }
            val recent = (tracks(ReplayPeriod.THIS_WEEK) + tracks(ReplayPeriod.THIS_MONTH)).distinctBy { it.videoId }
            val archive = tracks(ReplayPeriod.ALL_TIME)
            val history = if (recent.isEmpty() && archive.isEmpty()) withTimeoutOrNull(5000) {
                YtMusicRepository.recentHistory().getOrNull()?.filter(::eligible)
            }.orEmpty() else emptyList()
            val rotation = recent + history
            val known = (rotation + archive).distinctBy { it.videoId }
            val seeds = known.distinctBy { mixArtist(it).lowercase() }.take(4)
            suspend fun update(stations: List<Pair<Song, List<Song>>>) {
                state.mixes = withContext(Dispatchers.Default) {
                    buildMixFeed(rotation, archive, stations, day, week, ArtistFacts::genresFor)
                }
            }
            if (state.mixes.rows.isEmpty()) update(seeds.map { it to emptyList() })
            val stations = seeds.map { seed ->
                async(Dispatchers.IO) {
                    val songs = try {
                        withTimeoutOrNull(9000L) {
                            loadAutoplayTracks(known.take(60), seed, 24).getOrNull()?.filter(::eligible)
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
