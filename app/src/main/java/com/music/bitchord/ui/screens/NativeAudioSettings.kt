package com.music.bitchord.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.data.sources.NativeHiFi
import com.music.bitchord.data.sources.SourceRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

@Composable
internal fun NativeAudioSettings(onDismiss: () -> Unit) {
    val initial = remember { NativeHiFi.config.value }
    var mono by remember { mutableStateOf(initial.mono) }
    var qobuz by remember { mutableStateOf(initial.qobuz) }
    var endpoint by remember { mutableStateOf(initial.endpoint.ifBlank { "https://apiv2.monochrome.st/default" }) }
    var session by remember { mutableStateOf(initial.session) }
    var appId by remember { mutableStateOf(initial.appId) }
    var secret by remember { mutableStateOf(initial.secret) }
    var token by remember { mutableStateOf(initial.token) }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    var login by remember { mutableStateOf<String?>(null) }
    var manual by remember { mutableStateOf(false) }
    val priorBridge = remember { SourceRegistry.duplicateOf(QOBUZ_BRIDGE)?.takeIf { it.enabled } }
    var bridge by remember { mutableStateOf(priorBridge != null) }
    var advanced by remember { mutableStateOf(false) }
    fun discoverQobuz(tokenValue: String, observedAppId: String? = appId) {
        val account = qobuzInput(tokenValue)
        val userToken = account?.token?.takeIf(String::isNotBlank)
        if (userToken == null) {
            error = "Enter a Qobuz user session before finding app credentials."
            return
        }
        busy = true
        error = "Finding and verifying Qobuz app credentials…"
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                NativeHiFi.discoverQobuzCredentials(userToken, observedAppId?.trim()?.takeIf(String::isNotBlank) ?: account?.appId)
            }
            result.onSuccess {
                appId = it.appId
                secret = it.secret
                token = it.token
                manual = false
                error = ""
            }.onFailure {
                manual = true
                error = it.message ?: "Could not find Qobuz app credentials. Check your connection and retry."
            }
            busy = false
        }
    }
    if (login != null) {
        ProviderLogin(login == "qobuz", onDismiss = { login = null }) { id ->
            if (login == "qobuz") {
                val account = qobuzWebAccount(id) ?: return@ProviderLogin
                token = account.token
                if (appId.isBlank()) appId = account.appId.orEmpty()
                password = ""
                login = null
                discoverQobuz(account.token, account.appId ?: appId)
                return@ProviderLogin
            } else session = id
            login = null
            error = ""
        }
        return
    }
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("Native Hi-Res") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Uses Direct Source Stream on connections set to Lossless. If no matching FLAC is available, normal playback continues.")
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Text("Monochrome", Modifier.weight(1f))
                    Switch(mono, { mono = it }, enabled = !busy)
                }
                if (mono) {
                    OutlinedButton(onClick = { login = "mono" }, enabled = !busy) {
                        Text(if (session.isBlank()) "Sign in with Monochrome" else "Reconnect Monochrome")
                    }
                    if (session.isNotBlank()) {
                        Text(if (session == initial.session) "Playback session saved" else "Session found. Tap Save to use it.")
                        TextButton(onClick = { session = "" }, enabled = !busy) { Text("Clear playback session") }
                    }
                    TextButton(onClick = { advanced = !advanced }) {
                        Text(if (advanced) "Hide advanced settings" else "Advanced settings")
                    }
                    if (advanced) {
                        AudioField("HTTPS endpoint", endpoint, busy) { endpoint = it }
                        Text("Paste a session ID, s= value, conductor URL or playback-session JSON.")
                        AudioField("Playback session ID", session, busy, true) { session = it }
                    }
                }
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Text("Qobuz · native", Modifier.weight(1f))
                    Switch(qobuz, { qobuz = it }, enabled = !busy)
                }
                if (qobuz) {
                    Text("Browser sign-in supplies your user session. Native playback also needs your authorized app ID and secret.")
                    if (token.isNotBlank() && (secret.isBlank() || appId.isBlank())) {
                        Text("Missing " + listOfNotNull("app ID".takeIf { appId.isBlank() },
                            "app secret".takeIf { secret.isBlank() }).joinToString(" and ") +
                            ". Enter credentials below or switch to the local bridge.", color = MaterialTheme.colorScheme.error)
                    }
                    OutlinedButton(onClick = { login = "qobuz" }, enabled = !busy) {
                        Text(if (token.isBlank()) "Sign in with Qobuz" else "Reconnect Qobuz")
                    }
                    if (token.isNotBlank() && (appId.isBlank() || secret.isBlank())) {
                        TextButton(onClick = { discoverQobuz(token) }, enabled = !busy) {
                            Text("Find Qobuz app credentials")
                        }
                    }
                    if (token.isBlank()) {
                        Text("Or sign in with email and password")
                        AudioField("Qobuz email", email, busy) { email = it }
                        AudioField("Password (never saved)", password, busy, true) { password = it }
                    } else {
                        Text(if (token == initial.token) "Qobuz token saved" else "User session entered. Save to verify the account.")
                        TextButton(onClick = { token = ""; password = "" }, enabled = !busy) { Text("Clear Qobuz token") }
                    }
                    TextButton(onClick = { manual = !manual }) {
                        Text(if (manual) "Hide credentials" else "Advanced credentials")
                    }
                    if (manual) {
                        Text("Native playback requires an authorized Qobuz app ID and secret. You can paste a user token or account JSON.")
                        AudioField("Qobuz app ID", appId, busy) { appId = it }
                        AudioField("Qobuz app secret", secret, busy, true) { secret = it }
                        AudioField("User token or credentials JSON", token, busy, true) {
                            val imported = qobuzInput(it)
                            if (imported?.appSecret != null && imported.appId != null) {
                                appId = imported.appId
                                secret = imported.appSecret
                                token = imported.token
                            } else token = it
                        }
                    }
                }
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Text("Qobuz via Hi-Fi Bridge", Modifier.weight(1f))
                    Switch(bridge, {
                        bridge = it
                        if (it && !initial.qobuz) qobuz = false
                        error = ""
                    }, enabled = !busy)
                }
                if (bridge) Text("Use the signed-in bridge on this phone at port 8765. Keep the bridge running for playback. Manage this add-on here or in Sources.")
                if (initial.mono || initial.qobuz) Text("Turning a provider off and saving removes its credentials.")
                if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text("Cancel") } },
        confirmButton = {
            TextButton(enabled = !busy, onClick = {
                val useBridge = bridge && priorBridge == null
                val nativeQobuz = qobuz
                val playbackId = monoInput(session)
                val account = qobuzInput(token)
                val key = appId.trim().ifBlank { account?.appId.orEmpty() }
                val url = endpoint.trim().toHttpUrlOrNull()
                if (mono && (url == null || !url.isHttps || url.username.isNotEmpty() || url.password.isNotEmpty() ||
                        url.query != null || url.fragment != null)) {
                    error = "Use an HTTPS base URL without credentials or query parameters."
                } else if (mono && playbackId == null) {
                    advanced = true
                    error = "Check the Monochrome session ID or playback URL."
                } else if (nativeQobuz && (account == null || key.isBlank() || secret.isBlank() ||
                    (token.isBlank() && (email.isBlank() || password.isEmpty())))) {
                    manual = true
                    error = "Enter your Qobuz app ID and secret, plus a token or email and password."
                } else {
                    busy = true
                    scope.launch {
                        val auth = if (nativeQobuz && token.isBlank()) withContext(Dispatchers.IO) {
                            NativeHiFi.login(key, email.trim(), password)
                        } else account?.token
                        if (nativeQobuz && auth.isNullOrBlank()) {
                            error = "Qobuz sign-in failed. Check your account and app ID."
                        } else {
                            val config = NativeHiFi.Config(
                                if (mono) endpoint.trim().trimEnd('/') else "", if (mono) playbackId.orEmpty() else "",
                                if (nativeQobuz) key else "", if (nativeQobuz) secret.trim() else "",
                                if (nativeQobuz) auth.orEmpty() else ""
                            )
                            val changed = config.token != initial.token || config.appId != initial.appId || config.secret != initial.secret
                            if (nativeQobuz && changed && !withContext(Dispatchers.IO) {
                                    runCatching { NativeHiFi.validAccount(config) }.getOrDefault(false)
                                }) {
                                error = "Could not verify the Qobuz account. Check the connection, app ID and session. No settings changed."
                                busy = false
                                return@launch
                            }
                            val addon = if (useBridge) withContext(Dispatchers.IO) {
                                runCatching { localQobuzBridge() }.getOrNull()
                            } else null
                            if (useBridge && addon == null) {
                                error = "Qobuz is unavailable on the local bridge. Start it and check Qobuz sign-in."
                                busy = false
                                return@launch
                            }
                            val saved = withContext(Dispatchers.IO) { runCatching { NativeHiFi.save(config) }.getOrDefault(false) }
                            if (saved) {
                                if (addon != null) {
                                    val existing = SourceRegistry.duplicateOf(addon.baseUrl)
                                    if (existing == null) SourceRegistry.add(addon)
                                    else SourceRegistry.setEnabled(existing.id, true)
                                }
                                if (!bridge && priorBridge != null) SourceRegistry.setEnabled(priorBridge.id, false)
                                if (mono || qobuz || bridge) AppSettings.setDirectSourceStream(true)
                                onDismiss()
                            } else error = "Encrypted storage unavailable. Settings were not saved."
                        }
                        busy = false
                    }
                }
            }) { Text(if (busy) "Saving…" else "Save") }
        }
    )
}

@Composable
private fun AudioField(label: String, value: String, busy: Boolean, hidden: Boolean = false, change: (String) -> Unit) {
    OutlinedTextField(value, change, label = { Text(label) }, singleLine = true, enabled = !busy,
        visualTransformation = if (hidden) PasswordVisualTransformation() else VisualTransformation.None)
}
