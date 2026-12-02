package app.tubehaus.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.tubehaus.data.JsonFile
import app.tubehaus.engine.Caption
import app.tubehaus.engine.Format
import app.tubehaus.engine.Vtt
import app.tubehaus.engine.Net
import app.tubehaus.engine.Stream
import app.tubehaus.engine.Video
import app.tubehaus.engine.YouTube
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.withContext
import okhttp3.Request
import okio.Path.Companion.toOkioPath
import okio.Path.Companion.toPath
import java.io.File
import java.io.FileOutputStream
import kotlin.coroutines.coroutineContext

// The downloader, Java's way (Android and the desktop): files and ranged requests through OkHttp.
// iOS plays HLS and has no downloads; its Offline is in common/ios.

/** the same format, pointing at the file: the players play it exactly as they play YouTube's */
fun SavedFile.format(f: File) = Format(
    itag = itag, url = f.toURI().toString(), mime = mime, codecs = codecs, width = width, height = height, fps = fps,
    bitrate = bitrate, contentLength = size, initRange = init?.let { it[0]..it[1] }, indexRange = index?.let { it[0]..it[1] },
    sampleRate = sampleRate, channels = channels,
)

/**
 * Videos saved on this device to watch without internet. The video and the audio are kept as
 * YouTube serves them (two files with their index), so no conversion is needed: Android's player
 * reads them through the same DASH description it uses online, the desktop's mpv opens them directly.
 */
class Offline(private val app: AppState) {
    /** the app's own folder: the list of saved videos always stays here */
    private val home = File(app.platform.dataDir.toString(), "offline")
    /** where the videos' files are: the folder picked in Downloads, or the app's own */
    private val dir: File get() = app.store.settings.value.offlineDir.ifEmpty { null }?.let(::File) ?: home
    private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val index = JsonFile(File(home, "index.json").toOkioPath(), OfflineIndex.serializer(), OfflineIndex(), io)
    private val journal = JsonFile(
        File(home, "jobs.json").toOkioPath(),
        kotlinx.serialization.builtins.ListSerializer(DownloadTask.serializer()),
        emptyList(), io,
    )
    val tasks: StateFlow<List<DownloadTask>> get() = journal.state
    val folder: String get() = dir.absolutePath

    /**
     * Moves the saved videos to [path] and keeps new ones there. Waits for no download: false
     * while one is under way, or when the folder can't be written; then nothing has moved.
     */
    suspend fun moveTo(path: String): Boolean = withContext(Dispatchers.IO) {
        if (journal.value.any { it.state in activeStates }) return@withContext false
        val from = dir
        val to = File(path)
        if (to.canonicalPath == from.canonicalPath) return@withContext true
        if (!to.isDirectory && !to.mkdirs() || !to.canWrite()) return@withContext false
        val moved = ArrayList<String>()
        fun move(a: File, b: File): Boolean { b.parentFile?.mkdirs(); return a.renameTo(b) || runCatching { a.copyTo(b, overwrite = true) }.isSuccess && a.delete() }
        // every file of every saved video (one flat file each, plus its captions)
        val names = index.value.items.values.flatMap { listOfNotNull(it.video.file, it.audio.file, it.caption?.file) }.distinct()
        for (name in names) {
            val a = File(from, name)
            if (!a.exists()) continue
            if (move(a, File(to, name))) moved += name
            else {
                // put back what already went, so every video still plays from where the list says
                File(to, name).delete()
                for (m in moved) move(File(to, m), File(from, m))
                return@withContext false
            }
        }
        app.store.settings.update { it.copy(offlineDir = if (to.canonicalPath == home.canonicalPath) "" else to.absolutePath) }
        refresh()
        true
    }
    val saved: StateFlow<OfflineIndex> get() = index.state

    /** downloads under way: video id → done 0..1 */
    val progress = mutableStateMapOf<String, Float>()
    /** the quality question is open for this video */
    var asking by mutableStateOf<Video?>(null)
    /** the download dialog can offer the audio tracks and captions */
    val pickTracks = true

    private val jobs = HashMap<String, Job>()
    fun has(id: String) = id in index.value.items
    fun downloading(id: String) = journal.value.any { it.video.id == id && it.state in activeStates }

    private val activeStates = setOf(DownloadState.QUEUED, DownloadState.RUNNING)

    fun restore() {
        journal.update { list -> list.map {
            if (has(it.video.id) && it.state in activeStates) it.copy(state = DownloadState.DONE)
            else if (it.state == DownloadState.RUNNING && it.video.id !in jobs) it.copy(state = DownloadState.QUEUED)
            else it
        } }
        if (journal.value.any { it.state in activeStates }) app.platform.keepDownloadsRunning()
        pump()
        refresh()
    }

