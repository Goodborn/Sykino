// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.data

import app.sykino.client.Platform
import app.sykino.client.Prefs

/**
 * That automation's set-up on this PC was started and hasn't got through: written before anything is installed, gone
 * once it all works. Sykino closed, the PC switched off or a download that failed then never leaves someone with half
 * of it and nothing to say so: the next start goes straight back to it ([comeBack]), and Server admin → Automation
 * offers to finish it. Keeps what was picked, never the password.
 */
class AutomationUnfinished(private val prefs: Prefs) {
    constructor(platform: Platform) : this(platform.prefs("automation-setup"))

    /** Set-up starts for the Jellyfin with this id. */
    fun begin(server: String, hideUnfinished: Boolean? = null, subtitles: List<String>? = null) {
        if (server.isEmpty()) return
        prefs.putString("server", server)
        prefs.putBoolean("asked", false)
        hideUnfinished?.let { prefs.putBoolean("hideUnfinished", it) }
        subtitles?.let { prefs.putString("subtitles", it.joinToString(",")) }
    }

    /** It all works, or was taken off again. */
    fun done() {
        if (prefs.getString("server", null) == null) return
        prefs.putString("server", null)
        prefs.putString("subtitles", null)
    }

    /** The Jellyfin it was for, null when nothing is unfinished. */
    val server: String? get() = prefs.getString("server", null)

    fun on(server: String) = server.isNotEmpty() && prefs.getString("server", null) == server

    /** Sykino opens on the set-up, each time until it's finished or [left]: who only closes the window finds it again. */
    fun comeBack(server: String): Boolean = on(server) && !prefs.getBoolean("asked", false)

    /** They went Back from it: not forced on them again, unless another go stops. Server admin keeps offering it. */
    fun left() { if (server != null) prefs.putBoolean("asked", true) }

    val hideUnfinished: Boolean get() = prefs.getBoolean("hideUnfinished", true)
    val subtitles: List<String>? get() = prefs.getString("subtitles", null)?.split(',')?.filter { it.isNotBlank() }
}
