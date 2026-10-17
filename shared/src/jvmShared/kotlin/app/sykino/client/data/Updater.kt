// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONObject

/** In-app updates from Sykino's GitHub releases and the home update service on port 8097 (or <server>/web/sykino-app/). */
object Updater {
    const val PATH = "/web/sykino-app/"

    data class Update(val versionCode: Long, val versionName: String, val apkUrl: String, val notes: String, val sha256: String? = null,
                      /** The PC package's signature, which the password-free installer insists on. */
                      val sigUrl: String? = null)

    const val PORT = 8097

    /**
     * Releases on GitHub, where everyone without a home update service gets theirs. Asked as well as
     * the home service, not instead of it (see [check]). Same signature checks either way.
     */
    const val GITHUB = "https://github.com/Goodborn/Sykino/releases/latest/download/"
    const val GITHUB_ON = true

    /** The source asked before the home ones: GitHub (tests point this at a stand-in, jb.update.primary). */
    private fun primary(): String? = System.getProperty("jb.update.primary") ?: GITHUB.takeIf { GITHUB_ON }

    /** The service runs on the host, not in Jellyfin's container: try every server address, and localhost for local containers. */
    internal fun sources(session: Session): List<String> {
        val current = session.serverUrl
        val all = listOf(current) + session.addresses(session.serverId).filter { it != current }
        val hosts = all.mapNotNull { runCatching { java.net.URI(it).host }.getOrNull() }.toMutableList()
        if (all.any { Discovery.whereIs(it).let { w -> w == "Docker" || w == "Virtual machine" } }) hosts += "127.0.0.1"
        return listOfNotNull(primary()) + hosts.distinct().map { "http://$it:$PORT/" } + (current.trimEnd('/') + PATH)
    }

    /** A release as the update service lists it. */
    data class Release(val versionCode: Long, val versionName: String, val notes: String)

    /** This app's entry in version.json from the first update source that answers, or null. */
    private fun entry(api: Jellyfin, base: String, channel: String): JSONObject? = try {
        api.http.newCall(Request.Builder().url(base + "version.json").header("Cache-Control", "no-cache").build()).execute().use { res ->
            if (!res.isSuccessful) null
            // phones/TVs: the "app" entry, the PC app: "pc"
            else JSONObject(res.body.string()).optJSONObject(when (channel) { "android" -> "app"; "linux" -> "pc"; else -> channel })
        }
    } catch (_: Exception) { null }

    /** This build's release and the ones before it, newest first, [count] at most (About's latest changes). */
    suspend fun releases(api: Jellyfin, channel: String, installed: Long, count: Int = 2): List<Release> = withContext(Dispatchers.IO) {
        if (api.session.serverUrl.isEmpty()) return@withContext emptyList()
        for (base in sources(api.session)) {
            val o = entry(api, base, channel) ?: continue
            val h = o.optJSONArray("history") ?: return@withContext emptyList()
            return@withContext (0 until h.length()).map { h.getJSONObject(it) }
                .map { Release(it.optLong("versionCode"), it.optString("versionName"), it.optString("notes")) }
                .filter { it.versionCode <= installed && it.notes.isNotBlank() }.sortedByDescending { it.versionCode }.take(count)
        }
        emptyList()
    }

    /** True when the last check couldn't reach any update source. */
    var unreachable = false
        private set

    /**
     * [channel] picks the entry for this kind of app; [installed] is this build's number. GitHub and
     * the first home source that answers are both asked and the newer release wins, so neither can
     * hold the other back; a tie goes to the home one, which is closer.
     */
    suspend fun check(api: Jellyfin, channel: String, installed: Long, from: List<String>? = null): Update? = withContext(Dispatchers.IO) {
        unreachable = false
        if (api.session.serverUrl.isEmpty()) return@withContext null
        val primary = primary()
        var newest: Update? = null
        for (base in from ?: sources(api.session)) {
            val found = entry(api, base, channel)?.let { o ->
                Update(o.optLong("versionCode"), o.optString("versionName"), base + o.optString("apk", o.optString("file", "Sykino.apk")),
                    notesSince(o, installed), o.optString("sha256").ifEmpty { null }, o.optString("sig").ifEmpty { null }?.let { base + it })
            } ?: continue
            if (newest == null || found.versionCode >= newest.versionCode) newest = found
            if (base != primary) break
        }
        if (newest == null) unreachable = true
        newest?.takeIf { it.versionCode > installed }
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
            else (0 until h.length()).map { h.getJSONObject(it) }.filter { it.optLong("versionCode") > installed }.map { it.optString("notes") }
        // early releases wrote the generic line without a heading
        return all.flatMap { it.lines() }.map { it.trim() }.filter { it.isNotEmpty() }
            .map { if (it == "Stability and performance improvements.") "Tweak: Performance and stability improvements" else it }
            .distinct().joinToString("\n")
    }
}
