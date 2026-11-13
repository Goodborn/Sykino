// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.data

import org.json.JSONObject

/**
 * Lines up a subtitle that's out of step with another one of the same film that's right (an English one that matches
 * the picture, say), without listening to the sound: the moments each line shows and goes are matched. Finds how far
 * it's off and whether it runs at another speed (a copy made for a 25 fps release played on a 23.976 one), then saves
 * the fixed copy on the server for everyone. Admins only (the server lets only them add and remove subtitles).
 */
object SubSync {
    data class Cue(val start: Long, val end: Long, val text: String)

    /** [target]'s times become `time * scale + offsetMs`; [match]: how much of the shorter one then lines up (0..1). */
    data class Fit(val scale: Double, val offsetMs: Long, val match: Double) {
        /** "2.3 s later", "1.0 s earlier and slower (25 → 23.976 fps)". */
        fun words(): String {
            val shift = when {
                kotlin.math.abs(offsetMs) < 50 -> null
                offsetMs > 0 -> "%.1f s later".format(java.util.Locale.ROOT, offsetMs / 1000.0)
                else -> "%.1f s earlier".format(java.util.Locale.ROOT, -offsetMs / 1000.0)
            }
            val speed = SPEEDS.firstOrNull { kotlin.math.abs(it.first - scale) < 1e-6 }?.second
            return listOfNotNull(shift, speed).joinToString(" and ").ifEmpty { "already in step" }
        }
    }

    /** The speed changes between the usual frame rates, and how they're said. */
    private val SPEEDS = listOf(
        1.0 to null,
        25.0 / 23.976 to "slower (25 → 23.976 fps)", 23.976 / 25.0 to "faster (23.976 → 25 fps)",
        24.0 / 23.976 to "slower (24 → 23.976 fps)", 23.976 / 24.0 to "faster (23.976 → 24 fps)",
        25.0 / 24.0 to "slower (25 → 24 fps)", 24.0 / 25.0 to "faster (24 → 25 fps)",
    )

    private val TIME = Regex("""(\d+):(\d{1,2}):(\d{1,2})[,.](\d{1,3})""")

    /** The lines of an SRT file, in time order (a byte order mark, \r\n and dots for commas are all fine). */
    fun parseSrt(text: String): List<Cue> {
        val out = ArrayList<Cue>()
        val blocks = text.removePrefix("﻿").replace("\r\n", "\n").replace('\r', '\n').split(Regex("\n\\s*\n"))
        for (b in blocks) {
            val lines = b.trim('\n').split('\n')
            val at = lines.indexOfFirst { "-->" in it }.takeIf { it >= 0 } ?: continue
            val (a, z) = lines[at].split("-->").map { it.trim() }.takeIf { it.size == 2 } ?: continue
            val start = ms(a) ?: continue
            val end = ms(z) ?: continue
            if (end <= start) continue
            out += Cue(start, end, lines.drop(at + 1).joinToString("\n"))
        }
        return out.sortedBy { it.start }
    }

    private fun ms(t: String): Long? = TIME.find(t)?.destructured?.let { (h, m, s, f) ->
        ((h.toLong() * 60 + m.toLong()) * 60 + s.toLong()) * 1000 + f.padEnd(3, '0').take(3).toLong()
    }

    private fun stamp(ms: Long): String {
        val t = ms.coerceAtLeast(0)
        return "%02d:%02d:%02d,%03d".format(java.util.Locale.ROOT, t / 3_600_000, t / 60_000 % 60, t / 1000 % 60, t % 1000)
    }

    fun toSrt(cues: List<Cue>): String = buildString {
        cues.forEachIndexed { i, c -> append(i + 1).append('\n').append(stamp(c.start)).append(" --> ").append(stamp(c.end)).append('\n').append(c.text).append("\n\n") }
    }

    fun retime(cues: List<Cue>, fit: Fit): List<Cue> =
        cues.map { c -> c.copy(start = (c.start * fit.scale + fit.offsetMs).toLong(), end = (c.end * fit.scale + fit.offsetMs).toLong()) }
            .filter { it.end > 0 }

    /** How long [target] (moved by [scale] and [off]) and [ref] show lines at the same time, in ms. */
    private fun overlap(ts: LongArray, te: LongArray, rs: LongArray, re: LongArray, scale: Double, off: Long): Long {
        var i = 0; var j = 0; var total = 0L
        while (i < ts.size && j < rs.size) {
            val a = (ts[i] * scale).toLong() + off; val b = (te[i] * scale).toLong() + off
            val lo = maxOf(a, rs[j]); val hi = minOf(b, re[j])
            if (hi > lo) total += hi - lo
            if (b < re[j]) i++ else j++
        }
        return total
    }

