// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import app.sykino.client.cast.Proto
import app.sykino.client.cast.TvRemote
import java.io.InputStream
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPublicKey
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/**
 * Pairing with a TV's remote service and opening Sykino there, against a stand-in TV that speaks the same messages
 * (Google's pairing protocol 2 and remote protocol): the phone's own certificate, the code check, the link.
 */
class TvRemoteTest {
    /** A TV: shows [code] (worked out from both certificates, as the real one does) and keeps the phones it paired. */
    internal class FakeTv {
        val links = LinkedBlockingQueue<String>()
        val paired = mutableSetOf<BigInteger>()
        @Volatile var code = ""
        private val ctx: SSLContext
        val remote: SSLServerSocket
        val pairing: SSLServerSocket

        init {
            val pair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
            val cert = CertificateFactory.getInstance("X.509").generateCertificate(app.sykino.client.cast.TvRemoteNet.selfSigned(pair.public.encoded, pair.private).inputStream()) as X509Certificate
            val store = KeyStore.getInstance("PKCS12").apply { load(null, null); setKeyEntry("tv", pair.private, CharArray(0), arrayOf(cert)) }
            val keys = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(store, CharArray(0)) }
            val any = object : X509TrustManager {
                override fun checkClientTrusted(chain: Array<X509Certificate>?, authType: String?) {}
                override fun checkServerTrusted(chain: Array<X509Certificate>?, authType: String?) {}
                override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
            }
            ctx = SSLContext.getInstance("TLS").apply { init(keys.keyManagers, arrayOf(any), null) }
            remote = server(); pairing = server()
            thread(isDaemon = true) { while (true) { val s = remote.accept() as SSLSocket; thread(isDaemon = true) { runCatching { remote(s) } } } }
            thread(isDaemon = true) { while (true) { val s = pairing.accept() as SSLSocket; thread(isDaemon = true) { runCatching { pair(s) } } } }
        }

        private fun server() = (ctx.serverSocketFactory.createServerSocket(0) as SSLServerSocket).apply { needClientAuth = true }

        private fun clientKey(s: SSLSocket) = (s.session.peerCertificates.first().publicKey as RSAPublicKey)

        private fun pair(s: SSLSocket) = s.use {
            val ok = Proto().int(1, 2).int(2, 200)
            check(field(read(s.inputStream), 10)); send(s, ok.message(11, Proto()).toBytes())
            check(field(read(s.inputStream), 20)); send(s, Proto().int(1, 2).int(2, 200).message(20, Proto()).toBytes())
            check(field(read(s.inputStream), 30))
            // the code: a random secret, its first byte the hash of both keys and the rest
            val client = clientKey(s)
            val server = s.session.localCertificates.first().publicKey as RSAPublicKey
            val rest = ByteArray(2) { (it * 37 + 11).toByte() }
            val hash = MessageDigest.getInstance("SHA-256").apply {
                listOf(client.modulus, client.publicExponent, server.modulus, server.publicExponent).forEach { update(unsigned(it)) }
                update(rest)
            }.digest()
            code = (byteArrayOf(hash[0]) + rest).joinToString("") { "%02X".format(it) }
            send(s, Proto().int(1, 2).int(2, 200).message(31, Proto()).toBytes())
            val secret = Proto.parse(Proto.parse(read(s.inputStream)).first { it.first == 40 }.second as ByteArray).first { it.first == 1 }.second as ByteArray
            if (secret.contentEquals(hash)) { paired += client.modulus; send(s, Proto().int(1, 2).int(2, 200).message(41, Proto()).toBytes()) }
            else send(s, Proto().int(1, 2).int(2, 402).toBytes())
        }

        private fun remote(s: SSLSocket) = s.use {
            // a phone it doesn't know: hung up at once
            if (clientKey(s).modulus !in paired) return@use
            send(s, Proto().message(1, Proto().int(1, 1)).toBytes())
            val configured = Proto.parse(read(s.inputStream))
            check(configured.any { it.first == 1 }) { "no configure answer" }
            send(s, Proto().message(8, Proto().int(1, 7)).toBytes())
            val pong = Proto.parse(read(s.inputStream))
            check(pong.any { it.first == 9 }) { "no ping answer" }
            send(s, Proto().message(2, Proto().int(1, 622)).toBytes())
            check(Proto.parse(read(s.inputStream)).any { it.first == 2 }) { "no active answer" }
            val launch = Proto.parse(read(s.inputStream)).first { it.first == 90 }.second as ByteArray
            links += String(Proto.parse(launch).first { it.first == 1 }.second as ByteArray)
        }

