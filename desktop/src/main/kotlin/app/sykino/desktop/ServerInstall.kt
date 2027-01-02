// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.desktop

import app.sykino.client.data.InstallWay
import app.sykino.client.data.Discovery
import app.sykino.client.data.FolderAccess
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

/** The longest one download may take, in seconds: a slow connection needs hours, one that's stuck stops by itself long before. */
internal const val LONG_DOWNLOAD = 4 * 3600L
/** Said when Docker's download service has had enough of this connection for now. */
internal const val BUSY_DOCKER = "Docker's download service is busy right now. Try again in an hour."

/**
 * Jellyfin on this Linux PC: the Flatpak (any distribution, no Docker), or a container in Docker.
 * Programs are run directly and the root part is POSIX sh, so the person's own shell, terminal and
 * distribution don't matter; the system's package manager is only used to put Flatpak or Docker on.
 * The parameters are for tests, which install into a corner of their own.
 */
class LinuxServerInstaller(
    internal val home: File = File(System.getProperty("user.home")),
    internal val user: String = System.getProperty("user.name"),
    private val port: Int = 8096,
    /** Extra environment for flatpak, written into the service too (FLATPAK_USER_DIR, HOME for tests). */
    internal val flatpakEnv: Map<String, String> = emptyMap(),
    internal val unitName: String = JellyfinInstall.FLATPAK_UNIT,
    internal val unitDir: File = File(System.getenv("XDG_CONFIG_HOME")?.ifEmpty { null } ?: "$home/.config", "systemd/user"),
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
            // a system that's put on as one whole (Fedora Silverblue, Bazzite, SteamOS) can't take programs one by one:
            // it has Flatpak from the start, and that's all Jellyfin needs
            packages = if (File("/run/ostree-booted").exists() || which("steamos-readonly") != null) null
                else Packages.entries.firstOrNull { which(it.command) != null },
            pkexec = which("pkexec"),
            flatpak = which("flatpak"),
            systemd = which("systemctl") != null && run(listOf("systemctl", "--user", "show-environment"), seconds = 5) == 0,
            lingering = output(listOf("loginctl", "show-user", user, "-p", "Linger", "--value"))?.trim() == "yes",
            firewall = when {
                !lookAtFirewall -> null
                // (its service counts as running even while the firewall itself is off, as on a fresh Ubuntu)
                active("ufw") && ufwOn() -> Firewall.Ufw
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
        InstallWay.OwnDocker -> !f.dockerRunning || !f.dockerEnabled || (!f.dockerMine && !f.dockerRootless && !inDockerGroup())
        InstallWay.Windows -> true   // never offered here
    }

    override suspend fun check(): PcCheck = withContext(Dispatchers.IO) {
        val f = facts()
        val canRoot = f.pkexec != null
        val ways = buildList {
            if (f.flatpak != null || f.packages != null && canRoot) add(InstallWay.Flatpak)
            if (f.docker == null) { if (f.packages != null && canRoot && which("systemctl") != null) add(InstallWay.NewDocker) }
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
        ((if (way == InstallWay.Flatpak) flatpak(f, folders, firewall, progress, extra) else docker(f, folders, firewall, progress, extra))
            ?: waitForJellyfin(way, progress)).also { if (it == null) keepDrives(folders) }
    }

    /** Which Jellyfin answers on this PC, as far as Sykino can tell. */
    private sealed interface Running {
        /** The Flatpak, started by Sykino's own service ([unit]) or at sign-in. */
        data class Flatpak(val ours: Boolean) : Running
        /** A container, made by Sykino ([ours]) or by the person. */
        data class Container(val name: String, val ours: Boolean) : Running
        /** Something else (a system package): nothing Sykino can change. */
        data object Other : Running
    }

    private fun running(): Running {
        // what runs now comes first: a file left from an earlier set-up doesn't say which one answers
        val service = File(unitDir, unitName).exists()
        if (service && output(listOf("systemctl", "--user", "is-active", unitName))?.trim() == "active") return Running.Flatpak(true)
        ownContainer(running = true)?.let { id -> return Running.Container(containerName(id) ?: id, true) }
        val ours = service || File(home, ".config/autostart/$AUTOSTART").exists()
        val flatpak = which("flatpak")
        if (flatpak != null && output(listOf(flatpak, "ps", "--columns=application"), seconds = 5)?.lines()?.any { it.trim() == JellyfinInstall.FLATPAK_ID } == true)
            return Running.Flatpak(ours)
        if (which("docker") != null) {
            // a running container with Jellyfin's image: the one on Jellyfin's port first, else the only one
            val rows = output(docker("ps", "--format", "{{.Names}}\t{{.Image}}\t{{.Ports}}"))?.lines()
                ?.map { it.split('\t') }?.filter { it.size >= 2 && "jellyfin" in it[1].lowercase() }.orEmpty()
            val pick = rows.firstOrNull { it.getOrNull(2).orEmpty().contains(":$port->") } ?: rows.firstOrNull { it.getOrNull(2).isNullOrBlank() } ?: rows.singleOrNull()
            if (pick != null) return Running.Container(pick[0], false)
        }
        // nothing of these runs now: the one Sykino set up, stopped
        if (ours) return Running.Flatpak(true)
        ownContainer()?.let { id -> return Running.Container(containerName(id) ?: id, true) }
        return Running.Other
    }

    /** `docker` with [args], through the docker group for someone put in it since they signed in (see [inDockerGroup]). */
    internal fun docker(vararg args: String): List<String> {
        val direct = listOf("docker") + args
        if (dockerDirect == null) dockerDirect = which("docker") == null || run(listOf("docker", "version"), seconds = 10, quiet = true) == 0
        return if (dockerDirect == true || which("sg") == null || !inDockerGroup()) direct
            else listOf("sg", "docker", "-c", direct.joinToString(" ") { JellyfinInstall.quote(it) })
    }
    /** Whether this sign-in can use Docker itself (asked once; Docker put on later asks again). */
    @Volatile private var dockerDirect: Boolean? = null

    private fun containerName(id: String) = output(docker("inspect", "-f", "{{.Name}}", id))?.trim()?.removePrefix("/")?.ifEmpty { null }

    /** The container's folders: where each is on the PC (source) and what it's called inside (destination). */
    private fun mounts(container: String): List<Pair<String, String>> = runCatching {
        val a = app.sykino.json.JSONArray(output(docker("inspect", "-f", "{{json .Mounts}}", container)) ?: return emptyList())
        (0 until a.length()).map { a.getJSONObject(it) }.filter { it.optString("Type") == "bind" }
            .map { it.optString("Source") to it.optString("Destination") }.filter { it.second != "/config" }
    }.getOrDefault(emptyList())

    /** [folder] as the container calls it, when one of its folders holds it. */
    private fun inside(folder: String, mounts: List<Pair<String, String>>): String? =
        mounts.filter { JellyfinInstall.covers(it.first, folder) }.maxByOrNull { it.first.length }
            ?.let { (src, dst) -> dst.trimEnd('/') + folder.trimEnd('/').removePrefix(src.trimEnd('/')) }?.ifEmpty { "/" }

    /** The folders the Flatpak may read, by its own permissions and the person's overrides. */
    private fun flatpakSees(folder: String): Boolean {
        val flatpak = which("flatpak") ?: return false
        val perms = output(listOf(flatpak, "info", "--show-permissions", JellyfinInstall.FLATPAK_ID), seconds = 10) ?: return false
        val fs = perms.lines().firstOrNull { it.startsWith("filesystems=") }?.removePrefix("filesystems=")?.split(';')?.filter { it.isNotBlank() }.orEmpty()
        val local = app.sykino.client.data.LocalFolders(home, user)
        return JellyfinInstall.flatpakCovers(fs, folder, home.path) { key -> local.userDir(key, key.lowercase().replaceFirstChar { it.uppercase() }).path }
    }

    /** A Compose project's file and service, for a container the person made with docker compose. */
    private data class Compose(val file: File, val dir: String, val project: String, val service: String)

    private fun compose(container: String): Compose? = runCatching {
        val l = app.sykino.json.JSONObject(output(docker("inspect", "-f", "{{json .Config.Labels}}", container)) ?: return null)
        val files = l.optString("com.docker.compose.project.config_files").split(',').map { it.trim() }.filter { it.isNotEmpty() }
        val dir = l.optString("com.docker.compose.project.working_dir")
        val file = files.singleOrNull()?.let { if (it.startsWith("/")) File(it) else File(dir, it) } ?: return null
        Compose(file, dir, l.optString("com.docker.compose.project"), l.optString("com.docker.compose.service").ifEmpty { return null })
    }.getOrNull()

    /** The volume line for [folder]: the drives' place for a folder on a drive, else the folder, at the same path inside. */
    private fun volumeFor(folder: String) = JellyfinInstall.shareRoot(folder).let { JellyfinInstall.composeVolume(it, it) }

    override suspend fun access(folder: String): FolderAccess = withContext(Dispatchers.IO) {
        when (val r = running()) {
            is Running.Flatpak -> if (flatpakSees(folder)) FolderAccess.Ready(folder) else FolderAccess.Restart("Flatpak")
            is Running.Container -> {
                inside(folder, mounts(r.name))?.let { return@withContext FolderAccess.Ready(it) }
                if (r.ours) return@withContext FolderAccess.Restart("Docker")
                val c = compose(r.name)
                val root = JellyfinInstall.shareRoot(folder)
                if (c != null && c.file.canWrite() && JellyfinInstall.composeWithVolume(c.file.readText(), c.service, volumeFor(folder)) != null)
                    FolderAccess.Restart("Docker", "Sykino adds the folder to ${c.file.name} (the old one is kept beside it as ${c.file.name}.before-sykino).")
                else FolderAccess.Manual(
                    "Your Jellyfin runs in Docker, set up outside Sykino, so it can only open the folders it was given when it was made. " +
                        "Add this folder to its volumes (in its docker-compose file, or with -v), then start it again:",
                    "$root:$root:ro")
            }
            Running.Other -> FolderAccess.Ready(folder)
        }
    }

    override suspend fun share(folders: List<String>, force: Boolean): String? = withContext(Dispatchers.IO) {
        val quiet = object : SetupProgress {
            override fun step(s: SetupStep) {}
            override fun fraction(f: Float?) {}
            override fun log(line: String) { recent.add(line) }
        }
        val r = running()
        val result = when (r) {
            // the Flatpak: allowed to read them, then restarted so it can
            is Running.Flatpak -> {
                val need = folders.filterNot(::flatpakSees)
                if (need.isEmpty() && !force) return@withContext keepDrives(folders, r).let { null }
                val flatpak = which("flatpak") ?: return@withContext "Flatpak is missing on this PC."
                for (cmd in JellyfinInstall.flatpakFolders(need, flatpak)) {
                    if (run(cmd, env = flatpakEnv, log = quiet::log) != 0) return@withContext "Jellyfin couldn't be given that folder."
                }
                restartFlatpak(flatpak, quiet)
            }
            // Sykino's container: made again with every folder it had plus these (the films stay, its settings live outside it)
            is Running.Container -> {
                val mounted = mounts(r.name)
                val need = folders.filter { inside(it, mounted) == null }
                when {
                    need.isEmpty() && !force -> null
                    need.isEmpty() -> if (run(docker("restart", r.name), seconds = 120, log = quiet::log) == 0) waitForJellyfin(InstallWay.OwnDocker, quiet)
                        else "Jellyfin couldn't be restarted."
                    r.ours -> docker(facts(), (mounted.map { it.second } + need).distinct(), emptyList(), quiet) ?: waitForJellyfin(InstallWay.OwnDocker, quiet)
                    else -> addToCompose(r.name, need, quiet)
                }
            }
            Running.Other -> null
        }
        if (result == null) keepDrives(folders, r)
        result
    }

    /** Restarts the Flatpak Jellyfin (Sykino's service, or the one running) and waits for it to answer. */
    private suspend fun restartFlatpak(flatpak: String, quiet: SetupProgress): String? {
        val unit = File(unitDir, unitName)
        if (unit.exists()) run(listOf("systemctl", "--user", "restart", unitName), log = quiet::log)
        else {
            run(listOf(flatpak, "kill", JellyfinInstall.FLATPAK_ID), env = flatpakEnv)
            delay(2500)
            // a service of the person's own may have brought it back already
            if (!answers()) {
                val log = File(home, ".cache/sykino-jellyfin.log").apply { parentFile.mkdirs() }
                runCatching {
                    Os.ownEnvironment(ProcessBuilder("setsid", "-f", flatpak, "run", "--command=jellyfin", JellyfinInstall.FLATPAK_ID, "--service"))
                        .apply { environment().putAll(flatpakEnv) }.redirectErrorStream(true).redirectOutput(log)
                        .redirectInput(ProcessBuilder.Redirect.from(File("/dev/null"))).start()
                }
            }
        }
        delay(1500)
        return waitForJellyfin(InstallWay.Flatpak, quiet)
    }

    /** The person's own Compose Jellyfin: the folders added to its file (a copy of the old one kept), then made again. */
    private suspend fun addToCompose(container: String, need: List<String>, quiet: SetupProgress): String? {
        val c = compose(container) ?: return "Jellyfin's Docker setup can't be changed by Sykino. Add the folder to it yourself."
        var text = c.file.readText()
        for (line in need.map(::volumeFor).distinct()) text = JellyfinInstall.composeWithVolume(text, c.service, line)
            ?: return "Jellyfin's docker-compose file can't be changed by Sykino. Add the folder to it yourself."
        val backup = File(c.file.path + ".before-sykino")
        runCatching { if (!backup.exists()) c.file.copyTo(backup); c.file.writeText(text) }.onFailure { return "Sykino can't write to ${c.file.path}." }
        val cmd = if (run(listOf("docker", "compose", "version"), seconds = 10, quiet = true) == 0) listOf("docker", "compose") else listOfNotNull(which("docker-compose"))
        if (cmd.isEmpty()) return "Docker Compose is missing on this PC."
        val args = cmd + listOfNotNull("--project-directory", c.dir.ifEmpty { c.file.parent }) +
            (if (c.project.isNotEmpty()) listOf("-p", c.project) else emptyList()) + listOf("-f", c.file.path, "up", "-d", c.service)
        if (run(args, seconds = 600, log = quiet::log) != 0) {
            // the old file back, so nothing is left half done
            runCatching { backup.copyTo(c.file, overwrite = true) }
            return explain("Docker didn't take the change, so nothing was changed.")
        }
        return waitForJellyfin(InstallWay.OwnDocker, quiet)
    }

    // --- drives not opened yet -------------------------------------------------------------------

    override suspend fun sleepingDrives(): List<app.sykino.client.data.SleepingDrive> = withContext(Dispatchers.IO) {
        val skip = setOf("swap", "crypto_LUKS", "LVM2_member", "linux_raid_member", "zfs_member", "bcache", "BitLocker", "iso9660", "udf", "squashfs")
        val system = listOf("efi", "microsoft reserved", "recovery", "bios boot", "swap")
        runCatching {
            val all = app.sykino.json.JSONObject(output(listOf("lsblk", "-J", "-l", "-b", "-o", "PATH,LABEL,SIZE,FSTYPE,MOUNTPOINTS,HOTPLUG,RM,TYPE,MODEL,PARTTYPENAME"), seconds = 10)
                ?: return@withContext emptyList()).optJSONArray("blockdevices") ?: return@withContext emptyList()
            var model: String? = null
            (0 until all.length()).map { all.getJSONObject(it) }.mapNotNull { d ->
                if (d.optString("type") == "disk") model = d.optString("model").takeIf { it.isNotBlank() && it != "null" }?.trim()
                val fs = d.optString("fstype").takeIf { it.isNotBlank() && it != "null" } ?: return@mapNotNull null
                val mounts = d.optJSONArray("mountpoints")?.let { m -> (0 until m.length()).mapNotNull { m.optString(it).takeIf { s -> s.isNotBlank() && s != "null" } } }.orEmpty()
                val kind = d.optString("parttypename").lowercase()
                if (fs in skip || mounts.isNotEmpty() || system.any { it in kind } || d.optLong("size") < 2_000_000_000L || d.optString("type") !in setOf("part", "disk")) return@mapNotNull null
                val name = d.optString("label").takeIf { it.isNotBlank() && it != "null" } ?: model ?: File(d.optString("path")).name
                app.sykino.client.data.SleepingDrive(name, d.optString("path"), d.optLong("size"), d.optBoolean("hotplug") || d.optBoolean("rm"))
            }
        }.getOrDefault(emptyList())
    }

    override suspend fun openDrive(device: String): Result<String> = withContext(Dispatchers.IO) {
        val udisks = which("udisksctl") ?: return@withContext Result.failure(IllegalStateException("This PC can't open drives from Sykino (udisks is missing). Open it in the file manager instead."))
        val out = StringBuilder()
        // the desktop's own password window comes up for a drive inside the PC (a USB disk opens without one)
        val code = run(listOf(udisks, "mount", "-b", device), seconds = 120) { out.appendLine(it) }
        val text = out.toString()
        val at = Regex(" at (/.+?)\\.?$", RegexOption.MULTILINE).find(text)?.groupValues?.get(1)
            ?: output(listOf("findmnt", "-n", "-o", "TARGET", "-S", device))?.lines()?.firstOrNull { it.isNotBlank() }?.trim()
        when {
            at != null -> Result.success(at)
            "AlreadyMounted" in text -> output(listOf("findmnt", "-n", "-o", "TARGET", "-S", device))?.trim()?.lines()?.firstOrNull()?.let { Result.success(it) }
                ?: Result.failure(IllegalStateException("The drive is open already."))
            "NotAuthorized" in text || "dismissed" in text.lowercase() -> Result.failure(IllegalStateException("The drive wasn't opened: no password was given."))
            "unknown filesystem" in text.lowercase() || "wrong fs type" in text.lowercase() ->
                Result.failure(IllegalStateException("This PC can't read that drive's format."))
            else -> Result.failure(IllegalStateException(if (code == 0) "The drive was opened, but Sykino couldn't find where." else "The drive couldn't be opened. Try it in the file manager."))
        }
    }

    // --- the drives keeper ----------------------------------------------------------------------

    /**
     * Remembers the drives [folders] are on and keeps a small service running that mounts them when the PC
     * starts or they're plugged in, and lets Jellyfin see a folder again when its drive comes back.
     */
    private fun keepDrives(folders: List<String>, r: Running = running()) = runCatching {
        val drives = folders.filter(JellyfinInstall::onDrive).mapNotNull { f ->
            output(listOf("findmnt", "-n", "-o", "UUID", "-T", f))?.trim()?.takeIf { it.isNotEmpty() && it != "-" }?.let { "$it\t$f" }
        }
        if (drives.isEmpty()) return@runCatching
        val config = File(System.getenv("XDG_CONFIG_HOME")?.takeIf { it.isNotEmpty() && home.path == System.getProperty("user.home") } ?: "$home/.config", "sykino")
        val list = File(config, "jellyfin-drives").apply { parentFile.mkdirs() }
        val lines = ((if (list.exists()) list.readLines() else emptyList()) + drives).filter { it.isNotBlank() }.distinct()
        list.writeText(lines.joinToString("\n") + "\n")
        val flatpak = which("flatpak") ?: "flatpak"
        val whenBack = when (r) {
            is Running.Flatpak -> if (File(unitDir, unitName).exists()) JellyfinInstall.flatpakWhenBack(unitName) else JellyfinInstall.flatpakWhenBackNoSystemd(flatpak)
            is Running.Container -> JellyfinInstall.dockerWhenBack(r.name)
            Running.Other -> ":"
        }
        val script = File(home, ".local/share/sykino/jellyfin-drives.sh").apply { parentFile.mkdirs() }
        val text = JellyfinInstall.drivesScript(list.path, whenBack)
        val changed = !script.exists() || script.readText() != text
        if (changed) script.writeText(text)
        if (which("systemctl") != null && run(listOf("systemctl", "--user", "show-environment"), seconds = 5, quiet = true) == 0) {
            val unit = File(unitDir, JellyfinInstall.DRIVES_UNIT)
            val unitText = JellyfinInstall.drivesUnit(script.path)
            if (!unit.exists() || unit.readText() != unitText) { unitDir.mkdirs(); unit.writeText(unitText) }
            run(listOf("systemctl", "--user", "daemon-reload"), quiet = true)
            run(listOf("systemctl", "--user", "enable", JellyfinInstall.DRIVES_UNIT), quiet = true)
            run(listOf("systemctl", "--user", if (changed) "restart" else "start", JellyfinInstall.DRIVES_UNIT), quiet = true)
        } else {
            // no systemd: started at every sign-in, and now when it isn't running yet
            File(home, ".config/autostart").apply { mkdirs() }.resolve("sykino-drives.desktop").writeText(
                "[Desktop Entry]\nType=Application\nName=Sykino drives\nComment=Keeps the drives with your films ready for Jellyfin\n" +
                    "Exec=/bin/sh \"${script.path.replace("\\", "\\\\").replace("\"", "\\\"")}\"\nNoDisplay=true\nX-GNOME-Autostart-enabled=true\n")
            val pid = File(System.getenv("XDG_RUNTIME_DIR") ?: "/tmp", "sykino-drives.pid")
            val alive = runCatching { ProcessHandle.of(pid.readText().trim().toLong()).map { it.isAlive }.orElse(false) }.getOrDefault(false)
            if (!alive || changed) {
                if (alive) runCatching { ProcessHandle.of(pid.readText().trim().toLong()).ifPresent { it.destroy() } }
                Os.ownEnvironment(ProcessBuilder("setsid", "-f", "/bin/sh", "-c", "echo \$\$ > ${JellyfinInstall.quote(pid.path)}; exec /bin/sh ${JellyfinInstall.quote(script.path)}"))
                    .redirectErrorStream(true).redirectOutput(File("/dev/null")).redirectInput(ProcessBuilder.Redirect.from(File("/dev/null"))).start()
            }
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
            // a connection that drops halfway carries on where it was
            val got = JellyfinInstall.patiently(progress::log) {
                val said = StringBuilder()
                val code = run(cmd, env = flatpakEnv, seconds = LONG_DOWNLOAD) { line ->
                    said.appendLine(line); progress.log(line); JellyfinInstall.flatpakProgress(line)?.let(progress::fraction)
                }
                (code == 0) to said.toString()
            }
            if (!got) return explain("Jellyfin couldn't be downloaded.")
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
            rootless = f.dockerRootless, gpu = File("/dev/dri").isDirectory, names = containerNames,
            missing = JellyfinInstall.shareRoots(folders).filterNot { File(it).exists() }.toSet())
        val script = JellyfinInstall.dockerScript(job)
        val pm = f.packages
        val root = RootJob(pm, if (f.docker == null) listOfNotNull(pm?.docker) else emptyList(),
            startDocker = !f.dockerRootless && (f.docker == null || !f.dockerRunning || !f.dockerEnabled), firewall = firewall,
            // Docker put on by Sykino: this person may use it from now on, so a folder added later needs no password
            joinDocker = if (f.docker == null) user else null) + extra
        dockerDirect = null
        // Docker used through root when this person can't use it themselves (not in the docker group yet)
        val dockerAsRoot = !f.dockerMine && !f.dockerRootless && !inDockerGroup()
        if (!root.empty || dockerAsRoot) asRoot(JellyfinInstall.rootScript(root, then = if (dockerAsRoot) script else ""), progress)?.let { return it }
        if (!dockerAsRoot) {
            val file = scriptFile(script)
            try {
                if (run(if (f.dockerRootless) listOf("/bin/sh", file.path) else withDocker(f, file), seconds = LONG_DOWNLOAD) { line -> progressLine(line, progress) } != 0)
                    return explain("Jellyfin couldn't be started in Docker.")
            } finally { file.parentFile.deleteRecursively() }
        }
        return null
    }

    // --- shared -----------------------------------------------------------------------------------

    /** The lines most recently seen, to say why something stopped. */
    internal val recent = LastLines()
    private var pull = JellyfinInstall.PullProgress()
    private var step: SetupStep? = null

    /** A line from a script: "@@ Step" moves the checklist on; Docker's download lines move its bar. */
    internal fun progressLine(line: String, progress: SetupProgress) {
        JellyfinInstall.PullProgress.part(line)?.let { pull = it; progress.fraction(it.start); return }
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
            run(if (helper != null) listOf(pkexec, helper.path, file.path) else listOf(pkexec, "/bin/sh", file.path), seconds = LONG_DOWNLOAD) { line -> progressLine(line, progress) }
        } finally { file.parentFile.deleteRecursively() }
        return when {
            code == 0 -> null
            code == JellyfinInstall.RESTART_CODE -> JellyfinInstall.NEEDS_RESTART
            // the script never started: the password window was closed, or there's none on this desktop
            step == null && "authentication agent" in recent.text() -> "This desktop couldn't show the password window."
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
        val text = recent.text()
        return when {
            // (a full disk makes everything else fail too, and often leaves no room to say why)
            "no space left" in text || diskFull("/var/lib/docker", "/var/lib", "/tmp", System.getProperty("user.home")) -> "This PC's disk is full."
            JellyfinInstall.noInternet(text) ->
                "The download didn't work. Is the internet on?"
            "toomanyrequests" in text || "rate limit" in text -> BUSY_DOCKER
            listOf("unable to lock database", "could not get lock", "unable to acquire the dpkg", "system management is locked", "waiting for process with pid").any { it in text } ->
                "This PC is installing something else right now. Wait until that's done, then try again."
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
        // (its first start on a slow or busy PC takes minutes)
        repeat(480) {
            if (answers()) { if (++good >= 2) return null } else good = 0
            delay(1000)
        }
        if (way == InstallWay.Flatpak) run(listOf("journalctl", "--user", "-u", unitName, "-n", "40", "--no-pager"), log = progress::log)
        else ownContainer()
            ?.let { run(docker("logs", "--tail", "40", it.trim()), log = progress::log) }
        return "Jellyfin was installed but didn't start. Restarting the computer usually sorts it out."
    }

    /** The real Jellyfin answering (its starting-up stand-in says "productName", in lower case, and has no Id). */
    private fun answers() = runCatching {
        (java.net.URI("$address/System/Info/Public").toURL().openConnection() as java.net.HttpURLConnection).run {
            connectTimeout = 1500; readTimeout = 1500
            responseCode == 200 && app.sykino.json.JSONObject(inputStream.bufferedReader().readText())
                .let { it.optString("ProductName").contains("Jellyfin") && it.optString("Id").isNotEmpty() }
        }
    }.getOrDefault(false)

    private fun portFree() = runCatching { java.net.ServerSocket().use { it.reuseAddress = true; it.bind(java.net.InetSocketAddress(port)) } }.isSuccess

    /** ufw's own switch; true when it can't be read, so a firewall is never overlooked. */
    private fun ufwOn(): Boolean = runCatching { File("/etc/ufw/ufw.conf").readLines() }.getOrNull()
        ?.lastOrNull { it.trim().startsWith("ENABLED=") }?.let { "yes" in it.lowercase() } ?: true

    internal fun active(unit: String, user: Boolean = false) = output(listOfNotNull("systemctl", "--user".takeIf { user }, "is-active", unit))?.trim() == "active"

    internal fun id(flag: String) = output(listOf("id", flag))?.trim()?.toIntOrNull() ?: 1000

    /** [cmd] on PATH, or in the usual places (a menu-started app may have a short PATH). */
    internal fun which(cmd: String) = (System.getenv("PATH").orEmpty().split(':') + listOf("/usr/local/bin", "/usr/bin", "/bin", "/usr/local/sbin", "/usr/sbin", "/sbin"))
        .filter { it.isNotEmpty() }.map { File(it, cmd) }.firstOrNull { it.canExecute() }?.path

    /** The container Sykino made, if there is one. */
    private fun ownContainer(running: Boolean = false): String? =
        output(docker("ps", if (running) "-q" else "-aq", "--filter", "label=${JellyfinInstall.LABEL}=yes"))?.lines()?.firstOrNull { it.isNotBlank() }?.trim()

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
            // their messages in English whatever the PC's language, so what went wrong can be read from them (explain)
            .apply { environment()["LC_ALL"] = "C.UTF-8"; environment().putAll(env) }.start()
        val reader = Thread {
            p.inputStream.bufferedReader().forEachLine { line ->
                if (line.isBlank()) return@forEachLine
                if (!quiet) { recent.add(line) }
                log?.invoke(line)
            }
        }.apply { isDaemon = true; start() }
        if (!p.waitFor(seconds, TimeUnit.SECONDS)) { p.destroyForcibly(); return -1 }
        reader.join(2000)
        p.exitValue()
    }.getOrDefault(-1)

    internal companion object {
        /** Starts the Flatpak Jellyfin at sign-in on PCs without systemd. */
        const val AUTOSTART = "jellyfin-sykino.desktop"
    }
}

/** Hardly anything left (under 50 MB) on a drive one of these folders is on. */
internal fun diskFull(vararg folders: String?): Boolean = folders.any { f ->
    f != null && File(f).let { it.exists() && it.totalSpace > 0 && it.usableSpace < 50_000_000 }
}
