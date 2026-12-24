package io.github.seewoassistant.auraunlock.net

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.SocketTimeoutException
import java.util.Collections

data class DiscoveredBridge(
    val host: String,
    val port: Int,
    val name: String,
    val version: String,
)

/**
 * 与 Windows 桥的 UDP 发现协议：
 *   手机广播 AURA_DISCOVER_V1 -> 桥回复 JSON。
 * 不包含令牌，仅用于填写 IP/端口。
 */
object BridgeDiscovery {
    const val DISCOVERY_PORT = 18924
    private const val MAGIC = "AURA_DISCOVER_V1"

    suspend fun discover(timeoutMs: Long = 1_800): List<DiscoveredBridge> =
        withContext(Dispatchers.IO) {
            val found = LinkedHashMap<String, DiscoveredBridge>()
            val socket = DatagramSocket()
            socket.broadcast = true
            socket.soTimeout = 250

            try {
                val payload = MAGIC.toByteArray(Charsets.UTF_8)
                val targets = LinkedHashSet<InetAddress>()

                runCatching {
                    targets.add(InetAddress.getByName("255.255.255.255"))
                }

                runCatching {
                    for (nif in Collections.list(NetworkInterface.getNetworkInterfaces())) {
                        if (!nif.isUp || nif.isLoopback) continue
                        for (address in nif.interfaceAddresses) {
                            address.broadcast?.let { targets.add(it) }
                        }
                    }
                }

                for (target in targets) {
                    runCatching {
                        socket.send(DatagramPacket(payload, payload.size, target, DISCOVERY_PORT))
                    }
                }

                val deadline = System.currentTimeMillis() + timeoutMs
                val buffer = ByteArray(2048)

                while (System.currentTimeMillis() < deadline) {
                    try {
                        val packet = DatagramPacket(buffer, buffer.size)
                        socket.receive(packet)
                        val text = String(packet.data, 0, packet.length, Charsets.UTF_8)
                        val json = runCatching { JSONObject(text) }.getOrNull() ?: continue
                        if (json.optString("service") != "seewo-aura-bridge") continue

                        val host = packet.address?.hostAddress ?: continue
                        val port = json.optInt("port", 18923)
                        if (port !in 1..65535) continue
                        val name = json.optString("name").ifBlank { host }
                        found[host] = DiscoveredBridge(
                            host = host,
                            port = port,
                            name = name,
                            version = json.optString("version"),
                        )
                    } catch (_: SocketTimeoutException) {
                        // 继续等到 deadline
                    }
                }
            } finally {
                runCatching { socket.close() }
            }

            found.values.sortedBy { it.name.lowercase() }
        }
}
