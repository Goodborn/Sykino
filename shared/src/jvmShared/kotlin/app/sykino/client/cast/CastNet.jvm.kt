// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.cast

import app.sykino.sys.nowMs
import kotlinx.coroutines.IO
import java.io.ByteArrayOutputStream
import java.net.DatagramPacket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.MulticastSocket
import java.net.NetworkInterface
import java.net.SocketTimeoutException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext

/** The JVM's own searches: multicast sockets on each network card, Avahi on Linux. */
internal actual object CastNet {
    /** Whether [host] is on one of this device's own networks (Wi-Fi, Ethernet): the TV can be reached straight. */
    actual fun onOwnNetwork(host: String): Boolean = runCatching {
        val a = InetAddress.getByName(host) as? Inet4Address ?: return false
        val ip = java.nio.ByteBuffer.wrap(a.address).int
        NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback }.any { n ->
            n.interfaceAddresses.any { ia ->
                val own = ia.address as? Inet4Address ?: return@any false
                val bits = ia.networkPrefixLength.toInt().coerceIn(1, 32)
                val mask = if (bits == 32) -1 else (-1 shl (32 - bits))
                (java.nio.ByteBuffer.wrap(own.address).int and mask) == (ip and mask) && !app.sykino.client.data.isTailscale("http://${own.hostAddress}")
            }
        }
    }.getOrDefault(false)

    /**
     * Linux's own service search (Avahi), where it runs: the system already hears every TV's answer, which a firewall
     * may keep from Sykino's own search (TVs often answer the asker straight back). Found TVs as name to Chromecast.
     */
    actual fun avahiSearch(type: String, timeoutMs: Int): List<Pair<String, Way.Cast>> {
        val p = runCatching { ProcessBuilder("avahi-browse", "-rtpk", type).redirectErrorStream(false).start() }.getOrNull() ?: return emptyList()
        if (!p.waitFor(timeoutMs.toLong(), java.util.concurrent.TimeUnit.MILLISECONDS)) p.destroy()
        return CastFinder.parseAvahi(p.inputStream.bufferedReader().readText())
    }

    // --- network searches -------------------------------------------------------------------------

    /** This device's own networks (Wi-Fi, Ethernet), each searched by itself: a VPN would take the search otherwise. */

    private fun interfaces(): List<NetworkInterface> = runCatching {
        CastFinder.onlyOn?.let { names -> return@runCatching names.mapNotNull { NetworkInterface.getByName(it) } }
        NetworkInterface.getNetworkInterfaces().toList().filter { n ->
            n.isUp && !n.isLoopback && runCatching { n.supportsMulticast() }.getOrDefault(true) &&
                n.inetAddresses.toList().any { it is Inet4Address && it.isSiteLocalAddress } &&
                !n.name.startsWith("tun") && !n.name.startsWith("tailscale") && !n.name.startsWith("docker") &&
                !n.name.startsWith("br-") && !n.name.startsWith("veth") && !n.name.startsWith("virbr")
        }
    }.getOrDefault(emptyList())

    /**
     * Sends [msg] to [group] on every network and collects what answers for [timeoutMs]: replies sent straight back
     * to this socket, and with [listenGroup] also replies sent to the whole group (most TVs answer mDNS that way).
     */
    private fun ask(group: InetAddress, port: Int, msg: ByteArray, timeoutMs: Int, listenGroup: Boolean = false,
                    extra: List<ByteArray> = emptyList(), onReply: (ByteArray, InetAddress) -> Unit) {
        val nets = interfaces()
        // the group's own port, shared with the system's mDNS (and other apps): may be refused, the search goes on without it
        val shared = if (!listenGroup) null else runCatching {
            MulticastSocket(null as java.net.SocketAddress?).apply {
                reuseAddress = true
                bind(InetSocketAddress(port))
                soTimeout = 150
                val joined = nets.count { n -> runCatching { joinGroup(InetSocketAddress(group, port), n) }.isSuccess }
                if (joined == 0) runCatching { @Suppress("DEPRECATION") joinGroup(group) }
            }
        }.getOrNull()
        try {
            MulticastSocket(InetSocketAddress(0)).use { socket ->
                socket.timeToLive = 4
                socket.soTimeout = if (shared != null) 150 else 300
                val end = nowMs() + timeoutMs
                var nextSend = 0L
                val buf = ByteArray(9000)
                fun take(s: MulticastSocket) {
                    try {
                        val p = DatagramPacket(buf, buf.size)
                        s.receive(p)
                        runCatching { onReply(p.data.copyOf(p.length), p.address) }
                    } catch (_: SocketTimeoutException) {}
                }
                while (nowMs() < end) {
                    if (nowMs() >= nextSend) {
                        // on each network by itself; when none of them takes it, the way the system routes it
                        for (m in listOf(msg) + extra) {
                            val sent = nets.count { n -> runCatching { socket.networkInterface = n; socket.send(DatagramPacket(m, m.size, group, port)) }.isSuccess }
                            if (sent == 0) runCatching { socket.send(DatagramPacket(m, m.size, group, port)) }
                        }
                        nextSend = nowMs() + 900
                    }
                    take(socket)
                    shared?.let { take(it) }
                }
            }
        } finally { runCatching { shared?.close() } }
    }

    /** [ask] with several questions sent together each round (the answers come to the same socket). */
    private fun askAll(group: InetAddress, port: Int, msgs: List<ByteArray>, timeoutMs: Int, onReply: (ByteArray, InetAddress) -> Unit) {
        val joined = msgs.drop(1)
        ask(group, port, msgs.first(), timeoutMs, extra = joined, onReply = onReply)
    }

    /** DLNA players: SSDP M-SEARCH, then each one's description. */
    actual fun dlnaTvs(timeoutMs: Int): List<DlnaDevice> {
        // TVs answer different questions: as a media player, as something that plays (AVTransport), or to "anyone there?"
        fun search(st: String) = "M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\nMAN: \"ssdp:discover\"\r\nMX: 2\r\nST: $st\r\n\r\n"
        val msg = listOf("urn:schemas-upnp-org:device:MediaRenderer:1", "urn:schemas-upnp-org:service:AVTransport:1", "ssdp:all")
            .map(::search)
        val locations = LinkedHashSet<String>()
        askAll(InetAddress.getByName("239.255.255.250"), 1900, msg.map { it.toByteArray() }, timeoutMs) { b, _ ->
            String(b).split("\r\n").firstOrNull { it.startsWith("location:", true) }?.substringAfter(':')?.trim()?.let { locations += it }
        }
        // routers, speakers and the rest answer too: all read at once, the ones that play films kept
        return kotlinx.coroutines.runBlocking {
            locations.toList().map { l -> async(Dispatchers.IO) { kotlinx.coroutines.withTimeoutOrNull(6000) { DlnaDevice.read(Dlna.client, l) } } }.awaitAll()
        }.filterNotNull().distinctBy { it.location }
    }

    /**
     * Chromecasts and TVs with Chromecast built-in: mDNS for _googlecast._tcp. TVs answer in pieces (the name in one
     * reply, the address in another, over IPv4 and IPv6), so everything heard is put together before it's read.
     */
    actual fun chromecasts(timeoutMs: Int): List<Pair<String, Way.Cast>> {
        val heard = Dns.Result()
        // the IPv4 address each reply came from, for a TV that leaves its address out
        val from = HashMap<String, String>()
        ask(InetAddress.getByName("224.0.0.251"), 5353, Dns.query(SERVICE, 12), timeoutMs, listenGroup = true) { b, src ->
            val r = Dns.parse(b, heard)
            if (src is Inet4Address) r.ptr[SERVICE].orEmpty().forEach { from[it] = src.hostAddress }
        }
        // names whose IPv4 address hasn't been heard: asked for once more
        val missing = heard.ptr[SERVICE].orEmpty().mapNotNull { heard.srv[it]?.second }.filter { heard.a[it] == null }.distinct()
        for (host in missing) ask(InetAddress.getByName("224.0.0.251"), 5353, Dns.query(host, 1), 700, listenGroup = true) { b, _ -> Dns.parse(b, heard) }
        val found = LinkedHashMap<String, Pair<String, Way.Cast>>()
        for (inst in heard.ptr[SERVICE].orEmpty().distinct()) {
            val txt = heard.txt[inst].orEmpty()
            val srv = heard.srv[inst]
            val ips = listOfNotNull(srv?.let { heard.a[it.second] }, from[inst]).distinct()
            val ip = ips.firstOrNull() ?: continue
            // a speaker group or speaker has no picture: only things with a screen ("ca" has the video bit)
            val video = txt["ca"]?.toIntOrNull()?.let { it and 1 != 0 } ?: true
            if (video) found[txt["id"] ?: inst] = (txt["fn"] ?: inst.substringBefore("._googlecast")) to Way.Cast(ip, srv?.first ?: 8009, txt["md"], ips.drop(1), txt["id"])
        }
        return found.values.toList()
    }

    private const val SERVICE = "_googlecast._tcp.local"   // lower case, as Dns keeps names
}

