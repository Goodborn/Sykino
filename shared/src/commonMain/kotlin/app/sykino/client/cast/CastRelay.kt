// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.cast

/**
 * The film passed on by this device, for a TV that can't open the server itself: away from home the server is
 * reached over Tailscale (or another way only this device has), and the TV on the Wi-Fi here isn't on it.
 */
interface CastRelay : AutoCloseable {
    /** The server's address as the TV opens it, through this device. */
    val base: String

    companion object {
        /** Whether [base] is a relay's address (the film goes through this device). */
        fun isRelay(base: String) = Regex("""^http://[^/]+:\d+/[0-9a-f]{24}/?$""").matches(base)

        /**
         * A relay to [server] that a TV at [tvHost] can open, on this device's address facing that TV; null when this
         * device has no such address (the TV isn't on a network this device is on) or can't pass films on.
         */
        fun open(server: String, tvHost: String, log: (String) -> Unit): CastRelay? = openCastRelay(server, tvHost, log)
    }
}

internal expect fun openCastRelay(server: String, tvHost: String, log: (String) -> Unit): CastRelay?
