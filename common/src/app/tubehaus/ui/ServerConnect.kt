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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.tubehaus.data.Settings
import app.tubehaus.engine.Video
import app.tubehaus.engine.arr
import app.tubehaus.engine.at
import app.tubehaus.engine.long
import app.tubehaus.engine.str
import app.tubehaus.engine.urlEncode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.add

private val videoId = Regex("[A-Za-z0-9_-]{11}")
private data class ConnectDevice(val id: String, val name: String, val video: String?, val position: Long)

@Composable
internal fun HikariConnectReceiver(app: AppState, settings: Settings) {
    LaunchedEffect(settings.server, settings.serverUser, settings.serverPass, settings.serverToken, settings.connectReceive, settings.kids) {
        if (app.extra || settings.server.isEmpty() || !settings.connectReceive || settings.kids) return@LaunchedEffect
        val id = app.near.myId()
        var since = -1L
        while (currentCoroutineContext().isActive) {
            if (!app.sync.foreground || !app.platform.online.value) {
                since = -1L
                delay(1500)
                continue
            }
            try {
                val name = urlEncode(app.near.myName())
                val tv = if (app.platform.tv) 1 else 0
                val now = app.playback.video?.id?.takeIf(videoId::matches).orEmpty()
                val position = app.player.state.value.positionMs / 1000
                val result = app.sync.connectRequest("wait?id=$id&since=$since&name=$name&tv=$tv&video=$now&position=$position", settings = settings)
                since = result.at("seq").long ?: -1L
                if (!app.sync.foreground) continue
                for (event in result.at("cmds").arr) {
                    val cmd = event.at("cmd")
                    val player = app.player
                    when (cmd.at("type").str) {
                        "play" -> {
                            val video = cmd.at("id").str?.takeIf(videoId::matches) ?: continue
                            val position = (cmd.at("t").long ?: 0).coerceAtLeast(0)
                            val upcoming = cmd.at("queue").arr.mapNotNull { it.str?.takeIf(videoId::matches) }
                                .take(100).map { Video(it, "") }
                            app.playback.open(Video(video, ""), upcoming, startSec = position)
                            app.go(Screen.Watch(video))
                        }
                        "toggle" -> if (player.state.value.playing) player.pause() else player.play()
                        "stop" -> player.pause()
                        "seek" -> {
                            val offset = (cmd.at("d").long ?: 0).coerceIn(-3600, 3600)
                            player.seekTo((player.state.value.positionMs + offset * 1000).coerceAtLeast(0))
                        }
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                since = -1L
                delay(5000)
            }
        }
    }
}

@Composable
internal fun HikariConnectDialog(app: AppState, video: Video?, dismiss: () -> Unit) {
    val settings by app.store.settings.state.collectAsState()
    val nearby by app.near.devices.collectAsState()
    val scope = rememberCoroutineScope()
    var devices by remember { mutableStateOf<List<ConnectDevice>?>(null) }
    var remote by remember { mutableStateOf<ConnectDevice?>(null) }
    var problem by remember { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }
    LaunchedEffect(settings.server) {
        if (settings.server.isBlank()) { devices = emptyList(); return@LaunchedEffect }
        try {
            devices = app.sync.connectRequest("devices", settings = settings).at("devices").arr.mapNotNull {
                val id = it.at("id").str ?: return@mapNotNull null
                if (id == app.near.myId()) return@mapNotNull null
                ConnectDevice(id, it.at("name").str ?: "Hikari", it.at("now.id").str?.takeIf(videoId::matches),
                    it.at("now.position").long ?: 0)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            problem = "Could not reach the Hikari server."
        }
    }
    fun send(device: ConnectDevice, type: String, offset: Int = 0, separate: Boolean = false) {
        if (type == "play" && video == null) return
        scope.launch {
            sending = true
            problem = ""
            try {
                val here = video != null && app.playback.video?.id == video.id
                val body = buildJsonObject {
                    put("to", device.id)
                    put("from", app.near.myName())
                    put("cmd", buildJsonObject {
                        put("type", if (type == "here") "stop" else type)
                        if (type == "play" && video != null) {
                            put("id", video.id)
                            put("t", if (here) app.player.state.value.positionMs / 1000 else 0)
                            if (here) putJsonArray("queue") {
                                app.playback.queue.asSequence().map { it.id }.filter(videoId::matches)
                                    .take(100).forEach { add(it) }
                            }
                        }
                        if (type == "seek") put("d", offset)
                    })
                }
                app.sync.connectRequest("send", body, settings)
                if (type == "here") {
                    val id = device.video ?: return@launch
                    app.playback.open(Video(id, ""), startSec = device.position)
                    app.go(Screen.Watch(id))
                    dismiss()
                    return@launch
                }
                if (type != "play") return@launch
                if (here && !separate && app.playback.video?.id == video?.id) app.player.pause()
                remote = device
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                problem = "Could not send playback to ${device.name}."
            } finally {
                sending = false
            }
        }
    }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text("Hikari Connect") },
        text = {
            val target = remote
            Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                if (problem.isNotEmpty()) Text(problem)
                if (settings.server.isNotBlank() && !settings.connectReceive) {
                    TextButton(onClick = { app.store.settings.update { it.copy(connectReceive = true) } }) { Text("Receive on this device") }
                }
                if (app.near.available && !settings.nearby) {
                    TextButton(onClick = { app.store.settings.update { it.copy(nearby = true) } }) { Text("Find nearby devices") }
                }
                if (target != null) {
                    Text("Playing on ${target.name}")
                    TextButton(enabled = !sending, onClick = { send(target, "toggle") }) { Text("Play / pause") }
                    TextButton(enabled = !sending, onClick = { send(target, "seek", -10) }) { Text("Back 10 seconds") }
                    TextButton(enabled = !sending, onClick = { send(target, "seek", 10) }) { Text("Forward 10 seconds") }
                } else if (devices == null && problem.isEmpty()) {
                    Text("Looking for Hikari devices…")
                } else {
                    for (device in devices.orEmpty()) {
                        Text(device.name)
                        if (video != null) {
                            Button(enabled = !sending, onClick = { send(device, "play") }) { Text("Move to device") }
                            TextButton(enabled = !sending, onClick = { send(device, "play", separate = true) }) { Text("Watch separately") }
                        }
                        if (device.video != null) TextButton(enabled = !sending, onClick = { send(device, "here") }) { Text("Move here") }
                    }
                    for (device in nearby.filterNot { near -> devices.orEmpty().any { it.id == near.id } }) {
                        Text(device.name)
                        if (video != null) {
                            Button(onClick = { app.near.sendVideo(device, video, app.player.state.value.positionMs); dismiss() }) { Text("Move to device") }
                            TextButton(onClick = { app.near.sendVideo(device, video, app.player.state.value.positionMs, move = false); dismiss() }) { Text("Watch separately") }
                        }
                        if (device.now != null) TextButton(onClick = { app.near.takeOver(device); dismiss() }) { Text("Move here") }
                    }
                    if (devices?.isEmpty() == true && nearby.isEmpty()) {
                        Text("Open Hikari on another device and enable reception or nearby devices.")
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = dismiss) { Text(tr("Close")) } },
    )
}
