package app.tubehaus.ui

import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.selectable

import app.tubehaus.engine.str
import app.tubehaus.engine.long
import app.tubehaus.engine.bool
import app.tubehaus.engine.at
import app.tubehaus.engine.Net
import app.tubehaus.data.Store
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import app.tubehaus.engine.SponsorBlock
import app.tubehaus.engine.Sys
import androidx.compose.ui.draw.alpha
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import app.tubehaus.data.Settings
import app.tubehaus.data.Transfer
import app.tubehaus.rec.Learn
import app.tubehaus.rec.Profiles
import kotlin.math.abs
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.border
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp

/** the parts under a video that Settings → Focus can hide one by one */
val UNDER_PARTS = listOf(
    "title" to "Title", "views" to "View count", "date" to "Upload date", "channel" to "Channel",
    "subscribers" to "Subscriber count", "subscribe" to "Subscribe button", "likes" to "Like and dislike",
    "later" to "Watch later", "save" to "Save to playlist", "share" to "Share", "download" to "Download",
    "next" to "Next", "description" to "Description",
)

const val VERSION = "2.1.0"

/** Settings' categories, as cards on its first page: key, icon, title, what is inside */
private class Cat(val key: String, val icon: Symbol, val title: String, val sub: String)

private fun cats(app: AppState) = listOfNotNull(
    Cat("display", Sym.Palette, "Display & theme", "Theme, text size, tabs"),
    Cat("language", Sym.Language, "Language & region", "The app's language, the region of videos"),
    Cat("player", Sym.PlayCircle, "Player & playback", "Speed, autoplay, captions, background play"),
    Cat("quality", Sym.HighQuality, "Quality", "Resolution, mobile data, video codec"),
    Cat("music", Sym.Music, "Music", "Sound only, lyrics"),
    Cat("downloads", Sym.Download, "Downloads", "Where videos are saved, removing watched ones"),
    Cat("focus", Sym.Feed, "Feeds & focus", "Home, Shorts, thumbnails, what's under the video"),
    Cat("integrations", Sym.Extension, "Integrations", "SponsorBlock, DeArrow, dislikes"),
    Cat("wellbeing", Sym.Wellbeing, "Wellbeing", "Watch time and break reminders"),
    Cat("data", Sym.Database, "Your data", "History, import, export, and PC sync"),
    Cat("connect", Sym.Cast, "Hikari Connect", "Play on another device and control playback"),
    Cat("account", Sym.Person, "YouTube account", "Sign-in and account mode"),
    Cat("about", Sym.Info, "About", "Version, updates, source code"),
)

fun catTitleOf(key: String) = catTitle(key)

private fun catIcon(key: String): Symbol = when (key) {
    "display" -> Sym.Palette; "language" -> Sym.Language; "player" -> Sym.PlayCircle; "quality" -> Sym.HighQuality
    "music" -> Sym.Music; "downloads" -> Sym.Download; "focus" -> Sym.Feed; "integrations" -> Sym.Extension; "wellbeing" -> Sym.Wellbeing
    "data" -> Sym.Database; "connect" -> Sym.Cast; "account" -> Sym.Person; else -> Sym.Info
}

private fun catTitle(key: String): String = when (key) {
    "display" -> tr("Display & theme"); "language" -> tr("Language & region"); "player" -> tr("Player & playback")
    "quality" -> tr("Quality"); "music" -> tr("Music"); "downloads" -> tr("Downloads"); "focus" -> tr("Feeds & focus"); "integrations" -> tr("Integrations")
    "wellbeing" -> tr("Wellbeing"); "data" -> tr("Your data"); "connect" -> "Hikari Connect"; "account" -> "YouTube account"; "about" -> tr("About"); else -> tr("Settings")
}

/**
 * Settings' first page. Phones, tablets and computers: as the web app 1.0 draws it, every category as
 * a rounded card on one page and a menu that jumps to them ([SettingsHome]). A TV: a search box over
 * every setting and the categories as cards, each opening a page of its own.
 */
@Composable
fun SettingsScreen(app: AppState) {
    if (app.store.settings.state.collectAsState().value.kids) { KidsLock(app); return }
    if (!app.platform.tv) SettingsMenu(app) else TvSettingsScreen(app)
}

@Composable
private fun TvSettingsScreen(app: AppState) {
    var q by remember { mutableStateOf("") }
    Narrow {
        Column(Modifier.fillMaxSize()) {
            OutlinedTextField(
                q, { q = it }, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                singleLine = true, shape = RoundedCornerShape(26.dp),
                placeholder = { Text(tr("Search settings...")) },
                leadingIcon = { Icon(Sym.Search.outline, null) },
                trailingIcon = if (q.isNotEmpty()) ({ IconButton(onClick = { q = "" }) { Icon(Sym.Close.fill, tr("Clear")) } }) else null,
            )
            if (q.isBlank()) {
                val today = app.store.stats.state.collectAsState().value.days[Sys.today()]
                LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(cats(app), key = { it.key }) { c ->
                        val sub = if (c.key == "wellbeing" && today != null && today.video + today.music >= 60)
                            tr("Today: {t}").replace("{t}", minutesText((today.video + today.music) / 60)) else tr(c.sub)
                        CatCard(c.icon, tr(c.title), sub) { app.go(Screen.SettingsPage(c.key)) }
                    }
                }
            } else SettingsRows(app, null, q.trim())
        }
    }
}

/** One category of Settings: on a TV a page of its own, elsewhere the settings scrolled to it */
@Composable
fun SettingsPageScreen(app: AppState, key: String) {
    if (app.store.settings.state.collectAsState().value.kids) { KidsLock(app); return }
    Narrow {
        Column(Modifier.fillMaxSize()) {
            SectionTitle(catTitle(key))
            SettingsRows(app, key, "")
        }
    }
}

