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
    var login by remember { mutableStateOf(false) }
    var advanced by remember { mutableStateOf(false) }
    if (login) {
        MonochromeLogin(onDismiss = { login = false }) { id ->
            session = id
            login = false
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
                    OutlinedButton(onClick = { login = true }, enabled = !busy) {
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
                        AudioField("Playback session ID", session, busy, true) { session = it }
                    }
                }
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Text("Qobuz", Modifier.weight(1f))
                    Switch(qobuz, { qobuz = it }, enabled = !busy)
                }
                if (qobuz) {
                    Text("Use your Qobuz API credentials and a subscription. Enter a user token or sign in with email and password.")
                    AudioField("App ID", appId, busy) { appId = it }
                    AudioField("App secret", secret, busy, true) { secret = it }
                    AudioField("User token", token, busy, true) { token = it }
                    if (token.isBlank()) {
                        AudioField("Email", email, busy) { email = it }
                        AudioField("Password (never saved)", password, busy, true) { password = it }
                    }
                }
                if (initial.mono || initial.qobuz) Text("Turning a provider off and saving removes its credentials.")
                if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text("Cancel") } },
        confirmButton = {
            TextButton(enabled = !busy, onClick = {
                val url = endpoint.trim().toHttpUrlOrNull()
                if (mono && (url == null || !url.isHttps || url.username.isNotEmpty() || url.password.isNotEmpty() ||
                        url.query != null || url.fragment != null)) {
                    error = "Use an HTTPS base URL without credentials or query parameters."
                } else if (qobuz && (appId.isBlank() || secret.isBlank() ||
                    (token.isBlank() && (email.isBlank() || password.isEmpty())))) {
                    error = "Complete the Qobuz credentials or turn Qobuz off."
                } else {
                    busy = true
                    scope.launch {
                        val auth = if (qobuz && token.isBlank()) withContext(Dispatchers.IO) {
                            NativeHiFi.login(appId.trim(), email.trim(), password)
                        } else token.trim()
                        if (qobuz && auth.isNullOrBlank()) {
                            error = "Qobuz sign-in failed. Check your account and app ID."
                        } else {
                            val config = NativeHiFi.Config(
                                if (mono) endpoint.trim().trimEnd('/') else "", if (mono) session.trim() else "",
                                if (qobuz) appId.trim() else "", if (qobuz) secret.trim() else "",
                                if (qobuz) auth.orEmpty() else ""
                            )
                            val saved = withContext(Dispatchers.IO) { runCatching { NativeHiFi.save(config) }.getOrDefault(false) }
                            if (saved) {
                                if (mono || qobuz) AppSettings.setDirectSourceStream(true)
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
