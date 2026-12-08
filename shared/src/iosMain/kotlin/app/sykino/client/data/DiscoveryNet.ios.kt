// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package app.sykino.client.data

import app.sykino.sys.canConnect
import app.sykino.sys.networkCards as cards
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext

private fun privateIp(ip: String): Boolean {
    val n = ip.split('.').mapNotNull { it.toIntOrNull() }
    return n.size == 4 && (n[0] == 10 || (n[0] == 172 && n[1] in 16..31) || (n[0] == 192 && n[1] == 168))
}

/**
 * An iPhone's look at the network. Asking every device at once (Jellyfin's UDP broadcast) needs a permission
 * only Apple hands out, so servers are found by knocking on port 8096 around the phone instead.
 */
internal actual object DiscoveryNet {
    actual suspend fun search(multicastLock: () -> AutoCloseable?, timeoutMs: Int): List<ServerInfo> = emptyList()

    actual suspend fun scan(port: Int, timeoutMs: Int): List<String> = withContext(Dispatchers.IO) {
        val hosts = cards().filter { it.name.startsWith("en") && privateIp(it.ip) }.flatMap { c ->
            val b = c.ip.substringBeforeLast('.')
            (1..254).map { "$b.$it" } - c.ip
        }.distinct()
        hosts.chunked(64).flatMap { batch ->
            coroutineScope { batch.map { h -> async { if (canConnect(h, port, timeoutMs)) "http://$h:$port" else null } }.awaitAll().filterNotNull() }
        }
    }

    actual fun homeAddresses(): List<Discovery.HomeAddress> = cards()
        .filter { it.name.startsWith("en") && privateIp(it.ip) && it.prefix in 8..30 }
        .map { Discovery.HomeAddress(it.ip, Discovery.subnetOf(it.ip, it.prefix)) }.distinctBy { it.ip }

    actual fun hasTailscale(): Boolean = cards().any { it.name.startsWith("utun") && Discovery.isTailscaleIp(it.ip) }

    // the tailscale command is a PC's
    actual fun ownTailscale(): List<String> = emptyList()

    actual fun look(url: String): String {
        val host = app.sykino.sys.urlHost(url) ?: return "Home"
        if (host == "localhost" || host.startsWith("127.")) return "Home"
        if (Discovery.isTailscaleIp(host) || host.endsWith(".ts.net")) return "Tailscale"
        if (!Regex("^\\d{1,3}(\\.\\d{1,3}){3}$").matches(host)) return if (host.endsWith(".local")) "Home" else "Internet"
        return if (privateIp(host)) "Home" else "Internet"
    }
}
