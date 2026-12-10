package app.tubehaus.data

import app.tubehaus.engine.Video
import kotlinx.serialization.Serializable


@Serializable
data class Meta(
    val id: String,
    val title: String = "",
    val author: String = "",
    val authorId: String = "",
    val len: Int = 0,
    val published: Long = 0,
    val views: Long = 0,
    val live: Boolean = false,
    val at: Long = 0,
) {
    fun video() = Video(id, title, author, authorId, len, views = views, publishedAt = published, live = live)
}

fun Video.meta(at: Long = 0) = Meta(id, title, author, channelId, lengthSec,
    publishedAt.takeIf { it > 0 } ?: app.tubehaus.engine.SearchRefine.ago(publishedText)?.let { app.tubehaus.engine.Sys.nowMs() / 1000 - it } ?: 0,
    views, live, at)

@Serializable
data class Sub(val name: String = "", val thumb: String = "", val at: Long = 0)

@Serializable
data class PlaylistData(val title: String, val items: List<Meta> = emptyList(), val updated: Long = 0)

@Serializable
data class SubGroup(val name: String, val channels: List<String> = emptyList())

@Serializable
data class ViewerProfile(val name: String, val avatar: String = "")

@Serializable
data class Library(
    val subs: Map<String, Sub> = emptyMap(),
    val hist: List<Meta> = emptyList(),
    val pos: Map<String, List<Long>> = emptyMap(),
    val wl: List<Meta> = emptyList(),
    val likes: List<Meta> = emptyList(),
    val dislikes: List<String> = emptyList(),
    val playlists: Map<String, PlaylistData> = emptyMap(),
    val groups: List<SubGroup> = emptyList(),
    val profile: ViewerProfile? = null,
)

@Serializable
data class Taste(
    val ch: Map<String, Double> = emptyMap(),
    val kw: Map<String, Double> = emptyMap(),
    val seen: Map<String, Long> = emptyMap(),
    val names: Map<String, String> = emptyMap(),
    val decayed: Long = 0,
    val related: Map<String, List<Meta>> = emptyMap(),
    val hiddenVideos: List<String> = emptyList(),
    val hiddenChannels: List<String> = emptyList(),
    val kwTime: Map<String, Map<String, Double>> = emptyMap(),
)

