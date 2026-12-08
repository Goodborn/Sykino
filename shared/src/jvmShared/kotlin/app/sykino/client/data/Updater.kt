// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.data

import app.sykino.sys.sysProp
import app.sykino.sys.urlHost
import kotlinx.coroutines.IO
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import app.sykino.json.JSONObject

/** In-app updates from Sykino's GitHub releases and the home update service on port 8097 (or <server>/web/sykino-app/). */
object Updater {
    const val PATH = "/web/sykino-app/"

    data class Update(val versionCode: Long, val versionName: String, val apkUrl: String, val notes: String, val sha256: String? = null,
                      /** The PC package's signature, which the password-free installer insists on. */
                      val sigUrl: String? = null,
                      /** The same signature written into version.json itself (GitHub's releases, so they list no .sig files). */
                      val sigData: ByteArray? = null,
                      /** Android: the app's start-up profile for this build, per oldest Android it suits (see [Profile]). */
                      val profiles: List<Profile> = emptyList())

    /**
     * The profile Android compiles the app with when it's handed over with the update (a ".dm" file): without it a TV or
     * phone runs a freshly updated app on its slow, not yet compiled path until it happens to sit idle long enough,
     * and on a weak TV opening a film then froze for half a second. [sdk]: the oldest Android version it's for.
     */
    data class Profile(val sdk: Int, val url: String, val sha256: String)

    const val PORT = 8097

    /**
     * Releases on GitHub, where everyone without a home update service gets theirs. Asked as well as
     * the home service, not instead of it (see [check]). Same signature checks either way.
     */
    const val GITHUB = "https://github.com/Goodborn/Sykino/releases/latest/download/"
    /** Sykino Beta's: one pre-release tagged "beta" that each beta publish replaces (never "latest"). */
    const val GITHUB_BETA = "https://github.com/Goodborn/Sykino/releases/download/beta/"
    const val GITHUB_ON = true

    /** The source asked before the home ones: GitHub (tests point this at a stand-in, jb.update.primary). */
    private fun primary(beta: Boolean): String? =
        sysProp("jb.update.primary")?.let { if (beta) it + "beta/" else it } ?: (if (beta) GITHUB_BETA else GITHUB).takeIf { GITHUB_ON }

    /**
     * The service runs on the host, not in Jellyfin's container: try every server address, and localhost for local
     * containers. Sykino Beta ([beta]) looks in each one's beta/ folder.
     */
    internal fun sources(session: Session, beta: Boolean = false): List<String> {
        val current = session.serverUrl
        val all = listOf(current) + session.addresses(session.serverId).filter { it != current }
        val hosts = all.mapNotNull { urlHost(it) }.toMutableList()
        if (all.any { Discovery.whereIs(it).let { w -> w == "Docker" || w == "Virtual machine" } }) hosts += "127.0.0.1"
        val sub = if (beta) "beta/" else ""
        return listOfNotNull(primary(beta)) + hosts.distinct().map { "http://$it:$PORT/$sub" } + (current.trimEnd('/') + PATH + sub)
    }

    /** A release as the update service lists it. */
    data class Release(val versionCode: Long, val versionName: String, val notes: String)

    /** This app's entry in version.json from the first update source that answers, or null. */
    private fun entry(api: Jellyfin, base: String, channel: String): JSONObject? = try {
        // GitHub's releases list only the three downloads: what version.json says is in a comment in the release's notes
        val url = github(base) ?: (base + "version.json")
        api.http.newCall(Request.Builder().url(url).header("Cache-Control", "no-cache").build()).execute().use { res ->
            if (!res.isSuccessful) null
            else {
                val text = res.body.string()
                val v = if (github(base) == null) JSONObject(text)
                    else JSONObject(text).optString("body").let { NOTES_DATA.find(it)?.groupValues?.get(1) }?.let(::JSONObject) ?: return@use null
                // phones/TVs: the "app" entry, the PC app: "pc"
                v.optJSONObject(when (channel) { "android" -> "app"; "linux" -> "pc"; "linux-portable" -> "pcPortable"; else -> channel })
            }
        }
    } catch (_: Exception) { null }

    /** GitHub's API address of the release [base] downloads from, or null when [base] isn't GitHub's. */
    private fun github(base: String): String? = when (base) {
        GITHUB -> "https://api.github.com/repos/Goodborn/Sykino/releases/latest"
        GITHUB_BETA -> "https://api.github.com/repos/Goodborn/Sykino/releases/tags/beta"
        else -> null
    }

    /** version.json as tools/publish.sh writes it into a GitHub release's notes, hidden from the page. */
    private val NOTES_DATA = Regex("""<!-- sykino-update (\{.*?\}) -->""", RegexOption.DOT_MATCHES_ALL)

