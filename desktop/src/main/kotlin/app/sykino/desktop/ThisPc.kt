// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.sykino.client.data.AutomationStack
import app.sykino.client.data.JellyfinInstall
import app.sykino.client.data.Monitor
import app.sykino.client.data.PcState
import app.sykino.client.data.Service
import app.sykino.client.data.ServiceLink
import app.sykino.client.data.SetupProgress
import app.sykino.client.data.SetupStep
import app.sykino.client.data.ThisPc
import app.sykino.json.JSONArray
import app.sykino.json.JSONObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.net.URI

/** One container as Docker describes it, with only what's needed to know whose it is and to stop and start it. */
internal class Box(json: JSONObject) {
    val id: String = json.optString("Id")
    val name = json.optString("Name").removePrefix("/")
    val running = json.optJSONObject("State")?.optBoolean("Running") == true
    private val config = json.optJSONObject("Config") ?: JSONObject()
    private val host = json.optJSONObject("HostConfig") ?: JSONObject()
    val image: String = config.optString("Image").lowercase()
    /** "container:<id>": inside another one's network (qBittorrent behind the VPN), so it stops first and starts last. */
    val network: String = host.optString("NetworkMode")
    /** Docker starts it with the computer even after it was stopped by hand. */
    val always = host.optJSONObject("RestartPolicy")?.optString("Name") == "always"
    val labels: JSONObject = config.optJSONObject("Labels") ?: JSONObject()
    /** The ports of this PC it's reached on, running or not. */
    val ports: Set<Int> = host.optJSONObject("PortBindings")?.let { b ->
        b.keys().asSequence().flatMap { k -> b.optJSONArray(k)?.let { a -> (0 until a.length()).mapNotNull { a.getJSONObject(it).optString("HostPort").toIntOrNull() } }.orEmpty() }.toSet()
    }.orEmpty()
    /** Docker's own volumes it keeps its settings in. */
    val volumes: List<String> = json.optJSONArray("Mounts")?.let { a -> (0 until a.length()).map { a.getJSONObject(it) } }.orEmpty()
        .filter { it.optString("Type") == "volume" }.map { it.optString("Name") }.filter { it.isNotEmpty() }

    /**
     * Runs Jellyfin: by its name or image, or by what it starts (an image that was updated since loses its name here,
     * and only its number is left).
     */
    val isJellyfin = "jellyfin" in name.lowercase() || "jellyfin" in image ||
        listOf("Entrypoint", "Cmd", "Env").any { "jellyfin" in config.optJSONArray(it)?.toString().orEmpty().lowercase() }

    val monitor: Monitor? = when {
        name == "goodiecat" || Regex("(^|/)goodiecat(:|@|$)").containsMatchIn(image) -> Monitor.Goodiecat
        name == "goodieoffice" || Regex("(^|/)goodieoffice(:|@|$)").containsMatchIn(image) -> Monitor.Office
        else -> null
    }
    /** The port the monitor is opened on: the one Docker gives it, or its own on the PC's network. */
    val monitorPort: Int? = ports.firstOrNull() ?: config.optJSONArray("Env").strings()
        .firstNotNullOfOrNull { Regex("GOODIE(?:CAT|OFFICE)_PORT=(\\d+)").matchEntire(it)?.groupValues?.get(1)?.toIntOrNull() }

    companion object {
        /** From `docker inspect --format '{{json .}}'`: a container a line. */
        fun read(lines: String): List<Box> = lines.lines().filter { it.startsWith("{") }.mapNotNull { l -> runCatching { Box(JSONObject(l)) }.getOrNull() }

        /**
         * The Jellyfin on [port] among [all]: the one published there, else the only one on the PC's own network. Never
         * a guess between several, so a second Jellyfin (a test one, say) isn't stopped for the real one.
         */
        fun jellyfin(all: List<Box>, port: Int): Box? = all.filter { it.isJellyfin && port in it.ports }.let { on -> on.firstOrNull { it.running } ?: on.firstOrNull() }
            ?: all.filter { it.isJellyfin && it.network == "host" }.singleOrNull()

        /** [names] in the order they stop: the ones inside another's network first. */
        fun stopOrder(boxes: List<Box>): List<List<Box>> = boxes.partition { it.network.startsWith("container:") }.toList().filter { it.isNotEmpty() }
    }
}

