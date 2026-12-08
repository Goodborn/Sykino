// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.data

import kotlin.concurrent.Volatile
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.sync.withPermit
import app.sykino.json.JSONArray
import app.sykino.json.JSONObject

/**
 * Playlists, as Jellyfin keeps them: a running order of films and episodes, each person's own, or shared with
 * others at home (who may then only watch it, or also change it). [mine]: this profile made it.
 */
data class Playlist(val id: String, val name: String, val count: Int, val mine: Boolean, val canEdit: Boolean, val item: Item)

/** One film or episode in a playlist; [entry] is the playlist's own id for it (the same film can be in twice). */
data class PlaylistEntry(val entry: String, val item: Item)

/** Someone a playlist is shared with; [canEdit]: they may add, remove and move things too. */
data class PlaylistShare(val userId: String, val canEdit: Boolean)

/** Every playlist this profile has or was given, by name. */
suspend fun Jellyfin.playlists(): List<Playlist> {
    val o = getObj("/Items?userId=${session.userId}&IncludeItemTypes=Playlist&Recursive=true&SortBy=SortName" +
        "&Fields=${Jellyfin.FIELDS}&EnableImageTypes=Primary,Backdrop,Thumb&ImageTypeLimit=1")
    // who made each and who may change it, asked for all of them together (one after another, thirty playlists
    // took thirty round trips before the page showed anything; a few at a time, so a big list doesn't flood the server)
    val gate = kotlinx.coroutines.sync.Semaphore(6)
    return kotlinx.coroutines.coroutineScope { o.optJSONArray("Items").objects().map { j -> async { gate.withPermit {
        val item = runCatching { Item.from(j) }.getOrNull() ?: return@withPermit null
        val info = runCatching { getObj("/Playlists/${item.id}") }.getOrNull()
        // the one who made it isn't among those it's shared with
        val share = info?.optJSONArray("Shares").objects().firstOrNull { it.optString("UserId").replace("-", "").equals(session.userId.replace("-", ""), true) }
        val mine = share == null
        val canEdit = mine || share?.optBoolean("CanEdit") == true
        Playlist(item.id, item.name, item.childCount ?: 0, mine, canEdit, item)
    } } }.awaitAll().filterNotNull() }
}

/** What's in playlist [id], in its order. */
suspend fun Jellyfin.playlistEntries(id: String): List<PlaylistEntry> =
    getObj("/Playlists/$id/Items?userId=${session.userId}&Fields=${Jellyfin.FIELDS},DateCreated&EnableImageTypes=Primary,Backdrop,Thumb&ImageTypeLimit=1")
        .optJSONArray("Items").objects().mapNotNull { j ->
            val item = runCatching { Item.from(j) }.getOrNull() ?: return@mapNotNull null
            PlaylistEntry(j.optString("PlaylistItemId").ifEmpty { item.id }, item)
        }

/** A new playlist called [name], with [itemIds] in it; its id. */
suspend fun Jellyfin.newPlaylist(name: String, itemIds: List<String>): String? = runCatching {
    // private until shared (Jellyfin opens a new one to everyone otherwise)
    JSONObject(post("/Playlists", JSONObject().put("Name", name).put("UserId", session.userId).put("MediaType", "Video")
        .put("IsPublic", false).put("Ids", JSONArray(itemIds)))).optString("Id").ifEmpty { null }
}.getOrNull()

suspend fun Jellyfin.addToPlaylist(id: String, itemIds: List<String>): Boolean = runCatching {
    call("POST", session.serverUrl + "/Playlists/$id/Items?ids=${itemIds.joinToString(",")}&userId=${session.userId}")
}.isSuccess

suspend fun Jellyfin.removeFromPlaylist(id: String, entries: List<String>): Boolean = runCatching {
    delete("/Playlists/$id/Items?entryIds=${entries.joinToString(",")}")
}.isSuccess

/** Moves [entry] to place [to] (0 = first). */
suspend fun Jellyfin.movePlaylistEntry(id: String, entry: String, to: Int): Boolean = runCatching {
    call("POST", session.serverUrl + "/Playlists/$id/Items/$entry/Move/$to")
}.isSuccess

suspend fun Jellyfin.renamePlaylist(id: String, name: String): Boolean = runCatching {
    post("/Playlists/$id", JSONObject().put("Name", name))
}.isSuccess

/** The whole playlist goes (the films stay on the server). */
suspend fun Jellyfin.deletePlaylist(id: String): Boolean = runCatching { delete("/Items/$id") }.isSuccess

/** Who playlist [id] is shared with. */
suspend fun Jellyfin.playlistShares(id: String): List<PlaylistShare> = runCatching {
    getArr("/Playlists/$id/Users").objects().map { PlaylistShare(it.optString("UserId"), it.optBoolean("CanEdit")) }
}.getOrDefault(emptyList())

/**
 * Shares playlist [id] with [userId] ([canEdit]: they may change it too), or stops sharing it ([share] false). Sent as
 * the whole list of who it's shared with: Jellyfin 12 only takes a new person that way (its call for one person
 * changes someone already there, and answers 500 for anyone new).
 */
suspend fun Jellyfin.sharePlaylist(id: String, userId: String, share: Boolean, canEdit: Boolean = false): Boolean = runCatching {
    fun same(a: String) = a.replace("-", "").equals(userId.replace("-", ""), true)
    val others = getObj("/Playlists/$id").optJSONArray("Shares").objects().filter { !same(it.optString("UserId")) }
        .map { JSONObject().put("UserId", it.optString("UserId")).put("CanEdit", it.optBoolean("CanEdit")) }
    val users = if (share) others + JSONObject().put("UserId", userId).put("CanEdit", canEdit) else others
    post("/Playlists/$id", JSONObject().put("Users", JSONArray(users)))
}.isSuccess

/**
 * The running order the player is going through: a playlist started with Play, so each film or episode is followed
 * by the next one in it, not the show's next episode or the collection's next film. Cleared when the player closes.
 */
object PlayQueue {
    @Volatile var items: List<Item> = emptyList(); private set

    fun start(list: List<Item>) { items = list }
    fun clear() { items = emptyList() }

    /** What comes after [itemId] in the playlist playing, if it's in one. */
    fun after(itemId: String): Item? {
        val i = items.indexOfFirst { it.id == itemId }
        return if (i < 0) null else items.getOrNull(i + 1)
    }
}
