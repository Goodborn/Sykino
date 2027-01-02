// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.data

/** How Jellyfin runs on this PC when Sykino puts it there. */
enum class InstallWay {
    /** The Jellyfin Flatpak, just for this person, started with the computer: any Linux, no Docker. */
    Flatpak,
    /** Docker put on first, then Jellyfin in it. */
    NewDocker,
    /** A Jellyfin container added to the Docker that's already here. */
    OwnDocker,
    /** Jellyfin's own Windows installer, as a service that starts with the computer. */
    Windows,
}

/**
 * This PC, looked over before asking: the ways it can take ([InstallWay.Flatpak] first), the ones that
 * need the computer's password once, and whether something that isn't Jellyfin holds Jellyfin's port.
 * [firewall]: the commands, as typed in a terminal, that let Jellyfin in from the home network when a
 * firewall would keep it out (the password again, unless the person runs them); [homeNetworks]: from where.
 */
data class PcCheck(
    val ways: List<InstallWay>,
    val password: Set<InstallWay> = emptySet(),
    val portTaken: Boolean = false,
    val firewall: List<String> = emptyList(),
    val homeNetworks: List<String> = emptyList(),
    /** How this PC asks before a change only its owner may make ("Windows asks about PowerShell: that's Sykino, press Yes"). */
    val asks: String = "Your computer asks for its password",
    /** The same, said after "Under 5 minutes · ", with "once" after it. */
    val asksShort: String = "this PC asks for its password",
    /** Where [firewall]'s commands go when the person runs them. */
    val shell: String = "In a terminal",
    /** Why no way is open, when [ways] is empty. */
    val missing: String = "This PC can't install Jellyfin by itself: it needs Flatpak (flatpak.org/setup) first.",
)

/** A setup's parts, in order, as its checklist shows them. */
enum class SetupStep { Prepare, Download, Start, Owner, Films, Automation, Connect }

/** Where a setup is: its step, how far into it (null when it can't tell), and the raw lines behind Show details. */
interface SetupProgress {
    fun step(s: SetupStep)
    fun fraction(f: Float?)
    fun log(line: String)
}

/**
 * Puts Jellyfin on this computer (the PC app only), able to read the film folders, and keeps it
 * running. Its first-time setup (owner, libraries) is [ServerSetup]'s, afterwards.
 */
interface ServerInstaller {
    /** Looks this PC over; a second or so, so off the main thread and once. */
    suspend fun check(): PcCheck
    /** What to call the person setting it up (their first name, from their account), or null. */
    fun ownerName(): String? = null
    /**
     * Installs Jellyfin the [way] chosen, [folders] readable by it, and starts it; with [openFirewall] it
     * also runs [PcCheck.firewall]. Null once it answers at [address], else the problem in words.
     */
    suspend fun install(way: InstallWay, folders: List<String>, openFirewall: Boolean, progress: SetupProgress,
                        /** Root work of what's set up after Jellyfin (the automation's Docker), done behind the same password. */
                        extra: JellyfinInstall.RootJob? = null): String?
    /**
     * Lets the Jellyfin Sykino put here read more [folders] (a library added later), restarting it when
     * it has to (a container the person made with docker compose too: its file gets the folder). Folders it can open
     * already change nothing, unless [force] (it should, but doesn't see one: restarted anyway). Null once it answers
     * again, else the problem in words.
     */
    suspend fun share(folders: List<String>, force: Boolean = false): String? = null
    /** What the Jellyfin on this PC needs before it can read [folder] (asked before [share], so the person can say yes first). */
    suspend fun access(folder: String): FolderAccess = FolderAccess.Ready(folder)
    /** Drives plugged in but not opened yet (the desktop may leave a USB disk closed until it's clicked in the file manager). */
    suspend fun sleepingDrives(): List<SleepingDrive> = emptyList()
    /** Opens (mounts) the drive [device] the way the file manager does; its folder, or why not. */
    suspend fun openDrive(device: String): Result<String> = Result.failure(IllegalStateException("This PC can't open drives from Sykino."))
    /** Where Jellyfin answers on this PC. */
    val address: String get() = "http://127.0.0.1:8096"
}

/** Whether the Jellyfin on this PC can open a folder, and what it takes when it can't yet. */
sealed interface FolderAccess {
    /** It can; [path] is what Jellyfin calls the folder (a container can know it by another name). */
    data class Ready(val path: String) : FolderAccess
    /** Sykino can let it in, but Jellyfin restarts for that: [how] it runs ("Flatpak", "Docker"), [note] anything extra to say. */
    data class Restart(val how: String, val note: String? = null) : FolderAccess
    /** Only the person can: [how] says what to change, [line] is the text to add (copied with a button). */
    data class Manual(val how: String, val line: String? = null) : FolderAccess
}