    private val videoExt = setOf("mp4", "mkv", "webm", "m4v", "mov", "avi", "3gp", "ts")
    private val unsafe = Regex("[\\/:*?\"<>|\\p{Cntrl}]")
    /** "Title [id]": the name of a saved video's file in the folder (the id lets it be found again) */
    private fun fileBase(title: String, id: String) = (unsafe.replace(title, "_").trim().take(100).ifEmpty { id }) + " [$id]"

    /**
     * Looks at the folder: a video whose file was deleted by hand is no longer "downloaded", videos saved
     * the old way (a folder each) are put flat into the folder, and video files that were put there by
     * hand show up as saved videos too.
     */
    fun refresh() {
        io.launch {
            runCatching { reconcile() }
            runCatching { migrate() }
            runCatching { scan() }
        }
    }

    private fun reconcile() {
        val gone = index.value.items.values.filter { !File(dir, it.video.file).isFile || !File(dir, it.audio.file).isFile }.map { it.id }
        if (gone.isEmpty()) return
        index.update { it.copy(items = it.items - gone.toSet()) }
        journal.update { list -> list.filterNot { it.video.id in gone && it.state == DownloadState.DONE } }
        index.flushNow()
    }

    private fun migrate() {
        for (s in index.value.items.values.toList()) {
            if ('/' !in s.video.file) continue
            val ext = s.video.file.substringAfterLast('.')
            val base = fileBase(s.title, s.id)
            val out = File(dir, "$base.$ext")
            try {
                val v = File(dir, s.video.file)
                if (s.video.file == s.audio.file) { if (!v.renameTo(out)) { v.copyTo(out, overwrite = true); v.delete() } }
                else { Mux.join(v, File(dir, s.audio.file), out); v.delete(); File(dir, s.audio.file).delete() }
                val cap = s.caption?.let { c ->
                    val to = "$base.${c.lang}.vtt"
                    val f = File(dir, c.file)
                    if (f.isFile && (f.renameTo(File(dir, to)) || runCatching { f.copyTo(File(dir, to), true) }.isSuccess)) c.copy(file = to) else null
                }
                File(dir, s.id).deleteRecursively()
                index.update { it.copy(items = it.items + (s.id to s.copy(
                    video = s.video.copy(file = out.name, init = null, index = null), audio = s.audio.copy(file = out.name, init = null, index = null), caption = cap))) }
            } catch (_: Exception) { out.delete() }
        }
        index.flushNow()
    }

    private fun scan() {
        val known = index.value.items.values.flatMap { listOf(it.video.file, it.audio.file) }.toSet()
        val files = dir.listFiles()?.filter { it.isFile && !it.name.startsWith(".") && it.extension.lowercase() in videoExt && it.name !in known }.orEmpty()
        if (files.isEmpty()) return
        val add = LinkedHashMap<String, SavedVideo>()
        for (f in files) {
            val base = f.nameWithoutExtension
            val id = Regex("\\[([\\w-]{11})]$").find(base)?.groupValues?.get(1) ?: ("file-" + Integer.toHexString(f.name.hashCode()))
            val saved = SavedFile(itag = 0, mime = "video/" + f.extension.lowercase(), codecs = "", size = f.length(), file = f.name)
            add[id] = SavedVideo(id, base.removeSuffix(" [$id]").trim().ifEmpty { base }, "", "", 0, saved, saved, at = f.lastModified() / 1000)
        }
        index.update { cur -> cur.copy(items = cur.items + add.filterKeys { it !in cur.items }) }
        index.flushNow()
    }

    /** videos opened from outside (a file manager's "Open with"): played from where they are, not saved */
    private val opened = HashMap<String, Stream>()

    fun playLocal(uri: String, title: String): Video {
        val id = "file-" + Integer.toHexString(uri.hashCode())
        opened[id] = Stream(
            id = id, title = title, author = "", channelId = "", lengthSec = 0, views = 0,
            description = "", keywords = emptyList(), live = false, hls = uri,
            video = emptyList(), audio = emptyList(), captions = emptyList(), expiresAt = Long.MAX_VALUE, client = "offline",
        )
        return Video(id, title)
    }

