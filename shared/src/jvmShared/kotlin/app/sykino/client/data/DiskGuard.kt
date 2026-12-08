// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.data

import app.sykino.sys.fmt
import app.sykino.sys.nowMs
import app.sykino.client.Prefs
import app.sykino.json.JSONObject

/**
 * The films' drive filling up, looked after from an admin's app (and an admin's phone in the background): below
 * [WARN] the admin is told and offered films everyone has finished to delete (never deleted by itself); below [PAUSE]
 * new downloads pause, until there's room again ([RESUME]) or the admin says "Keep downloading anyway". Only the
 * downloads this paused are started again; which ones is kept on the server, so any admin's device can start them
 * again (a phone that paused them may never open again).
 */
class DiskGuard(private val prefs: Prefs, serverId: String) {
    private val pausedKey = "disk-paused:$serverId"

    /** [free] bytes left; [paused]: downloads are held back for room; [keepGoing]: the admin said to download anyway. */
    data class State(val free: Long, val paused: Boolean, val keepGoing: Boolean, val quiet: Boolean = false) {
        /** Worth a card: little room left, and not on the day of first setup (pausing for room still works then). */
        val low get() = free < WARN && !quiet
    }

    /** Right after first setup nothing is warned about for a day; the person has just seen it all work. */
    private val quiet get() = nowMs() / 60_000 < prefs.getString(QUIET_UNTIL, null)?.toLongOrNull() ?: 0L

    /** One look: pauses or resumes downloads as the room says. Null when there's no automation or it can't be asked. */
    suspend fun look(api: Jellyfin): State? {
        if (!api.session.isAdmin) return null
        val board = Board(api.automationKeys() ?: return null)
        val free = board.freeBytes() ?: return null
        var keepGoing = api.keepDownloading()
        // room again: the next time it fills up it pauses again
        if (keepGoing && free >= RESUME) { runCatching { api.setKeepDownloading(false) }; keepGoing = false }
        // (kept on this device before: taken over by the server's list)
        val here = prefs.getStringSet(pausedKey)
        val mine = api.diskPaused() + here
        if (free < PAUSE && !keepGoing) {
            val running = board.transfers().filter { it.state == TransferState.Downloading || it.state == TransferState.Waiting }
            running.forEach { runCatching { board.pause(it) } }
            if (running.isNotEmpty() || here.isNotEmpty()) {
                api.setDiskPaused(mine + running.map { it.id })
                prefs.putStringSet(pausedKey, emptySet())
            }
            return State(free, true, false, quiet)
        }
        if (mine.isNotEmpty() && (free >= RESUME || keepGoing)) {
            board.transfers().filter { it.id in mine }.forEach { runCatching { board.resume(it) } }
            api.setDiskPaused(emptySet())
            prefs.putStringSet(pausedKey, emptySet())
        }
        return State(free, mine.isNotEmpty() && free < RESUME && !keepGoing, keepGoing, quiet)
    }

    companion object {
        const val GB = 1_000_000_000L
        // room for a few more films before downloads pause; 50 GB warned on a fresh PC with a small drive
        const val WARN = 30 * GB
        const val PAUSE = 20 * GB
        const val RESUME = 25 * GB
        /** In the "ready" prefs: the minute until which first setup asked for quiet. */
        const val QUIET_UNTIL = "quiet-until-minute"

        /** Called when first setup finishes: no warnings for the next day. */
        fun quietAfterSetup(prefs: Prefs) = prefs.putString(QUIET_UNTIL, (nowMs() / 60_000 + 24 * 60).toString())
    }
}

/** A film every profile that can see it has watched to the end, with the room it takes. */
data class DoneFilm(val id: String, val name: String, val year: Int?, val size: Long, val poster: String?)

/**
 * Films everyone has finished (each profile that can see one has watched it, and someone did), biggest first: the
 * ones offered for deleting when the drive fills up. Admins only.
 */
