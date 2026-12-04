package app.tubehaus.ui

import app.tubehaus.engine.SponsorBlock
import app.tubehaus.engine.Sys
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.tubehaus.engine.Caption
import app.tubehaus.engine.Chapter
import app.tubehaus.engine.Storyboard
import app.tubehaus.engine.chaptersIn
import app.tubehaus.engine.Details
import app.tubehaus.engine.Stream
import app.tubehaus.engine.Video
import app.tubehaus.engine.YouTube
import app.tubehaus.engine.YtError
import app.tubehaus.rec.Learn
import app.tubehaus.data.SongMeta
import app.tubehaus.engine.Music
import app.tubehaus.engine.Song
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.isActive

/**
 * What is playing: loads a video's streams and its watch page, resumes where you left off,
 * keeps the history and resume point up to date, learns from how much you watched and
 * plays the next one (your queue, else the top related video).
 */
class Playback(private val app: AppState) {
    companion object { const val END = -1L }

    var video by mutableStateOf<Video?>(null)
        private set
    var stream by mutableStateOf<Stream?>(null)
        private set
    var details by mutableStateOf<Details?>(null)
        private set
    var error by mutableStateOf<String?>(null)
    /** the error is YouTube's age check, which needs a signed-in account: the player offers YouTube instead */
    var errorAge by mutableStateOf(false)
        private set
    var loading by mutableStateOf(false)
        private set
    /** videos to play after this one (a playlist you started) */
    var queue by mutableStateOf<List<Video>>(emptyList())
        private set
    private data class PreviousVideo(val video: Video, val advancedManualQueue: Boolean)
    private val previousVideos = ArrayDeque<PreviousVideo>()
    /** a video ended on its own: the one about to start, counted down on the player (5 s) */
    var upNext by mutableStateOf<Video?>(null)
    private var upNextJob: Job? = null
    /** the countdown's "Cancel": the video stays at its end */
    fun cancelUpNext() { upNextJob?.cancel(); upNextJob = null; upNext = null }
    /** "Play now" */
    fun playUpNext() { val n = upNext ?: return; cancelUpNext(); goNext(n) }
    private fun goNext(n: Video) {
        open(n, rest(n))
        if (app.current is Screen.Watch) app.stack[app.stack.size - 1] = Screen.Watch(n.id)
    }
    /** "Up next" when there is no queue */
    val next: Video?
        get() {
            if (music) return (songs.getOrNull(songAt + 1) ?: songs.firstOrNull()?.takeIf { repeat == 1 })?.video()
            val online = app.platform.online.value
            return queue.firstOrNull { online || app.offline.has(it.id) }
                ?: round.firstOrNull { loopList && round.size > 1 && (online || app.offline.has(it.id)) && it.id != video?.id }
                ?: if (online) details?.related?.filterIsInstance<Video>()?.firstOrNull { !it.live && !it.short }
                else app.offline.saved.value.items.values.filter { it.id != video?.id }.maxByOrNull { it.at }?.asVideo()
        }

    /** the playlist or queue that was started, all of it: "Repeat playlist" (#91) starts it again after the last one */
    var round by mutableStateOf<List<Video>>(emptyList())
        private set
    var loopList by mutableStateOf(false)
    /** the name of the playlist that was started ("Watch later"): the page then shows YouTube's playlist panel */
    var listTitle by mutableStateOf("")
        private set
    /** the playlist panel is open (over the page); folded, it is a bar at the bottom */
    var listPanel by mutableStateOf(true)
    /** what the playlist panel is about: a named list, or the queue made by hand ("Queue"); empty: no panel */
    val panelTitle: String get() = when {
        video == null || music -> ""
        listTitle.isNotEmpty() && round.size > 1 -> listTitle
        ownQueue && queue.isNotEmpty() -> tr("Queue")
        else -> ""
    }
    /** the videos of the panel: the whole named list, or the playing video and what is queued after it */
    val panelItems: List<Video> get() = if (listTitle.isNotEmpty() && round.size > 1) round else listOfNotNull(video) + queue
    /** the rest of the playlist in another order */
    fun shuffleQueue() { queue = queue.shuffled() }
    /** the videos after [n]: the queue, or the whole list again when it starts over */
    private fun rest(n: Video): List<Video> =
        if (queue.isEmpty() && loopList && round.firstOrNull()?.id == n.id) round.drop(1)
        else queue.filterNot { it.id == n.id }

