package com.music.bitchord.data.sources

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive

// Preserve take information before the wire models are reduced to Song.
internal fun catalogueTitle(title: String, metadata: List<JsonElement?>, flags: List<JsonElement?>): String {
    val labels = metadata.mapNotNull { (it as? JsonPrimitive)?.takeIf { value -> value.isString }?.content?.trim() }
        .filter { it.isNotEmpty() && !title.contains(it, ignoreCase = true) }
    val instrumental = flags.any { (it as? JsonPrimitive)?.content?.lowercase() in listOf("true", "1") }
    val extra = if (instrumental && !title.contains("instrumental", true)) labels + "Instrumental" else labels
    return title + extra.distinctBy { it.lowercase() }.joinToString("") { " ($it)" }
}
