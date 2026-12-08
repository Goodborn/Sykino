// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package app.sykino.client.cast

import app.sykino.sys.nowMs
import kotlinx.cinterop.ObjCObjectVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import kotlinx.io.IOException
import platform.Foundation.NSInputStream
import platform.Foundation.NSOutputStream
import platform.Foundation.NSStream
import platform.Foundation.NSStreamSocketSecurityLevelKey
import platform.Foundation.NSStreamSocketSecurityLevelNegotiatedSSL
import platform.Foundation.NSStreamStatusError
import platform.Foundation.NSStreamStatusOpen
import platform.Foundation.NSStreamStatusOpening
import platform.Foundation.NSStreamStatusNotOpen
import platform.Foundation.getStreamsToHostWithName
import platform.posix.uint8_tVar

/** Apple's own sockets, read and written straight from the thread that asks (a Cast connection has its own). */
private class StreamTls(private val input: NSInputStream, private val output: NSOutputStream) : TlsLink {
    override fun write(bytes: ByteArray) {
        var at = 0
        bytes.usePinned { pin ->
            while (at < bytes.size) {
                val n = output.write(pin.addressOf(at).reinterpret<uint8_tVar>(), (bytes.size - at).convert()).toInt()
                if (n <= 0) throw IOException("The TV closed the connection")
                at += n
            }
        }
    }

    override fun readFully(n: Int): ByteArray {
        val b = ByteArray(n)
        var at = 0
        b.usePinned { pin ->
            while (at < n) {
                val got = input.read(pin.addressOf(at).reinterpret<uint8_tVar>(), (n - at).convert()).toInt()
                if (got <= 0) throw IOException("The TV closed the connection")
                at += got
            }
        }
        return b
    }

    override fun close() { runCatching { input.close() }; runCatching { output.close() } }
}

internal actual fun openTls(host: String, port: Int, timeoutMs: Int): TlsLink = memScoped {
    val i = alloc<ObjCObjectVar<NSInputStream?>>()
    val o = alloc<ObjCObjectVar<NSOutputStream?>>()
    NSStream.getStreamsToHostWithName(host, port.convert(), i.ptr, o.ptr)
    val input = i.value ?: throw IOException("Can't reach $host")
    val output = o.value ?: throw IOException("Can't reach $host")
    // a Cast device's certificate is its own, signed by nobody: still encrypted, just not checked against a list
    val tls = mapOf<Any?, Any?>("kCFStreamSSLValidatesCertificateChain" to false)
    for (s in listOf<NSStream>(input, output)) {
        s.setProperty(NSStreamSocketSecurityLevelNegotiatedSSL, NSStreamSocketSecurityLevelKey)
        s.setProperty(tls, "kCFStreamPropertySSLSettings")
    }
    input.open(); output.open()
    val until = nowMs() + timeoutMs
    while (nowMs() < until) {
        val a = input.streamStatus; val b = output.streamStatus
        if (a == NSStreamStatusError || b == NSStreamStatusError) break
        if (a == NSStreamStatusOpen && b == NSStreamStatusOpen && output.hasSpaceAvailable) return@memScoped StreamTls(input, output)
        if (a != NSStreamStatusOpening && a != NSStreamStatusNotOpen && a != NSStreamStatusOpen) break
        platform.posix.usleep(20_000u)
    }
    val why = input.streamError?.localizedDescription ?: output.streamError?.localizedDescription ?: "timed out"
    input.close(); output.close()
    throw IOException("Can't reach $host: $why")
}

/**
 * The TV remote service's pairing needs a certificate of this phone's own sent with the connection, which needs the
 * Keychain and Apple's signing set up per app: not on the iPhone yet, so Sykino on the TV is reached once it's open.
 */
internal actual object TvRemoteNet {
    actual suspend fun reachable(host: String, timeoutMs: Int): Boolean = false
    actual suspend fun startPairing(host: String): TvPairing = throw IOException("Pairing with the TV isn't on the iPhone")
    actual suspend fun open(host: String, link: String): Boolean = false
}

// a phone app can't take connections from the TV for long (iOS pauses it in the background): no relay
internal actual fun openCastRelay(server: String, tvHost: String, log: (String) -> Unit): CastRelay? = null

/**
 * What an iPhone can search itself: asking the whole network (mDNS by hand, SSDP) needs a permission only Apple
 * hands out, so Chromecasts come from Apple's own Bonjour search ([CastFinder.systemSearch]) instead.
 */
internal actual object CastNet {
    actual fun onOwnNetwork(host: String): Boolean = app.sykino.sys.onOwnNetworkIos(host)
    actual fun avahiSearch(type: String, timeoutMs: Int): List<Pair<String, Way.Cast>> = emptyList()
    actual fun dlnaTvs(timeoutMs: Int): List<DlnaDevice> = emptyList()
    actual fun chromecasts(timeoutMs: Int): List<Pair<String, Way.Cast>> = emptyList()
}
