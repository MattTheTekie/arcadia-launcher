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
    private val onButton: (port: Int, button: Int, down: Boolean) -> Unit,
    private val onAnalog: (port: Int, stick: Int, axis: Int, value: Int) -> Unit = { _, _, _, _ -> },
    private val onPointer: (port: Int, x: Int, y: Int, pressed: Boolean) -> Unit = { _, _, _, _ -> }
) : AutoCloseable {
    private val alive = AtomicBoolean(false)
    private val clients = ConcurrentHashMap<Int, Thread>()
    private val sockets = ConcurrentHashMap<Int, java.net.Socket>()
    private val failedPins = ConcurrentHashMap<String, Pair<Int, Long>>()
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
                        socket.keepAlive = true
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
                val hello = first.split(' ')
                val requestedPort = if (hello.size == 4 && hello[0] == "PIN" && hello[2] == "PORT")
                    hello[3].toIntOrNull()?.takeIf { it in 1..3 } else null
                val suppliedPin = if (hello.size == 4) "${hello[0]} ${hello[1]}" else first
                val peer = client.inetAddress.hostAddress ?: "unknown"
                val now = System.currentTimeMillis()
                val previous = failedPins[peer]
                val attempts = if (previous == null || now - previous.second > 60_000L) 0 else previous.first
                if (attempts >= 6) {
                    client.getOutputStream().write("RATE_LIMITED\n".toByteArray())
                    return
                }
                if (suppliedPin != "PIN $pin" || (hello.size == 4 && requestedPort == null)) {
                    failedPins[peer] = (attempts + 1) to now
                    client.getOutputStream().write("DENIED\n".toByteArray())
                    return
                }
                failedPins.remove(peer)
                assigned = synchronized(clients) {
                    val slot = requestedPort?.takeIf { !clients.containsKey(it) }
                        ?: if (requestedPort == null) (1..3).firstOrNull { !clients.containsKey(it) } else null
                    slot?.also {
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
                    when {
                        parts.size == 3 && parts[0] == "B" -> {
                            val button = parts[1].toIntOrNull() ?: continue
                            val down = when (parts[2]) { "1" -> true; "0" -> false; else -> continue }
                            if (button in 0..RETRO_BUTTON_MAX) runCatching { onButton(assigned, button, down) }
                        }
                        parts.size == 4 && parts[0] == "A" -> {
                            val stick = parts[1].toIntOrNull() ?: continue
                            val axis = parts[2].toIntOrNull() ?: continue
                            val value = parts[3].toIntOrNull() ?: continue
                            if (stick in 0..1 && axis in 0..1)
                                runCatching { onAnalog(assigned, stick, axis, value.coerceIn(-32767, 32767)) }
                        }
                        parts.size == 4 && parts[0] == "P" -> {
                            val x = parts[1].toIntOrNull() ?: continue
                            val y = parts[2].toIntOrNull() ?: continue
                            val pressed = when (parts[3]) { "1" -> true; "0" -> false; else -> continue }
                            runCatching { onPointer(assigned, x.coerceIn(-32768, 32767), y.coerceIn(-32768, 32767), pressed) }
                        }
                    }
                }
            }
        } catch (_: Exception) {
        } finally {
            if (assigned > 0) synchronized(clients) {
                // Release the port before another client can reserve it, so an
                // old disconnect cannot clear a newly connected player's keys.
                if (clients[assigned] === Thread.currentThread()) {
                    clients.remove(assigned)
                    sockets.remove(assigned)
                    for (button in 0..RETRO_BUTTON_MAX) runCatching { onButton(assigned, button, false) }
                    for (stick in 0..1) for (axis in 0..1) runCatching { onAnalog(assigned, stick, axis, 0) }
                    runCatching { onPointer(assigned, 0, 0, false) }
                }
            }
        }
    }

    override fun close() {
        alive.set(false)
        try { server?.close() } catch (_: Exception) { }
        synchronized(clients) {
            sockets.values.forEach { try { it.close() } catch (_: Exception) { } }
            val activePorts = clients.keys.toList()
            sockets.clear()
            clients.clear()
            activePorts.forEach { port ->
                for (button in 0..RETRO_BUTTON_MAX) runCatching { onButton(port, button, false) }
                for (stick in 0..1) for (axis in 0..1) runCatching { onAnalog(port, stick, axis, 0) }
                runCatching { onPointer(port, 0, 0, false) }
            }
        }
    }

    companion object {
        const val DEFAULT_PORT = 45821
        const val RETRO_BUTTON_MAX = 15
        fun localIpv4Address(): String = try {
            NetworkInterface.getNetworkInterfaces().toList()
                .filter { it.isUp && !it.isLoopback }
                .filterNot { it.name.lowercase().let { name ->
                    name.startsWith("tun") || name.startsWith("ppp") || name.startsWith("rmnet") ||
                        name.startsWith("docker") || name.startsWith("veth") || name.startsWith("wg") ||
                        name.startsWith("tailscale")
                } }
                .flatMap { network ->
                    network.inetAddresses.toList().filterIsInstance<Inet4Address>()
                        .filter { !it.isLoopbackAddress }
                        .map { address -> network.name to address }
                }
                .sortedBy { (interfaceName, address) ->
                    val value = address.hostAddress ?: ""
                    when {
                        interfaceName.startsWith("wlan", ignoreCase = true) ||
                            interfaceName.startsWith("eth", ignoreCase = true) ||
                            interfaceName.startsWith("en", ignoreCase = true) -> 0
                        value.startsWith("192.168.") || value.startsWith("10.") -> 1
                        value.startsWith("172.") && (value.split(".").getOrNull(1)?.toIntOrNull()?.let { it in 16..31 } == true) -> 2
                        else -> 3
                    }
                }
                .firstOrNull()?.second?.hostAddress ?: "Find TV IP in network settings"
        } catch (_: Exception) { "Find TV IP in network settings" }
    }
}
