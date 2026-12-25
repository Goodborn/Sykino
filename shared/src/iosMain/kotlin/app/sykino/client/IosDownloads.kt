// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import app.sykino.client.data.Download
import app.sykino.client.data.Downloads
import app.sykino.client.data.Item
import app.sykino.client.data.Jellyfin
import app.sykino.client.data.Source
import app.sykino.json.JSONArray
import app.sykino.json.JSONObject
import app.sykino.sys.Lock
import app.sykino.sys.locked
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath
import okio.buffer
import platform.Foundation.NSApplicationSupportDirectory
import platform.Foundation.NSNumber
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSURL
import platform.Foundation.NSURLIsExcludedFromBackupKey
import platform.Foundation.NSUserDomainMask

/**
 * Downloads on the iPhone, kept in Sykino's own storage (left out of iCloud backups). A file the iPhone plays as it is
 * (MP4 or MOV with H.264 or HEVC) comes down as the original; any other (MKV, AVI, other sound) is repackaged by the
 * server into an MP4 on the way, the picture copied as it is wherever it can be. Text subtitles come along as small
 * files of their own, so they show offline too. They download while Sykino is open, and one that was cut off carries
 * on the next time it's opened (an original from where it stopped, a repackaged one from the start).
 */
@OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)
class IosDownloads(private val prefs: Prefs) : Downloads {
    private val fs = FileSystem.SYSTEM
    private val dir: Path by lazy {
        val base = (NSSearchPathForDirectoriesInDomains(NSApplicationSupportDirectory, NSUserDomainMask, true).firstOrNull() as? String) ?: "/tmp"
        val d = "$base/offline".toPath()
        runCatching { fs.createDirectories(d) }
        runCatching { NSURL.fileURLWithPath(d.toString()).setResourceValue(NSNumber(bool = true), NSURLIsExcludedFromBackupKey, null) }
        d
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val lock = Lock()
    private val running = mutableMapOf<String, Job>()
    private val progress = mutableMapOf<String, Pair<Long, Long>>()
    private val failed = mutableSetOf<String>()
    private val turns = kotlinx.coroutines.sync.Semaphore(2)
    private var api: Jellyfin? = null

    private data class Entry(val id: String, val file: String, val json: String, val poster: String?, val total: Long, val done: Boolean,
                             /** Repackaged by the server (no resuming, and its size only known at the end). */
                             val remux: String? = null)

    private var known: List<Entry>? = null

    private fun entries(): List<Entry> = lock.locked {
        known ?: runCatching {
            JSONArray(prefs.getString("index", "[]") ?: "[]").let { a ->
                (0 until a.length()).map { a.getJSONObject(it) }.map {
                    Entry(it.getString("id"), it.getString("file"), it.getString("json"), it.optString("poster").ifEmpty { null },
                        it.optLong("total"), it.optBoolean("done"), it.optString("remux").ifEmpty { null })
                }
            }
        }.getOrDefault(emptyList()).also { known = it }
    }

    private fun save(list: List<Entry>) = lock.locked {
        known = list
        prefs.putString("index", JSONArray(list.map {
            JSONObject().put("id", it.id).put("file", it.file).put("json", it.json).put("poster", it.poster ?: "")
                .put("total", it.total).put("done", it.done).put("remux", it.remux ?: "")
        }).toString())
    }

    private fun update(id: String, change: (Entry) -> Entry) = lock.locked { save(entries().map { if (it.id == id) change(it) else it }) }

    private fun size(p: String): Long = runCatching { fs.metadataOrNull(p.toPath())?.size }.getOrNull() ?: 0L
    private fun exists(p: String) = runCatching { fs.exists(p.toPath()) }.getOrDefault(false)

    override fun all(): List<Download> = entries().reversed().mapNotNull(::state)
    override fun get(itemId: String): Download? = entries().firstOrNull { it.id == itemId }?.let(::state)

    private fun state(e: Entry): Download? {
        val item = runCatching { Item.from(JSONObject(e.json)) }.getOrNull() ?: return null
        val poster = e.poster?.takeIf(::exists)
        if (e.done) return Download(item, 1f, done = exists(e.file), failed = !exists(e.file), bytes = size(e.file), poster = poster)
        val (got, total) = lock.locked { progress[e.id] } ?: (size(e.file + ".part") to e.total)
        val share = if (total > 0) (got.toFloat() / total).coerceAtMost(if (e.remux != null) 0.99f else 1f) else 0f
        return Download(item, share, done = false, failed = lock.locked { e.id in failed && !running.containsKey(e.id) },
            bytes = if (total > 0) total else got, poster = poster)
    }

    override suspend fun start(api: Jellyfin, item: Item): String? = withContext(Dispatchers.Default) {
        this@IosDownloads.api = api
        if (entries().any { it.id == item.id }) { resume(item.id); return@withContext null }
        if (!api.canDownload()) return@withContext "Downloads aren't allowed for this profile. An admin can turn them on in Server admin → People."
        val json = api.itemJson(item.id) ?: return@withContext "Can't reach the server."
        val srcJson = json.optJSONArray("MediaSources")?.optJSONObject(0) ?: JSONObject()
        val src = Source.from(srcJson)
        val coming = entries().filter { !it.done }.sumOf { (it.total - size(it.file + ".part")).coerceAtLeast(0) }
        val free = app.sykino.sys.diskSpace(dir.toString()).first
        if (src.size > 0 && free > 0 && src.size + coming > free - 1_000_000_000L) return@withContext "Not enough free space on this phone for it."
        val asIs = IosCodecs.playsAsIs(src)
        val file = (dir / "${item.id}.${if (asIs) src.container.ifEmpty { "mp4" } else "mp4"}").toString()
        val remux = if (asIs) null else IosCodecs.remuxQuery(api, item.id, src)
        val poster = runCatching {
            val url = api.poster(item, 300) ?: return@runCatching null
            val res = api.http.get(url)
            if (!res.isSuccessful) null else (dir / "${item.id}.jpg").also { p -> fs.write(p) { write(res.bytes) } }.toString()
        }.getOrNull()
        // text subtitles beside it, each as its own small file (see [subtitle])
        for (s in src.subtitles.filter { IosCodecs.textSubtitle(it.codec) }) runCatching {
            val res = api.http.get("${api.session.serverUrl}/Videos/${item.id}/${src.id}/Subtitles/${s.index}/0/Stream.srt", mapOf("Authorization" to api.authHeader()))
            if (res.isSuccessful) fs.write(dir / "${item.id}.sub${s.index}.srt") { write(res.bytes) }
        }
        lock.locked { save(entries() + Entry(item.id, file, json.toString(), poster, src.size, false, remux)) }
        resume(item.id)
        null
    }

    /** A downloaded film's text subtitle track (Jellyfin's stream index), as SRT; null when it wasn't kept. */
    fun subtitle(itemId: String, index: Int): String? =
        (dir / "$itemId.sub$index.srt").let { p -> runCatching { fs.read(p) { readUtf8() } }.getOrNull() }

    private fun resume(id: String) = lock.locked {
        val api = api ?: return@locked
        val e = entries().firstOrNull { it.id == id } ?: return@locked
        if (e.done || running[id]?.isActive == true) return@locked
        failed.remove(id)
        val job = scope.launch(start = CoroutineStart.LAZY) {
            turns.acquire()
            try { fetch(api, e) } finally {
                turns.release()
                lock.locked {
                    progress.remove(id)
                    coroutineContext[Job]?.let { me -> if (running[id] === me) running.remove(id) }
                }
            }
        }
        running[id] = job
        job.start()
    }

    private suspend fun fetch(api: Jellyfin, e: Entry) {
        val id = e.id
        val part = (e.file + ".part").toPath()
        val http = api.http.withReadTimeout(120_000)
        var tries = 0
        while (true) {
            try {
                // a repackaged one can't carry on from the middle: it starts again
                if (e.remux != null && fs.exists(part)) fs.delete(part)
                // (a size that isn't this file's: from the start)
                if (e.total > 0 && size(part.toString()) > e.total) fs.delete(part)
                val have = if (fs.exists(part)) size(part.toString()) else 0L
                var total = e.total
                // all here already (Sykino closed just as it finished): only its name is left to give. Asked for the
                // rest, a server says there is none, and the download never came to its end
                if (e.remux != null || total <= 0 || have < total) {
                val url = if (e.remux != null) "${api.session.serverUrl}${e.remux}" else "${api.session.serverUrl}/Items/$id/Download"
                val headers = mutableMapOf("Authorization" to api.authHeader())
                if (have > 0) headers["Range"] = "bytes=$have-"
                var got = 0L
                var sink: okio.BufferedSink? = null
                try {
                    val res = http.stream(url, headers, onAnswer = { a ->
                        // the server sent it all again (it can't send parts): from the start
                        val from = if (a.code == 206) have else 0L
                        a.header("content-length")?.toLongOrNull()?.takeIf { it > 0 }?.let { total = it + from }
                        if (e.remux == null && total > 0 && total != e.total) update(id) { it.copy(total = total) }
                        sink = (if (from > 0) fs.appendingSink(part) else fs.sink(part)).buffer()
                        got = from
                    }) { buf, n ->
                        sink?.write(buf, 0, n)
                        got += n
                        lock.locked { progress[id] = got to total }
                        true
                    }
                    if (res.code == 416) runCatching { fs.delete(part) }
                    if (!res.isSuccessful) throw kotlinx.io.IOException("HTTP ${res.code}")
                } finally { runCatching { sink?.close() } }
                }
                // the server stopped before the end (a dropped connection can look like a finished file): carry on
                val now = size(part.toString())
                if (now == 0L || (e.remux == null && total > 0 && now < total)) throw kotlinx.io.IOException("cut off at $now of $total")
                runCatching { fs.delete(e.file.toPath()) }
                fs.atomicMove(part, e.file.toPath())
                update(id) { it.copy(done = true, total = now) }
                return
            } catch (x: kotlinx.coroutines.CancellationException) { throw x
            } catch (x: Exception) {
                println("download $id: ${x.message}")
                if (++tries >= 5) { lock.locked { failed += id }; return }
                delay(5_000L * tries)
            }
        }
    }

    override fun remove(itemId: String) {
        lock.locked {
            running.remove(itemId)?.cancel()
            progress.remove(itemId); failed.remove(itemId)
        }
        val e = entries().firstOrNull { it.id == itemId } ?: return
        runCatching { fs.delete(e.file.toPath()) }
        runCatching { fs.delete((e.file + ".part").toPath()) }
        e.poster?.let { runCatching { fs.delete(it.toPath()) } }
        runCatching { fs.list(dir).filter { it.name.startsWith("$itemId.sub") }.forEach { fs.delete(it) } }
        lock.locked { save(entries().filter { it.id != itemId }) }
    }

    override fun file(itemId: String): String? =
        entries().firstOrNull { it.id == itemId && it.done }?.file?.takeIf(::exists)

    override fun rememberPosition(itemId: String, positionMs: Long, played: Boolean) =
        prefs.putString("pos-$itemId", "$positionMs|$played|pending")

    override fun position(itemId: String): Long? = prefs.getString("pos-$itemId", null)?.substringBefore('|')?.toLongOrNull()

    override suspend fun sync(api: Jellyfin) {
        this.api = api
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
