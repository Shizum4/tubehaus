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
    /** every list kept on this device */
    data object Playlists : Screen
    data class Search(val query: String = "") : Screen
    data class Watch(val id: String) : Screen
    data class Channel(val id: String, val name: String = "") : Screen
    data class Playlist(val id: String, val title: String = "") : Screen
    /** a list kept on this device: "wl", "likes" or one of your playlists (HP...) */
    data class Local(val key: String) : Screen
    /** the subscribed channels, to remove some or all */
    data object ManageSubs : Screen
    data object SubsDirectory : Screen
    /** videos saved on this device */
    data object Downloads : Screen
    /** one of YouTube's topic pages (TOPICS): Music, Live, News... */
    data class Topic(val key: String) : Screen
    /** the music tab: search, recent songs, albums and artists */
    data object Music : Screen
    /** what is playing as music: the cover, the lyrics, the queue */
    data object NowPlaying : Screen
    data class Album(val id: String, val title: String = "") : Screen
    data class Artist(val id: String, val name: String = "") : Screen
    /** one category of Settings ("display", "player"...); a search through all of them when [query] is set */
    data class SettingsPage(val key: String) : Screen
    /** Settings → Wellbeing: watch time by day, channel and month */
    data object Stats : Screen
}

/** the screens a tab opens: going to one starts over from it (Music and Live are tabs at the top on phones) */
val TABS = listOf(Screen.Home, Screen.Shorts, Screen.Subs, Screen.Library, Screen.Music, Screen.Instagram, Screen.Live, Screen.Community) + TOP_TOPICS.map { Screen.Topic(it) }

/** [parent]: the app's first window, when this is another one (a video opened with a middle click) */
class AppState(val platform: Platform, val store: Store, private val parent: AppState? = null) {
    /** another window of the app: the library is the first one's, the start-up things (updates, sync, who is watching) are left to it */
    val extra get() = parent != null
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    init {
        if (parent == null) store.onVideoLike = { video, on -> platform.youtubeVote(this, video, on) }
    }
    /** F5: bumped to build the page again, which loads it afresh */
    val reload = androidx.compose.runtime.mutableIntStateOf(0)
    val stack = mutableStateListOf<Screen>(if (store.settings.value.homeOff) Screen.Subs else Screen.Home)
    private val homeRoot: Screen get() = if (store.settings.value.homeOff) Screen.Subs else Screen.Home
    val current: Screen get() = stack.last()
    val translations = CommentTranslations()
    init {
        // the YouTube visitor identity is kept with the app's data (never in backups or exports)
        InnerTube.identityFile = platform.dataDir / "identity.json"
        Remote.clientsFile = platform.dataDir / "clients.json"
        Remote.restoreClients()
    }

    @Volatile private var filling = false

    /**
     * Subscriptions imported from Google Takeout and other apps come without channel pictures
     * (and some without names): look each one up, four at a time.
     */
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

    /** full screen on a wide screen: the comments beside the video */
    var fsComments by mutableStateOf(false)
    /** Home shows things outside what you usually watch */
    var discover by mutableStateOf(false)

    /** the library shared with a TubeHaus server, when one is connected in Settings */
    val sync: app.tubehaus.data.ServerSync by lazy { parent?.sync ?: app.tubehaus.data.ServerSync(store, scope, platform.online, onReconnect = { playback.saveCurrentPosition() }) { checkForUpdates() } }

    /** a newer version to offer, found by [checkForUpdates] */
    var update by mutableStateOf<Remote.Release?>(null)
    var updateDialogOpen by mutableStateOf(false)
    var queueOpen by mutableStateOf(false)
    /** where Home was scrolled to: back from a video it is still there */
    val homeGrid = androidx.compose.foundation.lazy.grid.LazyGridState()
    val homeList = androidx.compose.foundation.lazy.LazyListState()
    var playerLocked by mutableStateOf(false)

    /** each time the app opens or syncs (at most every 30 seconds) unless [now]; [quiet]: say nothing when there is nothing new */
    private var updateCheck: kotlinx.coroutines.Job? = null

