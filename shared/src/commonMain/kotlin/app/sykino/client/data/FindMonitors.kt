// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.data

import app.sykino.json.JSONObject
import app.sykino.sys.Http
import app.sykino.sys.urlHost
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

/** Where each installer puts its monitor: the first port of these that's free. */
private val Monitor.usualPorts: IntRange get() = when (this) { Monitor.Goodiecat -> 8080..8089; Monitor.Office -> 8095..8099 }

/** What each says about itself to anyone who asks, whatever name or look it was given. */
private suspend fun Monitor.answersAt(base: String, http: Http): Boolean = runCatching {
    when (this) {
        Monitor.Goodiecat -> http.send("GET", "$base/api/goodiecat/hello").let { it.isSuccessful && JSONObject(it.text).optBoolean("goodiecat") }
        Monitor.Office -> http.send("GET", "$base/api/here").let { it.isSuccessful && JSONObject(it.text).has("qr") }
    }
}.getOrDefault(false)

/**
 * The monitors running on the server's computer, each with the address that opens it: looked for on [hosts] (the best
 * one to show first), on the port it's known to have ([ports], on the server's own PC) and on its usual ones. Only one
 * that answers as itself counts, so another program on the same port is never taken for it.
 */
suspend fun findMonitors(hosts: List<String>, ports: Map<Monitor, Int> = emptyMap()): Map<Monitor, String> = coroutineScope {
    val quick = Http(connectMs = 1_500, readMs = 2_500)
    Monitor.entries.map { m ->
        async {
            val tries = hosts.distinct().flatMap { h -> (listOfNotNull(ports[m]) + m.usualPorts).distinct().map { "http://${if (':' in h) "[$h]" else h}:$it" } }
            tries.map { base -> async { base.takeIf { m.answersAt(it, quick) } } }.awaitAll().firstNotNullOfOrNull { it }?.let { m to it }
        }
    }.awaitAll().filterNotNull().toMap()
}

/**
 * The server's hosts, the one to hand to someone at home first: its home-network address, then Tailscale's or a name
 * on the internet, and "this computer" ([own]: its home addresses, when Sykino runs on the server) only as a last resort.
 */
fun monitorHosts(current: String, saved: List<String>, own: List<String> = emptyList()): List<String> =
    (listOf(current) + own.map { "http://$it" } + saved).mapNotNull { u -> urlHost(u)?.let { u to it } }.distinctBy { it.second }
        .sortedBy { (u, h) -> when { h == "localhost" || h.startsWith("127.") || h == "::1" -> 3; isTailscale(u) -> 1; isHomeNetwork(u) -> 0; else -> 2 } }
        .map { it.second }
