// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.data

import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import app.sykino.json.JSONObject

/**
 * What film a file or folder name means, however it's written: "The.Matrix.1999.REMASTERED.2160p.UHD.BluRay.x265-GRP",
 * "The Lord of the Rings- The Two Towers Extended 4K 2002.mkv"… The release words (quality, source, codecs, sound,
 * cut) and the group go, a hyphen before a subtitle becomes a colon, and the year is found where it is.
 */
object FilmName {
    /** A name to search for, with its year when the name had one. */
    data class Guess(val name: String, val year: Int?)

    private val video = Regex("""\.(mkv|mp4|m4v|avi|mov|wmv|ts|m2ts|mts|webm|mpe?g|iso|flv|ogm|divx|3gp|strm)$""", RegexOption.IGNORE_CASE)

    // words that only release names carry; none of them starts a real title on its own
    private val tags = Regex(
        """(?<![\p{L}\p{N}])(2160p|1440p|1080[pi]|720p|576p|480p|4k|8k|uhd|ultra ?hd|hdr10\+?|hdr|dv|dovi|dolby ?vision|""" +
            """blu-?ray|bdrip|brrip|bdremux|remux|web-?dl|webrip|web-?rip|hdtv|dvdrip|dvd ?scr|hdrip|hdcam|camrip|""" +
            """x26[45]|h\.?26[45]|hevc|avc|xvid|divx|av1|vp9|truehd|atmos|dts(?:-?hd)?(?: ?ma)?|ddp?\+?(?: ?[257]\.1)?|eac3|e?ac-?3|aac|flac|opus|lpcm|""" +
            """[257]\.1|10-?bit|8-?bit|extended(?: cut| edition)?|unrated|remastered|director'?s ?cut|theatrical(?: cut)?|imax|""" +
            """criterion|proper|repack|internal|limited|multi-?subs?|dual ?audio|hc|hardsub|subbed|dubbed)(?![\p{L}\p{N}])""",
        RegexOption.IGNORE_CASE)
    private val year = Regex("""(?<![\p{L}\p{N}])(19\d\d|20\d\d)(?![\p{L}\p{N}])""")
    private val trailingTag = Regex("""(?:[\s:,\-]+(?:${tags.pattern}))+[\s:,\-]*$""", RegexOption.IGNORE_CASE)

    /** True when [name] looks like a file's name rather than a film's title (release words, or the year in it). */
    fun messy(name: String): Boolean = tags.containsMatchIn(name) || '_' in name || (' ' !in name.trim() && '.' in name) ||
        year.findAll(name).any { it.range.first > 0 }

    /**
     * Names to try for [raw] (a file name, a folder name or a whole path), most likely first. More than one when the
     * name could be read two ways ("Blade Runner 2049": the film, or Blade Runner from 2049).
     */
    fun guesses(raw: String): List<Guess> {
        var s = raw.trimEnd('/', '\\').substringAfterLast('/').substringAfterLast('\\').replace(video, "")
        // dots and underscores between words (but not "7.1" or "Mr. Smith" in a name written with spaces)
        if (' ' !in s.trim() || s.count { it == '.' } >= 3) s = s.replace(Regex("""(?<!\d)\.|\.(?!\d)"""), " ")
        s = s.replace('_', ' ')
        // a group or site in brackets at either end, "[YTS.MX]", "{tmdb-603}"
        s = s.replace(Regex("""^\s*\[[^\]]*]\s*"""), "").replace(Regex("""\{[^}]*}"""), " ")
        s = s.replace(Regex("""\s+"""), " ").trim()

        val firstTag = tags.find(s)?.range?.first
        // the year: the last one before the release words, never the first word ("1917", "2001: A Space Odyssey")
        val years = year.findAll(s).filter { it.range.first > 0 }.toList()
        val y = years.lastOrNull { firstTag == null || it.range.first < firstTag } ?: years.firstOrNull()

        val out = mutableListOf<Guess>()
        fun add(name: String, yr: Int?) {
            val n = tidy(name)
            if (n.length >= 1 && n.any { it.isLetterOrDigit() } && out.none { it.name.equals(n, true) && it.year == yr }) out += Guess(n, yr)
        }
        if (y != null) {
            add(s.substring(0, y.range.first), y.value.toInt())
            // the "year" may be part of the title: "Blade Runner 2049", "Ocean's 2000" when there's nothing else
            if (years.size == 1 && !Regex("""[(\[]\s*${y.value}""").containsMatchIn(s)) add(s.substring(0, y.range.last + 1), null)
        }
        if (firstTag != null) add(s.substring(0, firstTag), y?.value?.toInt()?.takeIf { y.range.first > firstTag })
        if (y == null && firstTag == null) add(s, null)
        return out
    }

    /** The most likely [guesses]. */
    fun clean(raw: String): Guess = guesses(raw).firstOrNull() ?: Guess(raw.trim(), null)

    private fun tidy(name: String): String {
        var n = name.replace(Regex("""[\[\](){}]"""), " ")
        // "The Hobbit- An Unexpected Journey", "Alien - Covenant": a subtitle after a hyphen (not "Spider-Man")
        n = n.replace(Regex("""\s*(?<=\S)-\s+|\s+-\s*"""), ": ")
        n = n.replace(Regex("""\s+"""), " ").trim()
        // release words left at the end ("… Fellowship of the Ring Extended", "… King Extended 4K")
        repeat(4) { n = n.replace(trailingTag, "").trim() }
        return n.trim(' ', ':', '-', ',', '.').replace(Regex("""\s+:"""), ":")
    }
}

/**
 * Which of the online databases' answers is the film: the name close to the guess, the year the same, the film
 * itself rather than its "Making of", "Beyond the Movie" or "Special Extended Edition Scenes".
 */