/**
 * [ThisPc] on Linux and Windows alike: finds the server's containers, stops and starts them, and remembers in [record]
 * what was stopped. How Jellyfin itself runs outside Docker, and Docker's own switch, are each system's
 * ([LinuxThisPc], [WindowsThisPc]).
 */
abstract class DesktopThisPc(protected val record: File, private val label: String,
                             /** The containers it may see at all, by name (tests see only their own). */
                             private val sees: (String) -> Boolean = { true }) : ThisPc {
    /** What was stopped here, kept so exactly that starts again; null when nothing was. */
    protected fun stopped(): JSONObject? = runCatching { JSONObject(record.readText()) }.getOrNull()
    private var offNow by mutableStateOf(record.exists())
    override val off: Boolean get() = offNow
    protected fun remember(o: JSONObject?) {
        if (o == null) record.delete() else { record.parentFile.mkdirs(); record.writeSafely(o.toString()) }
        offNow = o != null
    }
    /** One at a time: a second press waits for the first. */
    private val one = Mutex()

    protected abstract fun docker(vararg args: String, seconds: Long = 60): String?
    /** Jellyfin outside Docker: "" when there's none, else a word of the system's own for how it runs here. */
    protected abstract fun ownJellyfin(): String
    protected abstract fun ownRuns(kind: String): Boolean
    /** Null when done. [o] is where it keeps what [ownStart] has to put back. */
    protected abstract suspend fun ownStop(kind: String, o: JSONObject): String?
    protected abstract suspend fun ownStart(kind: String, o: JSONObject): String?
    /** Around the containers: before the first starts (null when Docker answers), and after the last stopped. */
    protected abstract suspend fun dockerUp(o: JSONObject): String?
    protected open suspend fun dockerDown(o: JSONObject) {}

    override suspend fun isHere(url: String): Boolean = withContext(Dispatchers.IO) {
        runCatching { URI(url).host }.getOrNull()?.let(LocalContainers::here) == true
    }

    private fun boxes(): List<Box> {
        repeat(2) {
            val ids = docker("ps", "-aq", "--no-trunc", seconds = 15)?.lines()?.filter { it.isNotBlank() } ?: return emptyList()
            if (ids.isEmpty()) return emptyList()
            // (one removed in between makes it fail: asked once more)
            docker("inspect", "--format", "{{json .}}", *ids.toTypedArray(), seconds = 30)?.let { return Box.read(it).filter { b -> sees(b.name) } }
        }
        return emptyList()
    }

    private fun port(server: String) = runCatching { URI(server) }.getOrNull()?.let { if (it.port > 0) it.port else if (it.scheme == "https") 443 else 80 } ?: 8096

    private class Found(val own: String, val boxes: List<Box>)

    /** All of the server's: Jellyfin, the apps connected to it or put here by Sykino, and the monitors. */
    private fun find(server: String, links: List<ServiceLink>): Found {
        val all = boxes()
        val jellyfin = Box.jellyfin(all, port(server))
        val linked = if (all.isEmpty()) emptySet() else (links.map { it.service to it.url } +
            // Prowlarr's helper, which isn't connected to Sykino itself: the only one here
            (Service.FlareSolverr to "http://flaresolverr:8191")).mapNotNull { (s, url) -> LocalContainers.containerFor(s, url) }.toSet()
        val mine = all.filter { it === jellyfin || it.name in linked || it.monitor != null || it.labels.optString(label) == "yes" }
        return Found(if (jellyfin == null) ownJellyfin() else "", mine)
    }

    override suspend fun look(server: String, links: List<ServiceLink>): PcState = withContext(Dispatchers.IO) {
        startedElsewhere(server)
        val f = find(server, links)
        val own = if (f.own.isEmpty()) 0 else 1
        // Docker switched off with them: what was stopped is still known
        val names = stopped()?.optJSONArray("containers").strings()
        val total = maxOf(f.boxes.size, if (f.boxes.isEmpty()) names.size else 0) + own
        PcState(f.boxes.count { it.running } + (if (own == 1 && ownRuns(f.own)) 1 else 0), total,
            f.boxes.mapNotNull { it.monitor }.toSet() + extraMonitors())
    }
    /** Jellyfin's container started again some other way (a tray icon, Docker itself): then it isn't off any more. */
    private fun startedElsewhere(server: String) {
        // (not in the middle of stopping or starting)
        if (stopped() == null || !one.tryLock()) return
        try {
            val o = stopped() ?: return
            // Jellyfin outside Docker may need permission to be put back: Start everything does that
            if (o.optString("own").isNotEmpty() || Box.jellyfin(boxes(), port(server))?.running != true) return
            o.optJSONArray("always").strings().forEach { docker("update", "--restart", "always", it) }
            afterStart(o)
            remember(null)
        } finally { one.unlock() }
    }
    override suspend fun ports(): Map<Monitor, Int> = withContext(Dispatchers.IO) {
        boxes().filter { it.running }.mapNotNull { b -> b.monitor?.let { m -> b.monitorPort?.let { m to it } } }.toMap()
    }

    /** Monitors here in another way than a container. */
    protected open fun extraMonitors(): Set<Monitor> = emptySet()

    override suspend fun stop(server: String, links: List<ServiceLink>): String? = one.withLock { withContext(Dispatchers.IO) {
        val f = find(server, links)
        val up = f.boxes.filter { it.running }
        // pressed again after some of it didn't stop: what stopped the first time is kept
        val before = stopped()
        val o = before ?: JSONObject()
        fun add(key: String, names: List<String>) = o.put(key, JSONArray((o.optJSONArray(key).strings() + names).distinct()))
        add("containers", up.map { it.name })
        add("always", up.filter { it.always }.map { it.name })
        o.put("server", server)
        // Jellyfin's own way first: it may ask for permission, and a No then leaves everything as it was
        if (f.own.isNotEmpty() && ownRuns(f.own)) {
            ownStop(f.own, o)?.let { return@withContext it }
            o.put("own", f.own)
        }
        else if (up.isEmpty()) return@withContext if (before != null) null else "Nothing of the server runs on this PC."
        remember(o)
        beforeStop(o); remember(o)
        val left = mutableListOf<String>()
        for (group in Box.stopOrder(up)) {
            // Docker would start these with the computer again: not while they're off (put back by start)
            group.filter { it.always }.forEach { docker("update", "--restart", "unless-stopped", it.name) }
            if (docker("stop", "-t", "30", *group.map { it.name }.toTypedArray(), seconds = 180) == null)
                left += boxes().filter { b -> b.running && group.any { it.id == b.id } }.map { it.name }
        }
        if (left.isNotEmpty()) return@withContext "Still running: ${left.joinToString(", ")}. Try again in a moment."
        dockerDown(o); remember(o)
        null
    } }
    /** What would start Jellyfin's container again by itself, put to rest first. */
    protected open fun beforeStop(o: JSONObject) {}
    protected open fun afterStart(o: JSONObject) {}

    override suspend fun start(): String? = one.withLock { withContext(Dispatchers.IO) {
        val o = stopped() ?: return@withContext null
        var trouble: String? = null
        o.optString("own").takeIf { it.isNotEmpty() }?.let { kind -> ownStart(kind, o)?.let { return@withContext it } }
        val names = o.optJSONArray("containers").strings()
        if (names.isNotEmpty()) {
            dockerUp(o)?.let { return@withContext it }
            // (one removed meanwhile has nothing to start)
            val back = boxes().filter { it.name in names }
            val always = o.optJSONArray("always").strings()
            val failed = mutableListOf<String>()
            for (group in Box.stopOrder(back).reversed()) for (b in group) {
                if (docker("start", b.name, seconds = 120) == null) failed += b.name
                if (b.name in always) docker("update", "--restart", "always", b.name)
            }
            if (failed.isNotEmpty()) trouble = "Didn't start: ${failed.joinToString(", ")}. Restarting the computer usually sorts it out."
            // one that won't start doesn't keep the rest "off": Health then shows which one it is
            if (failed.isNotEmpty() && failed.size == back.size && o.optString("own").isEmpty()) return@withContext trouble
        }
        afterStart(o)
        // (no use waiting for a Jellyfin that didn't start)
        val answered = trouble != null || answers(o.optString("server"))
        remember(null)
        if (answered) trouble else "Everything is started, but Jellyfin is taking long to answer. Give it a few minutes."
    } }

    private suspend fun answers(server: String): Boolean {
        if (server.isEmpty()) return true
        // (by its home address, or by this PC's own when that one changed meanwhile)
        val ways = listOf(server.trimEnd('/'), "http://127.0.0.1:${port(server)}").distinct()
        repeat(120) { i ->
            val ok = runCatching {
                (URI("${ways[i % ways.size]}/System/Info/Public").toURL().openConnection() as java.net.HttpURLConnection).run {
                    connectTimeout = 1500; readTimeout = 1500
                    responseCode == 200 && JSONObject(inputStream.bufferedReader().readText()).optString("Id").isNotEmpty()
                }
            }.getOrDefault(false)
            if (ok) return true
            delay(1000)
        }
        return false
    }

    override suspend fun remove(monitor: Monitor, settings: Boolean): String? = one.withLock { withContext(Dispatchers.IO) {
        val all = boxes()
        if (all.none { it.monitor == monitor } && monitor !in extraMonitors()) return@withContext "${monitor.label} couldn't be removed."
        for (b in all.filter { it.monitor == monitor }) {
            if (docker("rm", "-f", b.name) == null) return@withContext "${monitor.label} couldn't be removed."
            // only its own: a volume or folder another container uses too stays
            if (settings) {
                b.volumes.forEach { docker("volume", "rm", it) }
                if (monitor == Monitor.Goodiecat) goodiecatFolder(b, all)?.let(::clear)
            }
            stopped()?.let { o -> o.put("containers", JSONArray(o.optJSONArray("containers").strings() - b.name)); remember(o) }
        }
        removeExtra(monitor)
        null
    } }
    protected open fun removeExtra(monitor: Monitor) {}

    /** The folder Goodiecat's installer made, when it's only Goodiecat's: another container set up from it keeps it. */
    private fun goodiecatFolder(b: Box, all: List<Box>): File? {
        fun Box.dir() = labels.optString("com.docker.compose.project.working_dir")
        val dir = b.dir().takeIf { it.isNotEmpty() }?.let(::File) ?: return null
        return dir.takeIf { File(it, "config/goodiecat.yml").isFile && all.none { o -> o !== b && o.dir() == b.dir() } }
    }

    /** Only what the installer put there goes; the folder itself when nothing else is in it. */
    private fun clear(dir: File) {
        for (n in listOf("config", "assets", ".env", "docker-compose.yml")) File(dir, n).deleteRecursively()
        dir.delete()
    }

    protected object Quiet : SetupProgress {
        override fun step(s: SetupStep) {}
        override fun fraction(f: Float?) {}
        override fun log(line: String) {}
    }
}

