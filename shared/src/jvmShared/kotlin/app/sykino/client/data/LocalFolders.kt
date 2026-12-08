// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.data

import app.sykino.sys.nowMs
import app.sykino.sys.sysEnv
import app.sykino.sys.sysProp
import kotlinx.coroutines.IO
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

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

/** This PC's folders: where the films are, picked before Jellyfin is even on it. */
class LocalFolders(
    val home: File = File(sysProp("user.home").orEmpty()),
    private val user: String = sysProp("user.name").orEmpty(),
    /** Where removable and extra drives are mounted (tests point these elsewhere). */
    private val mountRoots: List<File> = listOf(File("/run/media/$user"), File("/media/$user"), File("/media"), File("/mnt")),
    /** Windows: the drives are the letters themselves (C:, D:, a USB disk's E:…), not folders in a mount folder. */
    private val windows: Boolean = File.separatorChar == '\\',
) : FolderSource {

    /**
     * The person's own Videos, Downloads or Desktop folder ([key] "VIDEOS", "DOWNLOAD", "DESKTOP"): on Linux where
     * ~/.config/user-dirs.dirs puts it (its name is in the PC's language: "Vidéos", "Schreibtisch"), else the usual one.
     */
    fun userDir(key: String, usual: String): File {
        if (!windows) runCatching {
            // XDG_CONFIG_HOME is the signed-in person's: only for their own home (tests use another)
            val config = sysEnv("XDG_CONFIG_HOME")?.ifEmpty { null }?.takeIf { home.path == sysProp("user.home").orEmpty() }?.let(::File)
                ?: File(home, ".config")
            File(config, "user-dirs.dirs").readLines().firstNotNullOfOrNull { line ->
                Regex("""^XDG_${key}_DIR="(.*)"$""").find(line.trim())?.groupValues?.get(1)
            }?.replace("\$HOME", home.path)?.let(::File)?.takeIf { it.isDirectory && it != home }?.let { return it }
        }
        return File(home, usual)
    }

    override suspend fun places(): List<ServerFolder> = withContext(Dispatchers.IO) {
        val mine = listOf("Home" to home, "Videos" to userDir("VIDEOS", "Videos"), "Downloads" to userDir("DOWNLOAD", "Downloads"), "Desktop" to userDir("DESKTOP", "Desktop"))
            .filter { it.second.isDirectory }.map { ServerFolder(it.first, it.second.path) }
        mine + drives().map { ServerFolder(driveName(it), it.path, drive = true) }
    }

    override suspend fun list(path: String): List<ServerFolder> = withContext(Dispatchers.IO) { children(File(path)).map { ServerFolder(it.name, it.path) } }

    override suspend fun parent(path: String): String? = File(path).parentFile?.path

    override suspend fun look(path: String): FolderLook = withContext(Dispatchers.IO) { look(File(path)) }

    /** Drives plugged in or mounted: USB disks, a second disk under /mnt… */
    fun drives(): List<File> =
        if (windows) File.listRoots().filter { it.isDirectory && it.canRead() }.sortedBy { it.path.lowercase() }
        else mountRoots.flatMap { root ->
            root.listFiles()?.filter { it.isDirectory && it.canRead() && !it.isHidden && it.path != "/media/$user" }.orEmpty()
        }.distinctBy { it.canonicalPath }.sortedBy { it.name.lowercase() }

    /** A drive as people know it: its folder's name, or on Windows its letter ("D:"), which has no name of its own. */
    private fun driveName(d: File) = d.name.ifEmpty { d.path.trimEnd('\\', '/') }

    /**
     * Folders that probably hold films or shows, most specific first: ~/Videos and what's in it, the usual
     * names in the home folder, and media-looking folders on each drive (two levels down). Only folders
     * with videos in them; a folder is left out when the more precise folders inside it are suggested.
     */
    suspend fun suggested(budgetMs: Long = 4000): List<Pair<File, FolderLook>> = withContext(Dispatchers.IO) {
        val until = nowMs() + budgetMs
        val candidates = mutableListOf<File>()
        val videos = userDir("VIDEOS", "Videos")
        candidates += children(videos)
        candidates += videos
        candidates += listOf("Movies", "Films", "TV Shows", "TV", "Shows", "Series", "Anime").map { File(home, it) }.filter { it.isDirectory }
        for (d in drives()) {
            val first = children(d)
            candidates += first.filter { mediaName(it.name) }
            candidates += first.flatMap { children(it) }.filter { mediaName(it.name) }
        }
        val looked = candidates.distinctBy { it.path }.mapNotNull { f ->
            if (nowMs() > until) return@mapNotNull null
            look(f, budgetMs = 400).takeIf { it.videos > 0 }?.let { f to it }
        }
        looked.filterNot { (f, _) -> looked.any { (o, _) -> o != f && o.path.startsWith(f.path.trimEnd(File.separatorChar) + File.separator) } }.take(8)
    }

    /** The folders inside [dir] you'd want to see: not hidden, readable, by name. */
    fun children(dir: File): List<File> =
        // Windows' own hidden folders too ($RECYCLE.BIN, System Volume Information…)
        dir.listFiles()?.filter { it.isDirectory && !it.name.startsWith(".") && !it.isHidden && !it.name.startsWith("$") && it.canRead() }
            ?.sortedBy { it.name.lowercase() }.orEmpty()

    companion object {
        private val videoTypes = setOf("mkv", "mp4", "m4v", "avi", "mov", "wmv", "webm", "ts", "m2ts", "mts", "mpg", "mpeg", "vob", "iso", "ogv", "flv", "divx", "3gp")
        private val episode = Regex("(?i)(\\bS\\d{1,2}\\s?E\\d{1,3}\\b|\\b\\d{1,2}x\\d{2}\\b|\\bEpisode\\s?\\d+)")
        private val season = Regex("(?i)^(season|series|staffel|saison|temporada|stagione|seizoen|sezon)\\s*\\d+$|^S\\d{1,2}$")
        // "TV Shows", "tv-shows" and "tvshows" (one word) too
        private val showsName = Regex("(?iu)tv[-_. ]?shows?|\\b(tv|shows?|series|s[ée]rie[sn]?|seriale|dizi(ler)?|anime|cartoons?)\\b|сериал")
        // in a few languages: Filme, Películas, Vidéos, Séries, фильмы, сериалы…
        private val media = Regex("(?iu)(movie|film|show|series|s[ée]rie|tv|anime|kino|media|m[ée]dia|vid[ée]o|cartoon|docu|pel[ií]cula|dizi|фильм|сериал|кино|видео)")

        fun isVideo(f: File) = isVideoName(f.name)
        fun isVideoName(name: String) = name.substringAfterLast('.', "").lowercase() in videoTypes
        /** An episode's file (S01E01, 1x01, Episode 1) or a season's folder (Season 1, S01). */
        fun episodeName(name: String) = episode.containsMatchIn(name)
        fun seasonName(name: String) = season.matches(name.trim())
        fun mediaName(name: String) = media.containsMatchIn(name)

        private val filmsName = Regex("(?iu)movie|film|kino|pel[ií]cula|фильм")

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
        fun isDriveRoot(f: File): Boolean {
            val up = f.parentFile?.path ?: return true
            return up == "/" || up == "/mnt" || up == "/media" || f.parentFile?.parentFile?.path in setOf("/run/media", "/media")
        }

        /** What to call a library: the folder's own name, unless that says nothing (a drive, "Videos", home). */
        fun libraryName(folder: File, kind: String, home: File? = null): String {
            val n = folder.name
            val vague = n.isEmpty() || folder == home || n.equals("Videos", true) || n.equals("Media", true) || n.equals("Downloads", true) ||
                !mediaName(n) && isDriveRoot(folder)
            return if (vague) if (kind == "tvshows") "TV Shows" else "Movies" else n
        }

        /** Counts the videos in [dir] and below for at most [budgetMs], and whether most look like episodes. */
        fun look(dir: File, budgetMs: Long = 800, maxDepth: Int = 6): FolderLook {
            val until = nowMs() + budgetMs
            var videos = 0; var episodes = 0; var complete = true
            val queue = ArrayDeque(listOf(dir to 0))
            while (queue.isNotEmpty()) {
                if (nowMs() > until) { complete = false; break }
                val (d, depth) = queue.removeFirst()
                val inSeason = season.containsMatchIn(d.name)
                for (f in d.listFiles().orEmpty()) {
                    if (f.name.startsWith(".")) continue
                    if (f.isDirectory) { if (depth < maxDepth) queue.addLast(f to depth + 1) }
                    else if (isVideo(f)) { videos++; if (inSeason || episode.containsMatchIn(f.name)) episodes++ }
                }
            }
            return FolderLook(videos, videos > 0 && episodes * 2 >= videos, complete)
        }
    }
}
