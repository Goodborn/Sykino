// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.cast

import app.sykino.sys.nowMs
import app.sykino.sys.synced
import kotlin.concurrent.Volatile
import kotlinx.coroutines.IO
import app.sykino.client.Prefs
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.math.BigInteger
import java.net.InetSocketAddress
import java.net.Socket
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPublicKey
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Base64
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The TV's own remote service (Google TV and Android TV, the one Google's TV remote app on phones uses): it opens
 * Sykino on the TV when it isn't open, so the film plays in Sykino's own player there instead of the Chromecast
 * player. Paired once per TV with the code the TV shows; this phone is known by its own certificate after that.
 */
object TvRemote {
    const val REMOTE_PORT = 6466
    const val PAIRING_PORT = 6467

    private var prefs: Prefs? = null
    /** The links that open Sykino on a TV: this app's own edition first (Sykino Beta opens Sykino Beta), then the other. */
    var links = listOf("sykino://cast", "sykinobeta://cast")
        private set

    /** Tests: the TV's ports (a stand-in TV on other ports). */
    internal var ports = REMOTE_PORT to PAIRING_PORT

    fun setUp(store: Prefs, beta: Boolean) {
        prefs = store
        links = if (beta) listOf("sykinobeta://cast", "sykino://cast") else listOf("sykino://cast", "sykinobeta://cast")
    }

    // --- what's known about the TVs ---------------------------------------------------------------

    /** Sykino was seen on the TV at [host] (an app session from that address): it can be opened there later. */
    fun sawSykino(host: String) {
        val p = prefs ?: return
        val now = p.getStringSet("sykinoTvs")
        if (host !in now) p.putStringSet("sykinoTvs", now + host)
        p.getStringSet("noSykinoTvs").takeIf { host in it }?.let { p.putStringSet("noSykinoTvs", it - host) }
    }

    /**
     * Sykino may be on the TV at [host]: it was seen there, or the server sees every device at one address (some Docker
     * set-ups) and has Sykino on some other device. Not after opening it there found nothing, until it's seen again.
     */
    fun hasSykino(host: String, serverHidesAddresses: Boolean) = prefs?.let { p ->
        host !in p.getStringSet("noSykinoTvs") && (host in p.getStringSet("sykinoTvs") || serverHidesAddresses)
    } == true

    /** Opening Sykino on the TV at [host] found nothing: it isn't offered there again until Sykino is seen there. */
    fun noSykino(host: String) { prefs?.let { it.putStringSet("noSykinoTvs", it.getStringSet("noSykinoTvs") + host) } }

    fun paired(host: String) = prefs?.getStringSet("pairedTvs")?.contains(host) == true

    /** "Use the Chromecast" was picked instead of pairing: not asked again for this TV. */
    fun declined(host: String) = prefs?.getStringSet("declinedTvs")?.contains(host) == true

    fun decline(host: String) { prefs?.let { it.putStringSet("declinedTvs", it.getStringSet("declinedTvs") + host) } }

    /** The link that opened Sykino on this TV last time (its edition), tried first. */
    fun worked(host: String) = prefs?.getString("link:$host", null)
    fun opened(host: String, link: String) { prefs?.putString("link:$host", link) }
    fun linksFor(host: String) = worked(host)?.let { w -> listOf(w) + (links - w) } ?: links

    private fun forget(host: String) { prefs?.let { it.putStringSet("pairedTvs", it.getStringSet("pairedTvs") - host) } }

    /** The TV answers on its remote service's port. */
    suspend fun reachable(host: String, timeoutMs: Int = 700): Boolean = withContext(Dispatchers.IO) {
        runCatching { Socket().use { it.connect(InetSocketAddress(host, ports.first), timeoutMs) } }.isSuccess
    }

    // --- this phone's certificate -----------------------------------------------------------------

    private class Identity(val key: PrivateKey, val cert: X509Certificate)

    @Volatile private var identity: Identity? = null

