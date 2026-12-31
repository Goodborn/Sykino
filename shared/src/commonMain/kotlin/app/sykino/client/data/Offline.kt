// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.sykino.client.AppVisibility
import app.sykino.client.Platform
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Whether the server can be reached. While it can't, every page says so and only what's downloaded on this device is
 * shown. It's the server that counts, not the internet: at home without internet, or on the server's own computer,
 * everything still plays.
 */
object Offline {
    var on by mutableStateOf(false)
        private set
    /** The device has no connection at all; otherwise it's only the server that doesn't answer. */
    var noNetwork by mutableStateOf(false)
        private set
    /** The server answers, but time after time only slowly: a very bad connection (see [Pace]). */
    var slow by mutableStateOf(false)
        private set
    private val pace = Pace()
    private val asked = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /** Looks again right away (the app came back to the front, or "Try again" was pressed). */
    fun lookNow() { asked.tryEmit(Unit) }
    fun clear() { on = false; noNetwork = false; pace.reset(); slow = false }

    suspend fun look(api: Jellyfin, platform: Platform) {
        val address = api.session.serverUrl
        val ms = api.pingMs()
        // (no answer there: left home, or came back, and the same server may answer on its other address)
        var ok = ms != null || api.pickAddress()
        if (!ok) {
            // from Wi-Fi to mobile data there's a moment without either: asked twice before the pages change, the second
            // time patiently too, so a slow connection isn't taken for none
            if (!on) delay(1500)
            ok = api.reachable() || (platform.connected && api.probe(api.session.serverUrl) != null)
        }
        noNetwork = !ok && !withContext(Dispatchers.IO) { platform.connected }
        on = !ok
        // it answered only when asked again: as slow as can be. On another address now: a new start
        if (!ok || api.session.serverUrl != address) pace.reset() else pace.answered(ms ?: Long.MAX_VALUE)
        slow = pace.slow
    }

    /** Looks now and then while the app is on screen and no film plays, more often while the server is away or slow to answer. */
    suspend fun watch(api: Jellyfin, platform: Platform) {
        while (true) {
            AppVisibility.awaitQuiet()
            look(api, platform)
            withTimeoutOrNull(if (on || pace.unsure) 6_000L else 20_000L) { asked.first() }
        }
    }
}

/**
 * Tells a very bad connection from a hiccup: slow after [SLOW_AFTER] slow answers in a row, and fine again after
 * [FINE_AFTER] quick ones, so it doesn't go back and forth. The question is the server's smallest (a ping), which takes
 * a few hundredths of a second at home and well under half a second on an ordinary mobile connection.
 */
internal class Pace {
    var slow = false
        private set
    /** Answers in a row that say otherwise than [slow]. */
    private var against = 0
    /** Worth asking again soon: it's slow, or the last answer was. */
    val unsure get() = slow || against > 0

    fun answered(ms: Long) {
        against = if ((ms >= SLOW_MS) != slow) against + 1 else 0
        if (against >= if (slow) FINE_AFTER else SLOW_AFTER) { slow = !slow; against = 0 }
    }
    fun reset() { slow = false; against = 0 }

    companion object {
        const val SLOW_MS = 1_500L
        const val SLOW_AFTER = 3
        const val FINE_AFTER = 2
    }
}
