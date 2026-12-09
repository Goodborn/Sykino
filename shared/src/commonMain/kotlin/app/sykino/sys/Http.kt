// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.sys

import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.timeout
import io.ktor.client.request.header
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.readRawBytes
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.request.prepareRequest
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.utils.io.readAvailable
import io.ktor.websocket.readText
import io.ktor.http.HttpMethod
import io.ktor.http.content.ByteArrayContent
import io.ktor.http.ContentType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/** A server's answer: its code, body and headers (names in lower case). */
class HttpAnswer(val code: Int, val bytes: ByteArray, private val headerMap: Map<String, List<String>>) {
    val text: String by lazy { bytes.decodeToString() }
    val isSuccessful: Boolean get() = code in 200..299
    fun header(name: String): String? = headerMap[name.lowercase()]?.firstOrNull()
    fun headers(name: String): List<String> = headerMap[name.lowercase()].orEmpty()
}

/** Waited too long: for the connection ([connecting]) or for the answer once connected. */
class HttpTimeoutException(val connecting: Boolean, message: String) : kotlinx.io.IOException(message)

/** Headers for a request (what a service adds: its key, a cookie). */
class HttpHeaders {
    internal val map = LinkedHashMap<String, String>()
    fun header(name: String, value: String): HttpHeaders { map[name] = value; return this }
    operator fun get(name: String): String? = map.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value
}

/**
 * Plain HTTP on every device (Ktor: OkHttp on phones, TVs and PCs, Apple's own on the iPhone). Gives up connecting
 * after [connectMs] and waiting for a quiet answer after [readMs]. Questions stop when whoever asked stops; changes
 * (anything but GET) are sent through even then, so a page closing never leaves one half done.
 */
class Http(val connectMs: Long = 6_000, val readMs: Long = 30_000) {
    private val client: HttpClient by lazy {
        HttpClient(httpEngine()) {
            expectSuccess = false
            followRedirects = true
            install(HttpTimeout) {
                connectTimeoutMillis = connectMs
                socketTimeoutMillis = readMs
            }
        }
    }

    /** The same, with another wait for answers (a slow search, a big list). */
    fun withReadTimeout(ms: Long): Http = Http(connectMs, ms)

    /** The Ktor client underneath (the picture loader and SyncPlay's socket use it). */
    val ktor: HttpClient get() = client

    suspend fun send(method: String, url: String, headers: Map<String, String> = emptyMap(), body: ByteArray? = null,
                     contentType: String? = null, totalMs: Long? = null): HttpAnswer {
        val u = runCatching { webAddress(url) }.getOrNull()
        if (u == null || (u.scheme != "http" && u.scheme != "https") || u.host == null) throw IllegalArgumentException("Not a web address: $url")
        val run: suspend () -> HttpAnswer = {
            try {
                val res: HttpResponse = client.request(url) {
                    this.method = HttpMethod.parse(method)
                    headers.forEach { (k, v) -> header(k, v) }
                    if (totalMs != null) timeout { requestTimeoutMillis = totalMs }
                    if (body != null || method == "POST" || method == "PUT")
                        setBody(ByteArrayContent(body ?: ByteArray(0), contentType?.let { ContentType.parse(it) } ?: ContentType.Application.Json))
                }
                val bytes = res.readRawBytes()
                HttpAnswer(res.status.value, bytes, res.headers.entries().associate { it.key.lowercase() to it.value })
            } catch (e: CancellationException) {
                throw e
            } catch (e: HttpRequestTimeoutException) {
                throw HttpTimeoutException(false, "timeout: ${e.message}")
            } catch (e: kotlinx.io.IOException) {
                throw normalize(e)
            } catch (e: IllegalArgumentException) {
                throw e
            } catch (e: Exception) {
                // a name that doesn't resolve, a refused connection, a broken TLS handshake: all "can't reach it"
                throw kotlinx.io.IOException(e.message ?: e.toString(), e)
            }
        }
        return if (method == "GET" || method == "HEAD") run() else withContext(NonCancellable) { run() }
    }

