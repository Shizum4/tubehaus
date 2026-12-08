package app.tubehaus.ui

import androidx.compose.material3.ModalBottomSheet
import app.tubehaus.engine.Details
import app.tubehaus.engine.Sys
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.scaleOut
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.tubehaus.engine.Stream
import app.tubehaus.engine.Video
import app.tubehaus.engine.YouTube
import app.tubehaus.engine.YtError
import app.tubehaus.rec.Learn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch










@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ShortsScreen(app: AppState) {
    val list = remember { mutableStateListOf<Video>() }
    var error by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val player = app.player
    val seeds = remember { mutableStateListOf<String>() }
    suspend fun more() {
        if (loading) return
        loading = true
        try {
            val got = app.rec.shorts(10, list.map { it.id }.toSet(), seeds.toList())
            list.addAll(got.filter { g -> list.none { it.id == g.id } })
            error = if (list.isEmpty()) tr("No Shorts found") else null
        } catch (e: Exception) {
            if (list.isEmpty()) error = e.message
        } finally { loading = false }
    }
    LaunchedEffect(Unit) {
        app.shortFirst?.let { list.add(it); seeds.add(it.id); app.shortFirst = null }
        more()
    }
    val pager = rememberPagerState { list.size }
    val streams = remember { mutableStateMapOf<String, Stream>() }
    val fetching = remember { HashMap<String, Deferred<Result<Stream>>>() }
    var current by remember { mutableStateOf<Video?>(null) }
    var watchStart by remember { mutableStateOf(0L) }

    suspend fun streamOf(id: String): Stream {
        streams[id]?.let { return it }
        val d = fetching.getOrPut(id) { scope.async { runCatching { YouTube.stream(id) } } }
        return try { d.await().getOrThrow().also { streams[id] = it } } finally { fetching.remove(id) }
    }

    fun ahead(page: Int) {
        for (p in listOf(page + 1, page + 2, page - 1)) {
            val n = list.getOrNull(p) ?: continue
            if (n.id !in streams && n.id !in fetching) scope.launch { runCatching { streamOf(n.id) } }
        }
    }

    fun learnFrom(v: Video) {
        val s = streams[v.id] ?: return
        val st = player.state.value
        if (st.videoId != v.id) return
        val spent = (Sys.nowMs() - watchStart) / 1000.0
        val liked = app.store.inList("likes", v.id)
        Learn.learn(
            app.store, v.copy(title = v.title.ifEmpty { s.title }, channelId = s.channelId, author = s.author), s.keywords, spent, s.lengthSec.toDouble().coerceAtLeast(1.0),
            liked = liked, disliked = app.store.inList("dislikes", v.id), short = true,
        )
        if (liked || spent >= 0.8 * s.lengthSec) { seeds.remove(v.id); seeds.add(0, v.id) }
    }

    fun go(by: Int) {
        val to = (pager.currentPage + by).coerceIn(0, maxOf(0, list.size - 1))
        if (to != pager.currentPage) scope.launch { pager.animateScrollToPage(to) }
    }

    LaunchedEffect(pager) {
        snapshotFlow { pager.currentPage to list.getOrNull(pager.currentPage) }.collect { (page, got) ->
            val v = got ?: return@collect
            if (current?.id == v.id) return@collect
            current?.let { learnFrom(it) }
            current = v
            if (page >= list.size - 4) scope.launch { more() }
            ahead(page)
            try {
                val s = streamOf(v.id)
                if (current?.id != v.id) return@collect
                watchStart = Sys.nowMs()
                player.load(s, PlayOptions(maxHeight = 720, loop = true, volume = app.store.settings.value.volume, title = s.title, artist = s.author, artwork = v.thumb))
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) { if (current?.id == v.id) current = null; throw e }
                app.toast(if ((e as? YtError)?.kind == YtError.Kind.LOGIN) tr(BOT_CHECK) else e.message ?: tr("This video can't be played"))
                if ((e as? YtError)?.kind != YtError.Kind.LOGIN) {
                    delay(1200)
                    if (current?.id == v.id) go(1)
                }
            }
        }
    }
    DisposableEffect(Unit) {
        app.shortsKeys = { key ->
            when (key) {
                Key.DirectionDown, Key.PageDown -> { go(1); true }
                Key.DirectionUp, Key.PageUp -> { go(-1); true }
                else -> playerKey(app, key)
            }
        }
        onDispose {
            app.shortsKeys = null
            current?.let { learnFrom(it) }
            player.stop()
        }
    }

    Box(Modifier.fillMaxSize().background(Color.Black).wheelPages(pager, scope)) {
        when {
            list.isEmpty() && error != null -> Problem(error!!) { scope.launch { more() } }
            list.isEmpty() -> CircularProgressIndicator(Modifier.align(Alignment.Center), color = Color.White)
            else -> VerticalPager(pager, Modifier.fillMaxSize(), beyondViewportPageCount = 1, key = { list[it].id }) { page ->
                val v = list[page]
                ShortPage(app, v, streams[v.id], active = current?.id == v.id)
            }
        }
        if (!app.platform.touch && list.isNotEmpty()) {
            Column(Modifier.align(Alignment.CenterEnd).padding(end = 24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                RoundAction(Sym.KeyboardArrowUp.fill, tr("Previous")) { go(-1) }
                RoundAction(Sym.KeyboardArrowDown.fill, tr("Next")) { go(1) }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
private fun Modifier.wheelPages(pager: PagerState, scope: CoroutineScope): Modifier = pointerInput(pager) {
    var last = 0L
    awaitPointerEventScope {
        while (true) {
            val e = awaitPointerEvent(PointerEventPass.Initial)
            if (e.type != PointerEventType.Scroll) continue
            val dy = e.changes.sumOf { it.scrollDelta.y.toDouble() }
            e.changes.forEach { it.consume() }
            val now = Sys.nowMs()
            if (dy == 0.0 || now - last < 350 || pager.isScrollInProgress) continue
            last = now
            val to = (pager.currentPage + if (dy > 0) 1 else -1).coerceIn(0, maxOf(0, pager.pageCount - 1))
            scope.launch { pager.animateScrollToPage(to) }
        }
    }
}

@Composable
private fun ShortPage(app: AppState, v: Video, s: Stream?, active: Boolean) {
    val player = app.player
    val st by player.state.collectAsState()
    val lib by app.store.lib.state.collectAsState()
    val full = s?.asVideo() ?: v
    val liked = lib.likes.any { it.id == v.id }
    val disliked = v.id in lib.dislikes
    val hearts = remember { mutableStateListOf<Pair<Int, Offset>>() }
    var heartNo by remember { mutableIntStateOf(0) }
    var fast by remember { mutableStateOf(false) }
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    val mine = active && st.videoId == v.id
    var comments by remember { mutableStateOf(false) }
    var info by remember(v.id) { mutableStateOf<Details?>(null) }
    LaunchedEffect(comments) { if (comments && info == null) info = runCatching { YouTube.details(v.id) }.getOrNull() ?: Details() }

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Box(
            (if (LocalCompact.current) Modifier.fillMaxSize() else Modifier.fillMaxHeight().aspectRatio(9f / 16f, matchHeightConstraintsFirst = true))
                .pointerInput(v.id) {
                    var runUntil = 0L
                    fun like(at: Offset, t: Long) {
                        if (!app.store.inList("likes", v.id)) app.store.setInList("likes", full, true)
                        hearts.add(heartNo++ to at)
                        haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.Confirm)
                        runUntil = t + 600
                    }
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        if (down.uptimeMillis < runUntil) {
                            val up = waitForUpOrCancellation() ?: return@awaitEachGesture
                            up.consume(); like(up.position, up.uptimeMillis)
                            return@awaitEachGesture
                        }
                        var moved = false
                        val up = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                            waitForUpOrCancellation().also { if (it == null) moved = true }
                        }
                        if (moved) return@awaitEachGesture
                        if (up == null) {
                            val before = player.state.value.speed
                            if (!player.state.value.playing || before >= 2f) return@awaitEachGesture
                            player.setSpeed(2f); fast = true
                            haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                            try {
                                while (true) {
                                    val e = awaitPointerEvent()
                                    e.changes.forEach { if (it.pressed) it.consume() }
                                    if (e.changes.none { it.pressed }) break
                                }
                            } finally { player.setSpeed(before); fast = false }
                            return@awaitEachGesture
                        }
                        up.consume()
                        val second = withTimeoutOrNull(viewConfiguration.doubleTapTimeoutMillis) { awaitFirstDown() }
                        if (second == null) { if (player.state.value.playing) player.pause() else player.play(); return@awaitEachGesture }
                        like(second.position, second.uptimeMillis)
                        waitForUpOrCancellation()?.consume()
                    }
                },
        ) {
            if (!app.store.settings.value.hideThumbs) Img(v.thumb, Modifier.fillMaxSize())
            if (mine) player.View(Modifier.fillMaxSize())
            AnimatedVisibility(mine && !st.playing && !st.buffering, Modifier.align(Alignment.Center),
                enter = fadeIn(tween(Motion.SHORT)) + scaleIn(spring(dampingRatio = 0.55f, stiffness = 600f), initialScale = 1.4f),
                exit = fadeOut(tween(Motion.SHORT)) + scaleOut(tween(Motion.SHORT), targetScale = 0.8f)) {
                Box(Modifier.size(84.dp).background(Color(0x55000000), CircleShape), contentAlignment = Alignment.Center) {
                    Icon(Sym.PlayArrow.fill, null, tint = Color.White, modifier = Modifier.size(56.dp))
                }
            }
            if (active && st.buffering) {
                CircularProgressIndicator(Modifier.align(Alignment.Center).size(40.dp), color = Color.White, strokeWidth = 3.dp)
            }
            for ((n, at) in hearts.toList()) androidx.compose.runtime.key(n) { Heart(at, n) { hearts.removeAll { it.first == n } } }
            AnimatedVisibility(fast, Modifier.align(Alignment.TopCenter).padding(top = 56.dp), enter = fadeIn(tween(Motion.SHORT)), exit = fadeOut(tween(Motion.SHORT))) {
                Text("2x  ▸▸", color = Color.White, fontWeight = FontWeight.Bold,
                    modifier = Modifier.background(Color(0x99000000), androidx.compose.foundation.shape.RoundedCornerShape(50)).padding(horizontal = 14.dp, vertical = 6.dp))
            }
            Column(Modifier.align(Alignment.BottomStart).fillMaxWidth()
                .background(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Color.Transparent, Color(0x99000000))))
                .padding(start = 14.dp, end = 14.dp, top = 40.dp, bottom = 6.dp)) {
                val author = s?.author ?: v.author
                val cid = s?.channelId ?: v.channelId
                if (author.isNotEmpty()) Text(
                    "@$author", color = Color.White, fontWeight = FontWeight.Medium,
                    modifier = Modifier.clickable { if (cid.isNotEmpty()) app.go(Screen.Channel(cid, author)) },
                )
                Text(s?.title ?: v.title, color = Color.White, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 4.dp, end = 64.dp))
                if (mine && st.durationMs > 0) {
                    Track(
                        value = (st.positionMs.toFloat() / st.durationMs).coerceIn(0f, 1f), color = Red,
                        onDrag = {}, onDone = { f -> player.seekTo((f * st.durationMs).toLong()) },
                        modifier = Modifier.fillMaxWidth(),
                        label = tr("Seek bar"), state = tr("{a} of {b}").replace("{a}", durationMs(st.positionMs)).replace("{b}", durationMs(st.durationMs)),
                    )
                }
            }
            Column(Modifier.align(Alignment.BottomEnd).padding(end = 8.dp, bottom = 96.dp), verticalArrangement = Arrangement.spacedBy(14.dp),
                horizontalAlignment = Alignment.CenterHorizontally) {
                RoundAction(if (liked) Sym.ThumbUp.fill else Sym.ThumbUp.outline, tr("Like"), on = liked) { app.store.setInList("likes", full, !liked) }
                RoundAction(if (disliked) Sym.ThumbDown.fill else Sym.ThumbDown.outline, tr("Dislike"), on = disliked) { app.store.setInList("dislikes", full, !disliked) }
                if (!app.store.settings.value.hideComments) RoundAction(Sym.Comment.outline, tr("Comments")) { comments = true }
                RoundAction(Sym.Share.outline, tr("Share")) { app.share(v.title, "https://youtube.com/shorts/${v.id}") }
            }
        }
    }
    if (comments) ModalBottomSheet(onDismissRequest = { comments = false }) {
        val d = info
        val token = d?.commentsToken
        Box(Modifier.fillMaxWidth().fillMaxHeight(0.7f)) {
            when {
                d == null -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                token == null -> Text(tr("No comments"), Modifier.align(Alignment.Center))
                else -> CommentsPanel(app, token, d) { comments = false }
            }
        }
    }
}