    // ------------------------------------------------------------------ music
    /** what plays came from the music tab: the cover instead of the picture, songs one after another */
    var music by mutableStateOf(false)
        private set
    /** the music queue, the songs already heard included (so Previous works); [songAt] is the one playing */
    var songs by mutableStateOf<List<Song>>(emptyList())
        private set
    var songAt by mutableStateOf(0)
        private set
    val song: Song? get() = if (music) songs.getOrNull(songAt) else null
    /** 0 off, 1 the whole queue, 2 this song */
    var repeat by mutableStateOf(0)
    var shuffle by mutableStateOf(false)
        private set
    /** the queue comes from a radio and grows by itself near its end */
    private var radio = false
    /** "Watch video" in music: this song with its picture */
    var withVideo by mutableStateOf(false)
        private set

    /** A-B repeat: the part between [abA] and [abB] (ms) plays over and over; -1 when not set */
    var abA by mutableStateOf(-1L)
        private set
    var abB by mutableStateOf(-1L)
        private set

    /** the transcript was asked for (the player's menu, the button under the video): the watch page opens it */
    var transcriptAsked by mutableStateOf(false)
    var commentsAsked by mutableStateOf(false)
    /** a word to search the transcript for when it opens */
    var transcriptSearch by mutableStateOf("")
    /** chapters made from the captions (ui/Smart.kt) for a video without its own, by video id */
    var autoChapters by mutableStateOf<Pair<String, List<Chapter>>>("" to emptyList())

    /** the sound panel (ui/Sound.kt) is open */
    var soundOpen by mutableStateOf(false)

    /** "Loop video": this one plays again from the start; off again for the next video */
    var loop by mutableStateOf(false)
        private set
    /** the sleep timer: when it pauses (epoch ms), [END] for the end of this video, 0 when off */
    var sleepAt by mutableStateOf(0L)
        private set
    private var sleepJob: Job? = null

    /** SponsorBlock: the parts of this video people marked (empty while switched off or unknown) */
    var segments by mutableStateOf<List<SponsorBlock.Segment>>(emptyList())
        private set
    /** the part playing now that isn't skipped by itself, or the highlight near the start: the player offers a button */
    var skippable by mutableStateOf<SponsorBlock.Segment?>(null)
        private set
    /** the part just skipped by itself: the player says so for a few seconds, with Undo */
    var justSkipped by mutableStateOf<SponsorBlock.Segment?>(null)
        private set
    private val skipped = HashSet<String>()
    /** where the last check found the player: was the part played into, or jumped into */
    private var lastSponsorPos = -1L
    private var noticeJob: Job? = null

    /** the button: past the part, or to the highlight */
    fun skipSegment() {
        val s = skippable ?: return
        if (!seekSponsor(if (s.category == SponsorBlock.HIGHLIGHT) s.startMs else s.endMs)) return
        skipped += s.uuid
        skippable = null
    }

    /** back to where the skipped part began; it then plays through */
    fun undoSkip() {
        val s = justSkipped ?: return
        if (seekSponsor(s.startMs)) justSkipped = null
    }

    private fun seekSponsor(position: Long): Boolean {
        val state = player.state.value
        if (state.videoId != video?.id || state.durationMs <= 0 || position !in 0..state.durationMs) return false
        player.seekTo(position.coerceAtMost((state.durationMs - 250).coerceAtLeast(0)))
        return true
    }

    private fun sponsorCheck(st: PlayerState) {
        val set = store.settings.value
        if (st.durationMs <= 0 || st.buffering) return
        if (!set.sponsor || segments.isEmpty()) { skippable = null; return }
        val pos = st.positionMs
        // where parts overlap, one skipped by itself wins
        val hits = segments.filter { it.category != SponsorBlock.HIGHLIGHT && pos >= it.startMs && pos < it.endMs - 300 }
        val seg = hits.firstOrNull { it.category in set.sponsorCats && it.uuid !in skipped } ?: hits.firstOrNull()
        val before = lastSponsorPos
        lastSponsorPos = pos
        if (seg != null && seg.category in set.sponsorCats && seg.uuid !in skipped) {
            if (!st.playing) return
            // skipped by itself only when playing ran into it: a jump into the part (the seek bar, a time in the
            // description) means it is wanted, and the button offers the skip instead (#118)
            if (before !in (seg.startMs - 3000)..pos) {
                skipped += seg.uuid
                skippable = seg
                return
            }
            if (!seekSponsor(seg.endMs)) return
            skipped += seg.uuid
            skippable = null
            justSkipped = seg
            noticeJob?.cancel()
            noticeJob = app.scope.launch { delay(5000); justSkipped = null }
            return
        }
        // the highlight: offered in the first 20 seconds, while it is still ahead
        val hl = segments.firstOrNull { it.category == SponsorBlock.HIGHLIGHT && it.uuid !in skipped && pos < it.startMs - 2000 && pos < 20_000 }
        // a part jumped into (or played again after Undo) keeps its button
        skippable = seg?.takeIf { it.category !in set.sponsorCats || it.uuid in skipped } ?: hl
    }

