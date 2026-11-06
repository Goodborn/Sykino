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
    /** [alts]: other addresses the TV answered from or gave (an old one, wired and Wi-Fi), tried when [host] can't be reached. */
    /** [id]: the Chromecast's own id (stays when its address or name changes). */
    data class Cast(val host: String, val port: Int, val model: String?, val alts: List<String> = emptyList(), val id: String? = null) : Way {
        override val label get() = "Chromecast"
        /** Every address, the ones on this device's own networks first. */
        val hosts get() = (listOf(host) + alts).distinct().sortedBy { if (CastFinder.onOwnNetwork(it)) 0 else 1 }
    }
    /** Sykino on a TV that has it but isn't open: opened there through the TV's remote service ([TvRemote]). */
    data class Wake(val host: String) : Way { override val label get() = "Sykino" }
    data class Upnp(val device: DlnaDevice) : Way { override val label get() = "DLNA" }
}

/** A TV (or app) to play on, with every way of reaching it, best first: when one fails, the next is tried. */
data class CastTarget(val key: String, val name: String, val model: String?, val ways: List<Way>) {
    val tv get() = ways.any { it !is Way.App } || ways.filterIsInstance<Way.App>().any { it.device.contains("TV", true) }
}

/** Finds what a film can be cast to: Chromecasts (mDNS), DLNA TVs (SSDP) and open Jellyfin apps (the server). */
object CastFinder {
    /** The device's multicast permission (Android), as the last search had it: a cast can look again by itself. */
    private var lastLock: () -> AutoCloseable? = { null }

    /**
     * [t] with its Chromecast in front when it has none yet: a TV's DLNA player often answers a search before its
     * Chromecast does, and the picker shows last time's list at once, so a quick tap could cast over DLNA only, where
     * pause, jumps, subtitles and the film's volume barely work. Looks for a few seconds; [t] as it is when none.
     */
    suspend fun withChromecast(t: CastTarget, timeoutMs: Int = 2500): CastTarget = coroutineScope {
        val dlna = t.ways.filterIsInstance<Way.Upnp>()
        if (dlna.isEmpty() || t.ways.any { it is Way.Cast }) return@coroutineScope t
        val lock = lastLock()
        val casts = try {
            val own = async(Dispatchers.IO) { runCatching { chromecasts(timeoutMs) }.getOrDefault(emptyList()) }
            val system = async { runCatching { systemSearch?.invoke("_googlecast._tcp", timeoutMs) }.getOrNull().orEmpty() }
            oneEach(own.await() + system.await())
        } finally { lock?.close() }
        val hosts = dlna.map { it.device.host }.toSet()
        fun norm(s: String) = s.lowercase().filter { it.isLetterOrDigit() }
        val c = casts.firstOrNull { (_, c) -> c.hosts.any { it in hosts } } ?: casts.filter { (n, _) -> norm(n) == norm(t.name) }.singleOrNull()
        Casting.log("looked again for ${t.name}'s Chromecast: ${if (c == null) "none (${casts.size} other)" else "found"}")
        if (c == null) t else t.copy(ways = t.ways.filter { it is Way.App || it is Way.Wake } + c.second + t.ways.filter { it !is Way.App && it !is Way.Wake })
    }

    suspend fun find(api: Jellyfin, multicastLock: () -> AutoCloseable?, timeoutMs: Int = 2500): List<CastTarget> = coroutineScope {
        lastLock = multicastLock
        val lock = multicastLock()
        try {
            val own = async(Dispatchers.IO) { runCatching { chromecasts(timeoutMs) }.getOrDefault(emptyList()) }
            val system = async { runCatching { systemSearch?.invoke("_googlecast._tcp", timeoutMs + 500) }.getOrNull().orEmpty() }
            val dlna = async(Dispatchers.IO) { runCatching { dlnaTvs(timeoutMs) }.getOrDefault(emptyList()) }
            val apps = async { runCatching { apps(api) }.getOrDefault(emptyList()) }
            val ownCasts = own.await(); val systemCasts = system.await()
            val casts = oneEach(ownCasts + systemCasts)
            // for problem reports: what was heard, without addresses
            Casting.log("found ${casts.size} Chromecast TV(s) (own search ${ownCasts.size}, system ${systemCasts.size}): " +
                casts.joinToString { (n, c) -> "$n: ${c.hosts.size} address(es), ${c.hosts.count { onOwnNetwork(it) }} on this phone's network" })
            val found = apps.await()
            withSykino(merge(casts, dlna.await(), found), found)
        } finally { lock?.close() }
    }