/**
 * The commands behind each way, kept apart from running them so they can be checked. Everything runs
 * as plain programs or POSIX sh, never the person's own shell or terminal, so fish, zsh or anything
 * else makes no difference.
 */
object JellyfinInstall {
    const val FLATPAK_ID = "org.jellyfin.JellyfinServer"
    const val FLATPAK_UNIT = "jellyfin-flatpak.service"
    const val FLATHUB = "https://dl.flathub.org/repo/flathub.flatpakrepo"
    /** linuxserver.io's image: Jellyfin runs as the person (PUID/PGID), so their own films need no extra rights. */
    const val IMAGE = "linuxserver/jellyfin:latest"
    /** On the containers Sykino makes, so it only ever replaces its own. */
    const val LABEL = "app.sykino.server"
    /** Jellyfin's discovery port: phones and TVs at home find the server through it. */
    const val DISCOVERY = 7359

    /** A shell word: the text in single quotes, its own single quotes kept. */
    fun quote(s: String) = "'" + s.replace("'", "'\\''") + "'"

    /** What the root script exits with when the PC must restart before it can go on (see [Packages.installLines]). */
    const val RESTART_CODE = 75
    /** Said then: restart, open Sykino, press the button again (the wizard keeps the answers but the password). */
    const val NEEDS_RESTART = "Your PC installed its updates and needs a restart first. Restart it, open Sykino and press Set it all up: " +
        "your answers are kept, only your password needs typing again."

    /** The system's package manager, only for putting Flatpak or Docker on when they're missing. */
    enum class Packages(val command: String, val flatpak: String, val docker: String) {
        Pacman("pacman", "flatpak", "docker"),
        Apt("apt-get", "flatpak", "docker.io"),
        Dnf("dnf", "flatpak", "moby-engine"),
        Zypper("zypper", "flatpak", "docker");

        fun installLines(names: List<String>): List<String> {
            val n = names.joinToString(" ") { quote(it) }
            return when (this) {
                // a PC whose package list is a few days old can't fetch those versions any more (the mirrors moved on):
                // then the keys and the system are brought up to date first, Arch's own safe way, and it's tried again
                Pacman -> listOf("pacman -S --needed --noconfirm $n || { echo 'Updating this PC first…'; " +
                    "pacman -Sy --needed --noconfirm archlinux-keyring; pacman -Su --noconfirm && pacman -S --needed --noconfirm $n; }")
                // another program installing something (a fresh system updates itself in the background) is waited for
                // (a power cut in the middle of an install leaves apt refusing everything until dpkg has finished it)
                Apt -> listOf("DEBIAN_FRONTEND=noninteractive dpkg --configure -a || true", "apt-get update || true", "DEBIAN_FRONTEND=noninteractive apt-get -o DPkg::Lock::Timeout=300 install -y $n")
                Dnf -> listOf("dnf install -y $n")
                Zypper -> listOf("ZYPP_LOCK_TIMEOUT=300 zypper --non-interactive install $n")
            }.let { if (this == Pacman) PACMAN_LOCK + it else it }
        }
    }

    /**
     * pacman doesn't wait for another install itself: up to five minutes for whoever holds its lock, and a lock nobody
     * holds any more (an update cut short by a crash or a power cut) is taken away, or nothing could ever be installed.
     */
    private val PACMAN_LOCK = listOf(
        "lock=/var/lib/pacman/db.lck",
        "held() { [ -e \"\$lock\" ] && ls -l /proc/[0-9]*/fd 2>/dev/null | grep -q \"\$lock\"; }",
        "i=0; while held && [ \"\$i\" -lt 150 ]; do [ \"\$i\" -gt 0 ] || echo 'Waiting for another update to finish…'; i=\$((i+1)); sleep 2; done",
        "held || rm -f \"\$lock\"",
    )

    enum class Firewall { Ufw, Firewalld }

    /** Tailscale's addresses: the person's own devices, away from home. */
    const val TAILSCALE = "100.64.0.0/10"

    /** The firewall's own entry for Jellyfin (a ufw app profile, a firewalld service): its two ports, under its name. */
    const val UFW_APP = "Jellyfin-Sykino"
    const val FIREWALLD_SERVICE = "sykino-jellyfin"

