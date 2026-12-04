package app.tubehaus.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.tubehaus.data.Settings
import app.tubehaus.engine.arr
import app.tubehaus.engine.at
import app.tubehaus.engine.bool
import app.tubehaus.engine.str
import app.tubehaus.engine.urlEncode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal data class NavigationTab(
    val id: String, val label: String, val screen: Screen, val icon: Symbol,
    val provider: Boolean = false,
    val enabled: (Settings) -> Boolean = { true },
    val toggle: ((Settings, Boolean) -> Settings)? = null,
)

private val navigationTabs = listOf(
    NavigationTab("home", "Home", Screen.Home, Sym.Home),
    NavigationTab("subs", "Subscriptions", Screen.Subs, Sym.Subscriptions,
        enabled = { !it.hideSubscriptions }, toggle = { s, on -> s.copy(hideSubscriptions = !on) }),
    NavigationTab("music", "Music", Screen.Music, Sym.Music,
        enabled = { !it.hideMusicTab }, toggle = { s, on -> s.copy(hideMusicTab = !on) }),
    NavigationTab("library", "Library", Screen.Library, Sym.VideoLibrary),
    NavigationTab("live", "Live", Screen.Live, Sym.LiveTv, true,
        { it.twitchEnabled }, { s, on -> s.copy(twitchEnabled = on) }),
    NavigationTab("shorts", "Shorts", Screen.Instagram, Sym.Bolt, true,
        { it.instagramEnabled }, { s, on -> s.copy(instagramEnabled = on) }),
    NavigationTab("community", "Community", Screen.Community, Sym.Comment, true,
        { it.communityEnabled }, { s, on -> s.copy(communityEnabled = on) }),
)

internal fun orderedTabs(settings: Settings) = (settings.tabOrder + navigationTabs.map { it.id })
    .distinct().mapNotNull { id -> navigationTabs.firstOrNull { it.id == id } }

@Composable
internal fun NavigationSettings(settings: Settings, update: ((Settings) -> Settings) -> Unit) {
    val tabs = orderedTabs(settings)
    Column(Modifier.padding(horizontal = 12.dp)) {
        for ((i, tab) in tabs.withIndex()) {
            val label = tr(tab.label)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(label)
                    if (tab.toggle == null) Text("Always shown", style = MaterialTheme.typography.bodySmall)
                }
                if (tab.toggle != null) Switch(tab.enabled(settings), { on -> update { tab.toggle.invoke(it, on) } },
                    Modifier.semantics { contentDescription = "Show $label" })
                for ((delta, arrow) in listOf(-1 to "↑", 1 to "↓")) {
                    val direction = if (delta < 0) "up" else "down"
                    TextButton(enabled = i + delta in tabs.indices,
                        modifier = Modifier.semantics { contentDescription = "Move $label $direction" },
                        onClick = {
                            update { latest ->
                                val ids = orderedTabs(latest).map { it.id }.toMutableList()
                                val from = ids.indexOf(tab.id)
                                val to = from + delta
                                if (to in ids.indices) ids.add(to, ids.removeAt(from))
                                latest.copy(tabOrder = ids)
                            }
                        }) { Text(arrow) }
                }
            }
        }
    }
}

private val twitchLogin = Regex("[a-z0-9_]{2,25}")
private fun twitchHome(login: String) = "https://www.twitch.tv/$login"

@Composable
internal fun SavedTwitchSubscriptions(app: AppState) {
    val settings by app.store.settings.state.collectAsState()
    if (!settings.twitchEnabled || settings.kids) return
    var saved by remember(settings.server) { mutableStateOf(emptyList<String>()) }
    LaunchedEffect(settings.server) {
        if (settings.server.isEmpty()) return@LaunchedEffect
        try {
            saved = app.sync.providerRequest("twitch?saved=1").at("saved").arr.mapNotNull { it.str }.filter(twitchLogin::matches)
        } catch (c: CancellationException) {
            throw c
        } catch (_: Exception) { }
    }
    Column(Modifier.padding(horizontal = 12.dp)) {
        TextButton(onClick = { app.go(Screen.Live) }) { Text("Saved Twitch streamers") }
        if (saved.isNotEmpty()) androidx.compose.foundation.lazy.LazyRow {
            items(saved) { login ->
                TextButton(onClick = { app.platform.openExternal(twitchHome(login)) }) { Text(login) }
            }
        }
    }
}

