package app.tubehaus.android

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.os.SystemClock
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Surface
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.tubehaus.data.Meta
import app.tubehaus.engine.Clients
import app.tubehaus.engine.InnerTube
import app.tubehaus.engine.Music
import app.tubehaus.engine.Video
import app.tubehaus.engine.YouTube
import app.tubehaus.engine.at
import app.tubehaus.engine.bool
import app.tubehaus.engine.findAll
import app.tubehaus.engine.findFirst
import app.tubehaus.engine.hex
import app.tubehaus.engine.parse
import app.tubehaus.engine.str
import app.tubehaus.engine.text
import app.tubehaus.ui.AppState
import app.tubehaus.ui.PillButton
import app.tubehaus.ui.Screen
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.security.KeyStore
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

private const val MUSIC_HOST = "music.youtube.com"
private const val MUSIC_ORIGIN = "https://music.youtube.com"
private const val ACCOUNT_KEY = "hikari.youtube.session"
private val videoId = Regex("[A-Za-z0-9_-]{11}")
private val playlistId = Regex("PL[A-Za-z0-9_-]{10,78}")
private val musicTypes = setOf("MUSIC_VIDEO_TYPE_ATV", "MUSIC_VIDEO_TYPE_OMV")
internal enum class PhoneAccountMode(val label: String, val description: String) {
    IMPORT("Importer", "Import likes and playlists when you choose"),
    DOWNLOADS("Downloader", "Use this account for supported downloads"),
    FULL("Full account", "Use account downloads and sync music likes and linked playlists"),
}

internal class PhoneYouTubeAccount(private val context: Context) {
    private data class Session(val cookie: String, val index: String, val name: String)
    private data class Playlist(
        val title: String, val tracks: Map<String, Meta>, val visible: Set<String>,
        val entries: Map<String, Set<String>>, val complete: Boolean, val editable: Boolean,
    )
    private val preferences = context.getSharedPreferences("youtube-account", Context.MODE_PRIVATE)
    private val mutex = Mutex()
    private val client = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
        .callTimeout(15, TimeUnit.SECONDS).build()
    private val latestVote = mutableMapOf<Pair<String, String>, Long>()
    private val lastRefresh = mutableMapOf<String, Long>()
    private var nextVote = 0L

    private fun key(): SecretKey {
        val keys = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keys.getKey(ACCOUNT_KEY, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(ACCOUNT_KEY, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build())
        }.generateKey()
    }

