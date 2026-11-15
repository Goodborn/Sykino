// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.desktop

import app.sykino.client.data.InstallWay
import app.sykino.client.data.Discovery
import app.sykino.client.data.JellyfinInstall
import app.sykino.client.data.JellyfinInstall.Firewall
import app.sykino.client.data.JellyfinInstall.Packages
import app.sykino.client.data.JellyfinInstall.RootJob
import app.sykino.client.data.PcCheck
import app.sykino.client.data.ServerInstaller
import app.sykino.client.data.SetupProgress
import app.sykino.client.data.SetupStep
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import java.util.concurrent.TimeUnit

/**
 * Jellyfin on this Linux PC: the Flatpak (any distribution, no Docker), or a container in Docker.
 * Programs are run directly and the root part is POSIX sh, so the person's own shell, terminal and
 * distribution don't matter; the system's package manager is only used to put Flatpak or Docker on.
 * The parameters are for tests, which install into a corner of their own.
 */
class LinuxServerInstaller(
    private val home: File = File(System.getProperty("user.home")),
    internal val user: String = System.getProperty("user.name"),
    private val port: Int = 8096,
    /** Extra environment for flatpak, written into the service too (FLATPAK_USER_DIR, HOME for tests). */
    private val flatpakEnv: Map<String, String> = emptyMap(),
    private val unitName: String = JellyfinInstall.FLATPAK_UNIT,
    private val unitDir: File = File(System.getenv("XDG_CONFIG_HOME")?.ifEmpty { null } ?: "$home/.config", "systemd/user"),
    /** The Docker container's settings live here (its config folder, owned by the person). */
    private val dockerDir: File = File(home, "jellyfin"),
    private val containerNames: List<String> = listOf("jellyfin", "jellyfin-sykino"),
    /** Looks at the firewall at all (tests leave it alone, so they never ask for a password). */
    private val lookAtFirewall: Boolean = true,
) : ServerInstaller {

    override val address = "http://127.0.0.1:$port"

    /** What this PC has. */
    internal data class Facts(
        val packages: Packages?, val pkexec: String?, val flatpak: String?, val systemd: Boolean, val lingering: Boolean,
        val firewall: Firewall?, val docker: String?, val dockerMine: Boolean, val dockerRootless: Boolean,
        val dockerRunning: Boolean, val dockerEnabled: Boolean, val homeNetworks: List<String>, val tailscale: Boolean,
    ) {
        /** What lets Jellyfin in from the home network past the firewall ([sudo]: as typed); nothing when there's no firewall on. */
        fun firewallCommands(port: Int, sudo: Boolean = false) =
            firewall?.let { JellyfinInstall.firewallCommands(it, port, homeNetworks, tailscale, sudo) }.orEmpty()
    }

    internal fun facts(): Facts {
        val docker = which("docker")
        val info = docker?.let { output(listOf(it, "info", "--format", "{{json .SecurityOptions}}"), seconds = 10) }
        val rootless = info?.contains("rootless") == true
        return Facts(
            packages = Packages.entries.firstOrNull { which(it.command) != null },
            pkexec = which("pkexec"),
            flatpak = which("flatpak"),
            systemd = which("systemctl") != null && run(listOf("systemctl", "--user", "show-environment"), seconds = 5) == 0,
            lingering = output(listOf("loginctl", "show-user", user, "-p", "Linger", "--value"))?.trim() == "yes",
            firewall = when {
                !lookAtFirewall -> null
                active("ufw") -> Firewall.Ufw
                active("firewalld") -> Firewall.Firewalld
                else -> null
            },
            docker = docker,
            dockerMine = info != null,
            dockerRootless = rootless,
            dockerRunning = info != null || active("docker"),
            dockerEnabled = rootless || output(listOf("systemctl", "is-enabled", "docker.service"))?.trim() == "enabled",
            // no home network found (offline for now): the private ranges every home network is in
            homeNetworks = Discovery.homeAddresses().map { it.subnet }.distinct().ifEmpty { listOf("192.168.0.0/16", "10.0.0.0/8", "172.16.0.0/12") },
            tailscale = Discovery.hasTailscale(),
        )
    }

    /** Whether the [way] needs the computer's password, the firewall aside (that's asked about on its own). */
    private fun needsRoot(way: InstallWay, f: Facts) = when (way) {
        InstallWay.Flatpak -> f.flatpak == null
        InstallWay.NewDocker -> true
        InstallWay.OwnDocker -> !f.dockerRunning || !f.dockerEnabled || (!f.dockerMine && !f.dockerRootless)
        InstallWay.Windows -> true   // never offered here
    }

    override suspend fun check(): PcCheck = withContext(Dispatchers.IO) {
        val f = facts()
        val canRoot = f.pkexec != null
        val ways = buildList {
            if (f.flatpak != null || f.packages != null && canRoot) add(InstallWay.Flatpak)
            if (f.docker == null) { if (f.packages != null && canRoot) add(InstallWay.NewDocker) }
            else if (f.dockerMine || canRoot) add(InstallWay.OwnDocker)
        }
        PcCheck(ways, ways.filter { needsRoot(it, f) }.toSet(), portTaken = !portFree() && !answers(),
            firewall = f.firewallCommands(port, sudo = true), homeNetworks = if (f.firewall != null) f.homeNetworks else emptyList())
    }

    override fun ownerName(): String? {
        val gecos = output(listOf("getent", "passwd", user))?.split(':')?.getOrNull(4)?.substringBefore(',')?.trim()
        return gecos?.split(' ')?.firstOrNull { it.isNotBlank() } ?: user.replaceFirstChar { it.uppercase() }.takeIf { it.isNotBlank() }
    }

    override suspend fun install(way: InstallWay, folders: List<String>, openFirewall: Boolean, progress: SetupProgress, extra: RootJob?): String? = withContext(Dispatchers.IO) {
        val f = facts()
        if (!portFree() && !answers()) return@withContext "Something else on this PC already uses Jellyfin's port ($port)."
        recent.clear()
        val firewall = if (openFirewall) f.firewallCommands(port) else emptyList()
        (if (way == InstallWay.Flatpak) flatpak(f, folders, firewall, progress, extra) else docker(f, folders, firewall, progress, extra))
            ?: waitForJellyfin(way, progress)
    }

    override suspend fun share(folders: List<String>): String? = withContext(Dispatchers.IO) {
        val quiet = object : SetupProgress {
            override fun step(s: SetupStep) {}
            override fun fraction(f: Float?) {}
            override fun log(line: String) { recent.addLast(line); if (recent.size > 40) recent.removeFirst() }
        }
        val unit = File(unitDir, unitName)
        val autostart = File(home, ".config/autostart/$AUTOSTART")
        val container = ownContainer()
        when {
            // the Flatpak: allowed to read them, then restarted so it can
            unit.exists() || autostart.exists() -> {
                val flatpak = which("flatpak") ?: return@withContext "Flatpak is missing on this PC."
                for (cmd in JellyfinInstall.flatpakFolders(folders, flatpak)) {
                    if (run(cmd, env = flatpakEnv, log = quiet::log) != 0) return@withContext "Jellyfin couldn't be given that folder."
                }
                if (unit.exists()) run(listOf("systemctl", "--user", "restart", unitName), log = quiet::log)
                else {
                    run(listOf(flatpak, "kill", JellyfinInstall.FLATPAK_ID), env = flatpakEnv)
                    val log = File(home, ".cache/sykino-jellyfin.log").apply { parentFile.mkdirs() }
                    runCatching {
                        Os.ownEnvironment(ProcessBuilder("setsid", "-f", flatpak, "run", "--user", "--command=jellyfin", JellyfinInstall.FLATPAK_ID, "--service"))
                            .apply { environment().putAll(flatpakEnv) }.redirectErrorStream(true).redirectOutput(log)
                            .redirectInput(ProcessBuilder.Redirect.from(File("/dev/null"))).start()
                    }
                }
                delay(1500)
                waitForJellyfin(InstallWay.Flatpak, quiet)
            }
            // the container: made again with every folder it had plus these (the films stay, its settings live outside it)
            container != null -> {
                val mounted = output(listOf("docker", "inspect", "-f", "{{range .Mounts}}{{.Destination}}\n{{end}}", container))
                    ?.lines()?.map { it.trim() }?.filter { it.isNotEmpty() && it != "/config" }.orEmpty()
                if (folders.all { it in mounted }) return@withContext null
                docker(facts(), (mounted + folders).distinct(), emptyList(), quiet) ?: waitForJellyfin(InstallWay.OwnDocker, quiet)
            }
            else -> null
        }
    }

    // --- the Flatpak ----------------------------------------------------------------------------

    private suspend fun flatpak(f: Facts, folders: List<String>, firewall: List<String>, progress: SetupProgress, extra: RootJob? = null): String? {
        val linger = f.systemd && !f.lingering
        if (needsRoot(InstallWay.Flatpak, f) || firewall.isNotEmpty() || extra?.empty == false) {
            val job = RootJob(f.packages, if (f.flatpak == null) listOfNotNull(f.packages?.flatpak) else emptyList(),
                firewall = firewall, linger = if (linger) user else null) + extra
            asRoot(JellyfinInstall.rootScript(job), progress)?.let { return it }
        } else if (linger) {
            // allowed without a password on most desktops; if not, it simply starts at sign-in
            run(listOf("loginctl", "--no-ask-password", "enable-linger"))
        }
        val flatpak = which("flatpak") ?: return "Flatpak couldn't be put on this PC."
        progress.step(SetupStep.Download)
        for (cmd in JellyfinInstall.flatpakGet(flatpak)) {
            val code = run(cmd, env = flatpakEnv) { line -> progress.log(line); JellyfinInstall.flatpakProgress(line)?.let(progress::fraction) }
            if (code != 0) return explain("Jellyfin couldn't be downloaded.")
        }
        progress.step(SetupStep.Start)
        progress.fraction(null)
        for (cmd in JellyfinInstall.flatpakFolders(folders, flatpak)) {
            if (run(cmd, env = flatpakEnv, log = progress::log) != 0) return explain("Jellyfin couldn't be given your folders.")
        }
        if (f.systemd) {
            unitDir.mkdirs()
            File(unitDir, unitName).writeText(JellyfinInstall.flatpakUnit(flatpak, flatpakEnv))
            for (cmd in listOf(listOf("daemon-reload"), listOf("enable", unitName), listOf("restart", unitName))) {
                if (run(listOf("systemctl", "--user") + cmd, log = progress::log) != 0) return explain("Jellyfin couldn't be started.")
            }
        } else {
            // no systemd: started at every sign-in, and now
            File(home, ".config/autostart").apply { mkdirs() }.resolve(AUTOSTART).writeText(JellyfinInstall.flatpakAutostart(flatpak))
            run(listOf(flatpak, "kill", JellyfinInstall.FLATPAK_ID), env = flatpakEnv)
            val log = File(home, ".cache/sykino-jellyfin.log").apply { parentFile.mkdirs() }
            runCatching {
                Os.ownEnvironment(ProcessBuilder("setsid", "-f", flatpak, "run", "--user", "--command=jellyfin", JellyfinInstall.FLATPAK_ID, "--service"))
                    .apply { environment().putAll(flatpakEnv) }.redirectErrorStream(true).redirectOutput(log)
                    .redirectInput(ProcessBuilder.Redirect.from(File("/dev/null"))).start()
            }.onFailure { return "Jellyfin couldn't be started." }
        }
        return null
    }

    // --- Docker ---------------------------------------------------------------------------------

    private suspend fun docker(f: Facts, folders: List<String>, firewall: List<String>, progress: SetupProgress, extra: RootJob? = null): String? {
        // made as the person, so its settings are theirs, not root's
        val config = File(dockerDir, "config").apply { mkdirs() }
        val job = JellyfinInstall.DockerJob(folders, config.path, id("-u"), id("-g"), java.util.TimeZone.getDefault().id, port,
            rootless = f.dockerRootless, gpu = File("/dev/dri").isDirectory, names = containerNames)
        val script = JellyfinInstall.dockerScript(job)
        val pm = f.packages
        val root = RootJob(pm, if (f.docker == null) listOfNotNull(pm?.docker) else emptyList(),
            startDocker = !f.dockerRootless && (f.docker == null || !f.dockerRunning || !f.dockerEnabled), firewall = firewall) + extra
        // Docker used through root when this person can't use it themselves (not in the docker group yet)
        val dockerAsRoot = !f.dockerMine && !f.dockerRootless
        if (!root.empty || dockerAsRoot) asRoot(JellyfinInstall.rootScript(root, then = if (dockerAsRoot) script else ""), progress)?.let { return it }
        if (!dockerAsRoot) {
            val file = scriptFile(script)
            try {
                if (run(listOf("/bin/sh", file.path), seconds = 3600) { line -> progressLine(line, progress) } != 0)
                    return explain("Jellyfin couldn't be started in Docker.")
            } finally { file.parentFile.deleteRecursively() }
        }
        return null
    }

    // --- shared -----------------------------------------------------------------------------------

    /** The lines most recently seen, to say why something stopped. */
    private val recent = ArrayDeque<String>()
    private var pull = JellyfinInstall.PullProgress()
    private var step: SetupStep? = null

    /** A line from a script: "@@ Step" moves the checklist on; Docker's download lines move its bar. */
    internal fun progressLine(line: String, progress: SetupProgress) {
        if (line.startsWith(JellyfinInstall.MARK)) {
            val s = runCatching { SetupStep.valueOf(line.removePrefix(JellyfinInstall.MARK).trim()) }.getOrNull() ?: return
            step = s; progress.step(s); progress.fraction(null)
            if (s == SetupStep.Download || s == SetupStep.Automation) pull = JellyfinInstall.PullProgress()
            return
        }
        progress.log(line)
        if (step == SetupStep.Download || step == SetupStep.Automation) pull.line(line)?.let(progress::fraction)
    }

    /**
     * In the docker group by the system's list but not yet in this sign-in's groups (just added by Sykino): Docker
     * then works through sg, without the password, until the next sign-in makes it work directly.
     */
    internal fun inDockerGroup(): Boolean = (which("sg") != null || which("newgrp") != null) &&
        output(listOf("getent", "group", "docker"))?.trim()?.substringAfterLast(':')?.split(',')?.any { it.trim() == user } == true

    /** How to run the script [file] with Docker: directly when this sign-in can, else in the docker group (sg, or newgrp where there's no sg). */
    internal fun withDocker(f: Facts, file: File): List<String> = if (f.dockerMine) listOf("/bin/sh", file.path) else inGroup(file)

    /** The script [file] run in the docker group: sg where it's there; util-linux's newgrp (no -c) reads the command from its input. */
    internal fun inGroup(file: File): List<String> {
        val sh = "/bin/sh ${JellyfinInstall.quote(file.path)}"
        return if (which("sg") != null) listOf("sg", "docker", "-c", sh)
        else listOf("/bin/sh", "-c", "printf '%s\\n' ${JellyfinInstall.quote("exec $sh")} | SHELL=/bin/sh newgrp docker")
    }

    /** Runs [script] as root behind one password (the desktop's own password window). */
    internal fun asRoot(script: String, progress: SetupProgress): String? {
        val pkexec = which("pkexec") ?: return "This PC can't ask for its password (pkexec is missing)."
        step = null
        progress.step(SetupStep.Prepare)
        progress.log("Asking for this computer's password…")
        val file = scriptFile(script)
        val code = try {
            // the package's helper, so the password window says what it's for; else the script as it is
            val helper = File("/usr/lib/${Os.id}/setup").takeIf { it.canExecute() }
            run(if (helper != null) listOf(pkexec, helper.path, file.path) else listOf(pkexec, "/bin/sh", file.path), seconds = 3600) { line -> progressLine(line, progress) }
        } finally { file.parentFile.deleteRecursively() }
        return when {
            code == 0 -> null
            code == JellyfinInstall.RESTART_CODE -> JellyfinInstall.NEEDS_RESTART
            // the script never started: the password window was closed, or there's none on this desktop
            step == null && recent.any { "authentication agent" in it } -> "This desktop couldn't show the password window."
            step == null -> "No password was given, so nothing was changed."
            else -> explain("Getting this PC ready stopped with an error.")
        }
    }

    /** A script in a folder only this person can open. */
    internal fun scriptFile(text: String): File {
        val dir = Files.createTempDirectory("sykino-setup", PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------"))).toFile()
        return File(dir, "setup.sh").apply { writeText(text) }
    }

    /** What went wrong, in words, from the last lines seen; [otherwise] when they don't say. */
    internal fun explain(otherwise: String): String {
        val text = recent.joinToString("\n").lowercase()
        return when {
            listOf("could not resolve", "unable to connect", "could not connect", "name resolution", "network is unreachable",
                "tls handshake", "no route to host", "i/o timeout").any { it in text } -> "Jellyfin couldn't be downloaded. Is the internet on?"
            "no space left" in text -> "This PC's disk is full."
            "target not found" in text || "failed retrieving file" in text || "404" in text && "pacman" in text ->
                "This PC's software list is out of date. Update the system, then try again."
            else -> otherwise
        }
    }

    /**
     * Waits for Jellyfin to answer, twice in a row: while it starts, a stand-in page answers for a moment
     * and then goes quiet again. Its own log goes to the details when it never does.
     */
    private suspend fun waitForJellyfin(way: InstallWay, progress: SetupProgress): String? {
        progress.step(SetupStep.Start)
        var good = 0
        repeat(240) {
            if (answers()) { if (++good >= 2) return null } else good = 0
            delay(1000)
        }
        if (way == InstallWay.Flatpak) run(listOf("journalctl", "--user", "-u", unitName, "-n", "40", "--no-pager"), log = progress::log)
        else ownContainer()
            ?.let { run(listOf("docker", "logs", "--tail", "40", it.trim()), log = progress::log) }
        return "Jellyfin was installed but didn't start. Restarting the computer usually sorts it out."
    }

    /** The real Jellyfin answering (its starting-up stand-in says "productName", in lower case, and has no Id). */
    private fun answers() = runCatching {
        (java.net.URI("$address/System/Info/Public").toURL().openConnection() as java.net.HttpURLConnection).run {
            connectTimeout = 1500; readTimeout = 1500
            responseCode == 200 && org.json.JSONObject(inputStream.bufferedReader().readText())
                .let { it.optString("ProductName").contains("Jellyfin") && it.optString("Id").isNotEmpty() }
        }
    }.getOrDefault(false)

    private fun portFree() = runCatching { java.net.ServerSocket().use { it.reuseAddress = true; it.bind(java.net.InetSocketAddress(port)) } }.isSuccess

    internal fun active(unit: String) = output(listOf("systemctl", "is-active", unit))?.trim() == "active"

    internal fun id(flag: String) = output(listOf("id", flag))?.trim()?.toIntOrNull() ?: 1000

    /** [cmd] on PATH, or in the usual places (a menu-started app may have a short PATH). */
    internal fun which(cmd: String) = (System.getenv("PATH").orEmpty().split(':') + listOf("/usr/local/bin", "/usr/bin", "/bin", "/usr/local/sbin", "/usr/sbin", "/sbin"))
        .filter { it.isNotEmpty() }.map { File(it, cmd) }.firstOrNull { it.canExecute() }?.path

    /** The container Sykino made, if there is one. */
    private fun ownContainer(): String? =
        output(listOf("docker", "ps", "-aq", "--filter", "label=${JellyfinInstall.LABEL}=yes"))?.lines()?.firstOrNull { it.isNotBlank() }?.trim()

    /** What [cmd] prints, or null when it fails. */
    internal fun output(cmd: List<String>, seconds: Long = 5): String? {
        val out = StringBuilder()
        return if (run(cmd, seconds = seconds, quiet = true) { out.appendLine(it) } == 0) out.toString() else null
    }

    /**
     * Runs [cmd] (no shell, nothing to type into), each output line to [log] — flatpak's progress bar
     * redraws with \r, which also ends a line here. Its exit code; -1 when it couldn't start or ran too long.
     */
    internal fun run(cmd: List<String>, env: Map<String, String> = emptyMap(), seconds: Long = 1800, quiet: Boolean = false,
                    log: ((String) -> Unit)? = null): Int = runCatching {
        val p = Os.ownEnvironment(ProcessBuilder(cmd)).redirectErrorStream(true).redirectInput(ProcessBuilder.Redirect.from(File("/dev/null")))
            .apply { environment().putAll(env) }.start()
        val reader = Thread {
            p.inputStream.bufferedReader().forEachLine { line ->
                if (line.isBlank()) return@forEachLine
                if (!quiet) { recent.addLast(line); if (recent.size > 40) recent.removeFirst() }
                log?.invoke(line)
            }
        }.apply { isDaemon = true; start() }
        if (!p.waitFor(seconds, TimeUnit.SECONDS)) { p.destroyForcibly(); return -1 }
        reader.join(2000)
        p.exitValue()
    }.getOrDefault(-1)

    private companion object {
        /** Starts the Flatpak Jellyfin at sign-in on PCs without systemd. */
        const val AUTOSTART = "jellyfin-sykino.desktop"
    }
}
