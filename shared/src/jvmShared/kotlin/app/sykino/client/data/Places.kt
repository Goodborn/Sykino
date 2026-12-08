// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.data

import app.sykino.json.JSONObject
import kotlin.math.abs

/**
 * A folder of one of Jellyfin's film (or show) libraries that a yes can send a request into: [folder] as Jellyfin
 * has it (what the owner added), [arrPath] the same folder as Radarr or Sonarr sees it (their container can call
 * it something else), [inArr] whether it's one of their folders already, [free] bytes left on its drive.
 */
data class Place(val library: String, val folder: String, val arrPath: String, val inArr: Boolean, val free: Long?)

/**
 * Jellyfin's [tv] (or film) library folders that [arr] can reach, each matched to its own path for it. Matched by,
 * in turn: the same path; the Jellyfin path mapping set on its Jellyfin notification; the same folder name on a
 * drive with the same free space; and last the very path, when it can see it but hasn't got it as a folder yet.
 * Folders it can't reach aren't offered.
 */
suspend fun places(api: Jellyfin, arr: ArrClient, tv: Boolean): List<Place> {
    val kind = if (tv) "tvshows" else "movies"
    val libs = api.getArr("/Library/VirtualFolders").objects().filter { it.optString("CollectionType") == kind }
    val roots = arr.rootFolders().filter { it.reachable }
    // where Radarr tells Jellyfin a new film is: its own path (from) is Jellyfin's (to)
    val maps = runCatching { arr.arr("${arr.api}/notification").objects() }.getOrDefault(emptyList())
        .filter { it.optString("implementation") == "MediaBrowser" }
        .mapNotNull { n -> val f = n.optJSONArray("fields").objects().associate { it.optString("name") to it.optString("value") }
            val from = f["mapFrom"].orEmpty(); val to = f["mapTo"].orEmpty()
            if (from.isBlank() || to.isBlank()) null else from to to }
    // Jellyfin 10.11+ says how much room each folder's drive has
    val room = runCatching { api.getObj("/System/Info/Storage").optJSONArray("Libraries").objects()
        .flatMap { it.optJSONArray("Folders").objects() }.associate { clean(it.optString("Path")) to it.optLong("FreeSpace") } }
        .getOrDefault(emptyMap())
    return libs.flatMap { lib -> lib.optJSONArray("Locations").strings().map { lib.optString("Name") to it } }.mapNotNull { (library, folder) ->
        val free = room[clean(folder)]
        val root = matchRoot(folder, roots, maps, free)
        val path = root?.path ?: maps.firstNotNullOfOrNull { (from, to) -> under(folder, to)?.let { clean(from) + it } }?.takeIf { arr.sees(it) }
            ?: folder.takeIf { arr.sees(it) }
        path?.let { Place(library, folder, it, root != null, root?.free?.takeIf { f -> f > 0 } ?: free) }
    }
}

/** Radarr's or Sonarr's own folder that is Jellyfin's [folder], or null. */
internal fun matchRoot(folder: String, roots: List<RootFolder>, maps: List<Pair<String, String>>, free: Long?): RootFolder? {
    roots.firstOrNull { clean(it.path) == clean(folder) }?.let { return it }
    for ((from, to) in maps) under(folder, to)?.let { rest -> roots.firstOrNull { clean(it.path) == clean(from) + rest }?.let { r -> return r } }
    // same name, and the same drive by its free space (read moments apart, so within a gigabyte)
    if (free != null && free > 0) roots.firstOrNull {
        name(it.path).equals(name(folder), ignoreCase = true) && it.free > 0 && abs(it.free - free) < 1_000_000_000
    }?.let { return it }
    return null
}

/** The rest of [path] below [base] ("" for the folder itself, "/Films" below it), or null when it isn't in there. */
private fun under(path: String, base: String): String? {
    val p = clean(path); val b = clean(base)
    return when { p == b -> ""; p.startsWith("$b/") -> p.removePrefix(b); else -> null }
}

private fun clean(p: String) = p.trimEnd('/', '\\').ifEmpty { "/" }
private fun name(p: String) = clean(p).substringAfterLast('/').substringAfterLast('\\')

/** Whether the service's container can see the folder [path]: it's listed in its parent. */
private suspend fun ArrClient.sees(path: String): Boolean = runCatching {
    val parent = clean(path).substringBeforeLast('/').ifEmpty { "/" }
    obj("$api/filesystem?path=${ServiceHttp.enc(if (parent.endsWith("/")) parent else "$parent/")}&includeFiles=false").optJSONArray("directories").objects()
        .any { clean(it.optString("path")) == clean(path) }
}.getOrDefault(false)

/** Puts [place] among the service's folders when it isn't yet, so a request can be sent there. */
suspend fun ArrClient.keep(place: Place) {
    if (!place.inArr && rootFolders().none { clean(it.path) == clean(place.arrPath) })
        ok("POST", "$api/rootfolder", JSONObject().put("path", place.arrPath))
}
