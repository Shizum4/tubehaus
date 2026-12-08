package app.tubehaus.engine

import java.io.OutputStream
import java.util.concurrent.ConcurrentHashMap

object LiveDvr {
    private const val BACK_MS = 2 * 3600_000L

    private class Media(val url: String) {
        @Volatile var template: String? = null
        @Volatile var used = System.currentTimeMillis()
    }
    private val media = ConcurrentHashMap<String, Media>()
    private val SQ = Regex("/sq/(\\d+)/")

    suspend fun master(url: String): String? = runCatching {
        if (!url.contains("googlevideo.com") && !url.contains("youtube.com/api/manifest")) return null
        val text = Net.get(url)
        if (!text.startsWith("#EXTM3U")) return null
        val port = Sabr.port()
        val out = StringBuilder()
        for (line in text.lines()) {
            out.append(
                if (line.startsWith("http")) {
                    val k = Integer.toHexString(line.hashCode()) + Integer.toHexString(line.length)
                    media.getOrPut(k) { Media(line) }.used = System.currentTimeMillis()
                    "http://127.0.0.1:$port/dvr/m?k=$k"
                } else line,
            ).append('\n')
        }
        sweep()
        val k = "master" + Integer.toHexString(url.hashCode())
        masters[k] = out.toString()
        "http://127.0.0.1:$port/dvr/master?k=$k"
    }.getOrNull()
    private val masters = ConcurrentHashMap<String, String>()

    private fun sweep() {
        val old = System.currentTimeMillis() - 6 * 3600_000L
        media.entries.removeIf { it.value.used < old }
        if (masters.size > 20) masters.clear()
    }

    internal fun serve(out: OutputStream, path: String, q: Map<String, String>, reply: (Int, String, ByteArray) -> Unit) {
        when {
            path.startsWith("/dvr/master") -> masters[q["k"]]?.let { reply(200, "application/vnd.apple.mpegurl", it.toByteArray()) }
                ?: reply(404, "text/plain", ByteArray(0))
            path.startsWith("/dvr/m") -> {
                val m = media[q["k"]] ?: return reply(404, "text/plain", ByteArray(0))
                m.used = System.currentTimeMillis()
                val text = runCatching { kotlinx.coroutines.runBlocking { Net.get(m.url) } }.getOrNull()
                    ?: return reply(502, "text/plain", ByteArray(0))
                reply(200, "application/vnd.apple.mpegurl", longer(m, text, q["k"]!!).toByteArray())
            }
            path.startsWith("/dvr/s/") -> path.split('/').let { p -> segment(out, media[p.getOrNull(3)], p.getOrNull(4)?.toLongOrNull(), reply) }
            else -> reply(404, "text/plain", ByteArray(0))
        }
    }

    private fun longer(m: Media, text: String, k: String): String {
        val lines = text.lines()
        val firstUrl = lines.firstOrNull { it.startsWith("http") } ?: return text
        val first = SQ.find(firstUrl)?.groupValues?.get(1)?.toLongOrNull() ?: return text
        m.template = firstUrl
        val seq = lines.firstOrNull { it.startsWith("#EXT-X-MEDIA-SEQUENCE:") }?.substringAfter(':')?.trim()?.toLongOrNull()
        if (seq == null || seq != first) return text
        val dur = lines.firstOrNull { it.startsWith("#EXTINF:") }?.substringAfter(':')?.substringBefore(',')?.toDoubleOrNull() ?: return text
        val back = minOf(first, (BACK_MS / (dur * 1000)).toLong())
        if (back <= 0) return text
        val sb = StringBuilder()
        var inHeader = true
        for (line in lines) {
            if (inHeader && (line.startsWith("#EXTINF:") || line.startsWith("#EXT-X-PROGRAM-DATE-TIME") || line.startsWith("http"))) {
                inHeader = false
                val d = "%.3f".format(java.util.Locale.ROOT, dur)
                for (n in first - back until first) sb.append("#EXTINF:").append(d).append(",\n/dvr/s/").append(k).append('/').append(n).append("/seg.ts\n")
            }
            when {
                line.startsWith("#EXT-X-MEDIA-SEQUENCE:") -> sb.append("#EXT-X-MEDIA-SEQUENCE:").append(first - back).append('\n')
                line.startsWith("#EXT-X-PROGRAM-DATE-TIME") || line.startsWith("#EXT-X-DATERANGE") -> {}
                line.isNotEmpty() -> sb.append(line).append('\n')
            }
        }
        return sb.toString()
    }

    private fun segment(out: OutputStream, m: Media?, n: Long?, reply: (Int, String, ByteArray) -> Unit) {
        val t = m?.template
        if (t == null || n == null || n < 0) return reply(404, "text/plain", ByteArray(0))
        m.used = System.currentTimeMillis()
        val url = t.replace(SQ, "/sq/$n/")
        var code = 502
        for (attempt in 0 until 3) {
            if (attempt > 0) Thread.sleep(400L * attempt)
            val got = runCatching {
                Net.client.newCall(okhttp3.Request.Builder().url(url).build()).execute().use {
                    code = it.code
                    if (it.isSuccessful) (it.header("Content-Type") ?: "video/mp2t") to it.body!!.bytes() else null
                }
            }.getOrNull()
            if (got != null) return reply(200, got.first, got.second)
            if (code == 404 || code == 403) break
        }
        reply(if (code == 404) 404 else 502, "text/plain", ByteArray(0))
    }

}
