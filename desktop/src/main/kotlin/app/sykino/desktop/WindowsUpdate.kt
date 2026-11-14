// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.desktop

import java.io.File

/**
 * Updates on Windows. A running program's files can't be replaced there, so the checked package
 * (Sykino.msi, signed with the release key like the Linux one) waits in %LOCALAPPDATA%\Sykino until
 * Sykino closes: then a hidden helper waits for it to be gone and installs it with no questions (it's
 * installed just for this person, so Windows asks for nothing), and starts it again after Restart now.
 */
object WindowsUpdate {
    private val pending get() = File(Os.cache, "update/Sykino.msi")
    @Volatile private var handedOver = false

    /** Keeps the checked [msi] for when Sykino closes. Null when it's ready, else the problem in words. */
    fun stage(msi: File): String? = runCatching {
        pending.parentFile.mkdirs()
        java.nio.file.Files.move(msi.toPath(), pending.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        null
    }.getOrElse { msi.delete(); "The update couldn't be kept for installing. Try again." }

    /** Restart now: the update (if one waits) goes in, then Sykino opens again. */
    fun restart() {
        if (!finish(reopen = true)) Os.windowsExe?.let { exe -> runCatching { ProcessBuilder(exe.path).start() } }
    }

    /** Sykino is closing: a waiting update goes in now, so the next start is the new version. */
    fun onQuit() { finish(reopen = false) }

    /** Hands a waiting update to the helper; false when there was none. */
    private fun finish(reopen: Boolean): Boolean {
        val msi = pending
        if (handedOver || !msi.isFile) return false
        handedOver = true
        val log = File(Os.cache, "update/install.log")
        fun q(s: String) = "'" + s.replace("'", "''") + "'"
        val exe = Os.windowsExe
        val script = buildString {
            append("try { Wait-Process -Id ${ProcessHandle.current().pid()} -Timeout 120 -ErrorAction SilentlyContinue } catch {}; ")
            // No double quote anywhere in this script: Windows drops them from a program's words on the way to
            // PowerShell, so a path with a space in it ("Sykino Beta", or a user folder like "John Smith") reached
            // the installer in two pieces. It answered with its help window, the update never went in and Sykino
            // never opened again. The quotes the installer needs around each path are made inside PowerShell instead.
            append("\$q = [char]34; ")
            append("\$p = Start-Process msiexec.exe -Wait -PassThru -ArgumentList ('/i ' + \$q + ${q(msi.path)} + \$q + ' /qn /norestart /l* ' + \$q + ${q(log.path)} + \$q); ")
            append("Remove-Item -LiteralPath ${q(msi.path)} -ErrorAction SilentlyContinue; ")
            if (reopen && exe != null) append("Start-Process -FilePath ${q(exe.path)}")
        }
        return runCatching {
            ProcessBuilder("powershell.exe", "-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass", "-WindowStyle", "Hidden", "-Command", script)
                .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
            true
        }.getOrElse { handedOver = false; false }
    }
}