@Composable
internal fun TwitchScreen(app: AppState) {
    val settings by app.store.settings.state.collectAsState()
    var entered by remember { mutableStateOf("") }
    var query by remember { mutableStateOf("") }
    var game by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf<String?>(null) }
    var refresh by remember { mutableStateOf(0) }
    var data by remember { mutableStateOf<JsonElement?>(null) }
    var status by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    if (!settings.twitchEnabled || settings.kids) return
    if (settings.server.isEmpty()) {
        ProviderMessage("Connect to your Hikari PC in Settings → Your data to use Live.")
        return
    }
    LaunchedEffect(query, game, refresh, settings.server) {
        try {
            val result = app.sync.providerRequest("twitch?q=${urlEncode(query)}&game=${urlEncode(game)}")
            data = result
            status = result.at("error").str ?: if (!result.at("configured").bool)
                "Twitch discovery requires a client ID and secret on the Hikari PC. You can still save channels by name." else ""
        } catch (c: CancellationException) {
            throw c
        } catch (e: Exception) {
            status = e.message ?: "Unable to connect to the Hikari PC."
        }
    }
    val saved = data.at("saved").arr.mapNotNull { it.str }.filter(twitchLogin::matches)
    val channels = data.at("channels").arr.mapNotNull { item ->
        item.at("login").str?.takeIf(twitchLogin::matches)?.let { it to item }
    }.toMap()
    fun save(channel: String, on: Boolean) {
        if (!twitchLogin.matches(channel)) {
            status = "Enter a Twitch channel name."
            return
        }
        scope.launch {
            try {
                app.sync.providerRequest("twitch", buildJsonObject {
                    put("channel", channel)
                    put("save", on)
                })
                refresh++
            } catch (c: CancellationException) {
                throw c
            } catch (e: Exception) {
                status = e.message ?: "Unable to update saved streamers."
            }
        }
    }
    selected?.let { TwitchPlayer(app, it) { selected = null } }
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Text("Live", style = MaterialTheme.typography.headlineSmall)
            OutlinedTextField(entered, { entered = it.take(80) }, singleLine = true, label = { Text("Twitch channel") },
                modifier = Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { query = entered.trim(); game = ""; refresh++ }) { Text("Search") }
                TextButton(onClick = { save(entered.trim().lowercase(), true) }) { Text("Save channel") }
            }
            if (status.isNotEmpty()) Text(status)
            val categories = data.at("categories").arr
            if (game.isNotBlank()) TextButton(onClick = { game = ""; query = ""; entered = "" }) { Text("All categories") }
            if (categories.isNotEmpty()) androidx.compose.foundation.lazy.LazyRow {
                items(categories) { category ->
                    TextButton(onClick = { game = category.at("id").str.orEmpty(); query = "" }) {
                        Text(category.at("name").str.orEmpty())
                    }
                }
            }
            Text("Saved streamers", style = MaterialTheme.typography.titleMedium)
        }
        if (saved.isEmpty()) item { Text("No saved streamers yet.") }
        items(saved, key = { "saved:$it" }) { login ->
            TwitchRow(login, channels[login], true, { selected = login }) { save(login, false) }
        }
        item { Text(if (query.isEmpty()) "Discover" else "Search results", style = MaterialTheme.typography.titleMedium) }
        items(channels.keys.filterNot { it in saved }, key = { "channel:$it" }) { login ->
            TwitchRow(login, channels[login], false, { selected = login }) { save(login, true) }
        }
    }
}

