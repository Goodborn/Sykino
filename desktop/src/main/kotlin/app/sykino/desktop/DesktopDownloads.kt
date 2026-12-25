// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.desktop

import app.sykino.client.Prefs
import app.sykino.client.data.Download
import app.sykino.client.data.Downloads
import app.sykino.client.data.Item
import app.sykino.client.data.Jellyfin
import java.io.File
import java.io.RandomAccessFile
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Request
import app.sykino.json.JSONArray
import app.sykino.json.JSONObject

/**
 * Downloads on the PC: the original file, fetched in the background while Sykino is open, into [Os.offline]. One that
 * was cut off (the app closed, the connection dropped) carries on from where it stopped the next time Sykino starts.
 * The list and offline progress are kept in [prefs], like the phone's.
 */
class DesktopDownloads(private val prefs: Prefs) : Downloads {
    private val dir get() = Os.offline.apply { mkdirs() }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val running = ConcurrentHashMap<String, Job>()
    /** Bytes so far and in all, while downloading. */
    private val progress = ConcurrentHashMap<String, Pair<Long, Long>>()
    private val failed = ConcurrentHashMap.newKeySet<String>()
    /**
     * Two files come down at a time; the rest of a whole show or franchise waits its turn. All at once, twenty episodes
     * shared the connection (each crawling, none done for hours) and kept twenty server streams open.
     */
    private val turns = kotlinx.coroutines.sync.Semaphore(2)
    @Volatile private var api: Jellyfin? = null

    private data class Entry(val id: String, val file: String, val json: String, val poster: String?, val total: Long, val done: Boolean)

    @Volatile private var known: List<Entry>? = null

    private fun entries(): List<Entry> = known ?: runCatching {
        JSONArray(prefs.getString("index", "[]") ?: "[]").let { a ->
            (0 until a.length()).map { a.getJSONObject(it) }.map {
                Entry(it.getString("id"), it.getString("file"), it.getString("json"), it.optString("poster").ifEmpty { null },
                    it.optLong("total"), it.optBoolean("done"))
            }
        }
    }.getOrDefault(emptyList()).also { known = it }

    @Synchronized private fun save(list: List<Entry>) {
        known = list
        prefs.putString("index", JSONArray(list.map {
            JSONObject().put("id", it.id).put("file", it.file).put("json", it.json).put("poster", it.poster ?: "")
                .put("total", it.total).put("done", it.done)
        }).toString())
    }

    @Synchronized private fun update(id: String, change: (Entry) -> Entry) = save(entries().map { if (it.id == id) change(it) else it })

    override fun all(): List<Download> = entries().reversed().mapNotNull(::state)
    override fun get(itemId: String): Download? = entries().firstOrNull { it.id == itemId }?.let(::state)

    private fun state(e: Entry): Download? {
        val item = runCatching { Item.from(JSONObject(e.json)) }.getOrNull() ?: return null
        val f = File(e.file)
        if (e.done) return Download(item, 1f, done = f.exists(), failed = !f.exists(), bytes = f.length(), poster = e.poster?.takeIf { File(it).exists() })
        val (got, total) = progress[e.id] ?: (File(e.file + ".part").length() to e.total)
        return Download(item, if (total > 0) got.toFloat() / total else 0f, done = false, failed = e.id in failed && !running.containsKey(e.id),
            bytes = if (total > 0) total else got, poster = e.poster?.takeIf { File(it).exists() })
    }

    override suspend fun start(api: Jellyfin, item: Item): String? = withContext(Dispatchers.IO) {
        this@DesktopDownloads.api = api
        if (entries().any { it.id == item.id }) { resume(item.id); return@withContext null }
        if (!api.canDownload()) return@withContext "Downloads aren't allowed for this profile. An admin can turn them on in Server admin → People."
        val json = api.itemJson(item.id) ?: return@withContext "Can't reach the server."
        val src = app.sykino.client.data.Source.from(json.optJSONArray("MediaSources")?.optJSONObject(0) ?: JSONObject())
        val dir = dir
        // what the downloads still waiting or under way will take counts too (a whole show is asked for at once)
        val coming = entries().filter { !it.done }.sumOf { (it.total - File(it.file + ".part").length()).coerceAtLeast(0) }
        if (src.size > 0 && src.size + coming > dir.usableSpace - 2_000_000_000L) return@withContext "Not enough free space on this computer for it."
        val file = File(dir, "${item.id}.${src.container.substringBefore(',').ifEmpty { "mkv" }}")
        val poster = runCatching {
            val url = api.poster(item, 300) ?: return@runCatching null
            val out = File(dir, "${item.id}.jpg")
            app.sykino.sys.JvmHttp.client.newCall(Request.Builder().url(url).build()).execute().use { r -> if (!r.isSuccessful) null else out.also { it.writeBytes(r.body.bytes()) } }
        }.getOrNull()
        synchronized(this@DesktopDownloads) { save(entries() + Entry(item.id, file.path, json.toString(), poster?.path, src.size, false)) }
        resume(item.id)
        null
    }

