// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.cast

import app.sykino.sys.ConcurrentMap
import app.sykino.sys.fmt
import kotlin.concurrent.Volatile
import java.io.BufferedInputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.SecureRandom
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * The film passed on by this device, for a TV that can't open the server itself: away from home the server is
 * reached over Tailscale (or another way only this device has), and the TV on the Wi-Fi here isn't on it. The TV
 * opens `http://<this device on the Wi-Fi>:<port>/<secret>/…` and each request goes to [server] as it is (picture
 * jumps, HLS pieces, subtitles, the poster). Only that one server, only with the secret, only to read.
 */
class CastRelay private constructor(private val server: String, private val socket: ServerSocket, private val log: (String) -> Unit) : AutoCloseable {
    private val secret = ByteArray(12).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".fmt(it) }
    @Volatile private var host = "127.0.0.1"
    /** The server's address as the TV opens it, through this device. */
    val base get() = "http://$host:${socket.localPort}/$secret"

    // long reads: a conversion can take a while before its first piece
    private val http = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .build()

    private val slots = java.util.concurrent.Semaphore(MAX_AT_ONCE)
    private val perDevice = ConcurrentMap<InetAddress, Int>()

    private fun enter(who: InetAddress): Boolean {
        var ok = false
        perDevice.compute(who) { _, n -> if ((n ?: 0) < PER_DEVICE) { ok = true; (n ?: 0) + 1 } else n }
        if (ok && !slots.tryAcquire()) { ok = false; leaveDevice(who) }
        return ok
    }
    private fun leaveDevice(who: InetAddress) { perDevice.compute(who) { _, n -> if (n == null || n <= 1) null else n - 1 } }
    private fun leave(who: InetAddress) { leaveDevice(who); slots.release() }

    private val accept = Thread({
        while (!socket.isClosed) {
            val c = runCatching { socket.accept() }.getOrNull() ?: break
            // a TV opens a handful at once (the film, its sound, subtitles, the poster): each device gets [PER_DEVICE]
            // connections at most, and all of them together [MAX_AT_ONCE], so something else on the Wi-Fi knocking
            // again and again gets no thread each, and can't take the TV's share either
            val who = c.inetAddress
            if (!local(who) || !enter(who)) { runCatching { c.close() }; continue }
            runCatching {
                Thread({ try { runCatching { c.use { serve(it) } } } finally { leave(who) } }, "cast-relay-req").apply { isDaemon = true; start() }
            }.onFailure { leave(who); runCatching { c.close() } }
        }
    }, "cast-relay").apply { isDaemon = true }

    override fun close() {
        runCatching { socket.close() }
        runCatching { http.dispatcher.executorService.shutdown(); http.connectionPool.evictAll() }
    }

    private fun serve(c: Socket) {
        // only devices on the local network (the TV), never the internet or the VPN
        if (!local(c.inetAddress)) return
        // the request itself comes at once (a connection that says nothing is let go after 15 s, not held for minutes);
        // the film then gets the long wait
        c.soTimeout = 15_000
        c.tcpNoDelay = true
        val input = BufferedInputStream(c.getInputStream())
        val out = c.getOutputStream()
        // one request per connection (Connection: close): simple, and every TV takes it
        val line = readLine(input) ?: return
        // (a TV sends a dozen header lines; a request with more than a hundred isn't one)
        val headers = generateSequence { readLine(input)?.takeIf { it.isNotEmpty() } }.take(MAX_HEADERS + 1).mapNotNull { h ->
            val i = h.indexOf(':'); if (i <= 0) null else h.substring(0, i).trim() to h.substring(i + 1).trim()
        }.toList()
        if (headers.size > MAX_HEADERS) { reply(out, 431, "Request Header Fields Too Large"); return }
        c.soTimeout = 120_000
        val parts = line.split(' ')
        val method = parts.getOrNull(0)?.uppercase() ?: return
        val target = parts.getOrNull(1) ?: return
        val prefix = "/$secret/"
        if (!target.startsWith(prefix) || method !in setOf("GET", "HEAD", "OPTIONS")) {
            reply(out, 404, "Not Found"); return
        }
        val url = server + "/" + target.removePrefix(prefix)
        val b = Request.Builder().url(url).method(method, null).header("Accept-Encoding", "identity")
        for ((k, v) in headers) if (k.lowercase() in passOn) b.header(k, v)
        val r = runCatching { http.newCall(b.build()).execute() }
            .onFailure { log("relay: ${it.javaClass.simpleName} for ${target.substringAfter(prefix).substringBefore('?')}") }
            .getOrNull() ?: run { reply(out, 502, "Bad Gateway"); return }
        r.use { res ->
            val head = StringBuilder("HTTP/1.1 ${res.code} ${res.message.ifEmpty { "OK" }}\r\n")
            for ((k, v) in res.headers) if (k.lowercase() !in dropped) head.append(k).append(": ").append(v).append("\r\n")
            // Chromecast won't play HLS without it; some servers (behind proxies) leave it out
            if (res.header("Access-Control-Allow-Origin") == null) head.append("Access-Control-Allow-Origin: *\r\n")
            head.append("Connection: close\r\n\r\n")
            out.write(head.toString().toByteArray(Charsets.ISO_8859_1))
            if (method != "HEAD") res.body.byteStream().use { it.copyTo(out, 64 * 1024) }
            out.flush()
        }
    }

