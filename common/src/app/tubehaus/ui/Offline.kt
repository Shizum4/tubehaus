package app.tubehaus.ui

import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.tubehaus.data.JsonFile
import app.tubehaus.engine.Caption
import app.tubehaus.engine.Format
import app.tubehaus.engine.Sys
import app.tubehaus.engine.Net
import app.tubehaus.engine.ServerVideo
import app.tubehaus.engine.Stream
import app.tubehaus.engine.Video
import app.tubehaus.engine.YouTube
import app.tubehaus.engine.oneDecimal
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

/** One downloaded file: the format it came from (with its index ranges) and where it lies. */
@Serializable
data class SavedFile(
    val itag: Int,
    val mime: String,
    val codecs: String,
    val width: Int = 0,
    val height: Int = 0,
    val fps: Int = 0,
    val bitrate: Int = 0,
    val size: Long = 0,
    val init: List<Long>? = null,
    val index: List<Long>? = null,
    val sampleRate: Int = 0,
    val channels: Int = 2,
    /** relative to the offline folder */
    val file: String,
)

/** captions saved with a video, cleaned WebVTT ([file] relative to the offline folder) */
@Serializable
data class SavedCaption(val lang: String, val name: String, val file: String)

@Serializable
data class SavedVideo(
    val id: String,
    val title: String,
    val author: String = "",
    val channelId: String = "",
    val lengthSec: Int = 0,
    val video: SavedFile,
    val audio: SavedFile,
    val at: Long = 0,
    /** the audio track's name when it isn't the original (a dub, audio description) */
    val audioName: String = "",
    val caption: SavedCaption? = null,
) {
    val size: Long get() = if (video.file == audio.file) video.size else video.size + audio.size
    fun asVideo() = Video(id, title, author, channelId, lengthSec)
}

@Serializable
enum class DownloadState { QUEUED, RUNNING, DONE, FAILED, CANCELLED }

@Serializable
data class DownloadTask(
    val video: Video,
    val height: Int,
    val track: String? = null,
    val caption: Caption? = null,
    val state: DownloadState = DownloadState.QUEUED,
    val error: String = "",
)

@Serializable
data class OfflineIndex(val items: Map<String, SavedVideo> = emptyMap())

/** "123 MB", "1.4 GB" */
fun sizeText(bytes: Long): String = when {
    bytes >= 1L shl 30 -> oneDecimal(bytes / (1024.0 * 1024 * 1024)) + " GB"
    else -> "${(bytes shr 20).coerceAtLeast(1)} MB"
}

/** a video's audio tracks to pick from: (track id, name), the original first; empty when it has one */
fun audioChoices(audio: List<Format>): List<Pair<String, String>> {
    val out = audio.filter { !it.drc && it.audioTrack != null }.distinctBy { it.audioTrack }.sortedBy { if (it.audioDefault) 0 else 1 }
        .map { f -> f.audioTrack!! to (f.audioTrackName ?: f.audioLang?.let { Sys.languageName(it, L.lang) } ?: f.audioTrack) }
    return if (out.size > 1) out else emptyList()
}

