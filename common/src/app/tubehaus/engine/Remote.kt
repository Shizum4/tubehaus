package app.tubehaus.engine

import kotlinx.serialization.json.JsonPrimitive
import kotlin.concurrent.Volatile

object Remote {
    private const val CLIENTS_URL = "https://raw.githubusercontent.com/biolend83/tubehaus/android-app/clients.json"
    private const val RELEASES_URL = "https://api.github.com/repos/biolend83/tubehaus/releases?per_page=30"
    var githubToken: String? = null
    private fun ghHeaders() = mapOf("Accept" to "application/vnd.github+json") +
        (githubToken?.let { mapOf("Authorization" to "Bearer $it") } ?: emptyMap())
    const val DAY = 86_400_000L

    @Volatile var clientsFile: okio.Path? = null

    fun restoreClients() {
        runCatching { clientsFile?.readTextOrNull()?.let(::clients) }?.getOrNull()?.let { Clients.PLAYERS = it }
    }

    suspend fun refreshClients() {
        val text = runCatching { Net.get(CLIENTS_URL) }.getOrNull() ?: return
        val list = runCatching { clients(text) }.getOrNull() ?: return
        Clients.PLAYERS = list
        runCatching { clientsFile?.writeText(text) }
    }

    private fun clients(text: String): List<Client>? {
        val list = parse(text).at("players").arr.mapNotNull { p ->
            Client(
                name = p.at("name").str ?: return@mapNotNull null,
                version = p.at("version").str ?: return@mapNotNull null,
                id = p.at("id").int ?: return@mapNotNull null,
                userAgent = p.at("userAgent").str ?: return@mapNotNull null,
                extra = p.at("extra").obj?.mapValues { (_, v) ->
                    val prim = v as? JsonPrimitive
                    if (prim != null && !prim.isString) prim.content.toIntOrNull() ?: prim.content else v.str ?: ""
                } ?: emptyMap(),
            )
        }
        return list.takeIf { it.isNotEmpty() }
    }

    data class Release(val version: String, val page: String, val download: String?, val notes: List<String> = emptyList())

    const val HIKARI_RELEASES = "https://github.com/Shizum4/hikari-updates/releases"

    suspend fun hikariRelease(current: String, server: String, includeCurrent: Boolean = false): Release? {
        val pcOrigin = Regex("""^https?://(?:\[[^]]+]|[^/:?#]+)""").find(server)?.value
        val github = "$HIKARI_RELEASES/latest/download/"
        val feeds = listOfNotNull(github, pcOrigin?.let { "$it:7720/hikari/" })
        for (base in feeds) {
            val d = kotlinx.coroutines.withTimeoutOrNull(if (base == github) 5_000 else 2_500) {
                try {
                    parse(Net.get(base + "latest.json"))
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
            } ?: continue
            val version = d.at("version").str ?: continue
            val name = d.at("url").str ?: continue
            val hash = d.at("sha256").str ?: continue
            if (!Regex("[0-9]+[.][0-9]+[.][0-9]+").matches(version)) continue
            if (name != "hikari-$version.apk" || !Regex("[a-f0-9]{64}").matches(hash)) continue
            if (!newer(version, current) && !(includeCurrent && version == current)) return null
            val notes = d.at("notes").str.orEmpty().lineSequence().filter { it.isNotBlank() }.toList()
            val page = if (base == github) "$HIKARI_RELEASES/tag/v$version" else base + "latest.json"
            val download = if (base == github) "$HIKARI_RELEASES/download/v$version/$name" else base + name
            return Release(version, page, "$download#$hash", notes)
        }
        return null
    }

    data class Notes(val version: String, val lines: List<String>)

    suspend fun releaseNotes(tag: String = "app-v"): List<Notes>? {
        val text = runCatching { Net.get(RELEASES_URL, ghHeaders()) }.getOrNull() ?: return null
        val list = runCatching { parse(text).arr }.getOrNull() ?: return null
        return list.filter { it.at("draft").bool.not() && it.at("tag_name").str?.startsWith(tag) == true }
            .map { Notes(it.at("tag_name").str!!.removePrefix(tag), whatsNew(it.at("body").str ?: "")) }
            .filter { it.lines.isNotEmpty() }
            .sortedByDescending { version(it.version) }
    }

    fun whatsNew(body: String): List<String> {
        val lines = body.replace("\r", "").lines()
        val start = lines.indexOfFirst { it.trimStart().startsWith("#") && it.contains("What's new", ignoreCase = true) }
        if (start < 0) return emptyList()
        val out = mutableListOf<String>()
        for (raw in lines.drop(start + 1)) {
            if (raw.trimStart().startsWith("#")) break
            if (raw.isBlank()) continue
            val indent = raw.length - raw.trimStart().length
            val t = raw.trimStart()
            val point = t.startsWith("- ") || t.startsWith("* ")
            val text = clean(if (point) t.drop(2) else t)
            when {
                point && indent >= 2 -> out += "  - $text"
                point -> out += "- $text"
                indent >= 2 && out.isNotEmpty() -> out[out.lastIndex] = out.last() + " " + text
                else -> out += text
            }
        }
        return out
    }

    private val link = Regex("""\[([^\]]+)]\([^)]*\)""")
    private fun clean(s: String): String =
        s.replace(link, "$1").replace("`", "").replace("<br>", " ")
            .replace("**", "\u0001").replace("*", "").replace("\u0001", "**")
            .replace("> [!", "[!").trim()

    fun newer(a: String, b: String) = version(a) > version(b)

    suspend fun newerRelease(tag: String, current: String, asset: String?): Release? =
        newerReleaseWhere(tag, current, asset?.let { a -> { name: String -> name.endsWith(a) } })

    suspend fun newerReleaseWhere(tag: String, current: String, pick: ((String) -> Boolean)?): Release? {
        val text = runCatching { Net.get(RELEASES_URL, ghHeaders()) }.getOrNull() ?: return null
        val best = runCatching { parse(text).arr }.getOrNull().orEmpty()
            .filter { it.at("draft").bool.not() && it.at("tag_name").str?.startsWith(tag) == true }
            .maxByOrNull { version(it.at("tag_name").str!!.removePrefix(tag)) }
            ?: return null
        val v = best.at("tag_name").str!!.removePrefix(tag)
        if (version(v) <= version(current)) return null
        val file = pick?.let { p -> best.at("assets").arr.firstOrNull { it.at("name").str?.let(p) == true }?.at("browser_download_url").str }
        return Release(v, best.at("html_url").str ?: "https://github.com/biolend83/tubehaus/releases", file, whatsNew(best.at("body").str ?: ""))
    }

    private fun version(v: String): Long =
        v.split('.').take(3).map { it.takeWhile(Char::isDigit).toLongOrNull() ?: 0 }
            .let { p -> (p.getOrElse(0) { 0 } shl 32) + (p.getOrElse(1) { 0 } shl 16) + p.getOrElse(2) { 0 } }
}