internal fun JSONArray?.strings(): List<String> = this?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty()

/** Linux: Jellyfin may also be the Flatpak Sykino put here, or the system's own package. */
class LinuxThisPc(
    private val server: LinuxServerInstaller,
    record: File = File(server.home, ".local/share/sykino/stopped.json"),
    label: String = AutomationStack.LABEL,
    private val drivesUnit: String = JellyfinInstall.DRIVES_UNIT,
    /** The system package's service (tests: one that isn't there). */
    private val service: String = "jellyfin.service",
    sees: (String) -> Boolean = { true },
) : DesktopThisPc(record, label, sees) {

    override fun docker(vararg args: String, seconds: Long): String? =
        if (server.which("docker") == null) null else server.output(server.docker(*args), seconds)

    private fun user(vararg args: String) = server.run(listOf("systemctl", "--user", *args), seconds = 90, quiet = true) == 0
    private val autostart = File(server.home, ".config/autostart")

    override fun ownJellyfin(): String = when {
        File(server.unitDir, server.unitName).exists() -> "flatpak"
        File(autostart, LinuxServerInstaller.AUTOSTART).exists() -> "signin"
        server.which("systemctl") != null && server.output(listOf("systemctl", "is-enabled", service))?.trim() == "enabled" || server.active(service) -> "service"
        else -> ""
    }

    override fun ownRuns(kind: String): Boolean = when (kind) {
        "flatpak" -> server.active(server.unitName, user = true)
        "signin" -> server.output(listOf(server.which("flatpak") ?: "flatpak", "ps", "--columns=application"))?.lines()?.any { it.trim() == JellyfinInstall.FLATPAK_ID } == true
        "service" -> server.active(service)
        else -> false
    }

    override suspend fun ownStop(kind: String, o: JSONObject): String? = when (kind) {
        "flatpak" -> if (user("disable", "--now", server.unitName)) null else "Jellyfin couldn't be stopped."
        "signin" -> {
            hide(LinuxServerInstaller.AUTOSTART, true)
            server.run(listOf(server.which("flatpak") ?: "flatpak", "kill", JellyfinInstall.FLATPAK_ID), env = server.flatpakEnv)
            null
        }
        // the system's own: the computer's password, once
        else -> server.asRoot("systemctl disable --now ${JellyfinInstall.quote(service)}\n", Quiet)
    }

    override suspend fun ownStart(kind: String, o: JSONObject): String? = when (kind) {
        "flatpak" -> if (user("enable", "--now", server.unitName)) null else "Jellyfin couldn't be started."
        "signin" -> {
            hide(LinuxServerInstaller.AUTOSTART, false)
            runCatching {
                Os.ownEnvironment(ProcessBuilder("setsid", "-f", server.which("flatpak") ?: "flatpak", "run", "--user", "--command=jellyfin", JellyfinInstall.FLATPAK_ID, "--service"))
                    .apply { environment().putAll(server.flatpakEnv) }.redirectErrorStream(true).redirectOutput(File("/dev/null"))
                    .redirectInput(ProcessBuilder.Redirect.from(File("/dev/null"))).start()
            }.fold({ null }, { "Jellyfin couldn't be started." })
        }
        else -> server.asRoot("systemctl enable --now ${JellyfinInstall.quote(service)}\n", Quiet)
    }

    /** A program started at sign-in, left out of it for now (the desktops' own way: Hidden=true). */
    private fun hide(name: String, yes: Boolean) {
        val f = File(autostart, name).takeIf { it.exists() } ?: return
        val lines = f.readLines().filterNot { it.startsWith("Hidden=") }
        f.writeText((if (yes) lines + "Hidden=true" else lines).joinToString("\n") + "\n")
    }

    // the drives' keeper starts Jellyfin's container again when a films drive is plugged in: it rests too
    override fun beforeStop(o: JSONObject) {
        if (File(server.unitDir, drivesUnit).exists()) { if (user("disable", "--now", drivesUnit)) o.put("drives", true) }
        else if (File(autostart, DRIVES).exists()) {
            hide(DRIVES, true); o.put("drives", true)
            val pid = File(System.getenv("XDG_RUNTIME_DIR") ?: "/tmp", "sykino-drives.pid")
            runCatching { ProcessHandle.of(pid.readText().trim().toLong()).ifPresent { it.destroy() } }
        }
    }

    override fun afterStart(o: JSONObject) {
        if (!o.optBoolean("drives")) return
        if (File(server.unitDir, drivesUnit).exists()) user("enable", "--now", drivesUnit)
        else hide(DRIVES, false)   // (back at the next sign-in)
    }

    override suspend fun dockerUp(o: JSONObject): String? =
        if (docker("version", seconds = 30) != null) null else "Docker isn't running on this PC. Restart the computer, then try again."

    // the office's PC app: its own installer's --remove, done here
    private val data = File(System.getenv("XDG_DATA_HOME")?.takeIf { it.isNotEmpty() && server.home.path == System.getProperty("user.home") } ?: "${server.home}/.local/share")
    private val officeApp = File(data, "goodieoffice")
    override fun extraMonitors() = if (File(officeApp, "current").exists()) setOf(Monitor.Office) else emptySet()
    override fun removeExtra(monitor: Monitor) {
        if (monitor != Monitor.Office || !File(officeApp, "current").exists()) return
        officeApp.deleteRecursively()
        File(server.home, ".local/bin/goodieoffice").delete()
        File(data, "applications/goodieoffice.desktop").delete()
        File(data, "icons/hicolor/512x512/apps/goodieoffice.png").delete()
    }

    private companion object { const val DRIVES = "sykino-drives.desktop" }
}