        private fun field(m: ByteArray, f: Int) = Proto.parse(m).any { it.first == f }
        private fun unsigned(n: BigInteger) = n.toByteArray().let { if (it.size > 1 && it[0] == 0.toByte()) it.copyOfRange(1, it.size) else it }
        private fun send(s: SSLSocket, m: ByteArray) { s.outputStream.write(Proto.varint(m.size.toLong())); s.outputStream.write(m); s.outputStream.flush() }
        private fun read(i: InputStream): ByteArray {
            var len = 0; var sh = 0
            while (true) { val b = i.read(); require(b >= 0); len = len or ((b and 0x7F) shl sh); if (b and 0x80 == 0) break; sh += 7 }
            return i.readNBytes(len)
        }
    }

    /**
     * The whole way, on the Google TV emulator (JB_CAST_WAKE=1, JB_TEST_SERVER/USER): Sykino closed there, the stand-in
     * remote service passes the link on to the emulator (as the real service does), Sykino opens, plays and jumps.
     */
    @Test
    fun castOpensSykinoOnTheTv() = runBlocking {
        System.getenv("JB_CAST_WAKE") ?: return@runBlocking
        val server = System.getenv("JB_TEST_SERVER") ?: return@runBlocking
        val adb = System.getProperty("user.home") + "/Android/Sdk/platform-tools/adb"
        fun sh(vararg a: String) = ProcessBuilder(adb, *a).redirectErrorStream(true).start().apply { waitFor() }.inputStream.bufferedReader().readText()
        sh("shell", "am", "force-stop", "app.sykino"); sh("shell", "input", "keyevent", "KEYCODE_HOME")
        val tv = FakeTv()
        thread(isDaemon = true) { while (true) { val l = tv.links.take(); println("TV opens $l"); sh("shell", "am", "start", "-a", "android.intent.action.VIEW", "-d", l) } }
        TvRemote.setUp(ScreensTest.MemoryPrefs(), beta = true)
        app.sykino.client.cast.TvRemoteNet.ports = tv.remote.localPort to tv.pairing.localPort
        val api = app.sykino.client.data.Jellyfin(app.sykino.client.data.Session(ScreensTest.MemoryPrefs()).apply { setServer(server, "Test") }, "Cast test")
        assertTrue(api.login(System.getenv("JB_TEST_USER") ?: "Mia", System.getenv("JB_TEST_PASS") ?: "") == null)
        app.sykino.client.cast.Casting.log = { println("cast: $it") }
        kotlinx.coroutines.delay(3000)
        assertTrue(app.sykino.client.cast.CastFinder.apps(api).none { it.second.sykino }, "Sykino is closed on the TV")
        val film = api.library("Movie", 0, term = "Tears of Steel", limit = 3).first.first { it.name == "Tears of Steel" }
        val target = app.sykino.client.cast.CastTarget("t", "Test TV", null, listOf(app.sykino.client.cast.Way.Wake("127.0.0.1")))
        val started = System.currentTimeMillis()
        val s = app.sykino.client.cast.Casting.start(api, target, film, startMs = 40_000)
        suspend fun waitFor(what: String, ms: Long = 60_000, ok: () -> Boolean) {
            val end = System.currentTimeMillis() + ms
            while (!ok()) { if (System.currentTimeMillis() > end) error("timed out waiting for $what: ${s.phase} ${s.note} ${s.remote}"); kotlinx.coroutines.delay(200) }
        }
        // first time: the code the TV shows
        waitFor("the pairing code", 20_000) { s.phase == app.sykino.client.cast.CastSession.Phase.Pairing }
        assertFalse(s.ready)
        s.playPause()
        s.submitCode(tv.code)
        waitFor("playing in Sykino on the TV") { s.ready && s.remote.started }
        println("playing ${System.currentTimeMillis() - started} ms after casting (with the pairing) at ${s.positionNow()}")
        assertTrue(s.way is app.sykino.client.cast.Way.Wake)
        val jump = System.currentTimeMillis()
        s.seekTo(300_000)
        waitFor("the jump", 20_000) { s.positionNow() in 299_000..315_000 }
        println("jumped in ${System.currentTimeMillis() - jump} ms")
        // the TV's Home button: the film stops there, the phone sees it, and its Play can't start it again
        sh("shell", "input", "keyevent", "KEYCODE_HOME")
        waitFor("stopped on the TV", 20_000) { s.phase == app.sykino.client.cast.CastSession.Phase.Stopped }
        s.playPause()
        kotlinx.coroutines.delay(4000)
        val sessions = api.getArr("/Sessions?activeWithinSeconds=60")
        assertTrue((0 until sessions.length()).none { sessions.getJSONObject(it).optJSONObject("NowPlayingItem")?.optString("Id") == film.id }, "nothing plays on the TV")
        s.end(stopTv = true)
        kotlinx.coroutines.delay(2000)
    }

    @Test
    fun pairsThenOpensSykino() = runBlocking {
        val tv = FakeTv()
        TvRemote.setUp(ScreensTest.MemoryPrefs(), beta = true)
        app.sykino.client.cast.TvRemoteNet.ports = tv.remote.localPort to tv.pairing.localPort
        val host = "127.0.0.1"
        assertTrue(TvRemote.reachable(host))
        assertFalse(TvRemote.hasSykino(host, serverHidesAddresses = false))
        TvRemote.sawSykino(host)
        assertTrue(TvRemote.hasSykino(host, serverHidesAddresses = false))
        TvRemote.noSykino(host)
        assertFalse(TvRemote.hasSykino(host, serverHidesAddresses = true))
        // not paired yet: the TV hangs up, and the phone knows it has to pair
        assertFalse(TvRemote.open(host, "sykino://cast"))

        // a mistyped code is caught before it's sent; the right one pairs
        val p = TvRemote.startPairing(host)
        val wrong = (if (tv.code[2] == '0') "1" else "0").let { tv.code.substring(0, 2) + it + tv.code.substring(3) }
        assertFalse(TvRemote.startPairing(host).finish(wrong))
        assertTrue(p.finish(tv.code.lowercase()))
        assertTrue(TvRemote.paired(host))

        assertTrue(TvRemote.open(host, TvRemote.linksFor(host).first()))
        assertEquals("sykinobeta://cast", tv.links.poll(5, TimeUnit.SECONDS))
        // the link that worked is tried first next time
        TvRemote.opened(host, "sykino://cast")
        assertEquals(listOf("sykino://cast", "sykinobeta://cast"), TvRemote.linksFor(host))
    }
}
