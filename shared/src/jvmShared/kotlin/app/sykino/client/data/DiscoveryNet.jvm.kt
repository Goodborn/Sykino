// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.data

import app.sykino.sys.nowMs
import app.sykino.sys.sysEnv
import app.sykino.sys.urlHost
import kotlinx.coroutines.IO
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.withContext
import app.sykino.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.SocketTimeoutException

/** The JVM's look at the network: UDP broadcast, network cards, the tailscale command. */
internal actual object DiscoveryNet {
    private const val PORT = 7359
    private val MESSAGE = "Who is JellyfinServer?".toByteArray()

    actual suspend fun search(multicastLock: () -> AutoCloseable?, timeoutMs: Int): List<ServerInfo> = withContext(Dispatchers.IO) {
        val lock = multicastLock()
        val found = LinkedHashMap<String, ServerInfo>()
        try {
            DatagramSocket().use { socket ->
                socket.broadcast = true
                socket.soTimeout = 400
                val targets = broadcastAddresses() + InetAddress.getByName("255.255.255.255")
                val end = nowMs() + timeoutMs
                var nextSend = 0L
                val buf = ByteArray(4096)
                while (nowMs() < end) {
                    if (nowMs() >= nextSend) {
                        for (t in targets) runCatching { socket.send(DatagramPacket(MESSAGE, MESSAGE.size, t, PORT)) }
                        nextSend = nowMs() + 800
                    }
                    try {
                        val p = DatagramPacket(buf, buf.size)
                        socket.receive(p)
                        val o = JSONObject(String(p.data, 0, p.length))
                        val address = o.optString("Address")
                        if (address.isNotEmpty())
                            found.getOrPut(o.optString("Id").ifEmpty { address }) {
                                ServerInfo(o.optString("Id"), o.optString("Name"), address.trimEnd('/'), heardAt = p.address?.hostAddress.orEmpty())
                            }
                    } catch (_: SocketTimeoutException) {
                    } catch (_: Exception) {
                    }
                }
            }
        } catch (_: Exception) {
        } finally {
            lock?.close()
        }
        found.values.toList()
    }

    // The knocking waits on threads of its own: on the shared ones it held all of them for over half a second per
    // batch (a PC with a few Docker networks has many batches), and everything else the app asked for over the
    // network queued up behind it meanwhile
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val knocking = Dispatchers.IO.limitedParallelism(64)

    /** Addresses around this device (each local /24) with something on port 8096; the caller checks it's Jellyfin. */
    actual suspend fun scan(port: Int, timeoutMs: Int): List<String> = withContext(Dispatchers.IO) {
        val own = try {
            NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback }
                .flatMap { it.inetAddresses.toList() }
                .filter { it is java.net.Inet4Address && it.isSiteLocalAddress }
        } catch (_: Exception) { emptyList() }
        // the /24 around each of this device's addresses (home Wi-Fi/LAN, Docker and VM networks),
        // plus the other devices in Tailscale when this device runs it
        val hosts = (own.filter { !isTailscaleIp(it.hostAddress) }.flatMap { a ->
            val b = a.address
            (1..254).map { "${b[0].toInt() and 255}.${b[1].toInt() and 255}.${b[2].toInt() and 255}.$it" }
        } + tailscalePeers()).distinct() - ownBridgeAddresses()
        // 64 at a time keeps a phone's network stack happy; a /24 takes about 1.5 s
        hosts.chunked(64).flatMap { batch ->
            kotlinx.coroutines.coroutineScope {
                batch.map { h ->
                    async(knocking) {
                        try {
                            java.net.Socket().use { it.connect(java.net.InetSocketAddress(h, port), timeoutMs) }
                            "http://$h:$port"
                        } catch (_: Exception) { null }
                    }
                }.awaitAll().filterNotNull()
            }
        }
    }

    /**
     * This device's addresses on the home network (Wi-Fi, cable), each with its network: not loopback,
     * Docker, VMs, Tailscale or VPN tunnels. What the TV and phones at home reach it by.
     */
    actual fun homeAddresses(): List<Discovery.HomeAddress> = try {
        val main = mainAddress()
        cards().filter { n -> n.isUp && !n.isLoopback && !n.isVirtual && !madeUp(n, main) && !tunnel(n) }
            .flatMap { it.interfaceAddresses }
            .filter { it.address is java.net.Inet4Address && it.address.isSiteLocalAddress && it.networkPrefixLength in 8..30 }
            .map { Discovery.HomeAddress(it.address.hostAddress, Discovery.subnetOf(it.address.hostAddress, it.networkPrefixLength.toInt())) }
            // the one this device reaches the rest of the world by comes first: that's the home network's
            .distinctBy { it.ip }.sortedWith(compareBy({ it.ip != main }, { ipOrder("http://${it.ip}") }))
    } catch (_: Exception) { emptyList() }

    private fun cards(): List<NetworkInterface> = NetworkInterface.getNetworkInterfaces().toList()

    /** The address this device uses towards the internet (nothing is sent: only the way there is looked up), or null. */
    private fun mainAddress(): String? = runCatching {
        DatagramSocket().use { it.connect(InetAddress.getByAddress(byteArrayOf(1, 1, 1, 1)), 53); it.localAddress?.hostAddress }
    }.getOrNull()

    /**
     * A Docker or VM network's card, by its name on Linux and its description on Windows (where they're all called
     * eth0, eth1…). Hyper-V gives its own networks and its switch to the home network the same description: the one
     * that leads to the internet ([main]) is the real one.
     */
    private fun madeUp(n: NetworkInterface, main: String?): Boolean {
        val about = n.displayName.orEmpty()
        return listOf("docker", "br-", "veth", "podman", "cni", "flannel", "virbr", "vmnet", "vboxnet", "lxc", "incus").any { n.name.startsWith(it) } ||
            listOf("(WSL", "(Default Switch)", "VirtualBox", "VMware Virtual Ethernet").any { about.contains(it, true) } ||
            about.contains("Hyper-V Virtual Ethernet", true) && n.inetAddresses.toList().none { it.hostAddress == main }
    }

    /** Tailscale and other VPNs' cards. */
    private fun tunnel(n: NetworkInterface): Boolean = listOf("tailscale", "tun", "tap", "wg", "zt").any { n.name.startsWith(it) } ||
        listOf("Tailscale", "WireGuard", "Wintun", "OpenVPN", "TAP-", "ZeroTier", "NordLynx", "VPN", "Hamachi").any { n.displayName.orEmpty().contains(it, true) }

    /** Whether this device is in a Tailscale network right now. */
    actual fun hasTailscale(): Boolean = try {
        cards().any { it.isUp && (it.name.startsWith("tailscale") || it.displayName.orEmpty().contains("Tailscale", true)) }
    } catch (_: Exception) { false }

    /** This device's own address on a Docker/VM network: just itself again, not another server. */
    private fun ownBridgeAddresses(): Set<String> = try {
        val main = mainAddress()
        cards().filter { madeUp(it, main) }.flatMap { it.inetAddresses.toList() }.mapNotNull { it.hostAddress }.toSet()
    } catch (_: Exception) { emptySet() }

    private fun isTailscaleIp(ip: String?) = Discovery.isTailscaleIp(ip)

    /** `tailscale status --json` on this PC, or null (phones have no tailscale command). */
    private fun tailscaleStatus(): JSONObject? = try {
        val windows = listOfNotNull(sysEnv("ProgramFiles"), "C:\\Program Files").map { "$it\\Tailscale\\tailscale.exe" }
        val bin = (listOf("/usr/bin/tailscale", "/usr/local/bin/tailscale") + windows).firstOrNull { java.io.File(it).canExecute() }
        if (bin == null) null else {
            val p = ProcessBuilder(bin, "status", "--json").redirectErrorStream(false).start()
            // read alongside, so a big network's answer can't fill the pipe; and given up after 3 s: a tailscale
            // that hangs (its daemon stuck) used to keep the whole server search waiting for ever
            val out = java.util.concurrent.CompletableFuture.supplyAsync<String> { p.inputStream.bufferedReader().readText() }
            if (!p.waitFor(3, java.util.concurrent.TimeUnit.SECONDS)) { p.destroyForcibly(); null }
            else JSONObject(out.get(2, java.util.concurrent.TimeUnit.SECONDS))
        }
    } catch (_: Exception) { null }

    private fun ipv4s(d: JSONObject) = d.optJSONArray("TailscaleIPs")?.let { a -> (0 until a.length()).map(a::getString).filter { it.contains('.') } }.orEmpty()

    /** Online devices in this PC's Tailscale network. */
    private fun tailscalePeers(): List<String> {
        val root = tailscaleStatus() ?: return emptyList()
        val peers = root.optJSONObject("Peer")
        val all = mutableListOf<JSONObject>()
        root.optJSONObject("Self")?.let { all += it }
        peers?.keys()?.forEach { k -> peers.optJSONObject(k)?.let { all += it } }
        return all.filter { it.optBoolean("Online", true) }.mapNotNull { ipv4s(it).firstOrNull() }
    }

    /** This PC's own names in its Tailscale network: its MagicDNS name and its IP, or none. */
    actual fun ownTailscale(): List<String> {
        val self = tailscaleStatus()?.optJSONObject("Self") ?: return emptyList()
        return listOfNotNull(self.optString("DNSName").trimEnd('.').ifEmpty { null }) + ipv4s(self)
    }

    actual fun look(url: String): String {
        val host = urlHost(url) ?: return "Home"
        if (host == "localhost" || host.startsWith("127.")) return "Home"
        if (isTailscaleIp(host) || host.endsWith(".ts.net")) return "Tailscale"
        // plain IPs only: a name would need a DNS lookup, and this runs while drawing
        if (!Regex("^\\d{1,3}(\\.\\d{1,3}){3}$").matches(host)) return if (host.endsWith(".local")) "Home" else "Internet"
        val ip = runCatching { InetAddress.getByName(host) }.getOrNull() as? java.net.Inet4Address
        if (ip != null) try {
            for (nic in NetworkInterface.getNetworkInterfaces()) for (ia in nic.interfaceAddresses) {
                val mine = ia.address as? java.net.Inet4Address ?: continue
                if (sameSubnet(mine, ip, ia.networkPrefixLength.toInt())) {
                    val n = nic.name
                    return when {
                        listOf("docker", "br-", "veth", "podman", "cni", "flannel").any { n.startsWith(it) } -> "Docker"
                        listOf("virbr", "vmnet", "vboxnet", "lxc", "incus").any { n.startsWith(it) } -> "Virtual machine"
                        n.startsWith("tailscale") -> "Tailscale"
                        else -> "Home"
                    }
                }
            }
        } catch (_: Exception) {}
        return if (ip?.isSiteLocalAddress == true) "Home" else "Internet"
    }

    private fun sameSubnet(a: java.net.Inet4Address, b: java.net.Inet4Address, prefix: Int): Boolean {
        fun v(x: java.net.Inet4Address) = x.address.fold(0L) { acc, byte -> (acc shl 8) or (byte.toLong() and 255) }
        val mask = if (prefix <= 0) 0L else (0xFFFFFFFFL shl (32 - prefix)) and 0xFFFFFFFFL
        return (v(a) and mask) == (v(b) and mask)
    }

    private fun broadcastAddresses(): List<InetAddress> = try {
        NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback }
            .flatMap { it.interfaceAddresses.mapNotNull { a -> a.broadcast } }
    } catch (_: Exception) {
        emptyList()
    }
}
