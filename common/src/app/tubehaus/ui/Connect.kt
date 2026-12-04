package app.tubehaus.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.tubehaus.data.Settings
import app.tubehaus.engine.Video
import app.tubehaus.engine.arr
import app.tubehaus.engine.at
import app.tubehaus.engine.bool
import app.tubehaus.engine.long
import app.tubehaus.engine.str
import app.tubehaus.engine.urlEncode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlin.math.abs
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.TimeSource

data class ConnectDevice(val id: String, val name: String)
data class ConnectState(val id: String, val position: Long, val playing: Boolean, val duration: Long = 0, val next: String? = null)

private val connectVideoId = Regex("[A-Za-z0-9_-]{11}")

class HikariConnect(private val app: AppState) {
    var devices by mutableStateOf<List<ConnectDevice>>(emptyList()); private set
    var active by mutableStateOf<String?>(null); private set
    var separate by mutableStateOf(false); private set
    var state by mutableStateOf<ConnectState?>(null); private set
    var problem by mutableStateOf(""); private set
    private data class Pending(val kind: String, val before: ConnectState, val shown: ConnectState,
                               val started: TimeSource.Monotonic.ValueTimeMark)
    private var pending: Pending? = null
    private val requests = Mutex()
    private var connected by mutableStateOf(false)
    private var claim = 0L
    private var seenAt = TimeSource.Monotonic.markNow()

    init {
        app.player.control = ::control
    }

    val myId get() = app.near.myId()
    val following get() = connected && !separate && active != null && active != myId
    fun nameOf(id: String?) = devices.firstOrNull { it.id == id }?.name ?: tr("another device")

    private fun remote(): PlayerState? {
        val authoritative = state?.takeIf { following } ?: return null
        val estimate = pending?.takeIf { it.started.elapsedNow().inWholeMilliseconds < 8000 }
        val s = estimate?.shown ?: authoritative
        val clock = estimate?.started ?: seenAt
        val pos = if (s.playing) s.position + clock.elapsedNow().inWholeMilliseconds else s.position
        return PlayerState(videoId = s.id, playing = s.playing, positionMs = pos,
            durationMs = s.duration.takeIf { it > 0 } ?: ((app.playback.video?.lengthSec ?: 0) * 1000L))
    }

    fun control(action: String, position: Long = 0): Boolean {
        val to = active?.takeIf { following } ?: return false
        val base = state ?: return false
        val current = remote() ?: return false
        val shown = base.copy(position = current.positionMs, playing = current.playing).let {
            when (action) {
                "pause" -> it.copy(playing = false)
                "play" -> it.copy(playing = true)
                "seek" -> it.copy(position = position)
                "previous" -> it.copy(position = 0)
                "next" -> it.copy(position = 0)
                else -> it
            }
        }
        val change = Pending(action, base, shown, TimeSource.Monotonic.markNow())
        pending = change
        app.player.refreshMirror()
        send(to, action, change) {
            if (action == "seek") put("position", position / 1000)
        }
        return true
    }

    fun open(v: Video, queue: List<Video>, startSec: Long?): Boolean {
        val to = active?.takeIf { following && connectVideoId.matches(v.id) } ?: return false
        send(to, "open") {
            put("id", v.id)
            put("position", startSec ?: app.store.position(v.id) ?: 0L)
            putJsonArray("queue") { queue.take(100).forEach { add(it.id) } }
        }
        return true
    }

    fun moveTo(to: String) = send(to, "transfer")
    fun watchSeparately(on: Boolean) = send(null, "mode") { put("separate", on) }

    private fun send(to: String?, action: String, change: Pending? = null, fields: JsonObjectBuilder.() -> Unit = {}) {
        val settings = app.store.settings.value
        app.scope.launch {
            try {
                requests.withLock { app.sync.connectRequest("send", buildJsonObject {
                    put("from", myId)
                    if (to != null) put("to", to)
                    put("cmd", buildJsonObject { put("type", action); fields() })
                }, settings) }
                problem = ""
            } catch (c: CancellationException) {
                throw c
            } catch (_: Exception) {
                if (change != null && pending === change) {
                    pending = null
                    app.player.refreshMirror()
                }
                problem = tr("Could not reach the Hikari playback session.")
            }
        }
    }

    suspend fun run(settings: Settings) = coroutineScope {
        val id = myId
        launch { publish(id, settings) }
        var rev = -1L
        try {
            while (isActive) {
                if (!app.sync.foreground || !app.platform.online.value) {
                    disconnect()
                    rev = -1L
                    delay(1500)
                    continue
                }
                try {
                    val query = "wait?id=${urlEncode(id)}&since=$rev&name=${urlEncode(app.near.myName())}" +
                        "&tv=${if (app.platform.tv) 1 else 0}&shared=1"
                    val r = app.sync.connectRequest(query, settings = settings)
                    rev = r.at("seq").long ?: error("Missing playback revision")
                    if (app.sync.foreground) merge(r)
                } catch (c: CancellationException) {
                    throw c
                } catch (_: Exception) {
                    disconnect()
                    rev = -1L
                    delay(2000)
                }
            }
        } finally {
            disconnect()
        }
    }

