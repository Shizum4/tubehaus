package app.tubehaus.engine

sealed interface Item { val id: String }

@kotlinx.serialization.Serializable
data class Video(
    override val id: String,
    val title: String,
    val author: String = "",
    val channelId: String = "",
    val lengthSec: Int = 0,
    val viewsText: String = "",
    val views: Long = 0,
    val publishedText: String = "",
    val publishedAt: Long = 0,
    val live: Boolean = false,
    val short: Boolean = false,
    val avatar: String = "",
    val members: Boolean = false,
) : Item {
    val thumb: String get() = "https://i.ytimg.com/vi/$id/hqdefault.jpg"
    val thumbHigh: String get() = "https://i.ytimg.com/vi/$id/maxresdefault.jpg"
}

data class Channel(
    override val id: String,
    val name: String,
    val avatar: String = "",
    val subsText: String = "",
    val handle: String = "",
) : Item

data class Playlist(
    override val id: String,
    val title: String,
    val thumb: String = "",
    val countText: String = "",
    val author: String = "",
) : Item

data class Page<T>(val items: List<T>, val next: String? = null)

data class Format(
    val itag: Int,
    val url: String,
    val mime: String,
    val codecs: String,
    val width: Int = 0,
    val height: Int = 0,
    val fps: Int = 0,
    val bitrate: Int = 0,
    val contentLength: Long = 0,
    val initRange: LongRange? = null,
    val indexRange: LongRange? = null,
    val qualityLabel: String = "",
    val sampleRate: Int = 0,
    val channels: Int = 2,
    val audioTrack: String? = null,
    val audioTrackName: String? = null,
    val audioDefault: Boolean = true,
    val drc: Boolean = false,
    val xtags: String? = null,
) {
    val isVideo get() = mime.startsWith("video")
    val audioLang: String? get() = audioTrack?.substringBefore('.')?.takeIf { it.isNotEmpty() }
    val audioContent: String? get() = Regex("acont(?:=|%3D)([a-z-]+)", RegexOption.IGNORE_CASE).let { r -> r.find(url) ?: xtags?.let { r.find(it) } }
        ?.groupValues?.get(1)?.lowercase()
    val codecFamily: String
        get() = when {
            codecs.startsWith("av01") -> "av1"
            codecs.startsWith("vp9") || codecs.startsWith("vp09") -> "vp9"
            codecs.startsWith("avc1") -> "h264"
            codecs.startsWith("opus") -> "opus"
            codecs.startsWith("mp4a") -> "aac"
            else -> codecs
        }
}

fun originalFirst(audio: List<Format>): List<Format> = when {
    audio.any { it.audioContent == "original" } -> audio.map { it.copy(audioDefault = it.audioContent == "original") }
    audio.any { it.audioTrack?.endsWith(".4") == true } && audio.any { it.audioTrack?.endsWith(".3") == true } ->
        audio.map { it.copy(audioDefault = it.audioTrack?.endsWith(".4") == true) }
    else -> audio
}

fun loudnessIn(d: kotlinx.serialization.json.JsonElement?): Float? {
    val ac = d.at("playerConfig.audioConfig")
    val target = ac.at("loudnessTargetLkfs").str?.toDoubleOrNull() ?: -14.0
    for (k in listOf("perceptualLoudnessDb", "trackAbsoluteLoudnessLkfs"))
        ac.at(k).str?.toDoubleOrNull()?.let { return (it - target).toFloat() }
    ac.at("loudnessDb").str?.toDoubleOrNull()?.let { return it.toFloat() }
    return d.at("streamingData.adaptiveFormats").arr
        .firstOrNull { it.at("mimeType").str?.startsWith("audio") == true && it.at("loudnessDb").str?.toDoubleOrNull() != null }
        ?.at("loudnessDb").str?.toDoubleOrNull()?.toFloat()
}

fun latencyClass(s: String?): String? = s?.substringAfter("LATENCY_", "")?.takeIf { it.isNotEmpty() }

@kotlinx.serialization.Serializable
data class Caption(val lang: String, val name: String, val url: String, val auto: Boolean)

data class Stream(
    val id: String,
    val title: String,
    val author: String,
    val channelId: String,
    val lengthSec: Int,
    val views: Long,
    val description: String,
    val keywords: List<String>,
    val live: Boolean,
    val hls: String?,
    val video: List<Format>,
    val audio: List<Format>,
    val captions: List<Caption>,
    val expiresAt: Long,
    val client: String,
    val storyboard: String? = null,
    val latency: String? = null,
    val loudnessDb: Float? = null,
) {
    fun asVideo() = Video(id, title, author, channelId, lengthSec, views = views, live = live)
}

data class Details(
    val likesText: String = "",
    val subsText: String = "",
    val avatar: String = "",
    val publishedText: String = "",
    val viewsText: String = "",
    val related: List<Item> = emptyList(),
    val relatedNext: String? = null,
    val commentsToken: String? = null,
    val commentSorts: List<Pair<String, String>> = emptyList(),
    val commentsCount: String = "",
    val chapters: List<Chapter> = emptyList(),
    val title: String = "",
    val author: String = "",
    val channelId: String = "",
    val heat: Heat = Heat(),
)

data class Chapter(val title: String, val startMs: Long, val thumb: String = "")

data class Comment(
    val id: String,
    val author: String,
    val avatar: String,
    val text: String,
    val likes: String,
    val replies: Int,
    val published: String,
    val channelId: String,
    val repliesToken: String?,
    val byCreator: Boolean = false,
    val pinned: Boolean = false,
)

data class ChannelPage(
    val id: String,
    val name: String,
    val avatar: String,
    val banner: String,
    val handle: String,
    val subsText: String,
    val videoCountText: String,
    val items: Page<Item>,
    val description: String = "",
    val aboutToken: String? = null,
    val tabs: List<ChannelTab> = emptyList(),
    val searchable: Boolean = false,
    val linkText: String = "",
    val linkMore: String = "",
    val featured: Video? = null,
    val featuredText: String = "",
    val shelves: Page<Shelf> = Page(emptyList()),
    val posts: Page<Post> = Page(emptyList()),
)

data class ChannelTab(val title: String, val params: String, val kind: String)

data class Shelf(val title: String, val items: List<Item>, val playlistId: String? = null, val tabParams: String? = null) {
    val id: String get() = title + (items.firstOrNull()?.id ?: "")
}

data class Post(
    val id: String,
    val author: String,
    val avatar: String,
    val published: String,
    val text: String,
    val links: List<TextLink> = emptyList(),
    val likes: String = "",
    val replies: String = "",
    val images: List<String> = emptyList(),
    val video: Video? = null,
    val playlist: Playlist? = null,
    val poll: List<String> = emptyList(),
    val pollVotes: String = "",
)

data class TextLink(val start: Int, val end: Int, val url: String)

data class ChannelAbout(
    val description: String,
    val links: List<ChannelLink>,
    val url: String,
    val country: String,
    val joinedText: String,
    val viewsText: String,
    val subsText: String,
    val videoCountText: String,
)

data class ChannelLink(val title: String, val text: String, val url: String, val icon: String)

data class PlaylistPage(
    val id: String,
    val title: String,
    val author: String,
    val countText: String,
    val items: Page<Item>,
)

class YtError(message: String, val kind: Kind = Kind.OTHER) : Exception(message) {
    enum class Kind { UNAVAILABLE, AGE, LOGIN, NETWORK, OTHER }
}
