package app.tubehaus.desktop

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import app.tubehaus.engine.Caption
import app.tubehaus.engine.Format
import app.tubehaus.engine.Net
import app.tubehaus.engine.ServerVideo
import app.tubehaus.engine.Stream
import app.tubehaus.engine.YouTube
import app.tubehaus.ui.PlayOptions
import app.tubehaus.ui.PlayerState
import app.tubehaus.ui.VideoPlayer
import com.sun.jna.Memory
import com.sun.jna.Pointer
import com.sun.jna.ptr.DoubleByReference
import com.sun.jna.ptr.PointerByReference
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.FilterMipmap
import org.jetbrains.skia.FilterMode
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.MipmapMode
import org.jetbrains.skia.Rect
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import javax.swing.SwingUtilities
import kotlin.concurrent.thread
import kotlin.math.min
import kotlin.math.roundToInt

class MpvPlayer : VideoPlayer {
    private val st = MutableStateFlow(PlayerState())
    override val state: StateFlow<PlayerState> = st

    private var lib by mutableStateOf(LibMpv.load())
    private var h: Pointer? = null
    private val lock = Any()

    private var stream: Stream? = null
    private var opts = PlayOptions()
    private var pinned = 0
    private var audioLang: String? = null
    private var caption: Caption? = null
    private var translateTo: String? = null
    @Volatile private var loadedCaption: Caption? = null
    @Volatile private var loadedTranslate: String? = null
    @Volatile private var audioUrl: String? = null
    @Volatile private var audioRetried = false
    private var soundBad = 0

    val available get() = lib != null

    private class Target(val w: Int, val h: Int) {
        val bitmap = Bitmap().apply {
            allocPixels(ImageInfo(w, h, ColorType.RGB_888X, ColorAlphaType.OPAQUE), (w * 4 + 63) / 64 * 64)
        }
        val addr = Pointer(bitmap.peekPixels()!!.addr)
    }

    private var render: Pointer? = null
    private val renderLock = Any()
    private val wake = Semaphore(0)
    private val onUpdate = LibMpv.UpdateCallback { if (wake.availablePermits() == 0) wake.release() }
    private val apiType = LibMpv.cString("sw")
    private val pixelFormat = LibMpv.cString("rgb0")
    private val swSize = Memory(8)
    private val stride = Memory(8)
    private var target: Target? = null
    @Volatile private var front: Image? = null
    private val unfreed = java.util.concurrent.atomic.AtomicInteger(0)
    private val sampling = FilterMipmap(FilterMode.LINEAR, MipmapMode.NONE)
    private val frames = mutableIntStateOf(0)
    @Volatile private var view = IntSize.Zero
    @Volatile private var views = 0
    @Volatile private var closing = false
    @Volatile private var redraw = false

    private fun mpv(): Pointer? {
        synchronized(lock) {
            h?.let { return it }
            if (closing) return null
            val l = lib ?: return null
            LibMpv.cNumbers()
            val p = l.mpv_create() ?: run { LibMpv.wontStart = true; return null }
            fun o(k: String, v: String) = l.mpv_set_option_string(p, k, v)
            o("vo", "libmpv")
            if (o("hwdec", "auto-copy-safe") < 0) o("hwdec", "auto-copy")
            o("idle", "yes"); o("keep-open", "no"); o("ytdl", "no")
            o("input-default-bindings", "no"); o("input-vo-keyboard", "no"); o("osc", "no")
            o("cache", "yes"); o("cache-secs", "300"); o("demuxer-readahead-secs", "300")
            o("demuxer-max-bytes", "150MiB"); o("demuxer-max-back-bytes", "50MiB")
            o("sub-auto", "no"); o("sub-font-size", "42")
            boxStyle = if (o("sub-border-style", "background-box") >= 0) "background-box" else "opaque-box"
            box = boxStyle == "background-box" || o("sub-border-style", "opaque-box") >= 0
            if (box) o("sub-shadow-offset", "0") else o("sub-border-size", "2.5")
            capOpts { k, v -> o(k, v) }
            o("audio-display", "no"); o("audio-client-name", "TubeHaus")
            o("audio-device", audioDevice.ifEmpty { "auto" })
            o("terminal", "no"); o("msg-level", "all=warn")
            if (l.mpv_initialize(p) < 0) { l.mpv_terminate_destroy(p); return null }
            val res = PointerByReference()
            if (l.mpv_render_context_create(res, p, LibMpv.params(LibMpv.RENDER_PARAM_API_TYPE to apiType)) >= 0) {
                render = res.value
                l.mpv_render_context_set_update_callback(res.value, onUpdate, null)
                thread(isDaemon = true, name = "mpv-render") { renderLoop(l) }
            }
            h = p
            thread(isDaemon = true, name = "mpv-events") { events(l, p) }
            thread(isDaemon = true, name = "mpv-state") { poll(l, p) }
            return p
        }
    }