    fun loopVideo(on: Boolean) { loop = on; player.setLoop(on) }

    /** pause after [minutes]; [END] at the end of this video; 0 turns the timer off */
    fun sleep(minutes: Int) {
        sleepJob?.cancel()
        sleepAt = when { minutes == 0 -> 0L; minutes < 0 -> END; else -> Sys.nowMs() + minutes * 60_000L }
        if (minutes > 0) sleepJob = app.scope.launch {
            delay(minutes * 60_000L)
            player.pause(); sleepAt = 0L
            app.toast(tr("Sleep timer: paused"))
        }
    }

    /** the video's chapters: YouTube's, or the ones written in its description */
    val chapters: List<Chapter>
        get() {
            val current = video ?: return emptyList()
            if (current.live) return emptyList()
            val source = stream?.takeIf { it.id == current.id }
            val length = (source?.lengthSec?.takeIf { it > 0 } ?: current.lengthSec) * 1000L
            return details?.chapters.orEmpty().ifEmpty { descriptionChapters }
                .ifEmpty { autoChapters.takeIf { it.first == current.id && store.settings.value.smart }?.second.orEmpty() }
                .takeUnless { chapters ->
                    chapters.any { it.startMs < 0 || (length > 0 && it.startMs >= length) } ||
                        chapters.zipWithNext().any { (a, b) -> a.startMs >= b.startMs }
                }.orEmpty()
        }
    private var descriptionChapters by mutableStateOf<List<Chapter>>(emptyList())

    /** the pictures the seek bar shows while dragging */
    val storyboard: Storyboard?
        get() = stream?.let { s ->
            if (boardCache.first != s.id) boardCache = s.id to Storyboard.parse(s.storyboard)
            boardCache.second
        }
    private var boardCache: Pair<String, Storyboard?> = "" to null

    private var job: Job? = null
    private var watchedMs = 0L          // the furthest point reached, for learning
    private var prefetched = false      // the next video was asked for ahead (Streams)
    private var learned = false
    private var endHandled = false
    private val player get() = app.player
    private val store get() = app.store

    init {
        app.scope.launch {
            store.settings.state.map { listOf(it.soundNorm, it.soundVideo, it.eqOn, it.eqGains, it.soundWidth, it.soundBalance, it.nightSound) }
                .distinctUntilChanged().drop(1).collect { soundChanged() }
        }
        // follow the player: save the resume point every few seconds, react to the end
        app.scope.launch {
            var lastSave = 0L
            player.state.collectLatest { s ->
                val v = video ?: return@collectLatest
                if (app.connect.following || s.videoId != v.id) return@collectLatest
                if (s.positionMs > watchedMs) watchedMs = s.positionMs
                if (!prefetched && s.durationMs > 0 && s.positionMs > s.durationMs - 20_000 && !store.settings.value.calm) {
                    prefetched = true
                    next?.let { n -> if (app.platform.online.value && (!app.platform.metered() || queue.isNotEmpty() || music)) Streams.prefetch(app.scope, n.id) }
                }
                sponsorCheck(s)
                if (abB > 0 && s.playing && s.positionMs >= abB) player.seekTo(abA.coerceAtLeast(0))
                val now = Sys.nowMs()
                countTime(v, s.playing, now)
                if (s.playing && now - lastSave > 5000) {
                    lastSave = now
                    store.savePosition(v.copy(lengthSec = v.lengthSec.takeIf { it > 0 } ?: (s.durationMs / 1000).toInt()), s.positionMs / 1000, s.durationMs / 1000)
                }
                if (s.ended && !endHandled) { endHandled = true; onEnded() }
            }
        }
    }

    fun open(v: Video, newQueue: List<Video> = emptyList(), startSec: Long? = null, title: String? = null, all: List<Video>? = null) {
        if (app.connect.open(v, newQueue.ifEmpty { if (ownQueue) queue else emptyList() }, startSec)) return
        val current = video
        if (!music && current != null && current.id != v.id) {
            previousVideos.addLast(PreviousVideo(current, ownQueue && queue.any { it.id == v.id }))
        }
        openInList(v, newQueue, startSec, title, all)
    }

