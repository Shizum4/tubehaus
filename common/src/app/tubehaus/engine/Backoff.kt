package app.tubehaus.engine

import kotlinx.coroutines.delay
import kotlin.concurrent.Volatile
import kotlin.random.Random

object Backoff {
    @Volatile private var coolUntil = 0L
    private const val RETRIES = 2
    private const val MAX_HOLD_MS = 6000L

    fun busy(code: Int) = code == 429 || code == 503

    suspend fun cool() {
        val w = coolUntil - Sys.nowMs()
        if (w > 0) delay(minOf(w, MAX_HOLD_MS))
    }

    private suspend fun pause(attempt: Int) {
        val base = if (attempt == 0) 1000L else 3000L
        val p = base + Random.nextLong(base)
        coolUntil = maxOf(coolUntil, Sys.nowMs() + p)
        delay(p)
    }

    suspend fun <T> retry(block: suspend () -> T): T {
        var attempt = 0
        while (true) {
            cool()
            try {
                return block()
            } catch (e: HttpError) {
                if (!busy(e.code) || attempt == RETRIES) throw e
                pause(attempt++)
            }
        }
    }

    suspend fun <T> retryStatus(block: suspend () -> Pair<Int, T>): Pair<Int, T> {
        var attempt = 0
        while (true) {
            cool()
            val r = block()
            if (!busy(r.first) || attempt == RETRIES) return r
            pause(attempt++)
        }
    }
}
