package app.tubehaus.engine

import app.tubehaus.ui.L
import app.tubehaus.ui.tr
import kotlinx.serialization.json.JsonElement
import kotlin.concurrent.Volatile
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

object ServerVideo {
    @Volatile private var base = ""
    @Volatile private var auth: String? = null

    val on get() = base.isNotEmpty()
    val address get() = base

    @OptIn(ExperimentalEncodingApi::class)
    fun set(server: String, user: String, pass: String, token: String = "") {
        base = server.trim().trimEnd('/')
        auth = if (token.isNotEmpty()) "Bearer $token"
            else if (user.isNotEmpty()) "Basic " + Base64.encode("$user:$pass".encodeToByteArray()) else null
    }

    fun authFor(url: String): String? {
        val b = base
        if (b.isEmpty() || !url.startsWith(b, ignoreCase = true)) return null
        return if (url.length == b.length || url[b.length] == '/' || url[b.length] == '?') auth else null
    }

    private fun headers() = buildMap {
        put("Accept", "application/json")
        auth?.let { put("Authorization", it) }
    }

    suspend fun homeUploads(): List<Video> {
        val b = base.ifEmpty { return emptyList() }
        return parse(Net.get("$b/api/p/yt/feed", headers())).at("items").arr.mapNotNull { item ->
            val id = item.at("id").str ?: return@mapNotNull null
            if (!Regex("[\\w-]{11}").matches(id) || item.at("short").bool) return@mapNotNull null
            Video(
                id = id,
                title = item.at("title").str.orEmpty(),
                author = item.at("author").str.orEmpty(),
                channelId = item.at("authorId").str.orEmpty(),
                lengthSec = item.at("len").int ?: 0,
                publishedAt = item.at("published").long ?: 0L,
                live = item.at("live").bool,
            )
        }
    }

    private suspend fun fetchVideo(url: String): String {
        var last: Exception? = null
        for (wait in listOf(0L, 1500L, 3000L)) {
            if (wait > 0) kotlinx.coroutines.delay(wait)
            try {
                return Net.get(url, headers())
            } catch (e: HttpError) {
                if (e.code !in 502..504) throw e
                last = e
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                last = e
            }
        }
        throw last ?: Exception("no answer")
    }

    @Volatile private var kept: Map<String, String> = emptyMap()
    @Volatile private var keptAt = 0L
    @Volatile private var keptBase = ""

    private suspend fun keptFile(id: String): String? {
        val b = base
        if (b != keptBase || Sys.nowMs() - keptAt > 60_000) {
            keptBase = b
            keptAt = Sys.nowMs()
            kept = runCatching {
                parse(Net.get("$b/api/p/yt/saved", headers())).at("items").arr.mapNotNull { x ->
                    val k = x.at("id").str ?: return@mapNotNull null
                    k to (x.at("file").str ?: "$k.mp4")
                }.toMap()
            }.getOrDefault(emptyMap())
        }
        return kept[id]
    }

