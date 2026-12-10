package app.tubehaus.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import app.tubehaus.engine.Caption
import app.tubehaus.engine.Stream
import kotlinx.coroutines.flow.StateFlow
import app.tubehaus.engine.Sys
import okio.Path

interface Platform {
    @androidx.compose.runtime.Composable
    fun playerStatusBarInsets(): androidx.compose.foundation.layout.WindowInsets =
        androidx.compose.foundation.layout.WindowInsets(0, 0, 0, 0)

    val appVersion: String get() = VERSION
    val name: String
    val dataDir: Path
    val cacheDir: Path
    val touch: Boolean
    val tv: Boolean get() = false
    val weak: Boolean get() = false
    val canDownload: Boolean get() = true
    fun keepDownloadsRunning() {}
    val player: VideoPlayer
    val caster: Caster? get() = null
    val nearby: Nearby? get() = null
    val airplay: (@Composable (Modifier) -> Unit)? get() = null
    val canPip: Boolean get() = false
    val linkSettings: Boolean get() = false
    val linksAllowed: Boolean get() = true
    fun openLinkSettings() {}
    fun startPip() {}

    fun share(title: String, url: String): Boolean
    fun openExternal(url: String)
    fun newWindow(v: app.tubehaus.engine.Video, queue: List<app.tubehaus.engine.Video>): Boolean = false
    fun saveFile(name: String, mime: String, bytes: ByteArray, done: (Boolean) -> Unit)
    val canPickProfilePhoto: Boolean get() = false
    fun pickProfilePhoto(done: (String?) -> Unit) { done(null) }
    fun openTextFile(done: (String?) -> Unit)
    fun openTextFiles(done: (List<Pair<String, String>>) -> Unit) = openTextFile { t -> done(if (t == null) emptyList() else listOf("" to t)) }
    @Composable
    fun providerVideo(url: String, modifier: Modifier, live: Boolean = false, onError: () -> Unit) {
        androidx.compose.material3.Text("Playback is unavailable on this platform.", modifier)
    }

    fun setFullscreen(on: Boolean)
    fun installUpdate(url: String, progress: (Float) -> Unit, done: (Boolean) -> Unit): Boolean = false
    val releaseKey: Boolean get() = false
    fun engineVersion(): Int? = null
    suspend fun updateEngine(): Int = -1
    fun setImmersive(on: Boolean) {}
    fun brightness(): Float? = null
    fun setBrightness(v: Float) {}
    fun vibrate(type: androidx.compose.ui.hapticfeedback.HapticFeedbackType): Boolean = false
    fun mediaVolume(): Float? = null
    fun setMediaVolume(v: Float) {}
    val blankPointer: androidx.compose.ui.input.pointer.PointerIcon? get() = null
    fun metered(): Boolean = false
    val online: StateFlow<Boolean> get() = AlwaysOnline
    val youtubeAccountSettings: (@Composable (AppState) -> Unit)? get() = null
    val youtubePlaylistSettings: (@Composable (AppState, String) -> Unit)? get() = null
    fun youtubeVote(app: AppState, video: app.tubehaus.engine.Video, on: Boolean): Boolean = false
    suspend fun accountDownloadStream(app: AppState, id: String): Stream? = null
    fun deviceLanguage(): String = Sys.deviceLanguage()
    fun deviceRegion(): String = Sys.deviceRegion().ifEmpty { "US" }
    fun wallpaperColors(dark: Boolean): androidx.compose.material3.ColorScheme? = null
    val font: androidx.compose.ui.text.font.FontFamily? get() = null
    fun externalDownload(url: String): Boolean = false
    fun titleBar(background: androidx.compose.ui.graphics.Color) {}
    fun plainKeys(on: Boolean) {}
    val canPickFolder: Boolean get() = false
    fun pickFolder(start: String, done: (String?) -> Unit) { done(null) }
    fun openFolder(path: String) {}
    val canChooseFolder: Boolean get() = false
    val needsAllFiles: Boolean get() = false
    fun askAllFiles() {}
    @Composable fun FolderBrowser(start: String, done: (String?) -> Unit) {}

    val canTranslate: Boolean get() = false
    suspend fun translate(text: String, target: String): Translated = Translated.Failed
}

sealed interface Translated {
    data class Text(val text: String) : Translated
    data object SameLanguage : Translated
    data object NeedsDownload : Translated
    data object Failed : Translated
}

data class PlayerState(
    val videoId: String? = null,
    val playing: Boolean = false,
    val buffering: Boolean = false,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val bufferedMs: Long = 0,
    val ended: Boolean = false,
    val error: String? = null,
    val heights: List<Int> = emptyList(),
    val height: Int = 0,
    val speed: Float = 1f,
    val captions: Caption? = null,
    val captionsTranslated: String? = null,
    val audioTracks: List<Pair<String, String>> = emptyList(),
    val audioTrack: String? = null,
    val volume: Float = 1f,
    val muted: Boolean = false,
    val soundIssue: String? = null,
)

data class PlayOptions(
    val startMs: Long = 0,
    val maxHeight: Int = 1080,
    val autoplay: Boolean = true,
    val speed: Float = 1f,
    val captions: Caption? = null,
    val captionLang: String? = null,
    val standbyCaption: Caption? = null,
    val standbyTranslate: String? = null,
    val loop: Boolean = false,
    val volume: Float = 1f,
    val audioOnly: Boolean = false,
    val codec: String = "",
    val title: String = "",
    val artist: String = "",
    val artwork: String = "",
)

interface VideoPlayer {
    val state: StateFlow<PlayerState>
    fun load(s: Stream, o: PlayOptions)
    fun play()
    fun pause()
    fun seekTo(ms: Long)
    fun setSpeed(x: Float)
    fun setHeight(h: Int)
    fun setCaptions(c: Caption?, translateTo: String?)
    fun setAudioTrack(lang: String) {}
    fun setLoop(on: Boolean)
    fun setZoom(on: Boolean) {}
    fun setReadAhead(long: Boolean) {}
    val memoryLimit: Boolean get() = false
    fun setBufferMb(mb: Int) {}
    fun setCaptionStyle(size: Int, bg: Int, pos: Int) {}
    fun audioDevices(): List<Pair<String, String>> = emptyList()
    fun setAudioDevice(name: String) {}
    suspend fun frame(): androidx.compose.ui.graphics.ImageBitmap? = null
    fun stop()

    val canSound: Boolean get() = false
    fun setSound(fx: SoundFx) {}

    val hasVolume: Boolean get() = false
    fun setVolume(v: Float) {}
    fun setMuted(on: Boolean) {}

    @Composable
    fun View(modifier: Modifier)
}

private val AlwaysOnline = kotlinx.coroutines.flow.MutableStateFlow(true)

val LocalPlatform = staticCompositionLocalOf<Platform> { error("no platform") }