    /**
     * Lets Jellyfin, and only Jellyfin, in from the home [networks] (and the person's Tailscale devices
     * when [tailscale]): an entry for Jellyfin is made in the firewall holding just its two ports
     * (watching, being found), and only that entry is allowed, only from there. A firewall goes by ports,
     * not programs, so it's Jellyfin's because Jellyfin is what keeps those ports. [sudo] for the person
     * to type them; without, as root. The same words whichever shell runs them (single quotes, no escapes).
     */
    fun firewallCommands(fw: Firewall, port: Int, networks: List<String>, tailscale: Boolean, sudo: Boolean = false): List<String> {
        val s = if (sudo) "sudo " else ""
        val from = networks + if (tailscale) listOf(TAILSCALE) else emptyList()
        return when (fw) {
            Firewall.Ufw -> listOf(
                "printf '[$UFW_APP]\\ntitle=Jellyfin\\ndescription=Jellyfin, set up by Sykino\\nports=$port/tcp|$DISCOVERY/udp\\n' | ${s}tee /etc/ufw/applications.d/sykino >/dev/null",
            ) + from.map { "${s}ufw allow from $it to any app $UFW_APP comment Jellyfin" }
            Firewall.Firewalld -> listOf(
                "printf '<?xml version=\"1.0\" encoding=\"utf-8\"?>\\n<service><short>Jellyfin</short><description>Jellyfin, set up by Sykino</description>" +
                    "<port protocol=\"tcp\" port=\"$port\"/><port protocol=\"udp\" port=\"$DISCOVERY\"/></service>\\n' | ${s}tee /etc/firewalld/services/$FIREWALLD_SERVICE.xml >/dev/null",
                // known to firewalld before a rule can name it
                "${s}firewall-cmd --reload",
            ) + from.map { "${s}firewall-cmd --permanent --add-rich-rule='rule family=\"ipv4\" source address=\"$it\" service name=\"$FIREWALLD_SERVICE\" accept'" } +
                "${s}firewall-cmd --reload"
        }
    }

    /** Everything that needs root, done behind one password. */
    data class RootJob(
        val packages: Packages? = null,
        val install: List<String> = emptyList(),
        val startDocker: Boolean = false,
        /** [firewallCommands], when they're to be run. */
        val firewall: List<String> = emptyList(),
        /** Starts this person's services at boot, before anyone signs in (the Flatpak's). */
        val linger: String? = null,
        /** Puts this person in the docker group, so Docker works for them without the password again (through sg). */
        val joinDocker: String? = null,
    ) {
        val empty get() = install.isEmpty() && !startDocker && firewall.isEmpty() && linger == null && joinDocker == null

        /** Both jobs behind the one password. */
        operator fun plus(o: RootJob?): RootJob = if (o == null) this else RootJob(packages ?: o.packages, (install + o.install).distinct(),
            startDocker || o.startDocker, (firewall + o.firewall).distinct(), linger ?: o.linger, joinDocker ?: o.joinDocker)
    }

    /** Lines a running script prints to say which step it's on ("@@ Download"). */
    const val MARK = "@@ "

    /** The root part as a POSIX sh script, then [then] (more sh, e.g. the Docker part when only root can use Docker). */
    fun rootScript(job: RootJob, then: String = ""): String = buildString {
        appendLine("set -e")
        // pkexec starts with a bare environment
        appendLine("PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin")
        appendLine("export PATH")
        // the programs' own messages in English, so what went wrong can be read from them (see explain)
        appendLine("LC_ALL=C.UTF-8")
        appendLine("export LC_ALL")
        appendLine("echo '${MARK}Prepare'")
        if (job.install.isNotEmpty()) job.packages?.installLines(job.install)?.forEach(::appendLine)
        // the running kernel's drivers are gone (an update, Sykino's or the PC's own, replaced the kernel and it wasn't
        // restarted yet): Docker and the firewall can't start until it is, so stop here and say so (RESTART_CODE)
        if (job.startDocker || job.firewall.isNotEmpty())
            appendLine("[ -d \"/usr/lib/modules/\$(uname -r)\" ] || [ ! -d /usr/lib/modules ] || { echo 'This PC needs a restart to finish its updates'; exit $RESTART_CODE; }")
        job.joinDocker?.let {
            appendLine("getent group docker >/dev/null 2>&1 || groupadd -r docker")
            appendLine("usermod -aG docker ${quote(it)}")
        }
        if (job.startDocker) {
            appendLine("systemctl enable --now docker.service")
            appendLine("i=0")
            appendLine("until docker info >/dev/null 2>&1; do i=\$((i+1)); [ \"\$i\" -lt 30 ] || break; sleep 1; done")
        }
        // a firewall that won't take its entry doesn't stop the rest: Jellyfin still works on this PC
        job.firewall.forEach { appendLine("{ $it; } || echo 'The firewall did not take this step.'") }
        job.linger?.let { appendLine("loginctl enable-linger ${quote(it)} || true") }
        append(then)
    }

