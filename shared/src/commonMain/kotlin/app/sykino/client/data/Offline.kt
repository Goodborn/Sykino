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
    private val asked = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /** Looks again right away (the app came back to the front, or "Try again" was pressed). */
    fun lookNow() { asked.tryEmit(Unit) }
    fun clear() { on = false; noNetwork = false }

    suspend fun look(api: Jellyfin, platform: Platform) {
        var ok = api.reachable()
        if (!ok) {
            // from Wi-Fi to mobile data there's a moment without either: asked twice before the pages change, the second
            // time patiently too, so a slow connection isn't taken for none
            if (!on) delay(1500)
            ok = api.reachable() || (platform.connected && api.probe(api.session.serverUrl) != null)
        }
        noNetwork = !ok && !withContext(Dispatchers.IO) { platform.connected }
        on = !ok
    }

    /** Looks now and then while the app is on screen and no film plays, more often while the server is away. */
    suspend fun watch(api: Jellyfin, platform: Platform) {
        while (true) {
            AppVisibility.awaitQuiet()
            look(api, platform)
            withTimeoutOrNull(if (on) 6_000L else 20_000L) { asked.first() }
        }
    }
}