suspend fun Jellyfin.finishedByEveryone(): List<DoneFilm> {
    val users = getArr("/Users").objects().filter { it.optJSONObject("Policy")?.optBoolean("IsDisabled") != true }.map { it.getString("Id") }
    fun ids(o: JSONObject) = o.optJSONArray("Items").objects().map { it.getString("Id") }.toSet()
    val base = "/Items?IncludeItemTypes=Movie&Recursive=true&EnableImages=false&EnableUserData=false&Fields=&userId="
    val looks = users.map { u -> ids(getObj(base + u)) to ids(getObj(base + u + "&IsPlayed=true")) }
    // watched by someone, and by every profile that can see it
    val ids = looks.flatMap { it.second }.toSet().filter { f -> looks.all { (seen, played) -> f !in seen || f in played } }
    if (ids.isEmpty()) return emptyList()
    return ids.chunked(100).flatMap { part ->
        getObj("/Items?Ids=${part.joinToString(",")}&userId=${session.userId}&Fields=MediaSources,ProductionYear").optJSONArray("Items").objects()
    }.map { o ->
        val size = o.optJSONArray("MediaSources").objects().sumOf { it.optLong("Size") }
        val tag = o.optJSONObject("ImageTags")?.optString("Primary")?.ifEmpty { null }
        DoneFilm(o.getString("Id"), o.optString("Name"), o.optInt("ProductionYear").takeIf { it > 0 }, size, image(o.getString("Id"), "Primary", 200, tag))
    }.sortedByDescending { it.size }
}

private const val DISK_PREFS = "/DisplayPreferences/sykino-disk?userId=%s&client=sykino-disk"

/** An admin said "Keep downloading anyway": kept on the server for every admin, so their devices agree. */
suspend fun Jellyfin.keepDownloading(): Boolean =
    runCatching { getObj(DISK_PREFS.fmt(session.userId)).optJSONObject("CustomPrefs")?.optString("keepDownloading") == "true" }.getOrDefault(false)

suspend fun Jellyfin.setKeepDownloading(on: Boolean) = saveForAdmins(DISK_PREFS, "sykino-disk", JSONObject().put("keepDownloading", on.toString()))

private const val PAUSED_PREFS = "/DisplayPreferences/sykino-disk-paused?userId=%s&client=sykino-disk-paused"

/** The downloads paused for room, kept on the server for every admin (so whichever admin's device looks next resumes them). */
suspend fun Jellyfin.diskPaused(): Set<String> = runCatching {
    getObj(PAUSED_PREFS.fmt(session.userId)).optJSONObject("CustomPrefs")?.optString("paused").orEmpty()
        .split(',').filter { it.isNotBlank() }.toSet()
}.getOrDefault(emptySet())

suspend fun Jellyfin.setDiskPaused(ids: Set<String>) =
    saveForAdmins(PAUSED_PREFS, "sykino-disk-paused", JSONObject().put("paused", ids.toList().takeLast(500).joinToString(",")))

private const val MISSING_PREFS = "/DisplayPreferences/sykino-missing?userId=%s&client=sykino-missing"

/** What admins said Ignore to under Automation → Missing ("Radarr:603", "Sonarr:1234"), the same on every admin's device. */
suspend fun Jellyfin.missingIgnored(): Set<String> = runCatching {
    getObj(MISSING_PREFS.fmt(session.userId)).optJSONObject("CustomPrefs")?.optString("ignored").orEmpty()
        .split(',').filter { it.isNotBlank() }.toSet()
}.getOrDefault(emptySet())

suspend fun Jellyfin.setMissingIgnored(all: Set<String>) =
    saveForAdmins(MISSING_PREFS, "sykino-missing", JSONObject().put("ignored", all.toList().takeLast(2000).joinToString(",")))

/** Saves [custom] under the display preferences [path] ("…?userId=%s…") of every admin, so all their devices agree. */
internal suspend fun Jellyfin.saveForAdmins(path: String, id: String, custom: JSONObject) {
    val body = JSONObject().put("Id", id).put("Client", id)
        .put("SortBy", "SortName").put("SortOrder", "Ascending").put("RememberIndexing", false).put("RememberSorting", false)
        .put("ShowBackdrop", true).put("ShowSidebar", false).put("ScrollDirection", "Horizontal")
        .put("CustomPrefs", custom)
    val admins = runCatching {
        getArr("/Users").objects().filter { it.optJSONObject("Policy")?.optBoolean("IsAdministrator") == true }.map { it.optString("Id") }
    }.getOrDefault(emptyList())
    for (u in (listOf(session.userId) + admins).distinct()) post(path.format(u), body)
}

/** "42 GB", "1.2 TB". */
fun sizeWords(bytes: Long): String = when {
    bytes >= 1_000 * DiskGuard.GB -> "%.1f TB".fmt(bytes / 1e12)
    else -> "${bytes / DiskGuard.GB} GB"
}
