// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.data

import org.json.JSONObject

/**
 * Trakt through Jellyfin's own Trakt plugin, which runs inside Jellyfin (no other service to run, and Sykino needs no
 * Trakt account of its own). Once a profile is linked, what they watch in any app is sent to their Trakt account, and
 * what they watched elsewhere comes back as watched (the plugin's daily import). Off for everyone until the owner
 * links someone. Only admins may link (the plugin's rule), so it lives in Server admin: the owner starts it, and the
 * person types the code on trakt.tv/activate on any phone or computer.
 */
class Trakt(private val api: Jellyfin) {
    enum class State { NotInstalled, NeedsRestart, Ready }

    /** Whether the plugin is there and running. */
    suspend fun state(): State {
        val plugin = api.getArr("/Plugins").objects().firstOrNull { it.optString("Id").replace("-", "").equals(GUID.replace("-", ""), true) }
        if (plugin == null) return if (pendingRestart()) State.NeedsRestart else State.NotInstalled
        return if (plugin.optString("Status").equals("Active", true)) State.Ready else State.NeedsRestart
    }

    private suspend fun pendingRestart() = runCatching { api.getObj("/System/Info").optBoolean("HasPendingRestart") }.getOrDefault(false)

    /** Jellyfin can restart itself here (not every install can, a container without a restart rule for one). */
    suspend fun canRestart() = runCatching { api.getObj("/System/Info").optBoolean("CanSelfRestart") }.getOrDefault(false)

    /** Installs the plugin from Jellyfin's own plugin catalogue; it starts working after Jellyfin restarts. */
    suspend fun install() { api.post("/Packages/Installed/Trakt?assemblyGuid=$GUID", JSONObject()) }

    suspend fun restart() { api.post("/System/Restart", JSONObject()) }

    /** The profiles linked to a Trakt account (their Jellyfin ids, without dashes, lower case). */
    suspend fun linked(): Set<String> = api.getObj("/Plugins/$GUID/Configuration").optJSONArray("TraktUsers").objects()
        .filter { !it.optString("AccessToken").isNullOrBlank() && it.optString("AccessToken") != "null" }
        .map { it.optString("LinkedMbUserId").replace("-", "").lowercase() }.toSet()

    fun isLinked(linked: Set<String>, userId: String) = userId.replace("-", "").lowercase() in linked

    /** A code for [userId] to type on trakt.tv/activate; the plugin waits for it (about 10 minutes). */
    suspend fun code(userId: String): String =
        JSONObject(api.post("/Trakt/Users/$userId/Authorize", JSONObject())).optString("userCode").ifBlank { throw java.io.IOException("Trakt gave no code") }

    suspend fun unlink(userId: String) { api.post("/Trakt/Users/$userId/Deauthorize", JSONObject()) }

    companion object {
        /** The Trakt plugin in Jellyfin's catalogue. */
        const val GUID = "4fe3201e-d6ae-4f2e-8917-e12bda571281"
        const val ACTIVATE = "trakt.tv/activate"
    }
}