    fun checkForUpdates(now: Boolean = false, quiet: Boolean = true) {
        val set = store.settings.value
        // iOS: installed by hand (Sideloadly, AltStore), so a newer version opens its release page; the engine's fixes come here too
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

    /** a Wellbeing reminder on screen (a break, today's amount) */
    var reminder by mutableStateOf<String?>(null)

    /** the release notes on screen (WhatsNewDialog); empty while they load */
    var whatsNew by mutableStateOf<List<Remote.Notes>?>(null)

    /** Settings → What's new: the last few versions */
    fun showWhatsNew() {
        whatsNew = emptyList()
        scope.launch {
            val all = Remote.hikariRelease(platform.appVersion, store.settings.value.server, includeCurrent = true)?.let { listOf(Remote.Notes(it.version, it.notes)) }
            if (all == null) { whatsNew = null; toast("Couldn’t reach the Hikari release feed"); return@launch }
            whatsNew = all.filter { !Remote.newer(it.version, platform.appVersion) }.take(6).ifEmpty { null }
        }
    }

    /**
     * Once after an update: what changed since the version opened before (only this one's when
     * that's unknown, coming from 0.5.14 or older). Not on a new install, and only with the update
     * check on, which is what lets the app look at GitHub.
     */
    fun whatsNewAfterUpdate() {
        val s = store.settings.value
        if (s.seenVersion == platform.appVersion) return
        val used = s.welcomed || store.lib.value.subs.isNotEmpty()
        if (!used || !s.checkUpdates || (s.seenVersion.isNotEmpty() && !Remote.newer(platform.appVersion, s.seenVersion))) {
            store.settings.update { it.copy(seenVersion = platform.appVersion) }
            return
        }
        scope.launch {
            // no answer from GitHub: try again next time the app opens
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
    /** the player in use: this device's own, or a TV's while casting */
    val player by lazy { SwitchPlayer(platform.player, scope) }
    /** Hikari Connect: the shared playback session with the other screens on this server */
    val connect by lazy { HikariConnect(this) }
    val casting by lazy { Casting(this) }
    val playback = Playback(this)
    /** videos saved to watch without internet */
    val offline by lazy { Offline(this) }
    val snackbar = SnackbarHostState()

    var fullscreen by mutableStateOf(false)
    /** Android picture-in-picture: only the video is drawn */
    var pip by mutableStateOf(false)
    /** the Shorts screen's keys while it is open (up and down change the Short) */
    var shortsKeys: ((androidx.compose.ui.input.key.Key) -> Boolean)? = null

    /** Shorts are hidden everywhere: by their own switch or by calm mode */
    val noShorts: Boolean get() = true

    /** how the last page change went, for its animation: 1 forward, -1 back, 0 to a tab */
    var lastMove = 0
    /** counts taps on the tab that is already open: its list goes back to the top (Refreshable) */
    var reselect by androidx.compose.runtime.mutableIntStateOf(0)
        private set
    /** counts presses of the Home key (desktop): the page's list goes back to the top, without reloading */
    var homeKey by androidx.compose.runtime.mutableIntStateOf(0)

    /** the pages Back left, newest last: Forward opens them again; going anywhere else forgets them */
    val ahead = mutableStateListOf<Screen>()

    /** there is a page to go back to (the side menu's Back button) */
    val canBack: Boolean get() = stack.size > 1 || stack.lastOrNull() != homeRoot

    fun forward(): Boolean {
        if (fullscreen || ahead.isEmpty()) return false
        val s = ahead.removeAt(ahead.size - 1)
        lastMove = 1
        // a video that was closed meanwhile is opened again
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
        // opening the video that is already open just returns to it
        if (s is Screen.Watch) stack.removeAll { it is Screen.Watch }
        stack.add(s)
    }

    /** false when there is nowhere to go back to (the app may close) */
    /** the TV's pages: Back first moves to the menu, and on Home asks to be pressed again (TvApp) */
    var tvBack: (() -> Boolean)? = null
    /** what's open on the page in front (a panel, lyrics...): Back closes the newest one first; see BackHook */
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

    /** the TV has asked "Who's watching?" since it opened (or there is only one person) */
    var whoAsked by mutableStateOf(parent != null)

    /** the list of chapters is open (kept here, not in the player's controls: they hide while the video plays) */
    var chaptersOpen by mutableStateOf(false)

    /** someone else uses the app now: their library, recommendations, settings and server login */
    fun switchPerson(id: String) {
        if (id == store.people.value.current) return
        playback.close()
        store.switchPerson(id)
        sync.personChanged()
        stack.clear(); stack.add(homeRoot)
        sync.refreshSoon()
    }

    /** a Short opened from a list: the Shorts player starts on it (then goes on with others) */
    var shortFirst: Video? = null

    fun watch(v: Video, queue: List<Video> = emptyList(), title: String? = null, all: List<Video>? = null) {
        // a middle click: in a window of its own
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

    /** a downloader app (YTDLnis, Seal) takes the link; without one, say which to get */
    fun download(v: Video) {
        if (v.short) return
        if (!platform.externalDownload("https://www.youtube.com/watch?v=${v.id}")) toast(tr("Install YTDLnis or Seal to download videos"))
    }

    /** A link in a description or a post: YouTube's own (videos, channels, playlists, #tags) open here, the rest in the browser. */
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

    /** a short message at the bottom; a newer one replaces the one showing (quick key presses don't queue up, #107) */
    private var toastJob: kotlinx.coroutines.Job? = null
    fun toast(msg: String) {
        // cancelling the last one takes it off the screen, or out of the queue if it hasn't shown yet
        toastJob?.cancel()
        toastJob = scope.launch { snackbar.showSnackbar(msg) }
    }

}
