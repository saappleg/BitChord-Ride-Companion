package com.music.bitchord.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.ui.icons.SfIcons

@Composable
internal fun SmartExclusionSetting() {
    val saved by AppSettings.smartExclusions.collectAsStateWithLifecycle()
    var open by remember { mutableStateOf(false) }
    SettingsRow(icon = SfIcons.AutoAwesome, title = "Smart Shuffle exclusions",
        value = if (saved.isEmpty()) "Off" else saved.size.toString(), onClick = { open = true })
    if (!open) return
    val presets = listOf("Disney", "Nickelodeon")
    var selected by remember { mutableStateOf(saved.intersect(presets.toSet())) }
    var custom by remember { mutableStateOf((saved - presets).joinToString(", ")) }
    AlertDialog(
        onDismissRequest = { open = false },
        title = { Text("Smart Shuffle exclusions") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("Skip these recommendations in Smart Shuffle. Your own songs stay in the queue.")
                presets.forEach { label ->
                    val checked = label in selected
                    Row(Modifier.fillMaxWidth().toggleable(checked, role = Role.Switch) {
                        selected = if (it) selected + label else selected - label
                    }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(label, Modifier.weight(1f))
                        Switch(checked, onCheckedChange = null)
                    }
                }
                OutlinedTextField(custom, { custom = it }, modifier = Modifier.fillMaxWidth(),
                    label = { Text("Genres or keywords") }, placeholder = { Text("K-pop, country, Kidz Bop") },
                    minLines = 2, maxLines = 5)
                Text("Separate entries with commas. Matches titles, artists, albums and available Replay genre tags.",
                    style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp))
            }
        },
        dismissButton = { TextButton(onClick = { open = false }) { Text("Cancel") } },
        confirmButton = {
            TextButton(onClick = {
                val extra = custom.split(',', '\n').map { it.trim() }.filter { term -> term.any(Char::isLetterOrDigit) }
                    .map { term -> presets.firstOrNull { it.equals(term, true) } ?: term }
                AppSettings.setSmartExclusions((selected + extra).distinctBy { it.lowercase() }.toSet())
                open = false
            }) { Text("Save") }
        }
    )
}
