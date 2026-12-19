package com.music.bitchord.playback

import com.music.bitchord.data.model.Song
import com.music.bitchord.data.stats.ListeningStats

internal class SmartExclusions(terms: Set<String>, private val genres: (String) -> List<String>) {
    private val separators = Regex("[^\\p{L}\\p{N}]+")
    private fun normalize(value: String) = value.lowercase().replace(separators, " ").trim()

    private val phrases = terms.flatMap { term ->
        when (normalize(term)) {
            "disney" -> listOf("disney", "disneyland", "disneymusicvevo", "disneychannelvevo",
                "hannah montana", "high school musical", "camp rock", "mickey mouse",
                "descendants cast", "cast of descendants", "encanto cast", "cast of encanto",
                "cast of frozen", "frozen soundtrack", "moana soundtrack", "phineas and ferb")
            "nickelodeon" -> listOf("nickelodeon", "nick jr", "nick music", "nicktoons",
                "spongebob", "sponge bob", "victorious cast", "cast of victorious",
                "icarly", "the backyardigans", "dora the explorer", "paw patrol")
            else -> listOf(normalize(term))
        }
    }.filter(String::isNotBlank).map { " $it " }.toSet()

    private fun matches(value: String): Boolean {
        val field = " " + normalize(value) + " "
        return phrases.any { it in field }
    }

    fun blocks(song: Song): Boolean {
        if (phrases.isEmpty()) return false
        if (matches(song.title) || matches(song.artist) || matches(song.albumName.orEmpty())) return true
        val artists = song.artists.map { it.name } + (ListeningStats.primaryArtist(song.artist) ?: song.artist)
        return artists.distinct().any { matches(it) || genres(it).any(::matches) }
    }
}
