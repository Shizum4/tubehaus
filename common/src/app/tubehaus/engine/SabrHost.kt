package app.tubehaus.engine

interface SabrHost {
    suspend fun prepare(id: String, hl: String, gl: String): String?
    suspend fun caption(id: String, url: String): String?
    fun start(run: Int, id: String, index: Int, startMs: Long)
    fun allow(run: Int, upTo: Long)
    fun stop(run: Int)
    val live: Boolean get() = false
    fun startLive(runV: Int, runA: Int, id: String, index: Int) {}
    suspend fun warm() {}
}