    /**
     * The best way to move [target] onto [ref]: each usual speed, every shift up to 5 minutes either way (a quarter
     * second apart), then the best ones to the hundredth of a second. Null when nothing lines up well enough to trust.
     */
    fun align(target: List<Cue>, ref: List<Cue>): Fit? {
        if (target.size < 10 || ref.size < 10) return null
        val ts = LongArray(target.size) { target[it].start }; val te = LongArray(target.size) { target[it].end }
        val rs = LongArray(ref.size) { ref[it].start }; val re = LongArray(ref.size) { ref[it].end }
        var best = Triple(1.0, 0L, -1L)
        for ((scale, _) in SPEEDS) {
            var top = 0L; var topOff = 0L
            var off = -300_000L
            while (off <= 300_000L) {
                val o = overlap(ts, te, rs, re, scale, off)
                if (o > top) { top = o; topOff = off }
                off += 250
            }
            var fine = topOff - 250
            while (fine <= topOff + 250) {
                val o = overlap(ts, te, rs, re, scale, fine)
                if (o > top) { top = o; topOff = fine }
                fine += 10
            }
            if (top > best.third) best = Triple(scale, topOff, top)
        }
        val shown = minOf(target.sumOf { ((it.end - it.start) * best.first).toLong() }, ref.sumOf { it.end - it.start })
        val match = if (shown > 0) best.third.toDouble() / shown else 0.0
        // fewer than a third of the lines' time lining up: these aren't the same film's subtitles, or too different
        return if (match < 0.33) null else Fit(best.first, best.second, match.coerceAtMost(1.0))
    }

    sealed interface Result {
        /** Saved on the server as its own subtitle, now stream [index]. */
        data class Saved(val index: Int, val fit: Fit) : Result
        data class Failed(val why: String) : Result
    }

    private val PICTURES = setOf("pgssub", "pgs", "hdmv_pgs_subtitle", "dvdsub", "dvd_subtitle", "dvbsub", "dvb_subtitle", "vobsub")

    /** Text subtitles only: pictures (Blu-ray, DVD) have no lines to read. */
    fun isText(s: Stream) = s.codec.lowercase() !in PICTURES

    private suspend fun streams(api: Jellyfin, itemId: String, sourceId: String): List<JSONObject> =
        api.getObj("/Items/$itemId?userId=${api.session.userId}&Fields=MediaSources").optJSONArray("MediaSources").objects()
            .let { l -> l.firstOrNull { it.optString("Id") == sourceId } ?: l.firstOrNull() }
            ?.optJSONArray("MediaStreams").objects().orEmpty().filter { it.optString("Type") == "Subtitle" }

    /**
     * Lines up subtitle [target] of [itemId] with [reference], saves the fixed copy on the server (same language and
     * flags) and, when [target] was a separate file there, removes that old copy. Waits for the server to list it.
     */
    suspend fun syncAndSave(api: Jellyfin, itemId: String, sourceId: String, target: Stream, reference: Stream): Result {
        fun srt(index: Int) = "/Videos/$itemId/$sourceId/Subtitles/$index/Stream.srt"
        val mine = runCatching { parseSrt(api.getText(srt(target.index))) }.getOrNull()
            ?: return Result.Failed("Couldn't read these subtitles from the server")
        val good = runCatching { parseSrt(api.getText(srt(reference.index))) }.getOrNull()
            ?: return Result.Failed("Couldn't read the subtitles to match")
        val fit = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { align(mine, good) }
            ?: return Result.Failed("These two don't line up well enough to trust. Try other subtitles to match")
        if (fit.scale == 1.0 && kotlin.math.abs(fit.offsetMs) < 50) return Result.Failed("They're already in step")
        val before = streams(api, itemId, sourceId)
        val oldPath = before.firstOrNull { it.optInt("Index") == target.index }?.takeIf { it.optBoolean("IsExternal") }?.optString("Path")
        val paths = before.mapNotNull { it.optString("Path").ifBlank { null } }.toSet()
        val data = java.util.Base64.getEncoder().encodeToString(toSrt(retime(mine, fit)).toByteArray(Charsets.UTF_8))
        runCatching {
            api.post("/Videos/$itemId/Subtitles", JSONObject().put("Language", target.language ?: "und").put("Format", "srt")
                .put("IsForced", target.isForced).put("IsHearingImpaired", false).put("Data", data))
        }.onFailure { return Result.Failed("The server didn't take the fixed copy (its films folder may be read-only)") }
        // the server takes a moment to read the new file in
        val lang = target.language ?: "und"
        fun JSONObject.isLang() = (optString("Language").ifBlank { null } ?: "und") == lang
        repeat(20) { look ->
            kotlinx.coroutines.delay(1_500)
            val now = runCatching { streams(api, itemId, sourceId) }.getOrNull() ?: return@repeat
            // a new file next to the film: the old separate file goes (one inside the film file can't be removed)
            val added = now.firstOrNull { it.optBoolean("IsExternal") && it.isLang() && it.optString("Path").let { p -> p.isNotBlank() && p !in paths } }
            if (added != null) {
                if (oldPath != null) now.firstOrNull { it.optString("Path") == oldPath }?.optInt("Index")?.let { old ->
                    runCatching { api.delete("/Videos/$itemId/Subtitles/$old") }
                }
                val index = runCatching { streams(api, itemId, sourceId) }.getOrNull()
                    ?.firstOrNull { it.optString("Path") == added.optString("Path") }?.optInt("Index") ?: added.optInt("Index")
                return Result.Saved(index, fit)
            }
            // written over the old file itself (it already had the name the server gives it): that one, read in again
            if (oldPath != null && look >= 3) now.firstOrNull { it.optString("Path") == oldPath }?.let { return Result.Saved(it.optInt("Index"), fit) }
        }
        return Result.Failed("Saved, but the server hasn't listed it yet. It shows next time the film is opened")
    }
}
