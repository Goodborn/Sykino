// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.desktop

import app.sykino.json.JSONObject
import app.sykino.json.JSONArray
import app.sykino.client.data.KILL_SWITCH_HELD
import app.sykino.client.data.ArrClient
import app.sykino.client.data.AutoCheck
import app.sykino.client.data.AutoFolders
import app.sykino.client.data.AutomationInstaller
import app.sykino.client.data.AutomationKeys
import app.sykino.client.data.AutomationStack
import app.sykino.client.data.DesktopDocker
import app.sykino.client.data.DownarrSettings
import app.sykino.client.data.JellyfinInstall
import app.sykino.client.data.QBittorrent
import app.sykino.client.data.SeerrClient
import app.sykino.client.data.Service
import app.sykino.client.data.ServiceException
import app.sykino.client.data.ServiceHttp
import app.sykino.client.data.ServiceLink
import app.sykino.client.data.SetupProgress
import app.sykino.client.data.SetupStep
import app.sykino.client.data.UsenetProvider
import app.sykino.client.data.VpnSettings
import app.sykino.client.data.findServices
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Seerr, Radarr, Sonarr, Prowlarr, Bazarr and qBittorrent on this Windows PC, in Docker Desktop (installed first, behind
 * Windows' one Yes, when it's missing). Docker Desktop has no host networking, so every service sits on Sykino's own
 * Docker network "sykino" with its port published: the services reach each other by container name, Sykino reaches
 * them on 127.0.0.1, and Jellyfin (a Windows service) is reached at host.docker.internal. Each service's settings live
 * in a Docker volume of its own (databases and Windows folders don't mix); the films, shows and downloads folders are
 * shared at /data/… inside (see [WindowsDocker.layout]). [server] lends its Yes window and ways of running things.
 * The other parameters are for tests, which install into a corner of their own.
 */
/** About what Docker Desktop and Windows' Linux part take on the drive once installed (GB). */
private const val DOCKER_GB = 8L

class WindowsAutomationInstaller(
    private val server: WindowsServerInstaller,
    private val root: File = File(System.getenv("LOCALAPPDATA") ?: (System.getProperty("user.home") + "\\AppData\\Local"), "Sykino\\automation"),
    private val prefix: String = AutomationStack.NAME_PREFIX,
    private val label: String = AutomationStack.LABEL,
    private val network: String = DesktopDocker.NETWORK,
    private val portOffset: Int = 0,
    private val lookAtFirewall: Boolean = true,
    private val jellyfin: String = "http://127.0.0.1:8096",
    private val images: Map<Service, String> = AutomationStack.images,
    private val waitTries: Int = 90,
    private val minFreeGb: Long = 50,
) : AutomationInstaller {

    private val record = File(root, "keys.json")
    private val kept = File(root, "keys.kept.json")
    private val made = File(root, "setup.json")

    override fun installed() = record.exists()

    /** Left when set-up stopped for a restart: the next start of Sykino goes straight back to the set-up (once). */
    private val resume = File(root, "resume-setup")
    override var restartPending = false
        private set

    override fun resumeAfterRestart(): Boolean = resume.isFile && resume.delete()

    /**
     * Set-up waits for a restart: however Windows gets restarted (Restart now, the Start menu, an update), Sykino opens
     * by itself once they've signed in again (Run once: Windows removes the entry itself) and goes back to the set-up.
     */
    private fun waitForRestart() {
        restartPending = true
        WindowsDocker.quietWelcome()
        root.mkdirs(); resume.writeText(System.currentTimeMillis().toString())
        openOnce(true)
    }

    private fun openOnce(on: Boolean) {
        val exe = Os.windowsExe ?: return
        val key = "HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\RunOnce"
        server.run(if (on) listOf("reg", "add", key, "/v", "Sykino", "/t", "REG_SZ", "/d", "\"${exe.path}\"", "/f")
            else listOf("reg", "delete", key, "/v", "Sykino", "/f"), 20, quiet = true)
    }

    // (waiting for a restart, the entry stays)
    override suspend fun comesBack(on: Boolean) = withContext(Dispatchers.IO) { if (on || !restartPending) openOnce(on) }

    override fun restartNow(): String? {
        if (!restartPending) return "Nothing needs a restart."
        return if (server.run(listOf("shutdown", "/r", "/t", "5", "/c", "Sykino: restarting to finish setting up. Sykino opens again by itself."), 20, quiet = true) == 0) null
        else "Windows didn't restart. Restart it from the Start menu; Sykino opens again by itself."
    }

    private fun recorded() = AutomationKeys.fromJson(runCatching { record.readText() }.getOrNull())
    private fun volume(s: Service) = AutomationStack.container(s, prefix)

    // --- Docker ---------------------------------------------------------------------------------------

    private val docker get() = WindowsDocker.cli()

    /** Docker answering: its engine is running and this person may use it. */
    private fun dockerUp(seconds: Long = 15) = server.run(listOf(docker, "info", "--format", "{{.ServerVersion}}"), seconds, quiet = true) == 0

    /** True once Docker answers; opens Docker Desktop itself when it's installed but not running (after a restart, say). */
    override suspend fun keepRunning() = withContext(Dispatchers.IO) {
        if (!installed() || !WindowsDocker.installed()) return@withContext
        // started now if a restart left it off (requests wait meanwhile), and set to start at sign-in from now on. (Not
        // written while it runs: it'd look settled, and Docker Desktop writes its own back over it)
        if (dockerStarted()) {
            WindowsDocker.settle { dockerUp(10) }
            // an update cut short last time (the PC switched off in the middle): what it had set aside runs again
            recorded().links.forEach { mend(it.service) }
        }
        Unit
    }

    private fun dockerStarted(): Boolean {
        if (dockerUp()) return true
        if (!WindowsDocker.installed()) return false
        WindowsDocker.open()
        repeat(60) { if (dockerUp(10)) return true; Thread.sleep(3000) }
        return false
    }

    private fun docker(vararg args: String, seconds: Long = 120, log: ((String) -> Unit)? = null) =
        server.run(listOf(docker) + args, seconds, quiet = false, log = log)

    /** [image] downloaded: patiently (without internet it waits for it, and carries on where it was), and one already here will do. */
    private suspend fun pull(image: String, progress: SetupProgress? = null): Boolean =
        // (one named by its exact contents that's here is that very one)
        "@sha256:" in image && dockerOut("image", "inspect", image) != null || JellyfinInstall.patiently({ line -> progress?.log(line) }, here = { dockerOut("image", "inspect", image) != null }) {
            val said = StringBuilder()
            val line = LineWatch({ progress?.log(it) }) { LineWatch.reaches(image) }
            val code = server.run(listOf(docker, "pull", image), LONG_DOWNLOAD,
                // (ended by us: said in the words that mean "no internet", so it's tried again like any other lost line)
                stop = { line.back().also { if (it) said.appendLine("connection reset") } }) { server.remember(it); said.appendLine(it) }
            (code == 0) to said.toString()
        }

    private fun dockerOut(vararg args: String, seconds: Long = 30): String? = server.output(listOf(docker) + args, seconds)

    /** The apps of a set-up that stopped halfway which run already: Sykino's own, not ones to offer connecting instead. */
    private fun halfMade(): Set<Service> {
        if (installed()) return emptySet()
        val names = dockerOut("ps", "--filter", "label=$label=yes", "--format", "{{.Names}}")?.lines()?.map { it.trim() }.orEmpty()
        return AutomationStack.services.filter { AutomationStack.container(it, prefix) in names }.toSet()
    }

    /** An update that was cut short left [s]'s old container aside: it worked, so it has its name again and runs. */
    private fun mend(s: Service) {
        val name = AutomationStack.container(s, prefix)
        if (dockerOut("inspect", "-f", "{{.Name}}", "$name-old") == null) return
        docker("rm", "-f", name, seconds = 60)
        docker("stop", "$name-old", seconds = 120)   // (it may still be stopping: what's started now would end with it)
        if (docker("rename", "$name-old", name) == 0) docker("start", name)
    }

    // --- check ----------------------------------------------------------------------------------------

    override suspend fun check(folders: AutoFolders, resuming: Boolean): AutoCheck = withContext(Dispatchers.IO) {
        val installedDocker = WindowsDocker.installed()
        // (each question to Windows starts a PowerShell of its own, seconds on a slow PC: asked side by side, so the page is there sooner)
        val on = async { lookAtFirewall && firewallOn() }
        val entry = async { !lookAtFirewall || firewallEntryThere() }
        val home = async { if (lookAtFirewall) homeEntry() else null }
        val facts = async { if (installedDocker) "" else server.output(WindowsInstall.powershell(WindowsDocker.FACTS), 30).orEmpty() }
        val up = installedDocker && dockerUp()
        val free = existing(File(folders.films))?.usableSpace?.div(1_000_000_000)
        // Docker Desktop and Windows' Linux part take about 8 GB of the room asked for: once they're in (after the
        // restart, say) that part is used, so the rest isn't stopped for lacking it again
        val needGb = if (installedDocker) minFreeGb - DOCKER_GB else minFreeGb
        // Docker Desktop goes on Windows' own drive, which needn't be the films'
        val own = if (installedDocker) null else System.getenv("SystemDrive")?.let { existing(File("$it\\")) }?.usableSpace?.div(1_000_000_000)
        val missing = when {
            !installedDocker && !WindowsDocker.canRunLinux(facts.await()) ->
                "This PC can't run Docker Desktop. Turn on virtualization (VT-x or SVM) in the PC's firmware settings, then try again."
            else -> AutomationStack.roomShort(free, needGb, own, resuming, docker = DOCKER_GB)
        }
        val half = if (up) halfMade() else emptySet()
        val found = if (installed()) emptyList() else runCatching { findServices(jellyfin) }.getOrDefault(emptyList()).filter { it.service !in half }
        val ports = ports()
        // the Yes: for Docker Desktop (not for opening one that's only closed), and for the one firewall entry that lets the apps reach Jellyfin
        val needsYes = !installedDocker || !up && !WindowsDocker.wslReady() || !entry.await()
        AutoCheck(up, needsYes, found, ports.filter { (s, p) -> p != s.port + portOffset }, free, missing,
            // (already let through, by a set-up that stopped halfway, say: not asked again, and no second Yes for it)
            firewall = if (on.await() && !WindowsDocker.opens(home.await(), ports.values, Discovery_hasTailscale())) WindowsDocker.firewallCommands(ports.values.toList(), Discovery_hasTailscale()) else emptyList(),
            asks = "Windows asks about PowerShell: that's Sykino, press Yes")
    }

    private fun Discovery_hasTailscale() = runCatching { app.sykino.client.data.Discovery.hasTailscale() }.getOrDefault(false)

    private fun firewallOn() = server.output(WindowsInstall.powershell(
        "if (Get-NetFirewallProfile -PolicyStore ActiveStore | Where-Object { \$_.Enabled -eq 'True' }) { 'on' }"))?.trim() == "on"

    private fun firewallEntryThere() = server.output(WindowsInstall.powershell(
        "if (Get-NetFirewallRule -Group ${WindowsInstall.quote(WindowsDocker.GROUP)} -ErrorAction SilentlyContinue) { 'yes' }"))?.trim() == "yes"

    override suspend fun shutOut() = withContext(Dispatchers.IO) {
        // (only once they were let in: who chose to keep them out isn't asked again)
        lookAtFirewall && installed() && server.output(WindowsInstall.powershell(WindowsDocker.HOME_LET_IN))?.trim() == "yes" &&
            !server.output(WindowsInstall.powershell(WindowsDocker.BLOCKS)).isNullOrBlank() && firewallOn()
    }

    override suspend fun letBackIn() = withContext(Dispatchers.IO) {
        server.asAdmin(WindowsDocker.unblock().joinToString("\n"), Silent, "Windows' firewall couldn't be changed.")
    }

    private object Silent : SetupProgress {
        override fun step(s: SetupStep) {}
        override fun fraction(f: Float?) {}
        override fun log(line: String) {}
    }

    private fun homeEntry() = server.output(WindowsInstall.powershell(WindowsDocker.HOME_ENTRY))

    // --- install --------------------------------------------------------------------------------------

    override suspend fun install(folders: AutoFolders, openFirewall: Boolean, progress: SetupProgress): Pair<AutomationKeys?, String?> = withContext(Dispatchers.IO) {
        server.recent.clear()
        for (dir in listOf(folders.films, folders.shows, folders.downloads)) {
            if (!File(dir).isDirectory && !File(dir).mkdirs()) return@withContext null to "Sykino couldn't make the folder $dir."
        }
        ensureDocker(openFirewall, progress)?.let { return@withContext null to it }
        progress.step(SetupStep.Automation)
        progress.fraction(null)
        if (dockerOut("network", "inspect", network) == null && docker("network", "create", "--label", "$label=yes", network) != 0)
            return@withContext null to explain("Docker couldn't make its network for the apps.")
        val before = recorded().takeIf { it.links.isNotEmpty() } ?: AutomationKeys.fromJson(runCatching { kept.readText() }.getOrNull())
        val taken = ports()
        val ports = AutomationStack.services.associateWith { s -> before[s]?.url?.let { portOf(it) } ?: taken.getValue(s) }
        val keys = AutomationStack.services.associateWith { s -> before[s]?.key?.ifBlank { null } ?: AutomationStack.newKey() }
        val qbitUser = before[Service.QBittorrent]?.user?.ifBlank { null } ?: "sykino"
        val qbitPassword = before[Service.QBittorrent]?.password?.ifBlank { null } ?: AutomationStack.newPassword()
        val (shares, seen) = WindowsDocker.layout(folders)
        val tz = java.util.TimeZone.getDefault().id
        val id = DesktopDocker.ID
        // everything is pulled first, then given its settings and started: making a container downloads what's missing by
        // itself, but with two minutes for it, nothing on the ring, and no waiting for an internet that's gone
        for ((i, s) in AutomationStack.services.withIndex()) {
            progress.log("Downloading ${s.label}…")
            progress.fraction(i.toFloat() / AutomationStack.services.size)
            if (!pull(images.getValue(s), progress)) return@withContext null to explain("${s.label} couldn't be downloaded.")
        }
        progress.step(SetupStep.Connect)
        // settings before their first start (in a volume of the service's own; one with settings but no key of ours is made again)
        for (s in AutomationStack.services) {
            val files = seedFiles(s, ports.getValue(s), keys.getValue(s), qbitUser, qbitPassword, seen) ?: continue
            // (a set-up stopped right in [seed] leaves its helper, which keeps the volume from going: the app would then start
            // with that go's key and never answer to this one's)
            docker("rm", "-f", helper(s), seconds = 60)
            if (before[s] == null) { docker("rm", "-f", AutomationStack.container(s, prefix), seconds = 60); docker("volume", "rm", "-f", volume(s)) }
            if (dockerOut("volume", "inspect", volume(s)) == null) seed(s, files)?.let { return@withContext null to it }
        }
        for (s in AutomationStack.services) {
            val run = AutomationStack.dockerRun(s, "", emptyList(), id, id, tz, ports.getValue(s), prefix, label, images.getValue(s),
                desktop = DesktopDocker(shares))
            replaceAndRun(s, run)?.let { return@withContext null to it }
        }
        val links = mutableListOf<ServiceLink>()
        for (s in AutomationStack.services) {
            progress.log("Waiting for ${s.label}…")
            links += waitFor(s, "http://127.0.0.1:${ports.getValue(s)}", keys.getValue(s), qbitUser, qbitPassword)
                ?: return@withContext null to "${s.label} was installed but didn't start. Restarting the computer usually sorts it out."
        }
        val result = AutomationKeys(links, installed = true)
        root.mkdirs()
        record.writeSafely(result.toJson())
        kept.delete()
        made.writeSafely(JSONObject().put("shares", JSONArray(shares.map { "${it.first}|${it.second}" })).put("tz", tz)
            .put("films", folders.films).put("shows", folders.shows).put("downloads", folders.downloads)
            .put("seenFilms", seen.films).put("seenShows", seen.shows).put("seenDownloads", seen.downloads)
            .put("images", JSONObject(AutomationStack.services.associate { it.name to images.getValue(it) })).toString())
        result to null
    }

    /**
     * Docker Desktop running, this person allowed to use it, and Jellyfin reachable from the containers. Docker Desktop
     * and the firewall entry go in behind one Yes; null once Docker answers, else the problem in words.
     */
    private suspend fun ensureDocker(openFirewall: Boolean, progress: SetupProgress): String? {
        val installedDocker = WindowsDocker.installed()
        // Docker Desktop runs its apps in Windows' own Linux part (WSL): without it, it only shows "WSL isn't installed"
        val linux = WindowsDocker.wslReady()
        var restart = false
        restartPending = false
        // (Try again, after it was let through: no second Yes for what's already open)
        val letIn = openFirewall && lookAtFirewall && !WindowsDocker.opens(homeEntry(), ports().values, Discovery_hasTailscale())
        val firewall = (if (lookAtFirewall) WindowsDocker.jellyfinEntry() else emptyList()) +
            (if (letIn) WindowsDocker.firewallCommands(ports().values.toList(), Discovery_hasTailscale()) else emptyList())
        if (!installedDocker || !linux || letIn || lookAtFirewall && !firewallEntryThere()) {
            val user = (System.getenv("USERDOMAIN")?.let { "$it\\" } ?: "") + System.getProperty("user.name")
            val watch = object : SetupProgress by progress {
                override fun log(line: String) { if (line.trim() == WindowsDocker.RESTART) restart = true else progress.log(line) }
            }
            if (installedDocker && linux) progress.log("Letting the apps reach Jellyfin…")
            server.asAdmin(WindowsDocker.setupScript(!installedDocker, user, firewall, wsl = !linux), watch, "Getting Docker Desktop ready stopped with an error.")
                ?.let { return it }
        }
        // Windows' Linux part needs a restart before it works: say so, with Restart now (Sykino carries on by itself after)
        if (restart || !WindowsDocker.wslReady()) {
            waitForRestart()
            return RESTART_WORDS
        }
        if (dockerUp()) {
            // up already (it opens by itself after set-up's restart): its settings still have to say that it starts with
            // Windows, and without its window, or the apps would be gone after the next restart
            WindowsDocker.settle { dockerUp(10) }
            return if (dockerUp()) null else "Docker Desktop didn't start. Open it from the Start menu, then try again."
        }
        WindowsDocker.quietWelcome()
        progress.step(SetupStep.Automation)
        progress.log("Starting Docker Desktop…")
        WindowsDocker.open()
        repeat(100) { if (dockerUp(10)) { withContext(Dispatchers.IO) { WindowsDocker.settle { dockerUp(10) } }; return null }; delay(3000) }
        if (!installedDocker) { waitForRestart(); return RESTART_WORDS }
        return if (restart) "Docker Desktop is installed. Restart this PC, then open Sykino and press Set it up again."
        else "Docker Desktop didn't start. Open it from the Start menu, accept anything it asks, then try again."
    }

    /** The files [s] needs before its first start, as (path inside its volume, text); null for those that need none. */
    private fun seedFiles(s: Service, port: Int, key: String, user: String, password: String, seen: AutoFolders): Map<String, String>? = when (s) {
        Service.Radarr, Service.Sonarr, Service.Prowlarr -> mapOf("config.xml" to AutomationStack.servarrConfig(s, port, key))
        Service.QBittorrent -> mapOf("qBittorrent/qBittorrent.conf" to AutomationStack.qbitConfig(port, user, password, seen.downloads))
        Service.Bazarr -> mapOf("config/config.yaml" to AutomationStack.bazarrConfig(port))
        else -> null
    }

    /** The container that only carries [s]'s first settings into its volume, gone right after. */
    private fun helper(s: Service) = "$prefix-seed-${s.name.lowercase()}"

    /** A volume for [s] holding [files], put there through a container that never starts. */
    private fun seed(s: Service, files: Map<String, String>): String? {
        val dir = File(System.getenv("TEMP") ?: root.path, "sykino-seed-${s.name.lowercase()}").apply { deleteRecursively(); mkdirs() }
        val temp = helper(s)
        try {
            for ((path, text) in files) File(dir, path).apply { parentFile.mkdirs() }.writeText(text)
            if (docker("volume", "create", "--label", "$label=yes", volume(s)) != 0) return explain("Docker couldn't make a place for ${s.label}'s settings.")
            docker("rm", "-f", temp, seconds = 60)
            if (docker("create", "--name", temp, "-v", "${volume(s)}:/config", images.getValue(s)) != 0) return explain("Docker couldn't make a place for ${s.label}'s settings.")
            val copied = docker("cp", dir.path + "\\.", "$temp:/config/")
            docker("rm", "-f", temp, seconds = 60)
            return if (copied != 0) explain("${s.label}'s settings couldn't be put in place.") else null
        } finally { dir.deleteRecursively() }
    }

    /** Starts [run] (a `docker run` for [s]); a container of that name is replaced only when Sykino made it. */
    private fun replaceAndRun(s: Service, run: List<String>): String? {
        val name = AutomationStack.container(s, prefix)
        val mine = dockerOut("inspect", "-f", "{{index .Config.Labels \"$label\"}}", name)?.trim()
        if (mine != null) {
            if (mine != "yes") return "Another container is already called $name."
            docker("rm", "-f", name, seconds = 60)
        }
        // the run's words after "docker" are Docker's own
        return if (server.run(listOf(docker) + run.drop(1), 300) != 0) explain("${s.label} couldn't be started in Docker.") else null
    }

    // --- remove -----------------------------------------------------------------------------------------

    override suspend fun remove(settings: Boolean): String? = withContext(Dispatchers.IO) {
        if (!dockerUp()) {
            // Docker Desktop taken off the PC: nothing of ours is left in it
            if (!WindowsDocker.installed()) { if (settings) root.deleteRecursively() else record.delete(); return@withContext null }
            // only closed: the apps would be back the next time it opens, so it's opened to take them off for real
            if (!dockerStarted()) return@withContext "Docker Desktop didn't start. Open it from the Start menu, then try again."
        }
        val names = dockerOut("ps", "-aq", "--filter", "label=$label=yes")?.lines()?.filter { it.isNotBlank() }.orEmpty()
        // (and the helpers of a set-up that was stopped: they'd keep the settings' places from going)
        val helpers = dockerOut("ps", "-aq", "--filter", "name=^/?$prefix-seed-")?.lines()?.filter { it.isNotBlank() }.orEmpty()
        for (n in names + helpers) docker("rm", "-f", n, seconds = 60)
        if (settings) {
            dockerOut("volume", "ls", "-q", "--filter", "label=$label=yes")?.lines()?.filter { it.isNotBlank() }?.forEach { docker("volume", "rm", "-f", it) }
            docker("network", "rm", network)
            root.deleteRecursively()
        } else {
            // the settings stay, so their keys do too
            if (record.exists()) { kept.writeSafely(record.readText()); record.delete() }
        }
        null
    }

    // --- keys -----------------------------------------------------------------------------------------

    override suspend fun findKeys(links: List<ServiceLink>): List<ServiceLink> = withContext(Dispatchers.IO) {
        if (!WindowsDocker.installed() || !dockerUp()) return@withContext links
        val running = dockerOut("ps", "--format", "{{.Names}}\t{{.Ports}}")?.lines()?.mapNotNull { l -> l.split('\t').takeIf { it.size == 2 } }.orEmpty()
        links.map { l ->
            if (l.key.isNotBlank() || l.service.sign != Service.Sign.Key) return@map l
            val port = portOf(l.url) ?: return@map l
            val name = running.firstOrNull { (_, ports) -> Regex("""[:\s]$port->""").containsMatchIn(" $ports") }?.get(0) ?: return@map l
            val key = when (l.service) {
                Service.Radarr, Service.Sonarr, Service.Prowlarr -> dockerOut("exec", name, "cat", "/config/config.xml")
                    ?.let { Regex("<ApiKey>([^<]+)</ApiKey>").find(it)?.groupValues?.get(1) }
                Service.Bazarr -> dockerOut("exec", name, "cat", "/config/config/config.yaml")?.let(WindowsDocker::bazarrKey)
                Service.Seerr -> dockerOut("exec", name, "cat", "/app/config/settings.json")?.let(WindowsDocker::seerrKey)
                else -> null
            }
            if (key.isNullOrBlank()) l else l.copy(key = key.trim())
        }
    }

    // --- updates ----------------------------------------------------------------------------------------

    override suspend fun outdated(): List<Service> = withContext(Dispatchers.IO) {
        if (!installed()) return@withContext emptyList()
        val have = runCatching { JSONObject(made.readText()).getJSONObject("images") }.getOrNull() ?: return@withContext emptyList()
        have.keys().asSequence().mapNotNull { Service.named(it) }.filter { s -> images[s]?.let { have.optString(s.name) != it } == true }.toList()
    }

    override suspend fun restart(s: Service): String? = withContext(Dispatchers.IO) {
        if (!installed()) return@withContext "Sykino didn't set ${s.label} up on this PC, so it can't restart it."
        if (!dockerStarted()) return@withContext "Docker Desktop didn't start. Open it from the Start menu, then try again."
        val keys = recorded()
        val order = if (s == Service.QBittorrent && keys[Service.Vpn] != null) listOf(Service.Vpn, s) else listOf(s)
        for (x in order) if (docker("restart", AutomationStack.container(x, prefix), seconds = 120) != 0) return@withContext "${x.label} couldn't be restarted."
        null
    }

    private fun mine(s: Service): Boolean = installed() && recorded()[s] != null

    override suspend fun canPower(s: Service, url: String): Boolean = withContext(Dispatchers.IO) { mine(s) || LocalContainers.containerFor(s, url) != null }

    override suspend fun power(s: Service, url: String, on: Boolean, again: Boolean): String? = withContext(Dispatchers.IO) {
        if (!mine(s)) return@withContext LocalContainers.power(s, url, on, again)
        if (on) return@withContext restart(s)
        if (!dockerStarted()) return@withContext "Docker Desktop didn't start. Open it from the Start menu, then try again."
        // qBittorrent lives inside the VPN's network: it stops first when the VPN does
        val order = if (s == Service.Vpn && recorded()[Service.QBittorrent] != null) listOf(Service.QBittorrent, s) else listOf(s)
        for (x in order) if (docker("stop", AutomationStack.container(x, prefix), seconds = 120) != 0) return@withContext "${x.label} couldn't be stopped."
        null
    }

    override suspend fun update(progress: SetupProgress): String? = withContext(Dispatchers.IO) {
        val setup = runCatching { JSONObject(made.readText()) }.getOrNull() ?: return@withContext "Sykino doesn't know how these were set up."
        val vpn = VpnSettings.fromJson(setup.optJSONObject("vpn"))
        val todo = outdated().ifEmpty { return@withContext null }.let { t ->
            if (Service.Vpn in t && vpn != null) (t - Service.QBittorrent).sortedBy { it != Service.Vpn } + Service.QBittorrent else t
        }
        val keys = recorded()
        if (!dockerStarted()) return@withContext "Docker Desktop didn't start. Open it from the Start menu, then try again."
        server.recent.clear()
        progress.step(SetupStep.Automation)
        // every new version first (a failed download changes nothing), then each swapped, the old one kept aside
        todo.forEach { mend(it) }
        for (s in todo) {
            progress.log("Downloading ${s.label}…")
            if (!pull(images.getValue(s), progress)) return@withContext "The update couldn't download ${s.label}: " + explain("no connection")
        }
        for (s in todo) {
            val name = AutomationStack.container(s, prefix)
            val run = runFor(s, setup, keys, vpn)
            if (docker("rename", name, "$name-old") != 0) {
                todo.forEach { mend(it) }
                return@withContext "The update couldn't start: ${s.label}'s old version couldn't be set aside."
            }
            docker("stop", "$name-old", seconds = 120)
            if (server.run(listOf(docker) + run.drop(1), 300) != 0) { server.remember("start failed") }
        }
        progress.step(SetupStep.Connect)
        val back = mutableListOf<Service>()
        for (s in todo) {
            val l = keys[s] ?: continue
            progress.log("Waiting for ${s.label}…")
            if (waitFor(s, l.url, l.key, l.user, l.password) == null) back += s
        }
        for (s in todo) {
            val name = AutomationStack.container(s, prefix)
            if (s in back) { docker("rm", "-f", name, seconds = 60); docker("rename", "$name-old", name); docker("start", name) }
            else docker("rm", "-f", "$name-old", seconds = 60)
        }
        val dead = back.filter { s -> keys[s]?.let { l -> waitFor(s, l.url, l.key, l.user, l.password) } == null }
        if (dead.isNotEmpty()) return@withContext "${dead.joinToString(" and ") { it.label }} didn't start after updating, and the old version didn't come back either. Restarting the computer usually sorts it out."
        val im = setup.getJSONObject("images")
        for (s in todo - back.toSet()) im.put(s.name, images.getValue(s))
        made.writeSafely(setup.toString())
        if (back.isEmpty()) null else "${back.joinToString(" and ") { it.label }} didn't start after updating, so the old version is back."
    }

    override fun folders(): AutoFolders? = runCatching { JSONObject(made.readText()) }.getOrNull()?.let {
        AutoFolders(it.optString("films").ifBlank { return@let null }, it.optString("shows"), it.optString("downloads"))
    }

    override fun inside(keys: AutomationKeys): Map<Service, String> =
        keys.links.associate { it.service to "http://${AutomationStack.container(it.service, prefix)}:${portOf(it.url) ?: it.service.port}" }

    override fun jellyfinInside(port: Int) = "http://${DesktopDocker.HOST}:$port"

    override fun seen(folders: AutoFolders): AutoFolders = WindowsDocker.layout(folders).second

    // --- the extras -------------------------------------------------------------------------------------

    private fun setupRecord(folders: AutoFolders): JSONObject = runCatching { JSONObject(made.readText()) }.getOrNull() ?: run {
        val (shares, seen) = WindowsDocker.layout(folders)
        JSONObject().put("shares", JSONArray(shares.map { "${it.first}|${it.second}" })).put("tz", java.util.TimeZone.getDefault().id)
            .put("films", folders.films).put("shows", folders.shows).put("downloads", folders.downloads)
            .put("seenFilms", seen.films).put("seenShows", seen.shows).put("seenDownloads", seen.downloads)
            .put("images", JSONObject(AutomationStack.services.associate { it.name to AutomationStack.images.getValue(it) }))
            .also { root.mkdirs(); made.writeSafely(it.toString()) }
    }

    private fun shares(setup: JSONObject) = setup.optJSONArray("shares")?.let { a ->
        (0 until a.length()).map { a.getString(it).substringBeforeLast('|') to a.getString(it).substringAfterLast('|') }
    }.orEmpty()

    /** [s]'s container as it's made now (qBittorrent inside the VPN's network when there is one). */
    private fun runFor(s: Service, setup: JSONObject, keys: AutomationKeys, vpn: VpnSettings?): List<String> {
        val tz = setup.optString("tz"); val id = DesktopDocker.ID
        val downarr = DownarrSettings.fromJson(setup.optJSONObject("downarr"))
        val direct = setup.optString("downloads") + "\\direct"
        val seenDirect = setup.optString("seenDownloads") + "/direct"
        fun inside(x: Service) = keys[x]?.let { it.copy(url = "http://${AutomationStack.container(x, prefix)}:${portOf(it.url) ?: x.port}") }
        if (s == Service.Downarr && downarr != null) {
            val l = keys[Service.Downarr] ?: error("no Downarr record")
            return AutomationStack.downarrRun(downarr, "", portOf(l.url) ?: AutomationStack.DOWNARR_PORT, l.key, inside(Service.Radarr), inside(Service.Sonarr),
                seenDirect, id, id, tz, prefix, label, images.getValue(s), desktop = true)
        }
        if (s == Service.JDownloader && downarr != null) return AutomationStack.jdownloaderRun(downarr, "", direct, id, id, tz, prefix, label, images.getValue(s), desktop = true)
        val qbitPort = portOf(keys[Service.QBittorrent]?.url ?: "") ?: Service.QBittorrent.port
        if (s == Service.Vpn && vpn != null) {
            val ctl = keys[Service.Vpn] ?: error("no VPN record")
            val subnet = dockerOut("network", "inspect", network, "-f", "{{(index .IPAM.Config 0).Subnet}}")?.trim()
            return AutomationStack.vpnRun(vpn, qbitPort, portOf(ctl.url) ?: (Service.Vpn.port + portOffset), ctl.key, listOfNotNull(subnet),
                tz, prefix, label, images.getValue(s), desktop = true)
        }
        val port = portOf(keys[s]?.url ?: "") ?: (if (s == Service.Sabnzbd) AutomationStack.SABNZBD_PORT else s.port)
        return AutomationStack.dockerRun(s, "", emptyList(), id, id, tz, port, prefix, label, images.getValue(s),
            network = if (s == Service.QBittorrent && vpn != null) "container:" + AutomationStack.container(Service.Vpn, prefix) else network,
            desktop = DesktopDocker(shares(setup)))
    }

    override suspend fun addUsenet(provider: UsenetProvider, folders: AutoFolders, progress: SetupProgress): Pair<ServiceLink?, String?> = withContext(Dispatchers.IO) {
        if (!installed()) return@withContext null to "Automation isn't set up on this PC."
        if (!dockerStarted()) return@withContext null to "Docker Desktop didn't start. Open it from the Start menu, then try again."
        val setup = setupRecord(folders)
        val keys = recorded()
        val s = Service.Sabnzbd
        val port = keys[s]?.url?.let { portOf(it) } ?: (AutomationStack.SABNZBD_PORT + portOffset).let { want -> (want until want + 50).first { free(it) } }
        val key = keys[s]?.key?.ifBlank { null } ?: AutomationStack.newKey()
        // (downloaded before anything is taken away: without internet the one that's there stays)
        progress.step(SetupStep.Automation)
        if (!pull(images.getValue(s), progress)) return@withContext null to explain("SABnzbd couldn't be downloaded.")
        // the provider's details are SABnzbd's own settings, made fresh each time (a new provider replaces the old)
        for (c in listOf(AutomationStack.container(s, prefix), helper(s))) docker("rm", "-f", c, seconds = 60)
        docker("volume", "rm", "-f", volume(s))
        seed(s, mapOf("sabnzbd.ini" to AutomationStack.sabConfig(port, key, AutomationStack.newKey(), setup.optString("seenDownloads"), provider)))?.let { return@withContext null to it }
        replaceAndRun(s, runFor(s, setup, keys.with(ServiceLink(s, "http://127.0.0.1:$port", key)), null))?.let { return@withContext null to it }
        progress.step(SetupStep.Connect)
        val link = waitFor(s, "http://127.0.0.1:$port", key, "", "") ?: return@withContext null to "SABnzbd was installed but didn't start."
        record.writeSafely(keys.with(link).toJson())
        setup.getJSONObject("images").put(s.name, images.getValue(s))
        made.writeSafely(setup.toString())
        link to null
    }

    override suspend fun setDownarr(d: DownarrSettings?, folders: AutoFolders, progress: SetupProgress): Pair<ServiceLink?, String?> = withContext(Dispatchers.IO) {
        if (!installed()) return@withContext null to "Automation isn't set up on this PC."
        if (!dockerStarted()) return@withContext null to "Docker Desktop didn't start. Open it from the Start menu, then try again."
        val setup = setupRecord(folders)
        var keys = recorded()
        for (x in listOf(Service.Downarr, Service.JDownloader)) docker("rm", "-f", AutomationStack.container(x, prefix), seconds = 60)
        if (d == null) {
            keys = keys.without(Service.Downarr)
            setup.remove("downarr")
            setup.getJSONObject("images").apply { remove(Service.Downarr.name); remove(Service.JDownloader.name) }
            record.writeSafely(keys.toJson()); made.writeSafely(setup.toString())
            return@withContext null to null
        }
        val port = keys[Service.Downarr]?.url?.let { portOf(it) } ?: (AutomationStack.DOWNARR_PORT + portOffset).let { want -> (want until want + 50).first { free(it) } }
        val link = ServiceLink(Service.Downarr, "http://127.0.0.1:$port", keys[Service.Downarr]?.key?.ifBlank { null } ?: AutomationStack.newKey())
        keys = keys.with(link)
        setup.put("downarr", d.toJson())
        setup.getJSONObject("images").put(Service.Downarr.name, images.getValue(Service.Downarr)).put(Service.JDownloader.name, images.getValue(Service.JDownloader))
        for (sub in listOf("films", "shows")) File(setup.optString("downloads") + "\\direct\\" + sub).mkdirs()
        progress.step(SetupStep.Automation)
        for (x in listOf(Service.JDownloader, Service.Downarr)) {
            if (!pull(images.getValue(x), progress)) return@withContext null to explain("${x.label} couldn't be downloaded.")
        }
        for (x in listOf(Service.JDownloader, Service.Downarr)) replaceAndRun(x, runFor(x, setup, keys, null))?.let { return@withContext null to it }
        progress.step(SetupStep.Connect)
        waitFor(Service.Downarr, link.url, link.key, "", "") ?: return@withContext null to "Downarr was installed but didn't start."
        record.writeSafely(keys.toJson()); made.writeSafely(setup.toString())
        link to null
    }

    /**
     * Switches the VPN on, off or to other details. When turning it on fails halfway (its container won't start, say)
     * the kill switch holds: it stays on and downloads stay stopped, never going out without it unasked ("Download
     * without the VPN" is the person's own choice). Other details that fail put the earlier VPN back.
     */
    override suspend fun setVpn(vpn: VpnSettings?, folders: AutoFolders, progress: SetupProgress): Pair<ServiceLink?, String?> {
        val before = withContext(Dispatchers.IO) { runCatching { VpnSettings.fromJson(setupRecord(folders).optJSONObject("vpn")) }.getOrNull() }
        val result = switchVpn(vpn, folders, progress)
        if (result.second == null || !installed() || before == vpn) return result
        if (vpn != null && before == null) return result.first to KILL_SWITCH_HELD
        runCatching { switchVpn(before, folders, progress) }
        return null to result.second
    }

    private suspend fun switchVpn(vpn: VpnSettings?, folders: AutoFolders, progress: SetupProgress): Pair<ServiceLink?, String?> = withContext(Dispatchers.IO) {
        if (!installed()) return@withContext null to "Automation isn't set up on this PC."
        if (!dockerStarted()) return@withContext null to "Docker Desktop didn't start. Open it from the Start menu, then try again."
        val setup = setupRecord(folders)
        var keys = recorded()
        val qbit = keys[Service.QBittorrent] ?: return@withContext null to "qBittorrent isn't Sykino's own here."
        if (vpn != null) {
            val port = keys[Service.Vpn]?.url?.let { portOf(it) } ?: (Service.Vpn.port + portOffset).let { want -> (want until want + 50).first { free(it) } }
            keys = keys.with(ServiceLink(Service.Vpn, "http://127.0.0.1:$port", keys[Service.Vpn]?.key?.ifBlank { null } ?: AutomationStack.newKey()))
            setup.put("vpn", vpn.toJson())
            setup.getJSONObject("images").put(Service.Vpn.name, images.getValue(Service.Vpn))
        } else {
            keys = keys.without(Service.Vpn)
            setup.remove("vpn")
            setup.getJSONObject("images").remove(Service.Vpn.name)
        }
        progress.step(SetupStep.Automation)
        if (vpn != null && !pull(images.getValue(Service.Vpn), progress)) return@withContext null to explain("The VPN couldn't be downloaded.")
        // kill switch: a VPN being turned on counts as on from here, so a failure below leaves downloads stopped
        // rather than going out without it
        if (vpn != null) { record.writeSafely(keys.toJson()); made.writeSafely(setup.toString()) }
        // the old qBittorrent goes first: the VPN's container takes over its page's port
        for (x in listOf(Service.QBittorrent, Service.Vpn)) docker("rm", "-f", AutomationStack.container(x, prefix), seconds = 60)
        if (vpn != null) replaceAndRun(Service.Vpn, runFor(Service.Vpn, setup, keys, vpn))?.let { return@withContext keys[Service.Vpn] to it }
        replaceAndRun(Service.QBittorrent, runFor(Service.QBittorrent, setup, keys, vpn))?.let { return@withContext keys[Service.Vpn] to it }
        progress.step(SetupStep.Connect)
        waitFor(Service.QBittorrent, qbit.url, "", qbit.user, qbit.password) ?: return@withContext keys[Service.Vpn] to "qBittorrent didn't start again."
        record.writeSafely(keys.toJson()); made.writeSafely(setup.toString())
        keys[Service.Vpn] to null
    }

    // --- shared -----------------------------------------------------------------------------------------

    /** Each service's usual port (plus the tests' offset), or the next free one when something else has it. */
    private fun ports(): Map<Service, Int> {
        val taken = mutableSetOf<Int>()
        // (a set-up that stopped halfway holds its own ports: it's made again there)
        val half = if (dockerUp()) halfMade() else emptySet()
        return AutomationStack.services.associateWith { s ->
            val want = s.port + portOffset
            val p = (want until want + 50).firstOrNull { it !in taken && (free(it) || it == want && s in half) } ?: want
            taken += p
            p
        }
    }

    /**
     * Nothing answers on [port]. Asked by connecting, not by listening on it: Windows Firewall asks "Allow Sykino?"
     * the moment a program listens.
     */
    private fun free(port: Int) = runCatching { java.net.Socket().use { it.connect(java.net.InetSocketAddress("127.0.0.1", port), 400) } }.isFailure

    private fun portOf(url: String) = runCatching { java.net.URI(url).port }.getOrNull()?.takeIf { it > 0 }

    private fun existing(f: File): File? = generateSequence(f) { it.parentFile }.firstOrNull { it.exists() }

    /** What went wrong, in words, from the last lines seen; [otherwise] when they don't say. */
    private fun explain(otherwise: String): String {
        val text = server.recent.text()
        return when {
            diskFull(System.getenv("SystemDrive")?.plus("\\"), System.getProperty("user.home")) -> "This PC's disk is full."
            JellyfinInstall.noInternet(text) ->
                "Docker couldn't download the apps. Is the internet on?"
            "toomanyrequests" in text || "rate limit" in text -> BUSY_DOCKER
            "no space left" in text || "disk is full" in text -> "Docker Desktop's disk is full."
            "port is already allocated" in text || "address already in use" in text -> "Another program uses a port the apps need. Restarting the computer usually sorts it out."
            "access is denied" in text || "permission denied" in text || "docker-users" in text ->
                "Windows hasn't let you use Docker yet. Sign out of Windows and back in, then try again."
            else -> otherwise
        }
    }

    /** Waits for [s] to answer with its key, and returns how to reach it (Seerr and Bazarr make their own keys, read once they're there). */
    private suspend fun waitFor(s: Service, url: String, key: String, user: String, password: String): ServiceLink? {
        repeat(waitTries) {
            val link = when (s) {
                Service.Seerr -> dockerOut("exec", AutomationStack.container(s, prefix), "cat", "/app/config/settings.json")?.let(WindowsDocker::seerrKey)?.let { ServiceLink(s, url, it) }
                Service.Bazarr -> dockerOut("exec", AutomationStack.container(s, prefix), "cat", "/config/config/config.yaml")?.let(WindowsDocker::bazarrKey)?.let { ServiceLink(s, url, it) }
                Service.QBittorrent -> ServiceLink(s, url, user = user, password = password)
                else -> ServiceLink(s, url, key)
            }
            if (link != null && answers(link)) return link
            delay(2000)
        }
        return null
    }

    private suspend fun answers(l: ServiceLink): Boolean = try {
        when (l.service) {
            Service.Radarr, Service.Sonarr, Service.Prowlarr -> ArrClient(l).status().version.isNotEmpty()
            Service.Seerr -> SeerrClient(l).version().isNotEmpty()
            Service.QBittorrent -> QBittorrent(l).version().isNotEmpty()
            Service.Sabnzbd -> app.sykino.client.data.Sabnzbd(l).version().isNotEmpty()
            Service.Downarr -> object : ServiceHttp(l) { override fun headers(b: app.sykino.sys.HttpHeaders) { b.header("X-API-Key", l.key) } }
                .obj("/api/v1/status").has("version")
            Service.Bazarr -> object : ServiceHttp(l) { override fun headers(b: app.sykino.sys.HttpHeaders) { b.header("X-API-KEY", l.key) } }
                .obj("/api/system/status").has("data")
            Service.FlareSolverr -> ServiceHttp(l).obj("/").has("version")
            else -> false
        }
    } catch (e: ServiceException) { false } catch (e: Exception) { false }
}

/**
 * What the Windows automation setup needs that can be checked without Windows: where Docker Desktop is, how the
 * Windows folders show up inside the containers, and the PowerShell behind its one Yes.
 */
/** Said when set-up has to wait for a restart (the set-up screen shows Restart now with it). */
private const val RESTART_WORDS = "Windows needs one restart to finish getting ready. Press Restart now: Sykino opens again by itself afterwards and you carry on from here."

object WindowsDocker {
    private val programFiles get() = System.getenv("ProgramFiles") ?: "C:\\Program Files"
    val app: String get() = "$programFiles\\Docker\\Docker\\Docker Desktop.exe"
    /** Sykino's own automation is set up on this PC, so Docker Desktop has to run whenever the PC does. */
    val hasAutomation: Boolean get() = System.getenv("LOCALAPPDATA")?.let { File(it, "Sykino\\automation\\keys.json").isFile } == true

    /**
     * Docker Desktop as automation needs it: started when someone signs in to Windows (its own default is off, so after
     * a restart Seerr, Radarr and the rest stayed down until someone opened it, and requests from phones failed), and
     * without its own window (it opened over Sykino, asking to sign in, at every start). Its other settings stay.
     */
    private fun noWindow() = runCatching {
        // (while it runs they wouldn't count, only look right: it keeps its own in memory)
        if (isOpen()) return@runCatching
        val f = settingsFile() ?: return@runCatching
        val o = runCatching { JSONObject(f.readText()) }.getOrNull() ?: JSONObject()
        if (settled(o)) return@runCatching
        f.parentFile.mkdirs()
        f.writeText(o.put("OpenUIOnStartupDisabled", true).put("AutoStart", true).put("DisplayedOnboarding", true).toString(2))
    }

    /**
     * Keeps the welcome pages away that would open over Sykino the first time Windows' Linux part and Docker Desktop run
     * (after set-up's restart, "Welcome to WSL" and Docker's "sign in" both stood in front of it): WSL is told its
     * welcome was seen, Docker Desktop's settings are there before it first starts, and it isn't started at the next
     * sign-in by its installer's own entry. Sykino starts it itself, and it starts with Windows from then on ([noWindow]).
     */
    fun quietWelcome() {
        fun reg(vararg words: String) = runCatching {
            ProcessBuilder("reg", *words).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start().waitFor(20, java.util.concurrent.TimeUnit.SECONDS)
        }
        val windows = "HKCU\\Software\\Microsoft\\Windows\\CurrentVersion"
        reg("add", "$windows\\Lxss", "/v", "OOBEComplete", "/t", "REG_DWORD", "/d", "1", "/f")
        // (when its own settings say it starts with Windows, the entry is right and stays)
        val starts = settingsFile()?.let { f -> runCatching { JSONObject(f.readText()).optBoolean("AutoStart") }.getOrNull() } == true
        if (installed() && !starts) reg("delete", "$windows\\Run", "/v", "Docker Desktop", "/f")
        noWindow()
    }

    private fun settingsFile() = System.getenv("APPDATA")?.let { java.io.File(it, "Docker\\settings-store.json") }
    private fun settled(o: JSONObject) =
        o.optBoolean("OpenUIOnStartupDisabled") && o.optBoolean("AutoStart") && o.optBoolean("DisplayedOnboarding")

    /**
     * Docker Desktop keeps its settings in memory while it runs and writes them all back, so [noWindow] written before its
     * first start or while it runs was lost (its window then opened over Sykino with "Welcome to Docker, sign in", and
     * it didn't start with Windows). Once it's up: when they didn't stick, it's closed, they're written and it's started
     * again. All that runs in it stops meanwhile, so what ran is started again after, the person's own containers too.
     * True when nothing was needed or it's back up.
     */
    fun settle(up: () -> Boolean): Boolean {
        val f = settingsFile() ?: return true
        if (runCatching { settled(JSONObject(f.readText())) }.getOrDefault(false)) return true
        val ran = runCatching {
            val p = ProcessBuilder(cli(), "ps", "-q", "--no-trunc").redirectError(ProcessBuilder.Redirect.DISCARD).start()
            p.inputStream.bufferedReader().readLines().map { it.trim() }.filter { it.isNotEmpty() }.also { p.waitFor() }
        }.getOrDefault(emptyList())
        close()
        open()
        repeat(60) {
            if (up()) {
                // (one that runs again already is left as it is)
                if (ran.isNotEmpty()) run(cli(), "start", *ran.toTypedArray())
                return true
            }
            Thread.sleep(3000)
        }
        return false
    }

    /** Docker Desktop itself is open, whether or not it answers yet. */
    private fun isOpen() = ProcessHandle.allProcesses().anyMatch { it.info().command().orElse("").endsWith("\\Docker Desktop.exe", ignoreCase = true) }

    /**
     * Opens Docker Desktop without its window, and with Windows from then on. One that's open already is left alone: on a
     * busy PC it takes its time to answer, and starting it again only brought its window up over Sykino.
     */
    fun open() {
        if (isOpen()) return
        noWindow()
        runCatching { ProcessBuilder(app).start() }
    }

    private fun run(vararg cmd: String) = runCatching {
        ProcessBuilder(*cmd).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
            .let { p -> if (p.waitFor(90, java.util.concurrent.TimeUnit.SECONDS)) p.exitValue() else { p.destroyForcibly(); -1 } }
    }.getOrDefault(-1)

    /** Closes Docker Desktop and its Linux part: its own command (4.37 and later), an older one the hard way. */
    private fun close() {
        if (run(cli(), "desktop", "stop") == 0) return
        for (exe in listOf("Docker Desktop.exe", "com.docker.backend.exe")) run("taskkill", "/IM", exe, "/F", "/T")
        run("wsl.exe", "--terminate", "docker-desktop")
    }

    /** Whether Docker Desktop starts when someone signs in to Windows. (Only while it's closed: it writes its settings back when it closes.) */
    fun autoStart(on: Boolean) = runCatching {
        val f = settingsFile()?.takeIf { it.isFile } ?: return@runCatching
        f.writeText(JSONObject(f.readText()).put("AutoStart", on).toString(2))
    }

    /**
     * Closes Docker Desktop, its Linux part with it (that holds the memory), and keeps it from starting at sign-in.
     * Whether it did start then, to put back later; null when that isn't known.
     */
    fun quit(): Boolean? {
        val was = settingsFile()?.let { f -> runCatching { JSONObject(f.readText()).optBoolean("AutoStart") }.getOrNull() }
        close()
        autoStart(false)
        return was
    }
    private val cliPath: String get() = "$programFiles\\Docker\\Docker\\resources\\bin\\docker.exe"
    /** Docker Desktop's own installer (always the current one). */
    const val DOWNLOAD = "https://desktop.docker.com/win/main/amd64/Docker%20Desktop%20Installer.exe"
    /** The firewall group of the entry that lets the containers reach Jellyfin. */
    const val GROUP = "Sykino automation"
    /** A line the setup script prints when Windows needs a restart before Docker can work. */
    const val RESTART = "RESTART"
    /** Where the containers come from, as Jellyfin sees them: Docker Desktop's own address ranges. */
    const val DOCKER_RANGES = "172.16.0.0/12,192.168.0.0/16,10.0.0.0/8"

    fun installed() = File(cliPath).isFile || File(app).isFile

    /**
     * Windows' Linux part (WSL 2) is really there, not only the stand-in that asks to "press any key to install": the
     * WSL app (Program Files\\WSL), or an older Windows 10's own WSL 2 kernel.
     */
    fun wslReady(): Boolean {
        val windir = System.getenv("SystemRoot") ?: "C:\\Windows"
        return File("$programFiles\\WSL\\wsl.exe").isFile || File("$windir\\System32\\lxss\\tools\\kernel").isFile
    }
    /** Docker's command: its full path (this program started before Docker was there, so its PATH has no Docker). */
    fun cli() = if (File(cliPath).isFile) cliPath else "docker"

    /** What it asks Windows about virtualization. */
    const val FACTS = "\$c = Get-CimInstance Win32_ComputerSystem; \$p = Get-CimInstance Win32_Processor | Select-Object -First 1; " +
        "'hypervisor=' + \$c.HypervisorPresent; 'firmware=' + \$p.VirtualizationFirmwareEnabled; 'build=' + [Environment]::OSVersion.Version.Build"

    /** Whether [facts] (the answers to [FACTS]) say Windows can run a Linux VM (WSL 2): Windows 10 2004 or later, virtualization on. */
    fun canRunLinux(facts: String): Boolean {
        if (facts.isBlank()) return true   // couldn't ask: Docker Desktop's own installer will say
        val m = facts.lines().mapNotNull { l -> l.split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0].trim() to it[1].trim() } }.toMap()
        val build = m["build"]?.toIntOrNull() ?: 99999
        val on = m["hypervisor"].equals("True", true) || m["firmware"].equals("True", true) || m["firmware"].isNullOrBlank()
        return build >= 19041 && on
    }

    /**
     * Where the services see the PC's folders: [folders]' common parent as one "/data" when they share a folder
     * (a finished download then moves into the library as a hard link, instantly), else each at its own
     * /data/films, /data/shows, /data/downloads. Pairs of (folder on the PC, where it shows up inside), and the
     * folders as the services name them.
     */
    fun layout(folders: AutoFolders): Pair<List<Pair<String, String>>, AutoFolders> {
        fun parts(p: String) = p.replace('\\', '/').trim('/').split('/').filter { it.isNotEmpty() }
        val all = listOf(folders.films, folders.shows, folders.downloads).map(::parts)
        var common = all.map { it.dropLast(1) }.reduce { a, b -> a.zip(b).takeWhile { (x, y) -> x.equals(y, true) }.map { it.first } }
        if (common.size >= 2) {
            val pc = folders.films.replace('/', '\\').trimEnd('\\').let { f -> f.split('\\').take(common.size).joinToString("\\") }
            fun inside(p: List<String>) = "/data/" + p.drop(common.size).joinToString("/")
            return listOf(pc to "/data") to AutoFolders(inside(all[0]), inside(all[1]), inside(all[2]))
        }
        return listOf(folders.films to DesktopDocker.FILMS, folders.shows to DesktopDocker.SHOWS, folders.downloads to DesktopDocker.DOWNLOADS) to
            AutoFolders(DesktopDocker.FILMS, DesktopDocker.SHOWS, DesktopDocker.DOWNLOADS)
    }

    fun seerrKey(text: String): String? = runCatching { JSONObject(text).getJSONObject("main").optString("apiKey").ifBlank { null } }.getOrNull()

    fun bazarrKey(text: String): String? = runCatching {
        val lines = text.lines()
        val auth = lines.indexOfFirst { it.trimEnd() == "auth:" }.takeIf { it >= 0 } ?: return@runCatching null
        lines.drop(auth + 1).takeWhile { it.startsWith(" ") }.firstOrNull { it.trim().startsWith("apikey:") }
            ?.substringAfter("apikey:")?.trim()?.trim('\'', '"')?.ifBlank { null }
    }.getOrNull()

    /** The firewall entry that lets the containers (Docker's own address ranges) reach Jellyfin and nothing else of Jellyfin's. */
    fun jellyfinEntry(): List<String> = listOf(
        "Remove-NetFirewallRule -Group ${WindowsInstall.quote(GROUP)} -ErrorAction SilentlyContinue",
        "New-NetFirewallRule -DisplayName ${WindowsInstall.quote("Jellyfin (for Sykino's automation apps)")} -Group ${WindowsInstall.quote(GROUP)} " +
            "-Direction Inbound -Action Allow -Program ${WindowsInstall.quote(WindowsInstall.program)} -Protocol TCP -RemoteAddress $DOCKER_RANGES -Profile Any | Out-Null",
    )

    /** The apps' own pages and Seerr for the family's devices, from the home network (and Tailscale) only, through Docker's program. */
    fun firewallCommands(ports: List<Int>, tailscale: Boolean): List<String> {
        val from = "LocalSubnet" + if (tailscale) "," + JellyfinInstall.TAILSCALE else ""
        return listOf(
            *unblock().toTypedArray(),
            "Remove-NetFirewallRule -DisplayName 'Sykino automation (home network)' -ErrorAction SilentlyContinue",
            "New-NetFirewallRule -DisplayName 'Sykino automation (home network)' -Group ${WindowsInstall.quote("$GROUP (home)")} -Direction Inbound -Action Allow " +
                "-Protocol TCP -LocalPort ${ports.distinct().sorted().joinToString(",")} -RemoteAddress $from -Profile Any | Out-Null",
        )
    }

    /**
     * The names of Windows' own entries that block Docker for everyone. It writes them when it asks "allow Docker Desktop
     * Backend?" (for any container on a port no entry covers) and gets Cancel, or no answer; a block wins from
     * [firewallCommands]' entry, so phones then couldn't reach Seerr. Read from where Windows keeps them: asking for
     * them takes many seconds.
     */
    val BLOCKS = "\$r = Get-Item 'HKLM:\\SYSTEM\\CurrentControlSet\\Services\\SharedAccess\\Parameters\\FirewallPolicy\\FirewallRules'; " +
        "\$r.Property | Where-Object { \$v = \$r.GetValue(\$_); \$v -like '*|Action=Block|*' -and \$v -like '*|Active=TRUE|*' -and \$v -like '*|Dir=In|*' -and \$v -like '*\\com.docker.backend.exe|*' }"

    /** Takes [BLOCKS]' entries away. What no entry lets in stays out all the same: that's how Windows' firewall starts. */
    fun unblock() = listOf("$BLOCKS | ForEach-Object { Remove-NetFirewallRule -Name \$_ -ErrorAction SilentlyContinue }")

    /** Prints "yes" when [firewallCommands]' entry is there and on. */
    val HOME_LET_IN = "if (Get-NetFirewallRule -Group ${WindowsInstall.quote("$GROUP (home)")} -ErrorAction SilentlyContinue | " +
        "Where-Object { \$_.Enabled -eq 'True' -and \$_.Action -eq 'Allow' }) { 'yes' }"

    /** The entry [firewallCommands] made, as "ports|addresses"; nothing when there is none, it was switched off or Docker is blocked ([BLOCKS]). */
    val HOME_ENTRY = "if (-not @($BLOCKS)) { Get-NetFirewallRule -Group ${WindowsInstall.quote("$GROUP (home)")} -ErrorAction SilentlyContinue | " +
        "Where-Object { \$_.Enabled -eq 'True' -and \$_.Action -eq 'Allow' } | ForEach-Object { " +
        "((\$_ | Get-NetFirewallPortFilter).LocalPort -join ',') + '|' + ((\$_ | Get-NetFirewallAddressFilter).RemoteAddress -join ',') } }"

    /** Whether what [HOME_ENTRY] printed lets the house through to all of [ports] (and Tailscale's devices, where it's used). */
    fun opens(entry: String?, ports: Collection<Int>, tailscale: Boolean): Boolean = entry.orEmpty().lines().any { line ->
        val open = line.substringBefore('|').split(',').mapNotNull { it.trim().toIntOrNull() }.toSet()
        val from = line.substringAfter('|', "")
        open.containsAll(ports) && from.contains("LocalSubnet", ignoreCase = true) && (!tailscale || from.contains(JellyfinInstall.TAILSCALE.substringBefore('/')))
    }

    /**
     * The administrator part, one script: the Windows features Docker Desktop's Linux engine needs, Docker Desktop itself
     * downloaded and installed silently ([docker]), [user] allowed to use it, and the firewall lines. Prints [RESTART]
     * when Windows says it must restart first.
     */
    fun setupScript(docker: Boolean, user: String, firewall: List<String>, wsl: Boolean = docker): String = buildString {
        val q = WindowsInstall::quote
        appendLine("Say ${q(JellyfinInstall.MARK + "Prepare")}")
        WindowsInstall.firewallLines(firewall).forEach(::appendLine)
        if (!docker && !wsl) return@buildString
        appendLine("\$restart = \$false")
        if (wsl) {
            for (f in listOf("Microsoft-Windows-Subsystem-Linux", "VirtualMachinePlatform")) {
                appendLine("\$r = Enable-WindowsOptionalFeature -Online -FeatureName ${q(f)} -NoRestart -All -WarningAction SilentlyContinue")
                appendLine("if (\$r.RestartNeeded) { \$restart = \$true }")
            }
            // the WSL app itself (no Linux distribution: Docker Desktop brings its own), from GitHub rather than the Store,
            // with nothing waiting for a key press; it's what "wsl --install" by hand would have done
            appendLine("Say 'Installing Windows Subsystem for Linux…'")
            appendLine("\$w = Start-Process -FilePath (Join-Path \$env:SystemRoot 'System32\\wsl.exe') -ArgumentList '--install','--no-distribution','--web-download' -Wait -PassThru -WindowStyle Hidden")
            appendLine("if (\$w.ExitCode -ne 0) { \$w = Start-Process -FilePath (Join-Path \$env:SystemRoot 'System32\\wsl.exe') -ArgumentList '--update','--web-download' -Wait -PassThru -WindowStyle Hidden }")
            appendLine("Say ('WSL: ' + \$w.ExitCode)")
            appendLine("if (-not (Test-Path (Join-Path \$env:ProgramFiles 'WSL\\wsl.exe'))) { \$restart = \$true }")
        }
        if (!docker) { appendLine("if (\$restart) { Say ${q(RESTART)} }"); return@buildString }
        appendLine("Say ${q(JellyfinInstall.MARK + "Automation")}")
        appendLine("\$dir = Join-Path \$env:ProgramData ('Sykino-setup-' + [guid]::NewGuid())")
        appendLine("New-Item -ItemType Directory -Path \$dir | Out-Null")
        appendLine("\$exe = Join-Path \$dir 'docker-desktop-installer.exe'")
        appendLine(WindowsInstall.FETCH)
        appendLine("Fetch ${q(DOWNLOAD)} \$exe")
        appendLine("Say 'Installing Docker Desktop (a few minutes)…'")
        appendLine("\$p = Start-Process -FilePath \$exe -ArgumentList 'install','--quiet','--accept-license','--backend=wsl-2','--always-run-service' -Wait -PassThru")
        appendLine("Remove-Item -LiteralPath \$dir -Recurse -Force -ErrorAction SilentlyContinue")
        // (it can end with a code of its own that only means "restart first": it's there, so that's what to do)
        appendLine("if (\$p.ExitCode -ne 0) { if (Test-Path ${q(app)}) { \$restart = \$true } else { Say ('The Docker Desktop installer stopped (' + \$p.ExitCode + ').'); exit 4 } }")
        // the person may use it (the group is read when they next sign in, which a restart does anyway)
        appendLine("cmd.exe /c ${q("net localgroup docker-users \"$user\" /add >nul 2>&1")} | Out-Null")
        appendLine("if (\$restart) { Say ${q(RESTART)} }")
    }
}