@Serializable
data class Settings(
    val lang: String = "",
    val region: String = "",
    val maxHeight: Int = 1080,
    val maxHeightMobileData: Int = 480,
    val autoplay: Boolean = true,
    val captions: Boolean = false,
    val captionLang: String = "",
    val captionSize: Int = 100,
    val captionBg: Int = 75,
    val captionPos: Int = 0,
    val doubleTapSeek: Boolean = true,
    val swipeGestures: Boolean = true,
    val swipeSeek: Boolean = false,
    val groupsSynced: Boolean = false,
    val haptics: Boolean = false,
    val rotateFull: Boolean = true,
    val hideMusicTab: Boolean = true,
    val hideSubscriptions: Boolean = false,
    val hideNotifications: Boolean = false,
    val hideCastButton: Boolean = false,
    val hideLogo: Boolean = false,
    val speed: Float = 1f,
    val backgroundPlay: Boolean = true,
    val calm: Boolean = false,
    val dark: Int = 0,
    val nightTheme: Int = 2,
    val historyOff: Boolean = false,
    val profile: String = "",
    val volume: Float = 1f,
    val welcomed: Boolean = false,
    val hideThumbs: Boolean = false,
    val hideComments: Boolean = false,
    val homeOff: Boolean = false,
    val dimWatched: Boolean = false,
    val groupDays: Int = 7,
    val learnOff: Boolean = false,
    val leaveVideo: Int = 0,
    val watchedCount: Int = 0,
    val starAsked: Boolean = false,
    val playMethod: String = "",
    val winW: Int = 0,
    val winH: Int = 0,
    val winMax: Boolean = false,
    val subsFeedOff: Boolean = false,
    val subsHideAll: Boolean = false,
    val subsGroup: String = "",
    val recentSearches: List<String> = emptyList(),
    val hideShorts: Boolean = true,
    val hideRelated: Boolean = false,
    val server: String = "",
    val serverUser: String = "",
    val serverPass: String = "",
    val serverToken: String = "",
    val peerCode: String = "",
    val peerAddresses: String = "",
    val checkUpdates: Boolean = true,
    val textScale: Float = 1f,
    val motion: String = "system",
    val searchGrid: Boolean = false,
    val hideBars: Boolean = false,
    val autoHideNav: Boolean = true,
    val tapToPause: Boolean = false,
    val longBuffer: Boolean = false,
    val bufferMb: Int = 0,
    val sideTab: String = "next",
    val searchAtBottom: Boolean = false,
    val theater: Boolean = false,
    val underVideo: Int = 0,
    val hideUnder: List<String> = emptyList(),
    val railCollapsed: Boolean = false,
    val offlineHeight: Int = 720,
    val offlineDir: String = "",
    val removeWatched: Boolean = false,
    val linkPromptHidden: Boolean = false,
    val keepDownloads: Set<String> = emptySet(),
    val audioDevice: String = "",
    val tvMode: Int = 0,
    val enableABRepeat: Boolean = false,
    val heatmap: Boolean = true,
    val dearrow: Boolean = true,
    val dearrowThumbs: Boolean = false,
    val showDislikes: Boolean = true,
    val sponsor: Boolean = true,
    val sponsorCats: List<String> = listOf("sponsor", "selfpromo", "interaction"),
    val checkedAt: Long = 0,
    val skipVersion: String = "",
    val seenVersion: String = "",
    val channelSpeed: Map<String, Float> = emptyMap(),
    val speedPerChannel: Boolean = true,
    val codec: String = "",
    val musicAudioOnly: Boolean = true,
    val lyricsAt: Int = 45,
    val breakMinutes: Int = 0,
    val dailyMinutes: Int = 0,
    val look: Int = 3,
    val accentName: String = "ember",
    val kids: Boolean = false,
    val kidsPin: String = "",
    val kidsChannels: List<String> = emptyList(),
    val kidsMinutes: Int = 0,
    val kidsSaved: List<Boolean> = emptyList(),
    val smart: Boolean = true,
    val nearby: Boolean = false,
    val connectReceive: Boolean = false,
    val tabOrder: List<String> = emptyList(),
    val twitchEnabled: Boolean = false,
    val instagramEnabled: Boolean = false,
    val communityEnabled: Boolean = false,
    val nearId: String = "",
    val nearName: String = "",
    val nearAllowed: List<String> = emptyList(),
    val autoSave: Map<String, Long> = emptyMap(),
    val serverCerts: List<String> = emptyList(),
    val soundNorm: Boolean = true,
    val soundVideo: Boolean = false,
    val eqOn: Boolean = false,
    val eqGains: List<Float> = emptyList(),
    val soundWidth: Int = 100,
    val soundBalance: Int = 0,
    val nightSound: Boolean = false,
)

@Serializable
data class DayStats(
    val video: Long = 0,
    val music: Long = 0,
    val ch: Map<String, Long> = emptyMap(),
    val art: Map<String, Long> = emptyMap(),
    val n: Int = 0,
)

@Serializable
data class WatchStats(
    val days: Map<String, DayStats> = emptyMap(),
    val names: Map<String, String> = emptyMap(),
    val remindedOn: String = "",
)

@Serializable
data class SongMeta(
    val id: String,
    val title: String = "",
    val artist: String = "",
    val artistId: String = "",
    val album: String = "",
    val albumId: String = "",
    val len: Int = 0,
    val art: String = "",
)

@Serializable
data class CardMeta(val id: String, val title: String = "", val subtitle: String = "", val art: String = "", val kind: String = "")

@Serializable
data class MusicData(
    val recent: List<SongMeta> = emptyList(),
    val searches: List<String> = emptyList(),
    val opened: List<CardMeta> = emptyList(),
    val liked: List<SongMeta> = emptyList(),
)