/**
 * The web app 1.0's settings: wide screens have the title, the search box and the categories on the
 * left and the cards on the right; phones and narrow windows have the title and the search box on
 * top, then the categories as pills that stay at the top while the cards scroll under them. The
 * category the list is at is lit; a tap scrolls to its card. [start]: the category to open at.
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun SettingsHome(app: AppState, start: String?) {
    var q by remember { mutableStateOf("") }
    val list = rememberLazyListState()
    // where each category's card starts in the list (filled while the list is built)
    val starts = remember { HashMap<String, Int>() }
    var jump by remember { mutableStateOf(start) }
    val all = remember { cats(app) }
    val scope = rememberCoroutineScope()
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        val wide = !LocalCompact.current && maxWidth >= 860.dp
        val top = if (wide) 0 else 3
        // the pills cover the top of the list on a phone
        val navPx = with(LocalDensity.current) { (if (wide) 0.dp else 52.dp).roundToPx() }
        val at by remember(wide) {
            derivedStateOf {
                val here = list.layoutInfo.visibleItemsInfo.firstOrNull { it.index >= top && it.offset + it.size > navPx + 1 }?.index ?: 0
                all.lastOrNull { (starts[it.key] ?: Int.MAX_VALUE) <= here }?.key ?: all.first().key
            }
        }
        val go: (String) -> Unit = { k ->
            if (q.isNotEmpty()) { q = ""; jump = k }
            else starts[k]?.let { i -> scope.launch { list.animateScrollToItem(i, -navPx) } }
        }
        LaunchedEffect(jump, q) {
            val k = jump ?: return@LaunchedEffect
            if (q.isNotEmpty()) return@LaunchedEffect
            withFrameNanos { }
            starts[k]?.let { list.scrollToItem(it, -navPx) }
            jump = null
        }
        if (wide) Row(Modifier.widthIn(max = 1080.dp).fillMaxSize().padding(horizontal = 24.dp)) {
            Column(Modifier.width(240.dp).fillMaxHeight().verticalScroll(rememberScrollState()).padding(top = 16.dp, bottom = 24.dp)) {
                Text(tr("Settings"), fontSize = 30.sp, lineHeight = 36.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.8).sp,
                    modifier = Modifier.padding(start = 12.dp, top = 6.dp, bottom = 14.dp))
                SearchField(q, { q = it }, tr("Search settings..."), Modifier.padding(bottom = 12.dp))
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    for (k in all) NavButton(k, k.key == at && q.isEmpty(), pill = false) { go(k.key) }
                }
            }
            Spacer(Modifier.width(16.dp))
            SettingsRows(app, null, q.trim(), list, starts, Modifier.weight(1f).fillMaxHeight())
        } else Box(Modifier.widthIn(max = 760.dp).fillMaxSize()) {
            SettingsRows(app, null, q.trim(), list, starts, Modifier.fillMaxSize(), top = top) {
                item("title") {
                    Text(tr("Settings"), fontSize = 26.sp, lineHeight = 32.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.6).sp,
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 4.dp))
                }
                item("search") { SearchField(q, { q = it }, tr("Search settings..."), Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) }
                stickyHeader("nav") { NavPills(all, if (q.isEmpty()) at else "", go) }
            }
        }
    }
}

/** Settings' first page as YouTube's: the categories listed under headings, each opening a page of its own; the search box finds single settings */
@Composable
private fun SettingsMenu(app: AppState) {
    var q by remember { mutableStateOf("") }
    val all = remember { cats(app) }
    val sections = listOf(
        tr("General") to listOf("display", "language", "focus", "wellbeing"),
        tr("Video and audio preferences") to listOf("player", "quality", "music", "downloads", "integrations"),
        tr("Your data and about") to listOf("connect", "data", "account", "about"),
    )
    val c = MaterialTheme.colorScheme
    Narrow {
        Column(Modifier.fillMaxSize()) {
            SearchField(q, { q = it }, tr("Search settings..."), Modifier.padding(horizontal = 12.dp, vertical = 8.dp))
            if (q.isNotBlank()) SettingsRows(app, null, q.trim())
            else LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
                for ((name, keys) in sections) {
                    val rows = keys.mapNotNull { k -> all.firstOrNull { it.key == k } }
                    if (rows.isEmpty()) continue
                    item { Text(name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 22.dp, bottom = 6.dp)) }
                    items(rows, key = { it.key }) { cat ->
                        Row(Modifier.fillMaxWidth().tvClickable(RoundedCornerShape(12.dp)) { app.go(Screen.SettingsPage(cat.key)) }.padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Icon(cat.icon.outline, null, Modifier.size(24.dp), tint = c.onSurface)
                            Column(Modifier.weight(1f).padding(start = 24.dp)) {
                                Text(tr(cat.title), style = MaterialTheme.typography.bodyLarge)
                                Text(tr(cat.sub), style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** the categories as pills in a row that scrolls sideways, the lit one kept in view */
@Composable
private fun NavPills(all: List<Cat>, at: String, go: (String) -> Unit) {
    val row = rememberScrollState()
    val xs = remember { HashMap<String, Int>() }
    LaunchedEffect(at) { xs[at]?.let { row.animateScrollTo((it - 48).coerceAtLeast(0)) } }
    Row(
        Modifier.fillMaxWidth().height(52.dp).background(MaterialTheme.colorScheme.background).horizontalScroll(row).padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        for (k in all) Box(Modifier.onPlaced { xs[k.key] = it.positionInParent().x.toInt() }) {
            NavButton(k, k.key == at, pill = true) { go(k.key) }
        }
    }
}

/** one category in the menu: on the left of a wide screen a full-width row, on a phone a pill */
@Composable
private fun NavButton(k: Cat, on: Boolean, pill: Boolean, onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(if (pill) 18.dp else 12.dp)
    val bg by animateColorAsState(if (on) accentSoft else if (pill) c.surfaceContainer else Color.Transparent, tween(Motion.SHORT))
    Row(
        (if (pill) Modifier.height(36.dp) else Modifier.fillMaxWidth().height(44.dp))
            .tvClickable(shape, sink = 0.96f, onClick = onClick).clip(shape).background(bg)
            .padding(start = if (pill) 11.dp else 12.dp, end = if (pill) 14.dp else 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(if (on) k.icon.fill else k.icon.outline, null, Modifier.size(if (pill) 17.dp else 20.dp), tint = if (on) accent else c.onSurfaceVariant)
        Text(tr(k.title), fontSize = if (pill) 13.sp else 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
            color = if (on) c.onSurface else c.onSurfaceVariant, modifier = Modifier.padding(start = if (pill) 7.dp else 12.dp))
    }
}

@Composable
private fun CatCard(icon: Symbol, title: String, sub: String, onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(c.surfaceContainer)
            .tvClickable(RoundedCornerShape(16.dp), onClick = onClick).padding(horizontal = 14.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(42.dp).clip(RoundedCornerShape(12.dp)).background(Teal.copy(alpha = 0.16f)), contentAlignment = Alignment.Center) {
            Icon(icon.outline, null, Modifier.size(24.dp), tint = if (c.background.luminance() < 0.5f) Teal else Color(0xFF0F766E))
        }
        Column(Modifier.weight(1f).padding(start = 14.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(sub, style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant, maxLines = 2)
        }
        Icon(Sym.KeyboardArrowUp.outline, null, Modifier.rotate(90f), tint = c.onSurfaceVariant)
    }
}

/** "1 h 25 min", "40 min" */
fun minutesText(min: Long): String =
    if (min >= 60) tr("{h} h {m} min").replace("{h}", "${min / 60}").replace("{m}", "${min % 60}")
    else tr("{m} min").replace("{m}", "$min")

/**
 * Adds the rows of one category ([cat]) or, while searching ([q]), the rows whose words match it,
 * under the name of their category.
 */
private class Rows(val scope: LazyListScope, val cat: String?, val q: String, val tv: Boolean, private var n: Int, val starts: MutableMap<String, Int>?) {
    private var lastCat: String? = null
    var count = 0
    /** the card being filled: how many pieces it has (read when they are drawn, after it is complete) */
    private class Card { var size = 0 }
    private var card = Card()
    private var afterHead = false
    init { starts?.clear() }
    private fun add(content: @Composable () -> Unit) {
        val k = card; val i = k.size++
        afterHead = false
        n++
        scope.item { Piece(tv, i == 0, i == k.size - 1, content) }
    }
    /** a title above a group (Material 3's segmented lists): outside the cards, and the rows after it a group of their own */
    private fun head(content: @Composable () -> Unit) {
        n++
        scope.item { content() }
        card = Card(); afterHead = true
    }
    /** every category shown (the settings page, or a search): each starts with its name */
    private fun enter(c: String) {
        if (cat != null || c == lastCat) return
        lastCat = c; card = Card(); starts?.put(c, n)
        val t = catTitle(c)
        if (tv) head { Group(t) } else { val ic = catIcon(c); head { CatHead(ic, t) } }
    }
    fun group(c: String, title: String) {
        if (q.isNotEmpty() || (cat != null && c != cat)) return
        enter(c)
        head { Group(title) }
    }
    fun row(c: String, words: String, content: @Composable () -> Unit) {
        val show = if (q.isEmpty()) cat == null || c == cat else q.split(' ').filter { it.isNotBlank() }.all { words.contains(it, ignoreCase = true) }
        if (!show) return
        count++
        enter(c)
        add(content)
    }
}

/**
 * One row of a group, as Material 3's segmented lists: each row its own rounded
 * piece, the group's outer corners large and the inner ones small, a 2 dp gap between them instead
 * of a line. A TV: the row alone.
 */
@Composable
private fun Piece(tv: Boolean, first: Boolean, last: Boolean, content: @Composable () -> Unit) {
    if (tv) { content(); return }
    Box(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) { content() }
}

/** a category's name at the top of its card, with its icon in a small rounded square */
@Composable
private fun CatHead(icon: Symbol, title: String) {
    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 22.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon.outline, null, Modifier.size(24.dp), tint = MaterialTheme.colorScheme.onSurface)
        Text(title, fontSize = 18.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.3).sp, modifier = Modifier.padding(start = 12.dp))
    }
}

@Composable
private fun SettingsRows(
    app: AppState, cat: String?, q: String, list: LazyListState = rememberLazyListState(), starts: MutableMap<String, Int>? = null,
    modifier: Modifier = Modifier.fillMaxSize(), top: Int = 0, head: LazyListScope.() -> Unit = {},
) {
    val s by app.store.settings.state.collectAsState()
    fun set(f: (Settings) -> Settings) = app.store.settings.update(f)
    var dialog by remember { mutableStateOf<String?>(null) }
    val heights = listOf(0, 2160, 1440, 1080, 720, 480, 360, 240, 144)
    fun hLabel(h: Int) = if (h == 0) tr("Best available") else "${h}p"
    val android = app.platform.name == "android"
    val touch = app.platform.touch
    // read once per page, for the sound output row
    val devices = remember { if (app.platform.player.hasVolume) app.platform.player.audioDevices() else emptyList() }
    LazyColumn(modifier, state = list, contentPadding = PaddingValues(bottom = 24.dp)) {
        head()
        val r = Rows(this, cat, q, app.platform.tv, top, starts)
        // ------------------------------------------------------------------ display
        run {
            val themes = listOf("0" to "System", "1" to tr("Light"), "2" to tr("Dark"), "3" to "AMOLED")
            r.row("display", "Theme dark light black") {
                Seg(tr("Theme"), if (s.dark == 4) "0" else "${s.dark}", themes) { c -> set { it.copy(dark = c.toInt()) } }
            }
            r.row("display", "Accent color palette") {
                Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
                    Text("Accent color", style = MaterialTheme.typography.titleSmall)
                    androidx.compose.foundation.layout.FlowRow(
                        Modifier.padding(top = 8.dp).selectableGroup(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        for (option in AccentOptions) {
                            val active = s.accentName == option.id && s.dark != 4
                            Column(
                                Modifier.width(64.dp).clip(RoundedCornerShape(10.dp)).selectable(
                                    selected = active, role = androidx.compose.ui.semantics.Role.RadioButton,
                                    onClick = { set { it.copy(accentName = option.id, dark = if (it.dark == 4) 0 else it.dark) } },
                                ).padding(vertical = 6.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Box(Modifier.size(32.dp).clip(androidx.compose.foundation.shape.CircleShape).background(option.dark),
                                    contentAlignment = Alignment.Center) {
                                    if (active) Icon(Sym.Check.outline, null, Modifier.size(18.dp), tint = androidx.compose.ui.graphics.Color(0xFF171413))
                                }
                                Text(option.label, style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            }
            val sizes = listOf(1f to tr("Normal"), 1.15f to tr("Large"), 1.3f to tr("Larger"), 1.5f to tr("Largest"))
            r.row("display", tr("Text size") + " font") {
                Seg(tr("Text size"), "${sizes.firstOrNull { it.first == s.textScale }?.first ?: 1f}", sizes.map { "${it.first}" to it.second }) { c -> set { it.copy(textScale = c.toFloat()) } }
            }
        }
        r.row("display", "Animation speed reduce motion") {
            val options = listOf("system" to "Follow device", "reduced" to "Reduce motion", "fast" to "Fast")
            Choice("Animation speed", options.firstOrNull { it.first == s.motion }?.second ?: "Follow device", options) { selected ->
                set { it.copy(motion = selected) }
            }
        }
        if (android) r.row("display", tr("TV mode")) {
            val modes = listOf("0" to tr("Automatic"), "1" to tr("On"), "2" to tr("Off"))
            Seg(tr("TV mode"), "${s.tvMode}", modes) { c -> set { it.copy(tvMode = c.toInt()) } }
        }
        if (touch) r.row("display", tr("Hide the tabs while scrolling") + tr("The tabs and the top bar slide away as you scroll down")) {
            Toggle(tr("Hide the tabs while scrolling"), tr("The tabs and the top bar slide away as you scroll down"), s.autoHideNav) { b -> set { it.copy(autoHideNav = b) } }
        }
        if (touch) r.row("display", tr("Search box at the bottom") + tr("Within reach of your thumb")) {
            Toggle(tr("Search box at the bottom"), tr("Within reach of your thumb"), s.searchAtBottom) { b -> set { it.copy(searchAtBottom = b) } }
        }
        if (android) r.row("display", tr("Hide system bars")) {
            Toggle(tr("Hide system bars"), tr("Hide the status and navigation bars everywhere. Swipe from the edge to see them."), s.hideBars) { b -> set { it.copy(hideBars = b) } }
        }
        r.row("display", tr("Beside the video") + tr("Comments") + tr("Up next")) {
            Choice(tr("Beside the video"), tr(if (s.sideTab == "comments") "Comments" else "Up next"),
                listOf("next" to tr("Up next"), "comments" to tr("Comments"))) { c -> set { it.copy(sideTab = c) } }
        }
        // things some people would rather not see (#57)
        r.row("display", tr("Music tab") + " music tabs") {
            Toggle(tr("Music tab"), tr("Music in the tabs"), !s.hideMusicTab) { b -> set { it.copy(hideMusicTab = !b) } }
        }
        r.row("display", tr("Logo in the top bar") + " logo") {
            Toggle(tr("Logo in the top bar"), tr("The TubeHaus name and house at the top"), !s.hideLogo) { b -> set { it.copy(hideLogo = !b) } }
        }
        // ------------------------------------------------------------------ language
        r.row("language", tr("Language") + " language") { Choice(tr("Language"), LANGS.firstOrNull { it.first == s.lang }?.second ?: "English", LANGS) { c -> set { it.copy(lang = c) } } }
        r.row("language", tr("Region") + " region country") {
            SItem(tr("Region"), s.region.ifEmpty { app.platform.deviceRegion() + " (" + tr("from this device") + ")" }) { dialog = "region" }
        }
        // ------------------------------------------------------------------ player
        val speeds = listOf(0.25f, 0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f)
        if (!app.platform.touch && !app.platform.tv) r.row("player", tr("Leaving the video page") + " mini player pip pause stop") {
            androidx.compose.foundation.layout.Column {
            Toggle(tr("Pause when leaving the video page"), tr("No mini player: the video pauses"), s.leaveVideo == 1) { b -> set { it.copy(leaveVideo = if (b) 1 else 0) } }
            Toggle(tr("Stop when leaving the video page"), tr("No mini player: the video closes"), s.leaveVideo == 2) { b -> set { it.copy(leaveVideo = if (b) 2 else 0) } }
            }
        }
        r.row("player", tr("Default speed") + " speed") {
            Choice(tr("Default speed"), if (s.speed == 1f) tr("Normal") else "${s.speed}x", speeds.map { "$it" to if (it == 1f) tr("Normal") else "${it}x" }) { c -> set { it.copy(speed = c.toFloat()) } }
        }
        r.row("player", tr("Remember the speed for each channel") + " speed") {
            Toggle(tr("Remember the speed for each channel"), tr("A speed you pick while watching is kept for that channel's videos"), s.speedPerChannel) { b -> set { it.copy(speedPerChannel = b) } }
        }
        if (s.channelSpeed.isNotEmpty()) r.row("player", tr("Channel speeds") + " speed") {
            SItem(tr("Forget the channel speeds"), tr("{n} channels have a speed of their own").replace("{n}", "${s.channelSpeed.size}")) { set { it.copy(channelSpeed = emptyMap()) }; app.toast(tr("Done")) }
        }
        r.row("player", tr("Autoplay") + tr("Play the next video when one ends")) { Toggle(tr("Autoplay"), tr("Play the next video when one ends"), s.autoplay) { b -> set { it.copy(autoplay = b) } } }
        if (touch) r.row("player", tr("Tap the video to pause")) {
            Toggle(tr("Tap the video to pause"), tr("A tap plays or pauses; the controls show with it"), s.tapToPause) { b -> set { it.copy(tapToPause = b) } }
        }
        r.row("player", tr("Captions") + " subtitles") { Toggle(tr("Captions"), tr("Turn captions on when a video has them"), s.captions) { b -> set { it.copy(captions = b) } } }
        // the look of the captions, as in the web player's caption menu, plus where they sit (#54)
        r.row("player", tr("Caption size") + " subtitles captions text") {
            Choice(tr("Caption size"), "${s.captionSize}%", listOf(50, 75, 100, 150, 200).map { "$it" to "$it%" }) { c -> set { it.copy(captionSize = c.toInt()) } }
        }
        r.row("player", tr("Caption background") + " subtitles captions box") {
            Choice(tr("Caption background"), "${s.captionBg}%", listOf(0, 50, 75, 100).map { "$it" to "$it%" }) { c -> set { it.copy(captionBg = c.toInt()) } }
        }
        val capPos = listOf("0" to tr("At the bottom"), "1" to tr("A little higher"), "2" to tr("At the top"))
        r.row("player", tr("Caption position") + " subtitles captions") {
            Choice(tr("Caption position"), (capPos.getOrNull(s.captionPos) ?: capPos[0]).second, capPos) { c -> set { it.copy(captionPos = c.toInt()) } }
        }
        // the player's touch gestures, one switch each (#57), and full screen when a phone turns sideways (#58)
        if (touch) r.row("player", tr("Double-tap to skip") + " gestures seek") {
            Toggle(tr("Double-tap to skip"), tr("Double-tap the left or right of the video to go back or forward 10 seconds"), s.doubleTapSeek) { b -> set { it.copy(doubleTapSeek = b) } }
        }
        if (touch) r.row("player", tr("Swipe for brightness and volume") + " gestures") {
            Toggle(tr("Swipe for brightness and volume"), tr("In full screen, swipe up or down on the left for brightness, on the right for volume"), s.swipeGestures) { b -> set { it.copy(swipeGestures = b) } }
        }
        if (touch && !app.platform.tv) r.row("player", tr("Vibration") + " haptics vibrate") {
            Toggle(tr("Vibration"), tr("A light buzz on gestures, skips and likes"), s.haptics) { b -> set { it.copy(haptics = b) } }
        }
        if (touch && !app.platform.tv) r.row("player", tr("Full screen when turned sideways") + " rotate landscape") {
            Toggle(tr("Full screen when turned sideways"), tr("Turning the phone sideways while a video plays goes full screen"), s.rotateFull) { b -> set { it.copy(rotateFull = b) } }
        }
        if (app.platform.airplay != null || app.platform.caster != null) r.row("player", tr("Cast button") + " airplay cast tv") {
            Toggle(tr("Cast button"), tr("The AirPlay or cast button on the player"), !s.hideCastButton) { b -> set { it.copy(hideCastButton = !b) } }
        }
        r.row("player", tr("Video at a glance") + " summary smart chapters keywords") {
            Toggle(tr("Video at a glance"), tr("A summary, key moments and chapters made on this device from the captions"), s.smart) { b -> set { it.copy(smart = b) } }
        }
        if (!s.kids) {
            val nativeAccount = app.platform.youtubeAccountSettings
            if (nativeAccount != null) r.row("account", "YouTube account music sign in") { nativeAccount(app) }
            else if (s.server.isNotEmpty()) r.row("account", "YouTube account music") { YouTubeAccountItems(app, s) }
        }
        if (android && !app.platform.tv && !s.kids) r.row("connect", "Open Hikari Connect devices") {
            SItem("Open Hikari Connect", "") { dialog = "connect" }
        }
        if (s.server.isNotEmpty() && !s.kids) r.row("connect", "Hikari Connect") {
            Toggle("Receive Hikari Connect playback", "Let devices on your Hikari server move video playback to this screen", s.connectReceive) { enabled ->
                set { it.copy(connectReceive = enabled) }
            }
        }
        if (app.near.available) r.row("connect", tr("Nearby devices") + " remote tv handoff wifi cast") {
            Toggle(tr("Nearby devices"), "Find Hikari on this Wi-Fi and move playback between devices", s.nearby) { b -> set { it.copy(nearby = b) } }
        }
        if (app.near.available && s.nearAllowed.isNotEmpty()) r.row("player", tr("Forget allowed devices") + " nearby") {
            SItem(tr("Forget allowed devices"), tr("Devices allowed to control this one: {n}").replace("{n}", "${s.nearAllowed.size}")) { set { it.copy(nearAllowed = emptyList()) } }
        }
        r.row("player", tr("Most replayed") + " heatmap") { Toggle(tr("Most replayed"), tr("A wave over the seek bar shows the parts people watch again"), s.heatmap) { b -> set { it.copy(heatmap = b) } } }
        r.row("player", "A–B repeat") {
            Toggle("Show A–B repeat", "Set a start and end point in the player", s.enableABRepeat) { enabled ->
                set { it.copy(enableABRepeat = enabled) }
                if (!enabled) app.playback.abOff()
            }
        }
        if (android) r.row("player", tr("Background play")) {
            Toggle(tr("Background play"), tr("Keep playing with the screen off or in another app"), s.backgroundPlay) { b -> set { it.copy(backgroundPlay = b) } }
        }
        r.row("player", tr("Read further ahead") + " buffer") {
            Toggle(tr("Read further ahead"), tr("About 20 minutes of the video instead of 5, for fewer stops on a fast connection. Uses more memory") +
                if (android) " " + tr("(from the next start)") else "", s.longBuffer) { b -> set { it.copy(longBuffer = b) } }
        }
        if (app.platform.player.memoryLimit) r.row("player", tr("Memory for the video (MB)") + " memory buffer ram") {
            // an exact number of MB (#87); 0 = automatic
            var text by remember { mutableStateOf(if (s.bufferMb > 0) s.bufferMb.toString() else "0") }
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                Text(tr("Memory for the video (MB)"), style = MaterialTheme.typography.bodyLarge)
                Text(tr("How much of the video the player keeps in memory, ahead and behind. 0 = automatic: 150 MB, or 2 GB with Read further ahead"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(text, { t ->
                    text = t.filter(Char::isDigit).take(5)
                    val mb = (text.toIntOrNull() ?: 0).let { if (it == 0) 0 else it.coerceIn(16, 16384) }
                    set { it.copy(bufferMb = mb) }
                }, Modifier.width(140.dp).padding(top = 8.dp), singleLine = true, suffix = { Text("MB") })
            }
        }
        if (devices.isNotEmpty()) r.row("player", tr("Sound output") + " audio speaker headphones") {
            // the desktop: which speaker or headphones (#46)
            val opts = listOf("" to tr("System default")) + devices.filter { it.first != "auto" }.map { (n, d) -> n to d.ifEmpty { n } }
            Choice(tr("Sound output"), opts.firstOrNull { it.first == s.audioDevice }?.second ?: s.audioDevice, opts) { c -> set { it.copy(audioDevice = c) } }
        }
        // ------------------------------------------------------------------ quality
        r.row("quality", tr("Quality") + " resolution") { Choice(tr("Quality"), hLabel(s.maxHeight), heights.map { "$it" to hLabel(it) }) { c -> set { it.copy(maxHeight = c.toInt()) } } }
        if (android) r.row("quality", tr("Quality on mobile data")) {
            Choice(tr("Quality on mobile data"), hLabel(s.maxHeightMobileData), heights.map { "$it" to hLabel(it) }) { c -> set { it.copy(maxHeightMobileData = c.toInt()) } }
        }
        r.row("quality", tr("Video codec") + " codec h264 vp9 av1") {
            val opts = listOf("" to tr("Automatic"), "h264" to "H.264 (AVC)", "vp9" to "VP9", "av1" to "AV1")
            Choice(tr("Video codec"), opts.firstOrNull { it.first == s.codec }?.second ?: tr("Automatic"), opts) { c -> set { it.copy(codec = c) } }
        }
        r.row("quality", tr("Video codec") + " codec") {
            Note(tr("Automatic picks what this device decodes best. H.264 is the most compatible, VP9 and AV1 look better for the same data but need a newer device. A video without the codec plays in another."))
        }
        // ------------------------------------------------------------------ music
        if (app.platform.player.canSound) {
            r.row("player", tr("Loudness matching") + " volume loudness normalize") {
                Toggle(tr("Loudness matching"), tr("Uses the loudness YouTube gives for each video: loud videos and songs are turned down so everything plays at a similar level"), s.soundNorm) { b -> set { it.copy(soundNorm = b) } }
            }
            r.row("music", tr("Equalizer & effects") + " equalizer eq bass sound night stereo balance") {
                SItem(tr("Equalizer & effects"), tr("Presets and a 10-band equalizer, stereo width, balance, night mode")) { app.playback.soundOpen = true }
            }
        }
        r.row("music", tr("Sound only for music") + " audio data") {
            Toggle(tr("Sound only for music"), tr("Songs from the Music tab load only their sound, which saves data. \"Watch video\" brings the picture back."), s.musicAudioOnly) { b -> set { it.copy(musicAudioOnly = b) } }
        }
        r.row("music", tr("Lyrics position") + " lyrics position") {
            val opts = listOf(25, 35, 45, 55, 65).map { "$it" to (if (it == 45) "$it% (" + tr("Default") + ")" else "$it%") }
            Choice(tr("Lyrics position"), opts.firstOrNull { it.first == "${s.lyricsAt}" }?.second ?: "${s.lyricsAt}%", opts) { c -> set { it.copy(lyricsAt = c.toInt()) } }
        }
        r.row("music", tr("Lyrics") + " lyrics lrclib") {
            Note(tr("Lyrics are looked for first on YouTube Music (only the song's video id is sent), then on LRCLIB (lrclib.net), a free database of lyrics (the song's title and artist are sent). Only when you open the lyrics."))
        }
        r.row("music", tr("Clear music history") + " recent") {
            SItem(tr("Clear music history"), tr("Recently played songs, searches and opened albums")) {
                app.store.music.update { it.copy(recent = emptyList(), searches = emptyList(), opened = emptyList()) }; app.toast(tr("Done"))
            }
        }
        // ------------------------------------------------------------------ focus
        r.row("focus", "Hide notifications") { Toggle("Hide notifications", "Hide the notifications button", s.hideNotifications) { hidden -> set { it.copy(hideNotifications = hidden) } } }
        r.row("focus", "Hide Subscriptions tab") { Toggle("Hide Subscriptions tab", "Hide Subscriptions in navigation", s.hideSubscriptions) { hidden -> set { it.copy(hideSubscriptions = hidden) } } }
        r.row("focus", tr("Calm mode") + tr("No view counts, no Shorts, nothing plays by itself")) { Toggle(tr("Calm mode"), tr("No view counts, no Shorts, nothing plays by itself"), s.calm) { b -> set { it.copy(calm = b) } } }
        r.row("focus", tr("Hide thumbnails")) { Toggle(tr("Hide thumbnails"), tr("Titles only, no pictures to click on"), s.hideThumbs) { b -> set { it.copy(hideThumbs = b) } } }
        r.row("focus", tr("Hide comments")) { Toggle(tr("Hide comments"), tr("No comments under videos"), s.hideComments) { b -> set { it.copy(hideComments = b) } } }
        r.row("focus", tr("Turn off the home feed")) { Toggle(tr("Turn off the home feed"), tr("Home becomes a search page"), s.homeOff) { b -> set { it.copy(homeOff = b) } } }
        r.row("focus", tr("Fade watched videos")) { Toggle(tr("Fade watched videos"), tr("In Subscriptions, videos you've watched are drawn faded"), s.dimWatched) { b -> set { it.copy(dimWatched = b) } } }
        r.row("focus", tr("Group feeds: last 30 days")) { Toggle(tr("Group feeds: last 30 days"), tr("A subscription group shows the last 30 days instead of 7"), s.groupDays >= 30) { b -> set { it.copy(groupDays = if (b) 30 else 7) } } }
        r.row("focus", tr("Turn off the subscription feed")) { Toggle(tr("Turn off the subscription feed"), tr("Subscriptions shows your channels, not their new videos"), s.subsFeedOff) { b -> set { it.copy(subsFeedOff = b) } } }
        r.row("focus", tr("Only my groups in Subscriptions")) { Toggle(tr("Only my groups in Subscriptions"), tr("With subscription groups: no \"All\" tab, just the groups"), s.subsHideAll) { b -> set { it.copy(subsHideAll = b) } } }
        r.row("focus", tr("Hide related videos")) { Toggle(tr("Hide related videos"), tr("Nothing suggested next to or under a video"), s.hideRelated) { b -> set { it.copy(hideRelated = b) } } }
        // ------------------------------------------------------------------ downloads
        if (app.platform.canDownload) {
            if (app.platform.canPickFolder || app.platform.canChooseFolder) r.row("downloads", tr("Download folder") + " downloads") { DownloadFolder(app) }
            r.row("downloads", tr("Remove downloads once watched") + " delete") {
                Toggle(tr("Remove downloads once watched"), tr("A downloaded video leaves this device when you watch it to the end. Keep one with More → Keep after watching."), s.removeWatched) { b -> set { it.copy(removeWatched = b) } }
            }
        }
        // immersive mode: what is left under the video, down to just the player
        r.group("focus", tr("Immersive mode"))
        r.row("focus", tr("Under the video") + tr("Immersive mode")) {
            Column {
                Note(tr("Choose what shows under a video while you watch: everything, only the title, or just the player. With everything, switch off the parts you don't want one by one."))
                val opts = listOf("0" to tr("Everything"), "1" to tr("Only the title"), "2" to tr("Nothing, just the player"))
                Choice(tr("Under the video"), opts.getOrNull(s.underVideo)?.second ?: opts[0].second, opts) { c -> set { it.copy(underVideo = c.toInt()) } }
            }
        }
        // with "everything": each part on its own (grey while "nothing" or "only the title" is chosen)
        for ((k, label) in UNDER_PARTS) r.row("focus", tr(label) + tr("Under the video")) {
            Box(Modifier.padding(start = 24.dp).alpha(if (s.underVideo == 0) 1f else 0.4f)) {
                Toggle(tr(label), "", k !in s.hideUnder, enabled = s.underVideo == 0) { b ->
                    set { it.copy(hideUnder = if (b) it.hideUnder - k else (it.hideUnder + k).distinct()) }
                }
            }
        }
        // ------------------------------------------------------------------ integrations
        r.group("integrations", "SponsorBlock")
        if (app.platform.linkSettings) r.row("integrations", tr("Open YouTube links in TubeHaus") + " links youtube open") {
            SItem(tr("Open YouTube links in TubeHaus"), tr("Android asks for this once: under \"Open by default\", turn on the YouTube addresses")) { app.platform.openLinkSettings() }
        }
        r.row("integrations", "SponsorBlock sponsor skip") {
            Column {
                Toggle("SponsorBlock", tr("Skips sponsors and other parts people marked inside videos (sponsor.ajay.app). Only 4 characters of a hash are sent, not the video"), s.sponsor) { b -> set { it.copy(sponsor = b) } }
                Note(tr("Switched on: skipped by itself. Off: a button offers to skip it."))
            }
        }
        for (c in SponsorBlock.CATS) r.row("integrations", tr(c.label) + " SponsorBlock") {
            Box(Modifier.padding(start = 24.dp).alpha(if (s.sponsor) 1f else 0.4f)) {
                Toggle(tr(c.label), "", c.key in s.sponsorCats, enabled = s.sponsor) { b ->
                    set { it.copy(sponsorCats = if (b) (it.sponsorCats + c.key).distinct() else it.sponsorCats - c.key) }
                }
            }
        }
        r.group("integrations", tr("Titles and votes"))
        // DeArrow: no clickbait; its thumbnails can be switched off on their own
        r.row("integrations", "DeArrow clickbait " + tr("Titles and thumbnails people chose instead of clickbait (dearrow.ajay.app). Only 4 characters of a hash are sent, not the video")) {
            Toggle("DeArrow", tr("Titles and thumbnails people chose instead of clickbait (dearrow.ajay.app). Only 4 characters of a hash are sent, not the video"), s.dearrow) { b -> set { it.copy(dearrow = b) } }
        }
        r.row("integrations", tr("DeArrow thumbnails") + " DeArrow") {
            Box(Modifier.padding(start = 24.dp).alpha(if (s.dearrow) 1f else 0.4f)) {
                Toggle(tr("DeArrow thumbnails"), tr("A frame people picked, straight from DeArrow's server"), s.dearrowThumbs, enabled = s.dearrow) { b -> set { it.copy(dearrowThumbs = b) } }
            }
        }
        r.row("integrations", tr("Show dislikes") + " Return YouTube Dislike") {
            Toggle(tr("Show dislikes"), tr("An estimate from Return YouTube Dislike (returnyoutubedislikeapi.com), which is sent the video's ID"), s.showDislikes) { b -> set { it.copy(showDislikes = b) } }
        }
        // ------------------------------------------------------------------ wellbeing
        r.row("wellbeing", tr("Watch time") + " stats statistics recap") {
            val st by app.store.stats.state.collectAsState()
            val d = st.days[Sys.today()]
            SItem(tr("Watch time"), tr("Today: {t}").replace("{t}", minutesText(((d?.video ?: 0) + (d?.music ?: 0)) / 60)) + " · " + tr("By day, channel and month")) { app.go(Screen.Stats) }
        }
        val mins = listOf(0, 15, 30, 45, 60, 90, 120)
        r.row("wellbeing", tr("Remind me to take a break") + " break reminder") {
            Choice(tr("Remind me to take a break"), if (s.breakMinutes == 0) tr("Off") else tr("Every {t}").replace("{t}", minutesText(s.breakMinutes.toLong())),
                mins.map { "$it" to if (it == 0) tr("Off") else tr("Every {t}").replace("{t}", minutesText(it.toLong())) }) { c -> set { it.copy(breakMinutes = c.toInt()) } }
        }
        val daily = listOf(0, 30, 60, 90, 120, 180, 240)
        r.row("wellbeing", tr("Daily reminder") + " limit") {
            Choice(tr("Daily reminder"), if (s.dailyMinutes == 0) tr("Off") else tr("After {t} a day").replace("{t}", minutesText(s.dailyMinutes.toLong())),
                daily.map { "$it" to if (it == 0) tr("Off") else tr("After {t} a day").replace("{t}", minutesText(it.toLong())) }) { c -> set { it.copy(dailyMinutes = c.toInt()) } }
        }
        r.row("wellbeing", tr("Kids mode") + " children child parental pin lock") {
            SItem(tr("Kids mode"), tr("Only the channels you pick, a daily time limit, and a PIN to leave it")) { dialog = "kids" }
        }
        r.row("wellbeing", tr("Watch time")) {
            Note(tr("Watch time is counted on this device only and is never sent anywhere. Pausing watch history pauses it too."))
        }
        // ------------------------------------------------------------------ data
        r.row("data", tr("Pause watch history") + " history") { Toggle(tr("Pause watch history"), tr("Videos you watch aren't added to history and don't shape recommendations"), s.historyOff) { b -> set { it.copy(historyOff = b) } } }
        r.row("data", tr("Don't learn from what I watch")) { Toggle(tr("Don't learn from what I watch"), tr("History stays, but nothing goes into what TubeHaus learned about you"), s.learnOff) { b -> set { it.copy(learnOff = b) } } }
        r.row("data", tr("What TubeHaus learned about you") + " taste recommendations") { SItem(tr("What TubeHaus learned about you"), tr("See and change what your recommendations are based on")) { app.go(Screen.Learned) } }
        r.row("data", tr("Import") + " takeout newpipe freetube invidious opml") { SItem(tr("Import"), tr("Subscriptions, history and playlists from YouTube (Google Takeout), NewPipe, FreeTube, Invidious, TubeHaus or OPML")) { importFile(app) } }
        r.row("data", tr("Manage subscriptions")) { SItem(tr("Manage subscriptions"), tr("Remove channels, or all of them")) { app.go(Screen.ManageSubs) } }
        r.row("data", tr("Export") + " backup") { SItem(tr("Export"), tr("A backup you can import here, into TubeHaus on a server, or into other apps")) { dialog = "export" } }
        r.row("data", tr("Clear watch history") + " history") { SItem(tr("Clear watch history"), "") { dialog = "clear" } }
        r.group("data", tr("People on this device"))
        r.row("data", tr("People on this device") + " family household profile account switch user") { PeopleItems(app) }
        r.group("data", "Hikari sync server")
        r.row("data", "Hikari sync server") { ServerItems(app) { dialog = "server" } }
        r.row("data", "Hikari Music local sync likes playlists") {
            var musicLink by remember(s.server) { mutableStateOf("") }
            LaunchedEffect(s.server) {
                if (s.server.isNotEmpty()) {
                    try { musicLink = app.sync.hubMusicLink().at("name").str.orEmpty() }
                    catch (cancelled: CancellationException) { throw cancelled }
                    catch (_: Exception) { /* The PC may still be running an older Hikari server. */ }
                }
            }
            SItem("Hikari Music sync", if (musicLink.isNotBlank()) "Linked to $musicLink" else
                "Link local profiles in Hikari PC → Settings → Sync. YouTube sign-in is optional.") {
                if (s.server.isEmpty()) dialog = "server" else app.sync.refreshSoon()
            }
        }
        // ------------------------------------------------------------------ about
        if (!app.platform.touch && !app.platform.tv) {
            r.group("about", tr("Keyboard shortcuts"))
            r.row("about", tr("Keyboard shortcuts") + " keys hotkeys") {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                    for ((k, d) in listOf(
                        "Space / K" to tr("Play / pause"), "J / L" to tr("Back / forward 10 s"), "← / →" to tr("Back / forward 5 s"),
                        "↑ / ↓" to tr("Volume"), "M" to tr("Mute"), "F" to tr("Full screen"), "C" to tr("Captions"),
                        ", / ." to tr("Slower / faster"), "N / P" to tr("Next / previous video"), "0–9" to tr("Jump to 0–90%"),
                        "F5" to tr("Refresh the page"), "F11" to tr("Full screen window"), "Esc" to tr("Back"), "Alt+← / Alt+→" to tr("Back / forward"), tr("Middle click") to tr("Open a video in a new window"),
                        "Home" to tr("Back to the top of the page"),
                    )) Row(Modifier.padding(vertical = 3.dp)) {
                        Text(k, Modifier.width(150.dp), fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
                        Text(d, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
        r.row("about", tr("Check for updates") + " update") {
            Toggle(tr("Check for updates"), "Check your PC for a new signed Hikari APK when the app opens.", s.checkUpdates) { b -> set { it.copy(checkUpdates = b) } }
        }
        r.row("about", tr("Check now") + " update") { SItem(tr("Check now"), tr("See if a newer version is out")) { app.checkForUpdates(now = true, quiet = false) } }
        app.platform.engineVersion()?.let { first ->
            r.row("about", tr("Update the YouTube engine") + " engine") {
                var engine by remember { mutableStateOf(first) }
                var busy by remember { mutableStateOf(false) }
                SItem(
                    tr("Update the YouTube engine"),
                    if (busy) tr("Checking…") else tr("Version {n}. Fixes for when YouTube changes something, without reinstalling the app").replace("{n}", engine.toString()),
                ) {
                    if (!busy) {
                        busy = true
                        app.scope.launch {
                            val res = app.platform.updateEngine()
                            busy = false
                            when {
                                res > 0 -> { engine = res; app.toast(tr("Engine updated to version {n}").replace("{n}", res.toString())) }
                                res == 0 -> app.toast(tr("The engine is up to date"))
                                else -> app.toast(tr("Couldn't reach GitHub. Try again later."))
                            }
                        }
                    }
                }
            }
        }
        r.row("about", tr("What's new") + " changelog") { SItem(tr("What's new"), tr("What changed in the last versions")) { app.showWhatsNew() } }
        r.row("about", "Hikari version") { Note("Hikari ${app.platform.appVersion}") }
        if (q.isNotEmpty() && r.count == 0) item { Empty(tr("No setting matches \"{q}\"").replace("{q}", q)) }
    }
    when (dialog) {
        "connect" -> HikariConnectDialog(app, app.playback.video) { dialog = null }
        "kids" -> KidsSetupDialog(app) { dialog = null }
        "region" -> {
            var code by remember { mutableStateOf(s.region) }
            AlertDialog(
                onDismissRequest = { dialog = null },
                title = { Text(tr("Region")) },
                text = {
                    Column {
                        Text(tr("Two letters, like US, KR, DE. Empty means this device's region."), style = MaterialTheme.typography.bodySmall)
                        OutlinedTextField(code, { code = it.filter(Char::isLetter).take(2).uppercase() }, singleLine = true)
                    }
                },
                confirmButton = { TextButton(onClick = { set { it.copy(region = code) }; app.rec.clearCache(); dialog = null }) { Text(tr("Save")) } },
                dismissButton = { TextButton(onClick = { dialog = null }) { Text(tr("Cancel")) } },
            )
        }
        "export" -> AlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text(tr("Export")) },
            text = {
                Column {
                    for ((fmt, label) in listOf(
                        "tubehaus" to tr("TubeHaus backup (everything)"),
                        "invidious" to tr("Invidious (subscriptions, history, playlists)"),
                        "csv" to tr("CSV subscriptions (YouTube / Google Takeout format)"),
                        "opml" to tr("OPML subscriptions (feed readers)"),
                    )) {
                        Text(label, Modifier.fillMaxWidth().clickable {
                            dialog = null
                            val (name, bytes) = Transfer.exportFile(app.store.lib.value, fmt)
                            val mime = when (fmt) { "csv" -> "text/csv"; "opml" -> "text/x-opml"; else -> "application/json" }
                            app.platform.saveFile(name, mime, bytes) { ok -> if (ok) app.toast(tr("Saved")) }
                        }.padding(vertical = 12.dp))
                    }
                }
            },
            confirmButton = { TextButton(onClick = { dialog = null }) { Text(tr("Cancel")) } },
        )
        "server" -> ServerDialog(app) { dialog = null }
        "clear" -> AlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text(tr("Clear all watch history?")) },
            text = { Text(tr("Resume points are cleared too. This can't be undone.")) },
            confirmButton = { TextButton(onClick = { app.store.clearHistory(); dialog = null }) { Text(tr("Clear")) } },
            dismissButton = { TextButton(onClick = { dialog = null }) { Text(tr("Cancel")) } },
        )
    }
}

/** a grey explanation under a setting */
@Composable
private fun Note(text: String) {
    if (LocalPlatform.current.tv) {
        Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
        return
    }
    // the web's .sx-note: a lighter box inside the card
    Text(text, fontSize = 13.sp, lineHeight = 19.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp).clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(horizontal = 14.dp, vertical = 12.dp))
}

/**
 * Everyone who uses the app on this device, each with their own library, recommendations, settings
 * and TubeHaus server login. A tap switches; "Add a person" starts someone with an empty library.
 */
@Composable
private fun PeopleItems(app: AppState) {
    val p by app.store.people.state.collectAsState()
    var adding by remember { mutableStateOf(false) }
    var pinFor by remember { mutableStateOf(false) }
    var switching by remember { mutableStateOf<String?>(null) }
    var removing by remember { mutableStateOf<String?>(null) }
    Column {
        if (p.names.isEmpty()) Note(tr("Everyone in the house can have their own subscriptions, history and recommendations here, and their own TubeHaus server login."))
        for (e in p.names) {
            val id = Store.personId(e)
            val me = id == p.current
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) {
                    SItem(personLabel(app, e), if (me) tr("Using the app now") else tr("Switch to this person")) { if (!me) switching = id }
                }
                if (!me) IconButton(onClick = { removing = id }) { Icon(Sym.Close.outline, tr("Remove"), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        }
        SItem(tr("Add a person"), tr("Starts with an empty library; switch any time here")) { adding = true }
        if (p.names.size > 1 && !app.platform.tv) Toggle(tr("Ask who's watching when the app opens"), "", p.askOnOpen) { b ->
            app.store.people.update { it.copy(askOnOpen = b) }; app.store.people.flushNow()
        }
        if (p.names.isNotEmpty()) SItem(tr("PIN for {n}").replace("{n}", personLabel(app, p.names.firstOrNull { Store.personId(it) == p.current } ?: "")),
            if (p.pins[p.current] != null) tr("On: asked before switching to you") else tr("Off: anyone here can switch to you")) { pinFor = true }
    }
    if (adding) AddPersonDialog(app) { adding = false }
    if (pinFor) SetPinDialog(app) { pinFor = false }
    PersonSwitch(app, switching, cancel = { switching = null }) { switching = null }
    removing?.let { id ->
        val who = p.names.firstOrNull { Store.personId(it) == id }?.let { personLabel(app, it) } ?: ""
        val locked = p.pins[id] != null
        if (locked) PinDialog(app, tr("Remove {n}?").replace("{n}", who), { removing = null }) { pin ->
            app.store.pinOk(id, pin).also { if (it) { app.store.removePerson(id); removing = null } }
        } else AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text(tr("Remove {n}?").replace("{n}", who)) },
            text = { Text(tr("Their library, history and settings on this device are deleted. What's on a TubeHaus server stays there.")) },
            confirmButton = { TextButton(onClick = { app.store.removePerson(id); removing = null }) { Text(tr("Remove")) } },
            dismissButton = { TextButton(onClick = { removing = null }) { Text(tr("Cancel")) } },
        )
    }
}

@Composable
private fun YouTubeAccountItems(app: AppState, settings: Settings) {
    var linked by remember(settings.server, settings.serverToken) { mutableStateOf(false) }
    var title by remember(settings.server, settings.serverToken) { mutableStateOf("") }
    var status by remember(settings.server, settings.serverToken) { mutableStateOf("Manage this connection in Hikari Settings on your PC.") }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(settings.server, settings.serverUser, settings.serverToken) {
        try {
            val account = app.sync.youtubeAccountSettings()
            linked = account.at("linked").bool == true
            title = account.at("name").str.orEmpty()
            if (linked) status = title
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // A home server using a shared library manages the account on its own PC.
        }
    }
    SItem("YouTube account", status) {
        if (linked && !busy) {
            scope.launch {
                busy = true
                status = "Importing music likes…"
                try {
                    val imported = app.sync.youtubeAccountSettings(importLikes = true).at("imported").long ?: 0
                    status = "$imported music likes imported"
                    app.sync.refreshSoon()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    status = "Could not import likes. Check the YouTube account on your PC."
                } finally {
                    busy = false
                }
            }
        } else if (!linked) {
            app.toast(status)
        }
    }
}

/** Not connected: one line that opens [ServerDialog]. Connected: where, how the last sync went, sync now, disconnect. */
@Composable
private fun ServerItems(app: AppState, open: () -> Unit) {
    val s by app.store.settings.state.collectAsState()
    val problem by app.sync.problem.collectAsState()
    val at by app.sync.syncedAt.collectAsState()
    if (s.server.isEmpty()) {
        SItem("Connect to your PC", "Share subscriptions, history, playback positions, and playlists.", open)
        return
    }
    Column {
        val status = when {
            !problem.isNullOrEmpty() -> serverProblem(problem!!)
            at > 0 -> tr("Synced at {t}").replace("{t}", Sys.shortTime(at))
            else -> tr("Syncing…")
        }
        SItem(tr("Connected to {s}").replace("{s}", s.server.substringAfter("://")), status, open)
        SItem(tr("Sync now"), tr("Changes sync within seconds while the app is open.")) {
            app.sync.refreshSoon()
        }
        SItem(tr("Disconnect"), tr("This device keeps its copy of the library")) { app.sync.disconnect() }
    }
}

private fun serverProblem(code: String) = when (code) {
    "address" -> tr("That doesn't look like a web address")
    "login" -> tr("The user name or password is wrong")
    "public" -> tr("This is a public instance: it keeps libraries in each browser, so there is nothing to sync")
    "notTubeHaus" -> tr("No TubeHaus server answered there")
    "noBrowserSignIn" -> tr("This server has no accounts, or is older than 1.6.5: use the user name and password")
    "expired" -> tr("Nobody pressed Allow in time. Try again")
    "cert" -> tr("The server's certificate isn't trusted. Add its CA certificate with Add certificate")
    else -> tr("Couldn't reach the server") + (code.substringAfter("network: ", "").takeIf { it.isNotEmpty() }?.let { "\n($it)" } ?: "")
}

@Composable
private fun ServerDialog(app: AppState, close: () -> Unit) {
    val s = app.store.settings.value
    var address by remember { mutableStateOf(s.server) }
    var user by remember { mutableStateOf(s.serverUser) }
    var pass by remember { mutableStateOf(s.serverPass) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var browser by remember { mutableStateOf<Pair<String, String>?>(null) }      // the page and its code, while waiting
    var job by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    AlertDialog(
        onDismissRequest = { if (!busy) close() },
        title = { Text("Hikari sync server") },
        text = {
            Column {
                Text("Connect to your PC to share subscriptions, history, playback positions, and playlists.",
                    style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(address, { address = it.trim() }, Modifier.fillMaxWidth().padding(top = 8.dp), singleLine = true,
                    placeholder = { Text("http://hikari.local:8796") })
                Text(tr("If the server asks for a login:"), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 12.dp))
                OutlinedTextField(user, { user = it }, Modifier.fillMaxWidth(), singleLine = true, placeholder = { Text(tr("User name")) })
                PasswordField(app, pass, { pass = it }, Modifier.fillMaxWidth().padding(top = 4.dp))
                if (Net.customCerts) {
                val live = app.store.settings.state.collectAsState().value
                Text(tr("Custom certificates (internal / local SSL):"), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 12.dp))
                Text(tr("{n} certificate(s) trusted for this server").replace("{n}", live.serverCerts.size.toString()),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 2.dp))
                Row(Modifier.padding(top = 4.dp)) {
                    TextButton(onClick = {
                        app.platform.openTextFile { text ->
                            if (text != null && text.isNotBlank()) {
                                app.store.settings.update { it.copy(serverCerts = it.serverCerts + text) }
                                app.toast(tr("Certificate added"))
                            }
                        }
                    }) { Text(tr("Add certificate")) }
                    if (live.serverCerts.isNotEmpty()) TextButton(onClick = {
                        app.store.settings.update { it.copy(serverCerts = emptyList()) }
                        app.toast(tr("Certificates cleared"))
                    }) { Text(tr("Clear")) }
                }
                }
                Text(tr("Or, for single sign-on (Authentik, ...) or to type nothing here:"), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 12.dp))
                val b = browser
                if (b == null) {
                    TextButton(enabled = !busy && address.isNotBlank(), onClick = {
                        busy = true; error = null
                        job = app.scope.launch {
                            val e = app.sync.connectInBrowser(address, "Hikari " + tr("app")) { url, code ->
                                browser = url to code
                                app.platform.openExternal(url)
                            }
                            busy = false; browser = null
                            if (e == null) { app.toast(tr("Connected: the library is shared with the server")); close() } else error = e
                        }
                    }) { Text(tr("Sign in with the browser")) }
                } else {
                    Text(tr("Sign in on the page that opened and press Allow. On a TV, open this on your phone:"), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp))
                    androidx.compose.foundation.text.selection.SelectionContainer {
                        Text(b.first, style = MaterialTheme.typography.bodySmall, color = Blue, modifier = Modifier.padding(top = 4.dp))
                    }
                    Text(tr("Code") + ": " + b.second, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 4.dp))
                }
                error?.let { Text(serverProblem(it), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp)) }
            }
        },
        confirmButton = {
            TextButton(enabled = !busy && address.isNotBlank(), onClick = {
                busy = true; error = null
                app.scope.launch {
                    val e = app.sync.connect(address, user, pass)
                    busy = false
                    if (e == null) { app.toast(tr("Connected: the library is shared with the server")); close() } else error = e
                }
            }) { Text(if (busy) tr("Connecting…") else tr("Connect")) }
        },
        dismissButton = { TextButton(enabled = !busy || browser != null, onClick = { job?.cancel(); close() }) { Text(tr("Cancel")) } },
    )
}

/**
 * A password box that takes keys as typed: on the desktop the input method is off while it has
 * the focus (with a Korean one on, a letter only arrived with the next key), and phones show
 * their password keyboard, without suggestions.
 */
@Composable
private fun PasswordField(app: AppState, value: String, onChange: (String) -> Unit, modifier: Modifier) {
    var focused by remember { mutableStateOf(false) }
    LaunchedEffect(focused) {
        // after the text field has started its own input, which turns the input method back on
        if (focused) { delay(80); app.platform.plainKeys(true) } else app.platform.plainKeys(false)
    }
    DisposableEffect(Unit) { onDispose { app.platform.plainKeys(false) } }
    OutlinedTextField(value, onChange, modifier.onFocusChanged { focused = it.isFocused }, singleLine = true,
        placeholder = { Text(tr("Password")) }, visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password))
}

@Composable
private fun Group(t: String) {
    if (LocalPlatform.current.tv) Text(t, style = MaterialTheme.typography.titleSmall, color = Blue, modifier = Modifier.padding(start = 16.dp, top = 20.dp, bottom = 4.dp))
    else SectionLabel(t)
}

/** a setting's name in bold and what it does in grey under it (the web's .sx-tx) */
@Composable
private fun Words(title: String, sub: String, modifier: Modifier) {
    Column(modifier) {
        Text(title, style = MaterialTheme.typography.titleSmall)
        if (sub.isNotEmpty()) Text(sub, fontSize = 13.sp, lineHeight = 19.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 3.dp))
    }
}

@Composable
private fun SItem(title: String, sub: String, onClick: () -> Unit) {
    Box(Modifier.fillMaxWidth().heightIn(min = 60.dp).clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp), contentAlignment = Alignment.CenterStart) {
        Words(title, sub, Modifier.fillMaxWidth())
    }
}

@Composable
private fun Toggle(title: String, sub: String, on: Boolean, enabled: Boolean = true, set: (Boolean) -> Unit) {
    val tv = LocalPlatform.current.tv
    Row(Modifier.fillMaxWidth().heightIn(min = if (tv) 0.dp else 60.dp).toggleable(on, enabled = enabled, role = Role.Switch) { set(it) }
        .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Words(title, sub, Modifier.weight(1f).padding(end = 12.dp))
        // a TV: an "off" switch has to read as a switch on dark and black themes (it nearly vanished);
        // elsewhere the web's switch, teal when on, a white knob on a grey track when off
        Switch(on, null, enabled = enabled, colors = if (tv) SwitchDefaults.colors(
            uncheckedThumbColor = MaterialTheme.colorScheme.onSurfaceVariant,
            uncheckedBorderColor = MaterialTheme.colorScheme.onSurfaceVariant,
            uncheckedTrackColor = MaterialTheme.colorScheme.surfaceVariant,
        ) else SwitchDefaults.colors(
            checkedThumbColor = Color.White, checkedTrackColor = accent, checkedBorderColor = Color.Transparent,
            uncheckedThumbColor = Color.White, uncheckedTrackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.18f),
            uncheckedBorderColor = Color.Transparent,
        ))
    }
}

@Composable
private fun Choice(title: String, value: String, options: List<Pair<String, String>>, pick: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val menu: @Composable () -> Unit = {
        DropdownMenu(open, { open = false }) {
            for ((k, label) in options) DropdownMenuItem(text = { Text(label) }, onClick = { open = false; pick(k) })
        }
    }
    if (LocalPlatform.current.tv) {
        Box { SItem(title, value) { open = true }; menu() }
        return
    }
    // the web's .sx-sel: the name on the left, the value in a box on the right with a small arrow
    val c = MaterialTheme.colorScheme
    BoxWithConstraints(Modifier.fillMaxWidth()) {
    val phone = LocalCompact.current || maxWidth < 560.dp
    Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).clickable { open = true }.padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f).padding(end = 12.dp))
        Box {
            val box = RoundedCornerShape(12.dp)
            Row(
                Modifier.height(40.dp).widthIn(min = if (phone) 0.dp else 180.dp, max = if (phone) 170.dp else 260.dp).clip(box)
                    .background(c.surfaceContainerHigh).padding(start = 14.dp, end = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(value, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = !phone))
                Icon(Sym.KeyboardArrowDown.outline, null, Modifier.padding(start = 6.dp).size(18.dp), tint = c.onSurfaceVariant)
            }
            menu()
        }
    }
    }
}

