// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONObject

/** In-app updates from Sykino's releases on GitHub. */
object Updater {
    data class Update(val versionCode: Long, val versionName: String, val apkUrl: String, val notes: String, val sha256: String? = null,
                      /** The PC package's signature, which the password-free installer insists on. */
                      val sigUrl: String? = null)

    /** The newest release's files. Same signature checks as ever before anything installs. */
    const val GITHUB = "https://github.com/Goodborn/Sykino/releases/latest/download/"

    /** Where releases come from: GitHub (tests point it at a stand-in, jb.update.source). */
    internal fun source(): String = System.getProperty("jb.update.source") ?: GITHUB

    /** A release as version.json lists it. */
    data class Release(val versionCode: Long, val versionName: String, val notes: String)

    /** This app's entry in the newest release's version.json, or null when GitHub can't be reached. */
    private fun entry(api: Jellyfin, channel: String): JSONObject? = try {
        api.http.newCall(Request.Builder().url(source() + "version.json").header("Cache-Control", "no-cache").build()).execute().use { res ->
            if (!res.isSuccessful) null
            // phones/TVs: the "app" entry, the PC app: "pc"
            else JSONObject(res.body.string()).optJSONObject(when (channel) { "android" -> "app"; "linux" -> "pc"; else -> channel })
        }
    } catch (_: Exception) { null }

    /** This build's release and the ones before it, newest first, [count] at most (About's latest changes). */
    suspend fun releases(api: Jellyfin, channel: String, installed: Long, count: Int = 2): List<Release> = withContext(Dispatchers.IO) {
        val h = entry(api, channel)?.optJSONArray("history") ?: return@withContext emptyList()
        (0 until h.length()).map { h.getJSONObject(it) }
            .map { Release(it.optLong("versionCode"), it.optString("versionName"), it.optString("notes")) }
            .filter { it.versionCode <= installed && it.notes.isNotBlank() }.sortedByDescending { it.versionCode }.take(count)
    }

    /** True when the last check couldn't reach GitHub. */
    var unreachable = false
        private set

    /** [channel] picks the entry for this kind of app; [installed] is this build's number. A newer release, or null. */
    suspend fun check(api: Jellyfin, channel: String, installed: Long): Update? = withContext(Dispatchers.IO) {
        val base = source()
        val o = entry(api, channel)
        unreachable = o == null
        o?.let {
            Update(it.optLong("versionCode"), it.optString("versionName"), base + it.optString("apk", it.optString("file", "Sykino.apk")),
                notesSince(it, installed), it.optString("sha256").ifEmpty { null }, it.optString("sig").ifEmpty { null }?.let { s -> base + s })
        }?.takeIf { it.versionCode > installed }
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