    private fun renderLoop(l: LibMpv) {
        while (!closing) {
            wake.tryAcquire(250, TimeUnit.MILLISECONDS)
            synchronized(renderLock) {
                val ctx = render ?: return
                val fresh = l.mpv_render_context_update(ctx) and LibMpv.RENDER_UPDATE_FRAME != 0L
                if (!fresh && !redraw) return@synchronized
                if (views == 0 || unfreed.get() > 2) return@synchronized
                val (w, h) = target() ?: return@synchronized
                redraw = false
                val t = target?.takeIf { it.w == w && it.h == h } ?: Target(w, h).also { target?.bitmap?.close(); target = it }
                swSize.setInt(0, w); swSize.setInt(4, h)
                stride.setLong(0, t.bitmap.rowBytes.toLong())
                val p = LibMpv.params(
                    LibMpv.RENDER_PARAM_SW_SIZE to swSize,
                    LibMpv.RENDER_PARAM_SW_FORMAT to pixelFormat,
                    LibMpv.RENDER_PARAM_SW_STRIDE to stride,
                    LibMpv.RENDER_PARAM_SW_POINTER to t.addr,
                )
                if (l.mpv_render_context_render(ctx, p) >= 0) {
                    t.bitmap.notifyPixelsChanged()
                    show(Image.makeFromBitmap(t.bitmap))
                }
            }
        }
    }

    private fun target(): Pair<Int, Int>? {
        val v = view
        if (v.width < 2 || v.height < 2) return null
        val s = min(1.0, min(1920.0 / v.width, 1080.0 / v.height))
        return (v.width * s).roundToInt().coerceAtLeast(2) to (v.height * s).roundToInt().coerceAtLeast(2)
    }

    private fun show(img: Image?) {
        val old = front
        front = img
        frames.intValue++
        if (old != null) {
            unfreed.incrementAndGet()
            SwingUtilities.invokeLater { old.close(); unfreed.decrementAndGet() }
        }
    }

    private fun clearPicture() = show(null)

    private fun cmd(vararg a: String) {
        val p = mpv() ?: return
        lib!!.mpv_command(p, arrayOf(*a, null))
    }

    @Volatile private var capStyle = Triple(100, 75, 0)
    @Volatile private var box = true
    @Volatile private var boxStyle = "opaque-box"

    private fun capOpts(o: (String, String) -> Unit) {
        val (size, bg, pos) = capStyle
        o("sub-scale", (size / 100.0).toString())
        if (box) {
            if (bg > 0) {
                val c = "#%02X080808".format(bg * 255 / 100)
                o("sub-border-style", boxStyle); o("sub-back-color", c)
                o("sub-border-color", if (boxStyle == "background-box") "#00000000" else c)
                o("sub-border-size", if (boxStyle == "background-box") "6" else "3")
            }
            else { o("sub-border-style", "outline-and-shadow"); o("sub-border-color", "#FF000000"); o("sub-border-size", "2.5") }
        }
        o("sub-align-y", if (pos == 2) "top" else "bottom")
        o("sub-margin-y", if (pos == 1) "160" else "40")
    }

