package app.tubehaus.android

import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import android.Manifest
import android.app.PictureInPictureParams
import android.content.ComponentName
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.util.Rational
import android.view.OrientationEventListener
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.ui.Modifier
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import app.tubehaus.engine.Video
import app.tubehaus.engine.YouTube
import app.tubehaus.ui.App
import app.tubehaus.ui.Screen
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val state get() = tube.state
    private var controller: ListenableFuture<MediaController>? = null

    private var pendingSave: Pair<ByteArray, (Boolean) -> Unit>? = null
    private var pendingOpen: ((String?) -> Unit)? = null
    private var pendingOpenMany: ((List<Pair<String, String>>) -> Unit)? = null

    private var pendingProfilePhoto: ((String?) -> Unit)? = null
    private val photoPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val done = pendingProfilePhoto ?: return@registerForActivityResult
        pendingProfilePhoto = null
        if (uri == null) return@registerForActivityResult done(null)
        lifecycleScope.launch {
            val photo = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching { profilePhoto(uri) }.getOrNull()
            }
            if (photo == null) state.toast("Couldn’t read that picture")
            done(photo)
        }
    }

    fun pickProfilePhoto(done: (String?) -> Unit) {
        pendingProfilePhoto = done
        photoPicker.launch(arrayOf("image/*"))
    }

    private fun profilePhoto(uri: android.net.Uri): String? {
        val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        contentResolver.openInputStream(uri)?.use { android.graphics.BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val opts = android.graphics.BitmapFactory.Options()
        while (maxOf(bounds.outWidth, bounds.outHeight) / opts.inSampleSize.coerceAtLeast(1) > 384) {
            opts.inSampleSize = opts.inSampleSize.coerceAtLeast(1) * 2
        }
        val bitmap = contentResolver.openInputStream(uri)?.use { android.graphics.BitmapFactory.decodeStream(it, null, opts) } ?: return null
        val side = minOf(bitmap.width, bitmap.height)
        val square = android.graphics.Bitmap.createBitmap(bitmap, (bitmap.width - side) / 2, (bitmap.height - side) / 2, side, side)
        val resized = android.graphics.Bitmap.createScaledBitmap(square, 144, 144, true)
        val bytes = java.io.ByteArrayOutputStream()
        if (!resized.compress(android.graphics.Bitmap.CompressFormat.JPEG, 85, bytes) || bytes.size() > 35000) return null
        return "data:image/jpeg;base64," + android.util.Base64.encodeToString(bytes.toByteArray(), android.util.Base64.NO_WRAP)
    }

    private val saver = registerForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri ->
        val (bytes, done) = pendingSave ?: return@registerForActivityResult
        pendingSave = null
        if (uri == null) return@registerForActivityResult done(false)
        done(runCatching { contentResolver.openOutputStream(uri)!!.use { it.write(bytes) } }.isSuccess)
    }
    private val opener = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val done = pendingOpen ?: return@registerForActivityResult
        pendingOpen = null
        if (uri == null) return@registerForActivityResult done(null)
        done(runCatching { contentResolver.openInputStream(uri)!!.use { it.readBytes().toString(Charsets.UTF_8) } }.getOrNull())
    }
    private val openerMany = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        val done = pendingOpenMany ?: return@registerForActivityResult
        pendingOpenMany = null
        done(uris.mapNotNull { uri ->
            runCatching {
                val name = contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
                    ?.use { c -> if (c.moveToFirst()) c.getString(0) else null } ?: ""
                name to contentResolver.openInputStream(uri)!!.use { it.readBytes().toString(Charsets.UTF_8) }
            }.getOrNull()
        })
    }
    private val askNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(navigationBarStyle = androidx.activity.SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT))
        if (Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
        super.onCreate(savedInstanceState)
        tube.platform.activity = this
        if (Build.VERSION.SDK_INT >= 31) lifecycleScope.launch {
            kotlinx.coroutines.flow.combine(
                state.player.state.map { it.playing }.distinctUntilChanged(),
                androidx.compose.runtime.snapshotFlow { listOf(state.playback.video?.id, state.playback.music, state.playback.withVideo, state.casting.link != null) },
            ) { _, _ -> }.collect { if (Build.VERSION.SDK_INT >= 26) runCatching { setPictureInPictureParams(pipParams()) } }
        }
        setContent {
            Box(Modifier.fillMaxSize().let { if (state.fullscreen || state.pip) it else it.windowInsetsPadding(androidx.compose.foundation.layout.WindowInsets.safeDrawing.only(androidx.compose.foundation.layout.WindowInsetsSides.Top + androidx.compose.foundation.layout.WindowInsetsSides.Horizontal)) }) { App(state) }
        }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (!state.back()) moveTaskToBack(true)
            }
        })
        controller = MediaController.Builder(this, SessionToken(this, ComponentName(this, PlaybackService::class.java))).buildAsync()
        if (Build.VERSION.SDK_INT >= 33 && !state.platform.tv) askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        handle(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    private fun handle(i: Intent?) {
        val check = i?.getStringExtra("th_sabrcheck")
        if (check != null && (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
            state.scope.launch(kotlinx.coroutines.Dispatchers.IO) { app.tubehaus.engine.sabrCheck(check) { android.util.Log.i("THSABR", it) } }
            return
        }
        val data = i?.data
        if (i?.action == Intent.ACTION_VIEW && data != null && (data.scheme == "content" || data.scheme == "file")) {
            val name = runCatching {
                if (data.scheme == "content") contentResolver.query(data, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                    if (c.moveToFirst()) c.getString(0) else null
                } else null
            }.getOrNull() ?: data.lastPathSegment?.substringAfterLast('/') ?: "Video"
            runCatching { if (data.scheme == "content") contentResolver.takePersistableUriPermission(data, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            state.watch(state.offline.playLocal(data.toString(), name.substringBeforeLast('.')))
            return
        }
        val text = when (i?.action) {
            Intent.ACTION_VIEW -> i.dataString
            Intent.ACTION_SEND -> i.getStringExtra(Intent.EXTRA_TEXT)
            else -> null
        } ?: return
        val url = Regex("https?://\\S+").find(text)?.value ?: return
        state.scope.launch {
            val r = runCatching { YouTube.resolve(url) }.getOrNull()
            if (r == null) { state.toast("Couldn't open that link"); return@launch }
            when (r.first) {
                "video" -> state.watch(Video(r.second, ""))
                "playlist" -> state.go(Screen.Playlist(r.second))
                "channel" -> state.go(Screen.Channel(r.second))
            }
        }
    }

    fun saveFile(name: String, @Suppress("UNUSED_PARAMETER") mime: String, bytes: ByteArray, done: (Boolean) -> Unit) {
        pendingSave = bytes to done
        saver.launch(name)
    }

    fun openTextFile(done: (String?) -> Unit) {
        pendingOpen = done
        opener.launch(arrayOf("*/*"))
    }

    fun openTextFiles(done: (List<Pair<String, String>>) -> Unit) {
        pendingOpenMany = done
        openerMany.launch(arrayOf("*/*"))
    }

    private var immersive = false
    private var full = false
    private val questWindow by lazy { packageManager.hasSystemFeature("oculus.hardware.standalone_vr") }
    private var wasLandscape = false

    fun setHideBars(on: Boolean) {
        immersive = on
        bars(!on && !full)
    }

    fun setFullscreen(on: Boolean) {
        if (on && !full) wasLandscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        full = on
        bars(!on && !immersive)
        if (state.platform.tv || questWindow) return
        val tablet = resources.configuration.smallestScreenWidthDp >= 600
        requestedOrientation = when {
            on -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            tablet || wasLandscape -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            else -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
        }
    }

    private fun bars(show: Boolean) {
        val c = WindowCompat.getInsetsController(window, window.decorView)
        if (show) c.show(WindowInsetsCompat.Type.systemBars())
        else {
            c.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            c.hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    private val tilt by lazy {
        object : OrientationEventListener(this) {
            override fun onOrientationChanged(angle: Int) {
                if (angle == ORIENTATION_UNKNOWN) return
                val sideways = angle in 60..120 || angle in 240..300
                val upright = angle <= 30 || angle >= 330
                if (!autoRotate()) return
                when (requestedOrientation) {
                    ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE -> if (sideways) requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                    ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT -> if (upright) requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                }
            }
        }
    }

    private fun autoRotate() =
        android.provider.Settings.System.getInt(contentResolver, android.provider.Settings.System.ACCELEROMETER_ROTATION, 0) == 1

    override fun onStart() {
        super.onStart()
        tube.platform.appOnScreen = true
        tube.platform.monitorInternet(true)
        state.checkForUpdates()
        state.offline.refresh()
        state.sync.foreground = true
        state.sync.refreshSoon()
        tube.platform.refreshYouTubeAccount(state)
    }

    override fun onResume() {
        super.onResume()
        if (!state.platform.tv && !questWindow && tilt.canDetectOrientation()) tilt.enable()
    }

    override fun onPause() {
        tilt.disable()
        super.onPause()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (state.pip || state.platform.tv || questWindow) return
        val landscape = newConfig.orientation == Configuration.ORIENTATION_LANDSCAPE
        if (newConfig.smallestScreenWidthDp >= 600) return
        if (landscape && state.store.settings.value.rotateFull && !state.fullscreen && state.current is Screen.Watch && state.playback.video != null) {
            state.fullscreen = true; wasLandscape = false; bars(false)
        } else if (!landscape && state.fullscreen) {
            state.fullscreen = false; bars(true)
        }
    }

    override fun onKeyDown(keyCode: Int, event: android.view.KeyEvent?): Boolean {
        val l = state.casting.link
        if (l != null && (keyCode == android.view.KeyEvent.KEYCODE_VOLUME_UP || keyCode == android.view.KeyEvent.KEYCODE_VOLUME_DOWN)) {
            l.setVolume(l.state.value.volume + if (keyCode == android.view.KeyEvent.KEYCODE_VOLUME_UP) 0.05f else -0.05f)
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    private fun watchingVideo() = state.playback.video != null && state.casting.link == null && state.player.state.value.playing &&
        (!state.playback.music || state.playback.withVideo)

    @androidx.annotation.RequiresApi(26)
    private fun pipParams(): PictureInPictureParams {
        val b = PictureInPictureParams.Builder().setAspectRatio(Rational(16, 9))
        if (Build.VERSION.SDK_INT >= 31) b.setAutoEnterEnabled(watchingVideo()).setSeamlessResizeEnabled(true)
        return b.build()
    }

    fun startPip() {
        if (Build.VERSION.SDK_INT >= 26) runCatching { enterPictureInPictureMode(pipParams()) }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (watchingVideo() && Build.VERSION.SDK_INT >= 26) {
            runCatching { enterPictureInPictureMode(pipParams()) }
        }
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        state.pip = isInPictureInPictureMode
    }

    override fun onStop() {
        state.sync.foreground = false
        super.onStop()
        tube.platform.appOnScreen = false
        tube.platform.monitorInternet(false)
        state.store.flush()
        if (!state.store.settings.value.backgroundPlay && !state.pip && !state.playback.music) state.platform.player.pause()
    }

    override fun onDestroy() {
        if (tube.platform.activity === this) tube.platform.activity = null
        controller?.let { MediaController.releaseFuture(it) }
        super.onDestroy()
    }
}