/** Just enough of DNS to read mDNS answers: PTR, SRV, TXT and A records. */
internal object Dns {
    class Result {
        val ptr = HashMap<String, MutableList<String>>()
        val srv = HashMap<String, Pair<Int, String>>()
        val txt = HashMap<String, Map<String, String>>()
        val a = HashMap<String, String>()
    }

    /** A question for [name] of record [type] (12 PTR, 1 A). */
    fun query(name: String, type: Int): ByteArray = java.io.ByteArrayOutputStream().apply {
        write(byteArrayOf(0, 0, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0))
        for (l in name.split('.')) { write(l.length); write(l.toByteArray()) }
        write(0)
        write(byteArrayOf(0, type.toByte(), 0, 1))
    }.toByteArray()

    /** Reads one reply into [r] (names in lower case: mDNS doesn't care). */
    fun parse(b: ByteArray, r: Result = Result()): Result {
        var i = 12
        fun u16(at: Int) = ((b[at].toInt() and 255) shl 8) or (b[at + 1].toInt() and 255)
        fun name(start: Int): Pair<String, Int> {
            val parts = mutableListOf<String>()
            var p = start; var end = -1; var hops = 0
            while (true) {
                val len = b[p].toInt() and 255
                when {
                    len == 0 -> { p++; break }
                    len and 0xC0 == 0xC0 -> { if (end < 0) end = p + 2; p = ((len and 0x3F) shl 8) or (b[p + 1].toInt() and 255); if (++hops > 40) break }
                    else -> { parts += String(b, p + 1, len); p += len + 1 }
                }
            }
            return parts.joinToString(".").lowercase() to (if (end >= 0) end else p)
        }
        val qd = u16(4); val total = u16(6) + u16(8) + u16(10)
        repeat(qd) { i = name(i).second + 4 }
        repeat(total) {
            if (i >= b.size) return r
            val (n, after) = name(i); i = after
            val type = u16(i); val len = u16(i + 8); val data = i + 10
            when (type) {
                12 -> r.ptr.getOrPut(n) { mutableListOf() }.let { l -> name(data).first.let { v -> if (v !in l) l += v } }
                33 -> r.srv[n] = u16(data + 4) to name(data + 6).first
                16 -> {
                    val m = HashMap<String, String>(); var p = data
                    while (p < data + len) { val l = b[p].toInt() and 255; val s = String(b, p + 1, l); p += l + 1; if ('=' in s) m[s.substringBefore('=')] = s.substringAfter('=') }
                    r.txt[n] = m
                }
                1 -> if (len == 4) r.a[n] = (0 until 4).joinToString(".") { k -> (b[data + k].toInt() and 255).toString() }
            }
            i = data + len
        }
        return r
    }
}