    /** a saved video as a stream for the player; null when it isn't saved (or its files are gone) */
    fun stream(id: String): Stream? {
        opened[id]?.let { return it }
        val s = index.value.items[id] ?: return null
        val vf = File(dir, s.video.file)
        val af = File(dir, s.audio.file)
        if (!vf.isFile || !af.isFile) return null
        val caps = s.caption?.let { c -> File(dir, c.file).takeIf { it.isFile }?.let { listOf(Caption(c.lang, c.name, it.toURI().toString(), false)) } }
            ?: emptyList()
        // one file with the picture and the sound (every download since 1.8.1): the players open it as it is
        if (s.video.file == s.audio.file) return Stream(
            id = s.id, title = s.title, author = s.author, channelId = s.channelId, lengthSec = s.lengthSec, views = 0,
            description = "", keywords = emptyList(), live = false, hls = vf.toURI().toString(),
            video = emptyList(), audio = emptyList(), captions = caps, expiresAt = Long.MAX_VALUE, client = "offline",
        )
        return Stream(
            id = s.id, title = s.title, author = s.author, channelId = s.channelId, lengthSec = s.lengthSec, views = 0,
            description = "", keywords = emptyList(), live = false, hls = null,
            video = listOf(s.video.format(vf)), audio = listOf(s.audio.format(af)),
            captions = s.caption?.let { c -> File(dir, c.file).takeIf { it.isFile }?.let { listOf(Caption(c.lang, c.name, it.toURI().toString(), false)) } }
                ?: emptyList(),
            expiresAt = Long.MAX_VALUE, client = "offline",
        )
    }

    fun start(v: Video, maxHeight: Int, track: String? = null, caption: Caption? = null) {
        if (enqueue(listOf(DownloadTask(v, maxHeight, track, caption))) > 0) app.toast("Download queued")
    }

    fun startAll(videos: List<Video>, height: Int): Int = enqueue(videos.map { DownloadTask(it, height) })

    private fun enqueue(requests: List<DownloadTask>): Int {
        val running = journal.value.filter { it.state in activeStates }.mapTo(HashSet()) { it.video.id }
        val added = requests.distinctBy { it.video.id }.filter { task ->
            val v = task.video
            !has(v.id) && v.id !in running && !v.live && !v.short && !v.members && Regex("[\\w-]{11}").matches(v.id)
        }
        if (added.isEmpty()) return 0
        val ids = added.mapTo(HashSet()) { it.video.id }
        journal.update { list -> list.filterNot { it.video.id in ids } + added }
        journal.flushNow()
        app.platform.keepDownloadsRunning()
        pump()
        return added.size
    }

    private fun change(id: String, state: DownloadState, error: String = "") {
        journal.update { list -> list.map { if (it.video.id == id) it.copy(state = state, error = error) else it } }
    }

    private fun pump() {
        while (jobs.size < 2) {
            val task = journal.value.firstOrNull { it.state == DownloadState.QUEUED && it.video.id !in jobs } ?: return
            val id = task.video.id
            progress[id] = 0f
            change(id, DownloadState.RUNNING)
            jobs[id] = app.scope.launch {
                try {
                    val got = withContext(Dispatchers.IO) { download(task.video, task.height, task.track, task.caption) }
                    index.update { it.copy(items = it.items + (id to got)) }
                    index.flushNow()
                    change(id, DownloadState.DONE)
                } catch (e: CancellationException) {
                    withContext(Dispatchers.IO + kotlinx.coroutines.NonCancellable) { File(dir, ".$id").deleteRecursively() }
                    change(id, DownloadState.CANCELLED)
                    throw e
                } catch (e: Exception) {
                    withContext(Dispatchers.IO) { File(dir, ".$id").deleteRecursively() }
                    change(id, DownloadState.FAILED, (e.message ?: "Download failed").take(240))
                } finally {
                    progress.remove(id)
                    jobs.remove(id)
                    pump()
                }
            }
        }
    }

    fun cancel(id: String) {
        jobs[id]?.let { it.cancel(); return }
        if (downloading(id)) change(id, DownloadState.CANCELLED)
    }

    fun retry(id: String) {
        journal.value.firstOrNull { it.video.id == id && it.state !in activeStates }?.let {
            enqueue(listOf(it.copy(state = DownloadState.QUEUED, error = "")))
        }
    }

    fun retryFailed() {
        enqueue(journal.value.filter { it.state == DownloadState.FAILED }.map { it.copy(state = DownloadState.QUEUED, error = "") })
    }

    fun clearFinished() {
        journal.update { items -> items.filterNot { it.state == DownloadState.DONE || it.state == DownloadState.CANCELLED } }
    }