    private fun openInList(v: Video, newQueue: List<Video>, startSec: Long?, title: String?, all: List<Video>?) {
        val before = round
        openVideo(v, newQueue, startSec, asSong = false)
        val replaced = round !== before
        // the whole list, played videos too, for the panel's count and place
        if (all != null && newQueue.isNotEmpty()) round = all
        // a named list that was started: its panel opens; going on in it keeps it, any other list or video drops it
        if (!title.isNullOrEmpty() && newQueue.isNotEmpty()) { listTitle = title; listPanel = true }
        else if (title != null || replaced || round.none { it.id == v.id } || round.size < 2) listTitle = ""
    }

    internal fun openShared(v: Video, upcoming: List<Video>, startSec: Long, autoplay: Boolean) {
        if (video?.id == v.id && stream != null) {
            queue = upcoming
            round = listOf(v) + upcoming
            app.player.local.seekTo(startSec * 1000)
            if (autoplay) app.player.local.play() else app.player.local.pause()
        } else {
            ownQueue = false
            openVideo(v, upcoming, startSec, asSong = false, autoplay = autoplay)
        }
    }

    private var coverOnlyVideo = false

    internal fun showRemote(v: Video, upcoming: List<Video>) {
        if (video?.id == v.id && coverOnlyVideo) {
            if (queue.map { it.id } != upcoming.map { it.id }) {
                queue = upcoming
                round = listOf(v) + upcoming
            }
            return
        }
        app.player.local.stop()
        ownQueue = false
        openVideo(v, upcoming, null, asSong = false, coverOnly = true)
    }