    private fun session(owner: String): Session? = runCatching {
        val stored = preferences.getString("session:$owner", null) ?: return null
        val bytes = android.util.Base64.decode(stored, android.util.Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes.copyOfRange(0, 12)))
        cipher.updateAAD(owner.toByteArray())
        val obj = parse(cipher.doFinal(bytes.copyOfRange(12, bytes.size)).decodeToString())
        Session(obj.at("cookie").str.orEmpty(), obj.at("index").str.orEmpty(), obj.at("name").str.orEmpty())
    }.getOrNull()

    private fun save(owner: String, session: Session) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        cipher.updateAAD(owner.toByteArray())
        val body = buildJsonObject {
            put("cookie", session.cookie)
            put("index", session.index)
            put("name", session.name)
        }
        val encoded = android.util.Base64.encodeToString(cipher.iv + cipher.doFinal(body.toString().toByteArray()), android.util.Base64.NO_WRAP)
        check(preferences.edit().putString("session:$owner", encoded).commit())
    }

    suspend fun name(owner: String) = withContext(Dispatchers.IO) { mutex.withLock { session(owner)?.name } }
    fun mode(owner: String): PhoneAccountMode {
        val saved = preferences.getString("mode:$owner", null)
        return PhoneAccountMode.entries.firstOrNull { it.name == saved }
            ?: if (preferences.getBoolean("sync:$owner", false)) PhoneAccountMode.FULL else PhoneAccountMode.IMPORT
    }
    fun enabled(owner: String) = mode(owner) == PhoneAccountMode.FULL
    fun linked(owner: String) = preferences.contains("session:$owner")
    fun setMode(owner: String, mode: PhoneAccountMode) {
        preferences.edit().putString("mode:$owner", mode.name).remove("sync:$owner").apply()
    }

    suspend fun downloadStream(app: AppState, id: String): app.tubehaus.engine.Stream? {
        val owner = app.store.people.value.current
        if (app.store.settings.value.kids || mode(owner) == PhoneAccountMode.IMPORT || !videoId.matches(id)) return null
        return withContext(Dispatchers.IO) {
            try {
                val account = mutex.withLock { session(owner) } ?: return@withContext null
                val response = call(account, "player", buildJsonObject { put("videoId", id) })
                YouTube.musicAccountStream(id, response)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
        }
    }

    suspend fun link(owner: String, cookie: String, index: String): String = withContext(Dispatchers.IO) {
        mutex.withLock {
            require(cookie.length in 1..16384 && sessionProof(cookie) != null)
            val candidate = Session(cookie, if (index.matches(Regex("[0-9]{1,2}"))) index else "0", "")
            val menu = call(candidate, "account/account_menu").findFirst("activeAccountHeaderRenderer")
                ?: error("Google did not confirm the sign-in")
            val account = candidate.copy(name = menu.at("accountName").text?.take(100) ?: "YouTube")
            save(owner, account)
            clearSyncState(owner)
            account.name
        }
    }

    suspend fun unlink(owner: String) = withContext(Dispatchers.IO) {
        mutex.withLock {
            clearSyncState(owner)
            preferences.edit().remove("session:$owner").remove("sync:$owner").remove("mode:$owner").commit()
        }
    }

    private fun clearSyncState(owner: String) {
        val edit = preferences.edit().remove("managed:$owner").remove("unliked:$owner")
        for (key in preferences.all.keys) {
            if (key.startsWith("playlist:$owner:") || key.startsWith("membership:$owner:")) edit.remove(key)
        }
        edit.apply()
    }

    fun refresh(app: AppState) {
        val owner = app.store.people.value.current
        val now = SystemClock.elapsedRealtime()
        if (!enabled(owner) || app.store.settings.value.kids || (lastRefresh[owner]?.let { now - it < 120_000 } == true)) return
        lastRefresh[owner] = now
        app.scope.launch {
            try { syncLibrary(app, owner) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { /* A refresh on the next app open can recover connectivity. */ }
        }
    }

    fun vote(app: AppState, video: Video, on: Boolean): Boolean {
        val owner = app.store.people.value.current
        if (!enabled(owner) || !preferences.contains("session:$owner") || app.store.settings.value.kids) return false
        if (video.live || !videoId.matches(video.id)) return true
        val change = owner to video.id
        val revision = ++nextVote
        latestVote[change] = revision
        app.scope.launch {
            try {
                val initial = withContext(Dispatchers.IO) { mutex.withLock { session(owner) } } ?: return@launch
                if (!isMusicVideo(video.id)) return@launch
                mutex.withLock {
                    if (latestVote[change] != revision || !enabled(owner) || app.store.people.value.current != owner) return@withLock
                    withContext(Dispatchers.IO) {
                        if (session(owner) != initial) return@withContext
                        call(initial, if (on) "like/like" else "like/removelike", buildJsonObject {
                            put("target", buildJsonObject { put("videoId", video.id) })
                        })
                        val waiting = preferences.getStringSet("unliked:$owner", emptySet()).orEmpty()
                        val edit = preferences.edit().putStringSet("unliked:$owner", if (on) waiting - video.id else waiting + video.id)
                        if (!on) edit.putStringSet("managed:$owner", preferences.getStringSet("managed:$owner", emptySet()).orEmpty() - video.id)
                        edit.apply()
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (app.store.people.value.current == owner) app.toast("Could not sync this music like")
            } finally {
                if (latestVote[change] == revision) latestVote.remove(change)
            }
        }
        return true
    }

    suspend fun importLikes(app: AppState, owner: String): Int = mutex.withLock {
        val playlist = withContext(Dispatchers.IO) {
            readPlaylist(session(owner) ?: error("Sign in to YouTube first"), "LM")
        }
        if (app.store.people.value.current != owner || app.store.settings.value.kids) return@withLock 0
        val synced = enabled(owner)
        val managed = preferences.getStringSet("managed:$owner", emptySet()).orEmpty()
        val remove = if (synced && playlist.complete)
            (managed - playlist.visible).filterTo(HashSet()) { (owner to it) !in latestVote } else emptySet()
        val existing = app.store.lib.value.likes.mapTo(HashSet()) { it.id }
        val waiting = preferences.getStringSet("unliked:$owner", emptySet()).orEmpty()
        val added = playlist.tracks.values.filter { it.id !in existing && it.id !in waiting && (owner to it.id) !in latestVote }
            .take((5000 - existing.size).coerceAtLeast(0))
        app.store.applyYouTubeLikes(added, remove.intersect(existing))
        if (synced) {
            val edit = preferences.edit().putStringSet("managed:$owner", (managed - remove) + (playlist.tracks.keys - waiting))
            if (playlist.complete) edit.putStringSet("unliked:$owner", waiting intersect playlist.visible)
            edit.apply()
        }
        added.size
    }

    suspend fun syncLibrary(app: AppState, owner: String): Int {
        val count = importLikes(app, owner)
        if (enabled(owner)) {
            val links = preferences.all.keys.filter { it.startsWith("playlist:$owner:") }
            for (key in links) {
                val id = key.substringAfter("playlist:$owner:")
                try { syncPlaylist(app, owner, id) }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { /* Refresh the other linked playlists even if one fails. */ }
            }
        }
        return count
    }

    suspend fun importPlaylist(app: AppState, owner: String, value: String): String = mutex.withLock {
        val id = parsePlaylistId(value) ?: error("Enter a YouTube playlist link or ID")
        val remote = withContext(Dispatchers.IO) {
            readPlaylist(session(owner) ?: error("Sign in to YouTube first"), id)
        }
        check(remote.tracks.isNotEmpty()) { "No verified music tracks in this playlist" }
        check(app.store.people.value.current == owner && !app.store.settings.value.kids)
        val linked = preferences.all.entries.firstOrNull { it.key.startsWith("playlist:$owner:") && it.value == id }
        val local = linked?.key?.substringAfter("playlist:$owner:") ?: "HP" +
            MessageDigest.getInstance("SHA-256").digest("music-playlist:$id".toByteArray()).hex().take(16)
        app.store.newPlaylist(remote.title.ifEmpty { "YouTube Music playlist" }, null, local)
        for (track in remote.tracks.values) {
            if (!app.store.inList(local, track.id)) app.store.setInList(local, track.video(), true)
        }
        if (enabled(owner) && remote.editable && remote.complete) {
            preferences.edit().putString("playlist:$owner:$local", id)
                .putStringSet("membership:$owner:$local", remote.tracks.keys.toSet()).apply()
        }
        local
    }

    suspend fun syncPlaylist(app: AppState, owner: String, id: String): Unit = mutex.withLock {
        if (!enabled(owner) || app.store.people.value.current != owner || app.store.settings.value.kids) return@withLock
        val local = app.store.lib.value.playlists[id] ?: return@withLock
        val account = withContext(Dispatchers.IO) { session(owner) } ?: return@withLock
        val linkKey = "playlist:$owner:$id"
        val baseKey = "membership:$owner:$id"
        var remoteId = preferences.getString(linkKey, null)
        if (remoteId == null) {
            check(local.items.size <= 100) { "Link a playlist with 100 videos or fewer" }
            val verified = verifiedMusic(local.items.filterNot { it.live }.map { it.id })
            check(verified.isNotEmpty()) { "No verified music tracks in this playlist" }
            if (app.store.people.value.current != owner || !enabled(owner)) return@withLock
            withContext(Dispatchers.IO) {
                val result = call(account, "playlist/create", buildJsonObject {
                    put("title", local.title); put("privacyStatus", "PRIVATE")
                })
                remoteId = result.at("playlistId").str?.takeIf(playlistId::matches) ?: error("YouTube did not create the playlist")
                check(preferences.edit().putString(linkKey, remoteId).commit())
                editPlaylist(account, requireNotNull(remoteId), verified.map(::addTrack))
            }
            return@withLock
        }
        val target = requireNotNull(remoteId)
        val remote = withContext(Dispatchers.IO) { readPlaylist(account, target) }
        check(remote.complete) { "YouTube did not return a complete playlist" }
        val baseline = preferences.getStringSet(baseKey, emptySet()).orEmpty()
        val currentIds = local.items.mapTo(HashSet()) { it.id }
        val removedRemote = (baseline intersect currentIds) - remote.visible
        val incoming = remote.tracks.values.filter { it.id !in currentIds && it.id !in baseline }
        if (remote.editable) {
            val add = verifiedMusic((currentIds - remote.visible - baseline).take(100)).map(::addTrack)
            val remove = ((baseline intersect remote.tracks.keys) - currentIds).flatMap { video ->
                remote.entries[video].orEmpty().map { entry -> buildJsonObject {
                    put("action", "ACTION_REMOVE_VIDEO"); put("removedVideoId", video); put("setVideoId", entry)
                } }
            }
            if (app.store.people.value.current != owner || !enabled(owner)) return@withLock
            withContext(Dispatchers.IO) { editPlaylist(account, target, remove + add) }
        }
        if (app.store.people.value.current != owner || app.store.lib.value.playlists[id] != local) return@withLock
        for (item in local.items) if (item.id in removedRemote) app.store.setInList(id, item.video(), false)
        for (item in incoming) app.store.setInList(id, item.video(), true)
        preferences.edit().putStringSet(baseKey,
            (baseline intersect remote.visible) + (remote.tracks.keys intersect currentIds) + incoming.map { it.id }).apply()
    }

    private fun addTrack(id: String) = buildJsonObject {
        put("action", "ACTION_ADD_VIDEO"); put("addedVideoId", id); put("dedupeOption", "DEDUPE_OPTION_SKIP")
    }

    private suspend fun verifiedMusic(ids: List<String>): List<String> = coroutineScope {
        ids.chunked(4).flatMap { batch ->
            batch.map { id -> async { id.takeIf { isMusicVideo(it) } } }.awaitAll().filterNotNull()
        }
    }

    private suspend fun isMusicVideo(id: String): Boolean {
        if (!videoId.matches(id)) return false
        return verifiedMusicVideo(InnerTube.call("player", mapOf("videoId" to id), Clients.WEB))
    }

    private fun editPlaylist(account: Session, id: String, changes: List<JsonObject>) {
        for (batch in changes.chunked(25)) {
            val result = call(account, "browse/edit_playlist", buildJsonObject {
                put("playlistId", id); put("actions", JsonArray(batch))
            })
            check(result.at("status").str == "STATUS_SUCCEEDED") { "YouTube declined the playlist update" }
        }
    }

    private fun readPlaylist(account: Session, id: String): Playlist {
        val tracks = LinkedHashMap<String, Meta>()
        val present = mutableSetOf<String>()
        val entries = mutableMapOf<String, MutableSet<String>>()
        val tokens = mutableSetOf<String>()
        var body = buildJsonObject { put("browseId", "VL$id") }
        var title = ""
        var confirmed = false
        var editable = false
        val deadline = SystemClock.elapsedRealtime() + 90_000
        for (page in 0 until 40) {
            check(SystemClock.elapsedRealtime() < deadline) { "YouTube Music playlist took too long to load" }
            val answer = call(account, "browse", body)
            if (page == 0) {
                confirmed = answer.findFirst("musicPlaylistShelfRenderer") != null
                editable = answer.findFirst("musicEditablePlaylistDetailHeaderRenderer") != null
                check(confirmed || answer.at("contents") != null) { "Could not read YouTube Music playlist" }
                title = (answer.findFirst("musicResponsiveHeaderRenderer")
                    ?: answer.findFirst("musicDetailHeaderRenderer")).at("title").text.orEmpty()
            }
            for (row in answer.findAll("musicResponsiveListItemRenderer")) {
                val vid = row.at("playlistItemData.videoId").str?.takeIf(videoId::matches) ?: continue
                present.add(vid)
                row.at("playlistItemData.playlistSetVideoId").str?.let { entries.getOrPut(vid, ::mutableSetOf).add(it) }
                if (row.findAll("watchEndpointMusicConfig").none { it.at("musicVideoType").str in musicTypes }) continue
                val song = Music.row(row) ?: continue
                tracks[vid] = Meta(vid, song.title, song.artist, song.artistId, song.lengthSec)
            }
            val token = answer.findAll("nextContinuationData").firstNotNullOfOrNull { it.at("continuation").str }
                ?: answer.findAll("continuationCommand").firstNotNullOfOrNull { it.at("token").str }
                ?: return Playlist(title, tracks, present, entries, confirmed, editable)
            check(tokens.add(token))
            body = buildJsonObject { put("continuation", token) }
        }
        error("YouTube Music returned too many pages")
    }

    private fun call(session: Session, endpoint: String, fields: JsonObject = buildJsonObject {}): kotlinx.serialization.json.JsonElement {
        val proof = sessionProof(session.cookie) ?: error("YouTube session expired")
        val stamp = System.currentTimeMillis() / 1000
        val digest = MessageDigest.getInstance("SHA-1").digest("$stamp $proof $MUSIC_ORIGIN".toByteArray()).hex()
        val music = Clients.MUSIC
        val body = buildJsonObject {
            put("context", buildJsonObject {
                put("client", buildJsonObject {
                    put("clientName", music.name)
                    put("clientVersion", music.version)
                    put("hl", "en")
                    put("gl", "US")
                })
            })
            fields.forEach { (key, value) -> put(key, value) }
        }
        val request = Request.Builder().url("$MUSIC_ORIGIN/youtubei/v1/$endpoint?prettyPrint=false")
            .header("Cookie", session.cookie).header("Authorization", "SAPISIDHASH ${stamp}_$digest")
            .header("Origin", MUSIC_ORIGIN).header("Referer", "$MUSIC_ORIGIN/")
            .header("User-Agent", music.userAgent).header("X-Goog-AuthUser", session.index)
            .header("X-YouTube-Client-Name", music.id.toString()).header("X-YouTube-Client-Version", music.version)
            .post(body.toString().toRequestBody("application/json".toMediaType())).build()
        return client.newCall(request).execute().use { response ->
            check(response.isSuccessful) { "YouTube declined the signed-in request" }
            val source = response.body?.source() ?: error("YouTube returned an empty response")
            check(!source.request(8L * 1024 * 1024 + 1)) { "YouTube returned too much data" }
            parse(source.readUtf8())
        }
    }
}

private fun sessionProof(cookie: String): String? {
    val fields = cookie.split(';').map { it.trim() }.associate { it.substringBefore('=') to it.substringAfter('=', "") }
    return (fields["SAPISID"] ?: fields["__Secure-3PAPISID"])?.takeIf(String::isNotBlank)
}

internal fun parsePlaylistId(input: String): String? {
    val value = input.trim()
    if (playlistId.matches(value)) return value
    val url = value.toHttpUrlOrNull() ?: return null
    if (!url.isHttps || url.host !in setOf(MUSIC_HOST, "www.youtube.com", "youtube.com")) return null
    return url.queryParameter("list")?.takeIf(playlistId::matches)
}

internal fun verifiedMusicVideo(answer: kotlinx.serialization.json.JsonElement): Boolean {
    val meta = answer.at("microformat.playerMicroformatRenderer")
    return meta.at("category").str == "Music" &&
        meta.at("liveBroadcastDetails.isLiveNow").bool != true &&
        answer.at("videoDetails.isLiveContent").bool != true
}

@Composable
internal fun PhoneYouTubeSettings(app: AppState, account: PhoneYouTubeAccount) {
    val people by app.store.people.state.collectAsState()
    val owner = people.current
    var name by remember(owner) { mutableStateOf<String?>(null) }
    var mode by remember(owner) { mutableStateOf(account.mode(owner)) }
    val sync = mode == PhoneAccountMode.FULL
    var login by remember(owner) { mutableStateOf(false) }
    var status by remember(owner) { mutableStateOf("") }
    var busy by remember(owner) { mutableStateOf(false) }
    var importPlaylist by remember(owner) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(owner) { name = account.name(owner) }
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        Text("YouTube account")
        Text(name ?: "Sign in to YouTube Music on this phone")
        if (name == null) {
            TextButton(onClick = { login = true }) { Text("Sign in") }
        } else {
            for (option in PhoneAccountMode.entries) {
                Row {
                    RadioButton(mode == option, onClick = { mode = option; account.setMode(owner, option) })
                    Column(Modifier.padding(top = 5.dp)) { Text(option.label); Text(option.description) }
                }
            }
            LaunchedEffect(owner, name, sync) {
                if (!sync) return@LaunchedEffect
                try { account.syncLibrary(app, owner) }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { status = "Could not refresh music likes" }
            }
            Row {
                TextButton(enabled = !busy, onClick = {
                    scope.launch {
                        busy = true
                        status = "Importing music likes…"
                        try { status = "${account.syncLibrary(app, owner)} music likes imported" }
                        catch (cancelled: CancellationException) { throw cancelled }
                        catch (_: Exception) { status = "Could not import music likes" }
                        finally { busy = false }
                    }
                }) { Text(if (sync) "Sync now" else "Import music likes") }
                TextButton(enabled = !busy, onClick = {
                    scope.launch {
                        if (account.unlink(owner)) {
                            CookieManager.getInstance().removeAllCookies(null)
                            name = null
                            mode = PhoneAccountMode.IMPORT
                            status = ""
                        } else status = "Could not sign out"
                    }
                }) { Text("Sign out") }
            }
            TextButton(enabled = !busy, onClick = { importPlaylist = true }) { Text("Import or link a playlist") }
        }
        if (status.isNotEmpty()) Text(status)
    }
    if (login) YouTubeSignIn(
        onDismiss = { login = false },
        onSignIn = { cookie, index ->
            val signedIn = account.link(owner, cookie, index)
            CookieManager.getInstance().removeAllCookies(null)
            name = signedIn
            status = ""
            login = false
        },
    )
    if (importPlaylist) {
        var value by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { if (!busy) importPlaylist = false },
            title = { Text("Import from YouTube Music") },
            text = { OutlinedTextField(value, { value = it.take(300) }, singleLine = true, label = { Text("Playlist link or ID") }) },
            confirmButton = {
                TextButton(enabled = value.isNotBlank() && !busy, onClick = {
                    scope.launch {
                        busy = true
                        try {
                            val id = account.importPlaylist(app, owner, value)
                            importPlaylist = false
                            app.go(Screen.Local(id))
                        } catch (cancelled: CancellationException) { throw cancelled }
                        catch (_: Exception) { app.toast("Could not import this YouTube Music playlist") }
                        finally { busy = false }
                    }
                }) { Text("Import") }
            },
            dismissButton = { TextButton(enabled = !busy, onClick = { importPlaylist = false }) { Text("Cancel") } },
        )
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun YouTubeSignIn(onDismiss: () -> Unit, onSignIn: suspend (String, String) -> Unit) {
    val scope = rememberCoroutineScope()
    var checking by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column {
                TextButton(onClick = onDismiss) { Text("Close YouTube sign-in") }
                if (status.isNotEmpty()) Text(status, Modifier.padding(horizontal = 12.dp))
                AndroidView(
                    modifier = Modifier.weight(1f),
                    factory = { context ->
                        WebView(context).apply {
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            settings.allowFileAccess = false
                            settings.allowContentAccess = false
                            CookieManager.getInstance().setAcceptCookie(true)
                            webViewClient = object : WebViewClient() {
                                override fun shouldOverrideUrlLoading(view: WebView, request: android.webkit.WebResourceRequest): Boolean {
                                    val url = request.url
                                    return request.isForMainFrame && (url.scheme != "https" ||
                                        url.host !in setOf(MUSIC_HOST, "accounts.google.com", "consent.google.com", "consent.youtube.com"))
                                }

                                override fun onPageFinished(view: WebView, url: String) {
                                    val address = Uri.parse(url)
                                    if (checking || address.scheme != "https" || address.host != MUSIC_HOST) return
                                    val cookie = CookieManager.getInstance().getCookie(MUSIC_ORIGIN) ?: return
                                    if (sessionProof(cookie) == null) return
                                    checking = true
                                    status = "Checking YouTube account…"
                                    view.evaluateJavascript("String(window.yt?.config_?.SESSION_INDEX ?? '0')") { result ->
                                        scope.launch {
                                            try { onSignIn(cookie, result?.trim('"') ?: "0") }
                                            catch (cancelled: CancellationException) { throw cancelled }
                                            catch (_: Exception) {
                                                status = "Could not link this YouTube session. Sign in again to retry."
                                                checking = false
                                            }
                                        }
                                    }
                                }
                            }
                            loadUrl("https://accounts.google.com/ServiceLogin?continue=https%3A%2F%2Fmusic.youtube.com")
                        }
                    },
                    onRelease = { it.stopLoading(); it.destroy() },
                )
            }
        }
    }

}

@Composable
internal fun PhoneYouTubePlaylist(app: AppState, id: String, account: PhoneYouTubeAccount) {
    val people by app.store.people.state.collectAsState()
    val owner = people.current
    if (!account.enabled(owner) || !account.linked(owner) || app.store.settings.value.kids) return
    val scope = rememberCoroutineScope()
    var busy by remember(owner, id) { mutableStateOf(false) }
    PillButton(if (busy) "Syncing…" else "Sync with YouTube Music", height = 36.dp) {
        if (!busy) scope.launch {
            busy = true
            try {
                account.syncPlaylist(app, owner, id)
                app.toast("Playlist synced with YouTube Music")
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { app.toast("Could not sync this playlist with YouTube Music") }
            finally { busy = false }
        }
    }
}
