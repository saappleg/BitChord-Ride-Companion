package com.music.bitchord.data.sources

import java.util.Base64
import java.util.Locale

internal data class QobuzWebBundleCredentials(val appId: String, val secrets: List<String>)

/** Parses the public Qobuz web-player bundle for its app ID and rotating signing candidates. */
internal object QobuzWebBundle {
    private val scriptPath = Regex("""<script[^>]+src=["']([^"']*bundle\.js(?:\?[^"']*)?)["']""", RegexOption.IGNORE_CASE)
    private val fallbackPath = Regex("""(/resources/[^"']*bundle\.js(?:\?[^"']*)?)""", RegexOption.IGNORE_CASE)
    private val appId = Regex("""production:\{api:\{appId:"(\d{9})""")
    private val seedPattern = Regex("""[a-z]\.initialSeed\("([\w=]+)",window\.utimezone\.([a-z]+)\)""")

    fun bundlePath(html: String): String? =
        scriptPath.find(html)?.groupValues?.getOrNull(1)
            ?: fallbackPath.find(html)?.groupValues?.getOrNull(1)

    fun isQobuzUrl(url: String): Boolean {
        val parsed = runCatching { java.net.URI(url) }.getOrNull() ?: return false
        val host = parsed.host?.lowercase(Locale.ROOT) ?: return false
        return parsed.scheme.equals("https", true) && (host == "qobuz.com" || host.endsWith(".qobuz.com"))
    }

    fun extract(bundle: String): QobuzWebBundleCredentials? {
        val id = appId.find(bundle)?.groupValues?.getOrNull(1) ?: return null
        val seeds = linkedMapOf<String, String>()
        seedPattern.findAll(bundle).forEach { match ->
            val zone = match.groupValues[2].replaceFirstChar {
                if (it.isLowerCase()) it.titlecase(Locale.US) else it.toString()
            }
            seeds[zone] = match.groupValues[1]
        }
        if (seeds.isEmpty()) return null
        val zonePattern = seeds.keys.joinToString("|") { Regex.escape(it) }
        val infoExtras = Regex("""name:"\w+/($zonePattern)",info:"([\w=]+)",extras:"([\w=]+)"""")
        val secrets = infoExtras.findAll(bundle).mapNotNull { match ->
            val seed = seeds[match.groupValues[1]] ?: return@mapNotNull null
            val combined = seed + match.groupValues[2] + match.groupValues[3]
            if (combined.length <= 44) return@mapNotNull null
            runCatching {
                String(Base64.getMimeDecoder().decode(combined.dropLast(44)), Charsets.UTF_8).trim()
            }.getOrNull()?.takeIf(String::isNotBlank)
        }.distinct().toList()
        return secrets.takeIf { it.isNotEmpty() }?.let { QobuzWebBundleCredentials(id, it) }
    }
}