    private fun identity(): Identity = identity ?: synced(this) {
        identity ?: run {
            val p = prefs
            val saved = runCatching {
                val k = p?.getString("key", null) ?: error("none")
                val c = p.getString("cert", null) ?: error("none")
                val key = KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(Base64.getDecoder().decode(k)))
                val cert = CertificateFactory.getInstance("X.509").generateCertificate(Base64.getDecoder().decode(c).inputStream()) as X509Certificate
                Identity(key, cert)
            }.getOrNull()
            saved ?: run {
                val pair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048, SecureRandom()) }.generateKeyPair()
                val der = selfSigned(pair.public.encoded, pair.private)
                val cert = CertificateFactory.getInstance("X.509").generateCertificate(der.inputStream()) as X509Certificate
                p?.putString("key", Base64.getEncoder().encodeToString(pair.private.encoded))
                p?.putString("cert", Base64.getEncoder().encodeToString(der))
                Identity(pair.private, cert)
            }
        }.also { identity = it }
    }

    private fun tls(host: String, port: Int): SSLSocket {
        val id = identity()
        val store = KeyStore.getInstance("PKCS12").apply { load(null, null); setKeyEntry("me", id.key, CharArray(0), arrayOf(id.cert)) }
        val keys = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(store, CharArray(0)) }
        // the TV's certificate is its own, signed by nobody: the pairing code is what proves it's the right TV
        val trustAll = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<X509Certificate>?, authType: String?) {}
            override fun checkServerTrusted(chain: Array<X509Certificate>?, authType: String?) {}
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }
        val ctx = SSLContext.getInstance("TLS").apply { init(keys.keyManagers, arrayOf(trustAll), SecureRandom()) }
        val raw = Socket().apply { connect(InetSocketAddress(host, port), 5000); soTimeout = 10_000 }
        return (ctx.socketFactory.createSocket(raw, host, port, true) as SSLSocket).apply { startHandshake() }
    }

    // --- pairing ----------------------------------------------------------------------------------

    /** A pairing under way: the TV shows a code, [finish] sends what was typed. */
    class Pairing internal constructor(private val host: String, private val socket: SSLSocket) : AutoCloseable {
        /** True when the TV took the code; false when it didn't match (the TV then needs a new pairing). */
        suspend fun finish(code: String): Boolean = withContext(Dispatchers.IO) {
            val c = code.trim().uppercase().filter { it.isDigit() || it in 'A'..'F' }
            if (c.length != 6) return@withContext false
            val server = socket.session.peerCertificates.first().publicKey as RSAPublicKey
            val client = identity().cert.publicKey as RSAPublicKey
            val digest = MessageDigest.getInstance("SHA-256").apply {
                update(unsigned(client.modulus)); update(unsigned(client.publicExponent))
                update(unsigned(server.modulus)); update(unsigned(server.publicExponent))
                update(hex(c.substring(2)))
            }.digest()
            // the code's first two letters are the hash's first byte: a typo is caught here, before the TV sees it
            if (digest[0] != hex(c.substring(0, 2))[0]) return@withContext false
            send(socket, pairingMessage(40, Proto().bytes(1, digest)))
            val ok = runCatching { status(read(socket.inputStream)) == 200L }.getOrDefault(false)
            if (ok) prefs?.let { it.putStringSet("pairedTvs", it.getStringSet("pairedTvs") + host) }
            close()
            ok
        }

        override fun close() { runCatching { socket.close() } }
    }

    /** Asks the TV to show a pairing code. */
    suspend fun startPairing(host: String): Pairing = withContext(Dispatchers.IO) {
        val s = tls(host, ports.second)
        try {
            send(s, pairingMessage(10, Proto().string(1, "atvremote").string(2, "Sykino")))
            expectOk(s)
            // a 6-letter hex code shown on the TV, typed in here
            val encoding = Proto().int(1, 3).int(2, 6)
            send(s, pairingMessage(20, Proto().message(1, encoding).int(3, 1)))
            expectOk(s)
            send(s, pairingMessage(30, Proto().message(1, encoding).int(2, 1)))
            expectOk(s)
            Pairing(host, s)
        } catch (e: Exception) { runCatching { s.close() }; throw e }
    }

    private fun pairingMessage(field: Int, body: Proto) = Proto().int(1, 2).int(2, 200).message(field, body).toBytes()

    private fun expectOk(s: SSLSocket) {
        val st = status(read(s.inputStream))
        if (st != 200L) throw IOException("The TV said $st")
    }

    private fun status(m: ByteArray) = Proto.parse(m).firstOrNull { it.first == 2 }?.second as? Long ?: 0L

    // --- opening Sykino ---------------------------------------------------------------------------

    /**
     * Opens [link] on the TV. False when the TV doesn't know this phone any more (paired again from scratch next
     * time); throws when the TV can't be reached.
     */
    suspend fun open(host: String, link: String): Boolean = withContext(Dispatchers.IO) {
        val s = try { tls(host, ports.first) } catch (e: javax.net.ssl.SSLException) { forget(host); return@withContext false }
        s.use {
            // the TV starts: it says what it is, then asks for this side to say it's active (and pings now and then)
            val until = nowMs() + 8000
            var active = false
            while (!active && nowMs() < until) {
                // a TV that doesn't know this phone (any more) refuses it or hangs up right away
                val m = try { read(s.inputStream) } catch (e: IOException) { if (e is java.net.SocketTimeoutException) throw e; forget(host); return@withContext false }
                val fields = Proto.parse(m)
                for ((f, v) in fields) when (f) {
                    1 -> send(s, Proto().message(1, Proto().int(1, FEATURES).message(2, Proto()
                        .string(1, "Sykino").string(2, "Sykino").int(3, 1).string(4, "1").string(5, "app.sykino").string(6, "1"))).toBytes())
                    2 -> { send(s, Proto().message(2, Proto().int(1, FEATURES)).toBytes()); active = true }
                    8 -> {
                        val ping = Proto.parse(v as ByteArray).firstOrNull { it.first == 1 }?.second as? Long ?: 0
                        send(s, Proto().message(9, Proto().int(1, ping.toInt())).toBytes())
                    }
                }
            }
            if (!active) throw IOException("The TV's remote didn't answer")
            send(s, Proto().message(90, Proto().string(1, link)).toBytes())
            // a moment for it to go through before the connection closes
            Thread.sleep(400)
        }
        true
    }

    /** What this phone can do as a remote: ping, keys, the keyboard, power, volume and opening apps. */
    private const val FEATURES = 622

    // --- the wire ---------------------------------------------------------------------------------

    private fun send(s: SSLSocket, msg: ByteArray) {
        val out = s.outputStream
        out.write(Proto.varint(msg.size.toLong()))
        out.write(msg)
        out.flush()
    }

    private fun read(input: InputStream): ByteArray {
        var len = 0L; var shift = 0
        while (true) {
            val b = input.read().takeIf { it >= 0 } ?: throw IOException("The TV closed the connection")
            len = len or ((b and 0x7F).toLong() shl shift)
            if (b and 0x80 == 0) break
            shift += 7
        }
        val buf = ByteArray(len.toInt())
        var at = 0
        while (at < buf.size) { val n = input.read(buf, at, buf.size - at); if (n < 0) throw IOException("The TV closed the connection"); at += n }
        return buf
    }

    private fun unsigned(n: BigInteger): ByteArray = n.toByteArray().let { if (it.size > 1 && it[0] == 0.toByte()) it.copyOfRange(1, it.size) else it }

    private fun hex(s: String) = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

    // --- a self-signed certificate, written out by hand (no extra library on the phone) -----------------

    internal fun selfSigned(publicKeyInfo: ByteArray, key: PrivateKey): ByteArray {
        val sha256Rsa = Der.seq(Der.oid(1, 2, 840, 113549, 1, 1, 11), Der.NULL)
        val name = Der.seq(Der.set(Der.seq(Der.oid(2, 5, 4, 3), Der.utf8("Sykino"))))
        val validity = Der.seq(Der.utcTime("260101000000Z"), Der.generalizedTime("20560101000000Z"))
        val serial = BigInteger(63, SecureRandom()).add(BigInteger.ONE)
        val tbs = Der.seq(Der.explicit(0, Der.int(BigInteger.valueOf(2))), Der.int(serial), sha256Rsa, name, validity, name, publicKeyInfo)
        val sig = Signature.getInstance("SHA256withRSA").apply { initSign(key); update(tbs) }.sign()
        return Der.seq(tbs, sha256Rsa, Der.bits(sig))
    }
}