    private fun disconnect() {
        pending = null
        connected = false
        active = null
        state = null
        devices = emptyList()
        app.player.mirror = null
    }

    private suspend fun publish(id: String, settings: Settings) {
        var sent: List<Any?>? = null
        while (kotlinx.coroutines.currentCoroutineContext().isActive) {
            delay(750)
            if (!connected || following || !app.sync.foreground) {
                sent = null
                continue
            }
            val video = app.playback.video?.id?.takeIf(connectVideoId::matches)
            val local = app.player.local.state.value
            if (app.playback.loading || (video != null && local.videoId != video)) continue
            if (video == null && active != id) continue
            val upcoming = app.playback.queue.map { it.id }.take(100)
            val position = local.positionMs / 1000
            val key = listOf(claim, video, local.durationMs / 1000, app.playback.next?.id, local.playing, if (local.playing) position / 3 else position, upcoming)
            if (key == sent) continue
            try {
                app.sync.connectRequest("send", buildJsonObject {
                    put("id", id)
                    put("claim", claim)
                    put("state", buildJsonObject {
                        if (video != null) put("id", video)
                        put("position", position)
                        put("playing", video != null && local.playing)
                        put("duration", local.durationMs / 1000)
                        app.playback.next?.id?.let { put("next", it) }
                    })
                    putJsonArray("queue") { upcoming.forEach { add(it) } }
                }, settings)
                sent = key
            } catch (c: CancellationException) {
                throw c
            } catch (_: Exception) {
                sent = null
            }
        }
    }

    private fun merge(r: JsonElement) {
        val wasFollowing = following
        val oldClaim = claim
        val newClaim = r.at("claim").long ?: 0L
        val st = r.at("state")
        val remoteId = st.at("id").str?.takeIf(connectVideoId::matches)
        val nextState = remoteId?.let { ConnectState(it, (st.at("position").long ?: 0L) * 1000, st.at("playing").bool,
            (st.at("duration").long ?: 0L) * 1000, st.at("next").str) }
        val upcoming = r.at("queue").arr.mapNotNull { it.str }
        devices = r.at("devices").arr.mapNotNull {
            if (!it.at("shared").bool) return@mapNotNull null
            val id = it.at("id").str ?: return@mapNotNull null
            ConnectDevice(id, it.at("name").str ?: "Hikari")
        }
        connected = true
        active = r.at("active").str
        separate = r.at("separate").bool
        state = nextState
        claim = newClaim
        seenAt = TimeSource.Monotonic.markNow()

        pending?.let { change ->
            if (!following || newClaim != oldClaim || nextState == null || nextState.id != change.before.id ||
                when (change.kind) {
                    "play", "pause" -> nextState.playing == change.shown.playing && nextState.playing != change.before.playing
                    "seek", "previous" -> abs(nextState.position - change.shown.position) < 2000
                    else -> false
                }) pending = null
        }
        app.player.mirror = if (following) ::remote else null
        if (following && nextState != null) {
            val video = app.playback.video?.takeIf { it.id == nextState.id } ?: Video(nextState.id, "")
            app.playback.showRemote(video, (upcoming + listOfNotNull(nextState.next)).distinct()
                .filter { it != nextState.id }.map { Video(it, "") })
        } else if (active == myId && !separate && newClaim != oldClaim && nextState != null) {
            show(nextState, upcoming, autoplay = nextState.playing)
        } else if (wasFollowing && nextState != null) {
            show(nextState, upcoming, autoplay = false)
        }
        for (c in r.at("cmds").arr) {
            when (c.at("type").str) {
                "open" -> {
                    val id = c.at("id").str?.takeIf(connectVideoId::matches) ?: continue
                    show(ConnectState(id, (c.at("position").long ?: 0L) * 1000, true),
                        c.at("queue").arr.mapNotNull { it.str }, autoplay = true)
                }
                "play" -> app.player.local.play()
                "pause" -> app.player.local.pause()
                "next" -> app.playback.skipNext()
                "previous" -> app.playback.previous()
                "seek" -> app.player.local.seekTo((c.at("position").long ?: 0L) * 1000)
            }
        }
    }

    private fun show(s: ConnectState, upcoming: List<String>, autoplay: Boolean) {
        val known = (app.playback.queue + listOfNotNull(app.playback.video)).associateBy { it.id }
        app.playback.openShared(known[s.id] ?: Video(s.id, ""),
            upcoming.filter { it != s.id }.map { known[it] ?: Video(it, "") }, s.position / 1000, autoplay)
    }
}
