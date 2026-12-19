package com.music.bitchord.data.sources

import android.content.Context
import android.content.SharedPreferences
import com.music.bitchord.auth.EncryptedPrefs
import com.music.bitchord.data.TrackLog
import com.music.bitchord.data.listentogether.ListenTogether
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.data.settings.AudioQuality
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/** Direct catalogue playback. No local HTTP server or bridge process. */
internal object NativeHiFi {
    const val QOBUZ = "native-qobuz"
    const val MONO = "native-monochrome"
    private const val API = "https://www.qobuz.com/api.json/0.2"
    private val http = OkHttpClient.Builder().callTimeout(4, TimeUnit.SECONDS).build()
    private val authHttp = http.newBuilder().followRedirects(false).build()
    private val bundleHttp = http.newBuilder().connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS).callTimeout(75, TimeUnit.SECONDS).build()
    @Volatile private var cachedQobuzBundle: QobuzWebBundleCredentials? = null
    private var prefs: SharedPreferences? = null
    class Config(
        val endpoint: String = "", val session: String = "", val appId: String = "",
        val secret: String = "", val token: String = ""
    ) {
        val qobuz get() = appId.isNotBlank() && secret.isNotBlank() && token.isNotBlank()
        val mono get() = endpoint.isNotBlank()
    }
    val config = MutableStateFlow(Config())
    fun init(context: Context) {
        val store = EncryptedPrefs.openSecure(context, "native_hifi") ?: return
        prefs = store
        fun read(key: String) = store.getString(key, "").orEmpty()
        runCatching { config.value = Config(read("endpoint"), read("session"), read("app"), read("secret"), read("token")) }
    }

    fun save(c: Config): Boolean {
        val store = prefs ?: return false
        if (!store.edit().putString("endpoint", c.endpoint).putString("session", c.session)
                .putString("app", c.appId).putString("secret", c.secret).putString("token", c.token).commit()
        ) return false
        config.value = c
        return true
    }

    fun name(id: String) = when (id) {
        MONO -> "Monochrome"
        QOBUZ -> "Qobuz"
        else -> null
    }

    internal fun providers(
        config: Config, direct: Boolean, quality: AudioQuality, inParty: Boolean, servedBy: String? = null
    ): List<String> {
        if (!direct || quality != AudioQuality.LOSSLESS || inParty) return emptyList()
        return buildList {
            if (config.qobuz && servedBy != QOBUZ) add(QOBUZ)
            if (config.mono && servedBy != MONO) add(MONO)
        }
    }

    private fun active(quality: AudioQuality, servedBy: String? = null) =
        providers(config.value, AppSettings.directSourceStream.value, quality, ListenTogether.state.value.inParty, servedBy)

    fun available() = active(AppSettings.effectiveAudioQuality).isNotEmpty()

    fun enabled(id: String, quality: AudioQuality = AppSettings.effectiveAudioQuality): Boolean =
        id in active(quality)

    private fun JsonObject.text(key: String) = (get(key) as? JsonPrimitive)?.contentOrNull
    private fun JsonObject.obj(key: String) = get(key) as? JsonObject
    private fun md5(value: String) = MessageDigest.getInstance("MD5").digest(value.toByteArray())
        .joinToString("") { "%02x".format(it) }

    private const val QOBUZ_LOGIN_URL = "https://play.qobuz.com/login"
    private const val QOBUZ_PROBE_TRACK_ID = "5966783"
    private const val QOBUZ_WEB_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) " +
        "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

    private fun get(url: String, params: Map<String, String>, auth: Config? = null): JsonElement? {
        val address = url.toHttpUrl().newBuilder()
        params.forEach { (k, v) -> address.addQueryParameter(k, v) }
        val request = Request.Builder().header("Accept", "application/json")
        if (auth != null) {
            address.addQueryParameter("app_id", auth.appId)
            if (auth.token.isNotBlank()) address.addQueryParameter("user_auth_token", auth.token)
            request.header("X-App-Id", auth.appId).header("X-User-Auth-Token", auth.token)
        }
        return runCatching {
            (if (auth == null) http else authHttp).newCall(request.url(address.build()).build()).execute().use { response ->
                if (!response.isSuccessful) {
                    TrackLog.d("BitChord", "Native catalogue request failed (HTTP ${response.code})")
                    return@use null
                }
                if (response.header("Content-Type").orEmpty().startsWith("audio/")) {
                    return@use buildJsonObject { put("url", response.request.url.toString()) }
                }
                Json.parseToJsonElement(response.peekBody(2_000_000).string())
            }
        }.getOrNull()
    }

    fun login(appId: String, email: String, password: String): String? =
        (get("$API/user/login", mapOf("app_id" to appId, "email" to email, "password" to md5(password)))
            as? JsonObject)?.text("user_auth_token")

    fun validAccount(c: Config): Boolean {
        if (!c.qobuz) return false
        val user = get("$API/user/get", emptyMap(), c) as? JsonObject ?: return false
        return !user.text("id").isNullOrBlank() || !user.obj("user")?.text("id").isNullOrBlank()
    }

    /** Extract and verify the app credentials paired with a session captured from Qobuz web sign-in. */
    internal fun discoverQobuzCredentials(userToken: String, observedAppId: String? = null): Result<Config> = runCatching {
        val token = userToken.trim().takeIf(String::isNotBlank) ?: error("No Qobuz user session was found.")
        val bundle = loadQobuzBundle() ?: error("Could not load Qobuz web-player credentials. Check your connection and retry.")
        val ids = listOfNotNull(observedAppId?.trim()?.takeIf(String::isNotBlank), bundle.appId).distinct()
        for (id in ids) {
            val session = Config(appId = id, token = token)
            val user = get("$API/user/get", emptyMap(), session) as? JsonObject
            val verified = user != null &&
                (!user.text("id").isNullOrBlank() || !user.obj("user")?.text("id").isNullOrBlank())
            val secret = qobuzWorkingSecret(id, token, bundle.secrets)
            if (secret != null) return@runCatching Config(appId = id, secret = secret, token = token)
            if (verified) return@runCatching Config(appId = id, secret = bundle.secrets.first(), token = token)
        }
        error("Qobuz did not accept the signed-in session. Sign in again and retry.")
    }

    private fun loadQobuzBundle(): QobuzWebBundleCredentials? {
        cachedQobuzBundle?.let { return it }
        fun fetch(url: String): String? {
            if (!QobuzWebBundle.isQobuzUrl(url)) return null
            val request = Request.Builder().url(url)
                .header("User-Agent", QOBUZ_WEB_UA)
                .header("Accept", "text/html,application/javascript,*/*;q=0.8").build()
            return runCatching {
                bundleHttp.newCall(request).execute().use { response ->
                    if (!response.isSuccessful || !QobuzWebBundle.isQobuzUrl(response.request.url.toString())) null
                    else response.body?.string()
                }
            }.getOrNull()
        }
        val html = fetch(QOBUZ_LOGIN_URL) ?: return null
        val path = QobuzWebBundle.bundlePath(html) ?: return null
        val bundleUrl = when {
            path.startsWith("https://", true) -> path
            path.startsWith("//") -> "https:$path"
            else -> "https://play.qobuz.com${if (path.startsWith('/')) path else "/$path"}"
        }
        val credentials = fetch(bundleUrl)?.let(QobuzWebBundle::extract) ?: return null
        cachedQobuzBundle = credentials
        return credentials
    }

    private fun qobuzWorkingSecret(appId: String, token: String, secrets: List<String>): String? {
        for (secret in secrets) {
            val timestamp = System.currentTimeMillis() / 1000
            val signature = md5("trackgetFileUrlformat_id5intentstreamtrack_id$QOBUZ_PROBE_TRACK_ID$timestamp$secret")
            val params = mapOf(
                "track_id" to QOBUZ_PROBE_TRACK_ID, "format_id" to "5", "intent" to "stream",
                "request_ts" to timestamp.toString(), "request_sig" to signature
            )
            val probe = Config(appId = appId, secret = secret, token = token)
            if (get("$API/track/getFileUrl", params, probe) != null) return secret
        }
        return null
    }

    internal data class Hit(val provider: String, val id: String, val seconds: Int?, val score: Int, val hires: Boolean)
    internal fun rows(root: JsonElement?): JsonArray? {
        if (root is JsonArray) return root.takeIf { it.isNotEmpty() }
        val obj = root as? JsonObject ?: return null
        return rows(obj["tracks"]) ?: rows(obj["items"]) ?: rows(obj["data"]) ?: rows(obj["topResults"])
    }

    private fun search(provider: String, c: Config, target: TrackMatcher.Target, slack: Int): List<Hit> {
        val query = TrackMatcher.queries(target).firstOrNull() ?: return emptyList()
        val list = if (provider == QOBUZ) {
            rows(get("$API/track/search", mapOf("query" to query, "limit" to "25"), c))
        } else {
            rows(get("${c.endpoint}/search", mapOf("q" to query)))
                ?: rows(get("${c.endpoint}/search/", mapOf("s" to query)))
        }
        return matches(list, provider, target, slack)
    }

    internal fun matches(list: JsonArray?, provider: String, target: TrackMatcher.Target, slack: Int): List<Hit> {
        return list.orEmpty().take(40).mapNotNull { element ->
            val row = element as? JsonObject ?: return@mapNotNull null
            if (row.text("playable") == "false") return@mapNotNull null
            val id = row.text("trackId") ?: row.text("id") ?: return@mapNotNull null
            val album = row.obj("album")
            val artist = row.obj("performer")?.text("name") ?: row.obj("artist")?.text("name")
                ?: (row["artistNames"] as? JsonArray)?.firstOrNull()?.let { (it as? JsonPrimitive)?.contentOrNull }
                ?: ((row["artists"] as? JsonArray)?.firstOrNull() as? JsonObject)?.text("name")
                ?: album?.obj("artist")?.text("name") ?: return@mapNotNull null
            if (!TrackMatcher.sharesArtist(target.artist, artist)) return@mapNotNull null
            val seconds = row.text("duration")?.toDoubleOrNull()?.let { if (it > 1000) it / 1000 else it }
                ?.toInt()?.takeIf { it > 0 }
            val wanted = target.durationSec
            if (wanted != null && (seconds == null || abs(seconds - wanted) > slack)) return@mapNotNull null
            val title = row.text("title") ?: return@mapNotNull null
            val labelled = catalogueTitle(
                title, listOf(row["version"], row["versionTitle"], row["version_title"], row["subtitle"],
                    album?.get("version"), album?.get("subtitle")),
                listOf(row["instrumental"], row["isInstrumental"], row["is_instrumental"]),
            )
            val song = Song(id, labelled, artist, null,
                durationText = seconds?.let { "${it / 60}:${it % 60}" },
                albumName = album?.text("title") ?: album?.text("name") ?: row.text("album") ?: row.text("albumTitle") ?: row.text("releaseTitle"))
            val score = TrackMatcher.score(song, target) ?: return@mapNotNull null
            Hit(provider, id, seconds, score, row.text("hires") == "true" || row.text("audioQuality").orEmpty().contains("HI_RES"))
        }
    }

    // Only advertise what the actual FLAC STREAMINFO block says, even when a provider
    // downgrades a requested 24-bit stream to CD quality or a preview.
    private fun verified(url: String?, hit: Hit): SourceStream? {
        val address = url?.toHttpUrlOrNull()?.takeIf { it.isHttps } ?: return null
        val request = Request.Builder().url(address).header("Range", "bytes=0-41").build()
        return runCatching {
            http.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@use null
                val b = response.peekBody(42).bytes()
                if (b.size < 42 || String(b, 0, 4, Charsets.US_ASCII) != "fLaC" ||
                    (b[4].toInt() and 127) != 0 || b[7].toInt() != 34) return@use null
                fun byte(i: Int) = b[i].toInt() and 255
                val hz = (byte(18) shl 12) or (byte(19) shl 4) or (byte(20) shr 4)
                val bits = ((byte(20) and 1) shl 4) + (byte(21) shr 4) + 1
                if (hz !in 8000..768000 || bits !in 8..32) return@use null
                var samples = (byte(21) and 15).toLong()
                for (i in 22..25) samples = (samples shl 8) or byte(i).toLong()
                if (samples > 0 && hit.seconds != null && abs(samples / hz - hit.seconds) > 5) return@use null
                SourceStream(address.toString(), StreamFormat(codec = "flac", sampleRateHz = hz, bitDepth = bits),
                    durationSec = hit.seconds, sourceConfigId = hit.provider)
            }
        }.getOrNull()
    }

    private fun stream(hit: Hit, c: Config): SourceStream? {
        val id = hit.id
        if (hit.provider == QOBUZ) {
            for (format in listOf(27, 7, 6)) {
                val time = System.currentTimeMillis() / 1000
                val signature = md5("trackgetFileUrlformat_id${format}intentstreamtrack_id${id}$time${c.secret}")
                val response = get("$API/track/getFileUrl", mapOf("track_id" to id, "format_id" to format.toString(),
                    "intent" to "stream", "request_ts" to time.toString(), "request_sig" to signature), c) as? JsonObject
                if (response == null || response.text("sample") == "true") continue
                verified(response.text("url"), hit)?.let { return it }
            }
        } else {
            if (c.session.isNotBlank()) {
                val conductor = "https://conductor.monochrome.st/v2/play".toHttpUrl().newBuilder()
                    .addPathSegment(id).addQueryParameter("q", "lossless").addQueryParameter("s", c.session).build()
                val request = Request.Builder().url(conductor).header("Accept", "application/json").header("Origin", "https://monochrome.st")
                    .header("Referer", "https://monochrome.st/").build()
                val location = runCatching {
                    http.newCall(request).execute().use { response ->
                        if (!response.isSuccessful) return@use null
                        val type = response.header("Content-Type").orEmpty()
                        if (type.startsWith("audio/") || type.startsWith("application/octet-stream")) {
                            // Never hand a URL containing the session ID to the media cache or logs.
                            return@use response.request.url.takeIf { it != conductor && it.queryParameter("s") == null }?.toString()
                        }
                        streamLocation(Json.parseToJsonElement(response.peekBody(65536).string()))
                    }
                }.getOrNull()
                verified(location, hit)?.let { return it }
            }
            val encoded = c.endpoint.toHttpUrl().newBuilder().addPathSegment("track").addPathSegment(id).build()
            val paths = listOf(encoded.toString(), "${c.endpoint}/track", "${c.endpoint}/track/")
            for (quality in listOf("HI_RES_LOSSLESS", "LOSSLESS")) {
                for (path in paths) {
                    val params = mutableMapOf("quality" to quality)
                    if (path != encoded.toString()) params["id"] = id
                    val result = get(path, params)
                    val url = streamLocation(result)
                    verified(url, hit)?.let { return it }
                }
            }
        }
        return null
    }

    internal fun streamLocation(result: JsonElement?): String? {
        val root = (result as? JsonObject) ?: ((result as? JsonArray)?.firstOrNull() as? JsonObject) ?: return null
        val data = root.obj("data") ?: root
        return listOf("OriginalTrackUrl", "url", "streamUrl", "stream_url").firstNotNullOfOrNull {
            data.text(it)?.takeIf(String::isNotBlank) ?: root.text(it)?.takeIf(String::isNotBlank)
        }
    }

    suspend fun resolve(
        target: TrackMatcher.Target, servedBy: String? = null, slack: Int = 5
    ): SourceStream? = coroutineScope {
        if (target.isVideo || target.artist.isBlank() || target.title.isBlank()) return@coroutineScope null
        val c = config.value
        val providers = active(AppSettings.effectiveAudioQuality, servedBy)
        val hits = providers.map { id ->
            async(Dispatchers.IO) {
                runCatching { search(id, c, target, slack) }.getOrDefault(emptyList()).also {
                    TrackLog.d("BitChord", "${name(id)}: ${it.size} matching catalogue tracks")
                }
            }
        }.awaitAll().flatten().sortedWith(compareByDescending<Hit> { it.score }.thenByDescending { it.hires })
        for (hit in hits.distinctBy { it.provider }) {
            ensureActive()
            if (config.value !== c || !enabled(hit.provider)) return@coroutineScope null
            val result = withContext(Dispatchers.IO) { runCatching { stream(hit, c) }.getOrNull() }
            if (result != null && config.value === c && enabled(hit.provider)) {
                TrackLog.d("BitChord", "${name(hit.provider)}: verified ${result.format.summary}")
                return@coroutineScope result
            }
            TrackLog.d("BitChord", "${name(hit.provider)}: no verified FLAC for matched track")
        }
        null
    }
}