    private fun local(a: InetAddress): Boolean {
        val v4 = (a as? java.net.Inet6Address)?.let { six -> six.address.takeIf { b -> b.take(10).all { it == 0.toByte() } && b[10] == (-1).toByte() && b[11] == (-1).toByte() }
            ?.let { InetAddress.getByAddress(it.copyOfRange(12, 16)) } } ?: a
        if (app.sykino.client.data.isTailscale("http://${v4.hostAddress}")) return false
        if (v4.isLoopbackAddress || v4.isSiteLocalAddress || v4.isLinkLocalAddress) return true
        if (v4 !is java.net.Inet6Address) return false
        // IPv6 on the home network: unique-local fc00::/7 (not Tailscale's), or the same /64 as one of this device's own
        val b = v4.address
        val tailnet = b[0] == 0xfd.toByte() && b[1] == 0x7a.toByte() && b[2] == 0x11.toByte() && b[3] == 0x5c.toByte()
        if ((b[0].toInt() and 0xfe) == 0xfc) return !tailnet
        return runCatching {
            java.net.NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.name.startsWith("tun") && !it.name.startsWith("tailscale") }
                .flatMap { it.inetAddresses.toList() }.filterIsInstance<java.net.Inet6Address>()
                .any { own -> !own.isLinkLocalAddress && own.address.copyOfRange(0, 8).contentEquals(b.copyOfRange(0, 8)) }
        }.getOrDefault(false)
    }

    private fun reply(out: OutputStream, code: Int, text: String) {
        out.write("HTTP/1.1 $code $text\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray(Charsets.ISO_8859_1))
        out.flush()
    }

    private fun readLine(input: InputStream): String? {
        val sb = StringBuilder()
        while (true) {
            val ch = input.read()
            if (ch < 0) return if (sb.isEmpty()) null else sb.toString()
            if (ch == '\n'.code) return sb.toString().trimEnd('\r')
            sb.append(ch.toChar())
            if (sb.length > 16_384) return null
        }
    }

    companion object {
        /** Whether [base] is a relay's address (the film goes through this device). */
        fun isRelay(base: String) = Regex("""^http://[^/]+:\d+/[0-9a-f]{24}/?$""").matches(base)

        private val passOn = setOf("range", "if-range", "user-agent", "accept", "accept-language", "origin",
            "access-control-request-method", "access-control-request-headers",
            // DLNA TVs ask for these and some won't play without the answers (Samsung's .sec ones too)
            "getcontentfeatures.dlna.org", "transfermode.dlna.org", "getcaptioninfo.sec", "getmediainfo.sec")
        private const val MAX_AT_ONCE = 96
        internal const val PER_DEVICE = 24
        private const val MAX_HEADERS = 100
        private val dropped = setOf("connection", "keep-alive", "transfer-encoding", "content-encoding")

        /**
         * A relay to [server] that a TV at [tvHost] can open, on this device's address facing that TV; null when this
         * device has no such address (the TV isn't on a network this device is on).
         */
        fun open(server: String, tvHost: String, log: (String) -> Unit): CastRelay? {
            val here = facing(tvHost) ?: return null
            val s = runCatching { ServerSocket().apply { reuseAddress = true; bind(InetSocketAddress(0)) } }.getOrNull() ?: return null
            return CastRelay(server.trimEnd('/'), s, log).also { it.host = here; it.accept.start() }
        }

        /**
         * This device's own address on the way to [tvHost] (its Wi-Fi), never a VPN's or the loopback. A TV reached
         * over IPv6 gets this device's IPv6 address on that network when it has a routable one (the TV surely reaches
         * that), else its IPv4 address on the same network (Wi-Fi).
         */
        internal fun facing(tvHost: String): String? = runCatching {
            val tv = InetAddress.getByName(tvHost)
            val local = DatagramSocket().use { d -> d.connect(tv, 9); d.localAddress }
            if (local is Inet4Address && !local.isLoopbackAddress && !local.isAnyLocalAddress) return@runCatching local.hostAddress
            // the network the TV was reached on (by this device's address on it), else every network but VPNs'
            val nets = java.net.NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback }
            val net = nets.firstOrNull { n -> n.inetAddresses.toList().any { it == local } }
            val candidates = (listOfNotNull(net) + nets.filter { n ->
                !n.name.startsWith("tun") && !n.name.startsWith("tailscale") && !n.name.startsWith("docker") && !n.name.startsWith("br-") &&
                    !n.name.startsWith("veth") && !n.name.startsWith("virbr")
            }).distinct()
            if (tv is java.net.Inet6Address && !tv.isLinkLocalAddress && local is java.net.Inet6Address && !local.isLinkLocalAddress && !local.isAnyLocalAddress)
                return@runCatching "[" + local.hostAddress.substringBefore('%') + "]"
            candidates.firstNotNullOfOrNull { n ->
                n.inetAddresses.toList().firstOrNull { it is Inet4Address && it.isSiteLocalAddress && !app.sykino.client.data.isTailscale("http://${it.hostAddress}") }?.hostAddress
            }
        }.getOrNull()?.takeIf { !app.sykino.client.data.isTailscale("http://$it") }
    }
}
