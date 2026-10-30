// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.desktop

import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Keep server awake was a small helper Sykino put on the server PC (a systemd user service on Linux, a sign-in task
 * on Windows). It's gone: this takes it off a PC that still has it, once, quietly.
 */
object KeepAwake {
    private const val NAME = "sykino-keep-awake"

    fun removeOld() = runCatching {
        fun run(vararg cmd: String) = runCatching {
            ProcessBuilder(*cmd).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start().waitFor(20, TimeUnit.SECONDS)
        }
        val dir = File(Os.config, "keep-awake")
        if (Os.windows) {
            if (!dir.exists()) return@runCatching
            run("schtasks", "/End", "/TN", "Sykino keep server awake")
            run("schtasks", "/Delete", "/F", "/TN", "Sykino keep server awake")
        } else {
            val unit = File(System.getenv("XDG_CONFIG_HOME")?.ifEmpty { null } ?: (System.getProperty("user.home") + "/.config"), "systemd/user/$NAME.service")
            if (!unit.exists() && !dir.exists()) return@runCatching
            run("systemctl", "--user", "disable", "--now", "$NAME.service")
            unit.delete()
            run("systemctl", "--user", "daemon-reload")
        }
        dir.deleteRecursively()
    }
}
