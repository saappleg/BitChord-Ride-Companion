package com.music.bitchord.ui.screens

import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.music.bitchord.R
import com.music.bitchord.data.listentogether.ListenTogether
import com.music.bitchord.data.listentogether.RemoteGuestProtocol
import com.music.bitchord.data.listentogether.RemoteJamGuests
import com.music.bitchord.ui.components.QrCode

/** Guest browser requests are separate from native audio-synchronized membership. */
@Composable
internal fun RemoteJamGuestPanel(state: ListenTogether.State) {
    if (state.you?.isHost != true) return
    val guests by RemoteJamGuests.guests.collectAsStateWithLifecycle()
    val disconnected by RemoteJamGuests.notice.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val shareTitle = stringResource(R.string.remote_jam_share)
    SettingsGroup(
        header = stringResource(R.string.remote_jam_browser_title),
        footer = stringResource(R.string.remote_jam_browser_footer),
    ) {
        Column(
            Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                stringResource(R.string.remote_jam_browser_intro),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (disconnected) {
                Text(
                    stringResource(R.string.remote_jam_browser_closed),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically) {
                TextButton(
                    onClick = RemoteJamGuests::start,
                    enabled = state.connection == ListenTogether.Connection.LIVE &&
                        guests.size < RemoteGuestProtocol.MaxGuests,
                ) { Text(stringResource(R.string.remote_jam_new_guest)) }
                if (guests.isNotEmpty()) {
                    TextButton(onClick = RemoteJamGuests::stopAll) {
                        Text(stringResource(R.string.remote_jam_end_all))
                    }
                }
            }
            var visible by remember(guests.lastOrNull()?.id) { mutableStateOf(guests.lastOrNull()?.id) }
            guests.forEachIndexed { index, guest ->
                Column(
                    Modifier.fillMaxWidth().padding(top = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(guest.avatar + "  " + stringResource(R.string.remote_jam_guest_number, index + 1, guest.requests),
                        style = MaterialTheme.typography.titleSmall)
                    val link = guest.invite
                    TextButton(onClick = { visible = if (visible == guest.id) null else guest.id }) {
                        Text(stringResource(if (visible == guest.id) R.string.jam_hide else R.string.jam_show))
                    }
                    if (visible == guest.id && link != null) {
                        QrCode(content = link, size = 200.dp)
                        TextButton(onClick = {
                            val intent = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_TEXT, link)
                            }
                            context.startActivity(Intent.createChooser(intent, shareTitle))
                        }) { Text(shareTitle) }
                    } else if (visible == guest.id) {
                        Text(stringResource(R.string.remote_jam_connecting),
                            style = MaterialTheme.typography.bodySmall)
                    }
                    TextButton(onClick = { RemoteJamGuests.stop(guest.id) }) {
                        Text(stringResource(R.string.remote_jam_end_guest))
                    }
                }
            }
        }
    }
}
