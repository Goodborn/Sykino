// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.data

import app.sykino.sys.fmt
import app.sykino.json.JSONArray
import app.sykino.json.JSONObject

/**
 * Asking for films without typing anything, from any profile, the ones with no password too (the TV, a guest): Seerr
 * signs people in with their Jellyfin name and password, and a profile with none would have nothing to give it. So the
 * owner's Sykino gives every profile that may ask its own Seerr sign-in ([giveSeerrSignIns]): the person in Seerr, a
 * long random password only Sykino ever sees, kept in that profile's own settings on the server (Jellyfin lets only
 * that profile and admins read them). The profile's devices sign in with it by themselves ([Requests.seerr]). Its
 * requests still wait for the owner's yes, like anyone's. (Jellyfin can't say which profiles have no password: it
 * calls an empty one a password too, and trying one would count as a wrong sign-in, which locks a profile out.)
 */
private const val SIGN_IN_PREFS = "/DisplayPreferences/sykino-seerr?userId=%s&client=sykino-seerr"
private const val SIGN_IN_FIELD = "sykino.seerr"

/** This profile's own Seerr sign-in (email to password), when the owner's Sykino gave it one. */
suspend fun Jellyfin.seerrSignIn(userId: String = session.userId): Pair<String, String>? = runCatching {
    val o = JSONObject(getObj(SIGN_IN_PREFS.fmt(userId)).optJSONObject("CustomPrefs")?.optString(SIGN_IN_FIELD)?.ifBlank { null } ?: return null)
    o.optString("email").ifBlank { null }?.let { e -> o.optString("password").ifBlank { null }?.let { e to it } }
}.getOrNull()

private suspend fun Jellyfin.saveSeerrSignIn(userId: String, email: String, password: String) {
    val custom = JSONObject().put(SIGN_IN_FIELD, JSONObject().put("email", email).put("password", password).toString())
    post(SIGN_IN_PREFS.fmt(userId), JSONObject().put("Id", "sykino-seerr").put("Client", "sykino-seerr")
        .put("SortBy", "SortName").put("SortOrder", "Ascending").put("RememberIndexing", false).put("RememberSorting", false)
        .put("ShowBackdrop", true).put("ShowSidebar", false).put("ScrollDirection", "Horizontal").put("CustomPrefs", custom))
}

/**
 * Gives every profile that may ask for films (not an admin, not paused, Requests on) its own Seerr sign-in, and mends
 * one that stopped working (Seerr set up again, the person removed there). [seerr] is the owner's, with Seerr's key.
 * Safe to run any time: a sign-in that works is left as it is. Returns how many were given.
 */
suspend fun giveSeerrSignIns(api: Jellyfin, seerr: SeerrClient): Int {
    if (!api.session.isAdmin) return 0
    val users = api.getArr("/Users").objects().filter { u ->
        val p = u.optJSONObject("Policy") ?: JSONObject()
        !p.optBoolean("IsAdministrator") && !p.optBoolean("IsDisabled") &&
            Features.marker(Features.REQUESTS) !in p.optJSONArray("BlockedTags").strings()
    }
    if (users.isEmpty()) return 0
    // the sign-ins are email and password, which Seerr only takes with its own sign-in on (Sykino's setup turns it off)
    val public = seerr.obj("/api/v1/settings/public")
    if (!public.optBoolean("localLogin")) seerr.ok("POST", "/api/v1/settings/main", JSONObject().put("localLogin", true))
    var given = 0
    for (u in users) {
        val jellyfinId = u.optString("Id")
        // one that still signs in is kept
        val saved = api.seerrSignIn(jellyfinId)
        if (saved != null && SeerrClient(ServiceLink(Service.Seerr, seerr.link.url)).signInLocal(saved.first, saved.second)) continue
        val id = seerr.jellyfinUser(jellyfinId) ?: continue
        // the email is only a name to sign in with; nothing is ever sent to it
        val email = "${jellyfinId.take(12)}@sykino.local"
        val main = seerr.obj("/api/v1/user/$id/settings/main")
        if (main.optString("email") != email) seerr.ok("POST", "/api/v1/user/$id/settings/main", main.put("email", email))
        val password = AutomationStack.newPassword() + AutomationStack.newPassword()
        seerr.ok("POST", "/api/v1/user/$id/settings/password", JSONObject().put("newPassword", password).put("confirmPassword", password))
        api.saveSeerrSignIn(jellyfinId, email, password)
        given++
    }
    return given
}

/** Seerr's id for the person with this Jellyfin id, brought in from Jellyfin when Seerr doesn't have them yet. */
private suspend fun SeerrClient.jellyfinUser(jellyfinId: String): Int? {
    fun find(list: List<JSONObject>) = list.firstOrNull { it.optString("jellyfinUserId").replace("-", "").equals(jellyfinId.replace("-", ""), true) }?.optInt("id")
    find(obj("/api/v1/user?take=1000&skip=0").optJSONArray("results").objects())?.let { return it }
    runCatching { ok("POST", "/api/v1/user/import-from-jellyfin", JSONObject().put("jellyfinUserIds", JSONArray(listOf(jellyfinId)))) }
    return find(obj("/api/v1/user?take=1000&skip=0").optJSONArray("results").objects())
}
