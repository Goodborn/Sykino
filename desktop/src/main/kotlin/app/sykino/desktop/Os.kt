// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.desktop

import java.io.File

/** Linux or Windows, and where each keeps an app's settings and passing files. */
object Os {
    val windows: Boolean = System.getProperty("os.name").orEmpty().startsWith("Windows")

    private val home get() = System.getProperty("user.home")
    private fun env(name: String) = System.getenv(name)?.ifEmpty { null }

    /** Sykino Beta: built with jb.beta, so it keeps its own settings, downloads and package beside the stable one. */
    val beta: Boolean = runCatching {
        java.util.Properties().apply { Os::class.java.classLoader.getResourceAsStream("sykino-version.properties")?.use { load(it) } }
            .getProperty("beta") == "true"
    }.getOrDefault(false)

    /** "Sykino" or "Sykino Beta", as people see it. */
    val appName = if (beta) "Sykino Beta" else "Sykino"

    /** The app's name in files, packages and folders: sykino or sykino-beta. */
    val id = if (beta) "sykino-beta" else "sykino"

    /** Settings and the sign-in: ~/.config/sykino, or %APPDATA%\Sykino (only this person can read either). */
    val config: File get() =
        if (windows) File(env("APPDATA") ?: "$home\\AppData\\Roaming", appName)
        else File(env("XDG_CONFIG_HOME") ?: "$home/.config", id)

    /**
     * The folder of a portable Linux install (packaging/linux/install.sh: its versions side by side and "current"),
     * when this app is one; null for the Arch package, Windows, or running from a build.
     */
    val portableRoot: File? get() {
        if (windows) return null
        // jpackage's launcher says where it is: <root>/<version>/bin/sykino
        val launcher = System.getProperty("jpackage.app-path")?.let(::File) ?: return null
        val root = launcher.absoluteFile.parentFile?.parentFile?.parentFile ?: return null
        return root.takeIf { File(it, "current").exists() && it.canWrite() }
    }

    /** Downloads and logs: ~/.cache/sykino, or %LOCALAPPDATA%\Sykino. */
    val cache: File get() =
        if (windows) File(env("LOCALAPPDATA") ?: "$home\\AppData\\Local", appName)
        else File(env("XDG_CACHE_HOME") ?: "$home/.cache", id)

    /** This computer's name, as the server lists the device. */
    val computerName: String get() =
        if (windows) env("COMPUTERNAME")?.let { n -> n.lowercase().replaceFirstChar { it.uppercase() } } ?: "Windows PC"
        else runCatching { File("/etc/hostname").readText().trim() }.getOrNull()?.ifEmpty { null } ?: "Linux PC"

    /** Opens [url] in the person's browser. */
    fun open(url: String) {
        runCatching {
            if (windows) ProcessBuilder("rundll32", "url.dll,FileProtocolHandler", url).start()
            else ProcessBuilder("xdg-open", url).start()
        }
    }

    /** Sykino.exe, the program the Windows app runs as (its own launcher, with Java inside it). */
    val windowsExe: File? get() =
        System.getProperty("sykino.exe")?.let(::File)
            ?: ProcessHandle.current().info().command().orElse(null)?.let(::File)?.takeIf { it.name.equals("Sykino.exe", ignoreCase = true) }
}
