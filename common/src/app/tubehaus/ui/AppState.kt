package app.tubehaus.ui

import kotlin.concurrent.Volatile
import app.tubehaus.engine.Sys
import app.tubehaus.engine.YouTube
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.tubehaus.data.Store
import app.tubehaus.engine.InnerTube
import app.tubehaus.engine.Remote
import app.tubehaus.engine.Video
import app.tubehaus.engine.urlDecode
import app.tubehaus.rec.Feed
import app.tubehaus.rec.Recommender
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

sealed interface Screen {
    data object Home : Screen
    data object Shorts : Screen
    data object Instagram : Screen
    data object Live : Screen
    data object Community : Screen
    data object Subs : Screen
    data object Notifications : Screen
    data object Library : Screen
    data object Settings : Screen
    data object Learned : Screen
    data object History : Screen
    data object Playlists : Screen
    data class Search(val query: String = "") : Screen
    data class Watch(val id: String) : Screen
    data class Channel(val id: String, val name: String = "") : Screen
    data class Playlist(val id: String, val title: String = "") : Screen
    data class Local(val key: String) : Screen
    data object ManageSubs : Screen
    data object SubsDirectory : Screen
    data object Downloads : Screen
    data class Topic(val key: String) : Screen
    data object Music : Screen
    data object NowPlaying : Screen
    data class Album(val id: String, val title: String = "") : Screen
    data class Artist(val id: String, val name: String = "") : Screen
    data class SettingsPage(val key: String) : Screen
    data object Stats : Screen
}

val TABS = listOf(Screen.Home, Screen.Shorts, Screen.Subs, Screen.Library, Screen.Music, Screen.Instagram, Screen.Live, Screen.Community) + TOP_TOPICS.map { Screen.Topic(it) }

class AppState(val platform: Platform, val store: Store, private val parent: AppState? = null) {
    val extra get() = parent != null
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    init {
        if (parent == null) store.onVideoLike = { video, on -> platform.youtubeVote(this, video, on) }
    }
    val reload = androidx.compose.runtime.mutableIntStateOf(0)
    val stack = mutableStateListOf<Screen>(if (store.settings.value.homeOff) Screen.Subs else Screen.Home)
    private val homeRoot: Screen get() = if (store.settings.value.homeOff) Screen.Subs else Screen.Home
    val current: Screen get() = stack.last()
    val translations = CommentTranslations()
    init {
        InnerTube.identityFile = platform.dataDir / "identity.json"
        Remote.clientsFile = platform.dataDir / "clients.json"
        Remote.restoreClients()
    }

    @Volatile private var filling = false

    fun fillSubInfo() {
        if (filling) return
        val missing = store.lib.value.subs.filter { (cid, s) -> s.thumb.isEmpty() || s.name.isEmpty() || s.name == cid }.keys.take(500)
        if (missing.isEmpty()) return
        filling = true
        scope.launch {
            try {
                val gate = kotlinx.coroutines.sync.Semaphore(4)
                kotlinx.coroutines.coroutineScope {
                    for (cid in missing) launch {
                        gate.acquire()
                        try {
                            val c = YouTube.channel(cid)
                            store.updateSub(cid, c.name, c.avatar)
                        } catch (_: Exception) {
                        } finally { gate.release() }
                    }
                }
            } finally { filling = false }
        }
    }

    var fsComments by mutableStateOf(false)
    var discover by mutableStateOf(false)

    val sync: app.tubehaus.data.ServerSync by lazy { parent?.sync ?: app.tubehaus.data.ServerSync(store, scope, platform.online, onReconnect = { playback.saveCurrentPosition() }) { checkForUpdates() } }

    var update by mutableStateOf<Remote.Release?>(null)
    var updateDialogOpen by mutableStateOf(false)
    var queueOpen by mutableStateOf(false)
    val homeGrid = androidx.compose.foundation.lazy.grid.LazyGridState()
    val homeList = androidx.compose.foundation.lazy.LazyListState()
    var playerLocked by mutableStateOf(false)

    private var updateCheck: kotlinx.coroutines.Job? = null

    fun checkForUpdates(now: Boolean = false, quiet: Boolean = true) {
        val set = store.settings.value
        if (!platform.online.value || updateCheck?.isActive == true) return
        if (!now && (!set.checkUpdates || Sys.nowMs() - set.checkedAt < 30_000L)) return
        updateCheck = scope.launch {
            store.settings.update { it.copy(checkedAt = Sys.nowMs()) }
            val r = Remote.hikariRelease(platform.appVersion, store.settings.value.server)
            if (r != null && (now || r.version != store.settings.value.skipVersion)) {
                update = r
                if (now) updateDialogOpen = true
            }
            else if (!quiet) toast("No Hikari update found")
        }
    }

    var reminder by mutableStateOf<String?>(null)

    var whatsNew by mutableStateOf<List<Remote.Notes>?>(null)

    fun showWhatsNew() {
        whatsNew = emptyList()
        scope.launch {
            val all = Remote.hikariRelease(platform.appVersion, store.settings.value.server, includeCurrent = true)?.let { listOf(Remote.Notes(it.version, it.notes)) }
            if (all == null) { whatsNew = null; toast("Couldn’t reach the Hikari release feed"); return@launch }
            whatsNew = all.filter { !Remote.newer(it.version, platform.appVersion) }.take(6).ifEmpty { null }
        }
    }

