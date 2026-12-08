// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.cast

import app.sykino.json.JSONObject
import app.sykino.sys.Lock
import app.sykino.sys.locked
import kotlinx.io.IOException

/** An encrypted connection that trusts the certificate it's given (a Cast device's own, signed by nobody). */
internal interface TlsLink : AutoCloseable {
    fun write(bytes: ByteArray)
    /** Exactly [n] bytes; blocks until they come, throws when the connection ends first. */
    fun readFully(n: Int): ByteArray
}

/** Opens a [TlsLink] to [host]:[port], giving up after [timeoutMs]. */
internal expect fun openTls(host: String, port: Int, timeoutMs: Int): TlsLink

/**
 * Google Cast's own connection (what Chromecasts and TVs with Chromecast built-in listen to on port 8009):
 * TLS, then small protobuf messages each carrying one JSON message. Written out here instead of Google's
 * Cast library, so it works the same in every Sykino (no Google Play needed) and on the PC.
 */
internal class CastChannel(private val socket: TlsLink) : AutoCloseable {
    private val lock = Lock()

    data class Message(val source: String, val destination: String, val namespace: String, val json: JSONObject)

    fun send(namespace: String, json: JSONObject, destination: String = RECEIVER, source: String = SENDER) = lock.locked {
        val body = ArrayList<Byte>(256)
        fun varint(v: Long) { var x = v; while (x and 0x7FL.inv() != 0L) { body.add(((x and 0x7F) or 0x80).toByte()); x = x ushr 7 }; body.add(x.toByte()) }
        fun field(n: Int, wire: Int) = varint(((n shl 3) or wire).toLong())
        fun text(n: Int, s: String) { val b = s.encodeToByteArray(); field(n, 2); varint(b.size.toLong()); b.forEach { body.add(it) } }
        field(1, 0); varint(0)          // protocol version CASTV2_1_0
        text(2, source); text(3, destination); text(4, namespace)
        field(5, 0); varint(0)          // payload type STRING
        text(6, json.toString())
        val n = body.size
        val out = ByteArray(4 + n)
        out[0] = (n ushr 24).toByte(); out[1] = (n ushr 16).toByte(); out[2] = (n ushr 8).toByte(); out[3] = n.toByte()
        for (i in 0 until n) out[4 + i] = body[i]
        socket.write(out)
    }

    /** The next message; blocks until one comes. */
    fun read(): Message {
        val h = socket.readFully(4)
        val size = ((h[0].toInt() and 255) shl 24) or ((h[1].toInt() and 255) shl 16) or ((h[2].toInt() and 255) shl 8) or (h[3].toInt() and 255)
        if (size !in 0..MAX) throw IOException("Cast message of $size bytes")
        val b = socket.readFully(size)
        var i = 0
        fun varint(): Long { var r = 0L; var s = 0; while (true) { val c = b[i++].toInt() and 0xFF; r = r or ((c and 0x7F).toLong() shl s); if (c < 0x80) return r; s += 7 } }
        var source = ""; var destination = ""; var namespace = ""; var payload = ""
        while (i < size) {
            val key = varint().toInt()
            when (key and 7) {
                0 -> varint()
                2 -> {
                    val len = varint().toInt()
                    val s = b.decodeToString(i, i + len); i += len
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
        fun open(host: String, port: Int, timeoutMs: Int = 5000): CastChannel = CastChannel(openTls(host, port, timeoutMs))
    }
}