/**
 * Windows: Jellyfin is a Windows service (its switch needs Windows' Yes), and Docker Desktop keeps its share of the
 * memory for as long as it's open, so it's closed too once nothing else runs in it.
 */
class WindowsThisPc(
    private val server: WindowsServerInstaller,
    record: File = File(System.getenv("LOCALAPPDATA") ?: (System.getProperty("user.home") + "\\AppData\\Local"), "Sykino\\stopped.json"),
    label: String = AutomationStack.LABEL,
) : DesktopThisPc(record, label) {

    override fun docker(vararg args: String, seconds: Long): String? = server.output(listOf(WindowsDocker.cli()) + args, seconds)

    override suspend fun asks() = withContext(Dispatchers.IO) { if (ownJellyfin().isNotEmpty()) "Windows asks about PowerShell: that's Sykino, press Yes" else null }

    override fun ownJellyfin() = if (server.run(listOf("sc.exe", "query", WindowsInstall.SERVICE), quiet = true) == 0) "service" else ""
    // (the state's number, the same in every language: 1 is stopped)
    override fun ownRuns(kind: String) = server.output(listOf("sc.exe", "query", WindowsInstall.SERVICE))?.let { !Regex(":\\s*1\\s").containsMatchIn(it.lines().firstOrNull { l -> "STATE" in l } ?: it) } == true
    override suspend fun ownStop(kind: String, o: JSONObject) = server.asAdmin(WindowsInstall.switchScript(on = false), Quiet, "Jellyfin couldn't be stopped.")
    override suspend fun ownStart(kind: String, o: JSONObject) = server.asAdmin(WindowsInstall.switchScript(on = true), Quiet, "Jellyfin couldn't be started.")

    override suspend fun dockerDown(o: JSONObject) {
        if (!WindowsDocker.installed() || docker("ps", "-q")?.isBlank() != true) return
        o.put("docker", true)
        WindowsDocker.quit()?.let { o.put("autostart", it) }
    }

    override suspend fun dockerUp(o: JSONObject): String? {
        if (docker("version", seconds = 15) != null) return null
        // (only sticks while it's closed) with automation here it opens without its window, and with Windows from now on
        if (WindowsDocker.hasAutomation) WindowsDocker.open()
        else {
            if (o.has("autostart")) WindowsDocker.autoStart(o.optBoolean("autostart"))
            runCatching { ProcessBuilder(WindowsDocker.app).start() }
        }
        repeat(60) { if (docker("version", seconds = 10) != null) return null; delay(3000) }
        return "Docker Desktop didn't start. Open it from the Start menu, then try again."
    }
}
