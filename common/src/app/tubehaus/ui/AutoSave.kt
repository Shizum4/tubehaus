package app.tubehaus.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import app.tubehaus.engine.Item
import app.tubehaus.engine.Page
import app.tubehaus.engine.Video
import app.tubehaus.engine.YouTube
import kotlinx.coroutines.launch

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.tubehaus.engine.Sys
import kotlinx.coroutines.delay


fun AppState.setAutoSave(cid: String, on: Boolean) = store.settings.update { s ->
    if (on) s.copy(autoSave = s.autoSave + (cid to Sys.nowMs() / 1000))
    else s.copy(autoSave = s.autoSave - cid)
}

@Composable
fun AutoSaveRunner(app: AppState) {
    if (!app.platform.canDownload) return
    val any = app.store.settings.state.collectAsState().value.autoSave.isNotEmpty()
    LaunchedEffect(any) {
        if (!any) return@LaunchedEffect
        delay(20_000)
        while (true) {
            runCatching { autoSaveOnce(app) }
            delay(30 * 60_000L)
        }
    }
}

private suspend fun autoSaveOnce(app: AppState) {
    if (app.platform.metered()) return
    val s = app.store.settings.value
    for ((cid, since) in s.autoSave) {
        val fresh = runCatching { app.feed.channel(cid, 1800) }.getOrNull() ?: continue
        fresh.asSequence()
            .filter { it.publishedAt > since && !it.short && !it.live && !it.members }
            .filter { !app.offline.has(it.id) && !app.offline.downloading(it.id) }
            .sortedBy { it.publishedAt }.take(3)
            .forEach { app.offline.start(it, s.offlineHeight) }
    }
}

@Composable
fun AutoSaveButton(app: AppState, cid: String, modifier: Modifier = Modifier) {
    if (!app.platform.canDownload || cid.isEmpty()) return
    val on = cid in app.store.settings.state.collectAsState().value.autoSave
    val content: @Composable () -> Unit = {
        Icon(if (on) Sym.DownloadDone.outline else Sym.DownloadForOffline.outline, null, Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text(if (on) tr("Saving new videos") else tr("Save new videos"))
    }
    if (on) FilledTonalButton(onClick = { app.setAutoSave(cid, false); app.toast(tr("New videos won't be saved anymore")) },
        contentPadding = PaddingValues(horizontal = 14.dp), modifier = modifier.height(36.dp)) { content() }
    else FilledTonalButton(onClick = { app.setAutoSave(cid, true); app.toast(tr("New videos from this channel will be saved to watch offline")) },
        contentPadding = PaddingValues(horizontal = 14.dp), modifier = modifier.height(36.dp)) { content() }
}

@Composable
fun ChannelDownloadActions(app: AppState, channelId: String, modifier: Modifier = Modifier) {
    if (!app.platform.canDownload || channelId.isEmpty()) return
    var confirmAll by androidx.compose.runtime.remember(channelId) { androidx.compose.runtime.mutableStateOf(false) }
    FilledTonalButton(onClick = { confirmAll = true }, modifier = modifier) { Text("Save all videos") }
    if (confirmAll) AlertDialog(
        onDismissRequest = { confirmAll = false },
        title = { Text("Save all videos?") },
        text = { Text("Queue this channel’s available uploads for offline viewing. Large channels can use a lot of storage.") },
        confirmButton = {
            TextButton(onClick = {
                confirmAll = false
                app.saveAllUploads(listOf(channelId))
            }) { Text("Save all") }
        },
        dismissButton = { TextButton(onClick = { confirmAll = false }) { Text("Cancel") } },
    )
}

private fun AppState.saveAllUploads(channels: List<String>) = scope.launch {
    toast("Finding videos to save…")
    var added = 0
    var failed = 0
    for (cid in channels) {
        try {
            val seenTokens = hashSetOf<String>()
            var page = channelVideoPage(cid)
            while (true) {
                added += offline.startAll(downloadable(page), store.settings.value.offlineHeight)
                val next = page.next ?: break
                if (!seenTokens.add(next)) break
                page = YouTube.browseMore(next)
            }
        } catch (error: kotlinx.coroutines.CancellationException) {
            throw error
        } catch (error: Exception) {
            failed++
        }
    }
    toast(when {
        failed > 0 -> "Couldn’t finish loading $failed channels. Queued $added videos."
        added == 0 -> "No new videos to download"
        else -> "Queued $added videos"
    })
}

@Composable
fun GroupDownloadActions(app: AppState, channels: List<String>, feed: List<Video>) {
    if (!app.platform.canDownload || channels.isEmpty()) return
    var confirmAll by androidx.compose.runtime.remember(channels) { androidx.compose.runtime.mutableStateOf(false) }
    Row(Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) {
        FilledTonalButton(onClick = {
            val s = app.store.settings.value
            val since = Sys.nowMs() / 1000 - s.groupDays.coerceAtLeast(1) * 86400L
            val seen = app.store.lib.value.hist.mapTo(HashSet()) { it.id }
            val fresh = feed.filter { it.publishedAt >= since && it.id !in seen && !it.short && !it.live && !it.members }
            val added = app.offline.startAll(fresh, s.offlineHeight)
            app.toast(if (added == 0) "No new videos to download" else "Queued $added videos")
        }) { Text("Download new") }
        Spacer(Modifier.width(8.dp))
        FilledTonalButton(onClick = { confirmAll = true }) { Text("Download all") }
    }
    if (confirmAll) AlertDialog(
        onDismissRequest = { confirmAll = false },
        title = { Text("Download every video?") },
        text = { Text("Queue every upload of all ${channels.size} channels in this group. This can use a lot of storage.") },
        confirmButton = { TextButton(onClick = { confirmAll = false; app.saveAllUploads(channels) }) { Text("Download all") } },
        dismissButton = { TextButton(onClick = { confirmAll = false }) { Text("Cancel") } },
    )
}

private suspend fun channelVideoPage(id: String): Page<Item> {
    val home = YouTube.channel(id, null as String?)
    val videos = home.tabs.firstOrNull { it.kind == "videos" }
    return if (videos == null || videos == home.tabs.firstOrNull()) home.items else YouTube.channel(id, videos.params).items
}

private fun downloadable(page: Page<Item>): List<Video> =
    page.items.filterIsInstance<Video>().filter { !it.short && !it.live && !it.members }