    override fun setCaptionStyle(size: Int, bg: Int, pos: Int) {
        capStyle = Triple(size, bg, pos)
        if (h != null) capOpts { k, v -> set(k, v) }
    }

    override fun setReadAhead(long: Boolean) {
        longAhead = long
        set("cache-secs", if (long) "1200" else "300"); set("demuxer-readahead-secs", if (long) "1200" else "300")
        memory()
    }

    @Volatile private var longAhead = false
    @Volatile private var bufferMb = 0
    override val memoryLimit get() = true

    override fun setBufferMb(mb: Int) {
        bufferMb = mb
        memory()
    }

    private fun memory() {
        if (bufferMb > 0) {
            set("demuxer-max-bytes", "${bufferMb * 3 / 4}MiB"); set("demuxer-max-back-bytes", "${maxOf(bufferMb / 4, 1)}MiB")
        } else {
            set("demuxer-max-bytes", if (longAhead) "2GiB" else "150MiB"); set("demuxer-max-back-bytes", "50MiB")
        }
    }

    @Volatile private var audioDevice = ""

    override fun audioDevices(): List<Pair<String, String>> {
        val p = mpv() ?: return emptyList()
        val text = str(lib!!, p, "audio-device-list") ?: return emptyList()
        return runCatching {
            kotlinx.serialization.json.Json.parseToJsonElement(text).jsonArray.mapNotNull { e ->
                val o = e.jsonObject
                val name = o["name"]?.jsonPrimitive?.content ?: return@mapNotNull null
                name to (o["description"]?.jsonPrimitive?.content ?: "")
            }
        }.getOrDefault(emptyList())
    }

    override fun setAudioDevice(name: String) {
        if (name == audioDevice) return
        audioDevice = name
        val p = h ?: return
        set("audio-device", name.ifEmpty { "auto" })
        val l = lib!!
        if (stream != null && str(l, p, "current-tracks/audio/id") == null) {
            val n = num(l, p, "track-list/count")?.toInt() ?: 0
            (0 until n).firstOrNull { str(l, p, "track-list/$it/type") == "audio" }
                ?.let { str(l, p, "track-list/$it/id") }?.let { set("aid", it) }
        }
    }

    private fun set(k: String, v: String) {
        val p = mpv() ?: return
        lib!!.mpv_set_property_string(p, k, v)
    }

    private fun events(l: LibMpv, p: Pointer) {
        while (true) {
            val e = l.mpv_wait_event(p, 1.0)
            when (e.getInt(0)) {
                LibMpv.EVENT_SHUTDOWN -> return
                LibMpv.EVENT_END_FILE -> {
                    val data = e.getPointer(16)
                    val reason = data?.getInt(0) ?: -1
                    if (reason == LibMpv.END_FILE_REASON_EOF && st.value.videoId != null) st.update { it.copy(ended = true, playing = false) }
                    if (reason == LibMpv.END_FILE_REASON_ERROR) st.update { it.copy(error = "Playback failed", buffering = false) }
                }
                LibMpv.EVENT_FILE_LOADED -> {
                    st.update { it.copy(ended = false, error = null) }
                    loadedCaption?.let { c -> addSubs(c, loadedTranslate) }
                }
            }
        }
    }

    private fun num(l: LibMpv, p: Pointer, name: String): Double? {
        val r = DoubleByReference()
        return if (l.mpv_get_property(p, name, LibMpv.FORMAT_DOUBLE, r) >= 0) r.value else null
    }

    private fun str(l: LibMpv, p: Pointer, name: String): String? {
        val r = l.mpv_get_property_string(p, name) ?: return null
        return try { r.getString(0, "UTF-8") } finally { l.mpv_free(r) }
    }