    // --- Flatpak --------------------------------------------------------------------------------

    /** Flathub for this person only, then Jellyfin from it (or brought up to date): no password. */
    fun flatpakGet(flatpak: String = "flatpak"): List<List<String>> = listOf(
        listOf(flatpak, "remote-add", "--user", "--if-not-exists", "flathub", FLATHUB),
        // not --noninteractive: without it flatpak says how far it is ("Installing 1/2… 45%")
        listOf(flatpak, "install", "--user", "-y", "--or-update", "flathub", FLATPAK_ID),
    )

    /**
     * Lets the Flatpak read each film folder (and nothing else of the home folder). A folder on a plugged-in
     * drive is let in by the drives' own place (/run/media), so it's still there after the drive was unplugged,
     * comes back under another name, or wasn't plugged in yet when Jellyfin started.
     */
    fun flatpakFolders(folders: List<String>, flatpak: String = "flatpak"): List<List<String>> =
        shareRoots(folders).map { listOf(flatpak, "override", "--user", "--filesystem=${grant(it)}:ro", FLATPAK_ID) }

    /** Where the desktop puts plugged-in drives (udisks: /run/media/<person>/<drive>; Debian and others: /media/<person>/<drive>). */
    val DRIVE_PLACES = listOf("/run/media", "/media")

    /** Whether [folder] is on a plugged-in drive (in one of [DRIVE_PLACES]). */
    fun onDrive(folder: String) = DRIVE_PLACES.any { folder.startsWith("$it/") }

    /** What to give Jellyfin for [folder]: the drives' place for a folder on a plugged-in drive, else the folder itself. */
    fun shareRoot(folder: String): String = DRIVE_PLACES.firstOrNull { folder.startsWith("$it/") } ?: folder.trimEnd('/').ifEmpty { "/" }

    /** The places to give Jellyfin for all of [folders], none inside another. */
    fun shareRoots(folders: List<String>): List<String> {
        val roots = folders.map(::shareRoot).distinct()
        return roots.filterNot { r -> roots.any { o -> o != r && covers(o, r) } }
    }

    /** Whether [folder] is [base] or inside it. */
    fun covers(base: String, folder: String): Boolean {
        val b = base.trimEnd('/'); val f = folder.trimEnd('/')
        return b.isEmpty() || f == b || f.startsWith("$b/")
    }

    /**
     * Whether the Flatpak's [filesystems] (`flatpak info --show-permissions`: "home", "xdg-videos/Films", "~/x:ro",
     * "/run/media", "!host"…) let it read [folder]. [xdg] turns "VIDEOS" into the person's Videos folder.
     */
    fun flatpakCovers(filesystems: List<String>, folder: String, home: String, xdg: (String) -> String?): Boolean =
        filesystems.mapNotNull { raw ->
            if (raw.startsWith("!")) return@mapNotNull null
            // the part after the last unescaped ':' says how (ro, rw, create)
            val p = Regex("""(?<!\\):(ro|rw|create)$""").replace(raw.trim(), "").replace("\\:", ":").replace("\\\\", "\\")
            val first = p.substringBefore('/'); val rest = p.substringAfter('/', "").let { if (it.isEmpty()) "" else "/$it" }
            when {
                p == "host" -> "/"
                p == "home" -> home
                p.startsWith("~/") -> home + p.removePrefix("~")
                p == "~" -> home
                first.startsWith("xdg-") -> when (val key = first.removePrefix("xdg-")) {
                    "videos", "music", "pictures", "documents", "download", "desktop", "public-share", "templates" ->
                        xdg(if (key == "public-share") "PUBLICSHARE" else key.uppercase())?.plus(rest)
                    else -> null
                }
                p.startsWith("/") -> p
                else -> null
            }
        }.any { covers(it, folder) }