/** Just enough protobuf for the TV's messages: numbers, text, bytes and messages inside messages. */
internal class Proto {
    private val out = ByteArrayOutputStream()
    fun int(field: Int, v: Int) = apply { out.write(varint((field shl 3).toLong())); out.write(varint(v.toLong())) }
    fun bytes(field: Int, b: ByteArray) = apply { out.write(varint(((field shl 3) or 2).toLong())); out.write(varint(b.size.toLong())); out.write(b) }
    fun string(field: Int, s: String) = bytes(field, s.toByteArray())
    fun message(field: Int, m: Proto) = bytes(field, m.toBytes())
    fun toBytes(): ByteArray = out.toByteArray()

    companion object {
        fun varint(v: Long): ByteArray {
            val o = ByteArrayOutputStream()
            var x = v
            while (true) {
                if (x and 0x7FL.inv() == 0L) { o.write(x.toInt()); break }
                o.write(((x and 0x7F) or 0x80).toInt()); x = x ushr 7
            }
            return o.toByteArray()
        }

        /** The fields of a message: numbers as Long, everything length-delimited as ByteArray. */
        fun parse(b: ByteArray): List<Pair<Int, Any>> {
            val l = mutableListOf<Pair<Int, Any>>()
            var i = 0
            fun next(): Long { var r = 0L; var sh = 0; while (true) { val c = b[i++].toInt() and 0xFF; r = r or ((c and 0x7F).toLong() shl sh); if (c and 0x80 == 0) return r; sh += 7 } }
            while (i < b.size) {
                val tag = next()
                val field = (tag ushr 3).toInt()
                when ((tag and 7).toInt()) {
                    0 -> l += field to next()
                    2 -> { val n = next().toInt(); l += field to b.copyOfRange(i, i + n); i += n }
                    1 -> i += 8
                    5 -> i += 4
                    else -> return l
                }
            }
            return l
        }
    }
}

