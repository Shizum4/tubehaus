package app.tubehaus.engine

import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

data class SearchOptions(
    val type: Int = 0,
    val date: Int = 0,
    val duration: Int = 0,
    val sort: Int = 0,
    val live: Boolean = false,
) {
    val count: Int get() = listOf(date != 0, duration != 0, sort != 0, live).count { it }

    @OptIn(ExperimentalEncodingApi::class)
    fun params(): String? {
        val f = ArrayList<Byte>()
        fun field(n: Int, v: Int) { if (v != 0) { f += (n shl 3).toByte(); f += v.toByte() } }
        field(1, date); field(2, type); field(3, duration); field(8, if (live) 1 else 0)
        val out = ArrayList<Byte>()
        if (sort != 0) { out += 0x08.toByte(); out += sort.toByte() }
        if (f.isNotEmpty()) { out += 0x12.toByte(); out += f.size.toByte(); out.addAll(f) }
        return if (out.isEmpty()) null else Base64.encode(out.toByteArray())
    }
}