object FilmPick {
    private val bonus = Regex(
        """(?i)\b(making of|behind the scenes|beyond the movie|on the set|featurette|extended edition scenes|deleted scenes|scenes|appendices|""" +
            """documentary|bonus|special features|interviews?|reunion|commentary|featuring|that's what i'm tolkien|look inside|the story of)\b""")

    private fun words(s: String): Set<String> =
        s.lowercase().replace('&', ' ').replace(Regex("""[^\p{L}\p{N}]+"""), " ").trim().split(' ').filter { it.isNotEmpty() }.toSet()

    /** How sure (about 0..1.3): over [SURE] is safe to put on a film without asking. */
    fun score(guess: FilmName.Guess, name: String, year: Int?, rank: Int, fromTmdb: Boolean): Double {
        val a = words(guess.name); val b = words(name)
        if (a.isEmpty() || b.isEmpty()) return 0.0
        var s = 2.0 * a.intersect(b).size / (a.size + b.size)
        if (guess.year != null && year != null) s += when (kotlin.math.abs(guess.year - year)) { 0 -> 0.15; 1 -> 0.05; else -> -0.4 }
        s += when (rank) { 0 -> 0.08; 1 -> 0.03; else -> 0.0 }
        if (fromTmdb) s += 0.04
        if (bonus.containsMatchIn(name) && !bonus.containsMatchIn(guess.name)) s -= 0.6
        return s
    }

    const val SURE = 0.82

    /** [found] best first (for a list to pick from). */
    fun <T> rank(guess: FilmName.Guess, found: List<T>, name: (T) -> String, year: (T) -> Int?, tmdb: (T) -> Boolean): List<T> =
        found.withIndex().sortedByDescending { (i, m) -> score(guess, name(m), year(m), i, tmdb(m)) }.map { it.value }

    /** The one to put on the film without asking, or null when none is close enough. */
    fun <T> best(guess: FilmName.Guess, found: List<T>, name: (T) -> String, year: (T) -> Int?, tmdb: (T) -> Boolean): Pair<T, Double>? =
        found.withIndex().map { (i, m) -> m to score(guess, name(m), year(m), i, tmdb(m)) }.maxByOrNull { it.second }?.takeIf { it.second >= SURE }
}

/**
 * Films and shows Jellyfin couldn't match (no TMDb id: a messy file name, or a scan stopped before it looked them
 * up), matched by Sykino on an admin's device: each name read from its file and folder ([FilmName]), looked up the
 * way Identify does, and put on only when one answer is clearly it ([FilmPick]). Each is tried once per file, so a
 * home video no database knows isn't asked about again; one matched by hand (locked) is left alone.
 */
object AutoMatch {
    private val lock = Mutex()
    private const val TRIED = "autoMatchTried"

    /** Looks once Jellyfin's scan is over (a film mid-scan gets matched by the scan itself). Returns how many it matched. */
    suspend fun sweep(api: Jellyfin, prefs: app.sykino.client.Prefs, max: Int = 15): Int {
        if (!api.session.isAdmin || !lock.tryLock()) return 0
        try {
            var waited = 0
            while (api.scanRunning()) { if (waited++ > 60) return 0; delay(30_000) }
            val items = runCatching {
                api.getObj("/Items?Recursive=true&IncludeItemTypes=Movie,Series&Fields=ProviderIds,Path,LockData,ProductionYear" +
                    "&EnableImages=false&EnableUserData=false&EnableTotalRecordCount=false").optJSONArray("Items").objects()
            }.getOrElse { return 0 }
            val tried = prefs.getStringSet(TRIED).toMutableSet()
            val identify = Identify(api)
            var matched = 0
            var asked = 0
            for (o in items) {
                if (asked >= max) break
                val ids = o.optJSONObject("ProviderIds")
                val series = o.optString("Type") == "Series"
                if (!ids?.optString("Tmdb").isNullOrBlank() || (series && !ids?.optString("Tvdb").isNullOrBlank())) continue
                if (o.optBoolean("LockData")) continue
                val path = o.optString("Path").takeIf { it.isNotBlank() && it != "null" } ?: continue
                val key = "${api.session.serverId}|${o.optString("Id")}|${path.hashCode()}"
                if (key in tried) continue
                asked++
                tried += key
                val m = runCatching { identify.bestFor(o.optString("Id"), path, o.optString("Name"), series) }.getOrNull() ?: continue
                if (runCatching { identify.apply(o.optString("Id"), m, series) }.isSuccess) {
                    matched++
                    // and a backdrop sharp enough for a TV, when the one it got isn't
                    runCatching { identify.sharpenBackdrop(o.optString("Id")) }
                }
            }
            prefs.putStringSet(TRIED, tried.toList().takeLast(800).toSet())
            if (matched > 0) LibraryChanged.bump()
            return matched
        } finally { lock.unlock() }
    }


    /** Every guess from a film's file, then its folder (a film in its own folder), then the name Jellyfin gave it. */
    internal fun guessesFor(path: String, name: String, series: Boolean): List<FilmName.Guess> {
        val p = path.replace('\\', '/').trimEnd('/')
        val parts = buildList {
            add(p.substringAfterLast('/'))
            if (!series) p.substringBeforeLast('/', "").substringAfterLast('/').takeIf { it.isNotBlank() }?.let(::add)
            if (name.isNotBlank()) add(name)
        }
        return parts.flatMap { FilmName.guesses(it) }.distinct()
    }
}

/** An online database's answer from TMDb (or carrying a TMDb id). */
internal fun JSONObject.isTmdb() = optString("SearchProviderName").contains("MovieDb", true) || !optJSONObject("ProviderIds")?.optString("Tmdb").isNullOrBlank()
