package app.tubehaus.data

import app.tubehaus.engine.Sys
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.coroutines.coroutineContext

internal class PeerLibrarySync(private val store: Store, scope: CoroutineScope) {
    val status = MutableStateFlow("")
    private val mutex = Mutex()
    private val random = SecureRandom()
    private val discovery = NearbyDiscovery(PORT, "hikari-library-v1")

    init {
        scope.launch(Sys.IO) {
            store.settings.state.map { it.takeIf { settings -> settings.server.isEmpty() }?.peerCode.orEmpty() }
                .distinctUntilChanged().collectLatest { code ->
                    val key = decodeCode(code) ?: return@collectLatest
                    while (isActive) {
                        try {
                            listen(code, key)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            status.value = "Could not listen for nearby devices"
                            delay(2_000)
                        }
                    }
                }
        }
        scope.launch(Sys.IO) {
            store.settings.state.map { it.takeIf { settings -> settings.server.isEmpty() }?.peerCode.orEmpty() }
                .distinctUntilChanged().collectLatest { code ->
                    val key = decodeCode(code) ?: return@collectLatest
                    try {
                        discovery.answer(key)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                    }
                }
        }
        scope.launch(Sys.IO) {
            while (isActive) {
                val settings = store.settings.value
                val key = decodeCode(settings.peerCode)
                if (settings.server.isEmpty() && key != null) {
                    val person = store.people.value.current
                    val configured = settings.peerAddresses.split(',').map(String::trim).filter(String::isNotEmpty)
                    val hosts = configured + runCatching { discovery.find(key) }.getOrDefault(emptySet())
                    for (host in hosts.distinct().take(16)) {
                        try {
                            Socket().use { socket ->
                                socket.connect(InetSocketAddress(host, PORT), 1_500)
                                socket.soTimeout = 5_000
                                val challenge = ByteArray(32)
                                DataInputStream(socket.getInputStream()).readFully(challenge)
                                val outgoing = snapshot(settings.peerCode, person) ?: return@use
                                send(socket, key, challenge, 1, outgoing)
                                exchange(settings.peerCode, person, receive(socket, key, challenge, 2))
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            if (status.value.isEmpty()) status.value = "Waiting for a paired device"
                        }
                    }
                }
                delay(5_000)
            }
        }
    }

    fun createCode(): String = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32).also(random::nextBytes))

    private fun decodeCode(code: String): ByteArray? = runCatching {
        Base64.getUrlDecoder().decode(code).takeIf { it.size == 32 }
    }.getOrNull()

    fun configure(code: String, addresses: String): Boolean {
        if (code.isNotBlank() && decodeCode(code.trim()) == null) return false
        store.settings.update { it.copy(peerCode = code.trim(), peerAddresses = addresses.trim()) }
        status.value = ""
        return true
    }

    private suspend fun listen(code: String, key: ByteArray) {
        ServerSocket().use { server ->
            server.reuseAddress = true
            server.bind(InetSocketAddress(PORT))
            server.soTimeout = 1_000
            while (coroutineContext.isActive && store.settings.value.peerCode == code && store.settings.value.server.isEmpty()) {
                val connection = try {
                    server.accept()
                } catch (_: SocketTimeoutException) {
                    continue
                }
                try {
                    connection.use { socket ->
                        val person = store.people.value.current
                        socket.soTimeout = 2_000
                        val challenge = ByteArray(32).also(random::nextBytes)
                        DataOutputStream(socket.getOutputStream()).write(challenge)
                        val incoming = receive(socket, key, challenge, 1)
                        val merged = exchange(code, person, incoming) ?: return@use
                        send(socket, key, challenge, 2, merged)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                }
            }
        }
    }

    private suspend fun snapshot(code: String, person: String): PeerLibrary? = mutex.withLock {
        if (!active(code, person)) return@withLock null
        val captured = store.peerLibrary.value.capture(store.lib.value)
        if (captured != store.peerLibrary.value) {
            store.peerLibrary.update { captured }
            store.peerLibrary.flushNow()
        }
        captured
    }

    private suspend fun exchange(code: String, person: String, incoming: PeerLibrary): PeerLibrary? = mutex.withLock {
        if (!active(code, person)) return@withLock null
        val history = store.peerLibrary.value
        var result: PeerLibrary? = null
        store.lib.update { current ->
            if (!active(code, person)) {
                result = null
                current
            } else {
                val local = history.capture(current)
                val merged = local.merge(incoming)
                result = merged
                if (merged == local) current else merged.toLibrary(current)
            }
        }
        if (!active(code, person)) return@withLock null
        val merged = result ?: return@withLock null
        if (merged != history) {
            store.lib.flushNow()
            store.peerLibrary.update { merged }
            store.peerLibrary.flushNow()
        }
        status.value = "Synced with a paired device"
        merged
    }

    private fun active(code: String, person: String): Boolean =
        store.people.value.current == person && store.settings.value.let { it.server.isEmpty() && it.peerCode == code }

    private fun send(socket: Socket, key: ByteArray, challenge: ByteArray, direction: Byte, library: PeerLibrary) {
        val plaintext = storeJson.encodeToString(library).encodeToByteArray()
        require(plaintext.size <= MAX_BYTES)
        val nonce = ByteArray(12).also(random::nextBytes)
        val sealed = cipher(Cipher.ENCRYPT_MODE, key, challenge, direction, nonce).doFinal(plaintext)
        DataOutputStream(socket.getOutputStream()).apply {
            writeInt(sealed.size)
            write(nonce)
            write(sealed)
            flush()
        }
    }

    private fun receive(socket: Socket, key: ByteArray, challenge: ByteArray, direction: Byte): PeerLibrary {
        val input = DataInputStream(socket.getInputStream())
        val size = input.readInt()
        require(size in 16..MAX_BYTES + 16)
        val nonce = ByteArray(12).also(input::readFully)
        val sealed = ByteArray(size).also(input::readFully)
        val plaintext = cipher(Cipher.DECRYPT_MODE, key, challenge, direction, nonce).doFinal(sealed)
        return storeJson.decodeFromString(plaintext.decodeToString(throwOnInvalidSequence = true))
    }

    private fun cipher(mode: Int, key: ByteArray, challenge: ByteArray, direction: Byte, nonce: ByteArray): Cipher =
        Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
            updateAAD("hikari-library-v1".encodeToByteArray())
            updateAAD(challenge)
            updateAAD(byteArrayOf(direction))
        }

    companion object {
        const val PORT = 18796
        private const val MAX_BYTES = 8 * 1024 * 1024
    }
}
