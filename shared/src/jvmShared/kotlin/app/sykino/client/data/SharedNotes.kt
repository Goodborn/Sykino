// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.data

import app.sykino.sys.fmt
import app.sykino.json.JSONObject

/**
 * Things an admin's Sykino tells every profile's devices (where Seerr is, the server's Tailscale addresses), kept in
 * each profile's own settings on the server. Only that profile and admins can read those, unlike Jellyfin's custom CSS
 * (where they used to be), which anyone who can reach the server reads without signing in.
 */
private const val NOTES_PREFS = "/DisplayPreferences/sykino-shared?userId=%s&client=sykino-shared"

internal object SharedNote {
    const val SEERR = "seerr"
    const val TAILSCALE = "tailscale"
    val ALL = listOf(SEERR, TAILSCALE)
}

private suspend fun Jellyfin.notesOf(userId: String): JSONObject =
    getObj(NOTES_PREFS.fmt(userId)).optJSONObject("CustomPrefs") ?: JSONObject()

/** This profile's copy of the note [key], or null when the admin hasn't shared one (or it couldn't be read). */
internal suspend fun Jellyfin.sharedNote(key: String): String? = runCatching {
    if (!session.signedIn) null else notesOf(session.userId).optString(key).ifBlank { null }
}.getOrNull()

/** An admin writes [values] (null removes a note) into every profile's settings, leaving their other notes as they are. */
internal suspend fun Jellyfin.shareNotes(values: Map<String, String?>) {
    if (!session.signedIn || !session.isAdmin || values.isEmpty()) return
    for (id in getArr("/Users").objects().map { it.optString("Id") }.filter { it.isNotBlank() }) runCatching {
        val notes = notesOf(id)
        var changed = false
        for ((k, v) in values) {
            if (v == null) { if (notes.has(k)) { notes.remove(k); changed = true } }
            else if (notes.optString(k) != v) { notes.put(k, v); changed = true }
        }
        if (changed) post(NOTES_PREFS.fmt(id), JSONObject().put("Id", "sykino-shared").put("Client", "sykino-shared")
            .put("ShowBackdrop", true).put("ShowSidebar", false).put("ScrollDirection", "Horizontal").put("CustomPrefs", notes))
    }
}

/**
 * An admin's Sykino, now and then: notes still in the public custom CSS (from older versions) move into everyone's
 * settings and leave the CSS, and profiles added since get the admin's own notes.
 */
internal suspend fun Jellyfin.tidySharedNotes() {
    if (!session.signedIn || !session.isAdmin) return
    val config = getObj("/System/Configuration/branding")
    val css = config.optString("CustomCss")
    val fromCss = mapOf(SharedNote.SEERR to SEERR_MARK.find(css)?.groupValues?.get(1),
        SharedNote.TAILSCALE to TAILSCALE_MARK.find(css)?.groupValues?.get(1))
    val mine = notesOf(session.userId)
    val values = SharedNote.ALL.associateWith { k -> mine.optString(k).ifBlank { null } ?: fromCss[k] }.filterValues { it != null }
    shareNotes(values)
    if (fromCss.values.any { it != null }) {
        config.put("CustomCss", css.replace(SEERR_MARK, "").replace(TAILSCALE_MARK, "").lines().filter { it.isNotBlank() }.joinToString("\n"))
        post("/System/Configuration/branding", config)
    }
}
