package tv.nasarcade

import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/** Local-network-only controller bridge. No cloud relay, browser, or media streaming. */
class LocalControllerServer(
    private val onButton: (port: Int, button: Int, down: Boolean) -> Unit
) : AutoCloseable {
    private val alive = AtomicBoolean(false)
    private val clients = ConcurrentHashMap<Int, Thread>()
    private val sockets = ConcurrentHashMap<Int, java.net.Socket>()
    private var server: ServerSocket? = null
    val pin: String = (100000 + SecureRandom().nextInt(900000)).toString()
    val port: Int get() = server?.localPort ?: DEFAULT_PORT
    val address: String get() = localIpv4Address()

    fun start() {
        if (!alive.compareAndSet(false, true)) return
        try {
            server = ServerSocket(DEFAULT_PORT)
            Thread({
                while (alive.get()) {
                    try {
                        val socket = server?.accept() ?: break
                        socket.tcpNoDelay = true
                        Thread({ handle(socket) }, "NAS-Controller-Client").start()
                    } catch (_: Exception) {
                        if (alive.get()) continue else break
                    }
                }
            }, "NAS-Controller-Server").start()
        } catch (e: Exception) {
            alive.set(false)
            throw e
        }
    }

    private fun handle(socket: java.net.Socket) {
        var assigned = -1
        try {
            socket.use { client ->
                client.soTimeout = 10000
                val reader = BufferedReader(InputStreamReader(client.getInputStream(), Charsets.UTF_8))
                val first = reader.readLine() ?: return
                if (first != "PIN $pin") {
                    client.getOutputStream().write("DENIED\n".toByteArray())
                    return
                }
                assigned = synchronized(clients) {
                    (1..3).firstOrNull { !clients.containsKey(it) }?.also {
                        clients[it] = Thread.currentThread()
                        sockets[it] = client
                    } ?: -1
                }
                if (assigned < 0) {
                    client.getOutputStream().write("FULL\n".toByteArray())
                    return
                }
                client.soTimeout = 0
                client.getOutputStream().write("OK $assigned\n".toByteArray())
                while (alive.get()) {
                    val line = reader.readLine() ?: break
                    val parts = line.split(' ')
                    if (parts.size != 3 || parts[0] != "B") continue
                    val button = parts[1].toIntOrNull() ?: continue
                    val down = when (parts[2]) { "1" -> true; "0" -> false; else -> continue }
                    if (button in 0..RETRO_BUTTON_MAX) onButton(assigned, button, down)
                }
            }
        } catch (_: Exception) {
        } finally {
            if (assigned > 0) {
                clients.remove(assigned)
                sockets.remove(assigned)
                for (button in 0..RETRO_BUTTON_MAX) onButton(assigned, button, false)
            }
        }
    }

    override fun close() {
        alive.set(false)
        try { server?.close() } catch (_: Exception) { }
        sockets.values.forEach { try { it.close() } catch (_: Exception) { } }
        sockets.clear()
        clients.clear()
    }

    companion object {
        const val DEFAULT_PORT = 45821
        const val RETRO_BUTTON_MAX = 15
        fun localIpv4Address(): String = try {
            NetworkInterface.getNetworkInterfaces().toList()
                .filter { it.isUp && !it.isLoopback }
                .flatMap { it.inetAddresses.toList() }
                .filterIsInstance<Inet4Address>()
                .firstOrNull { !it.isLoopbackAddress }?.hostAddress ?: "Find TV IP in network settings"
        } catch (_: Exception) { "Find TV IP in network settings" }
    }
}
