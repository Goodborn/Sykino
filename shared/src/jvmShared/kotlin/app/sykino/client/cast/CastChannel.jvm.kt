// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.cast

import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetSocketAddress
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

private class JvmTls(private val socket: SSLSocket) : TlsLink {
    private val input = DataInputStream(socket.inputStream.buffered())
    private val output = DataOutputStream(socket.outputStream.buffered())
    override fun write(bytes: ByteArray) { output.write(bytes); output.flush() }
    override fun readFully(n: Int): ByteArray = ByteArray(n).also { input.readFully(it) }
    override fun close() { runCatching { socket.close() } }
}

internal actual fun openTls(host: String, port: Int, timeoutMs: Int): TlsLink {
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
    return JvmTls(s)
}