    /**
     * [text] (a docker-compose file) with [line] added to the volumes of its [service], or null when its layout
     * isn't the plain one this can change safely (then the person adds it themselves).
     */
    fun composeWithVolume(text: String, service: String, line: String): String? {
        val lines = text.lines().toMutableList()
        fun indent(s: String) = s.length - s.trimStart().length
        val services = lines.indexOfFirst { it.trimEnd() == "services:" }.takeIf { it >= 0 } ?: return null
        // the service's own line: the first deeper key under services: named so
        var start = -1; var level = -1
        for (i in services + 1 until lines.size) {
            val l = lines[i]
            if (l.isBlank() || l.trimStart().startsWith("#")) continue
            if (indent(l) == 0) break
            val key = l.trim().removeSuffix(":").trim('"', '\'')
            if (level < 0) level = indent(l)
            if (indent(l) == level && l.trimEnd().endsWith(":") && key == service) { start = i; break }
        }
        if (start < 0) return null
        var end = lines.size
        for (i in start + 1 until lines.size) if (lines[i].isNotBlank() && !lines[i].trimStart().startsWith("#") && indent(lines[i]) <= level) { end = i; break }
        val vol = (start + 1 until end).firstOrNull { lines[it].trim() == "volumes:" && indent(lines[it]) > level } ?: return null
        // its list: "- …" lines under volumes:, one deeper (or at the same depth, which YAML allows)
        val items = (vol + 1 until end).takeWhile { i -> lines[i].isBlank() || lines[i].trimStart().startsWith("#") ||
            lines[i].trimStart().startsWith("- ") && indent(lines[i]) >= indent(lines[vol]) }
            .filter { lines[it].trimStart().startsWith("- ") }
        if (items.isEmpty()) return null
        val pad = " ".repeat(indent(lines[items.first()]))
        lines.add(items.last() + 1, "$pad- $line")
        return lines.joinToString("\n")
    }

    /** One compose volume line, quoted so spaces and ':' in a name are fine: "/run/media:/run/media:ro". */
    fun composeVolume(source: String, target: String) = "\"" + "$source:$target:ro".replace("\\", "\\\\").replace("\"", "\\\"") + "\""

    // --- the drives keeper ------------------------------------------------------------------------

    const val DRIVES_UNIT = "sykino-drives.service"

    /**
     * A small sh loop that keeps the drives the films are on ready for Jellyfin: it mounts a listed drive
     * (by its UUID, from [list]: "uuid<TAB>folder" lines) when the drive is plugged in or the PC starts (the
     * desktop may only mount it once it's opened in the file manager), never again after the person unmounted
     * it while it stays plugged in; and when a films folder comes back, it runs [whenBack] with "$f" set to it,
     * so a Jellyfin that can't see it is restarted. Sleeps between looks, so it costs nothing.
     */
    fun drivesScript(list: String, whenBack: String): String = """
        |#!/bin/sh
        |# Made by Sykino: keeps the drives with your films ready for Jellyfin.
        |list=${quote(list)}
        |ok=""        # drives mounted (or found mounted) since they were plugged in
        |back=""      # films folders there last time
        |first=1
        |while :; do
        |  if [ -f "${'$'}list" ]; then
        |    present=""
        |    while IFS='${"\t"}' read -r uuid folder; do
        |      [ -n "${'$'}uuid" ] || continue
        |      [ -e "/dev/disk/by-uuid/${'$'}uuid" ] || continue
        |      present="${'$'}present ${'$'}uuid"
        |      case " ${'$'}ok " in *" ${'$'}uuid "*) continue ;; esac
        |      if findmnt -rn -S "UUID=${'$'}uuid" >/dev/null 2>&1 ||
        |         udisksctl mount --no-user-interaction -b "/dev/disk/by-uuid/${'$'}uuid" >/dev/null 2>&1; then
        |        ok="${'$'}ok ${'$'}uuid"
        |      fi
        |    done < "${'$'}list"
        |    # a drive unplugged is mounted again when it comes back
        |    still=""
        |    for u in ${'$'}ok; do case " ${'$'}present " in *" ${'$'}u "*) still="${'$'}still ${'$'}u" ;; esac; done
        |    ok=${'$'}still
        |    now=""
        |    while IFS='${"\t"}' read -r uuid f; do
        |      [ -n "${'$'}f" ] && [ -d "${'$'}f" ] || continue
        |      now="${'$'}now${'$'}f
        |"
        |      if [ -z "${'$'}first" ] && ! printf '%s' "${'$'}back" | grep -Fxq -- "${'$'}f"; then
        |        $whenBack
        |      fi
        |    done < "${'$'}list"
        |    back=${'$'}now
        |    first=""
        |  fi
        |  sleep 10
        |done
        |""".trimMargin()