    suspend fun get(url: String, headers: Map<String, String> = emptyMap()): HttpAnswer = send("GET", url, headers)

    /**
     * Reads [url]'s body as it comes (a big file, a speed test), [onBytes] getting each piece (the buffer and how much
     * of it is new) and stopping early by returning false; [onAnswer] gets the code and headers first. Returns the
     * answer's code and headers (body left empty).
     */
    suspend fun stream(url: String, headers: Map<String, String> = emptyMap(), onAnswer: suspend (HttpAnswer) -> Unit = {},
                       onBytes: suspend (ByteArray, Int) -> Boolean): HttpAnswer = try {
        client.prepareRequest(url) {
            method = HttpMethod.Get
            headers.forEach { (k, v) -> header(k, v) }
        }.execute { res ->
            val answer = HttpAnswer(res.status.value, ByteArray(0), res.headers.entries().associate { it.key.lowercase() to it.value })
            if (answer.isSuccessful) {
                // (its code and headers before the body: where a resumed download starts writing)
                onAnswer(answer)
                val ch = res.bodyAsChannel()
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = ch.readAvailable(buf, 0, buf.size)
                    if (n < 0) break
                    if (n > 0 && !onBytes(buf, n)) break
                }
            }
            answer
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: HttpRequestTimeoutException) {
        throw HttpTimeoutException(false, "timeout: ${e.message}")
    } catch (e: kotlinx.io.IOException) {
        throw normalize(e)
    } catch (e: Exception) {
        throw kotlinx.io.IOException(e.message ?: e.toString(), e)
    }
}

private fun normalize(e: kotlinx.io.IOException): kotlinx.io.IOException {
    val name = e::class.simpleName.orEmpty()
    return when {
        name == "ConnectTimeoutException" -> HttpTimeoutException(true, "connect timed out: ${e.message}")
        name == "SocketTimeoutException" && e.message?.contains("connect", ignoreCase = true) == true -> HttpTimeoutException(true, e.message ?: "connect timed out")
        name == "SocketTimeoutException" -> HttpTimeoutException(false, e.message ?: "read timed out")
        else -> e
    }
}

/** This device's HTTP engine (OkHttp on the JVM, sharing its connections; Apple's URLSession on the iPhone). */
expect fun httpEngine(): HttpClientEngine

/** An "Authorization: Basic …" value for [user] and [password] (Latin-1, as browsers and OkHttp send it). */
@OptIn(kotlin.io.encoding.ExperimentalEncodingApi::class)
fun basicAuth(user: String, password: String): String =
    "Basic " + kotlin.io.encoding.Base64.encode("$user:$password".map { if (it.code < 256) it.code.toByte() else '?'.code.toByte() }.toByteArray())

/** An open WebSocket: text goes out with [send]; [close] ends it. */
class WebSocketLink internal constructor(private val session: io.ktor.websocket.WebSocketSession) {
    fun send(text: String): Boolean = session.outgoing.trySend(io.ktor.websocket.Frame.Text(text)).isSuccess
    fun close() {
        session.outgoing.trySend(io.ktor.websocket.Frame.Close())
        session.outgoing.close()
    }
}

private val socketClient: HttpClient by lazy {
    HttpClient(httpEngine()) {
        install(io.ktor.client.plugins.websocket.WebSockets) { pingIntervalMillis = 30_000 }
        install(HttpTimeout) { connectTimeoutMillis = 6_000 }
    }
}

/**
 * Opens a WebSocket to [url] ("ws://…" or "wss://…") with [headers], calls [onOpen] once it's open and [onMessage]
 * for each text that comes; returns when it closes (or throws when it couldn't open).
 */
suspend fun openWebSocket(url: String, headers: Map<String, String>, onOpen: (WebSocketLink) -> Unit, onMessage: (String) -> Unit) {
    socketClient.webSocket(urlString = url, request = { headers.forEach { (k, v) -> header(k, v) } }) {
        onOpen(WebSocketLink(this))
        for (frame in incoming) if (frame is io.ktor.websocket.Frame.Text) onMessage(frame.readText())
    }
}
