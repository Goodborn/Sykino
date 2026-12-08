// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import app.sykino.client.data.Download
import app.sykino.client.data.Downloads
import app.sykino.client.data.Item
import app.sykino.client.data.Jellyfin
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import app.sykino.json.JSONArray
import app.sykino.json.JSONObject

/**
 * Downloads through Android's download manager: they carry on in the background, survive the app
 * closing, and show in the notification shade. Files live in the app's own folder (no storage
 * permission; removed with the app). The list and offline progress are kept in [prefs].
 */
class AndroidDownloads(private val context: Context, private val prefs: Prefs) : Downloads {
    private val dm = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
    /** The app's own downloads folder; null while the phone's storage isn't available (Android's download manager can only write there). */
    private val dir: File? get() = context.getExternalFilesDir("downloads")?.apply { mkdirs() }

    private data class Entry(val id: String, val dmId: Long, val file: String, val json: String, val poster: String?)

    // the list as last read or saved: every film's page asks whether it's downloaded as it opens (and the player as
    // it starts), and reading the whole list from its text each time (every download's details are in it) was work
    // on the thread that draws, in the very frame the page opens in
    @Volatile private var known: List<Entry>? = null

    private fun entries(): List<Entry> = known ?: runCatching {
        JSONArray(prefs.getString("index", "[]") ?: "[]").let { a ->
            (0 until a.length()).map { a.getJSONObject(it) }.map {
                Entry(it.getString("id"), it.getLong("dm"), it.getString("file"), it.getString("json"), it.optString("poster").ifEmpty { null })
            }
        }
    }.getOrDefault(emptyList()).also { known = it }

    private fun save(list: List<Entry>) {
        known = list
        prefs.putString("index", JSONArray(list.map {
            JSONObject().put("id", it.id).put("dm", it.dmId).put("file", it.file).put("json", it.json).put("poster", it.poster ?: "")
        }).toString())
    }

    override fun all(): List<Download> = entries().reversed().mapNotNull(::state)

    // one film asks the download manager about that film only (all() asked about every download, each time)
    override fun get(itemId: String): Download? = entries().firstOrNull { it.id == itemId }?.let(::state)

    /** Where a download is, from the download manager (or the file, when it has forgotten it). */
    private fun state(e: Entry): Download? {
        val item = runCatching { Item.from(JSONObject(e.json)) }.getOrNull() ?: return null
        var done = false; var failed = false; var progress = 0f; var bytes = 0L
        runCatching {
            dm.query(DownloadManager.Query().setFilterById(e.dmId)).use { c ->
                if (c.moveToFirst()) {
                    val status = c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
                    val got = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
                    val total = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES))
                    done = status == DownloadManager.STATUS_SUCCESSFUL
                    failed = status == DownloadManager.STATUS_FAILED
                    bytes = if (total > 0) total else got
                    progress = if (done) 1f else if (total > 0) got.toFloat() / total else 0f
                } else {
                    // the download manager forgot it (e.g. cleared): a file that's there is still good
                    done = File(e.file).exists(); failed = !done; progress = if (done) 1f else 0f; bytes = File(e.file).length()
                }
            }
        }
        return Download(item, progress, done, failed, bytes, e.poster?.takeIf { File(it).exists() })
    }

    override suspend fun start(api: Jellyfin, item: Item): String? = withContext(Dispatchers.IO) {
        if (entries().any { it.id == item.id }) return@withContext null
        if (!api.canDownload()) return@withContext "Downloads aren't allowed for this profile. An admin can turn them on in Server admin."
        val json = api.itemJson(item.id) ?: return@withContext "Can't reach the server."
        val dir = dir ?: return@withContext "This phone's storage isn't available right now."
        val src = app.sykino.client.data.Source.from(json.optJSONArray("MediaSources")?.optJSONObject(0) ?: JSONObject())
        // what the downloads still waiting or under way will take counts too (a whole show is asked for at once)
        val coming = entries().mapNotNull(::state).filter { !it.done && !it.failed }.sumOf { (it.bytes * (1f - it.progress)).toLong() }
        if (src.size > 0 && src.size + coming > dir.usableSpace - 500_000_000L) return@withContext "Not enough free space for this film."
        // Jellyfin names some kinds by all their names ("mov,mp4,m4a,…"): the first one makes the file's name
        val file = File(dir, "${item.id}.${src.container.substringBefore(',').ifEmpty { "mkv" }}")
        val request = DownloadManager.Request(Uri.parse("${api.session.serverUrl}/Items/${item.id}/Download"))
            .addRequestHeader("Authorization", api.authHeader())
            .setTitle(item.title)
            .setDescription("Sykino")
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setDestinationUri(Uri.fromFile(file))
        val dmId = runCatching { dm.enqueue(request) }.getOrElse { return@withContext "The download couldn't start." }
        // the poster, so the list looks right offline
        val poster = runCatching {
            val url = api.poster(item, 300) ?: return@runCatching null
            val out = File(dir, "${item.id}.jpg")
            app.sykino.sys.JvmHttp.client.newCall(Request.Builder().url(url).build()).execute().use { r -> if (!r.isSuccessful) null else out.also { it.writeBytes(r.body.bytes()) } }
        }.getOrNull()
        save(entries() + Entry(item.id, dmId, file.path, json.toString(), poster?.path))
        null
    }

    override fun remove(itemId: String) {
        val e = entries().firstOrNull { it.id == itemId } ?: return
        runCatching { dm.remove(e.dmId) }
        File(e.file).delete(); e.poster?.let { File(it).delete() }
        save(entries().filter { it.id != itemId })
    }

    override fun file(itemId: String): String? =
        entries().firstOrNull { it.id == itemId }?.takeIf { state(it)?.done == true }?.file
            ?.takeIf { File(it).exists() }?.let { Uri.fromFile(File(it)).toString() }

    override fun rememberPosition(itemId: String, positionMs: Long, played: Boolean) =
        prefs.putString("pos-$itemId", "$positionMs|$played|pending")

    override fun position(itemId: String): Long? = prefs.getString("pos-$itemId", null)?.substringBefore('|')?.toLongOrNull()

    override suspend fun sync(api: Jellyfin) {
        for (e in entries()) {
            val saved = prefs.getString("pos-${e.id}", null) ?: continue
            val parts = saved.split('|')
            if (parts.getOrNull(2) != "pending") continue
            if (api.saveProgress(e.id, parts[0].toLongOrNull() ?: continue, parts.getOrNull(1) == "true"))
                prefs.putString("pos-${e.id}", "${parts[0]}|${parts[1]}|sent")
        }
    }
}