    /** The user service running [script] from login (or from the PC's start, when it may linger) on. */
    fun drivesUnit(script: String) = buildString {
        appendLine("[Unit]")
        appendLine("Description=Keeps the drives with your films ready for Jellyfin (set up by Sykino)")
        appendLine()
        appendLine("[Service]")
        appendLine("ExecStart=/bin/sh " + script.replace("%", "%%").let { if (' ' in it) "\"$it\"" else it })
        appendLine("Restart=always")
        appendLine("RestartSec=10")
        appendLine()
        appendLine("[Install]")
        appendLine("WantedBy=default.target")
    }

    /** What the keeper does when a films folder is back, for the Flatpak run by Sykino's own service. */
    fun flatpakWhenBack(unit: String = FLATPAK_UNIT) = "systemctl --user try-restart ${quote(unit)} >/dev/null 2>&1"

    /** …for the Flatpak started at sign-in (no systemd). */
    fun flatpakWhenBackNoSystemd(flatpak: String = "flatpak") =
        "${quote(flatpak)} kill $FLATPAK_ID >/dev/null 2>&1; sleep 2; setsid ${quote(flatpak)} run --command=jellyfin $FLATPAK_ID --service >/dev/null 2>&1 < /dev/null &"

    /** …for a Jellyfin container: started when it isn't running, restarted when it can't see the folder. */
    fun dockerWhenBack(container: String) = "c=${quote(container)}; " +
        "if [ \"${'$'}(docker inspect -f '{{.State.Running}}' \"${'$'}c\" 2>/dev/null)\" != true ]; then docker start \"${'$'}c\" >/dev/null 2>&1; " +
        "elif ! docker exec \"${'$'}c\" test -d \"${'$'}f\" >/dev/null 2>&1; then docker restart \"${'$'}c\" >/dev/null 2>&1; fi"

    /** Flatpak reads the part after a path's last ':' as how to share it, so a ':' in a name is escaped. */
    internal fun grant(path: String) = path.replace("\\", "\\\\").replace(":", "\\:")

    /**
     * The user service that keeps it running and brings it back after a restart: the package's own
     * template, run as this person. --service, because without it Jellyfin opens its web page in a browser.
     */
    fun flatpakUnit(flatpak: String = "/usr/bin/flatpak", env: Map<String, String> = emptyMap()) = buildString {
        appendLine("[Unit]")
        appendLine("Description=Jellyfin (Flatpak), set up by Sykino")
        appendLine()
        appendLine("[Service]")
        for ((k, v) in env) appendLine("Environment=\"" + "$k=$v".replace("\\", "\\\\").replace("\"", "\\\"").replace("%", "%%") + "\"")
        appendLine("ExecStart=$flatpak run --user --command=jellyfin $FLATPAK_ID --service")
        appendLine("ExecStop=$flatpak kill $FLATPAK_ID")
        appendLine("Restart=on-failure")
        appendLine("SuccessExitStatus=0 143")
        appendLine()
        appendLine("[Install]")
        appendLine("WantedBy=default.target")
    }

    /** Without systemd: started at sign-in instead (~/.config/autostart). */
    fun flatpakAutostart(flatpak: String = "flatpak") = """
        [Desktop Entry]
        Type=Application
        Name=Jellyfin
        Comment=Keeps your films for Sykino
        Exec=$flatpak run --user --command=jellyfin $FLATPAK_ID --service
        NoDisplay=true
        X-GNOME-Autostart-enabled=true
    """.trimIndent() + "\n"

    /** How far an install is from one of flatpak's lines ("Installing 2/3… 45%"), or null when the line doesn't say. */
    fun flatpakProgress(line: String): Float? {
        val pct = Regex("(\\d{1,3})%").findAll(line).lastOrNull()?.groupValues?.get(1)?.toFloat() ?: return null
        val part = Regex("(\\d+)/(\\d+)").find(line)?.groupValues
        val i = part?.get(1)?.toIntOrNull() ?: 1
        val n = part?.get(2)?.toIntOrNull()?.coerceAtLeast(1) ?: 1
        return (((i - 1).coerceIn(0, n) + pct.coerceIn(0f, 100f) / 100f) / n).coerceIn(0f, 1f)
    }

    // --- Docker ---------------------------------------------------------------------------------

    /** A Jellyfin container: [config] for its settings, the [folders] read-only at the same paths as on the PC. */
    data class DockerJob(
        val folders: List<String>,
        val config: String,
        val uid: Int,
        val gid: Int,
        val timeZone: String,
        val port: Int = 8096,
        /** Rootless Docker can't share the PC's network, so the ports are mapped instead. */
        val rootless: Boolean = false,
        /** The graphics chip, for converting films quickly when a device needs it. */
        val gpu: Boolean = false,
        /** Those of [folders] that aren't there right now (their drive is unplugged): kept, without stopping the rest. */
        val missing: Set<String> = emptySet(),
        /** Names to try, in order; one that's taken by a container Sykino didn't make is skipped. */
        val names: List<String> = listOf("jellyfin", "jellyfin-sykino"),
    )