    private fun openVideo(v: Video, newQueue: List<Video>, startSec: Long?, asSong: Boolean, autoplay: Boolean = true, coverOnly: Boolean = false) {
        coverOnlyVideo = coverOnly
        if (upNextJob?.isActive == true && upNext?.id != v.id) cancelUpNext()
        upNext = null
        if (video?.id != v.id) removeIfWatched(video)
        finishCurrent()
        if (!asSong) { music = false; songs = emptyList(); songAt = 0; radio = false }
        withVideo = false
        abA = -1L; abB = -1L
        commentsAsked = false
        app.playerLocked = false
        countedStart = false
        video = v
        // a queue made by hand (#59) keeps going when another video is opened on the way, and as it plays;
        // a playlist's list replaces it
        val mine = ownQueue && !asSong && newQueue.all { n -> queue.any { it.id == n.id } }
        queue = (if (mine && newQueue.isEmpty()) queue else newQueue).filter { it.id != v.id }
        ownQueue = mine && queue.isNotEmpty()
        when {
            asSong -> { round = emptyList(); loopList = false }
            // going on through the same list keeps all of it; another list replaces it
            !mine && newQueue.isNotEmpty() -> if (!(round.any { it.id == v.id } && queue.all { q -> round.any { it.id == q.id } })) round = listOf(v) + queue
            mine -> if (round.none { it.id == v.id }) round = listOf(v) + queue else round = round + queue.filter { q -> round.none { it.id == q.id } }
            round.none { it.id == v.id } -> { round = emptyList(); loopList = false }
        }
        app.chaptersOpen = false
        descriptionChapters = emptyList()
        stream = null
        details = null
        error = null; errorAge = false
        loading = !coverOnly
        watchedMs = 0
        prefetched = false
        learned = false
        endHandled = false
        loop = false
        segments = emptyList(); skippable = null; justSkipped = null; skipped.clear(); lastSponsorPos = -1L
        job?.cancel()
        job = app.scope.launch {
            val online = app.platform.online.value
            launch {
                app.platform.online.first { it }
                if (!coverOnly && store.settings.value.sponsor) launch {
                    val s = SponsorBlock.segments(v.id, store.settings.value.sponsorCats)
                    if (video?.id == v.id) segments = s
                }
                try {
                    val d = Infos.get(app.scope, v.id)
                    if (video?.id == v.id) {
                        details = d
                        // a video opened from a link or a notification knows only its id; if it then won't play,
                        // this is where its title and channel come from
                        video?.let { cur ->
                            if (cur.title.isEmpty() || cur.author.isEmpty()) video = cur.copy(
                                title = cur.title.ifEmpty { d.title }, author = cur.author.ifEmpty { d.author },
                                channelId = cur.channelId.ifEmpty { d.channelId },
                            )
                        }
                        if (!coverOnly) Learn.rememberRelated(store, v.id, d.related.filterIsInstance<Video>())
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (_: Exception) {}
            }
            if (coverOnly) return@launch
            try {
                // a saved copy plays from the device, also without internet
                val s = app.offline.stream(v.id) ?: if (online) Streams.get(app.scope, v.id)
                    else throw IllegalStateException(tr("This video isn’t downloaded"))
                if (video?.id != v.id) return@launch
                // kids mode: only the picked channels, and nothing once today's time is used up
                val up = app.kidsTimeUp()
                if (up || !app.kidsAllow(s.channelId.ifEmpty { v.channelId })) {
                    error = tr(if (up) KIDS_TIME_UP else "This video isn't from a channel picked for kids mode.")
                    loading = false
                    return@launch
                }
                stream = s
                if (s.client != "VISIONOS") descriptionChapters = chaptersIn(s.description)
                // the player response knows the exact title, channel and length
                video = v.copy(
                    title = s.title.ifEmpty { v.title }, author = s.author.ifEmpty { v.author },
                    channelId = s.channelId.ifEmpty { v.channelId }, lengthSec = s.lengthSec.takeIf { it > 0 } ?: v.lengthSec,
                    views = if (s.views > 0) s.views else v.views, live = s.live,
                )
                // songs start from the top; a video where you left it
                start(s, startSec ?: if (asSong) null else store.position(v.id), autoplay && !app.connect.following)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: YtError) {
                errorAge = e.kind == YtError.Kind.AGE
                error = when (e.kind) {
                    YtError.Kind.LOGIN -> tr(BOT_CHECK)
                    YtError.Kind.AGE -> tr("This video has an age check, and YouTube only shows it to a signed-in account. You can watch it on YouTube.")
                    else -> e.message
                }
            } catch (e: Exception) {
                error = e.message ?: e.toString()
            } finally {
                if (kotlinx.coroutines.currentCoroutineContext().isActive) loading = false
            }
        }
    }

    /** the same video again from [posMs] on whichever player is in use now (casting started or stopped) */
    /** the codec this video plays with instead of the one in Settings (picked with a quality only it reaches) */
    var codecFor: Pair<String, String>? = null

    /** the codec family playing now: this video's own pick, else Settings' (empty: the device's choice) */
    fun codecNow(): String = codecFor?.takeIf { it.first == stream?.id }?.second ?: store.settings.value.codec

    /** plays this video with codec [c] at [height] (a quality the codec playing doesn't reach) */
    fun playWithCodec(c: String, height: Int) {
        val s = stream ?: return
        codecFor = s.id to c
        replay(player.state.value.positionMs)
        player.setHeight(height)
    }

    fun replay(posMs: Long, autoplay: Boolean = true) {
        val s = stream ?: return
        endHandled = false
        start(s, posMs / 1000, autoplay)
    }

    private fun start(s: Stream, startSec: Long?, autoplay: Boolean = true) {
        val set = store.settings.value
        val cap = if (app.platform.metered()) set.maxHeightMobileData else set.maxHeight
        val choice = captionChoice(s)
        player.load(
            s,
            PlayOptions(
                startMs = (startSec ?: 0) * 1000,
                maxHeight = if (cap <= 0) Int.MAX_VALUE else cap,
                autoplay = autoplay,
                speed = if (music) 1f else speedFor(video?.channelId ?: s.channelId),
                audioOnly = music && set.musicAudioOnly && !withVideo,
                codec = codecFor?.takeIf { it.first == s.id }?.second ?: set.codec,
                captions = choice?.first?.takeIf { set.captions || s.client == "offline" },
                captionLang = supportedLanguage(set.captionLang) ?: lang(),
                standbyCaption = choice?.first,
                standbyTranslate = choice?.second,
                volume = set.volume,
                title = s.title, artist = s.author,
                artwork = video?.thumbHigh ?: "",
            ),
        )
        player.setSound(soundFor(set, s, music))
    }

    /** the sound settings changed: the video playing now hears them at once */
    fun soundChanged() = player.setSound(soundFor(store.settings.value, stream, music))

    private fun lang() = supportedLanguage(store.settings.value.lang) ?: "en"

    /** the track in [want], else one that YouTube can translate into it */
    /** what the captions button shows: the track in your caption language, or YouTube's translation into it */
    fun captionChoice(s: Stream? = stream): Pair<Caption, String?>? {
        val want = supportedLanguage(store.settings.value.captionLang) ?: lang()
        val c = pickCaption(s?.captions ?: return null, want) ?: return null
        return c to want.takeIf { c.lang.substringBefore('-') != it && s.client != "offline" }
    }

    fun pickCaption(list: List<Caption>, want: String): Caption? =
        list.firstOrNull { it.lang.substringBefore('-') == want && !it.auto }
            ?: list.firstOrNull { it.lang.substringBefore('-') == want }
            ?: list.firstOrNull { !it.auto } ?: list.firstOrNull()

    fun retry() { video?.let { Streams.forget(it.id); open(it, queue) } }

    /** plays this and the next videos the [method] way ("" the usual order), from where this one is */
    fun playWith(method: String) {
        store.settings.update { it.copy(playMethod = method) }
        YouTube.force = method
        Streams.clear()
        val v = video ?: return
        open(v, queue, startSec = player.state.value.positionMs / 1000)
    }

    private fun onEnded() {
        val v = video ?: return
        learnNow()
        store.savePosition(v, v.lengthSec.toLong(), v.lengthSec.toLong())
        if (sleepAt == END) { sleepAt = 0L; app.toast(tr("Sleep timer: paused")); return }
        if (music) {
            app.scope.launch {
                delay(300)
                if (video?.id != v.id) return@launch
                when {
                    repeat == 2 -> { endHandled = false; player.seekTo(0); player.play() }
                    songAt + 1 < songs.size -> playSongAt(songAt + 1)
                    repeat == 1 && songs.isNotEmpty() -> playSongAt(0)
                }
            }
            return
        }
        if (app.store.settings.value.calm) return       // calm mode: nothing starts by itself
        if (!app.store.settings.value.autoplay && queue.isEmpty() && !(loopList && round.size > 1)) return
        val n = next ?: return
        // a playlist goes straight on; a suggestion is counted down first, so it can be stopped
        val wait = if (queue.isNotEmpty() || app.platform.tv) 800L else UP_NEXT_MS
        upNextJob?.cancel()
        upNextJob = app.scope.launch {
            if (wait > 800L) upNext = n
            Streams.prefetch(app.scope, n.id)
            delay(wait)
            upNext = null; upNextJob = null
            if (video?.id == v.id) goNext(n)
        }
    }

    private fun learnNow() {
        val v = video ?: return
        if (learned || app.store.settings.value.historyOff || app.store.settings.value.learnOff) return
        learned = true
        val len = (v.lengthSec.takeIf { it > 0 } ?: (player.state.value.durationMs / 1000).toInt()).toDouble()
        Learn.learn(
            store, v, stream?.keywords ?: emptyList(), watchedMs / 1000.0, len,
            liked = store.inList("likes", v.id), disliked = store.inList("dislikes", v.id),
        )
    }

    fun saveCurrentPosition() {
        val v = video ?: return
        val s = player.state.value
        if (s.videoId == v.id && s.positionMs > 0 && !s.buffering && s.error == null)
            store.savePosition(v, s.positionMs / 1000, s.durationMs / 1000)
    }

    /** "Remove downloads once watched": a video that played to its end leaves the device when the next one opens or playback stops */
    private fun removeIfWatched(v: Video?) {
        val s = store.settings.value
        if (v != null && endHandled && !music && s.removeWatched && v.id !in s.keepDownloads && app.offline.has(v.id)) app.offline.remove(v.id)
    }

    private fun finishCurrent() {
        saveCurrentPosition()
        if (watchedMs > 0) learnNow()
    }

    /** close the video entirely */
    fun close() {
        cancelUpNext()
        removeIfWatched(video)
        finishCurrent()
        job?.cancel()
        player.stop()
        app.chaptersOpen = false
        descriptionChapters = emptyList()
        video = null; stream = null; details = null; error = null; errorAge = false; queue = emptyList(); ownQueue = false
        previousVideos.clear()
        round = emptyList(); loopList = false
        segments = emptyList(); skippable = null; justSkipped = null
        music = false; songs = emptyList(); songAt = 0; radio = false; abA = -1L; abB = -1L
    }

    fun skipNext() {
        if (app.connect.control("next")) return
        if (music) { if (songAt + 1 < songs.size) playSongAt(songAt + 1) else if (repeat == 1 && songs.isNotEmpty()) playSongAt(0); return }
        val n = next ?: return
        goNext(n)
    }

    // ------------------------------------------------------------------ speed per channel
    /** the speed this channel's videos start at: the one you chose for it, else your usual speed */
    fun speedFor(channelId: String): Float {
        val set = store.settings.value
        return set.channelSpeed[channelId] ?: set.speed
    }

    /** the speed picked in the player: kept for this channel (or for everything, by Settings) */
    fun setSpeed(x: Float) {
        player.setSpeed(x)
        if (music) return
        val cid = video?.channelId.orEmpty()
        store.settings.update { set ->
            if (set.speedPerChannel && cid.isNotEmpty()) {
                set.copy(channelSpeed = if (x == set.speed) set.channelSpeed - cid else set.channelSpeed + (cid to x))
            } else set.copy(speed = x)
        }
    }

    // ------------------------------------------------------------------ A-B repeat
    /** first press: A here; second: B here, and the part repeats; third: off */
    fun abStep() {
        if (!store.settings.value.enableABRepeat) return
        val pos = player.state.value.positionMs
        when {
            abB > 0 -> { abA = -1L; abB = -1L; app.toast(tr("A-B repeat off")) }
            abA >= 0 && pos > abA + 500 -> { abB = pos; app.toast(tr("Repeating {a} to {b}").replace("{a}", durationMs(abA)).replace("{b}", durationMs(abB))) }
            else -> { abA = pos; app.toast(tr("A set at {t}. Choose A-B repeat again where it should end.").replace("{t}", durationMs(pos))) }
        }
    }

    fun abOff() { abA = -1L; abB = -1L }

    // ------------------------------------------------------------------ music
    /** plays [list] from [at] as music; [radio]: when it runs low, songs like the last one are added */
    fun playSongs(list: List<Song>, at: Int = 0, radio: Boolean = false, shuffled: Boolean = false) {
        if (list.isEmpty()) return
        previousVideos.clear()
        var l = list
        var i = at.coerceIn(0, list.size - 1)
        if (shuffled) { val first = l[i]; l = listOf(first) + (l - first).shuffled(); i = 0 }
        music = true; songs = l; songAt = i; this.radio = radio; shuffle = shuffled
        playSongAt(i)
        // a single song: its radio follows it
        if (radio && l.size < 3) moreRadio()
    }

    /** one song, then songs like it */
    fun playRadio(s: Song) = playSongs(listOf(s), 0, radio = true)

    fun playSongAt(i: Int) {
        val s = songs.getOrNull(i) ?: return
        songAt = i
        music = true
        store.rememberSong(s.meta())
        openVideo(s.video(), emptyList(), null, asSong = true)
        if (radio && songs.size - i <= 3) moreRadio()
    }

    fun previous() {
        if (app.connect.control("previous")) return
        if (music) {
            // A song more than a few seconds in starts over, otherwise play the one before it.
            if (player.state.value.positionMs > 4000 || songAt == 0) player.seekTo(0) else playSongAt(songAt - 1)
            return
        }
        val current = video ?: return
        val entry = previousVideos.removeLastOrNull()
        if (entry == null) {
            cancelUpNext()
            player.seekTo(0)
            return
        }
        cancelUpNext()
        val previous = entry.video
        val keepOwnQueue = ownQueue || entry.advancedManualQueue
        val sameList = round.any { it.id == previous.id } && round.any { it.id == current.id }
        val remaining = when {
            sameList || entry.advancedManualQueue -> listOf(current) + queue.filterNot { it.id == current.id }
            keepOwnQueue -> queue
            else -> emptyList()
        }
        openInList(previous, remaining, startSec = null, title = null, all = null)
        if (keepOwnQueue) ownQueue = queue.isNotEmpty()
        if (app.current is Screen.Watch) app.stack[app.stack.lastIndex] = Screen.Watch(previous.id)
    }

    fun toggleShuffle() {
        if (!music) return
        shuffle = !shuffle
        if (shuffle) {
            val head = songs.take(songAt + 1)
            songs = head + songs.drop(songAt + 1).shuffled()
        }
    }

    /** the queue's songs after this one, to reorder or remove (the Up next list) */
    fun removeSong(i: Int) {
        if (i == songAt || i !in songs.indices) return
        songs = songs.toMutableList().also { it.removeAt(i) }
        if (i < songAt) songAt--
    }

    /** "Play next" on a song: right after the one playing */
    fun playNext(s: Song) {
        if (!music || songs.isEmpty()) { playSongs(listOf(s)); return }
        val rest = songs.filterIndexed { j, x -> j <= songAt || x.id != s.id }
        songs = rest.take(songAt + 1) + s + rest.drop(songAt + 1)
    }

    /** the queue was made by hand with Play next / Add to queue (#59): it stays until it has played or playback stops */
    var ownQueue by mutableStateOf(false)

    /** a video's ⋮ menu: right after the one playing (nothing playing: it plays now) */
    fun queueNext(v: Video) {
        if (music) return
        // the rest of the list this video was opened from is not a queue you made: yours starts here (#66)
        val mine = if (ownQueue) queue else emptyList()
        if (mine.isEmpty()) listPanel = false
        queue = listOf(v) + mine.filter { it.id != v.id }
        ownQueue = true
        listTitle = ""
    }

    fun queueAdd(v: Video) {
        if (music) return
        val mine = if (ownQueue) queue else emptyList()
        if (mine.isEmpty()) listPanel = false
        queue = if (mine.any { it.id == v.id }) mine else mine + v
        ownQueue = true
        listTitle = ""
    }

    /** the queue reordered by hand (#85): dragged by its handle, or Move up / Move down */
    fun moveInQueue(v: Video, to: Int) {
        val rest = queue.filter { it.id != v.id }
        if (rest.size == queue.size) return
        queue = rest.take(to.coerceIn(0, rest.size)) + v + rest.drop(to.coerceIn(0, rest.size))
        ownQueue = true
    }

    fun unqueue(v: Video) {
        queue = queue.filter { it.id != v.id }
        if (queue.isEmpty()) ownQueue = false
    }

    fun addToQueue(s: Song) {
        if (!music || songs.isEmpty()) { playSongs(listOf(s)); return }
        if (songs.drop(songAt + 1).none { it.id == s.id }) songs = songs + s
    }

    private var radioJob: Job? = null
    private fun moreRadio() {
        if (radioJob?.isActive == true) return
        val seed = songs.lastOrNull() ?: return
        radioJob = app.scope.launch {
            val more = runCatching { Music.radio(seed.id) }.getOrDefault(emptyList())
            val have = songs.map { it.id }.toHashSet()
            val add = more.filter { it.id !in have }
            if (add.isNotEmpty() && music) songs = songs + add
        }
    }

    /** music: the same song with its picture ("Watch video"), from where it is */
    fun showVideo() {
        if (!music || withVideo) return
        withVideo = true
        replay(player.state.value.positionMs)
    }

    /** music: back to the song alone after [showVideo], from where it is (the sound only when that is set) */
    fun hideVideo() {
        if (!music || !withVideo) return
        withVideo = false
        replay(player.state.value.positionMs, autoplay = player.state.value.playing)
    }

    // ------------------------------------------------------------------ watch time
    private var countedStart = false
    private var lastTick = 0L
    private var pending = 0L
    /** time played without a pause longer than 5 minutes, for the break reminder */
    private var streakMs = 0L
    private var lastPlaying = 0L

    private fun countTime(v: Video, playing: Boolean, now: Long) {
        if (!playing) { lastTick = 0L; return }
        if (!countedStart) { countedStart = true; store.addWatch(v, 0, music, started = true) }
        if (lastPlaying > 0 && now - lastPlaying > 5 * 60_000L) streakMs = 0
        lastPlaying = now
        val step = if (lastTick == 0L) 0L else (now - lastTick).coerceIn(0, 3000)
        lastTick = now
        pending += step
        streakMs += step
        if (pending >= 30_000) { store.addWatch(v, pending / 1000, music); pending %= 1000; checkReminders() }
    }

    /** the reminders of Settings → Wellbeing: a break after so long in a row, a daily amount */
    private fun checkReminders() {
        val set = store.settings.value
        if (app.kidsTimeUp()) { player.pause(); app.reminder = tr(KIDS_TIME_UP); return }
        if (set.breakMinutes > 0 && streakMs >= set.breakMinutes * 60_000L) {
            streakMs = 0
            if (!music) player.pause()
            app.reminder = tr("You've been watching for {n} minutes. Time for a short break?").replace("{n}", "${set.breakMinutes}")
        }
        if (set.dailyMinutes > 0) {
            val today = Sys.today()
            val st = store.stats.value
            val d = st.days[today]
            if (st.remindedOn != today && d != null && (d.video + d.music) >= set.dailyMinutes * 60L) {
                store.stats.update { it.copy(remindedOn = today) }
                app.reminder = tr("You've reached today's {n} minutes.").replace("{n}", "${set.dailyMinutes}")
            }
        }
    }
}

fun Song.meta() = SongMeta(id, title, artist, artistId, album, albumId, lengthSec, art)
fun SongMeta.song() = Song(id, title, artist, artistId, album, albumId, len, art)

/** how long a suggested next video is counted down on the player before it starts */
const val UP_NEXT_MS = 5000L
