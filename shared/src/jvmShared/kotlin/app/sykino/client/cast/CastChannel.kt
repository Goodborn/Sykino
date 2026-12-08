// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.cast

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager
import app.sykino.json.JSONObject

/**
 * Google Cast's own connection (what Chromecasts and TVs with Chromecast built-in listen to on port 8009):
 * TLS, then small protobuf messages each carrying one JSON message. Written out here instead of Google's
 * Cast library, so it works the same in every Sykino (no Google Play needed) and on the PC.
 */
internal class CastChannel(private val socket: SSLSocket) : AutoCloseable {
    private val input = DataInputStream(socket.inputStream.buffered())
    private val output = DataOutputStream(socket.outputStream.buffered())

    data class Message(val source: String, val destination: String, val namespace: String, val json: JSONObject)

    @Synchronized
    fun send(namespace: String, json: JSONObject, destination: String = RECEIVER, source: String = SENDER) {
        val body = ByteArrayOutputStream()
        fun varint(v: Long) { var x = v; while (x and 0x7FL.inv() != 0L) { body.write(((x and 0x7F) or 0x80).toInt()); x = x ushr 7 }; body.write(x.toInt()) }
        fun field(n: Int, wire: Int) = varint(((n shl 3) or wire).toLong())
        fun text(n: Int, s: String) { val b = s.toByteArray(); field(n, 2); varint(b.size.toLong()); body.write(b) }
        field(1, 0); varint(0)          // protocol version CASTV2_1_0
        text(2, source); text(3, destination); text(4, namespace)
        field(5, 0); varint(0)          // payload type STRING
        text(6, json.toString())
        val bytes = body.toByteArray()
        output.writeInt(bytes.size); output.write(bytes); output.flush()
    }

    /** The next message; blocks until one comes. */
    fun read(): Message {
        val size = input.readInt()
        if (size !in 0..MAX) throw IOException("Cast message of $size bytes")
        val b = ByteArray(size).also { input.readFully(it) }
        var i = 0
        fun varint(): Long { var r = 0L; var s = 0; while (true) { val c = b[i++].toInt() and 0xFF; r = r or ((c and 0x7F).toLong() shl s); if (c < 0x80) return r; s += 7 } }
        var source = ""; var destination = ""; var namespace = ""; var payload = ""
        while (i < size) {
            val key = varint().toInt()
            when (key and 7) {
                0 -> varint()
                2 -> {
                    val len = varint().toInt()
                    val s = String(b, i, len); i += len
                    when (key ushr 3) { 2 -> source = s; 3 -> destination = s; 4 -> namespace = s; 6 -> payload = s }
                }
                5 -> i += 4
                1 -> i += 8
                else -> throw IOException("Bad Cast message")
            }
        }
        return Message(source, destination, namespace, runCatching { JSONObject(payload) }.getOrDefault(JSONObject()))
    }

    override fun close() { runCatching { socket.close() } }

    companion object {
        const val SENDER = "sender-sykino"
        const val RECEIVER = "receiver-0"
        const val NS_CONNECTION = "urn:x-cast:com.google.cast.tp.connection"
        const val NS_HEARTBEAT = "urn:x-cast:com.google.cast.tp.heartbeat"
        const val NS_RECEIVER = "urn:x-cast:com.google.cast.receiver"
        const val NS_MEDIA = "urn:x-cast:com.google.cast.media"
        private const val MAX = 1 shl 20

        /** Cast devices use their own certificates, which no browser would trust; the connection is still encrypted. */
        fun open(host: String, port: Int, timeoutMs: Int = 5000): CastChannel {
            val trustAll = object : X509TrustManager {
                override fun checkClientTrusted(c: Array<out X509Certificate>?, a: String?) {}
                override fun checkServerTrusted(c: Array<out X509Certificate>?, a: String?) {}
                override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
            }
            val ctx = SSLContext.getInstance("TLS").apply { init(null, arrayOf<TrustManager>(trustAll), null) }
            val plain = java.net.Socket().apply { connect(InetSocketAddress(host, port), timeoutMs); soTimeout = 0; tcpNoDelay = true; keepAlive = true }
            val s = ctx.socketFactory.createSocket(plain, host, port, true) as SSLSocket
            s.soTimeout = timeoutMs
            s.startHandshake()
            s.soTimeout = 0
            return CastChannel(s)
        }
    }
}