    /** the picture and the sound put together into one file next to the downloads; [done] gets its path, or null */
    fun export(id: String, done: (String?) -> Unit) {
        val s = index.value.items[id] ?: return done(null)
        io.launch {
            done(runCatching {
                val name = s.title.replace(Regex("[\\/:*?\"<>|\\p{Cntrl}]"), "_").trim().take(120).ifEmpty { id }
                val out = File(dir, name + "." + s.video.file.substringAfterLast('.'))
                if (s.video.file == s.audio.file) File(dir, s.video.file).copyTo(out, overwrite = true)
                else Mux.join(File(dir, s.video.file), File(dir, s.audio.file), out)
                out.absolutePath
            }.getOrNull())
        }
    }

    fun remove(id: String) = removeAll(listOf(id))

    /** takes videos off the device: their files, and their lines in the list of downloads */
    fun removeAll(ids: Collection<String>) {
        val set = ids.toSet()
        val gone = index.value.items.filterKeys { it in set }.values
        jobs.filterKeys { it in set }.values.forEach { it.cancel() }
        index.update { it.copy(items = it.items - set) }
        journal.update { items -> items.filterNot { it.video.id in set } }
        io.launch {
            for (s in gone) {
                for (f in listOfNotNull(s.video.file, s.audio.file, s.caption?.file).distinct()) File(dir, f).delete()
                // the old layout: a folder for the video
                if ('/' in s.video.file) File(dir, s.id).deleteRecursively()
            }
            for (id in set) File(dir, ".$id").deleteRecursively()
        }
    }

    /** puts the downloads that failed, were cancelled or are stuck in the queue again; [ids] only those, null: all of them */
    fun retryAll(ids: Collection<String>? = null) {
        val want = journal.value.filter { it.state != DownloadState.DONE && (ids == null || it.video.id in ids) }
        app.scope.launch {
            // one that is running is stopped first, then it starts again from the top
            for (t in want) jobs[t.video.id]?.cancelAndJoin()
            enqueue(want.map { it.copy(state = DownloadState.QUEUED, error = "") })
        }
    }

    // ------------------------------------------------------------------ downloading

    private suspend fun download(v: Video, maxHeight: Int, track: String?, caption: Caption?): SavedVideo {
        val owner = app.store.people.value.current
        suspend fun source() = app.platform.accountDownloadStream(app, v.id)
            ?.takeIf { app.store.people.value.current == owner && it.video.isNotEmpty() && it.audio.isNotEmpty() }
            ?: YouTube.stream(v.id)
        val s = source()
        if (s.live) error(tr("Live streams can't be downloaded"))
        val video = pickVideo(s.video, maxHeight) ?: error(tr("This video can't be downloaded"))
        val audio = pickAudio(s.audio, video, track) ?: error(tr("This video can't be downloaded"))
        val tmp = ".${v.id}"
        val folder = File(dir, tmp).apply { deleteRecursively(); mkdirs() }
        val base = fileBase(s.title.ifEmpty { v.title }, v.id)
        // the captions, cleaned as the player shows them; without them the video is still saved
        val cap = caption?.let { want ->
            runCatching {
                val c = s.captions.firstOrNull { it.lang == want.lang && it.name == want.name } ?: want
                val text = Vtt.clean(Net.get(YouTube.captionUrl(c)))
                require("-->" in text)
                val name = "$base.${c.lang}.vtt"
                File(dir, name).writeText(text)
                SavedCaption(c.lang, c.name, name)
            }.getOrNull()
        }
        val vName = "$tmp/video.${ext(video)}"
        val aName = "$tmp/audio.${ext(audio)}"
        val total = (video.contentLength + audio.contentLength).coerceAtLeast(1)
        var before = 0L
        val vSize = fetch(video, File(dir, vName), ::source) { got -> report(v.id, (before + got).toFloat() / total) }
        before = vSize
        val aSize = fetch(audio, File(dir, aName), ::source) { got -> report(v.id, (before + got).toFloat() / total) }
        if (!folder.isDirectory) error("folder gone")
        // always one file: the picture and the sound put together, the two parts removed
        val oneName = "$base.${ext(video)}"
        Mux.join(File(dir, vName), File(dir, aName), File(dir, oneName))
        folder.deleteRecursively()
        val size = File(dir, oneName).length()
        return SavedVideo(
            id = v.id, title = s.title.ifEmpty { v.title }, author = s.author.ifEmpty { v.author },
            channelId = s.channelId.ifEmpty { v.channelId }, lengthSec = s.lengthSec.takeIf { it > 0 } ?: v.lengthSec,
            video = saved(video, size, oneName).copy(init = null, index = null), audio = saved(audio, size, oneName).copy(init = null, index = null), at = System.currentTimeMillis() / 1000,
            audioName = if (track != null && audio.audioTrack == track) audio.audioTrackName ?: audio.audioLang ?: "" else "",
            caption = cap,
        )
    }

