// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package app.sykino.sys

import kotlinx.cinterop.CPointerVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.toKString
import kotlinx.cinterop.value

/** One IPv4 address of this phone: its network card ("en0" Wi-Fi, "utun3" a VPN), address and network size. */
class NetCard(val name: String, val ip: String, val prefix: Int)

/** This phone's IPv4 addresses, each with its network card and network size. */
fun networkCards(): List<NetCard> = memScoped {
    val list = mutableListOf<NetCard>()
    val head = alloc<CPointerVar<platform.darwin.ifaddrs>>()
    if (platform.darwin.getifaddrs(head.ptr) != 0) return@memScoped list
    var p = head.value
    while (p != null) {
        val i = p.pointed
        val a = i.ifa_addr
        if (a != null && a.pointed.sa_family.toInt() == platform.posix.AF_INET) {
            fun v4(s: kotlinx.cinterop.CPointer<platform.posix.sockaddr>?): Long {
                val raw = s?.reinterpret<platform.posix.sockaddr_in>()?.pointed?.sin_addr?.s_addr ?: return 0L
                // s_addr is in network order: its first byte in memory is the address's first part
                val n = raw.toLong() and 0xFFFFFFFFL
                return ((n and 255) shl 24) or (((n shr 8) and 255) shl 16) or (((n shr 16) and 255) shl 8) or ((n shr 24) and 255)
            }
            val ip = v4(a); val mask = v4(i.ifa_netmask)
            list += NetCard(i.ifa_name?.toKString().orEmpty(), "${ip shr 24 and 255}.${ip shr 16 and 255}.${ip shr 8 and 255}.${ip and 255}", mask.countOneBits())
        }
        p = i.ifa_next
    }
    platform.darwin.freeifaddrs(head.value)
    list
}


/** Whether [ip] is in a network one of this phone's cards is on. */
fun onOwnNetworkIos(ip: String): Boolean {
    fun v(a: String): Long? = a.split('.').takeIf { it.size == 4 }?.map { it.toLongOrNull() ?: return null }?.fold(0L) { acc, p -> (acc shl 8) or (p and 255) }
    val target = v(ip) ?: return false
    return networkCards().any { c ->
        val own = v(c.ip) ?: return@any false
        val bits = c.prefix.coerceIn(1, 32)
        val mask = (0xFFFFFFFFL shl (32 - bits)) and 0xFFFFFFFFL
        (own and mask) == (target and mask) && !(own shr 24 == 100L && (own shr 16 and 255) in 64..127)
    }
}
