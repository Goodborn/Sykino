// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.sykino.json.JSONObject
import java.net.URLDecoder
import java.net.URLEncoder

/**
 * A TV (or PC) asking to be signed in by a phone, through Jellyfin's Quick Connect: it wants profile [userId]
 * ([userName]) on server [serverId], and shows [code]. Said on the Wi-Fi (so that profile's phones pop up), in its
 * QR code, and typed in by hand as a last way.
 */
data class TvAsk(val serverId: String, val userId: String, val userName: String, val code: String, val device: String) {
    /** The QR code's link: opens Sykino on a phone (its own scanner reads it too). */
    val link get() = "sykino://signin?s=${enc(serverId)}&u=${enc(userId)}&n=${enc(userName)}&c=${enc(code)}&d=${enc(device)}"

    /** The words said on the Wi-Fi with it. */
    val txt get() = mapOf("s" to serverId, "u" to userId, "n" to userName, "c" to code, "d" to device)

    companion object {
        /** The Wi-Fi announcement's kind, which phones listen for. */
        const val SERVICE = "_sykinosignin._tcp"

        private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

        fun parse(link: String): TvAsk? {
            // a link comes from outside (any web page or app can open one, a QR code can hold anything): one that's
            // too long or badly written is no ask, never an error (a broken "%" in it used to close the app)
            if (!link.startsWith("sykino://signin") || link.length > 2000) return null
            val q = runCatching {
                link.substringAfter('?', "").split('&').associate { it.substringBefore('=') to URLDecoder.decode(it.substringAfter('=', ""), "UTF-8") }
            }.getOrNull() ?: return null
            return of(q)
        }

        /** What the asking device says about itself, as plain short words: nothing that could pose as Sykino's own text. */
        private fun words(s: String?, max: Int) = s.orEmpty().filter { !it.isISOControl() }.trim().take(max)

        fun of(t: Map<String, String?>): TvAsk? {
            val code = t["c"]?.filter { it.isDigit() }?.takeIf { it.length in 4..12 } ?: return null
            return TvAsk(words(t["s"], 64), words(t["u"], 64), words(t["n"], 40), code, words(t["d"], 40).ifBlank { "A TV" })
        }
    }
}

/** Asks shown on a phone: heard on the Wi-Fi, scanned, or opened from a link (a camera app); one at a time. */
object TvAsks {
    var shown by mutableStateOf<TvAsk?>(null)
    /** Profile menu → Sign in a TV is open. */
    var signingIn by mutableStateOf(false)
    /** Codes already answered (or said no to), so the Wi-Fi doesn't bring them up again. */
    private val answered = mutableSetOf<String>()

    fun heard(a: TvAsk) { if (a.code !in answered && shown?.code != a.code) shown = a }
    fun done(a: TvAsk) { answered += a.code; if (shown?.code == a.code) shown = null }
}

/** Quick Connect is switched on in this Jellyfin (it's off on a new one). */
suspend fun Jellyfin.quickConnectOn(): Boolean =
    runCatching { call("GET", session.serverUrl + "/QuickConnect/Enabled").trim() == "true" }.getOrDefault(false)

private const val QC_PREFS = "/DisplayPreferences/sykino-quick-connect?userId=%s&client=sykino-quick-connect"

/**
 * An admin's app switches Quick Connect on, so TVs can be signed in with a phone (a new Jellyfin has it off). Once per
 * server: it's noted on the server for every admin, so one who turns it off again in Jellyfin keeps it off.
 */
suspend fun Jellyfin.switchQuickConnectOn() {
    if (!session.isAdmin) return
    val done = runCatching { getObj(QC_PREFS.format(session.userId)).optJSONObject("CustomPrefs")?.optString("switchedOn") == "true" }.getOrDefault(false)
    if (done) return
    runCatching {
        if (!quickConnectOn()) post("/System/Configuration", getObj("/System/Configuration").put("QuickConnectAvailable", true))
        saveForAdmins(QC_PREFS, "sykino-quick-connect", JSONObject().put("switchedOn", "true"))
    }
}

/** This screen's code and secret, from Jellyfin; null when Quick Connect is off or the server didn't answer. */
suspend fun Jellyfin.startQuickConnect(): Pair<String, String>? = runCatching {
    val o = JSONObject(call("POST", session.serverUrl + "/QuickConnect/Initiate"))
    o.getString("Code") to o.getString("Secret")
}.getOrNull()

/** A phone said yes to [secret]'s code (null: the server didn't answer, or the code ran out). */
suspend fun Jellyfin.quickConnectDone(secret: String): Boolean? = runCatching {
    JSONObject(call("GET", session.serverUrl + "/QuickConnect/Connect?Secret=$secret")).optBoolean("Authenticated")
}.getOrNull()

/** The phone's yes to a TV's [code], as the profile signed in here. Null when it went through, else what went wrong. */
suspend fun Jellyfin.letTvIn(code: String): String? = try {
    call("POST", session.serverUrl + "/QuickConnect/Authorize?Code=${code.filter { it.isDigit() }}&UserId=${session.userId}")
    null
} catch (e: ApiException) {
    if (e.status == 404) "No TV shows that code. Check it and try again." else if (e.status == 401 || e.status == 403) "Quick Connect is off on the server. Your Administrator's Sykino turns it on."
    else "The server said no (${e.status})."
} catch (e: Exception) {
    "Can't reach the server."
}

/** Takes away the Jellyfin key Keep server awake (now gone) was given, when it's there. Admins only. */
suspend fun Jellyfin.dropAwakeKey() {
    getObj("/Auth/Keys").optJSONArray("Items").objects().filter { it.optString("AppName") == "Sykino keep awake" }
        .forEach { call("DELETE", session.serverUrl + "/Auth/Keys/" + it.optString("AccessToken")) }
}
