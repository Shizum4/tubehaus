package app.tubehaus.engine

import coil3.ComponentRegistry
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

object Sys {
    fun nowMs(): Long = System.currentTimeMillis()

    val IO: CoroutineDispatcher = Dispatchers.IO

    fun isoSeconds(s: String): Long? = runCatching { java.time.OffsetDateTime.parse(s).toEpochSecond() }.getOrNull()

    fun today(): String = java.time.LocalDate.now().toString()
    fun hour(): Int = java.time.LocalTime.now().hour

    fun shortTime(ms: Long): String = java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(java.util.Date(ms))

    fun countryName(code: String, lang: String): String = Locale("", code).getDisplayCountry(Locale(lang)).ifEmpty { code }

    fun languageName(code: String, lang: String): String =
        Locale.forLanguageTag(code).getDisplayName(Locale(lang)).ifEmpty { code }

    fun deviceLanguage(): String = Locale.getDefault().language
    fun deviceRegion(): String = Locale.getDefault().country

    fun <K : Any, V : Any> concurrentMap(): MutableMap<K, V> = ConcurrentHashMap()

    fun osName(): String = System.getProperty("os.name") ?: ""
    fun osArch(): String = System.getProperty("os.arch") ?: ""

    fun imageNetwork(b: ComponentRegistry.Builder) {
        b.add(OkHttpNetworkFetcherFactory(callFactory = { Net.client }))
    }
}

class SysLock {
    fun <T> run(block: () -> T): T = synchronized(this) { block() }
}
