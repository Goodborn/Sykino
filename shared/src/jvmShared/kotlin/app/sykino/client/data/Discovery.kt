// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.data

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

/** Finds Jellyfin servers on the local network (Jellyfin answers UDP broadcasts on port 7359). */
object Discovery {
    private const val PORT = 7359
    private val MESSAGE = "Who is JellyfinServer?".toByteArray()

    suspend fun search(multicastLock: () -> AutoCloseable?, timeoutMs: Int = 2500): List<ServerInfo> = withContext(Dispatchers.IO) {
        val lock = multicastLock()
        val found = LinkedHashMap<String, ServerInfo>()
        try {
            DatagramSocket().use { socket ->
                socket.broadcast = true
                socket.soTimeout = 400
                val targets = broadcastAddresses() + InetAddress.getByName("255.255.255.255")
                val end = System.currentTimeMillis() + timeoutMs
                var nextSend = 0L
                val buf = ByteArray(4096)
                while (System.currentTimeMillis() < end) {
                    if (System.currentTimeMillis() >= nextSend) {
                        for (t in targets) runCatching { socket.send(DatagramPacket(MESSAGE, MESSAGE.size, t, PORT)) }
                        nextSend = System.currentTimeMillis() + 800
                    }
                    try {
                        val p = DatagramPacket(buf, buf.size)
                        socket.receive(p)
                        val o = JSONObject(String(p.data, 0, p.length))
                        val address = o.optString("Address")
                        if (address.isNotEmpty())
                            found.getOrPut(o.optString("Id").ifEmpty { address }) {
                                ServerInfo(o.optString("Id"), o.optString("Name"), address.trimEnd('/'))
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
    suspend fun scan(port: Int = 8096, timeoutMs: Int = 600): List<String> = withContext(Dispatchers.IO) {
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

    /** This device on its home network: its address there and that network ("192.168.1.0/24"). */
    data class HomeAddress(val ip: String, val subnet: String)

    /**
     * This device's addresses on the home network (Wi-Fi, cable), each with its network: not loopback,
     * Docker, VMs, Tailscale or VPN tunnels. What the TV and phones at home reach it by.
     */
    fun homeAddresses(): List<HomeAddress> = try {
        NetworkInterface.getNetworkInterfaces().toList()
            .filter { n -> n.isUp && !n.isLoopback && !n.isVirtual && listOf("docker", "br-", "veth", "podman", "cni", "flannel", "virbr",
                "vmnet", "vboxnet", "lxc", "incus", "tailscale", "tun", "tap", "wg", "zt").none { n.name.startsWith(it) } }
            .flatMap { it.interfaceAddresses }
            .filter { it.address is java.net.Inet4Address && it.address.isSiteLocalAddress && it.networkPrefixLength in 8..30 }
            .map { HomeAddress(it.address.hostAddress, subnetOf(it.address.hostAddress, it.networkPrefixLength.toInt())) }
            .distinctBy { it.ip }.sortedBy { ipOrder("http://${it.ip}") }
    } catch (_: Exception) { emptyList() }

    /** Whether this device is in a Tailscale network right now. */
    fun hasTailscale(): Boolean = try {
        NetworkInterface.getNetworkInterfaces().toList().any { it.isUp && it.name.startsWith("tailscale") }
    } catch (_: Exception) { false }

    /** The network an address is in: 192.168.1.37 with 24 → "192.168.1.0/24". */
    fun subnetOf(ip: String, prefix: Int): String {
        val v = ip.split('.').fold(0L) { acc, p -> (acc shl 8) or (p.toLong() and 255) }
        val mask = if (prefix <= 0) 0L else (0xFFFFFFFFL shl (32 - prefix)) and 0xFFFFFFFFL
        val n = v and mask
        return "${n shr 24 and 255}.${n shr 16 and 255}.${n shr 8 and 255}.${n and 255}/$prefix"
    }

    /** This device's own address on a Docker/VM network: just itself again, not another server. */
    private fun ownBridgeAddresses(): Set<String> = try {
        NetworkInterface.getNetworkInterfaces().toList()
            .filter { n -> listOf("docker", "br-", "veth", "podman", "cni", "flannel", "virbr", "vmnet", "vboxnet", "lxc", "incus").any { n.name.startsWith(it) } ||
                // Windows names its cards eth0, eth1…: the virtual ones say what they are in their display name (not
                // "vEthernet" alone: Hyper-V's switch to the home network has that name too, and it's the PC's real address)
                listOf("(WSL", "(Default Switch)", "VirtualBox Host-Only", "VMware Virtual Ethernet").any { n.displayName.orEmpty().contains(it) } }
            .flatMap { it.inetAddresses.toList() }.mapNotNull { it.hostAddress }.toSet()
    } catch (_: Exception) { emptySet() }

    private fun isTailscaleIp(ip: String?): Boolean {
        val p = ip?.split('.')?.mapNotNull { it.toIntOrNull() } ?: return false
        return p.size == 4 && p[0] == 100 && p[1] in 64..127
    }

    /** `tailscale status --json` on this PC, or null (phones have no tailscale command). */
    private fun tailscaleStatus(): JSONObject? = try {
        val windows = listOfNotNull(System.getenv("ProgramFiles"), "C:\\Program Files").map { "$it\\Tailscale\\tailscale.exe" }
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
    fun ownTailscale(): List<String> {
        val self = tailscaleStatus()?.optJSONObject("Self") ?: return emptyList()
        return listOfNotNull(self.optString("DNSName").trimEnd('.').ifEmpty { null }) + ipv4s(self)
    }

    /** Answers of [whereIs] for a few seconds: it's asked while drawing, and going through the network cards each time added up. */
    private val places = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, String>>()

    /** Where an address lives, for naming: Docker, VM, Tailscale, home network or internet. */
    fun whereIs(url: String): String {
        val now = System.currentTimeMillis()
        places[url]?.takeIf { now - it.first < 10_000 }?.let { return it.second }
        return look(url).also { if (places.size > 200) places.clear(); places[url] = now to it }
    }

    private fun look(url: String): String {
        val host = runCatching { java.net.URI(url).host }.getOrNull() ?: return "Home"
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
