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

/** This PC's folders: where the films are, picked before Jellyfin is even on it. */
class LocalFolders(
    val home: File = File(sysProp("user.home").orEmpty()),
    private val user: String = sysProp("user.name").orEmpty(),
    /** Where removable and extra drives are mounted (tests point these elsewhere). */
    private val mountRoots: List<File> = listOf(File("/run/media/$user"), File("/media/$user"), File("/media"), File("/mnt")),
    /** Windows: the drives are the letters themselves (C:, D:, a USB disk's E:…), not folders in a mount folder. */
    private val windows: Boolean = File.separatorChar == '\\',
) : HereFolders {

    /**
     * The person's own Videos, Downloads or Desktop folder ([key] "VIDEOS", "DOWNLOAD", "DESKTOP"): on Linux where
     * ~/.config/user-dirs.dirs puts it (its name is in the PC's language: "Vidéos", "Schreibtisch"), else the usual one.
     */
    fun userDir(key: String, usual: String): File {
        // Windows itself knows (OneDrive or the person may have moved it to another place or drive)
        if (windows && home.path == sysProp("user.home").orEmpty()) runCatching { knownFolder?.invoke(key) }.getOrNull()?.takeIf { it.isDirectory }?.let { return it }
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

    override suspend fun makeFolders(): List<String> = withContext(Dispatchers.IO) {
        val videos = userDir("VIDEOS", "Videos")
        listOf("Films", "Shows").map { File(videos, it) }.filter { runCatching { it.isDirectory || it.mkdirs() }.getOrDefault(false) }.map { it.path }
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

    override val homePath: String get() = home.path
    override suspend fun suggestedHere(budgetMs: Long): List<Pair<String, FolderLook>> = suggested(budgetMs).map { it.first.path to it.second }
    override fun quickLook(path: String): FolderLook = look(File(path), budgetMs = 160, maxDepth = 4)

    companion object {
        /** Windows' own answer to where the person's "VIDEOS", "PICTURES", "DOWNLOAD" or "DESKTOP" folder is (set by the PC app). */
        var knownFolder: ((String) -> File?)? = null

        fun isVideo(f: File) = isVideoName(f.name)
        fun isVideoName(name: String) = FolderNames.isVideoName(name)
        fun episodeName(name: String) = FolderNames.episodeName(name)
        fun seasonName(name: String) = FolderNames.seasonName(name)
        fun mediaName(name: String) = FolderNames.mediaName(name)
        fun sortedInside(children: List<ServerFolder>): List<ServerFolder>? = FolderNames.sortedInside(children)
        fun kindOf(name: String, look: FolderLook?): String = FolderNames.kindOf(name, look)
        fun isDriveRoot(f: File): Boolean = FolderNames.isDriveRoot(f.path)
        fun libraryName(folder: File, kind: String, home: File? = null): String = FolderNames.libraryName(folder.path, kind, home?.path)

        /** Counts the videos in [dir] and below for at most [budgetMs], and whether most look like episodes. */
        fun look(dir: File, budgetMs: Long = 800, maxDepth: Int = 6): FolderLook {
            val until = nowMs() + budgetMs
            var videos = 0; var episodes = 0; var complete = true
            val queue = ArrayDeque(listOf(dir to 0))
            while (queue.isNotEmpty()) {
                if (nowMs() > until) { complete = false; break }
                val (d, depth) = queue.removeFirst()
                val inSeason = FolderNames.seasonName(d.name, whole = false)
                for (f in d.listFiles().orEmpty()) {
                    if (f.name.startsWith(".")) continue
                    if (f.isDirectory) { if (depth < maxDepth) queue.addLast(f to depth + 1) }
                    else if (isVideo(f)) { videos++; if (inSeason || FolderNames.episodeName(f.name)) episodes++ }
                }
            }
            return FolderLook(videos, videos > 0 && episodes * 2 >= videos, complete)
        }
    }
}

actual fun hereFolders(): HereFolders? = LocalFolders()