    /** One --mount value; Docker reads it as CSV, so a field with a comma or quote is quoted. */
    fun mount(source: String, target: String, readOnly: Boolean, propagation: String? = null): String {
        fun field(s: String) = if (s.any { it == ',' || it == '"' || it == '\n' }) "\"" + s.replace("\"", "\"\"") + "\"" else s
        return (listOf("type=bind", field("source=$source"), field("target=$target")) + (if (readOnly) listOf("readonly") else emptyList()) +
            (propagation?.let { listOf("bind-propagation=$it") } ?: emptyList())).joinToString(",")
    }

    /**
     * SELinux (Fedora and its family) keeps a container out of the person's own folders unless they're relabelled,
     * which would touch their files; this turns that off for the one container instead. Ignored without SELinux.
     */
    val NO_LABELS = listOf("--security-opt", "label=disable")

    /** What programs say (in lower case) when the internet is gone, rather than the thing asked for. */
    private val NO_NET = listOf("could not resolve", "couldn't resolve", "unable to connect", "could not connect", "couldn't connect", "name resolution", "temporary failure",
        "network is unreachable", "tls handshake", "no route to host", "i/o timeout", "no such host", "dial tcp", "connection reset", "connection timed out", "unexpected eof")
    fun noInternet(said: String): Boolean = said.lowercase().let { t -> NO_NET.any { it in t } }
    /** Said while a download waits for the internet (the set-up page shows it under its ring). */
    const val WAITING = "No internet right now. It carries on by itself once it's back."
    /** How often the internet is looked for, 10 s apart, before a download gives up: a good quarter of an hour. */
    const val WAITS = 90

    /**
     * A sh function, `pull <image>`: three tries, and an image that's already here will do when the download won't.
     * One named by its exact contents (@sha256) that's here is that very one: nothing is asked online, so a set-up that
     * carries on goes straight to what's missing. With the internet gone it waits and carries on by itself once it's back (Docker keeps what it had).
     * (What went wrong is kept in the script itself: a file of it stayed empty on a full disk, the very thing to be told.)
     */
    val PULL = """
        pull() {
          case "${'$'}1" in *@sha256:*) docker image inspect "${'$'}1" >/dev/null 2>&1 && return 0 ;; esac
          n=0
          while ! { said=${'$'}(docker pull "${'$'}1" 2>&1 >&3 3>&-); } 3>&1; do
            printf '%s\n' "${'$'}said"; n=${'$'}((n+1))
            if [ ${'$'}n -lt 3 ]; then echo 'Trying the download again…'; sleep 5; continue; fi
            if docker image inspect "${'$'}1" >/dev/null 2>&1; then break; fi
            if [ ${'$'}n -lt $WAITS ] && printf '%s' "${'$'}said" | grep -qiE ${quote(NO_NET.joinToString("|"))}; then echo ${quote(WAITING)}; sleep 10; continue; fi
            return 1
          done
        }
    """.trimIndent()

    /** In a script's output, "@@Part 2/7": which of its downloads it's on, so the progress is of all of them. */
    const val PART = MARK + "Part "
    /** [images] downloaded one after the other, each saying which it is. */
    fun pulls(images: List<String>): String = images.withIndex().joinToString("") { (i, image) -> "echo '$PART${i + 1}/${images.size}'\npull $image\n" }

    /** The same for what isn't a script: [get] says whether it worked and what it said. True once it has. */
    suspend fun patiently(log: (String) -> Unit, wait: suspend (Long) -> Unit = { kotlinx.coroutines.delay(it) }, here: () -> Boolean = { false },
                          get: suspend () -> Pair<Boolean, String>): Boolean {
        for (n in 1..WAITS) {
            val (worked, said) = get()
            if (worked) return true
            if (n < 3) { log("Trying the download again…"); wait(5_000); continue }
            if (here()) return true
            if (!noInternet(said)) return false
            log(WAITING); wait(10_000)
        }
        return false
    }

