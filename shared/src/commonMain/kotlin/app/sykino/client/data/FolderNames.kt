// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.data

/** What a folder holds: its videos (at least, when [complete] is false) and whether they look like episodes. */
data class FolderLook(val videos: Int, val shows: Boolean, val complete: Boolean = true)

/** Where the folder chooser looks: this PC's own disk, or a server's over its API. */
interface FolderSource {
    /** Places to jump to: home, Videos, the drives… */
    suspend fun places(): List<ServerFolder>
    /** The folders inside [path]. */
    suspend fun list(path: String): List<ServerFolder>
    /** The folder above [path], or null at the top. */
    suspend fun parent(path: String): String?
    /** What's in [path], when this source can tell (this PC can, a server can't). */
    suspend fun look(path: String): FolderLook? = null
}

/** The folders of the device this runs on, when it's the PC that runs (or will run) the server. */
interface HereFolders : FolderSource {
    /** The home folder. */
    val homePath: String
    /** Folders that probably hold films or shows, with what's in them. */
    suspend fun suggestedHere(budgetMs: Long = 4000): List<Pair<String, FolderLook>>
    /** For someone with no films yet: a Films and a Shows folder in their Videos folder, made now. Empty when that can't be done. */
    suspend fun makeFolders(): List<String> = emptyList()
    /** A brief look at what's in [path] (the chooser's rows). */
    fun quickLook(path: String): FolderLook
}

/** This device's own folders, or null where films aren't kept for a server (phones). */
expect fun hereFolders(): HereFolders?

/** A folder's own name ("Films" for /home/mia/Films); empty for a drive's top ("/", "D:\\"). */
fun folderName(path: String): String {
    val t = path.trimEnd('/', '\\')
    val n = t.substring(maxOf(t.lastIndexOf('/'), t.lastIndexOf('\\')) + 1)
    return if (n.length == 2 && n[1] == ':') "" else n
}

/** The folder above [path] as it's written; null at the top. */
fun folderAbove(path: String): String? {
    val t = path.trimEnd('/', '\\')
    val i = maxOf(t.lastIndexOf('/'), t.lastIndexOf('\\'))
    return when { t.isEmpty() || i < 0 -> null; i == 0 -> path.take(1); else -> t.substring(0, i) }
}

/** Telling films from shows by names alone. */
object FolderNames {
    private val videoTypes = setOf("mkv", "mp4", "m4v", "avi", "mov", "wmv", "webm", "ts", "m2ts", "mts", "mpg", "mpeg", "vob", "iso", "ogv", "flv", "divx", "3gp")
    private val episode = Regex("(?i)(\\bS\\d{1,2}\\s?E\\d{1,3}\\b|\\b\\d{1,2}x\\d{2}\\b|\\bEpisode\\s?\\d+)")
    private val season = Regex("(?i)^(season|series|staffel|saison|temporada|stagione|seizoen|sezon)\\s*\\d+$|^S\\d{1,2}$")
    // "TV Shows", "tv-shows" and "tvshows" (one word) too
    private val showsName = Regex("(?iu)tv[-_. ]?shows?|\\b(tv|shows?|series|s[ée]rie[sn]?|seriale|dizi(ler)?|anime|cartoons?)\\b|сериал")
    // in a few languages: Filme, Películas, Vidéos, Séries, фильмы, сериалы…
    private val media = Regex("(?iu)(movie|film|show|series|s[ée]rie|tv|anime|kino|media|m[ée]dia|vid[ée]o|cartoon|docu|pel[ií]cula|dizi|фильм|сериал|кино|видео)")
    private val filmsName = Regex("(?iu)movie|film|kino|pel[ií]cula|фильм")

    fun isVideoName(name: String) = name.substringAfterLast('.', "").lowercase() in videoTypes
    /** An episode's file (S01E01, 1x01, Episode 1) or a season's folder (Season 1, S01). */
    fun episodeName(name: String) = episode.containsMatchIn(name)
    fun seasonName(name: String, whole: Boolean = true) = if (whole) season.matches(name.trim()) else season.containsMatchIn(name)
    fun mediaName(name: String) = media.containsMatchIn(name)

    /**
     * A folder that only sorts films from shows ("Videos" holding "Films" and "TV Shows"): those two (and any
     * like them) to add on their own, so the shows don't land among the films. Null when it isn't one.
     */
    fun sortedInside(children: List<ServerFolder>): List<ServerFolder>? {
        val shows = children.filter { showsName.containsMatchIn(it.name) }
        val films = children.filter { it !in shows && filmsName.containsMatchIn(it.name) }
        return if (shows.isNotEmpty() && films.isNotEmpty()) films + shows else null
    }

    /** Films or shows, by the folder's name when it says, else by whether its videos look like episodes. */
    fun kindOf(name: String, look: FolderLook?): String = when {
        showsName.containsMatchIn(name) -> "tvshows"
        look?.shows == true -> "tvshows"
        else -> "movies"
    }

    /** A drive's own folder (/run/media/mia/BACKUP, /mnt/data): its name is the disk's, not the films'. */
    fun isDriveRoot(path: String): Boolean {
        val up = folderAbove(path) ?: return true
        return up == "/" || up == "/mnt" || up == "/media" || folderAbove(up) in setOf("/run/media", "/media")
    }

    /** What to call a library: the folder's own name, unless that says nothing (a drive, "Videos", home). */
    fun libraryName(folder: String, kind: String, home: String? = null): String {
        val n = folderName(folder)
        val vague = n.isEmpty() || folder == home || n.equals("Videos", true) || n.equals("Media", true) || n.equals("Downloads", true) ||
            !mediaName(n) && isDriveRoot(folder)
        return if (vague) if (kind == "tvshows") "TV Shows" else "Movies" else n
    }
}
