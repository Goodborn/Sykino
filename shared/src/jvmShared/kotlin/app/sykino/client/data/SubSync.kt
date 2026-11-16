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

    /**
     * [target]'s times become `time * scale + offsetMs`; [match]: how much of the shorter one then lines up (0..1);
     * [tuned]: how many stretches of the film were then moved a little more on their own (a scene cut or added, a slow drift).
     */
    data class Fit(val scale: Double, val offsetMs: Long, val match: Double, val tuned: Int = 0) {
        /** "2.3 s later", "1.0 s earlier and slower (25 → 23.976 fps)". */
        fun words(): String {
            val shift = when {
                kotlin.math.abs(offsetMs) < 50 -> null
                offsetMs > 0 -> "%.1f s later".format(java.util.Locale.ROOT, offsetMs / 1000.0)
                else -> "%.1f s earlier".format(java.util.Locale.ROOT, -offsetMs / 1000.0)
            }
            val speed = SPEEDS.firstOrNull { kotlin.math.abs(it.first - scale) < 1e-6 }?.second
            val parts = if (tuned > 0) "fine-tuned in $tuned ${if (tuned == 1) "place" else "places"}" else null
            return listOfNotNull(shift, speed, parts).joinToString(" and ").ifEmpty { "already in step" }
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

    /** How much of [cues] (by time) [ref] also shows when they're moved by [delta], counting only [from] until [until]. */
    private fun localOverlap(cues: List<Cue>, from: Int, until: Int, rs: LongArray, re: LongArray, delta: Long): Long {
        if (from >= until) return 0
        // the first reference line still showing when the stretch starts
        var lo = 0; var hi = re.size
        val first = cues[from].start + delta
        while (lo < hi) { val mid = (lo + hi) ushr 1; if (re[mid] <= first) lo = mid + 1 else hi = mid }
        var i = from; var j = lo; var total = 0L
        while (i < until && j < rs.size) {
            val a = cues[i].start + delta; val b = cues[i].end + delta
            val l = maxOf(a, rs[j]); val h = minOf(b, re[j])
            if (h > l) total += h - l
            if (b < re[j]) i++ else j++
        }
        return total
    }

    /** The best shift up to [range] ms either way for [from] until [until] (a tenth of a second apart, then to 10 ms), and its share lined up. */
    private fun bestShift(cues: List<Cue>, from: Int, until: Int, rs: LongArray, re: LongArray, range: Long): Pair<Long, Double> {
        val shown = (from until until).sumOf { cues[it].end - cues[it].start }.coerceAtLeast(1)
        var top = localOverlap(cues, from, until, rs, re, 0); var at = 0L
        var d = -range
        while (d <= range) { val o = localOverlap(cues, from, until, rs, re, d); if (o > top) { top = o; at = d }; d += 100 }
        val coarse = at
        d = coarse - 100
        while (d <= coarse + 100) { val o = localOverlap(cues, from, until, rs, re, d); if (o > top) { top = o; at = d }; d += 10 }
        return at to top.toDouble() / shown
    }

    /**
     * [target] moved onto [ref]: the whole of it first ([align]), then every minute of the film on its own, a stretch
     * of five minutes around it shifted up to 30 s more, so subtitles made for a copy with a scene cut, added or a
     * slow drift line up all the way through, not only where the whole-film shift happens to fit. Each line takes
     * the shift of the stretches around it (the nearer one when a cut sits between them). Null when nothing lines up.
     */
    fun lineUp(target: List<Cue>, ref: List<Cue>): Pair<List<Cue>, Fit>? {
        val whole = align(target, ref) ?: return null
        val moved = retime(target, whole).sortedBy { it.start }
        if (moved.size < 10) return null
        val rs = LongArray(ref.size) { ref[it].start }; val re = LongArray(ref.size) { ref[it].end }
        // the stretches, a minute apart: their middle, and the shift that suits them (only those that line up well)
        data class Anchor(val at: Long, val shift: Long)
        val anchors = ArrayList<Anchor>()
        var t = moved.first().start
        val last = moved.last().end
        var a = 0; var b = 0
        while (t <= last) {
            while (a < moved.size && moved[a].start < t - 150_000) a++
            while (b < moved.size && moved[b].start < t + 150_000) b++
            if (b - a >= 8) {
                val here = localOverlap(moved, a, b, rs, re, 0).toDouble() / (a until b).sumOf { moved[it].end - moved[it].start }.coerceAtLeast(1)
                val (shift, share) = bestShift(moved, a, b, rs, re, 30_000)
                // a stretch with lines the other doesn't have (or a different translation's pacing): keeps what's around it
                if (share >= 0.35) anchors += Anchor(t, if (share > here + 0.03 && kotlin.math.abs(shift) >= 40) shift else 0L)
            }
            t += 60_000
        }
        if (anchors.isEmpty()) return moved to whole
        // one odd stretch between two that agree is noise, not a cut
        val smooth = anchors.mapIndexed { i, x ->
            if (i == 0 || i == anchors.lastIndex) x
            else x.copy(shift = listOf(anchors[i - 1].shift, x.shift, anchors[i + 1].shift).sorted()[1])
        }
        val starts = LongArray(smooth.size) { smooth[it].at }
        val out = moved.mapIndexed { i, c ->
            val k = java.util.Arrays.binarySearch(starts, c.start).let { if (it >= 0) it else -it - 1 }
            val shift = when {
                k <= 0 -> smooth.first().shift
                k >= smooth.size -> smooth.last().shift
                else -> {
                    val l = smooth[k - 1]; val r = smooth[k]
                    if (l.shift == r.shift) l.shift else {
                        // a cut between them jumps, a drift glides: whichever of the two (or between) fits the lines around
                        val f = (c.start - l.at).toDouble() / (r.at - l.at)
                        val glide = (l.shift + (r.shift - l.shift) * f).toLong()
                        val from = (i - 3).coerceAtLeast(0); val until = (i + 4).coerceAtMost(moved.size)
                        listOf(glide, l.shift, r.shift).maxBy { localOverlap(moved, from, until, rs, re, it) }
                    }
                }
            }
            if (shift == 0L) c else c.copy(start = c.start + shift, end = c.end + shift)
        }.filter { it.end > 0 }.sortedBy { it.start }
        val tuned = smooth.withIndex().count { (i, x) -> x.shift != 0L && (i == 0 || smooth[i - 1].shift == 0L || kotlin.math.abs(smooth[i - 1].shift - x.shift) >= 300) }
        val total = localOverlap(out, 0, out.size, rs, re, 0)
        val shown = minOf(out.sumOf { it.end - it.start }, ref.sumOf { it.end - it.start })
        val match = if (shown > 0) (total.toDouble() / shown).coerceAtMost(1.0) else whole.match
        return out to whole.copy(match = maxOf(match, whole.match).coerceAtMost(1.0), tuned = tuned)
    }

    /** English, said any of the ways servers say it. */
    fun isEnglish(s: Stream) = s.language?.lowercase()?.let { it == "eng" || it == "en" || it == "english" || it.startsWith("en-") } == true

    /**
     * The subtitles to line [target] up with: English, always, when there's one (the one inside the film file first,
     * since it came with the picture, then not forced and not for the hard of hearing); every other text one only
     * when [target] is the English or there's none.
     */
    fun references(target: Stream, subs: List<Stream>): List<Stream> {
        val others = subs.filter { it.index != target.index && isText(it) }
        if (isEnglish(target)) return others
        val english = others.filter(::isEnglish).sortedWith(compareBy<Stream>({ it.isForced }, { it.isExternal },
            { "sdh" in it.title.lowercase() || "hearing" in it.title.lowercase() }))
        return english.firstOrNull()?.let(::listOf) ?: others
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
        val (fixed, fit) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { lineUp(mine, good) }
            ?: return Result.Failed("These two don't line up well enough to trust. Try other subtitles to match")
        if (fit.scale == 1.0 && kotlin.math.abs(fit.offsetMs) < 50 && fit.tuned == 0) return Result.Failed("They're already in step")
        val before = streams(api, itemId, sourceId)
        val oldPath = before.firstOrNull { it.optInt("Index") == target.index }?.takeIf { it.optBoolean("IsExternal") }?.optString("Path")
        val paths = before.mapNotNull { it.optString("Path").ifBlank { null } }.toSet()
        val data = java.util.Base64.getEncoder().encodeToString(toSrt(fixed).toByteArray(Charsets.UTF_8))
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
