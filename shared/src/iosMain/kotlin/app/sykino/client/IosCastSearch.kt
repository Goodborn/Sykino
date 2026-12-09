// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import app.sykino.client.cast.Way
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import platform.Foundation.NSData
import platform.Foundation.NSNetService
import platform.Foundation.NSNetServiceBrowser
import platform.Foundation.NSNetServiceBrowserDelegateProtocol
import platform.Foundation.NSNetServiceDelegateProtocol
import platform.Foundation.NSString
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.create
import platform.darwin.NSObject

/**
 * Chromecasts found with the iPhone's own Bonjour search ([type] like "_googlecast._tcp"), as name to Chromecast. iOS
 * lets an app look for the services it lists in its Info.plist (NSBonjourServices) once local network access is
 * allowed; Sykino's own multicast search needs a permission Apple gives out only on request.
 */
internal suspend fun bonjourSearch(type: String, timeoutMs: Int): List<Pair<String, Way.Cast>> = withContext(Dispatchers.Main) {
    val found = mutableListOf<NSNetService>()
    val results = linkedMapOf<String, Pair<String, Way.Cast>>()
    val resolver = object : NSObject(), NSNetServiceDelegateProtocol {
        override fun netServiceDidResolveAddress(sender: NSNetService) {
            val txt = sender.TXTRecordData()?.let { NSNetService.dictionaryFromTXTRecordData(it) }.orEmpty()
                .entries.associate { (k, v) -> k.toString() to ((v as? NSData)?.let { NSString.create(data = it, encoding = NSUTF8StringEncoding)?.toString() } ?: "") }
            // "ca" without its video bit: a speaker or speaker group, which can't show a film
            if (txt["ca"]?.toIntOrNull()?.let { it and 1 == 0 } == true) return
            val ips = sender.addresses.orEmpty().mapNotNull { (it as? NSData)?.toBytes()?.let(::ipv4) }
            val host = ips.firstOrNull() ?: sender.hostName?.trimEnd('.') ?: return
            val name = txt["fn"]?.ifBlank { null } ?: sender.name
            results[host] = name to Way.Cast(host, sender.port.toInt().takeIf { it > 0 } ?: 8009, txt["md"], ips.drop(1), txt["id"])
        }
    }
    val browser = NSNetServiceBrowser()
    val delegate = object : NSObject(), NSNetServiceBrowserDelegateProtocol {
        override fun netServiceBrowser(browser: NSNetServiceBrowser, didFindService: NSNetService, moreComing: Boolean) {
            found += didFindService
            didFindService.delegate = resolver
            didFindService.resolveWithTimeout(3.0)
        }
    }
    browser.delegate = delegate
    browser.searchForServicesOfType("$type.", inDomain = "local.")
    try { delay(timeoutMs.toLong()) } finally {
        browser.stop()
        found.forEach { it.stop() }
    }
    results.values.toList()
}

/** The IPv4 address in a socket address (sockaddr_in: length, family 2, port, then the four bytes); null for IPv6. */
internal fun ipv4(sa: ByteArray): String? =
    if (sa.size >= 8 && sa[1].toInt() == 2) (4..7).joinToString(".") { (sa[it].toInt() and 0xff).toString() } else null
