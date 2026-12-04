package app.tubehaus.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.tubehaus.data.Settings

/**
 * Hikari Connect, as one shared session: the screen that plays is the active one, the others mirror it
 * and their controls drive it. This runs app-wide, so a phone keeps controlling the PC from any page.
 */
@Composable
internal fun HikariConnectReceiver(app: AppState, settings: Settings) {
    LaunchedEffect(settings.server, settings.serverUser, settings.serverPass, settings.serverToken, settings.connectReceive, settings.kids) {
        if (!app.extra && settings.server.isNotEmpty() && settings.connectReceive && !settings.kids) {
            app.connect.run(settings)
        }
    }
}

@Composable
internal fun HikariConnectDialog(app: AppState, dismiss: () -> Unit) {
    val settings by app.store.settings.state.collectAsState()
    val c = app.connect
    var pick by remember { mutableStateOf(false) }
    LaunchedEffect(settings.server, settings.kids) {
        if (settings.server.isNotBlank() && !settings.kids && !settings.connectReceive) {
            app.store.settings.update { it.copy(connectReceive = true) }
        }
    }
    fun move(to: String) {
        c.moveTo(to)
        pick = false
    }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text("Hikari Connect") },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                if (c.problem.isNotEmpty()) Text(c.problem)
                if (settings.server.isBlank()) {
                    Text(tr("Connect this device to your Hikari server first, in Settings → Your data."))
                } else {
                    val a = c.active
                    if (a != null) {
                        Text(if (a == c.myId) tr("Playing here") else tr("Playing on {d}").replace("{d}", c.nameOf(a)))
                        c.state?.let { st ->
                            Text(app.playback.video?.title?.takeIf { it.isNotBlank() } ?: st.id, maxLines = 2)
                        }
                    } else {
                        Text(tr("Nothing is playing on the connected screens."))
                    }
                    Button(enabled = c.devices.any { it.id != c.myId }, onClick = { pick = !pick }) { Text(tr("Move playback to")) }
                    if (pick) {
                        for (d in c.devices.filter { it.id != c.myId }) {
                            TextButton(onClick = { move(d.id) }) { Text(d.name) }
                        }
                        if (a != c.myId && settings.connectReceive) {
                            TextButton(onClick = { move(c.myId) }) { Text(tr("This device")) }
                        }
                    }
                    if (c.devices.isNotEmpty()) {
                        TextButton(onClick = { c.watchSeparately(!c.separate) }) {
                            Text(if (c.separate) tr("Reconnect") else tr("Watch separately"))
                        }
                    }
                    if (c.devices.isEmpty() && a == null) {
                        Text(tr("Open Hikari on another device and enable reception on it."))
                    }
                }

            }
        },
        confirmButton = { TextButton(onClick = dismiss) { Text(tr("Close")) } },
    )
}
