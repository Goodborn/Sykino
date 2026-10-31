// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.cast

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
    private val secret = ByteArray(12).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
    @Volatile private var host = "127.0.0.1"
    /** The server's address as the TV opens it, through this device. */
    val base get() = "http://$host:${socket.localPort}/$secret"

    // long reads: a conversion can take a while before its first piece
    private val http = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .build()

    private val accept = Thread({
        while (!socket.isClosed) {
            val c = runCatching { socket.accept() }.getOrNull() ?: break
            Thread({ runCatching { c.use { serve(it) } } }, "cast-relay-req").apply { isDaemon = true; start() }
        }
    }, "cast-relay").apply { isDaemon = true }

    override fun close() {
        runCatching { socket.close() }
        runCatching { http.dispatcher.executorService.shutdown(); http.connectionPool.evictAll() }
    }

    private fun serve(c: Socket) {
        c.soTimeout = 120_000
        c.tcpNoDelay = true
        val input = BufferedInputStream(c.getInputStream())
        val out = c.getOutputStream()
        // one request per connection (Connection: close): simple, and every TV takes it
        val line = readLine(input) ?: return
        val headers = generateSequence { readLine(input)?.takeIf { it.isNotEmpty() } }.mapNotNull { h ->
            val i = h.indexOf(':'); if (i <= 0) null else h.substring(0, i).trim() to h.substring(i + 1).trim()
        }.toList()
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
            head.append("Connection: close\r\n\r\n")
            out.write(head.toString().toByteArray(Charsets.ISO_8859_1))
            if (method != "HEAD") res.body.byteStream().use { it.copyTo(out, 64 * 1024) }
            out.flush()
        }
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
        private val passOn = setOf("range", "if-range", "user-agent", "accept", "accept-language", "origin",
            "access-control-request-method", "access-control-request-headers")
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