@Composable
private fun TwitchRow(login: String, item: JsonElement?, saved: Boolean, watch: () -> Unit, toggle: () -> Unit) {
    Column {
        item.at("thumbnail").str?.let { Img(it, Modifier.fillMaxWidth().heightIn(min = 120.dp, max = 210.dp)) }
        Text(item.at("name").str ?: login, style = MaterialTheme.typography.titleSmall)
        val caption = listOfNotNull("Live".takeIf { item.at("live").bool }, item.at("title").str?.takeIf { it.isNotBlank() })
        if (caption.isNotEmpty()) Text(caption.joinToString(" · "), maxLines = 2)
        Row {
            if (item.at("live").bool) TextButton(onClick = watch) { Text("Watch") }
            TextButton(onClick = toggle) { Text(if (saved) "Remove" else "Save") }
        }
        HorizontalDivider()
    }
}

@Composable
private fun TwitchPlayer(app: AppState, channel: String, close: () -> Unit) {
    var url by remember(channel) { mutableStateOf("") }
    var status by remember(channel) { mutableStateOf("Connecting to Twitch…") }
    LaunchedEffect(channel) {
        try {
            url = app.sync.providerRequest("twitch/play?channel=${urlEncode(channel)}").at("url").str.orEmpty()
            status = if (url.isEmpty()) "This stream is unavailable." else ""
            if (url.isNotEmpty()) app.player.local.pause()
        } catch (c: CancellationException) { throw c }
        catch (e: Exception) { status = e.message ?: "Unable to play this stream." }
    }
    AlertDialog(onDismissRequest = close, title = { Text(channel) }, text = {
        if (url.isNotEmpty()) app.platform.providerVideo(url, Modifier.fillMaxWidth().heightIn(min = 170.dp, max = 340.dp), live = true) {
            url = ""
            status = "Twitch stopped playback."
        } else Text(status)
    }, confirmButton = { TextButton(onClick = close) { Text("Close") } })
}

