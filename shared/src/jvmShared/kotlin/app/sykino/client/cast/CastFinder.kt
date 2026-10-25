// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.cast

import app.sykino.client.data.Jellyfin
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

/** One way of reaching a TV: Sykino or a Jellyfin app open on it, its Chromecast, or its DLNA player. */
sealed interface Way {
    /** "Sykino app", "Chromecast", "DLNA"… */
    val label: String
    data class App(val sessionId: String, val deviceId: String, val client: String, val device: String) : Way {
        override val label get() = if (client.contains("Sykino", true)) "Sykino" else client
        val sykino get() = client.contains("Sykino", true)
    }
    data class Cast(val host: String, val port: Int, val model: String?) : Way { override val label get() = "Chromecast" }
    data class Upnp(val device: DlnaDevice) : Way { override val label get() = "DLNA" }
}

/** A TV (or app) to play on, with every way of reaching it, best first: when one fails, the next is tried. */
data class CastTarget(val key: String, val name: String, val model: String?, val ways: List<Way>) {
    val tv get() = ways.any { it !is Way.App } || ways.filterIsInstance<Way.App>().any { it.device.contains("TV", true) }
}

/** Finds what a film can be cast to: Chromecasts (mDNS), DLNA TVs (SSDP) and open Jellyfin apps (the server). */
object CastFinder {
    suspend fun find(api: Jellyfin, multicastLock: () -> AutoCloseable?, timeoutMs: Int = 2500): List<CastTarget> = coroutineScope {
        val lock = multicastLock()
        try {
            val casts = async(Dispatchers.IO) { runCatching { chromecasts(timeoutMs) }.getOrDefault(emptyList()) }
            val dlna = async(Dispatchers.IO) { runCatching { dlnaTvs(timeoutMs) }.getOrDefault(emptyList()) }
            val apps = async { runCatching { apps(api) }.getOrDefault(emptyList()) }
            merge(casts.await(), dlna.await(), apps.await())
        } finally { lock?.close() }
    }

    /** One entry per device (by its address): the apps first (they play every format), then Chromecast, then DLNA. */
    internal fun merge(casts: List<Pair<String, Way.Cast>>, dlna: List<DlnaDevice>, apps: List<Pair<String?, Way.App>>): List<CastTarget> {
        data class Entry(var name: String, var model: String?, val ways: MutableList<Way> = mutableListOf())
        val byHost = LinkedHashMap<String, Entry>()
        for ((name, c) in casts) byHost.getOrPut(c.host) { Entry(name, c.model) }.ways += c
        for (d in dlna) byHost.getOrPut(d.host) { Entry(d.name, d.model) }.apply { if (model == null) model = d.model }.ways += Way.Upnp(d)
        for ((ip, a) in apps) {
            val e = ip?.let { byHost[it] }
            // with the TV's Chromecast or DLNA player when it's the same device; else on its own (every app can show
            // one address when the server runs in Docker)
            if (e != null && e.ways.none { it is Way.App }) e.ways.add(0, a) else byHost.getOrPut("app:${a.deviceId}") { Entry(a.device, a.client) }.ways += a
        }
        return byHost.map { (k, e) ->
            CastTarget(k, e.name, e.model, e.ways.sortedBy { when { it is Way.App && it.sykino -> 0; it is Way.App -> 1; it is Way.Cast -> 2; else -> 3 } })
        }.sortedWith(compareBy({ !it.tv }, { it.name.lowercase() }))
    }

    // --- Jellyfin apps that can be told to play ---------------------------------------------------

    internal suspend fun apps(api: Jellyfin): List<Pair<String?, Way.App>> {
        val s = api.session
        val a = api.getArr("/Sessions?controllableByUserId=${s.userId}&activeWithinSeconds=900")
        return (0 until a.length()).map { a.getJSONObject(it) }.filter { o ->
            val media = o.optJSONArray("PlayableMediaTypes") ?: o.optJSONObject("Capabilities")?.optJSONArray("PlayableMediaTypes")
            o.optString("DeviceId") != s.deviceId && o.optBoolean("SupportsRemoteControl") &&
                media != null && (0 until media.length()).any { media.optString(it) == "Video" }
        }.map { o ->
            val ip = o.optString("RemoteEndPoint").substringBeforeLast(':').trim('[', ']').ifEmpty { null }
                ?.takeIf { it.count { c -> c == '.' } == 3 } ?: o.optString("RemoteEndPoint").takeIf { it.count { c -> c == '.' } == 3 }
            ip to Way.App(o.optString("Id"), o.optString("DeviceId"), o.optString("Client"), o.optString("DeviceName"))
        }
    }

    // --- network searches -------------------------------------------------------------------------

    /** This device's own networks (Wi-Fi, Ethernet), each searched by itself: a VPN would take the search otherwise. */
    /** Tests: search only these networks (a test renderer on a private one), never the home network. */
    internal var onlyOn: Set<String>? = null

