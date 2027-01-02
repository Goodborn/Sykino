// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.data

import app.sykino.client.Prefs
import app.sykino.json.JSONObject
import app.sykino.sys.fmt
import app.sykino.sys.nowMs
import kotlinx.coroutines.sync.withLock

/**
 * What this person has been told, read and cleared, the same on all their devices: kept in their own settings on the
 * server, with a copy here. Each device used to know only its own, so one cleared on the phone came up as new on the PC.
 */
object BellSync {
    /** How far along it is; further always wins. [Said]: a notification or card told them, so nothing else has to. */
    enum class Seen(internal val mark: Char) { Said('s'), Read('r'), Cleared('c') }

    private const val PREFS = "/DisplayPreferences/sykino-bell?userId=%s&client=sykino-bell"
    /** the newest so many are kept, far more than are ever said again */
    private const val KEEP = 500
    private val one = kotlinx.coroutines.sync.Mutex()

    private var syncedAt = 0L
    private var syncedFor = ""

    private class Entry(val seen: Seen, val at: Long)

    private fun key(owner: String) = "$owner|seen"

    private fun parse(raw: String?): Map<String, Entry> = raw?.takeIf { it.isNotBlank() }?.let {
        runCatching {
            val o = JSONObject(it)
            o.keys().asSequence().toList().mapNotNull { k ->
                val v = o.optString(k)
                val seen = Seen.entries.firstOrNull { s -> s.mark == v.firstOrNull() } ?: return@mapNotNull null
                k to Entry(seen, v.drop(1).toLongOrNull() ?: 0L)
            }.toMap()
        }.getOrNull()
    }.orEmpty()

    private fun words(all: Map<String, Entry>) = JSONObject().also { o -> all.forEach { (k, e) -> o.put(k, "${e.seen.mark}${e.at}") } }.toString()

    private fun merge(a: Map<String, Entry>, b: Map<String, Entry>): Map<String, Entry> {
        val out = a.toMutableMap()
        for ((k, e) in b) { val had = out[k]; if (had == null || e.seen > had.seen) out[k] = e }
        return if (out.size <= KEEP) out
            else out.entries.sortedWith(compareByDescending<Map.Entry<String, Entry>> { it.value.at }.thenBy { it.key }).take(KEEP).associate { it.key to it.value }
    }

    private fun here(prefs: Prefs, owner: String): Map<String, Entry> = parse(prefs.getString(key(owner), null))

    /** How far all of [stamps] are, or null when one of them wasn't said yet. */
    fun state(prefs: Prefs, owner: String, stamps: List<String>): Seen? {
        val all = here(prefs, owner)
        return stamps.map { all[it]?.seen ?: return null }.minOrNull()
    }

    internal fun mark(prefs: Prefs, owner: String, stamps: List<String>, how: Seen) {
        val now = nowMs() / 1000
        prefs.putString(key(owner), words(merge(here(prefs, owner), stamps.associateWith { Entry(how, now) })))
    }

    /**
     * Evens out this device and the server: what either knows, both do. Anything that didn't reach the server (no
     * connection, or another device saving at the same moment) goes along the next time. False when it couldn't be asked. Not again within [every] of the last one (0: now).
     */
    suspend fun sync(api: Jellyfin, prefs: Prefs, owner: String, every: Long = 0): Boolean = one.withLock {
        if (every > 0 && syncedFor == owner && nowMs() - syncedAt < every) return true
        runCatching {
            val path = PREFS.fmt(api.session.userId)
            val custom = try { api.getObj(path).optJSONObject("CustomPrefs") } catch (e: ApiException) { if (e.status == 404) null else throw e } ?: JSONObject()
            val there = parse(custom.optString("seen"))
            val old = Inbox.already(prefs, owner).mapValues { Entry(it.value, nowMs() / 1000) }
            val both = merge(merge(there, here(prefs, owner)), old)
            prefs.putString(key(owner), words(both))
            if (both.size != there.size || both.any { (k, e) -> there[k]?.seen != e.seen })
                api.post(path, JSONObject().put("Id", "sykino-bell").put("Client", "sykino-bell").put("ShowBackdrop", true)
                    .put("ShowSidebar", false).put("ScrollDirection", "Horizontal").put("CustomPrefs", custom.put("seen", words(both))))
            syncedAt = nowMs(); syncedFor = owner
            Inbox.follow(prefs, owner)
        }.isSuccess
    }
}