@Composable
internal fun InstagramScreen(app: AppState) {
    val settings by app.store.settings.state.collectAsState()
    val scope = rememberCoroutineScope()
    var items by remember { mutableStateOf<List<JsonElement>>(emptyList()) }
    var reelLink by remember { mutableStateOf("") }
    var reelIndex by remember { mutableStateOf<Int?>(null) }
    var reelList by remember { mutableStateOf<List<JsonElement>>(emptyList()) }
    var hashtag by remember { mutableStateOf("") }
    var search by remember { mutableStateOf("") }
    var discovery by remember { mutableStateOf<List<JsonElement>>(emptyList()) }
    var discoverStatus by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }
    if (!settings.instagramEnabled || settings.kids) return
    if (settings.server.isEmpty()) {
        ProviderMessage("Connect to your Hikari PC in Settings → Your data to use the Instagram library.")
        return
    }
    suspend fun load() {
        items = app.sync.providerRequest("instagram").at("items").arr
    }
    fun run(action: suspend () -> Unit) = scope.launch {
        try { action() }
        catch (c: CancellationException) { throw c }
        catch (e: Exception) { status = e.message ?: "Unable to update the Instagram library." }
    }
    LaunchedEffect(settings.server) {
        try { load() }
        catch (c: CancellationException) { throw c }
        catch (e: Exception) { status = e.message ?: "Unable to load the Instagram library." }
    }
    LaunchedEffect(search, settings.server) {
        discoverStatus = "Loading Instagram…"
        try {
            val result = app.sync.providerRequest("instagram/discover?q=${urlEncode(search)}")
            discovery = result.at("items").arr
            discoverStatus = result.at("error").str ?: when {
                !result.at("configured").bool -> "Configure Meta discovery on the Hikari PC to browse Instagram."
                discovery.isEmpty() -> "No videos found for this hashtag."
                else -> ""
            }
        } catch (c: CancellationException) { throw c }
        catch (e: Exception) { discoverStatus = e.message ?: "Unable to load Instagram." }
    }
    val reels = items.filter { it.at("url").str.orEmpty().startsWith("https://www.instagram.com/reel/") }
    reelIndex?.let { index ->
        if (index in reelList.indices) ReelDialog(app, reelList, index) { reelIndex = null }
    }
    val groups = items.flatMap { it.at("groups").arr.mapNotNull { group -> group.str } }.distinct().sorted()
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Text("Shorts", style = MaterialTheme.typography.headlineSmall)
            OutlinedTextField(hashtag, { hashtag = it.take(60) }, singleLine = true,
                label = { Text("Search Instagram hashtags") }, modifier = Modifier.fillMaxWidth())
            Row {
                Button(onClick = { search = hashtag.trim() }) { Text("Search") }
                TextButton(onClick = { hashtag = ""; search = "" }) { Text("Discover") }
            }
            if (discoverStatus.isNotEmpty()) Text(discoverStatus)
        }
        items(discovery.size) { index ->
            val item = discovery[index]
            TextButton(onClick = { reelList = discovery; reelIndex = index }) {
                Text(item.at("title").str.orEmpty(), maxLines = 3)
            }
        }
        item {
            Text("Instagram library", style = MaterialTheme.typography.titleMedium)
            OutlinedTextField(reelLink, { reelLink = it.take(300) }, singleLine = true,
                label = { Text("Instagram reel link") }, modifier = Modifier.fillMaxWidth())
            TextButton(enabled = reelLink.isNotBlank(), onClick = {
                val link = reelLink
                run {
                    app.sync.providerRequest("instagram", buildJsonObject {
                        put("action", "save")
                        put("url", link)
                    })
                    reelLink = ""
                    load()
                    status = ""
                }
            }) { Text("Save reel") }
            TextButton(onClick = {
                app.platform.openTextFiles { files ->
                    if (files.isNotEmpty()) run {
                        val errors = mutableListOf<String>()
                        for ((name, text) in files) {
                            try {
                                require(text.length <= 8_000_000) { "Choose an Instagram JSON file under 8 MB." }
                                app.sync.providerRequest("instagram", buildJsonObject {
                                    put("action", "import"); put("name", name); put("text", text)
                                })
                            } catch (c: CancellationException) {
                                throw c
                            } catch (e: Exception) {
                                errors.add(e.message ?: "Could not import $name.")
                            }
                        }
                        load()
                        status = errors.joinToString(" ").ifEmpty { "${items.size} posts in your Instagram library." }
                    }
                }
            }) { Text("Import Instagram JSON") }
            if (status.isNotEmpty()) Text(status)
            if (items.isEmpty()) Text("Your Instagram library is empty.")
        }
        for (group in groups) {
            item { Text(group, style = MaterialTheme.typography.titleMedium) }
            items(items.filter { it.at("groups").arr.any { entry -> entry.str == group } }) { item ->
                val url = item.at("url").str.orEmpty()
                val id = item.at("id").str.orEmpty()
                Column {
                    Text(item.at("title").str ?: id)
                    Row {
                        val index = reels.indexOfFirst { it.at("id").str == id }
                        if (index >= 0) TextButton(onClick = { reelList = reels; reelIndex = index }) { Text("Play") }
                        TextButton(onClick = { app.platform.openExternal(url) }) { Text("Open Instagram") }
                        TextButton(onClick = { run {
                            app.sync.providerRequest("instagram", buildJsonObject {
                                put("action", "remove"); put("id", id)
                            })
                            load()
                        } }) { Text("Remove") }
                    }
                    HorizontalDivider()
                }
            }
        }
    }
}