/** Just enough DER for a certificate. */
private object Der {
    val NULL = byteArrayOf(5, 0)
    private fun tlv(tag: Int, body: ByteArray): ByteArray {
        val o = ByteArrayOutputStream()
        o.write(tag)
        val n = body.size
        when {
            n < 0x80 -> o.write(n)
            n < 0x100 -> { o.write(0x81); o.write(n) }
            n < 0x10000 -> { o.write(0x82); o.write(n shr 8); o.write(n and 0xFF) }
            else -> { o.write(0x83); o.write(n shr 16); o.write((n shr 8) and 0xFF); o.write(n and 0xFF) }
        }
        o.write(body)
        return o.toByteArray()
    }
    fun seq(vararg parts: ByteArray) = tlv(0x30, parts.fold(ByteArray(0)) { a, b -> a + b })
    fun set(vararg parts: ByteArray) = tlv(0x31, parts.fold(ByteArray(0)) { a, b -> a + b })
    fun int(v: BigInteger) = tlv(0x02, v.toByteArray())
    fun bits(b: ByteArray) = tlv(0x03, byteArrayOf(0) + b)
    fun utf8(s: String) = tlv(0x0C, s.toByteArray())
    fun utcTime(s: String) = tlv(0x17, s.toByteArray())
    fun generalizedTime(s: String) = tlv(0x18, s.toByteArray())
    fun explicit(n: Int, body: ByteArray) = tlv(0xA0 + n, body)
    fun oid(vararg arcs: Long): ByteArray {
        val o = ByteArrayOutputStream()
        o.write((arcs[0] * 40 + arcs[1]).toInt())
        for (a in arcs.drop(2)) {
            val parts = mutableListOf<Int>()
            var x = a
            do { parts.add(0, (x and 0x7F).toInt()); x = x shr 7 } while (x > 0)
            parts.forEachIndexed { i, p -> o.write(if (i < parts.size - 1) p or 0x80 else p) }
        }
        return tlv(0x06, o.toByteArray())
    }
}