    fun whatsNewAfterUpdate() {
        val s = store.settings.value
        if (s.seenVersion == platform.appVersion) return
        val used = s.welcomed || store.lib.value.subs.isNotEmpty()
        if (!used || !s.checkUpdates || (s.seenVersion.isNotEmpty() && !Remote.newer(platform.appVersion, s.seenVersion))) {
            store.settings.update { it.copy(seenVersion = platform.appVersion) }
            return
        }
        scope.launch {
            val all = Remote.hikariRelease(platform.appVersion, store.settings.value.server, includeCurrent = true)?.let { listOf(Remote.Notes(it.version, it.notes)) } ?: return@launch
            store.settings.update { it.copy(seenVersion = platform.appVersion) }
            val since = s.seenVersion
            val list = all.filter { !Remote.newer(it.version, platform.appVersion) && (if (since.isEmpty()) it.version == platform.appVersion else Remote.newer(it.version, since)) }.take(5)
            if (list.isNotEmpty()) whatsNew = list
        }
    }

    val feed = Feed(store)
    val rec = Recommender(store, feed)
    val near by lazy { NearbyHub(this) }
    val player by lazy { SwitchPlayer(platform.player, scope) }
    val connect by lazy { HikariConnect(this) }
    val casting by lazy { Casting(this) }
    val playback = Playback(this)
    val offline by lazy { Offline(this) }
    val snackbar = SnackbarHostState()

    var fullscreen by mutableStateOf(false)
    var pip by mutableStateOf(false)
    var shortsKeys: ((androidx.compose.ui.input.key.Key) -> Boolean)? = null

    val noShorts: Boolean get() = true

    var lastMove = 0
    var reselect by androidx.compose.runtime.mutableIntStateOf(0)
        private set
    var homeKey by androidx.compose.runtime.mutableIntStateOf(0)

    val ahead = mutableStateListOf<Screen>()

    val canBack: Boolean get() = stack.size > 1 || stack.lastOrNull() != homeRoot

    fun forward(): Boolean {
        if (fullscreen || ahead.isEmpty()) return false
        val s = ahead.removeAt(ahead.size - 1)
        lastMove = 1
        if (s is Screen.Watch && playback.video?.id != s.id) playback.open(Video(s.id, ""))
        if (s is Screen.Watch) stack.removeAll { it is Screen.Watch }
        stack.add(s)
        return true
    }

    fun go(s: Screen) {
        if (s == Screen.Shorts) return
        ahead.clear()
        if (s in TABS) {
            if (stack.size == 1 && stack[0] == s) { reselect++; return }
            lastMove = 0
            stack.clear(); stack.add(s)
            return
        }
        lastMove = 1
        if (s is Screen.Watch) stack.removeAll { it is Screen.Watch }
        stack.add(s)
    }

    var tvBack: (() -> Boolean)? = null
    val backHooks = mutableListOf<() -> Boolean>()

    fun back(hooks: Boolean = true): Boolean {
        if (hooks) {
            for (h in backHooks.toList().asReversed()) if (h()) return true
            tvBack?.let { if (it()) return true }
        }
        if (chaptersOpen) { chaptersOpen = false; return true }
        if (playerLocked) { playerLocked = false; return true }
        if (fullscreen) { setFull(false); return true }
        if (stack.size > 1) { lastMove = -1; ahead.add(stack.removeAt(stack.size - 1)); return true }
        if (stack.last() != homeRoot) { lastMove = 0; stack[0] = homeRoot; return true }
        return false
    }

    fun setFull(on: Boolean) {
        if (!on) playerLocked = false
        fullscreen = on
        platform.setFullscreen(on)
    }

    var whoAsked by mutableStateOf(parent != null)

    var chaptersOpen by mutableStateOf(false)

    fun switchPerson(id: String) {
        if (id == store.people.value.current) return
        playback.close()
        store.switchPerson(id)
        sync.personChanged()
        stack.clear(); stack.add(homeRoot)
        sync.refreshSoon()
    }

    var shortFirst: Video? = null

    fun watch(v: Video, queue: List<Video> = emptyList(), title: String? = null, all: List<Video>? = null) {
        if (NewWindow.next && !v.short) { NewWindow.next = false; if (platform.newWindow(v, queue)) return }
        if (v.short) return
        val upcoming = queue.filterNot { it.short }
        if (connect.open(v, upcoming.ifEmpty { if (playback.ownQueue) playback.queue else emptyList() }, null)) {
            playback.video?.let { go(Screen.Watch(it.id)) }
            return
        }
        playback.open(v, upcoming, title = title, all = all?.filterNot { it.short })
        go(Screen.Watch(v.id))
    }

    fun download(v: Video) {
        if (v.short) return
        if (!platform.externalDownload("https://www.youtube.com/watch?v=${v.id}")) toast(tr("Install YTDLnis or Seal to download videos"))
    }

    fun openLink(url: String) {
        val u = if (url.startsWith("www.")) "https://$url" else url
        if (!Regex("^https?://([\\w-]+\\.)?(youtube\\.com|youtu\\.be)/", RegexOption.IGNORE_CASE).containsMatchIn(u)) {
            platform.openExternal(u); return
        }
        if ("/shorts/" in u) return
        Regex("/hashtag/([^/?#]+)").find(u)?.let { go(Screen.Search("#" + urlDecode(it.groupValues[1]))); return }
        scope.launch {
            val r = runCatching { YouTube.resolve(u) }.getOrNull()
            when (r?.first) {
                "video" -> watch(Video(r.second, ""))
                "playlist" -> go(Screen.Playlist(r.second))
                "channel" -> go(Screen.Channel(r.second))
                else -> platform.openExternal(u)
            }
        }
    }

    fun share(title: String, url: String) {
        if (!platform.share(title, url)) toast(tr("Link copied"))
    }

    private var toastJob: kotlinx.coroutines.Job? = null
    fun toast(msg: String) {
        toastJob?.cancel()
        toastJob = scope.launch { snackbar.showSnackbar(msg) }
    }

}
