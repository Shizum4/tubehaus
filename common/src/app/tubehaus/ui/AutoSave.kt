package app.tubehaus.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.tubehaus.engine.Sys
import kotlinx.coroutines.delay

/*
 * Save new videos by themselves: on a channel's page, "Save new videos" downloads each video the
 * channel puts out from then on (not the older ones), in the download quality from Settings, so they
 * are there to watch offline. Checked when the app opens and every half hour while it is open; never
 * on mobile data, and at most three a channel at a time.
 */

/** turns it on or off for a channel; on: only videos from now on */
fun AppState.setAutoSave(cid: String, on: Boolean) = store.settings.update { s ->
    if (on) s.copy(autoSave = s.autoSave + (cid to Sys.nowMs() / 1000))
    else s.copy(autoSave = s.autoSave - cid)
}

/** at the top of the app: the half-hourly look */
@Composable
fun AutoSaveRunner(app: AppState) {
    if (!app.platform.canDownload) return
    val any = app.store.settings.state.collectAsState().value.autoSave.isNotEmpty()
    LaunchedEffect(any) {
        if (!any) return@LaunchedEffect
        delay(20_000)              // after the app has settled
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

/** on a channel's page, beside Subscribe */
@Composable
fun AutoSaveButton(app: AppState, cid: String) {
    if (!app.platform.canDownload || cid.isEmpty()) return
    val on = cid in app.store.settings.state.collectAsState().value.autoSave
    val content: @Composable () -> Unit = {
        Icon(if (on) Sym.DownloadDone.outline else Sym.DownloadForOffline.outline, null, Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text(if (on) tr("Saving new videos") else tr("Save new videos"))
    }
    if (on) FilledTonalButton(onClick = { app.setAutoSave(cid, false); app.toast(tr("New videos won't be saved anymore")) },
        contentPadding = PaddingValues(horizontal = 14.dp), modifier = Modifier.height(36.dp)) { content() }
    else OutlinedButton(onClick = { app.setAutoSave(cid, true); app.toast(tr("New videos from this channel will be saved to watch offline")) },
        contentPadding = PaddingValues(horizontal = 14.dp), modifier = Modifier.height(36.dp)) { content() }
}

@Composable
fun ChannelDownloadActions(app: AppState, channelId: String) {
    if (!app.platform.canDownload || channelId.isEmpty()) return
    var selecting by androidx.compose.runtime.remember(channelId) { androidx.compose.runtime.mutableStateOf(false) }
    var confirmAll by androidx.compose.runtime.remember(channelId) { androidx.compose.runtime.mutableStateOf(false) }
    OutlinedButton(onClick = { confirmAll = true }) { Text("Save all videos") }
    OutlinedButton(onClick = { selecting = true }) { Text("Select videos") }
    if (confirmAll) AlertDialog(
        onDismissRequest = { confirmAll = false },
        title = { Text("Save all videos?") },
        text = { Text("Queue this channel’s available uploads for offline viewing. Large channels can use a lot of storage.") },
        confirmButton = {
            TextButton(onClick = {
                confirmAll = false
                app.scope.launch {
                    app.toast("Finding videos to save…")
                    var added = 0
                    try {
                        val seenTokens = hashSetOf<String>()
                        var page = channelVideoPage(channelId)
                        while (true) {
                            added += app.offline.startAll(downloadable(page), app.store.settings.value.offlineHeight)
                            val next = page.next ?: break
                            if (!seenTokens.add(next)) break
                            page = YouTube.browseMore(next)
                        }
                        app.toast(if (added == 0) "No new videos to download" else "Queued $added videos")
                    } catch (error: kotlinx.coroutines.CancellationException) {
                        throw error
                    } catch (error: Exception) {
                        app.toast("Couldn’t finish loading the channel. Queued $added videos.")
                    }
                }
            }) { Text("Save all") }
        },
        dismissButton = { TextButton(onClick = { confirmAll = false }) { Text("Cancel") } },
    )
    if (selecting) ChannelVideoSelection(app, channelId) { selecting = false }
}

private suspend fun channelVideoPage(id: String): Page<Item> {
    val home = YouTube.channel(id, null as String?)
    val videos = home.tabs.firstOrNull { it.kind == "videos" }
    return if (videos == null || videos == home.tabs.firstOrNull()) home.items else YouTube.channel(id, videos.params).items
}

private fun downloadable(page: Page<Item>): List<Video> =
    page.items.filterIsInstance<Video>().filter { !it.short && !it.live && !it.members }

@Composable
private fun ChannelVideoSelection(app: AppState, id: String, close: () -> Unit) {
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val videos = androidx.compose.runtime.remember(id) { androidx.compose.runtime.mutableStateListOf<Video>() }
    val selected = androidx.compose.runtime.remember(id) { androidx.compose.runtime.mutableStateMapOf<String, Video>() }
    var next by androidx.compose.runtime.remember(id) { androidx.compose.runtime.mutableStateOf<String?>(null) }
    var loading by androidx.compose.runtime.remember(id) { androidx.compose.runtime.mutableStateOf(false) }
    var error by androidx.compose.runtime.remember(id) { androidx.compose.runtime.mutableStateOf(false) }
    suspend fun load(more: Boolean) {
        if (loading) return
        loading = true
        try {
            error = false
            val page = if (more) next?.let { YouTube.browseMore(it) } ?: return else channelVideoPage(id)
            val previous = videos.mapTo(HashSet()) { it.id }
            videos.addAll(downloadable(page).filter { previous.add(it.id) })
            next = page.next.takeUnless { more && it == next }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            error = true
        } finally { loading = false }
    }
    LaunchedEffect(id) { load(false) }
    AlertDialog(
        onDismissRequest = close,
        title = { Text("Select videos") },
        text = {
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 380.dp)) {
                items(videos, key = { it.id }) { video ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(video.id in selected, onCheckedChange = { on ->
                            if (on) selected[video.id] = video else selected.remove(video.id)
                        })
                        Text(video.title, style = MaterialTheme.typography.bodyMedium)
                    }
                }
                item {
                    if (loading) Text("Loading…")
                    else if (error) TextButton(onClick = { scope.launch { load(videos.isNotEmpty()) } }) { Text("Retry") }
                    else if (next != null) TextButton(onClick = { scope.launch { load(true) } }) { Text("Load more") }
                    else if (videos.isEmpty()) Text("No videos to download")
                }
            }
        },
        confirmButton = {
            TextButton(enabled = selected.isNotEmpty(), onClick = {
                val count = app.offline.startAll(selected.values.toList(), app.store.settings.value.offlineHeight)
                app.toast(if (count == 0) "These videos are already saved or queued" else "Queued $count videos")
                close()
            }) { Text("Download ${selected.size}") }
        },
        dismissButton = { TextButton(onClick = close) { Text("Cancel") } },
    )
}