    /**
     * This version's release notes and the one before it, newest first (About's latest changes). They're built
     * into the app when it's published, so they only change with an update; a build of my own has none.
     */
    fun bundledReleases(): List<Release> = runCatching {
        val text = Updater::class.java.classLoader?.getResourceAsStream("sykino-notes.json")?.use { it.readBytes().decodeToString() }
            ?: return emptyList()
        val a = app.sykino.json.JSONArray(text)
        (0 until a.length()).map { a.getJSONObject(it) }.map { Release(0, it.optString("versionName"), it.optString("notes")) }.filter { it.notes.isNotBlank() }
    }.getOrDefault(emptyList())

    /** What a check found: a newer [update] or none, and whether any update source answered at all ([reached]). */
    data class Checked(val update: Update?, val reached: Boolean)

    /**
     * [channel] picks the entry for this kind of app; [installed] is this build's number; [beta]: Sykino Beta, which
     * only takes beta releases. GitHub and
     * the first home source that answers are both asked and the newer release wins, so neither can
     * hold the other back; a tie goes to the home one, which is closer.
     */
    suspend fun check(api: Jellyfin, channel: String, installed: Long, from: List<String>? = null, beta: Boolean = false): Update? =
        lookup(api, channel, installed, from, beta).update

    /**
     * [check], also saying whether anything answered. Each caller gets its own answer: the app's own check when it
     * wakes (often before the phone's VPN is back) used to overwrite About's, which then said it couldn't check.
     */
    suspend fun lookup(api: Jellyfin, channel: String, installed: Long, from: List<String>? = null, beta: Boolean = false): Checked = withContext(Dispatchers.IO) {
        if (api.session.serverUrl.isEmpty()) return@withContext Checked(null, false)
        val primary = primary(beta)
        var newest: Update? = null
        for (base in from ?: sources(api.session, beta)) {
            val found = entry(api, base, channel)?.let { o ->
                Update(o.optLong("versionCode"), o.optString("versionName"), base + o.optString("apk", o.optString("file", "Sykino.apk")),
                    notesSince(o, installed), o.optString("sha256").ifEmpty { null }, o.optString("sig").ifEmpty { null }?.let { base + it },
                    sigData = o.optString("sigData").ifEmpty { null }?.let { runCatching { java.util.Base64.getDecoder().decode(it) }.getOrNull() },
                    profiles = o.optJSONObject("dm")?.let { dm -> dm.keys().asSequence().mapNotNull { k ->
                        val p = dm.optJSONObject(k) ?: return@mapNotNull null
                        Profile(k.toIntOrNull() ?: return@mapNotNull null, base + p.optString("file"), p.optString("sha256"))
                    }.toList() }.orEmpty())
            } ?: continue
            if (newest == null || found.versionCode >= newest.versionCode) newest = found
            if (base != primary) break
        }
        Checked(newest?.takeIf { it.versionCode > installed }, newest != null)
    }

    /**
     * The notes this person should see: lines marked "Admin New: …" (admin-only changes, like a new
     * Server admin switch) go to admins only, without the marker. Nothing left for them? A plain line.
     */
    fun forAudience(notes: String, admin: Boolean): String {
        val lines = notes.lines().map { it.trim() }.filter { it.isNotEmpty() }
            .mapNotNull { if (it.startsWith("Admin ")) it.removePrefix("Admin ").takeIf { admin } else it }
        return lines.ifEmpty { listOf("Tweak: Performance and stability improvements") }.joinToString("\n")
    }

    /** Every release's notes newer than [installed], newest first, one line each, no repeats. */
    internal fun notesSince(o: JSONObject, installed: Long): String {
        val h = o.optJSONArray("history")
        val all = if (h == null) listOf(o.optString("notes"))
            else (0 until h.length()).map { h.getJSONObject(it) }.filter { it.optLong("versionCode") > installed }
                .sortedByDescending { it.optLong("versionCode") }.map { it.optString("notes") }
        // Something a newer release took out again isn't announced as new by an older one: "Removed: Trakt …" drops the
        // older lines about Trakt (someone updating over several versions was told to link an account that's gone).
        // It goes by what follows "Removed:" up to the first bracket or stop, when that's a short name (four words at
        // most): a whole sentence there names nothing to look for.
        val gone = mutableListOf<Regex>()
        val kept = all.flatMap { notes ->
            val lines = notes.lines().map { it.trim() }.filter { it.isNotEmpty() }
            val shown = lines.filter { l -> l.removePrefix("Admin ").startsWith("Removed:") || gone.none { it.containsMatchIn(l) } }
            lines.forEach { l ->
                val what = l.removePrefix("Admin ").takeIf { it.startsWith("Removed:") }?.removePrefix("Removed:")
                    ?.substringBefore('(')?.substringBefore(':')?.substringBefore(',')?.substringBefore('.')?.trim()
                if (what != null && what.length >= 4 && what.split(' ').size <= 4)
                    gone += Regex("\\b" + Regex.escape(what) + "\\b", RegexOption.IGNORE_CASE)
            }
            shown
        }
        // early releases wrote the generic line without a heading
        return kept
            .map { if (it == "Stability and performance improvements.") "Tweak: Performance and stability improvements" else it }
            .distinct().joinToString("\n")
    }
}