    private fun interfaces(): List<NetworkInterface> = runCatching {
        onlyOn?.let { names -> return@runCatching names.mapNotNull { NetworkInterface.getByName(it) } }
        NetworkInterface.getNetworkInterfaces().toList().filter { n ->
            n.isUp && !n.isLoopback && runCatching { n.supportsMulticast() }.getOrDefault(true) &&
                n.inetAddresses.toList().any { it is Inet4Address && it.isSiteLocalAddress } &&
                !n.name.startsWith("tun") && !n.name.startsWith("tailscale") && !n.name.startsWith("docker") &&
                !n.name.startsWith("br-") && !n.name.startsWith("veth") && !n.name.startsWith("virbr")
        }
    }.getOrDefault(emptyList())

    /** Sends [msg] to [group] on every network and collects what answers to this socket, for [timeoutMs]. */
    private fun ask(group: InetAddress, port: Int, msg: ByteArray, timeoutMs: Int, onReply: (ByteArray, InetAddress) -> Unit) {
        MulticastSocket(InetSocketAddress(0)).use { socket ->
            socket.timeToLive = 4
            socket.soTimeout = 300
            val nets = interfaces()
            val end = System.currentTimeMillis() + timeoutMs
            var nextSend = 0L
            val buf = ByteArray(9000)
            while (System.currentTimeMillis() < end) {
                if (System.currentTimeMillis() >= nextSend) {
                    if (nets.isEmpty()) runCatching { socket.send(DatagramPacket(msg, msg.size, group, port)) }
                    for (n in nets) runCatching { socket.networkInterface = n; socket.send(DatagramPacket(msg, msg.size, group, port)) }
                    nextSend = System.currentTimeMillis() + 900
                }
                try {
                    val p = DatagramPacket(buf, buf.size)
                    socket.receive(p)
                    runCatching { onReply(p.data.copyOf(p.length), p.address) }
                } catch (_: SocketTimeoutException) {}
            }
        }
    }

    /** DLNA players: SSDP M-SEARCH, then each one's description. */
    internal fun dlnaTvs(timeoutMs: Int): List<DlnaDevice> {
        val msg = ("M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\nMAN: \"ssdp:discover\"\r\nMX: 2\r\n" +
            "ST: urn:schemas-upnp-org:device:MediaRenderer:1\r\n\r\n").toByteArray()
        val locations = LinkedHashSet<String>()
        ask(InetAddress.getByName("239.255.255.250"), 1900, msg, timeoutMs) { b, _ ->
            String(b).split("\r\n").firstOrNull { it.startsWith("location:", true) }?.substringAfter(':')?.trim()?.let { locations += it }
        }
        return locations.mapNotNull { DlnaDevice.read(Dlna.client, it) }.distinctBy { it.location }
    }

    /** Chromecasts and TVs with Chromecast built-in: mDNS for _googlecast._tcp, answered straight back to us. */
    internal fun chromecasts(timeoutMs: Int): List<Pair<String, Way.Cast>> {
        val q = ByteArrayOutputStream().apply {
            write(byteArrayOf(0, 0, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0))
            for (l in SERVICE.split('.')) { write(l.length); write(l.toByteArray()) }
            write(0)
            write(byteArrayOf(0, 12, 0, 1))   // PTR, IN
        }.toByteArray()
        val found = LinkedHashMap<String, Pair<String, Way.Cast>>()
        ask(InetAddress.getByName("224.0.0.251"), 5353, q, timeoutMs) { b, from ->
            val r = Dns.parse(b)
            for (inst in r.ptr[SERVICE].orEmpty()) {
                val txt = r.txt[inst].orEmpty()
                val srv = r.srv[inst]
                val ip = srv?.let { r.a[it.second] } ?: from.hostAddress
                val id = txt["id"] ?: inst
                // a speaker group or speaker has no picture: only things with a screen ("ca" has the video bit)
                val video = txt["ca"]?.toIntOrNull()?.let { it and 1 != 0 } ?: true
                if (video) found[id] = (txt["fn"] ?: inst.substringBefore("._googlecast")) to Way.Cast(ip, srv?.first ?: 8009, txt["md"])
            }
        }
        return found.values.toList()
    }

    private const val SERVICE = "_googlecast._tcp.local"
}

/** Just enough of DNS to read mDNS answers: PTR, SRV, TXT and A records. */
internal object Dns {
    class Result {
        val ptr = HashMap<String, MutableList<String>>()
        val srv = HashMap<String, Pair<Int, String>>()
        val txt = HashMap<String, Map<String, String>>()
        val a = HashMap<String, String>()
    }

    fun parse(b: ByteArray): Result {
        val r = Result()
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
            return parts.joinToString(".") to (if (end >= 0) end else p)
        }
        val qd = u16(4); val total = u16(6) + u16(8) + u16(10)
        repeat(qd) { i = name(i).second + 4 }
        repeat(total) {
            if (i >= b.size) return r
            val (n, after) = name(i); i = after
            val type = u16(i); val len = u16(i + 8); val data = i + 10
            when (type) {
                12 -> r.ptr.getOrPut(n) { mutableListOf() }.add(name(data).first)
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