    private var lastReport = 0L
    private fun report(id: String, f: Float) {
        val now = System.currentTimeMillis()
        if (now - lastReport < 250 && f < 1f) return
        lastReport = now
        app.scope.launch { if (id in progress) progress[id] = f.coerceIn(0f, 1f) }
    }

    /**
     * Downloads one stream file in 10 MB pieces (one long request is slowed down by YouTube).
     * When the link expires or is refused part way, a fresh one is asked for and it carries on
     * where it stopped. Returns the size.
     */
    private suspend fun fetch(f: Format, out: File, source: suspend () -> Stream, progress: (Long) -> Unit): Long {
        val part = File(out.path + ".part")
        part.delete()
        var url = f.url
        var len = f.contentLength
        var have = 0L
        var renewed = 0
        FileOutputStream(part).use { sink ->
            while (len <= 0 || have < len) {
                coroutineContext.ensureActive()
                val to = if (len > 0) minOf(len - 1, have + CHUNK - 1) else have + CHUNK - 1
                val r = Net.client.newCall(Request.Builder().url(url).header("Range", "bytes=$have-$to").build()).execute()
                val code = r.code
                if (code == 403 || code == 410) {
                    r.close()
                    if (renewed++ >= 3) error("HTTP $code")
                    url = source().let { s -> (s.video + s.audio).firstOrNull { it.itag == f.itag }?.url } ?: error("HTTP $code")
                    continue
                }
                var got = 0L
                r.use {
                    if (code != 200 && code != 206) error("HTTP $code")
                    if (len <= 0) len = r.header("Content-Range")?.substringAfterLast('/')?.toLongOrNull()
                        ?: r.body?.contentLength()?.takeIf { code == 200 && it > 0 } ?: 0
                    val input = r.body?.byteStream() ?: error("empty")
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        sink.write(buf, 0, n)
                        got += n
                        progress(have + got)
                    }
                }
                have += got
                // a whole file in one answer, or nothing more to come: done
                if (code == 200 || got == 0L) break
            }
        }
        if (len > 0 && have < len) error(tr("The download stopped early"))
        if (!part.renameTo(out)) { out.delete(); part.renameTo(out) }
        return have
    }

    private fun saved(f: Format, size: Long, name: String) = SavedFile(
        itag = f.itag, mime = f.mime, codecs = f.codecs, width = f.width, height = f.height, fps = f.fps, bitrate = f.bitrate,
        size = size, init = f.initRange?.let { listOf(it.first, it.last) }, index = f.indexRange?.let { listOf(it.first, it.last) },
        sampleRate = f.sampleRate, channels = f.channels, file = name,
    )

    private fun ext(f: Format) = if (f.mime.endsWith("webm")) "webm" else if (f.isVideo) "mp4" else "m4a"

    companion object {
        private const val CHUNK = 10L shl 20

        /** the highest height up to [maxHeight]; at that height H.264 first (plays everywhere), then VP9, AV1 */
        fun pickVideo(list: List<Format>, maxHeight: Int): Format? {
            val usable = list.filter { it.indexRange != null && it.height > 0 }
            val fit = usable.filter { it.height <= maxHeight }.ifEmpty { usable.sortedBy { it.height }.take(1) }
            val top = fit.maxOfOrNull { it.height } ?: return null
            val rank = mapOf("h264" to 0, "vp9" to 1, "av1" to 2)
            return fit.filter { it.height == top }
                .sortedWith(compareBy<Format>({ rank[it.codecFamily] ?: 3 }, { -it.fps }, { -it.bitrate })).firstOrNull()
        }

        /**
         * the original-language audio (or the [track] asked for: a dub, audio description), in the
         * container that goes with the video (AAC with MP4, Opus with WebM)
         */
        fun pickAudio(list: List<Format>, video: Format, track: String? = null): Format? {
            val usable = list.filter { it.indexRange != null && !it.drc }
            val main = usable.filter { track != null && it.audioTrack == track }
                .ifEmpty { usable.filter { it.audioDefault } }.ifEmpty { usable }
            val want = if (video.mime.endsWith("webm")) "webm" else "mp4"
            return (main.filter { it.mime.endsWith(want) }.ifEmpty { main }).maxByOrNull { it.bitrate }
        }
    }
}

