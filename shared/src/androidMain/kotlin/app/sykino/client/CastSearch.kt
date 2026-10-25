// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import app.sykino.client.cast.Way
import java.net.Inet4Address
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Chromecasts found with Android's own mDNS (the way Google's apps find them): it hears TVs that answer in
 * ways Sykino's own search can't on some phones (the system holds the mDNS port, Wi-Fi saves power on multicast).
 */
internal suspend fun systemCastSearch(context: Context, type: String, timeoutMs: Int): List<Pair<String, Way.Cast>> = withContext(Dispatchers.Main) {
    val nsd = context.getSystemService(NsdManager::class.java) ?: return@withContext emptyList()
    val found = mutableListOf<NsdServiceInfo>()
    val listener = object : NsdManager.DiscoveryListener {
        override fun onServiceFound(s: NsdServiceInfo) { synchronized(found) { found += s } }
        override fun onServiceLost(s: NsdServiceInfo) {}
        override fun onDiscoveryStarted(t: String) {}
        override fun onDiscoveryStopped(t: String) {}
        override fun onStartDiscoveryFailed(t: String, code: Int) {}
        override fun onStopDiscoveryFailed(t: String, code: Int) {}
    }
    if (runCatching { nsd.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, listener) }.isFailure) return@withContext emptyList()
    delay((timeoutMs * 0.6).toLong())
    runCatching { nsd.stopServiceDiscovery(listener) }
    val list = synchronized(found) { found.distinctBy { it.serviceName } }
    // one at a time: older Androids resolve a single service at once
    list.mapNotNull { info -> withTimeoutOrNull(1500) { resolve(nsd, info) } }.mapNotNull { r ->
        fun attr(k: String) = runCatching { r.attributes[k]?.toString(Charsets.UTF_8) }.getOrNull()
        // speakers and speaker groups have no screen
        if (attr("ca")?.toIntOrNull()?.let { it and 1 == 0 } == true) return@mapNotNull null
        val host = if (Build.VERSION.SDK_INT >= 34) r.hostAddresses.let { a -> a.firstOrNull { it is Inet4Address } ?: a.firstOrNull() }
            else @Suppress("DEPRECATION") r.host
        val ip = host?.hostAddress ?: return@mapNotNull null
        (attr("fn") ?: r.serviceName) to Way.Cast(ip, r.port.takeIf { it > 0 } ?: 8009, attr("md"))
    }
}

@Suppress("DEPRECATION")
private suspend fun resolve(nsd: NsdManager, info: NsdServiceInfo): NsdServiceInfo? = suspendCancellableCoroutine { cont ->
    runCatching {
        nsd.resolveService(info, object : NsdManager.ResolveListener {
            override fun onServiceResolved(s: NsdServiceInfo) { if (cont.isActive) cont.resume(s) }
            override fun onResolveFailed(s: NsdServiceInfo, code: Int) { if (cont.isActive) cont.resume(null) }
        })
    }.onFailure { if (cont.isActive) cont.resume(null) }
}