/**
 * A choice of a few, as the web's .sx-seg: the options side by side in a grey groove, the chosen
 * one raised. A phone stacks it under the name, each option sharing the width. A TV: [Choice].
 */
@Composable
private fun Seg(title: String, sel: String, options: List<Pair<String, String>>, pick: (String) -> Unit) {
    if (LocalPlatform.current.tv) { Choice(title, options.firstOrNull { it.first == sel }?.second ?: options[0].second, options, pick); return }
    val c = MaterialTheme.colorScheme
    val dark = c.background.luminance() < 0.5f
    BoxWithConstraints(Modifier.fillMaxWidth()) {
    // stacked under the name when there is little room (a phone, a narrow window)
    val phone = LocalCompact.current || maxWidth < 560.dp
    val groove: @Composable (Modifier) -> Unit = { m ->
        Row(m.height(IntrinsicSize.Min).clip(RoundedCornerShape(14.dp)).background(c.onSurface.copy(alpha = 0.07f)).padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            for ((k, label) in options) {
                val on = k == sel
                val seg = RoundedCornerShape(10.dp)
                val bg by animateColorAsState(if (!on) Color.Transparent else if (dark) Color.White.copy(alpha = 0.13f) else c.surfaceContainerHigh, tween(Motion.SHORT))
                Box(
                    (if (phone) Modifier.weight(1f) else Modifier).fillMaxHeight().heightIn(min = 34.dp)
                        .then(if (on && !dark) Modifier.shadow(2.dp, seg) else Modifier)
                        .tvClickable(seg, sink = 0.96f) { pick(k) }.clip(seg).background(bg)
                        .padding(horizontal = if (phone) 4.dp else 14.dp, vertical = 6.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(label, fontSize = if (phone) 12.sp else 13.sp, lineHeight = 15.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center,
                        maxLines = 2, overflow = TextOverflow.Ellipsis, color = if (on) c.onSurface else c.onSurfaceVariant)
                }
            }
        }
    }
    if (phone) Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall)
        groove(Modifier.padding(top = 10.dp).fillMaxWidth())
    } else Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f).padding(end = 12.dp))
        groove(Modifier)
    }
    }
}

