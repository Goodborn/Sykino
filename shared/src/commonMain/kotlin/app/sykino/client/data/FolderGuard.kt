// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.data

import app.sykino.sys.sysProp
import kotlinx.coroutines.IO
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import app.sykino.json.JSONArray
import app.sykino.sys.systemFiles
import okio.Path.Companion.toPath

/**
 * Makes sure Jellyfin can really open a films folder: before it becomes a library (so a library never starts
 * out empty because Jellyfin wasn't let in), and afterwards (a drive unplugged, a folder Jellyfin lost). It asks
 * Jellyfin itself, so whatever runs it (Flatpak, Docker, a package, a server elsewhere), the answer is the true
 * one; on this PC it also says why, and what Sykino can do about it.
 */
class FolderGuard(private val api: Jellyfin, private val installer: ServerInstaller?, private val here: Boolean) {

    /** How a folder is, for Jellyfin. */
    sealed interface State {
        /** Fine: [path] is what Jellyfin calls it. */
        data class Ok(val path: String) : State
        /** Sykino can let Jellyfin in: it restarts for that ([how] it runs, [note] anything extra to say). */
        data class Fix(val how: String, val note: String?, internal val force: Boolean) : State
        /** Only the person can change it: [how] says what, [line] is the text to add. */
        data class Manual(val how: String, val line: String?) : State
        /** It's on a drive that isn't there: [drive] its name, [device] when it's plugged in but not opened yet (Sykino can open it). */
        data class Unplugged(val drive: String, val device: String?) : State
        /** Anything else, in words. */
        data class Problem(val text: String) : State
    }

    /** What Jellyfin finds in [path]: null when it can't open it at all, else how many things are in it. */
    suspend fun seen(path: String): Int? = runCatching {
        JSONArray(api.call("GET", api.session.serverUrl + "/Environment/DirectoryContents?path=${ServiceHttp.enc(path)}&includeDirectories=true&includeFiles=true")).length()
    }.getOrNull()

    /** The drive [folder] is on, by name (/run/media/mia/BACKUP/Films → BACKUP), when it's on a plugged-in drive. */
    fun driveOf(folder: String): String? {
        val place = JellyfinInstall.DRIVE_PLACES.firstOrNull { folder.startsWith("$it/") } ?: return null
        val parts = folder.removePrefix("$place/").split('/').filter { it.isNotEmpty() }
        // /run/media/<person>/<drive>, /media/<person>/<drive>, or /media/<drive>
        val person = place == "/run/media" || parts.size >= 2 && parts[0] == sysProp("user.name")
        return (if (person) parts.getOrNull(1) else parts.firstOrNull())
    }

    /**
     * How [folder] is: a folder picked on this PC (its path here) before it's added, or one of a library's
     * folders (Jellyfin's path, the same one on this PC for everything Sykino sets up).
     */
    suspend fun check(folder: String): State = withContext(Dispatchers.IO) {
        if (!here) return@withContext if (seen(folder) == null) State.Problem("The server can't open this folder.") else State.Ok(folder)
        val f = folder.toPath()
        if (systemFiles.metadataOrNull(f)?.isDirectory != true) {
            val drive = driveOf(folder)
            return@withContext if (drive != null) State.Unplugged(drive, installer?.sleepingDrives()?.firstOrNull { it.name == drive }?.device)
                else if (seen(folder) != null) State.Ok(folder) // a container's own name for it
                else State.Problem("This folder isn't on this PC any more. Was it moved or renamed?")
        }
        val full = runCatching { systemFiles.list(f) }.getOrNull()?.any { !it.name.startsWith(".") } == true
        when (val a = installer?.access(folder) ?: FolderAccess.Ready(folder)) {
            is FolderAccess.Ready -> {
                val n = seen(a.path)
                when {
                    n != null && (n > 0 || !full) -> State.Ok(a.path)
                    // allowed by its settings, yet it can't see in: let in after it started (a restart sorts it), or not allowed by the disk
                    installer != null -> State.Fix("Jellyfin", null, force = true)
                    n == null -> State.Problem("Jellyfin can't open this folder.")
                    else -> State.Problem("Jellyfin isn't allowed into this folder.")
                }
            }
            is FolderAccess.Restart -> State.Fix(a.how, a.note, force = false)
            is FolderAccess.Manual -> State.Manual(a.how, a.line)
        }
    }

    /**
     * Lets Jellyfin into [folder] ([state] from [check]) and checks it really can now. Null with the path
     * Jellyfin calls it, or the problem in words.
     */
    suspend fun fix(folder: String, state: State.Fix): Pair<String?, String?> {
        val installer = installer ?: return null to "Jellyfin can't open this folder."
        installer.share(listOf(folder), force = state.force)?.let { return null to it }
        return when (val again = check(folder)) {
            is State.Ok -> again.path to null
            // still not: a restart of Jellyfin wasn't enough (another account owns the files, a disk that hides them)
            is State.Fix -> null to "Jellyfin still can't open this folder. Restart the PC, then try again; if it stays like this, " +
                "the files may belong to another account on this PC."
            is State.Manual -> null to again.how
            is State.Unplugged -> null to "The drive “${again.drive}” went away. Plug it in and try again."
            is State.Problem -> null to again.text
        }
    }

    /** Opens the plugged-in drive [device] (as the file manager would), so its films are there again. Null once it's open, else the problem. */
    suspend fun open(device: String): String? = installer?.openDrive(device)?.exceptionOrNull()?.message
}

/** A drive plugged in but not opened (mounted) yet: [name] as people know it, [device] for opening it, [size] in bytes. */
data class SleepingDrive(val name: String, val device: String, val size: Long, val removable: Boolean)
