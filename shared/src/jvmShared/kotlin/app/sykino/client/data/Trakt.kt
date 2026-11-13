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

    /** The plugin's "import watched states from trakt.tv" task (it has no schedule of its own). */
    private suspend fun importTask(): JSONObject? = api.getArr("/ScheduledTasks").objects().firstOrNull { it.optString("Key") == IMPORT_KEY }

    /** Brings in what linked people watched elsewhere, now. */
    suspend fun importNow() { importTask()?.optString("Id")?.let { api.post("/ScheduledTasks/Running/$it", JSONObject()) } }

    /** The import runs every 6 hours (it has no schedule out of the box, so it would never run by itself). */
    suspend fun keepImporting() {
        val task = importTask() ?: return
        if (task.optJSONArray("Triggers")?.length() ?: 0 > 0) return
        val every = org.json.JSONArray().put(JSONObject().put("Type", "IntervalTrigger").put("IntervalTicks", 6L * 60 * 60 * 10_000_000))
        api.postArr("/ScheduledTasks/${task.optString("Id")}/Triggers", every)
    }

    private var importing = false

    /**
     * On the owner's Sykino (an admin), now and then: everyone may link Trakt from their own Settings. Tells each
     * profile Trakt is there, asks the plugin for a code for whoever asked ([TRAKT_LINK]), notices when they typed it
     * (then brings in their Trakt history at once), and unlinks whoever asked to stop.
     */
    suspend fun serve() {
        if (state() != State.Ready) return
        if (!importing) importing = runCatching { keepImporting() }.isSuccess
        val linked = linked()
        val users = api.getArr("/Users").objects().filter { it.optJSONObject("Policy")?.optBoolean("IsDisabled") != true }
        for (u in users) {
            val id = u.optString("Id").ifBlank { null } ?: continue
            if (api.customPref(TRAKT_ON, id) != "1") api.setCustomPref(TRAKT_ON, "1", id)
            val st = api.customPref(TRAKT_LINK, id)
            val on = isLinked(linked, id)
            when {
                st == "want" -> api.setCustomPref(TRAKT_LINK, "code:${code(id)}:${System.currentTimeMillis()}", id)
                st.startsWith("code:") -> when {
                    on -> { api.setCustomPref(TRAKT_LINK, "linked", id); runCatching { importNow() } }
                    // the plugin waits about 10 minutes for a code
                    System.currentTimeMillis() - (st.substringAfterLast(':').toLongOrNull() ?: 0L) > 11 * 60_000L -> api.setCustomPref(TRAKT_LINK, "expired", id)
                }
                st == "unlink" -> { if (on) unlink(id); api.setCustomPref(TRAKT_LINK, "", id) }
                // linked from Server admin: said in their Settings too
                on && st != "linked" -> { api.setCustomPref(TRAKT_LINK, "linked", id); runCatching { importNow() } }
                !on && st == "linked" -> api.setCustomPref(TRAKT_LINK, "", id)
            }
        }
    }

    companion object {
        /** The Trakt plugin in Jellyfin's catalogue. */
        const val GUID = "4fe3201e-d6ae-4f2e-8917-e12bda571281"
        const val ACTIVATE = "trakt.tv/activate"
        private const val IMPORT_KEY = "TraktSyncFromTraktTask"
    }
}