/** Everything the recommenders learned, and a way to change or wipe it. */
@Composable
fun LearnedScreen(app: AppState) {
    val t by app.store.taste.state.collectAsState()
    val st by app.store.settings.state.collectAsState()
    val parked by app.store.profiles.state.collectAsState()
    val names = remember(st.profile, parked) { Profiles.names(app.store) }
    var confirm by remember { mutableStateOf(false) }
    var naming by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<String?>(null) }
    var deleting by remember { mutableStateOf<String?>(null) }
    Narrow {
        LazyColumn(Modifier.fillMaxSize()) {
            item { SectionTitle(tr("Profiles")) }
            item {
                Text(
                    tr("Separate tastes, such as one for documentaries and one for music. What you watch teaches only the profile in use; switch it from Home."),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
            items(names, key = { "p:" + it }) { n ->
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(profileLabel(n), Modifier.weight(1f), maxLines = 1)
                    if (n == st.profile) Text(tr("In use"), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(horizontal = 12.dp))
                    else TextButton(onClick = { Profiles.switch(app.store, n); app.rec.clearCache(); clearHome() }) { Text(tr("Use")) }
                    Box {
                        var menu by remember { mutableStateOf(false) }
                        TextButton(onClick = { menu = true }) {
                            androidx.compose.material3.Icon(Sym.MoreVert.fill, tr("More"), Modifier.size(18.dp))
                        }
                        DropdownMenu(menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(text = { Text(tr("Export")) }, onClick = {
                                menu = false
                                val (file, bytes) = Profiles.export(app.store, n)
                                app.platform.saveFile(file, "application/json", bytes) { ok -> if (ok) app.toast(tr("Saved")) }
                            })
                            if (n.isNotEmpty()) {
                                DropdownMenuItem(text = { Text(tr("Rename")) }, onClick = { menu = false; renaming = n })
                                DropdownMenuItem(text = { Text(tr("Delete")) }, onClick = { menu = false; deleting = n })
                            }
                        }
                    }
                }
            }
            item {
                Row(Modifier.padding(horizontal = 8.dp)) {
                    TextButton(onClick = { naming = true }) { Text(tr("New profile")) }
                    TextButton(onClick = {
                        app.platform.openTextFile { text ->
                            if (text != null && importProfile(app, text) == null) app.toast(tr("This file isn't a TubeHaus profile"))
                        }
                    }) { Text(tr("Import a profile")) }
                }
            }
            if (names.size > 1) item { SectionTitle(tr("Profile: {p}").replace("{p}", profileLabel(st.profile))) }
            item {
                Column(Modifier.padding(16.dp)) {
                    Text(tr("What TubeHaus learned about you"), style = MaterialTheme.typography.titleLarge)
                    Text(
                        tr("Worked out on this device from what you watch, how much of it, and what you like, skip or hide. Old tastes fade by themselves. Nothing here is sent anywhere."),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp),
                    )
                    TextButton(onClick = { confirm = true }) { Text(tr("Start over")) }
                }
            }
            item { SectionTitle(tr("Channels")) }
            val ch = t.ch.entries.sortedByDescending { it.value }
            if (ch.isEmpty()) item { Empty(tr("Nothing yet")) }
            items(ch.take(100), key = { "c" + it.key }) { (cid, score) ->
                Score(t.names[cid] ?: cid, score, onClick = { app.go(Screen.Channel(cid, t.names[cid] ?: "")) }) {
                    app.store.taste.update { x -> x.copy(ch = x.ch - cid) }
                }
            }
            item { SectionTitle(tr("Topics")) }
            val kw = t.kw.entries.sortedByDescending { it.value }
            if (kw.isEmpty()) item { Empty(tr("Nothing yet")) }
            items(kw.take(150), key = { "k" + it.key }) { (k, score) ->
                Score(k, score, onClick = null) { app.store.taste.update { x -> x.copy(kw = x.kw - k) } }
            }
            if (t.hiddenChannels.isNotEmpty()) {
                item { SectionTitle(tr("Channels you hid")) }
                items(t.hiddenChannels, key = { "h$it" }) { cid ->
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(t.names[cid] ?: cid, Modifier.weight(1f))
                        TextButton(onClick = {
                            app.store.taste.update { x -> x.copy(hiddenChannels = x.hiddenChannels - cid, ch = x.ch - cid) }
                        }) { Text(tr("Show again")) }
                    }
                }
            }
        }
    }
    if (naming) NameDialog(tr("New profile"), "", { naming = false }) { name ->
        if (name in names) app.toast(tr("That name is already used"))
        else { Profiles.switch(app.store, name); app.rec.clearCache(); clearHome() }
    }
    renaming?.let { old ->
        NameDialog(tr("Rename"), old, { renaming = null }) { name ->
            if (name != old && !Profiles.rename(app.store, old, name)) app.toast(tr("That name is already used"))
        }
    }
    deleting?.let { n ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(tr("Delete the profile “{p}”?").replace("{p}", n)) },
            text = { Text(tr("What it learned is forgotten. Your library stays.")) },
            confirmButton = { TextButton(onClick = { Profiles.delete(app.store, n); app.rec.clearCache(); clearHome(); deleting = null }) { Text(tr("Delete")) } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(tr("Cancel")) } },
        )
    }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text(tr("Forget everything TubeHaus learned?")) },
        text = { Text(tr("Your subscriptions, history and playlists stay.")) },
        confirmButton = { TextButton(onClick = { Learn.reset(app.store); app.rec.clearCache(); confirm = false }) { Text(tr("Start over")) } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text(tr("Cancel")) } },
    )
}

@Composable
private fun Score(label: String, score: Double, onClick: (() -> Unit)?, remove: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().let { if (onClick != null) it.clickable(onClick = onClick) else it }.padding(horizontal = 16.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, Modifier.weight(1f), maxLines = 1)
        Box(Modifier.width(100.dp).height(6.dp).background(MaterialTheme.colorScheme.surfaceVariant)) {
            Box(Modifier.fillMaxWidth((abs(score) / 10).toFloat().coerceIn(0.02f, 1f)).height(6.dp).background(if (score >= 0) Blue else Red))
        }
        TextButton(onClick = remove) { Text(tr("Forget")) }
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outline)
}
