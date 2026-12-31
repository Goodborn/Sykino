// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.data

import app.sykino.client.Prefs
import app.sykino.json.JSONArray
import app.sykino.json.JSONObject
import app.sykino.sys.fmt
import app.sykino.sys.nowMs
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Watch party chat kept friendly: who this profile blocked, whether it said yes to the chat's rules, and what it
 * reported. All of it is in the profile's own settings on the server, which only that profile and admins can read, so
 * every device agrees and an admin's Sykino finds the reports there and puts them in the bell.
 */
object ChatSafety {
    private const val PREFS = "/DisplayPreferences/sykino-chat?userId=%s&client=sykino-chat"
    private const val REPORTS_KEPT = 10
    private const val TEXT_MAX = 300
    private const val LOOK_BACK_MS = 30L * 24 * 60 * 60_000
    const val LOOK_EVERY_MS = 5 * 60_000L

    data class Mine(val blocked: Set<String>, val agreed: Boolean)

    private val lock = Mutex()

    private suspend fun read(api: Jellyfin, userId: String): JSONObject =
        api.getObj(PREFS.fmt(userId)).optJSONObject("CustomPrefs") ?: JSONObject()

    private fun list(s: String): JSONArray = runCatching { JSONArray(s) }.getOrNull() ?: JSONArray()

    /** What the signed-in profile set; throws when the server can't be asked. */
    suspend fun mine(api: Jellyfin): Mine = read(api, api.session.userId).let { p ->
        Mine(list(p.optString("blocked")).strings().toSet(), p.optString("agreed") == "1")
    }

    /** Changes the signed-in profile's note, one change at a time. False when it couldn't be read or saved. */
    private suspend fun change(api: Jellyfin, edit: (JSONObject) -> Unit): Boolean = lock.withLock {
        runCatching {
            val user = api.session.userId
            val p = read(api, user)
            edit(p)
            api.post(PREFS.fmt(user), JSONObject().put("Id", "sykino-chat").put("Client", "sykino-chat")
                .put("ShowBackdrop", true).put("ShowSidebar", false).put("ScrollDirection", "Horizontal").put("CustomPrefs", p))
        }.isSuccess
    }

    suspend fun agree(api: Jellyfin) = change(api) { it.put("agreed", "1") }

    suspend fun block(api: Jellyfin, who: String, on: Boolean) = change(api) { p ->
        val now = list(p.optString("blocked")).strings().toSet()
        p.put("blocked", JSONArray((if (on) now + who else now - who).toList()).toString())
    }

    /** Tells the server's owner what [who] wrote. */
    suspend fun report(api: Jellyfin, who: String, text: String) = change(api) { p ->
        val before = list(p.optString("reports")).objects()
        val all = before + JSONObject().put("who", who).put("text", text.take(TEXT_MAX)).put("at", nowMs())
        p.put("reports", JSONArray(all.takeLast(REPORTS_KEPT)).toString())
    }

    /** An admin's Sykino: reports from the last month this device didn't tell of yet go to the bell ([prefs], [owner]: see [Inbox]). */
    suspend fun tell(api: Jellyfin, prefs: Prefs, owner: String) {
        if (!api.session.isAdmin) return
        val key = "$owner|chat-reports-told"
        val told = EpisodeCheck.getList(prefs, key)
        val since = nowMs() - LOOK_BACK_MS
        val new = mutableListOf<String>()
        for (u in api.getArr("/Users").objects()) runCatching {
            for (r in list(read(api, u.optString("Id")).optString("reports")).objects()) {
                val stamp = "report:${u.optString("Id")}:${r.optLong("at")}"
                if (r.optLong("at") < since || stamp in told) continue
                Inbox.keep(prefs, owner, Inbox.Kind.Report, stamp,
                    "${u.optString("Name")} reported ${r.optString("who")} in a watch party: “${r.optString("text")}”")
                new += stamp
            }
        }
        if (new.isNotEmpty()) EpisodeCheck.putList(prefs, key, (told + new).takeLast(300))
    }
}