    /**
     * The same TV heard more than once (both searches, or at several addresses: IPv4 and IPv6, a PC's Docker
     * networks) counts once, by its name, model and port, at the address most likely to reach it: IPv4 on the
     * home network before Docker's 172.x and IPv6.
     */
    internal fun oneEach(casts: List<Pair<String, Way.Cast>>): List<Pair<String, Way.Cast>> {
        fun rank(h: String) = when {
            ':' in h -> 3
            h.startsWith("172.") || h.startsWith("169.254.") -> 2
            h.startsWith("127.") -> 4
            else -> 0
        }
        return casts.groupBy { (name, c) -> Triple(name.lowercase(), c.model, c.port) }.values.map { same ->
            val all = same.flatMap { listOf(it.second.host) + it.second.alts }.distinct()
                .sortedWith(compareBy({ rank(it) }, { if (onOwnNetwork(it)) 0 else 1 }))
            val best = same.first()
            best.first to best.second.copy(host = all.first(), alts = all.drop(1), id = same.firstNotNullOfOrNull { it.second.id })
        }
    }

    /** Whether [host] is on one of this device's own networks (Wi-Fi, Ethernet): the TV can be reached straight. */
    fun onOwnNetwork(host: String): Boolean = runCatching {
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
    fun avahiSearch(type: String, timeoutMs: Int): List<Pair<String, Way.Cast>> {
        val p = runCatching { ProcessBuilder("avahi-browse", "-rtpk", type).redirectErrorStream(false).start() }.getOrNull() ?: return emptyList()
        if (!p.waitFor(timeoutMs.toLong(), java.util.concurrent.TimeUnit.MILLISECONDS)) p.destroy()
        return parseAvahi(p.inputStream.bufferedReader().readText())
    }

    /** `avahi-browse -rtpk` lines ("=;iface;IPv4;name;type;domain;host;address;port;"txt"…") as name to Chromecast. */
    internal fun parseAvahi(out: String): List<Pair<String, Way.Cast>> = out.lineSequence().filter { it.startsWith("=;") }.mapNotNull { line ->
        val f = line.split(';')
        if (f.size < 10) return@mapNotNull null
        val txt = Regex("\"([^\"]*)\"").findAll(f.drop(9).joinToString(";")).map { it.groupValues[1] }
            .associate { it.substringBefore('=') to it.substringAfter('=', "") }
        if (txt["ca"]?.toIntOrNull()?.let { it and 1 == 0 } == true) return@mapNotNull null
        val name = txt["fn"] ?: f[3].replace("\\032", " ")
        name to Way.Cast(f[7], f[8].toIntOrNull() ?: 8009, txt["md"])
    }.toList()

    /** One entry per device (by its address): the apps first (they play every format), then Chromecast, then DLNA. */
    internal fun merge(casts: List<Pair<String, Way.Cast>>, dlna: List<DlnaDevice>, apps: List<Pair<String?, Way.App>>): List<CastTarget> {
        data class Entry(var name: String, var model: String?, val ways: MutableList<Way> = mutableListOf())
        val byHost = LinkedHashMap<String, Entry>()
        for ((name, c) in casts) byHost.getOrPut(c.host) { Entry(name, c.model) }.ways += c
        // a TV's Chromecast often answers from another address than its DLNA player (IPv6, an old address, wired and
        // Wi-Fi): any of its addresses joins them, else the same name when that TV has no DLNA player yet. Two entries
        // with one name let the person pick the DLNA one, where pause, jumps and subtitles barely work
        fun castOf(host: String) = byHost.values.firstOrNull { e -> e.ways.any { it is Way.Cast && host in it.hosts } }
        fun norm(s: String) = s.lowercase().filter { it.isLetterOrDigit() }
        for (d in dlna) {
            val e = byHost[d.host] ?: castOf(d.host)
                ?: byHost.values.filter { e -> norm(e.name) == norm(d.name) && e.ways.any { it is Way.Cast } && e.ways.none { it is Way.Upnp } }.singleOrNull()
                ?: byHost.getOrPut(d.host) { Entry(d.name, d.model) }
            if (e.model == null) e.model = d.model
            e.ways += Way.Upnp(d)
        }
        for ((ip, a) in apps) {
            val e = ip?.let { byHost[it] ?: castOf(it) }
            // with the TV's Chromecast or DLNA player when it's the same device; else on its own (every app can show
            // one address when the server runs in Docker)
            if (e != null && e.ways.none { it is Way.App }) e.ways.add(0, a) else byHost.getOrPut("app:${a.deviceId}") { Entry(a.device, a.client) }.ways += a
        }
        return byHost.map { (k, e) ->
            CastTarget(k, e.name, e.model, e.ways.sortedBy { when { it is Way.App && it.sykino -> 0; it is Way.App -> 1; it is Way.Cast -> 2; else -> 3 } })
        }.sortedWith(compareBy({ !it.tv }, { it.name.lowercase() }))
    }

    /** A TV that had Sykino open before, and now hasn't: Sykino is opened there first (it plays every format). */
    private suspend fun withSykino(targets: List<CastTarget>, apps: List<Pair<String?, Way.App>>): List<CastTarget> = coroutineScope {
        // Sykino on another device, at an address that's none of the TVs: the server can't see where devices really are
        val tvHosts = targets.flatMap { t -> t.ways.mapNotNull { (it as? Way.Cast)?.host ?: (it as? Way.Upnp)?.device?.host } }.toSet()
        val hidden = apps.any { (ip, a) -> a.sykino && ip != null && ip !in tvHosts && ip.startsWith("172.") }
        targets.map { t ->
            async {
                val host = t.ways.firstNotNullOfOrNull { (it as? Way.Cast)?.host ?: (it as? Way.Upnp)?.device?.host }
                if (host == null || t.ways.any { it is Way.App && it.sykino } || !TvRemote.hasSykino(host, hidden) || !TvRemote.reachable(host)) t
                else t.copy(ways = listOf(Way.Wake(host)) + t.ways)
            }
        }.awaitAll()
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
        }.onEach { (ip, a) -> if (ip != null && a.sykino && a.device.isNotEmpty()) TvRemote.sawSykino(ip) }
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
                val end = System.currentTimeMillis() + timeoutMs
                var nextSend = 0L
                val buf = ByteArray(9000)
                fun take(s: MulticastSocket) {
                    try {
                        val p = DatagramPacket(buf, buf.size)
                        s.receive(p)
                        runCatching { onReply(p.data.copyOf(p.length), p.address) }
                    } catch (_: SocketTimeoutException) {}
                }
                while (System.currentTimeMillis() < end) {
                    if (System.currentTimeMillis() >= nextSend) {
                        // on each network by itself; when none of them takes it, the way the system routes it
                        for (m in listOf(msg) + extra) {
                            val sent = nets.count { n -> runCatching { socket.networkInterface = n; socket.send(DatagramPacket(m, m.size, group, port)) }.isSuccess }
                            if (sent == 0) runCatching { socket.send(DatagramPacket(m, m.size, group, port)) }
                        }
                        nextSend = System.currentTimeMillis() + 900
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

    /** The phone's own service search (Android's mDNS), when the app has one: found TVs as name to Chromecast. */
    var systemSearch: (suspend (type: String, timeoutMs: Int) -> List<Pair<String, Way.Cast>>)? = null

    /** DLNA players: SSDP M-SEARCH, then each one's description. */
    internal fun dlnaTvs(timeoutMs: Int): List<DlnaDevice> {
        // TVs answer different questions: as a media player, as something that plays (AVTransport), or to "anyone there?"
        fun search(st: String) = "M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\nMAN: \"ssdp:discover\"\r\nMX: 2\r\nST: $st\r\n\r\n"
        val msg = listOf("urn:schemas-upnp-org:device:MediaRenderer:1", "urn:schemas-upnp-org:service:AVTransport:1", "ssdp:all")
            .map(::search)
        val locations = LinkedHashSet<String>()
        askAll(InetAddress.getByName("239.255.255.250"), 1900, msg.map { it.toByteArray() }, timeoutMs) { b, _ ->
            String(b).split("\r\n").firstOrNull { it.startsWith("location:", true) }?.substringAfter(':')?.trim()?.let { locations += it }
        }
        // routers, speakers and the rest answer too: all read at once, the ones that play films kept
        return locations.toList().map { l -> java.util.concurrent.CompletableFuture.supplyAsync { DlnaDevice.read(Dlna.client, l) } }
            .mapNotNull { f -> runCatching { f.get(6, java.util.concurrent.TimeUnit.SECONDS) }.getOrNull() }
            .distinctBy { it.location }
    }

    /**
     * Chromecasts and TVs with Chromecast built-in: mDNS for _googlecast._tcp. TVs answer in pieces (the name in one
     * reply, the address in another, over IPv4 and IPv6), so everything heard is put together before it's read.
     */
    internal fun chromecasts(timeoutMs: Int): List<Pair<String, Way.Cast>> {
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