@Composable
private fun ReelDialog(app: AppState, reels: List<JsonElement>, initial: Int, close: () -> Unit) {
    val pager = rememberPagerState(initialPage = initial) { reels.size }
    val scope = rememberCoroutineScope()
    AlertDialog(
        onDismissRequest = close,
        title = { Text("Instagram Reels") },
        text = {
            Column {
                VerticalPager(state = pager, modifier = Modifier.fillMaxWidth().heightIn(min = 240.dp, max = 460.dp)) { index ->
                    val reel = reels[index]
                    var media by remember(reel) { mutableStateOf("") }
                    var status by remember(reel) { mutableStateOf("") }
                    val visible = pager.settledPage == index
                    LaunchedEffect(reel, visible) {
                        if (!visible) { media = ""; return@LaunchedEffect }
                        status = "Loading reel…"
                        try {
                            val id = urlEncode(reel.at("id").str.orEmpty())
                            media = reel.at("media").str ?: app.sync.providerRequest("instagram/reel?id=$id").at("url").str.orEmpty()
                            status = if (media.isEmpty()) "This reel is unavailable." else ""
                            if (media.isNotEmpty()) app.player.local.pause()
                        } catch (c: CancellationException) {
                            throw c
                        } catch (e: Exception) {
                            status = e.message ?: "This reel is unavailable."
                        }
                    }
                    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                        if (visible && media.isNotEmpty()) {
                            app.platform.providerVideo(media, Modifier.fillMaxWidth().weight(1f)) {
                                media = ""
                                status = "Unable to play this reel. Open it in Instagram."
                            }
                        }
                        if (status.isNotEmpty()) Text(status, Modifier.padding(8.dp))
                        TextButton(onClick = { app.platform.openExternal(reel.at("url").str.orEmpty()) }) { Text("Open Instagram") }
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically) {
                    TextButton(enabled = pager.currentPage > 0,
                        onClick = { scope.launch { pager.animateScrollToPage(pager.currentPage - 1) } }) { Text("Previous") }
                    Text("${pager.currentPage + 1} / ${reels.size}")
                    TextButton(enabled = pager.currentPage < reels.lastIndex,
                        onClick = { scope.launch { pager.animateScrollToPage(pager.currentPage + 1) } }) { Text("Next") }
                }
            }
        },
        confirmButton = { TextButton(onClick = close) { Text("Close") } },
    )
}

@Composable
internal fun CommunityScreen(app: AppState) {
    val settings by app.store.settings.state.collectAsState()
    var saved by remember { mutableStateOf(emptyList<String>()) }
    var status by remember { mutableStateOf("") }
    if (!settings.communityEnabled || settings.kids) return
    LaunchedEffect(settings.twitchEnabled, settings.server) {
        if (!settings.twitchEnabled || settings.server.isEmpty()) return@LaunchedEffect
        try {
            saved = app.sync.providerRequest("twitch?saved=1").at("saved").arr.mapNotNull { it.str }.filter(twitchLogin::matches)
        } catch (c: CancellationException) {
            throw c
        } catch (e: Exception) {
            status = e.message ?: "Unable to load saved Twitch channels."
        }
    }
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        item {
            Text("Community", style = MaterialTheme.typography.headlineSmall)
            if (settings.instagramEnabled) TextButton(onClick = {
                app.platform.openExternal("https://www.instagram.com/direct/inbox/")
            }) { Text("Instagram Direct") }
            if (settings.twitchEnabled) {
                Text("Twitch chat", style = MaterialTheme.typography.titleMedium)
                if (saved.isEmpty()) Text(status.ifEmpty { "Save a Twitch channel in Live to open its chat here." })
            }
            if (!settings.instagramEnabled && !settings.twitchEnabled) Text("Enable Live or Shorts in Settings → Navigation.")
        }
        if (settings.twitchEnabled) items(saved) { login ->
            TextButton(onClick = { app.platform.openExternal("https://www.twitch.tv/popout/$login/chat") }) {
                Text(login)
            }
        }
    }
}

@Composable
private fun ProviderMessage(message: String) {
    Text(message, Modifier.padding(16.dp))
}