    private fun poll(l: LibMpv, p: Pointer) {
        while (!closing) {
            Thread.sleep(200)
            val s = stream ?: continue
            val pos = num(l, p, "time-pos")
            val dur = num(l, p, "duration")
            val paused = str(l, p, "pause") == "yes"
            val idle = str(l, p, "idle-active") == "yes"
            val waiting = str(l, p, "paused-for-cache") == "yes" || str(l, p, "seeking") == "yes"
            val speed = num(l, p, "speed")
            val cached = num(l, p, "demuxer-cache-time")
            val sound = soundProblem(l, p, playing = pos != null && !paused && !idle)
            st.update {
                it.copy(
                    videoId = s.id,
                    playing = !paused && !idle && !it.ended,
                    buffering = !it.ended && it.error == null && (waiting || (!paused && pos == null)),
                    positionMs = pos?.let { x -> (x * 1000).toLong() } ?: it.positionMs,
                    durationMs = dur?.let { x -> (x * 1000).toLong() } ?: (s.lengthSec * 1000L),
                    speed = speed?.toFloat() ?: it.speed,
                    bufferedMs = cached?.let { x -> (x * 1000).toLong() } ?: 0,
                    soundIssue = sound,
                )
            }
        }
    }

    private fun soundProblem(l: LibMpv, p: Pointer, playing: Boolean): String? {
        if (!playing) return st.value.soundIssue
        val track = str(l, p, "current-tracks/audio/id")
        val listed = (0 until (num(l, p, "track-list/count")?.toInt() ?: 0)).any { str(l, p, "track-list/$it/type") == "audio" }
        val problem = when {
            track == null && listed -> "No sound: the speaker or headphones wouldn't open. Pick one in Settings → Playback → Sound output."
            track == null && audioUrl != null -> {
                if (!audioRetried && soundBad >= 5) { audioRetried = true; soundBad = 0; cmd("audio-add", audioUrl!!, "select"); return null }
                "The sound didn't load. Try playing the video again."
            }
            track == null -> null
            str(l, p, "current-ao").isNullOrEmpty() -> "No sound: the speaker or headphones wouldn't open. Pick one in Settings → Playback → Sound output."
            str(l, p, "ao-mute") == "yes" || num(l, p, "ao-volume")?.let { it <= 0.0 } == true -> "No sound: TubeHaus is muted or at 0 in the system's volume mixer."
            else -> null
        }
        if (problem == null) { soundBad = 0; return null }
        soundBad++
        return if (soundBad >= 5) problem else st.value.soundIssue
    }

    private fun pickVideo(s: Stream, cap: Int): Format? {
        val ok = s.video.filter { it.height <= cap }.ifEmpty { s.video.sortedBy { it.height }.take(1) }
        val best = ok.maxOfOrNull { it.height } ?: return null
        val at = ok.filter { it.height == best }
        opts.codec.takeIf { it.isNotEmpty() }?.let { c -> at.firstOrNull { it.codecFamily == c }?.let { return it } }
        return at.firstOrNull { it.codecFamily == "vp9" } ?: at.firstOrNull { it.codecFamily == "h264" } ?: at.first()
    }

    private fun pickAudio(s: Stream): Format? {
        val main = audioLang?.let { l -> s.audio.filter { it.audioLang == l } }?.ifEmpty { null }
            ?: s.audio.filter { it.audioDefault }.ifEmpty { s.audio }
        return main.filter { it.codecFamily == "opus" }.maxByOrNull { it.bitrate } ?: main.maxByOrNull { it.bitrate }
    }

    private fun source(u: String) = if (u.startsWith("file:")) java.io.File(java.net.URI(u)).absolutePath else if (u.startsWith("http://127.0.0.1:")) u else LocalProxy.wrap(u)

