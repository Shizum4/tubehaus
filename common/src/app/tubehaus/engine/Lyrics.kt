package app.tubehaus.engine

object Lyrics {
    data class Line(val ms: Long, val text: String)

    data class Found(val lines: List<Line>, val synced: Boolean, val youTube: Boolean = false)

    private val cache = HashMap<String, Found>()
    private val missing = HashMap<String, Boolean>()
    private val HEADERS = mapOf("User-Agent" to "TubeHaus (https://github.com/biolend83/tubehaus)")

    suspend fun find(s: Song): Found? {
        cache[s.id]?.let { return it }
        if (missing[s.id] == true) return null
        val yt = youTube(s.id)
        if (yt != null && yt.synced) { cache[s.id] = yt; return yt }
        lrclib(s)?.let { if (it.synced || yt == null) { cache[s.id] = it; return it } }
        if (yt != null) { cache[s.id] = yt; return yt }
        return null
    }

    private suspend fun lrclib(s: Song): Found? {
        var failed = false
        for (q in queries(s.title, s.artist).take(3)) {
            val list = try {
                parse(Net.get("https://lrclib.net/api/search?q=" + urlEncode(q), HEADERS)).arr
            } catch (e: Exception) { failed = true; break }
            val exact = choose(list, s.lengthSec)
            val pick = exact ?: loose(list, q) ?: continue
            val synced = if (exact == null) null else pick.at("syncedLyrics").str?.takeIf { it.isNotBlank() }
            val found = if (synced != null) Found(lrc(synced), true)
            else Found((pick.at("plainLyrics").str ?: "").lines().map { Line(0, it.trim()) }, false)
            if (found.lines.none { it.text.isNotEmpty() }) continue
            cache[s.id] = found
            return found
        }
        if (!failed) missing[s.id] = true
        return null
    }

    private suspend fun youTube(videoId: String): Found? = runCatching {
        val next = InnerTube.call("next", mapOf("videoId" to videoId), Clients.MUSIC)
        val tab = next.findAll("browseEndpoint").firstOrNull { it.at("browseId").str?.startsWith("MPLY") == true } ?: return null
        val body = mapOf("browseId" to tab.at("browseId").str, "params" to tab.at("params").str)
        val timed = InnerTube.call("browse", body, Clients.MUSIC_ANDROID)
            .findAll("timedLyricsData").firstOrNull().arr
            .mapNotNull { l ->
                val ms = l.at("cueRange.startTimeMilliseconds").str?.toLongOrNull() ?: return@mapNotNull null
                Line(ms, (l.at("lyricLine").str ?: "").trim())
            }
        if (timed.count { it.text.isNotEmpty() && it.text.any { c -> c != '♪' && !c.isWhitespace() } } >= 2) return Found(timed, true, youTube = true)
        val plain = InnerTube.call("browse", body, Clients.MUSIC)
            .findAll("musicDescriptionShelfRenderer").firstOrNull()
            ?.at("description.runs")?.arr?.joinToString("") { it.at("text").str ?: "" }.orEmpty()
        if (plain.isBlank()) null else Found(plain.lines().map { Line(0, it.trim()) }, false, youTube = true)
    }.getOrNull()

    private fun choose(list: List<kotlinx.serialization.json.JsonElement>, len: Int): kotlinx.serialization.json.JsonElement? {
        val fits = list.filter { r ->
            if (r.at("instrumental").bool) return@filter false
            val d = r.at("duration").str?.toDoubleOrNull() ?: return@filter len == 0
            len == 0 || kotlin.math.abs(d - len) <= 5
        }
        return fits.firstOrNull { !it.at("syncedLyrics").str.isNullOrBlank() } ?: fits.firstOrNull { !it.at("plainLyrics").str.isNullOrBlank() }
    }

    private fun loose(list: List<kotlinx.serialization.json.JsonElement>, q: String): kotlinx.serialization.json.JsonElement? {
        val query = q.lowercase()
        return list.firstOrNull { r ->
            val name = clean(r.at("trackName").str ?: "").lowercase()
            !r.at("instrumental").bool && name.length >= 3 && query.contains(name) && !r.at("plainLyrics").str.isNullOrBlank()
        }
    }

    fun queries(title: String, channel: String): List<String> {
        var t = title.replace(Regex("[\\[【].*?[\\]】]"), " ")
        var artistFromTitle: String? = null
        Regex("^(.*?)(?:^|\\s)['‘\"“](.+?)['’\"”](?=\\s|$)(.*)$").find(t.trim())?.let { m ->
            if (m.groupValues[1].isNotBlank()) artistFromTitle = m.groupValues[1].trim()
            t = m.groupValues[2] + " " + m.groupValues[3]
        }
        if (artistFromTitle == null) Regex("^(.+?)\\s+[-_–]\\s+(.+)$").find(t.trim())?.let { m ->
            artistFromTitle = m.groupValues[1].trim(); t = m.groupValues[2]
        }
        t = t.replace(Regex("(?i)\\b(official|music video|m/?v|lyrics?( video)?|audio|visualizer|performance video|live clip)\\b"), " ")
        val main = clean(t.replace(Regex("\\(.*?\\)+|（.*?）"), " "))
        val inner = Regex("\\(([^()]+)\\)").findAll(t).map { clean(it.groupValues[1]) }
            .firstOrNull { it.isNotEmpty() && !Regex("(?i)^(feat|ft|prod|with|from|ost)\\b").containsMatchIn(it) }
        val ch = channel.removeSuffix(" - Topic").replace(Regex("(?i)vevo|official|\\bchannel\\b"), " ")
        val chMain = clean(ch.replace(Regex("[\\[(（].*?[\\])）]"), " "))
        val chInner = Regex("[\\[(（]([^\\])）]+)[\\])）]").find(ch)?.groupValues?.get(1)?.let(::clean)
        val artists = listOfNotNull(artistFromTitle?.let { clean(it.replace(Regex("\\(.*?\\)"), " ")) }, chInner, chMain).filter { it.isNotEmpty() }.distinct()
        val titles = listOfNotNull(main.takeIf { it.isNotEmpty() }, inner).distinct()
        return buildList {
            for (a in artists.take(2)) for (x in titles) add("$x $a")
            titles.firstOrNull()?.let { add(it) }
        }.distinct()
    }

    private fun clean(s: String) = s.replace(Regex("[\"'“”‘’|]"), " ").replace(Regex("\\s+"), " ").trim()

    fun lrc(text: String): List<Line> {
        val stamp = Regex("\\[(\\d+):(\\d+(?:\\.\\d+)?)]")
        return text.lines().flatMap { l ->
            val times = stamp.findAll(l).toList()
            if (times.isEmpty()) return@flatMap emptyList()
            val words = l.substring(times.last().range.last + 1).trim()
            times.map { m -> Line((m.groupValues[1].toLong() * 60_000 + (m.groupValues[2].toDouble() * 1000).toLong()), words) }
        }.sortedBy { it.ms }
    }
}
