package com.music.bitchord.ui.screens

import com.music.bitchord.data.sources.SourceConfig
import com.music.bitchord.data.sources.SourceKind
import com.music.bitchord.data.sources.SourceRegistry
import kotlinx.serialization.json.*
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.Proxy
import java.util.concurrent.TimeUnit

internal const val QOBUZ_BRIDGE = "http://127.0.0.1:8765/qobuz/quality"

internal fun bridgeHasQobuz(body: String): Boolean = runCatching {
    val root = Json.parseToJsonElement(body).jsonObject
    root["status"]?.jsonPrimitive?.content == "ok" && root["sources"]?.jsonArray?.any {
        val source = it.jsonObject
        source["id"]?.jsonPrimitive?.content == "qobuz" &&
            source["configured"]?.jsonPrimitive?.booleanOrNull == true
    } == true
}.getOrDefault(false)

// Only check availability. Neither app needs to transmit its credentials to the other.
internal suspend fun localQobuzBridge(): SourceConfig? {
    val client = OkHttpClient.Builder().proxy(Proxy.NO_PROXY).followRedirects(false)
        .callTimeout(4, TimeUnit.SECONDS).build()
    val request = Request.Builder().url("http://127.0.0.1:8765/health").build()
    val ready = client.newCall(request).execute().use {
        it.isSuccessful && bridgeHasQobuz(it.peekBody(32768).string())
    }
    if (!ready) return null
    return SourceRegistry.identify("$QOBUZ_BRIDGE/manifest.json").getOrNull()?.takeIf {
        it.kind == SourceKind.ADDON && it.baseUrl.removeSuffix("/manifest.json").trimEnd('/') == QOBUZ_BRIDGE
    }
}
