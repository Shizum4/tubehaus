package app.tubehaus.android

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

/** The default route can remain connected after it loses upstream internet access. */
internal class InternetStatus(context: Context) {
    private val manager = context.getSystemService(ConnectivityManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private val foreground = MutableStateFlow(false)
    private data class Link(val network: Network?, val validated: Boolean)

    private fun NetworkCapabilities?.validated() =
        this?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true

    private fun currentLink(): Link {
        val active = manager.activeNetwork
        return Link(active, manager.getNetworkCapabilities(active).validated())
    }

    private val link = MutableStateFlow(currentLink())
    private val reachable = MutableStateFlow(link.value.validated)
    val online = reachable.asStateFlow()
    private val client = OkHttpClient.Builder()
        .callTimeout(2, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .build()
    private val checks = listOf(
        "https://connectivitycheck.gstatic.com/generate_204",
        "https://cp.cloudflare.com/generate_204",
    ).map { Request.Builder().url(it).header("Connection", "close").build() }

    init {
        manager.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(available: Network) {
                main.post {
                    if (link.value.network != available) link.value = Link(available, false)
                }
            }

            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                val validated = capabilities.validated()
                main.post {
                    if (link.value.network == network) link.value = Link(network, validated)
                }
            }

            override fun onLost(lost: Network) {
                main.post {
                    if (link.value.network == lost) {
                        link.value = Link(null, false)
                        reachable.value = false
                    }
                }
            }
        })
        CoroutineScope(SupervisorJob() + Dispatchers.Main).launch {
            combine(link, foreground) { active, shown -> active to shown }.collectLatest { (active, shown) ->
                if (active.network == null) {
                    reachable.value = false
                    return@collectLatest
                }
                do {
                    reachable.value = withContext(Dispatchers.IO) { checks.any(::responds) }
                    if (shown) delay(if (reachable.value) 10_000L else 3_000L)
                } while (shown)
            }
        }
    }

    fun foreground(shown: Boolean) {
        if (shown) link.value = currentLink()
        foreground.value = shown
    }

    private fun responds(request: Request): Boolean = try {
        client.newCall(request).execute().use { it.code == 204 }
    } catch (_: IOException) {
        false
    }
}
