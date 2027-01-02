// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.desktop

import app.sykino.client.data.KILL_SWITCH_HELD
import app.sykino.client.data.AutoCheck
import app.sykino.client.data.AutoFolders
import app.sykino.client.data.AutomationSetup
import app.sykino.client.data.AutomationInstaller
import app.sykino.client.data.AutomationKeys
import app.sykino.client.data.AutomationStack
import app.sykino.client.data.JellyfinInstall
import app.sykino.client.data.JellyfinInstall.RootJob
import app.sykino.client.data.SeerrClient
import app.sykino.client.data.Service
import app.sykino.client.data.ServiceException
import app.sykino.client.data.ServiceHttp
import app.sykino.client.data.ServiceLink
import app.sykino.client.data.SetupProgress
import app.sykino.client.data.SetupStep
import app.sykino.client.data.UsenetProvider
import app.sykino.client.data.VpnSettings
import app.sykino.client.data.DownarrSettings
import app.sykino.client.data.ArrClient
import app.sykino.client.data.QBittorrent
import app.sykino.client.data.findServices
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Seerr, Radarr, Sonarr, Prowlarr, Bazarr and qBittorrent on this Linux PC, each in Docker on the PC's own network,
 * with settings Sykino writes before their first start (ports, keys, where downloads go), so none of them needs
 * its web page. Docker is installed first when it's missing, behind the same one password as Jellyfin's setup.
 * [server] lends its ways of running things. The other parameters are for tests, which install into a corner of
 * their own (other names, other ports, other folders, the firewall left alone).
 */