/** a label with the choice beside it; the choice opens a list */
@Composable
private fun Choice(label: String, now: String, options: List<String>, pick: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Box {
            TextButton(onClick = { open = true }) { Text(now, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            DropdownMenu(open, onDismissRequest = { open = false }) {
                options.forEachIndexed { i, o -> DropdownMenuItem(text = { Text(o) }, onClick = { open = false; pick(i) }) }
            }
        }
    }
}

/**
 * Which quality to save (asked once per download, the last choice is remembered), and where the
 * device can: the audio track (original, a dub, audio description) and captions to keep with it.
 */
@Composable
fun OfflineDialog(app: AppState, v: Video) {
    val heights = listOf(2160, 1440, 1080, 720, 480, 360)
    var pick by remember { mutableStateOf(app.store.settings.value.offlineHeight) }
    // the video's audio tracks and captions, asked for while the dialog is open
    var tracks by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    var caps by remember { mutableStateOf<List<Caption>>(emptyList()) }
    if (app.offline.pickTracks) LaunchedEffect(v.id) {
        runCatching { YouTube.stream(v.id) }.getOrNull()?.let { s -> tracks = audioChoices(s.audio); caps = s.captions }
    }
    var track by remember { mutableStateOf(0) }
    var cap by remember { mutableStateOf<Caption?>(null) }
    // with a server connected: kept on the server instead, and played from there on every device (#126)
    var onServer by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = { app.offline.asking = null },
        title = { Text(tr("Download")) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(v.title, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(bottom = 8.dp))
                for (h in heights) Row(
                    Modifier.fillMaxWidth().clickable { pick = h }.padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(pick == h, onClick = { pick = h })
                    Text(if (h == 360) "${h}p · " + tr("smallest") else "${h}p")
                }
                if (ServerVideo.on) Row(
                    Modifier.fillMaxWidth().clickable { onServer = !onServer }.padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    androidx.compose.material3.Checkbox(onServer, onCheckedChange = { onServer = it })
                    Column {
                        Text(tr("Keep on the server instead"))
                        Text(tr("Every device then plays it from the server"), style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                if (!onServer && tracks.isNotEmpty()) Choice(tr("Audio track"), tracks.getOrNull(track)?.second ?: "", tracks.map { it.second }) { track = it }
                if (!onServer && caps.isNotEmpty()) Choice(tr("Captions"), cap?.name ?: tr("Off"), listOf(tr("Off")) + caps.map { it.name }) { cap = caps.getOrNull(it - 1) }
                Text(tr("Saved to") + " " + app.offline.folder, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
                Text(tr("If the video isn't that sharp, the best it has is saved."), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
                Text(tr("For your own viewing only. Sharing or re-uploading it is your own responsibility."), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
            }
        },
        confirmButton = {
            TextButton(onClick = {
                app.store.settings.update { it.copy(offlineHeight = pick) }
                app.offline.asking = null
                if (onServer) app.scope.launch {
                    app.toast(tr("Keeping it on the server..."))
                    try {
                        ServerVideo.keep(v, pick)
                        app.toast(tr("Kept on the server"))
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        app.toast(tr(e.message ?: "The server couldn't save it"))
                    }
                } else app.offline.start(v, pick, tracks.getOrNull(track)?.takeIf { track > 0 }?.first, cap)
            }) { Text(tr("Download")) }
        },
        dismissButton = { TextButton(onClick = { app.offline.asking = null }) { Text(tr("Cancel")) } },
    )
}

/** More → "Keep after watching": these downloads stay although "Remove downloads once watched" is on */
fun AppState.keepDownloads(ids: Collection<String>, keep: Boolean) =
    store.settings.update { it.copy(keepDownloads = if (keep) it.keepDownloads + ids else it.keepDownloads - ids.toSet()) }

/** the menu entry for one video: only while it is downloaded and the removing is on */
@Composable
fun KeepDownloadItem(app: AppState, v: Video, close: () -> Unit) {
    val s by app.store.settings.state.collectAsState()
    if (!s.removeWatched || !app.offline.has(v.id)) return
    val keep = v.id in s.keepDownloads
    DropdownMenuItem(text = { Text(tr(if (keep) "Remove after watching" else "Keep after watching")) },
        leadingIcon = { androidx.compose.material3.Icon(Sym.DownloadDone.outline, null) },
        onClick = { close(); app.keepDownloads(listOf(v.id), !keep) })
}

/** where the saved videos are kept, and a way to change it (Downloads, and Settings → Feeds & focus) */
@Composable
fun DownloadFolder(app: AppState) {
    val scope = rememberCoroutineScope()
    var folder by remember { mutableStateOf(app.offline.folder) }
    var note by remember { mutableStateOf("") }
    var browsing by remember { mutableStateOf(false) }
    val move = { picked: String ->
        scope.launch {
            note = tr("Moving...")
            val ok = app.offline.moveTo(picked)
            folder = app.offline.folder
            note = if (ok) "" else if (app.offline.progress.isNotEmpty()) tr("Wait until the downloads finish, then try again.")
                else tr("TubeHaus can't write to that folder.")
        }
        Unit
    }
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(tr("Download folder"), style = MaterialTheme.typography.titleSmall)
            Text(folder, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
            // where the videos come from and where they go
            Text(tr("Videos come from YouTube and are saved here, one folder for each. Playing them needs no internet."),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (note.isNotEmpty()) Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
        if (app.platform.canPickFolder) TextButton(onClick = { app.platform.openFolder(folder) }) { Text(tr("Open")) }
        TextButton(onClick = {
            if (app.platform.canChooseFolder) { if (app.platform.needsAllFiles) app.platform.askAllFiles() else browsing = true }
            else app.platform.pickFolder(folder) { picked -> if (picked != null) move(picked) }
        }) { Text(tr("Change")) }
    }
    if (app.platform.needsAllFiles && app.platform.canChooseFolder) Text(
        tr("To pick a folder, switch on \"Allow access to all files\" for Hikari in the page that opens, then come back and press Change again."),
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 8.dp))
    if (browsing) app.platform.FolderBrowser(folder) { picked -> browsing = false; if (picked != null) move(picked) }
}

/** Library → Downloads: what is being saved or failed on top, then what is saved (it plays without internet). Press a video for a while to tick several. */
@Composable
fun DownloadsScreen(app: AppState, offlineHome: Boolean = false) {
    val saved by app.offline.saved.collectAsState()
    val tasks by app.offline.tasks.collectAsState()
    // a video deleted from the folder by hand is no longer listed; one put there by hand is
    LaunchedEffect(Unit) { app.offline.refresh() }
    val pending = tasks.filter { it.state != DownloadState.DONE }
    val items = saved.items.values.sortedByDescending { it.at }
    var note by remember { mutableStateOf("") }
    // "pending" or "saved": the question "remove all of these?" is open
    var confirm by remember { mutableStateOf("") }
    val ctl = remember { SelectionController() }
    SelectionScope(app, ctl) {
    Column(Modifier.fillMaxSize()) {
        if (ctl.active) {
            val ids = ctl.selected.keys.toSet()
            val retryable = pending.any { it.video.id in ids }
            SelectionBar(app, ctl, standard = false, extra = listOfNotNull(
                (tr("Retry") to { vs: List<Video> -> app.offline.retryAll(vs.map { it.id }) }).takeIf { retryable },
                tr("Remove") to { vs: List<Video> -> app.offline.removeAll(vs.map { it.id }) },
            ))
        }
    LazyColumn(Modifier.fillMaxSize()) {
        item {
            SectionTitle(tr("Downloads"))
            Text(
                if (items.isEmpty()) tr("Videos you download play here without internet.")
                else tr("{n} videos · {s} on this device").replace("{n}", "${items.size}").replace("{s}", sizeText(items.sumOf { it.size })),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 8.dp),
            )
            // where the files are, and a button to keep them somewhere else
            if (app.platform.canPickFolder || app.platform.canChooseFolder) DownloadFolder(app)
            if (note.isNotEmpty()) Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 8.dp))
        }
        if (pending.isNotEmpty()) item {
            Row(Modifier.fillMaxWidth().padding(end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                SectionTitle(tr("Downloading and failed") + " · ${pending.size}", Modifier.weight(1f))
                TextButton(onClick = { app.offline.retryAll() }) { Text(tr("Retry all")) }
                TextButton(onClick = { confirm = "pending" }) { Text(tr("Remove all")) }
            }
        }
        items(pending, key = { "p" + it.video.id }) { task -> DownloadTaskRow(app, task, ctl) }
        if (items.isNotEmpty()) item {
            Row(Modifier.fillMaxWidth().padding(end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                SectionTitle(tr("Downloaded") + " · ${items.size}", Modifier.weight(1f))
                TextButton(onClick = { confirm = "saved" }) { Text(tr("Remove all")) }
            }
        }
        items(items, key = { "s" + it.id }) { s ->
            VideoRow(s.asVideo(), app, extra = listOfNotNull(
                tr("Remove download") to { app.offline.remove(s.id) },
                if (app.platform.canPickFolder) tr("Save as one file") to {
                    note = tr("Saving as one file...")
                    app.offline.export(s.id) { p -> note = if (p != null) tr("Saved: ") + p else tr("Couldn't put it into one file.") }
                } else null,
            ))
            Text(
                listOfNotNull(if (s.video.height > 0) "${s.video.height}p" else null, s.audioName.ifEmpty { null }, s.caption?.name, sizeText(s.size)).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 16.dp, bottom = 6.dp),
            )
        }
    }
    }
    }
    if (confirm.isNotEmpty()) {
        val ids = if (confirm == "pending") pending.map { it.video.id } else items.map { it.id }
        AlertDialog(
            onDismissRequest = { confirm = "" },
            title = { Text(tr("Remove all {n} videos?").replace("{n}", "${ids.size}")) },
            text = { Text(tr(if (confirm == "pending") "They stop and leave the list." else "Their files are deleted from this device.")) },
            confirmButton = { TextButton(onClick = { app.offline.removeAll(ids); confirm = "" }) { Text(tr("Remove all"), color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { confirm = "" }) { Text(tr("Cancel")) } },
        )
    }
}

@Composable
private fun DownloadTaskRow(app: AppState, task: DownloadTask, ctl: SelectionController) {
    val video = task.video
    val selection = LocalVideoSelection.current
    Row(
        Modifier.fillMaxWidth().tvClickable(androidx.compose.foundation.shape.RoundedCornerShape(16.dp), onLongClick = { if (selection == null) ctl.begin(video) }) {
            if (selection != null) ctl.toggle(video)
        }.padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Thumb(video, app, Modifier.weight(0.3f), rounded = 8)
        Column(Modifier.weight(0.7f).padding(start = 12.dp)) {
            Text(video.title.ifBlank { video.id }, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val progress = app.offline.progress[video.id] ?: 0f
            if (task.state == DownloadState.RUNNING) {
                LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth().padding(top = 5.dp))
            }
            val label = when (task.state) {
                DownloadState.QUEUED -> tr("Waiting")
                DownloadState.RUNNING -> if (progress == 0f) tr("Starting...") else "${(progress * 100).toInt()}%"
                DownloadState.DONE -> tr("Saved to this device")
                DownloadState.FAILED -> task.error
                DownloadState.CANCELLED -> tr("Cancelled")
            }
            Text(label, style = MaterialTheme.typography.bodySmall,
                color = if (task.state == DownloadState.FAILED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (selection == null) when (task.state) {
            DownloadState.QUEUED, DownloadState.RUNNING -> TextButton(onClick = { app.offline.cancel(video.id) }) { Text(tr("Cancel")) }
            DownloadState.FAILED, DownloadState.CANCELLED -> TextButton(onClick = { app.offline.retry(video.id) }) { Text(tr("Retry")) }
            DownloadState.DONE -> TextButton(onClick = { app.watch(video) }) { Text(tr("Play")) }
        }
    }
}

/** Home without internet: the saved videos as the feed draws them, big pictures with the title and details below */
@Composable
fun OfflineHome(app: AppState) {
    val saved by app.offline.saved.collectAsState()
    LaunchedEffect(Unit) { app.offline.refresh() }
    val items = saved.items.values.sortedByDescending { it.at }.map { s ->
        s.asVideo().copy(viewsText = listOfNotNull(if (s.video.height > 0) "${s.video.height}p" else null, sizeText(s.size)).joinToString(" · "))
    }
    if (items.isEmpty()) {
        Column { SectionTitle(tr("Offline downloads")); Empty(tr("Videos you download play here without internet.")) }
        return
    }
    ItemGrid(items, app, header = { SectionTitle(tr("Offline downloads")) })
}
