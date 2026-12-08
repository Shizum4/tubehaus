package app.tubehaus.rec

import androidx.compose.runtime.mutableStateMapOf
import app.tubehaus.engine.Sys
import app.tubehaus.engine.Video
import app.tubehaus.engine.YouTube
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

object Lengths {
    val known = mutableStateMapOf<String, Int>()
    private val asked = Sys.concurrentMap<String, Boolean>()
    private val gate = Semaphore(3)
    private val scope = CoroutineScope(SupervisorJob() + Sys.IO)

    fun of(v: Video): Int = v.lengthSec.takeIf { it > 0 } ?: known[v.id] ?: 0

    fun want(v: Video) {
        if (v.lengthSec > 0 || v.live || v.short || v.channelId.isEmpty() || v.id in known) return
        if (asked.put(v.channelId, true) != null) return
        scope.launch {
            gate.withPermit {
                val found = runCatching { YouTube.channel(v.channelId, YouTube.Tab.VIDEOS) }.getOrNull()
                    ?.items?.items?.filterIsInstance<Video>()?.filter { it.lengthSec > 0 }?.associate { it.id to it.lengthSec }
                if (!found.isNullOrEmpty()) known.putAll(found)
            }
        }
    }
}
