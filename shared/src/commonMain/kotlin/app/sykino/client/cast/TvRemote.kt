// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.cast

import app.sykino.client.Prefs

/** A pairing under way: the TV shows a code, [finish] sends what was typed. */
interface TvPairing : AutoCloseable {
    /** True when the TV took the code; false when it didn't match (the TV then needs a new pairing). */
    suspend fun finish(code: String): Boolean
}

/**
 * The TV's own remote service (Google TV and Android TV, the one Google's TV remote app on phones uses): it opens
 * Sykino on the TV when it isn't open, so the film plays in Sykino's own player there instead of the Chromecast
 * player. Paired once per TV with the code the TV shows; this phone is known by its own certificate after that.
 */
object TvRemote {
    const val REMOTE_PORT = 6466
    const val PAIRING_PORT = 6467

    internal var prefs: Prefs? = null
    /** The links that open Sykino on a TV: this app's own edition first (Sykino Beta opens Sykino Beta), then the other. */
    var links = listOf("sykino://cast", "sykinobeta://cast")
        private set

    fun setUp(store: Prefs, beta: Boolean) {
        prefs = store
        links = if (beta) listOf("sykinobeta://cast", "sykino://cast") else listOf("sykino://cast", "sykinobeta://cast")
    }

    // --- what's known about the TVs ---------------------------------------------------------------

    /** Sykino was seen on the TV at [host] (an app session from that address): it can be opened there later. */
    fun sawSykino(host: String) {
        val p = prefs ?: return
        val now = p.getStringSet("sykinoTvs")
        if (host !in now) p.putStringSet("sykinoTvs", now + host)
        p.getStringSet("noSykinoTvs").takeIf { host in it }?.let { p.putStringSet("noSykinoTvs", it - host) }
    }

    /**
     * Sykino may be on the TV at [host]: it was seen there, or the server sees every device at one address (some Docker
     * set-ups) and has Sykino on some other device. Not after opening it there found nothing, until it's seen again.
     */
    fun hasSykino(host: String, serverHidesAddresses: Boolean) = prefs?.let { p ->
        host !in p.getStringSet("noSykinoTvs") && (host in p.getStringSet("sykinoTvs") || serverHidesAddresses)
    } == true

    /** Opening Sykino on the TV at [host] found nothing: it isn't offered there again until Sykino is seen there. */
    fun noSykino(host: String) { prefs?.let { it.putStringSet("noSykinoTvs", it.getStringSet("noSykinoTvs") + host) } }

    fun paired(host: String) = prefs?.getStringSet("pairedTvs")?.contains(host) == true

    /** "Use the Chromecast" was picked instead of pairing: not asked again for this TV. */
    fun declined(host: String) = prefs?.getStringSet("declinedTvs")?.contains(host) == true

    fun decline(host: String) { prefs?.let { it.putStringSet("declinedTvs", it.getStringSet("declinedTvs") + host) } }

    /** The link that opened Sykino on this TV last time (its edition), tried first. */
    fun worked(host: String) = prefs?.getString("link:$host", null)
    fun opened(host: String, link: String) { prefs?.putString("link:$host", link) }
    fun linksFor(host: String) = worked(host)?.let { w -> listOf(w) + (links - w) } ?: links

    internal fun forget(host: String) { prefs?.let { it.putStringSet("pairedTvs", it.getStringSet("pairedTvs") - host) } }

    /** The TV answers on its remote service's port. */
    suspend fun reachable(host: String, timeoutMs: Int = 700): Boolean = TvRemoteNet.reachable(host, timeoutMs)

    /** Asks the TV to show a pairing code. */
    suspend fun startPairing(host: String): TvPairing = TvRemoteNet.startPairing(host)

    /**
     * Opens [link] on the paired TV at [host]: true when it went through, false when the TV doesn't know this phone
     * (any more); throws when the TV can't be reached.
     */
    suspend fun open(host: String, link: String): Boolean = TvRemoteNet.open(host, link)
}

/** The TV remote's connection: TLS with this phone's own certificate. */
internal expect object TvRemoteNet {
    suspend fun reachable(host: String, timeoutMs: Int): Boolean
    suspend fun startPairing(host: String): TvPairing
    suspend fun open(host: String, link: String): Boolean
}