    /** Fetches the rest of [id]'s file, from where the part already here ends. */
    @Synchronized private fun resume(id: String) {
        val api = api ?: return
        val e = entries().firstOrNull { it.id == id } ?: return
        if (e.done || running[id]?.isActive == true) return
        failed.remove(id)
        // kept before it starts, so a run that ends at once can't leave itself behind in the list
        val job = scope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
          turns.acquire()
          try {
            val part = File(e.file + ".part")
            var tries = 0
            while (isActive) {
                try {
                    // (a size that isn't this file's: from the start)
                    if (e.total > 0 && part.length() > e.total) part.delete()
                    val have = part.length()
                    var total = e.total
                    // all here already (Sykino closed just as it finished): only its name is left to give. Asked for the
                    // rest, a server says there is none, and the download never came to its end
                    if (total <= 0 || have < total) {
                    val req = Request.Builder().url("${api.session.serverUrl}/Items/$id/Download").header("Authorization", api.authHeader())
                        .apply { if (have > 0) header("Range", "bytes=$have-") }.build()
                    app.sykino.sys.JvmHttp.client.newBuilder().readTimeout(java.time.Duration.ofMinutes(2)).build().newCall(req).execute().use { r ->
                        if (r.code == 416) part.delete()
                        if (!r.isSuccessful && r.code != 206) throw java.io.IOException("HTTP ${r.code}")
                        // the server sent it all again (no part asked for, or it can't send parts): from the start
                        val from = if (r.code == 206) have else 0L
                        total = r.body.contentLength().let { if (it > 0) it + from else e.total }
                        if (total > 0 && total != e.total) update(id) { it.copy(total = total) }
                        RandomAccessFile(part, "rw").use { out ->
                            out.setLength(from); out.seek(from)
                            val buf = ByteArray(256 * 1024)
                            var got = from
                            r.body.byteStream().use { input ->
                                while (isActive) {
                                    val n = input.read(buf); if (n < 0) break
                                    out.write(buf, 0, n); got += n
                                    progress[id] = got to total
                                }
                            }
                        }
                    }
                    }
                    if (!isActive) break
                    // the server stopped sending before the end (a dropped connection can look like a finished file):
                    // carry on from there, rather than keeping a cut-off film as done
                    val size = part.length()
                    if (size == 0L || (total > 0 && size < total)) throw java.io.IOException("cut off at $size of $total")
                    val file = File(e.file)
                    if (!part.renameTo(file)) { part.copyTo(file, overwrite = true); part.delete() }
                    update(id) { it.copy(done = true) }
                    break
                } catch (x: Exception) {
                    if (!isActive) break
                    // a dropped connection: a few more tries, a while apart
                    if (++tries >= 5) { failed += id; break }
                    delay(5_000L * tries)
                }
            }
          } finally {
            turns.release()
            progress.remove(id)
            // only this run's own entry: deleted and started again meanwhile, the new run stays
            coroutineContext[Job]?.let { me -> running.remove(id, me) }
          }
        }
        running[id] = job
        job.start()
    }

    override fun remove(itemId: String) {
        running.remove(itemId)?.cancel()
        progress.remove(itemId); failed.remove(itemId)
        val e = entries().firstOrNull { it.id == itemId } ?: return
        File(e.file).delete(); File(e.file + ".part").delete(); e.poster?.let { File(it).delete() }
        synchronized(this) { save(entries().filter { it.id != itemId }) }
    }

    override fun file(itemId: String): String? =
        entries().firstOrNull { it.id == itemId && it.done }?.file?.takeIf { File(it).exists() }

    override fun rememberPosition(itemId: String, positionMs: Long, played: Boolean) =
        prefs.putString("pos-$itemId", "$positionMs|$played|pending")

    override fun position(itemId: String): Long? = prefs.getString("pos-$itemId", null)?.substringBefore('|')?.toLongOrNull()

    override suspend fun sync(api: Jellyfin) {
        this.api = api
        // downloads cut off last time carry on
        entries().filter { !it.done }.forEach { resume(it.id) }
        for (e in entries()) {
            val saved = prefs.getString("pos-${e.id}", null) ?: continue
            val parts = saved.split('|')
            if (parts.getOrNull(2) != "pending") continue
            if (api.saveProgress(e.id, parts[0].toLongOrNull() ?: continue, parts.getOrNull(1) == "true"))
                prefs.putString("pos-${e.id}", "${parts[0]}|${parts[1]}|sent")
        }
    }
}