    suspend fun keep(v: Video, height: Int) {
        val b = base.ifEmpty { throw YtError("No server") }
        val s = streamFromServer(v.id)
        if (s.live) throw YtError("A live stream can't be kept")
        val fit = s.video.filter { it.height in 1..height }.ifEmpty { s.video }
        fun best(family: String) = fit.filter { it.codecs.startsWith(family) }
            .maxWithOrNull(compareBy<Format>({ it.height }, { it.fps }, { it.bitrate }))
        val pic = best("avc1") ?: best("av01") ?: best("vp") ?: throw YtError("No playable streams")
        val webm = pic.mime.endsWith("webm")
        val original = s.audio.filter { it.audioDefault }.ifEmpty { s.audio }
        val snd = original.filter { it.mime.endsWith(if (webm) "webm" else "mp4") }.maxByOrNull { it.bitrate }
            ?: throw YtError("No playable streams")
        val body = kotlinx.serialization.json.buildJsonObject {
            put("id", kotlinx.serialization.json.JsonPrimitive(v.id))
            put("v", kotlinx.serialization.json.JsonPrimitive(pic.itag.toString()))
            put("a", kotlinx.serialization.json.JsonPrimitive(snd.itag.toString()))
            put("ext", kotlinx.serialization.json.JsonPrimitive(if (webm) "webm" else "mp4"))
            put("name", kotlinx.serialization.json.JsonPrimitive(s.title.ifEmpty { v.id }.take(120)))
            put("keep", kotlinx.serialization.json.JsonPrimitive(true))
            put("meta", kotlinx.serialization.json.buildJsonObject {
                put("title", kotlinx.serialization.json.JsonPrimitive(s.title))
                put("author", kotlinx.serialization.json.JsonPrimitive(s.author))
                put("authorId", kotlinx.serialization.json.JsonPrimitive(s.channelId))
                put("len", kotlinx.serialization.json.JsonPrimitive(s.lengthSec))
                put("height", kotlinx.serialization.json.JsonPrimitive(pic.height))
            })
        }
        val job = try {
            parse(Net.post("$b/api/p/yt/dl", body.toString(), headers())).at("job").str ?: throw YtError("The server sent something unreadable")
        } catch (e: HttpError) {
            throw YtError(when (e.code) {
                507 -> "The server has no room for more kept videos"
                429 -> "The server is busy saving other videos. Try again when they finish"
                401, 403 -> "This server doesn't keep videos (or didn't accept the login)"
                else -> serverError(e.code)
            })
        }
        while (true) {
            kotlinx.coroutines.delay(2000)
            val st = runCatching { parse(Net.get("$b/api/p/yt/dl?job=$job", headers())) }.getOrNull() ?: continue
            when (st.at("status").str) {
                "done" -> { keptAt = 0L; st.at("warn").str?.let { throw YtError(it) }; return }
                "error" -> throw YtError(st.at("err").str ?: "The server couldn't save it")
            }
        }
    }

    fun isKept(url: String?) = url != null && url.startsWith(base) && url.contains("/api/p/yt/saved/file?")

    suspend fun stream(id: String): Stream {
        val s = streamFromServer(id)
        val f = (if (s.live) null else runCatching { keptFile(id) }.getOrNull()) ?: return s
        return s.copy(hls = "$base/api/p/yt/saved/file?id=$id", video = emptyList(), audio = emptyList(),
            client = if (f.endsWith(".webm")) "server-kept-webm" else "server-kept")
    }

    private suspend fun streamFromServer(id: String): Stream {
        val b = base.ifEmpty { throw YtError("No server") }
        val text = try {
            fetchVideo("$b/api/v1/videos/$id")
        } catch (e: HttpError) {
            throw YtError(serverError(e.code), if (e.code == 404) YtError.Kind.UNAVAILABLE else YtError.Kind.NETWORK)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            throw YtError("The server didn't answer", YtError.Kind.NETWORK)
        }
        val d = runCatching { parse(text) }.getOrNull() ?: throw YtError("The server sent something unreadable", YtError.Kind.NETWORK)
        d.at("error").str?.let { throw YtError(it, YtError.Kind.UNAVAILABLE) }
        val live = d.at("liveNow").bool
        val hls = d.at("hlsUrl").str?.let { local(b, it) }
        val formats = d.at("adaptiveFormats").arr.mapNotNull { format(b, it) }.filter { !it.drc }
        if (formats.isEmpty() && hls == null) throw YtError("No playable streams", YtError.Kind.UNAVAILABLE)
        val expire = formats.firstNotNullOfOrNull { Regex("[?&]expire=(\\d+)").find(it.url)?.groupValues?.get(1)?.toLongOrNull() }
        return Stream(
            id = id,
            title = d.at("title").str ?: "",
            author = d.at("author").str ?: "",
            channelId = d.at("authorId").str ?: "",
            lengthSec = d.at("lengthSeconds").int ?: 0,
            views = d.at("viewCount").long ?: 0,
            description = d.at("description").str ?: "",
            keywords = d.at("keywords").arr.mapNotNull { it.str },
            live = live,
            hls = hls,
            video = formats.filter { it.isVideo },
            audio = originalFirst(formats.filter { !it.isVideo }),
            captions = d.at("captions").arr.mapNotNull { c ->
                val url = c.at("url").str ?: return@mapNotNull null
                val label = c.at("label").str ?: ""
                Caption(c.at("language_code").str ?: c.at("languageCode").str ?: "", label, captions(b, url), label.contains("auto-generated", true))
            },
            expiresAt = expire ?: (Sys.nowMs() / 1000 + 18000),
            client = "server",
            latency = latencyClass(d.at("latencyClass").str),
            loudnessDb = d.at("loudnessDb").str?.toDoubleOrNull()?.toFloat(),
        )
    }