@Composable
private fun RoundAction(icon: ImageVector, label: String, on: Boolean = false, onClick: () -> Unit) {
    val pop = remember { Animatable(1f) }
    var was by remember { mutableStateOf(on) }
    LaunchedEffect(on) {
        if (on && !was) { pop.snapTo(0.7f); pop.animateTo(1f, spring(dampingRatio = 0.4f, stiffness = 500f)) }
        was = on
    }
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        IconButton(onClick = { haptic.performHapticFeedback(if (on) androidx.compose.ui.hapticfeedback.HapticFeedbackType.ToggleOff else androidx.compose.ui.hapticfeedback.HapticFeedbackType.ToggleOn); onClick() }, modifier = Modifier.size(48.dp).graphicsLayer { scaleX = pop.value; scaleY = pop.value }.background(Color(0x40FFFFFF), CircleShape)) {
            Icon(icon, label, tint = Color.White, modifier = Modifier.size(26.dp))
        }
        Text(label, color = Color.White, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(top = 4.dp))
    }
}


@Composable
private fun Heart(at: Offset, n: Int, done: () -> Unit) {
    val t = remember { Animatable(0f) }
    val tilt = remember { listOf(-18f, 12f, -8f, 20f, -14f, 6f)[n % 6] }
    LaunchedEffect(Unit) { t.animateTo(1f, tween(800, easing = androidx.compose.animation.core.LinearEasing)); done() }
    val d = LocalDensity.current
    val half = with(d) { 48.dp.toPx() }
    Icon(Sym.Favorite.fill, null, tint = Red, modifier = Modifier.size(96.dp).graphicsLayer {
        val p = t.value
        val grow = if (p < 0.25f) { val q = p / 0.25f; 0.4f + 0.8f * q - 0.2f * q * q } else 1f + (p - 0.25f) * 0.25f
        scaleX = grow; scaleY = grow
        rotationZ = tilt
        translationX = at.x - half
        translationY = at.y - half - (if (p > 0.35f) (p - 0.35f) * 260f else 0f)
        alpha = if (p < 0.6f) 1f else (1f - (p - 0.6f) / 0.4f).coerceIn(0f, 1f)
    })
}
