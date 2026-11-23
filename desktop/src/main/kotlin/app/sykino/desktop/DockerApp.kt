// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.desktop

import java.io.File

/**
 * The app on this PC that shows Docker's containers in a window, found once: Docker Desktop, Podman Desktop, or a
 * Portainer or Dockge page running in Docker itself. [name] for the button ("Docker Desktop"), [open] brings it up
 * (Docker Desktop sitting in the tray opens its window). None found: null.
 */
class DockerApp private constructor(val name: String, private val command: List<String>?, private val url: String?) {
    fun open(): Boolean = runCatching {
        if (command != null) ProcessBuilder(command).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
        else if (url != null) java.awt.Desktop.getDesktop().browse(java.net.URI(url))
        true
    }.getOrDefault(false)

    companion object {
        private val os = System.getProperty("os.name").lowercase()

        fun find(): DockerApp? {
            when {
                os.contains("win") -> {
                    val pf = listOfNotNull(System.getenv("ProgramFiles"), System.getenv("ProgramW6432"), "C:\\Program Files").distinct()
                    pf.map { File(it, "Docker\\Docker\\Docker Desktop.exe") }.firstOrNull { it.exists() }?.let { return DockerApp("Docker Desktop", listOf(it.path), null) }
                    val local = System.getenv("LOCALAPPDATA")
                    if (local != null) File(local, "Programs\\podman-desktop\\Podman Desktop.exe").takeIf { it.exists() }?.let { return DockerApp("Podman Desktop", listOf(it.path), null) }
                }
                os.contains("mac") -> {
                    if (File("/Applications/Docker.app").exists()) return DockerApp("Docker Desktop", listOf("open", "-a", "Docker"), null)
                    if (File("/Applications/Podman Desktop.app").exists()) return DockerApp("Podman Desktop", listOf("open", "-a", "Podman Desktop"), null)
                }
                else -> {
                    for (p in listOf("/opt/docker-desktop/bin/docker-desktop", "/usr/bin/docker-desktop", "/usr/local/bin/docker-desktop"))
                        if (File(p).canExecute()) return DockerApp("Docker Desktop", listOf(p), null)
                    for (p in listOf("/usr/bin/podman-desktop", "/opt/podman-desktop/podman-desktop"))
                        if (File(p).canExecute()) return DockerApp("Podman Desktop", listOf(p), null)
                    if (flatpakHas("io.podman_desktop.PodmanDesktop")) return DockerApp("Podman Desktop", listOf("flatpak", "run", "io.podman_desktop.PodmanDesktop"), null)
                }
            }
            return webUi()
        }

        private fun flatpakHas(id: String) = listOf("/var/lib/flatpak/app/$id", System.getProperty("user.home") + "/.local/share/flatpak/app/$id").any { File(it).exists() }

        /** Portainer or Dockge running as a container here: its page, at the port it's published on. */
        private fun webUi(): DockerApp? = runCatching {
            val p = ProcessBuilder("docker", "ps", "--format", "{{.Image}}\t{{.Ports}}").redirectErrorStream(true).start()
            val out = p.inputStream.bufferedReader().readText()
            if (!p.waitFor(4, java.util.concurrent.TimeUnit.SECONDS)) { p.destroy(); return null }
            for (line in out.lines()) {
                val (image, ports) = line.split('\t').let { (it.getOrNull(0) ?: "") to (it.getOrNull(1) ?: "") }
                val (name, inner, https) = when {
                    image.contains("portainer") -> Triple("Portainer", if (ports.contains("->9443")) 9443 else 9000, ports.contains("->9443"))
                    image.contains("dockge") -> Triple("Dockge", 5001, false)
                    else -> continue
                }
                val host = Regex("""(?:0\.0\.0\.0|\[::\]|127\.0\.0\.1):(\d+)->$inner/tcp""").find(ports)?.groupValues?.get(1) ?: continue
                return DockerApp(name, null, "${if (https) "https" else "http"}://localhost:$host")
            }
            null
        }.getOrNull()
    }
}