class LinuxAutomationInstaller(
    private val server: LinuxServerInstaller,
    private val home: File = File(System.getProperty("user.home")),
    private val root: File = File(home, ".local/share/sykino/automation"),
    private val prefix: String = AutomationStack.NAME_PREFIX,
    private val label: String = AutomationStack.LABEL,
    /** Added to every usual port (tests use another range). */
    private val portOffset: Int = 0,
    private val lookAtFirewall: Boolean = true,
    /** Where Jellyfin answers on this PC, for finding services already running next to it. */
    private val jellyfin: String = "http://127.0.0.1:8096",
    /** The versions to run (tests try others). */
    private val images: Map<Service, String> = AutomationStack.images,
    /** How many times (2 s apart) a service is asked before it counts as not starting. */
    private val waitTries: Int = 90,
) : AutomationInstaller {

    /** Sykino's own record of what it installed: every service's address and key (only this person can read it). */
    private val record = File(root, "keys.json")
    /** How the containers were made (folders, person, time zone, each one's image), to make them again for an update. */
    private val made = File(root, "setup.json")

    /**
     * The keys and ports of a set-up that isn't there (yet): one that stopped halfway, or one removed with its settings
     * kept. The apps' own settings hold the same ones, so the next go must use them again, or nothing could reach them.
     */
    private val kept = File(root, "keys.kept.json")

    override fun installed() = record.exists()

    /** An update cut short last time (the PC switched off in the middle): the apps it had set aside run again. */
    override suspend fun keepRunning() = withContext(Dispatchers.IO) {
        // only where Docker works without a password: nothing is asked just for opening Sykino
        if (!installed() || !server.facts().dockerMine) return@withContext
        val aside = server.output(listOf("docker", "ps", "-a", "--filter", "label=$label=yes", "--format", "{{.Names}}"))?.lines()?.map { it.trim() }.orEmpty()
        val cut = Service.entries.filter { AutomationStack.container(it, prefix) + "-old" in aside }
        if (cut.isNotEmpty()) docker(cut.joinToString("") { AutomationStack.mend(it, prefix) }, true, Quiet)
        Unit
    }

    private object Quiet : SetupProgress {
        override fun step(s: SetupStep) {}
        override fun fraction(f: Float?) {}
        override fun log(line: String) {}
    }

    /** The apps of a set-up that stopped halfway which run already: Sykino's own, not ones to offer connecting instead. */
    private fun halfMade(): Set<Service> {
        val names = server.output(server.docker("ps", "--filter", "label=$label=yes", "--format", "{{.Names}}"))?.lines()?.map { it.trim() }.orEmpty()
        return AutomationStack.services.filter { AutomationStack.container(it, prefix) in names }.toSet()
    }

    /** [root], for this person only: the apps' keys are in it. */
    private fun privateRoot() {
        root.mkdirs()
        runCatching { java.nio.file.Files.setPosixFilePermissions(root.toPath(), java.nio.file.attribute.PosixFilePermissions.fromString("rwx------")) }
    }

    /** What an earlier set-up used, finished or not. */
    private fun before(): AutomationKeys = AutomationKeys.fromJson(runCatching { record.readText() }.getOrNull()).takeIf { it.links.isNotEmpty() }
        ?: AutomationKeys.fromJson(runCatching { kept.readText() }.getOrNull())

    /**
     * The settings [s] starts with. The ones already there stay when their key is known ([known]), with the port and
     * key put right; ones nobody has the key of (a set-up that stopped halfway, before Sykino kept its keys) are made anew.
     */
    private fun seed(s: Service, dir: File, known: Boolean, port: Int, key: String, user: String, password: String, downloads: String) {
        fun put(path: String, fresh: String, fix: (String) -> String) {
            val f = File(dir, path).apply { parentFile.mkdirs() }
            val old = if (known && f.exists()) runCatching { f.readText() }.getOrNull()?.takeIf { it.isNotBlank() } else null
            val text = old?.let(fix) ?: fresh
            if (text != old) f.writeText(text)
        }
        when (s) {
            Service.Radarr, Service.Sonarr, Service.Prowlarr -> put("config.xml", AutomationStack.servarrConfig(s, port, key)) {
                it.replace(Regex("<Port>\\d*</Port>"), "<Port>$port</Port>").replace(Regex("<ApiKey>[^<]*</ApiKey>"), "<ApiKey>$key</ApiKey>")
            }
            // (its page's port comes with the container)
            Service.QBittorrent -> put("qBittorrent/qBittorrent.conf", AutomationStack.qbitConfig(port, user, password, downloads)) { it }
            Service.Bazarr -> put("config/config.yaml", AutomationStack.bazarrConfig(port)) { AutomationStack.bazarrPort(it, port) }
            else -> {}
        }
    }

    override suspend fun check(folders: AutoFolders, resuming: Boolean): AutoCheck = withContext(Dispatchers.IO) {
        val f = server.facts()
        val canRoot = f.pkexec != null
        val docker = f.docker != null
        val password = !docker || !f.dockerRunning || !f.dockerEnabled || (!f.dockerMine && !f.dockerRootless && !server.inDockerGroup())
        val free = existing(File(folders.films))?.usableSpace?.div(1_000_000_000)
        // the apps themselves go on the PC's own drive, which needn't be the films'
        val own = existing(File("/var/lib/docker"))?.usableSpace?.div(1_000_000_000)
        val missing = when {
            f.dockerRootless -> "This PC runs Docker rootless, which can't share the PC's network. Connect services you run yourself instead."
            !docker && (f.packages == null || !canRoot) -> "This PC can't install Docker by itself. Install Docker, then try again."
            password && !canRoot -> "This PC can't ask for its password (pkexec is missing)."
            else -> AutomationStack.roomShort(free, MIN_FREE_GB, own, resuming)
        }
        val found = if (installed()) emptyList() else runCatching { findServices(jellyfin) }.getOrDefault(emptyList())
            .let { all -> if (all.isEmpty()) all else halfMade().let { ours -> all.filter { it.service !in ours } } }
        val ports = ports(before())
        AutoCheck(docker, password, found, ports.filter { (s, p) -> p != s.port + portOffset }, free, missing,
            firewall = firewallFor(f, ports.filterKeys { it != Service.FlareSolverr }.values.toList(), sudo = true))
    }

    /** The ports whose firewall entries [rootNeeds] already had opened (with Jellyfin's, one password for both). */
    @Volatile private var opened: Set<Int> = emptySet()

    override suspend fun rootNeeds(openFirewall: Boolean): RootJob? = withContext(Dispatchers.IO) {
        val f = server.facts()
        if (f.dockerRootless || installed()) return@withContext null
        // FlareSolverr only answers Prowlarr on this PC: never opened to the house
        val ports = ports(before()).filterKeys { it != Service.FlareSolverr }.values.toList()
        val firewall = if (openFirewall) firewallFor(f, ports) else emptyList()
        val pm = f.packages
        val job = RootJob(pm, if (f.docker == null) listOfNotNull(pm?.docker) else emptyList(),
            startDocker = f.docker == null || !f.dockerRunning || !f.dockerEnabled, firewall = firewall,
            joinDocker = if (f.dockerMine || server.inDockerGroup()) null else server.user)
        if (firewall.isNotEmpty()) opened = ports.toSet()
        job.takeIf { !it.empty }
    }

    override suspend fun install(folders: AutoFolders, openFirewall: Boolean, progress: SetupProgress): Pair<AutomationKeys?, String?> = withContext(Dispatchers.IO) {
        // (what went wrong is read from the last lines: not from a go before this one)
        server.recent.clear()
        val f = server.facts()
        if (f.dockerRootless) return@withContext null to "This PC runs Docker rootless, which Sykino's automation doesn't support."
        for (dir in listOf(folders.films, folders.shows, folders.downloads)) {
            if (!File(dir).isDirectory && !File(dir).mkdirs()) return@withContext null to "Sykino couldn't make the folder $dir."
        }
        // downloads kept inside the films folder: Jellyfin skips a folder with an .ignore file in it
        File(folders.downloads).takeIf { it.name == AutomationSetup.HIDDEN_DOWNLOADS }?.let { runCatching { File(it, ".ignore").createNewFile() } }
        // a second go keeps the keys and ports of the first (the services already have them)
        val before = before()
        val ports = ports(before)
        val keys = AutomationStack.services.associateWith { s -> before[s]?.key?.ifBlank { null } ?: AutomationStack.newKey() }
        val qbitUser = before[Service.QBittorrent]?.user?.ifBlank { null } ?: "sykino"
        val qbitPassword = before[Service.QBittorrent]?.password?.ifBlank { null } ?: AutomationStack.newPassword()
        privateRoot()
        // settings before their first start, as this person (so the files stay theirs)
        for (s in AutomationStack.services) {
            val dir = File(root, s.name.lowercase()).apply { mkdirs() }
            seed(s, dir, before[s] != null, ports.getValue(s), keys.getValue(s), qbitUser, qbitPassword, folders.downloads)
        }
        // kept from here on: when this stops halfway, the next go still knows them
        if (!record.exists()) kept.writeSafely(AutomationKeys(AutomationStack.services.map { s ->
            val url = "http://127.0.0.1:${ports.getValue(s)}"
            if (s == Service.QBittorrent) ServiceLink(s, url, user = qbitUser, password = qbitPassword) else ServiceLink(s, url, keys.getValue(s))
        }).toJson())
        val shared = mounts(folders)
        val tz = java.util.TimeZone.getDefault().id
        val uid = server.id("-u"); val gid = server.id("-g")
        val runs = AutomationStack.services.associateWith { s ->
            AutomationStack.dockerRun(s, File(root, s.name.lowercase()).path, shared, uid, gid, tz, ports.getValue(s), prefix, label, images.getValue(s))
        }
        val script = AutomationStack.script(runs, prefix, label)
        // already opened with Jellyfin's, behind the same password
        val house = ports.filterKeys { it != Service.FlareSolverr }.values
        val firewall = if (openFirewall && !opened.containsAll(house)) firewallFor(f, house.toList()) else emptyList()
        val pm = f.packages
        val rootJob = RootJob(pm, if (f.docker == null) listOfNotNull(pm?.docker) else emptyList(),
            startDocker = f.docker == null || !f.dockerRunning || !f.dockerEnabled, firewall = firewall)
        // Docker used through root when this person can't use it themselves (not in the docker group, even through sg)
        val dockerAsRoot = !f.dockerMine && !server.inDockerGroup()
        if (!rootJob.empty || dockerAsRoot) {
            server.asRoot(JellyfinInstall.rootScript(rootJob, then = if (dockerAsRoot) script else ""), progress)?.let { return@withContext null to it }
        }
        if (!dockerAsRoot) {
            val file = server.scriptFile(script)
            try {
                if (server.run(server.withDocker(f, file), seconds = LONG_DOWNLOAD) { line -> server.progressLine(line, progress) } != 0)
                    return@withContext null to server.explain("The automation apps couldn't be started in Docker.")
            } finally { file.parentFile.deleteRecursively() }
        }
        progress.step(SetupStep.Connect)
        progress.fraction(null)
        val links = mutableListOf<ServiceLink>()
        for (s in AutomationStack.services) {
            val url = "http://127.0.0.1:${ports.getValue(s)}"
            progress.log("Waiting for ${s.label}…")
            val link = waitFor(s, url, keys.getValue(s), qbitUser, qbitPassword)
                ?: return@withContext null to "${s.label} was installed but didn't start. Restarting the computer usually sorts it out."
            links += link
        }
        val result = AutomationKeys(links, installed = true)
        record.writeSafely(result.toJson())
        kept.delete()
        made.writeSafely(app.sykino.json.JSONObject().put("mounts", app.sykino.json.JSONArray(shared)).put("uid", uid).put("gid", gid).put("tz", tz)
            .put("downloads", folders.downloads).put("films", folders.films).put("shows", folders.shows)
            .put("images", app.sykino.json.JSONObject(AutomationStack.services.associate { it.name to images.getValue(it) })).toString())
        result to null
    }

    override suspend fun remove(settings: Boolean): String? = withContext(Dispatchers.IO) {
        val f = server.facts()
        val script = buildString {
            appendLine("for c in \$(docker ps -aq --filter label=$label=yes); do docker rm -f \"\$c\" >/dev/null; done")
            // the services wrote some files as their own users
            if (settings) appendLine("rm -rf ${JellyfinInstall.quote(root.path)}")
        }
        val quiet = object : SetupProgress {
            override fun step(s: SetupStep) {}
            override fun fraction(f: Float?) {}
            override fun log(line: String) {}
        }
        if (!f.dockerMine && !server.inDockerGroup()) server.asRoot("set -e\n$script", quiet)?.let { return@withContext it }
        else {
            val file = server.scriptFile(script)
            try { if (server.run(server.withDocker(f, file), seconds = 300) != 0) return@withContext "The automation apps couldn't be removed." }
            finally { file.parentFile.deleteRecursively() }
        }
        // the settings stay, so their keys do too
        if (!settings && record.exists()) { kept.writeSafely(record.readText()); record.delete() }
        null
    }

    override suspend fun findKeys(links: List<ServiceLink>): List<ServiceLink> = withContext(Dispatchers.IO) {
        // only with Docker this person can use without a password: finding keys never asks for one
        if (!server.facts().dockerMine) return@withContext links
        val running = server.output(listOf("docker", "ps", "--format", "{{.Names}}\t{{.Ports}}"))?.lines()
            ?.mapNotNull { l -> l.split('\t').takeIf { it.size == 2 } }.orEmpty()
        links.map { l ->
            if (l.key.isNotBlank() || l.service.sign != Service.Sign.Key) return@map l
            val port = portOf(l.url) ?: return@map l
            // the container that publishes this port ("127.0.0.1:7878->7878/tcp")
            val name = running.firstOrNull { (_, ports) -> Regex("""[:\s]$port->""").containsMatchIn(" $ports") }?.get(0) ?: return@map l
            val key = when (l.service) {
                Service.Radarr, Service.Sonarr, Service.Prowlarr -> server.output(listOf("docker", "exec", name, "cat", "/config/config.xml"))
                    ?.let { Regex("<ApiKey>([^<]+)</ApiKey>").find(it)?.groupValues?.get(1) }
                Service.Bazarr -> server.output(listOf("docker", "exec", name, "cat", "/config/config/config.yaml"))?.lines()?.let { lines ->
                    val auth = lines.indexOfFirst { it.trimEnd() == "auth:" }
                    if (auth < 0) null else lines.drop(auth + 1).takeWhile { it.startsWith(" ") }
                        .firstOrNull { it.trim().startsWith("apikey:") }?.substringAfter("apikey:")?.trim()?.trim('\'', '"')
                }
                Service.Seerr -> server.output(listOf("docker", "exec", name, "cat", "/app/config/settings.json"))
                    ?.let { runCatching { app.sykino.json.JSONObject(it).getJSONObject("main").optString("apiKey") }.getOrNull() }
                else -> null
            }
            if (key.isNullOrBlank()) l else l.copy(key = key.trim())
        }
    }

    override suspend fun outdated(): List<Service> = withContext(Dispatchers.IO) {
        if (!installed()) return@withContext emptyList()
        privateRoot()   // set-ups from before it was
        val have = runCatching { app.sykino.json.JSONObject(made.readText()).getJSONObject("images") }.getOrNull() ?: return@withContext emptyList()
        // every one Sykino put here (the extras too), by what it was made with
        have.keys().asSequence().mapNotNull { Service.named(it) }.filter { s -> images[s]?.let { have.optString(s.name) != it } == true }.toList()
    }

    override suspend fun restart(s: Service): String? = withContext(Dispatchers.IO) {
        if (!installed()) return@withContext "Sykino didn't set ${s.label} up on this PC, so it can't restart it."
        val keys = AutomationKeys.fromJson(runCatching { record.readText() }.getOrNull())
        // qBittorrent behind the VPN goes with it: the VPN first
        val names = (if (s == Service.QBittorrent && keys[Service.Vpn] != null) listOf(Service.Vpn, s) else listOf(s))
            .joinToString(" ") { AutomationStack.container(it, prefix) }
        docker("docker restart $names >/dev/null\n", server.facts().dockerMine, object : SetupProgress { override fun step(s: SetupStep) {}; override fun fraction(f: Float?) {}; override fun log(line: String) {} })?.let { return@withContext it }
        val l = keys[s] ?: return@withContext null
        if (waitFor(s, l.url, l.key, l.user, l.password) == null) "${s.label} didn't come back. Restarting the computer usually sorts it out." else null
    }

    private fun mine(s: Service): Boolean = installed() && AutomationKeys.fromJson(runCatching { record.readText() }.getOrNull())[s] != null

    override suspend fun canPower(s: Service, url: String): Boolean = withContext(Dispatchers.IO) { mine(s) || LocalContainers.containerFor(s, url) != null }

    override suspend fun power(s: Service, url: String, on: Boolean, again: Boolean): String? = withContext(Dispatchers.IO) {
        if (!mine(s)) return@withContext LocalContainers.power(s, url, on, again)
        if (on) return@withContext restart(s)
        val keys = AutomationKeys.fromJson(runCatching { record.readText() }.getOrNull())
        // qBittorrent lives inside the VPN's network: it stops first when the VPN does
        val names = (if (s == Service.Vpn && keys[Service.QBittorrent] != null) listOf(Service.QBittorrent, s) else listOf(s))
            .joinToString(" ") { AutomationStack.container(it, prefix) }
        docker("docker stop $names >/dev/null\n", server.facts().dockerMine, object : SetupProgress { override fun step(s: SetupStep) {}; override fun fraction(f: Float?) {}; override fun log(line: String) {} })
    }

    override suspend fun update(progress: SetupProgress): String? = withContext(Dispatchers.IO) {
        val setup = runCatching { app.sykino.json.JSONObject(made.readText()) }.getOrNull() ?: return@withContext "Sykino doesn't know how these were set up."
        val vpn = VpnSettings.fromJson(setup.optJSONObject("vpn"))
        // a new VPN container means qBittorrent, which shares its network, is made again after it
        val todo = outdated().ifEmpty { return@withContext null }.let { t ->
            if (Service.Vpn in t && vpn != null) (t - Service.QBittorrent).sortedBy { it != Service.Vpn } + Service.QBittorrent else t
        }
        val keys = AutomationKeys.fromJson(runCatching { record.readText() }.getOrNull())
        val mounts = setup.optJSONArray("mounts")?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty()
        val f = server.facts()
        progress.step(SetupStep.Automation)
        // every swap in one go (one password at most), then each one checked
        val runs = todo.associateWith { s -> runFor(s, setup, keys, mounts, vpn) }
        val unstarted = mutableSetOf<Service>()
        val watch = object : SetupProgress by progress {
            override fun log(line: String) {
                if (line.startsWith(AutomationStack.NOT_STARTED)) Service.named(line.removePrefix(AutomationStack.NOT_STARTED).trim())?.let { unstarted += it }
                progress.log(line)
            }
        }
        docker(AutomationStack.updateScript(runs, prefix), f.dockerMine, watch)?.let { problem ->
            // whatever it got to, the versions from before run again (without asking for the password once more)
            if (f.dockerMine || server.inDockerGroup()) docker(todo.joinToString("") { AutomationStack.mend(it, prefix) }, f.dockerMine, progress)
            return@withContext "The update couldn't start: $problem"
        }
        progress.step(SetupStep.Connect)
        val back = mutableListOf<Service>()
        for (s in todo) {
            val l = keys[s] ?: continue
            if (s in unstarted) { back += s; continue }
            progress.log("Waiting for ${s.label}…")
            if (waitFor(s, l.url, l.key, l.user, l.password) == null) back += s
        }
        // the new ones that answer stay, the others give way to the old ones again
        docker(todo.joinToString("") { if (it in back) AutomationStack.rollBack(it, prefix) else AutomationStack.tidy(it, prefix) }, f.dockerMine, progress)
        // and the old ones answer again before this says so
        val dead = back.filter { s -> keys[s]?.let { l -> waitFor(s, l.url, l.key, l.user, l.password) } == null }
        if (dead.isNotEmpty()) return@withContext "${dead.joinToString(" and ") { it.label }} didn't start after updating, and the old version didn't come back either. Restarting the computer usually sorts it out."
        val images = setup.getJSONObject("images")
        for (s in todo - back.toSet()) images.put(s.name, this@LinuxAutomationInstaller.images.getValue(s))
        made.writeSafely(setup.toString())
        if (back.isEmpty()) null else "${back.joinToString(" and ") { it.label }} didn't start after updating, so the old version is back."
    }

    override fun folders(): AutoFolders? = runCatching { app.sykino.json.JSONObject(made.readText()) }.getOrNull()?.let {
        AutoFolders(it.optString("films").ifBlank { return@let null }, it.optString("shows"), it.optString("downloads"))
    }

    override suspend fun addUsenet(provider: UsenetProvider, folders: AutoFolders, progress: SetupProgress): Pair<ServiceLink?, String?> = withContext(Dispatchers.IO) {
        if (!installed()) return@withContext null to "Automation isn't set up on this PC."
        val setup = setupRecord(folders)
        val keys = AutomationKeys.fromJson(runCatching { record.readText() }.getOrNull())
        val s = Service.Sabnzbd
        val port = keys[s]?.url?.let { portOf(it) } ?: (AutomationStack.SABNZBD_PORT + portOffset).let { want -> (want until want + 50).first { free(it) } }
        val key = keys[s]?.key?.ifBlank { null } ?: AutomationStack.newKey()
        val downloads = setup.optString("downloads").ifBlank { folders.downloads }
        val dir = File(root, "sabnzbd").apply { mkdirs() }
        // the provider's details are SABnzbd's own settings: written fresh each time (a new provider replaces the old)
        File(dir, "sabnzbd.ini").writeText(AutomationStack.sabConfig(port, key, AutomationStack.newKey(), downloads, provider))
        val mounts = setup.optJSONArray("mounts")?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty()
        val run = AutomationStack.dockerRun(s, dir.path, mounts, setup.optInt("uid"), setup.optInt("gid"), setup.optString("tz"), port, prefix, label, images.getValue(s))
        progress.step(SetupStep.Automation)
        docker(AutomationStack.script(mapOf(s to run), prefix, label), server.facts().dockerMine, progress)?.let { return@withContext null to it }
        progress.step(SetupStep.Connect)
        val link = waitFor(s, "http://127.0.0.1:$port", key, "", "") ?: return@withContext null to "SABnzbd was installed but didn't start."
        record.writeSafely(keys.with(link).toJson())
        setup.getJSONObject("images").put(s.name, images.getValue(s))
        made.writeSafely(setup.toString())
        link to null
    }

    override val addsFlareSolverr get() = true

    override suspend fun addFlareSolverr(progress: SetupProgress): Pair<ServiceLink?, String?> = withContext(Dispatchers.IO) {
        if (!installed()) return@withContext null to "Automation isn't set up on this PC."
        val keys = AutomationKeys.fromJson(runCatching { record.readText() }.getOrNull())
        val s = Service.FlareSolverr
        keys[s]?.let { return@withContext it to null }
        val setup = runCatching { app.sykino.json.JSONObject(made.readText()) }.getOrNull() ?: return@withContext null to "Sykino doesn't know how these were set up."
        val port = (s.port + portOffset).let { want -> (want until want + 50).first { free(it) } }
        val key = AutomationStack.newKey()
        val run = AutomationStack.dockerRun(s, File(root, "flaresolverr").apply { mkdirs() }.path, emptyList(), setup.optInt("uid"), setup.optInt("gid"),
            setup.optString("tz"), port, prefix, label, images.getValue(s))
        progress.step(SetupStep.Automation)
        docker(AutomationStack.script(mapOf(s to run), prefix, label), server.facts().dockerMine, progress)?.let { return@withContext null to it }
        progress.step(SetupStep.Connect)
        val link = waitFor(s, "http://127.0.0.1:$port", key, "", "") ?: return@withContext null to "FlareSolverr was installed but didn't start."
        record.writeSafely(keys.with(link).toJson())
        setup.getJSONObject("images").put(s.name, images.getValue(s))
        made.writeSafely(setup.toString())
        link to null
    }

    /** [s]'s container as it's made now: qBittorrent inside the VPN's network when there is one, the VPN itself from its settings. */
    private fun runFor(s: Service, setup: app.sykino.json.JSONObject, keys: AutomationKeys, mounts: List<String>, vpn: VpnSettings?): List<String> {
        val tz = setup.optString("tz")
        val qbitPort = portOf(keys[Service.QBittorrent]?.url ?: "") ?: Service.QBittorrent.port
        val downarr = DownarrSettings.fromJson(setup.optJSONObject("downarr"))
        val direct = setup.optString("downloads") + "/direct"
        if (s == Service.Downarr && downarr != null) {
            val l = keys[Service.Downarr] ?: error("no Downarr record")
            return AutomationStack.downarrRun(downarr, File(root, "downarr").path, portOf(l.url) ?: AutomationStack.DOWNARR_PORT, l.key,
                keys[Service.Radarr], keys[Service.Sonarr], direct, setup.optInt("uid"), setup.optInt("gid"), tz, prefix, label, images.getValue(s))
        }
        if (s == Service.JDownloader && downarr != null) return AutomationStack.jdownloaderRun(downarr, File(root, "jdownloader").path, direct,
            setup.optInt("uid"), setup.optInt("gid"), tz, prefix, label, images.getValue(s))
        if (s == Service.Vpn && vpn != null) {
            val ctl = keys[Service.Vpn] ?: error("no VPN record")
            return AutomationStack.vpnRun(vpn, qbitPort, portOf(ctl.url) ?: (Service.Vpn.port + portOffset), ctl.key,
                server.facts().homeNetworks, tz, prefix, label, images.getValue(s))
        }
        val port = if (s == Service.Sabnzbd) portOf(keys[s]?.url ?: "") ?: AutomationStack.SABNZBD_PORT else portOf(keys[s]?.url ?: "") ?: s.port
        return AutomationStack.dockerRun(s, File(root, s.name.lowercase()).path, mounts, setup.optInt("uid"), setup.optInt("gid"), tz, port, prefix, label,
            images.getValue(s), network = if (s == Service.QBittorrent && vpn != null) "container:" + AutomationStack.container(Service.Vpn, prefix) else "host")
    }

    override suspend fun setDownarr(d: DownarrSettings?, folders: AutoFolders, progress: SetupProgress): Pair<ServiceLink?, String?> = withContext(Dispatchers.IO) {
        if (!installed()) return@withContext null to "Automation isn't set up on this PC."
        val setup = setupRecord(folders)
        var keys = AutomationKeys.fromJson(runCatching { record.readText() }.getOrNull())
        val off = listOf(Service.Downarr, Service.JDownloader).joinToString("") { "docker rm -f ${AutomationStack.container(it, prefix)} >/dev/null 2>&1 || true\n" }
        if (d == null) {
            keys = keys.without(Service.Downarr)
            setup.remove("downarr")
            setup.getJSONObject("images").apply { remove(Service.Downarr.name); remove(Service.JDownloader.name) }
            docker(off, server.facts().dockerMine, progress)?.let { return@withContext null to it }
            record.writeSafely(keys.toJson()); made.writeSafely(setup.toString())
            return@withContext null to null
        }
        val port = keys[Service.Downarr]?.url?.let { portOf(it) } ?: (AutomationStack.DOWNARR_PORT + portOffset).let { want -> (want until want + 50).first { free(it) } }
        val link = ServiceLink(Service.Downarr, "http://127.0.0.1:$port", keys[Service.Downarr]?.key?.ifBlank { null } ?: AutomationStack.newKey())
        keys = keys.with(link)
        setup.put("downarr", d.toJson())
        setup.getJSONObject("images").put(Service.Downarr.name, images.getValue(Service.Downarr)).put(Service.JDownloader.name, images.getValue(Service.JDownloader))
        // its folders, as this person: Downarr's settings and log, JDownloader's settings, and where its files land
        for (dir in listOf(File(root, "downarr/logs"), File(root, "jdownloader"), File(setup.optString("downloads") + "/direct/films"),
                File(setup.optString("downloads") + "/direct/shows"))) dir.mkdirs()
        val mounts = setup.optJSONArray("mounts")?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty()
        val runs = linkedMapOf(Service.JDownloader to runFor(Service.JDownloader, setup, keys, mounts, null),
            Service.Downarr to runFor(Service.Downarr, setup, keys, mounts, null))
        progress.step(SetupStep.Automation)
        docker(off + AutomationStack.script(runs, prefix, label).removePrefix("set -e\n"), server.facts().dockerMine, progress)
            ?.let { return@withContext null to it }
        progress.step(SetupStep.Connect)
        waitFor(Service.Downarr, link.url, link.key, "", "") ?: return@withContext null to "Downarr was installed but didn't start."
        record.writeSafely(keys.toJson())
        made.writeSafely(setup.toString())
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
        val setup = setupRecord(folders)
        var keys = AutomationKeys.fromJson(runCatching { record.readText() }.getOrNull())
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
        val mounts = setup.optJSONArray("mounts")?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty()
        val runs = linkedMapOf<Service, List<String>>()
        if (vpn != null) runs[Service.Vpn] = runFor(Service.Vpn, setup, keys, mounts, vpn)
        runs[Service.QBittorrent] = runFor(Service.QBittorrent, setup, keys, mounts, vpn)
        // the old qBittorrent goes first: the VPN's container takes over its page's port
        val off = "docker rm -f ${AutomationStack.container(Service.QBittorrent, prefix)} >/dev/null 2>&1 || true\n" +
            "docker rm -f ${AutomationStack.container(Service.Vpn, prefix)} >/dev/null 2>&1 || true\n"
        progress.step(SetupStep.Automation)
        // kill switch: a VPN being turned on counts as on from here, so a failure below leaves downloads stopped
        // rather than going out without it
        if (vpn != null) { record.writeSafely(keys.toJson()); made.writeSafely(setup.toString()) }
        docker(off + AutomationStack.script(runs, prefix, label).removePrefix("set -e\n"), server.facts().dockerMine, progress)
            ?.let { return@withContext keys[Service.Vpn] to it }
        progress.step(SetupStep.Connect)
        // qBittorrent answers on its usual address either way (through the VPN's container when it's on)
        waitFor(Service.QBittorrent, qbit.url, "", qbit.user, qbit.password) ?: return@withContext keys[Service.Vpn] to "qBittorrent didn't start again."
        record.writeSafely(keys.toJson())
        made.writeSafely(setup.toString())
        keys[Service.Vpn] to null
    }

    /**
     * How the containers were made; set-ups from before Sykino kept it (October 19, 2026 and earlier) get it made now
     * from the [folders] and this person, with the versions Sykino installed then.
     */
    private fun setupRecord(folders: AutoFolders): app.sykino.json.JSONObject = runCatching { app.sykino.json.JSONObject(made.readText()) }.getOrNull()
        ?: app.sykino.json.JSONObject().put("mounts", app.sykino.json.JSONArray(mounts(folders))).put("uid", server.id("-u")).put("gid", server.id("-g"))
            .put("tz", java.util.TimeZone.getDefault().id).put("downloads", folders.downloads).put("films", folders.films).put("shows", folders.shows)
            .put("images", app.sykino.json.JSONObject(AutomationStack.services.associate { it.name to AutomationStack.images.getValue(it) }))
            .also { made.writeSafely(it.toString()) }

    /** [script] (POSIX sh, set -e is added) with Docker as this person, or as root when only root can use Docker. */
    private fun docker(script: String, mine: Boolean, progress: SetupProgress): String? {
        val group = !mine && server.inDockerGroup()
        if (!mine && !group) return server.asRoot("set -e\n$script", progress)
        val file = server.scriptFile("set -e\n$script")
        return try {
            if (server.run(if (group) server.inGroup(file) else listOf("/bin/sh", file.path), seconds = LONG_DOWNLOAD) { line -> server.progressLine(line, progress) } != 0) server.explain("Docker stopped with an error.") else null
        } finally { file.parentFile.deleteRecursively() }
    }

    // --- shared -----------------------------------------------------------------------------------

    /**
     * Each service's port: the one it had [before], when that's free or still its own, else its usual one (plus the
     * tests' offset), else the next free one when something else has it.
     */
    private fun ports(before: AutomationKeys): Map<Service, Int> {
        val taken = mutableSetOf<Int>()
        // ours that run now: they hold their own ports, and are made again there
        val running = if (before.links.isEmpty()) emptySet() else
            server.output(server.docker("ps", "--filter", "label=$label=yes", "--format", "{{.Names}}"))?.lines()?.map { it.trim() }?.toSet().orEmpty()
        return AutomationStack.services.associateWith { s ->
            val had = before[s]?.url?.let { portOf(it) }?.takeIf { it !in taken && (free(it) || AutomationStack.container(s, prefix) in running) }
            if (had != null) { taken += had; return@associateWith had }
            val want = s.port + portOffset
            val p = (want until want + 50).firstOrNull { it !in taken && free(it) } ?: want
            taken += p
            p
        }
    }

    private fun free(port: Int) = runCatching { java.net.ServerSocket().use { it.reuseAddress = true; it.bind(java.net.InetSocketAddress(port)) } }.isSuccess

    private fun portOf(url: String) = runCatching { java.net.URI(url).port }.getOrNull()?.takeIf { it > 0 }

    private fun existing(f: File): File? = generateSequence(f) { it.parentFile }.firstOrNull { it.exists() }

    private fun firewallFor(f: LinuxServerInstaller.Facts, ports: List<Int>, sudo: Boolean = false): List<String> =
        if (!lookAtFirewall) emptyList()
        else f.firewall?.let { AutomationStack.firewallCommands(it, ports, f.homeNetworks, f.tailscale, sudo) }.orEmpty()

    /**
     * The folders the services get: the films', shows' and downloads' common parent when there is one (a single
     * shared folder lets a finished download move into the library instantly, as a hard link), else each one.
     */
    internal fun mounts(folders: AutoFolders): List<String> {
        val all = listOf(folders.films, folders.shows, folders.downloads).map { File(it).absoluteFile.normalize() }
        fun fit(f: File) = AutomationSetup.dedicated(f.path, home.path)
        val parent = all.map { it.parentFile ?: it }.reduce { a, b -> common(a, b) }
        if (fit(parent)) return listOf(parent.path)
        // never the whole home folder: films and downloads together where they can be (instant moves for films), the rest each on its own
        val dl = all[2]
        val withFilms = common(all[0], dl).takeIf(::fit)
        val withShows = common(all[1], dl).takeIf(::fit)
        val picked = listOfNotNull(withFilms ?: withShows) + all
        return picked.filter { p -> picked.none { o -> o != p && p.path.startsWith(o.path.trimEnd('/') + "/") } }.map { it.path }.distinct()
    }

    private fun common(a: File, b: File): File {
        var x: File? = a
        while (x != null && !b.path.startsWith(x.path.trimEnd('/') + "/") && b.path != x.path) x = x.parentFile
        return x ?: File("/")
    }

    /**
     * Waits (up to three minutes) for [s] to answer with its key, and returns how to reach it. Seerr and Bazarr make
     * their own keys on their first start, so theirs are read from their settings once they're there.
     */
    private suspend fun waitFor(s: Service, url: String, key: String, user: String, password: String): ServiceLink? {
        repeat(waitTries) {
            val link = when (s) {
                Service.Seerr -> seerrKey()?.let { ServiceLink(s, url, it) }
                Service.Bazarr -> bazarrKey()?.let { ServiceLink(s, url, it) }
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

    private fun seerrKey(): String? = runCatching {
        app.sykino.json.JSONObject(File(root, "seerr/settings.json").readText()).getJSONObject("main").optString("apiKey").ifBlank { null }
    }.getOrNull()

    private fun bazarrKey(): String? = runCatching {
        val lines = File(root, "bazarr/config/config.yaml").readLines()
        val auth = lines.indexOfFirst { it.trimEnd() == "auth:" }.takeIf { it >= 0 } ?: return@runCatching null
        lines.drop(auth + 1).takeWhile { it.startsWith(" ") }.firstOrNull { it.trim().startsWith("apikey:") }
            ?.substringAfter("apikey:")?.trim()?.trim('\'', '"')?.ifBlank { null }
    }.getOrNull()

    private companion object {
        const val MIN_FREE_GB = 50L
    }
}
