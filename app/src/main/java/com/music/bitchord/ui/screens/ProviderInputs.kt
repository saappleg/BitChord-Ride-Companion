package com.music.bitchord.ui.screens

import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

private fun parseInput(raw: String) = runCatching { Json.parseToJsonElement(raw) }.getOrNull()

internal fun monoInput(raw: String): String? {
    val value = raw.trim()
    if (value.isEmpty()) return ""
    val id = when {
        value.startsWith("{") -> ((parseInput(value) as? JsonObject)?.get("session") as? JsonPrimitive)?.contentOrNull
        "://" in value -> value.toHttpUrlOrNull()?.takeIf {
            it.isHttps && it.host == "conductor.monochrome.st" && it.port == 443
        }?.queryParameter("s")
        else -> value.removePrefix("s=")
    }
    return id?.trim()?.takeIf { it.isNotEmpty() && it.none(Char::isWhitespace) }
}

internal class QobuzInput(val token: String, val appId: String?, val appSecret: String? = null)

// A web session supplies account data only. Never replace a configured signing
// key with a value from the browser.
internal fun qobuzWebAccount(raw: String): QobuzInput? {
    val value = raw.trim()
    if (value.firstOrNull() !in listOf('{', '[', '"')) return null
    val account = qobuzInput(value) ?: return null
    return QobuzInput(account.token, account.appId)
}

internal fun qobuzInput(raw: String): QobuzInput? {
    val value = raw.trim()
    if (value.firstOrNull() !in listOf('{', '[', '"')) return QobuzInput(value, null)
    var token: String? = null
    var appId: String? = null
    var secret: String? = null
    fun visit(node: JsonElement?, depth: Int) {
        if (depth > 4) return
        when (node) {
            is JsonObject -> {
                fun field(vararg keys: String) = keys.firstNotNullOfOrNull {
                    (node[it] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf(String::isNotEmpty)
                }
                token = token ?: field("user_auth_token", "userAuthToken", "qobuzUserToken", "auth_token", "token")
                appId = appId ?: field("app_id", "appId", "qobuzAppId")?.takeIf { it.all(Char::isDigit) }
                if (depth == 0) secret = field("app_secret", "appSecret", "qobuzSecret")
                node.values.forEach { visit(it, depth + 1) }
            }
            is JsonArray -> node.forEach { visit(it, depth + 1) }
            is JsonPrimitive -> if (node.isString && node.content.trimStart().let { it.startsWith("{") || it.startsWith("[") }) {
                visit(parseInput(node.content), depth + 1)
            }
            null -> Unit
        }
    }
    visit(parseInput(value), 0)
    return token?.let { QobuzInput(it, appId, secret) }
}
