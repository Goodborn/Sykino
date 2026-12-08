// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.data

import app.sykino.sys.ConcurrentMap
import app.sykino.sys.nowMs

/** Finds Jellyfin servers on the local network (Jellyfin answers UDP broadcasts on port 7359). */
object Discovery {
    suspend fun search(multicastLock: () -> AutoCloseable?, timeoutMs: Int = 2500): List<ServerInfo> = DiscoveryNet.search(multicastLock, timeoutMs)

    /** Addresses around this device (each local /24) with something on port 8096; the caller checks it's Jellyfin. */
    suspend fun scan(port: Int = 8096, timeoutMs: Int = 600): List<String> = DiscoveryNet.scan(port, timeoutMs)

    /** This device on its home network: its address there and that network ("192.168.1.0/24"). */
    data class HomeAddress(val ip: String, val subnet: String)

    /**
     * This device's addresses on the home network (Wi-Fi, cable), each with its network: not loopback,
     * Docker, VMs, Tailscale or VPN tunnels. What the TV and phones at home reach it by.
     */
    fun homeAddresses(): List<HomeAddress> = DiscoveryNet.homeAddresses()

    /** Whether this device is in a Tailscale network right now. */
    fun hasTailscale(): Boolean = DiscoveryNet.hasTailscale()

    /** The network an address is in: 192.168.1.37 with 24 → "192.168.1.0/24". */
    fun subnetOf(ip: String, prefix: Int): String {
        val v = ip.split('.').fold(0L) { acc, p -> (acc shl 8) or (p.toLong() and 255) }
        val mask = if (prefix <= 0) 0L else (0xFFFFFFFFL shl (32 - prefix)) and 0xFFFFFFFFL
        val n = v and mask
        return "${n shr 24 and 255}.${n shr 16 and 255}.${n shr 8 and 255}.${n and 255}/$prefix"
    }

    internal fun isTailscaleIp(ip: String?): Boolean {
        val p = ip?.split('.')?.mapNotNull { it.toIntOrNull() } ?: return false
        return p.size == 4 && p[0] == 100 && p[1] in 64..127
    }

    /** This PC's own names in its Tailscale network: its MagicDNS name and its IP, or none. */
    fun ownTailscale(): List<String> = DiscoveryNet.ownTailscale()

    /** Answers of [whereIs] for a few seconds: it's asked while drawing, and going through the network cards each time added up. */
    private val places = ConcurrentMap<String, Pair<Long, String>>()

    /** Where an address lives, for naming: Docker, VM, Tailscale, home network or internet. */
    fun whereIs(url: String): String {
        val now = nowMs()
        places[url]?.takeIf { now - it.first < 10_000 }?.let { return it.second }
        return DiscoveryNet.look(url).also { if (places.size > 200) places.clear(); places[url] = now to it }
    }
}

/** What each kind of device can see of the network it's on. */
internal expect object DiscoveryNet {
    suspend fun search(multicastLock: () -> AutoCloseable?, timeoutMs: Int): List<ServerInfo>
    suspend fun scan(port: Int, timeoutMs: Int): List<String>
    fun homeAddresses(): List<Discovery.HomeAddress>
    fun hasTailscale(): Boolean
    fun ownTailscale(): List<String>
    fun look(url: String): String
}