    private fun open(startMs: Long) {
        val s = stream ?: return
        if (mpv() == null) {
            if (lib == null && MpvDownload.possible) {
                st.update { it.copy(error = null, buffering = true) }
                MpvDownload.start { ok ->
                    if (ok) lib = LibMpv.load()
                    if (lib != null && stream === s) open(startMs)
                    else st.update { it.copy(error = LibMpv.MISSING, buffering = false) }
                }
                return
            }
            st.update { it.copy(error = LibMpv.MISSING, buffering = false) }
            return
        }
        val heights = s.video.map { it.height }.distinct().sorted()
        val languages = s.audio.mapNotNull { f -> f.audioLang?.let { it to (f.audioTrackName ?: it) } }.distinctBy { it.first }
        val audioNow = if (s.live || s.video.isEmpty()) null else pickAudio(s)?.audioLang
        st.update { it.copy(heights = heights, height = pinned, buffering = true, audioTracks = languages, audioTrack = audioNow) }
        val url: String
        cmd("change-list", "audio-files", "clr", "")
        audioUrl = null
        audioRetried = false
        soundBad = 0
        if (s.live || s.video.isEmpty()) {
            url = s.hls?.let { if (it.startsWith("file:")) source(it) else it } ?: return
        } else if (opts.audioOnly && s.audio.isNotEmpty()) {
            url = source((pickAudio(s) ?: return).url)
        } else {
            val cap = if (pinned > 0) pinned else opts.maxHeight
            val v = pickVideo(s, cap) ?: return
            url = source(v.url)
            pickAudio(s)?.let { a -> audioUrl = source(a.url); cmd("change-list", "audio-files", "append", audioUrl!!) }
        }
        set("start", if (startMs > 0) "+%.1f".format(java.util.Locale.ROOT, startMs / 1000.0) else "none")
        set("loop-file", if (opts.loop) "inf" else "no")
        set("speed", opts.speed.toString())
        set("pause", if (opts.autoplay) "no" else "yes")
        set("force-media-title", opts.title.ifEmpty { s.title })
        set("http-header-fields", ServerVideo.authFor(url)?.let { "Authorization: $it" } ?: "")
        cmd("set", "demuxer-lavf-o", if (s.live) "live_start_index=-2" else "")
        cmd("loadfile", url, "replace")
    }

    override fun load(s: Stream, o: PlayOptions) {
        if (stream?.id != s.id) audioLang = null
        stream = s
        opts = o
        pinned = 0
        caption = o.captions
        translateTo = if (o.captions != null && o.captionLang != null && o.captions.lang.substringBefore('-') != o.captionLang) o.captionLang else null
        loadedCaption = caption ?: o.standbyCaption
        loadedTranslate = if (caption != null) translateTo else o.standbyTranslate
        set("sub-visibility", if (caption != null) "yes" else "no")
        val muted = st.value.muted
        st.value = PlayerState(videoId = s.id, buffering = true, speed = o.speed, captions = caption, captionsTranslated = translateTo, volume = o.volume, muted = muted)
        clearPicture()
        set("volume", (o.volume * 100).roundToInt().toString())
        open(o.startMs)
    }

    override fun play() {
        if (st.value.ended) { st.update { it.copy(ended = false) }; open(0); return }
        set("pause", "no")
    }

    override fun pause() = set("pause", "yes")
    override fun seekTo(ms: Long) {
        if (st.value.ended) { st.update { it.copy(ended = false) }; open(ms); return }
        st.update { it.copy(positionMs = ms) }
        cmd("seek", "%.1f".format(java.util.Locale.ROOT, ms / 1000.0), "absolute")
    }
    override fun setSpeed(x: Float) { opts = opts.copy(speed = x); set("speed", x.toString()); st.update { it.copy(speed = x) } }

    override fun setHeight(h: Int) {
        pinned = h
        open(st.value.positionMs)
    }

    override fun setAudioTrack(lang: String) {
        audioLang = lang
        open(st.value.positionMs)
    }

    override fun setCaptions(c: Caption?, translateTo: String?) {
        caption = c
        this.translateTo = translateTo
        st.update { it.copy(captions = c, captionsTranslated = translateTo.takeIf { c != null }) }
        if (c == null || (c == loadedCaption && translateTo == loadedTranslate)) {
            set("sub-visibility", if (c != null) "yes" else "no")
            return
        }
        loadedCaption = c
        loadedTranslate = translateTo
        thread(isDaemon = true, name = "mpv-subs") {
            cmd("sub-remove")
            addSubs(c, translateTo)
            set("sub-visibility", "yes")
        }
    }