    /** The `docker run` words (already quoted for sh); the name comes from the script's `$name`. */
    fun dockerRun(job: DockerJob): List<String> = buildList {
        addAll(listOf("docker", "run", "-d", "--name", "\"\$name\"", "--label", "$LABEL=yes", "--restart", "unless-stopped"))
        addAll(NO_LABELS)
        addAll(listOf("-e", "PUID=${job.uid}", "-e", "PGID=${job.gid}", "-e", quote("TZ=${job.timeZone}")))
        if (job.rootless) addAll(listOf("-p", "${job.port}:8096", "-p", "$DISCOVERY:$DISCOVERY/udp"))
        else addAll(listOf("--network", "host"))
        if (job.gpu) addAll(listOf("--device", "/dev/dri:/dev/dri"))
        addAll(listOf("--mount", quote(mount(job.config, "/config", false))))
        for (f in shareRoots(job.folders)) {
            // the drives' place: made when it isn't there yet (no drive plugged in since the PC started), and drives
            // mounted later show up inside too (rslave), so a drive plugged in after Jellyfin started is seen
            // (--mount refuses a folder that isn't there, and -v can't take a ':' in a name)
            if (f in job.missing && ':' in f) continue
            if ((f in DRIVE_PLACES || f in job.missing) && !job.rootless) addAll(listOf("-v", quote("$f:$f:ro,rslave")))
            else addAll(listOf("--mount", quote(mount(f, f, true, propagation = if (f in DRIVE_PLACES) "rslave" else null))))
        }
        add(IMAGE)
    }

    /**
     * Downloads the image and starts the container, as POSIX sh. It's named jellyfin, or
     * jellyfin-sykino when something else has that name; only containers Sykino made are replaced, and the
     * one replaced waits aside ("-before") until the new one runs: it comes back when that fails.
     */
    fun dockerScript(job: DockerJob): String = buildString {
        appendLine("set -e")
        appendLine("echo '${MARK}Download'")
        appendLine(PULL)
        appendLine("pull $IMAGE")
        appendLine("echo '${MARK}Start'")
        appendLine("ours() { [ \"\$(docker inspect -f '{{index .Config.Labels \"$LABEL\"}}' \"\$1\" 2>/dev/null)\" = yes ]; }")
        appendLine("drop() { if ours \"\$1\"; then docker rm -f \"\$1\" >/dev/null; fi; }")
        appendLine("name=")
        appendLine("old=")
        appendLine("for n in ${job.names.joinToString(" ") { quote(it) }}; do")
        appendLine("  if ! docker inspect \"\$n\" >/dev/null 2>&1; then name=\$n; break; fi")
        appendLine("  if ours \"\$n\"; then name=\$n; old=\$n-before; break; fi")
        appendLine("done")
        appendLine("[ -n \"\$name\" ] || { echo ${quote("Other containers already have the names " + job.names.joinToString(" and ") + ".")}; exit 3; }")
        appendLine("if [ -n \"\$old\" ]; then drop \"\$old\"; docker rename \"\$name\" \"\$old\"; docker stop \"\$old\" >/dev/null || true; fi")
        appendLine("if " + dockerRun(job).joinToString(" ") + "; then drop \"\$name-before\"")
        appendLine("else")
        appendLine("  drop \"\$name\"")
        appendLine("  if [ -n \"\$old\" ]; then docker rename \"\$old\" \"\$name\"; docker start \"\$name\" >/dev/null; fi")
        appendLine("  exit 1")
        appendLine("fi")
    }

    /**
     * How far `docker pull` is, from its lines ("a1b2c3d4e5f6: Pull complete"): layers done of layers seen, one downloaded
     * but not unpacked yet for a half. As one of several ([part] of [of], from a [PART] line), how far all of them are.
     */
    class PullProgress(private val part: Int = 1, private val of: Int = 1) {
        private val half = mutableSetOf<String>()
        /** Before its first line: the ones before it are in. */
        val start: Float get() = (part - 1f) / of
        private val layers = mutableSetOf<String>()
        private val done = mutableSetOf<String>()
        companion object {
            /** From a [PART] line; null for any other. */
            fun part(l: String): PullProgress? = l.takeIf { it.startsWith(PART) }?.removePrefix(PART)?.split('/')?.mapNotNull { it.trim().toIntOrNull() }
                ?.takeIf { it.size == 2 && it[0] in 1..it[1] }?.let { PullProgress(it[0], it[1]) }
        }
        fun line(l: String): Float? {
            val m = Regex("^([0-9a-f]{12}): (.+)$").find(l.trim()) ?: return null
            val (id, what) = m.destructured
            layers += id
            if (what.startsWith("Pull complete") || what.startsWith("Already exists")) done += id
            if (what.startsWith("Download complete")) half += id
            return start + (done.size + (half - done).size / 2f) / layers.size / of
        }
    }
}