    suspend fun streamHls(id: String): Stream {
        val s = stream(id)
        if (s.live || s.client == "server-kept") return s
        if (s.client == "server-kept-webm") return streamHlsOf(id, streamFromServer(id))
        return streamHlsOf(id, s)
    }

    private suspend fun streamHlsOf(id: String, s: Stream): Stream {
        val b = base
        val url = "$b/api/p/hls/$id.m3u8"
        val ok = runCatching { Net.get(url, headers()).startsWith("#EXTM3U") }.getOrDefault(false)
        if (!ok) throw YtError("The server has no HLS for this video", YtError.Kind.NETWORK)
        return s.copy(hls = url)
    }

    fun headersFor(url: String): Map<String, String>? = authFor(url)?.let { mapOf("Authorization" to it) }

    private fun serverError(code: Int) = when (code) {
        401, 403 -> "The server didn't accept the login (Settings → Server)"
        429 -> "The server says too many requests. Try again in a little while"
        503 -> "The server is busy right now. Try again in a few minutes"
        404 -> "This video is unavailable"
        else -> "The server answered HTTP $code"
    }

    private fun captions(b: String, url: String): String {
        val path = url.replace(Regex("^https?://[^/]+"), "")
        return b + if (path.startsWith("/api/v1/captions/")) "/companion$path" else path
    }

    fun captionUrl(c: Caption, to: String?): String? {
        val b = base
        if (b.isEmpty() || !c.url.startsWith("$b/")) return null
        val lang = to?.takeIf { it != c.lang.substringBefore('-') } ?: return c.url
        val id = Regex("/captions/([A-Za-z0-9_-]{11})").find(c.url)?.groupValues?.get(1) ?: return c.url
        return "$b/api/p/sub/$id.vtt?tl=$lang"
    }

    private fun local(b: String, url: String) = b + url.replace(Regex("^https?://[^/]+"), "")

    private fun proxied(b: String, url: String): String {
        if (url.startsWith("/")) return b + url
        val host = url.substringAfter("://").substringBefore('/')
        if (!host.endsWith(".googlevideo.com")) return local(b, url)
        val query = url.substringAfter('?', "")
        return "$b/companion/videoplayback?$query&host=$host"
    }

    private fun range(s: String?): LongRange? {
        val (a, z) = s?.split('-')?.takeIf { it.size == 2 } ?: return null
        return (a.toLongOrNull() ?: return null)..(z.toLongOrNull() ?: return null)
    }

    private fun xtags(url: String): Map<String, String> =
        url.substringAfter("xtags=", "").substringBefore('&').replace("%3D", "=", true).replace("%3A", ":", true)
            .split(':').mapNotNull { p -> p.split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0] to it[1] } }.toMap()

    private fun format(b: String, f: JsonElement): Format? {
        val url = f.at("url").str ?: return null
        val type = f.at("type").str ?: return null
        val mime = type.substringBefore(';').trim()
        val size = f.at("size").str?.split('x')
        val tags = if (mime.startsWith("audio")) xtags(url) else emptyMap()
        val lang = tags["lang"]
        val original = tags["acont"] == "original"
        return Format(
            itag = f.at("itag").int ?: 0,
            url = proxied(b, url),
            mime = mime,
            codecs = type.substringAfter("codecs=\"", "").substringBefore('"'),
            width = size?.getOrNull(0)?.toIntOrNull() ?: 0,
            height = size?.getOrNull(1)?.toIntOrNull() ?: 0,
            fps = f.at("fps").int ?: 0,
            bitrate = f.at("bitrate").int ?: 0,
            contentLength = f.at("clen").long ?: 0,
            initRange = range(f.at("init").str),
            indexRange = range(f.at("index").str),
            qualityLabel = f.at("qualityLabel").str ?: "",
            sampleRate = f.at("audioSampleRate").int ?: 0,
            channels = f.at("audioChannels").int ?: 2,
            audioTrack = f.at("audioTrack.id").str ?: lang?.let { "$it.${if (original) 4 else 3}" },
            audioTrackName = f.at("audioTrack.displayName").str
                ?: lang?.let { Sys.languageName(it, L.lang) + if (original) " " + tr("(original)") else "" },
            audioDefault = f.at("audioTrack.isDefault").str?.let { it == "true" } ?: true,
            drc = "drc" in tags,
        )
    }
}