    private fun addSubs(c: Caption, to: String?) {
        val u = YouTube.captionUrl(c, to)
        val f = Net.captionFile(u)
        if (f == null && to != null) {
            loadedTranslate = null
            if (caption == c) { translateTo = null; st.update { it.copy(captionsTranslated = null) } }
            return addSubs(c, null)
        }
        cmd("sub-add", f ?: u, "select", c.name)
    }

    override fun setLoop(on: Boolean) { opts = opts.copy(loop = on); set("loop-file", if (on) "inf" else "no") }

    override val canSound get() = true
    private var afNow = ""
    override fun setSound(fx: app.tubehaus.ui.SoundFx) {
        val f = mutableListOf<String>()
        val eqOn = fx.eq.size == app.tubehaus.ui.SOUND_BANDS.size && fx.eq.any { it != 0f }
        val gain = fx.gainDb + if (eqOn) fx.headroomDb else 0f
        if (gain != 0f) f += "volume=%.2fdB".format(java.util.Locale.ROOT, gain)
        if (eqOn) app.tubehaus.ui.SOUND_BANDS.forEachIndexed { i, hz ->
            val g = fx.eq[i]
            if (g != 0f) f += when (i) {
                0 -> "lowshelf=f=$hz:g=%.1f".format(java.util.Locale.ROOT, g)
                app.tubehaus.ui.SOUND_BANDS.size - 1 -> "highshelf=f=$hz:g=%.1f".format(java.util.Locale.ROOT, g)
                else -> "equalizer=f=$hz:t=q:w=1.1:g=%.1f".format(java.util.Locale.ROOT, g)
            }
        }
        if (fx.width != 100 || fx.balance != 0) {
            val w = fx.width / 100.0
            val a = (1 + w) / 2; val b = (1 - w) / 2
            val bal = fx.balance / 100.0
            val gl = if (bal > 0) 1 - bal else 1.0
            val gr = if (bal < 0) 1 + bal else 1.0
            f += "pan=stereo|c0=%.3f*c0+%.3f*c1|c1=%.3f*c0+%.3f*c1".format(java.util.Locale.ROOT, a * gl, b * gl, b * gr, a * gr)
        }
        if (fx.night) f += "acompressor=threshold=-28dB:ratio=4:attack=5:release=250:makeup=7dB"
        val af = if (f.isEmpty()) "" else "lavfi=[" + f.joinToString(",") + "]"
        if (af == afNow) return
        afNow = af
        set("af", af)
    }

    override val hasVolume get() = true
    override fun setVolume(v: Float) {
        val x = v.coerceIn(0f, 1f)
        set("volume", (x * 100).roundToInt().toString())
        st.update { it.copy(volume = x) }
    }

    override fun setMuted(on: Boolean) {
        set("mute", if (on) "yes" else "no")
        st.update { it.copy(muted = on) }
    }

    override fun stop() {
        stream = null
        cmd("stop")
        clearPicture()
        st.value = PlayerState(volume = st.value.volume, muted = st.value.muted)
    }

    @Composable
    override fun View(modifier: Modifier) {
        if (!available) {
            val downloading by MpvDownload.status.collectAsState()
            Box(modifier.background(Color.Black), contentAlignment = Alignment.Center) {
                Text(downloading ?: LibMpv.MISSING, color = Color.White)
            }
            return
        }
        DisposableEffect(Unit) {
            views++
            redraw = true
            onDispose { views-- }
        }
        Canvas(modifier.onSizeChanged { view = it; redraw = true; wake.release() }) {
            frames.intValue
            val img = front ?: return@Canvas
            drawIntoCanvas { c ->
                c.nativeCanvas.drawImageRect(
                    img, Rect.makeWH(img.width.toFloat(), img.height.toFloat()), Rect.makeWH(size.width, size.height), sampling, null, true,
                )
            }
        }
    }

    fun shutdown() {
        closing = true
        val p = synchronized(lock) { h.also { h = null } } ?: return
        synchronized(renderLock) {
            render?.let { lib?.mpv_render_context_free(it) }
            render = null
        }
        lib?.mpv_terminate_destroy(p)
    }
}
