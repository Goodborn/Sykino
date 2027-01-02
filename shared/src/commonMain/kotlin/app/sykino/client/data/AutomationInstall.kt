// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.data

import app.sykino.sys.fmt

/** A Usenet provider the person pays for: its news server and their account there. */
data class UsenetProvider(val host: String, val port: Int = 563, val ssl: Boolean = true, val user: String, val password: String, val connections: Int = 8)

/**
 * The person's VPN, for qBittorrent only: their provider (Gluetun's name for it, "mullvad", "protonvpn"…) and
 * either a WireGuard key and address or an OpenVPN name and password; [countries] narrows the servers ("Netherlands").
 */
/** Said when a VPN being turned on didn't connect: it stays on, and its kill switch keeps downloads stopped. */
const val KILL_SWITCH_HELD = "The VPN didn't connect, so its kill switch has paused downloads. Check its details, or download without it for now."

data class VpnSettings(val provider: String, val wireguard: Boolean, val privateKey: String = "", val addresses: String = "",
                       val user: String = "", val password: String = "", val countries: String = "") {
    /** Gluetun's settings, as its environment. */
    fun env(): List<Pair<String, String>> = buildList {
        add("VPN_SERVICE_PROVIDER" to provider)
        add("VPN_TYPE" to if (wireguard) "wireguard" else "openvpn")
        if (wireguard) { add("WIREGUARD_PRIVATE_KEY" to privateKey); if (addresses.isNotBlank()) add("WIREGUARD_ADDRESSES" to addresses) }
        else { add("OPENVPN_USER" to user); add("OPENVPN_PASSWORD" to password) }
        if (countries.isNotBlank()) add("SERVER_COUNTRIES" to countries)
    }

    fun toJson(): app.sykino.json.JSONObject = app.sykino.json.JSONObject().put("provider", provider).put("wireguard", wireguard).put("privateKey", privateKey)
        .put("addresses", addresses).put("user", user).put("password", password).put("countries", countries)

    companion object {
        fun fromJson(o: app.sykino.json.JSONObject?) = o?.let {
            VpnSettings(it.optString("provider"), it.optBoolean("wireguard"), it.optString("privateKey"), it.optString("addresses"),
                it.optString("user"), it.optString("password"), it.optString("countries"))
        }
        /** Gluetun's names for the providers most people use, in the order the picker shows them. */
        val PROVIDERS = listOf("mullvad" to "Mullvad", "protonvpn" to "Proton VPN", "nordvpn" to "NordVPN", "surfshark" to "Surfshark",
            "private internet access" to "Private Internet Access", "airvpn" to "AirVPN", "windscribe" to "Windscribe", "ivpn" to "IVPN",
            "expressvpn" to "ExpressVPN", "cyberghost" to "CyberGhost")
    }
}

/**
 * Direct downloads (Downarr, experimental): a debrid account ([debrid] "alldebrid" or "realdebrid", its API key)
 * and a MyJDownloader account, which the JDownloader Sykino installs signs in to. Sources are the person's own,
 * added in Downarr's page; Sykino comes with none.
 */
data class DownarrSettings(val debrid: String, val debridKey: String, val myjdEmail: String, val myjdPassword: String) {
    fun toJson(): app.sykino.json.JSONObject = app.sykino.json.JSONObject().put("debrid", debrid).put("debridKey", debridKey)
        .put("myjdEmail", myjdEmail).put("myjdPassword", myjdPassword)

    companion object {
        fun fromJson(o: app.sykino.json.JSONObject?) = o?.let {
            DownarrSettings(it.optString("debrid"), it.optString("debridKey"), it.optString("myjdEmail"), it.optString("myjdPassword"))
        }
        /** What JDownloader calls itself in the MyJDownloader account. */
        const val DEVICE = "Sykino"
    }
}

/** Where new films and shows go, and where they download to first (best on the same drive: moving is then instant). */
data class AutoFolders(val films: String, val shows: String, val downloads: String)

/**
 * This PC looked over before setting automation up: whether Docker is here (else it's installed, behind the
 * password), the services already running here ([found]: offer to connect them instead), the ports that had to
 * move because something else has them, the free space on the films' drive, and [missing]: why it can't be done.
 */
data class AutoCheck(
    val docker: Boolean,
    val password: Boolean,
    val found: List<ServiceLink> = emptyList(),
    val ports: Map<Service, Int> = emptyMap(),
    val freeGb: Long? = null,
    val missing: String? = null,
    /** Commands that let the family's devices reach Seerr past this PC's firewall (empty: no firewall on). */
    val firewall: List<String> = emptyList(),
    /** What this PC asks for when [password] is true, said after "A few minutes ·". */
    val asks: String = "this PC asks for its password once",
)

/** Puts the automation services on this PC (the PC app on Linux only) and takes them off again. */
interface AutomationInstaller {
    /**
     * When Sykino opens on the PC that runs automation: what keeps the apps running is put right and started if it
     * isn't (Windows: Docker Desktop, set to start at sign-in). Nothing where there's nothing to do.
     */
    suspend fun keepRunning() {}
    /** [resuming]: one that stopped halfway goes on, so part of the room it asks for is already taken by what it put there. */
    suspend fun check(folders: AutoFolders, resuming: Boolean = false): AutoCheck
    /**
     * Installs and starts every service in Docker, each with its own key, the folders shared, and returns how Sykino
     * reaches them (not yet connected to each other: that's [Wiring]'s), or the problem in words.
     */
    suspend fun install(folders: AutoFolders, openFirewall: Boolean, progress: SetupProgress): Pair<AutomationKeys?, String?>

    /**
     * The root work [install] will need (Docker installed, started and usable by this person, the firewall), to be done
     * earlier behind Jellyfin's own password, so first setup asks only once. Null when there's nothing, or on Windows.
     */
    suspend fun rootNeeds(openFirewall: Boolean): JellyfinInstall.RootJob? = null
    /** The containers Sykino made go; their settings too with [settings]. Films and downloads are never touched. */
    suspend fun remove(settings: Boolean): String?
    /** Whether Sykino's own automation containers are on this PC. */
    fun installed(): Boolean
    /**
     * The home's other devices were let in to the apps, but this PC's firewall keeps them out again (Windows: it asked
     * about Docker once, for another app, and was told Cancel or nothing at all; that blocks all of Docker).
     */
    suspend fun shutOut(): Boolean = false
    /** Takes away what [shutOut] found, nothing more. Null when done, else the problem in words. */
    suspend fun letBackIn(): String? = null
    /**
     * The same [links] with their keys filled in where this PC can read them from the service's own settings
     * (its Docker container's files, only read, never changed); the rest as they were.
     */
    suspend fun findKeys(links: List<ServiceLink>): List<ServiceLink> = links
    /** Sykino's own services that run another version than the one this Sykino was tested with. */
    suspend fun outdated(): List<Service> = emptyList()
    /**
     * Brings [outdated] ones to the tested version, one at a time: the old container is kept aside until the new one
     * answers, and put back when it doesn't. Null when all went well, else what happened in words.
     */
    suspend fun update(progress: SetupProgress): String? = null

    /** Set-up stopped because the computer has to restart first (Windows: its Linux part, Docker Desktop). */
    val restartPending: Boolean get() = false
    /** Restarts the computer now; Sykino opens by itself afterwards and goes back to the set-up. Null when it's restarting, else why not. */
    fun restartNow(): String? = "Restart the computer, then open Sykino."
    /** While set-up runs ([on]): should this computer go off in the middle, Sykino opens by itself at the next sign-in and goes back to it. */
    suspend fun comesBack(on: Boolean) {}
    /** True once after the computer restarted in the middle of set-up: Sykino goes straight back to it. */
    fun resumeAfterRestart(): Boolean = false

    /** Starts [s] again (stopped or stuck), when Sykino put it on this PC. Null when it answers again, else what's wrong. */
    suspend fun restart(s: Service): String? = "Only the server's own computer can restart it."
    /** Starts again or stops [s] (reached at [url]) on this PC: Sykino's own, or the Docker container that serves it here. Null when done, else why not. */
    suspend fun power(s: Service, url: String, on: Boolean, again: Boolean = false): String? = "Only the server's own computer can do that."
    /** Whether [s] (reached at [url]) runs on this PC in a way Sykino can start, stop and restart. */
    suspend fun canPower(s: Service, url: String): Boolean = false
    /** The folders it was set up with (null: not set up here, or before Sykino kept them). */
    fun folders(): AutoFolders? = null
    /** Adds Usenet downloads (SABnzbd, with [provider]) next to the others: how to reach it, or the problem in words. */
    suspend fun addUsenet(provider: UsenetProvider, folders: AutoFolders, progress: SetupProgress): Pair<ServiceLink?, String?> = null to "Not on this device."

    /** FlareSolverr next to the others when an earlier Sykino set them up without it: how to reach it, or the problem in words. */
    suspend fun addFlareSolverr(progress: SetupProgress): Pair<ServiceLink?, String?> = null to "Not on this device."
    /** Whether [addFlareSolverr] works here (else the steps to do it by hand are shown). */
    val addsFlareSolverr: Boolean get() = false
    /**
     * Puts qBittorrent behind [vpn] (all its traffic through it, none at all while it's down), or back on the
     * PC's own connection with null. How to reach the VPN's control page (null when off), or the problem in words.
     */
    suspend fun setVpn(vpn: VpnSettings?, folders: AutoFolders, progress: SetupProgress): Pair<ServiceLink?, String?> = null to "Not on this device."
    /** Direct downloads on (Downarr + JDownloader) or off with null: how to reach Downarr, or the problem in words. */
    suspend fun setDownarr(d: DownarrSettings?, folders: AutoFolders, progress: SetupProgress): Pair<ServiceLink?, String?> = null to "Not on this device."
    /** How the services reach each other: as Sykino does here (the PC's own network), or by their containers' names. */
    fun inside(keys: AutomationKeys): Map<Service, String> = keys.links.associate { it.service to it.url }
    /** Jellyfin, on this PC at [port], as the services reach it. */
    fun jellyfinInside(port: Int): String = "http://127.0.0.1:$port"
    /** [folders] as the services see them in their containers (the same paths, unless they're shared elsewhere inside). */
    fun seen(folders: AutoFolders): AutoFolders = folders
}

/**
 * Docker Desktop's way (Windows): every container on Sykino's own network "sykino" (they find each other by name) with
 * its port published, its settings in a Docker volume of its own name (databases don't like Windows folders), and
 * the PC's folders shared at [shares] (on the PC to inside, "/data/films"…).
 */
class DesktopDocker(val shares: List<Pair<String, String>>) {
    companion object {
        const val NETWORK = "sykino"
        /** Where the films, shows and downloads folders are inside the containers. */
        const val FILMS = "/data/films"
        const val SHOWS = "/data/shows"
        const val DOWNLOADS = "/data/downloads"
        /** Jellyfin, a Windows service on the PC itself, as the containers reach it. */
        const val HOST = "host.docker.internal"
        /** The user and group the services run as (Windows folders don't mind which). */
        const val ID = 1000
    }
}

/**
 * The services Sykino installs, at versions tested together (pinned, so an update only comes with a Sykino release
 * that was tested with it), and everything about running them that can be checked without running them.
 */
object AutomationStack {
    /** What Jellyfin, Docker and the apps take at most of the room asked for, while they go in. */
    private const val GOES_IN_GB = 10L
    /** Room for the apps on the drive Docker keeps them on. */
    private const val OWN_GB = 6L

    /**
     * Too little room, in words, or null: [free] on the films' drive, of which [need] is asked for, and [own] on the
     * PC's own drive, where the apps themselves go ([docker]: GB Docker still needs there). One that goes on after
     * stopping halfway ([resuming]) isn't stopped for the room its own downloads took. (null = couldn't tell: not held up)
     */
    fun roomShort(free: Long?, need: Long, own: Long?, resuming: Boolean, docker: Long = 0): String? {
        val films = if (resuming) need - GOES_IN_GB else need
        val here = OWN_GB + docker
        return when {
            free != null && free < films -> "It needs at least $films GB free on your films' drive ($free GB now)."
            !resuming && own != null && own < here -> "It needs at least $here GB free on this PC's own drive ($own GB now)."
            else -> null
        }
    }

    /** On every container Sykino makes for automation, so only those are ever replaced or removed. */
    const val LABEL = "app.sykino.automation"
    const val NAME_PREFIX = "sykino-"

    /** Image per service, by digest: exactly what was tested. */
    val images = mapOf(
        Service.Seerr to "ghcr.io/seerr-team/seerr:v3.5.0@sha256:27602401178d54f1964442287b9f23f67a3fa2252645ee8065839ea1c3f69e45",
        Service.Radarr to "lscr.io/linuxserver/radarr:6.4.4.10685-ls322@sha256:ff4430fe2d6159b4dbaac9903acfecee5aa68dec8c929259e2f3114c63f7a09e",
        Service.Sonarr to "lscr.io/linuxserver/sonarr:4.0.20.3014-ls329@sha256:44b06045a98bc1f237b9ffefc4b28dab64cb29305e4a2a94875ae93b5224e4cc",
        Service.Prowlarr to "lscr.io/linuxserver/prowlarr:2.6.5.5623-ls164@sha256:4e992f9b9229bc8c97c666b10b042a7360bce1d99b196e8aa29fd9805849cbf1",
        Service.Bazarr to "lscr.io/linuxserver/bazarr:v1.6.2-ls368@sha256:fb0437897eaa7f96cf6ac42f795f8dcc208d34ec969eac5d366454e767304eb9",
        Service.QBittorrent to "lscr.io/linuxserver/qbittorrent:5.2.4_v2.0.15-ls481@sha256:1ea873647c43d566f251a7122aee330b184509c57ee3257ed19f62dac0f8f24b",
        Service.Sabnzbd to "lscr.io/linuxserver/sabnzbd:5.1.3-ls277@sha256:7a13af91cf296399e302d2fb6fc709d6e2ea15e3094f220684611fbe1dd43625",
        Service.Vpn to "qmcgaw/gluetun:v3.41.3@sha256:fa19cc76b2af13d57a8d3dc3066f2ada061b1c761b8aecf989b3877c0486e027",
        // Downarr has no version tags: this is the build tested with this Sykino
        Service.Downarr to "registry.gitlab.com/bon-sama/downarr:latest@sha256:63127a5eb20f80808dfcb148c6cee1c6f65d088712ad0344774ad0147854e799",
        Service.JDownloader to "jlesage/jdownloader-2:v26.09.1@sha256:bd6cd2fdc72818f30207e677b33cd7f1b425048c4e7132624e541e99f992be4c",
        Service.FlareSolverr to "ghcr.io/flaresolverr/flaresolverr:v3.5.2@sha256:c80ae007ce2ccdcd217a12426e4f039ef763ff90738c808d38810c3e59323767",
    )
    /** Downarr's own port when Sykino installs it. */
    const val DOWNARR_PORT = 8083
    /** SABnzbd's own port when Sykino installs it (its usual 8080 is qBittorrent's). */
    const val SABNZBD_PORT = 8085
    /** In the order they're started: the ones the others connect to first. */
    val services = listOf(Service.QBittorrent, Service.Prowlarr, Service.Radarr, Service.Sonarr, Service.Bazarr, Service.Seerr, Service.FlareSolverr)

    fun container(s: Service, prefix: String = NAME_PREFIX) = prefix + s.name.lowercase()

    private val random = object { fun nextInt(n: Int) = (app.sykino.sys.secureRandomBytes(4).fold(0L) { a, b -> (a shl 8) or (b.toLong() and 0xFF) } % n).toInt(); fun nextBytes(b: ByteArray) { app.sykino.sys.secureRandomBytes(b.size).copyInto(b) } }

    /** A new API key: 32 hex characters, always with a letter (Bazarr reads an all-digit key as a number and refuses it). */
    fun newKey(): String {
        while (true) {
            val k = (1..16).joinToString("") { "%02x".fmt(random.nextInt(256)) }
            if (k.any { it in 'a'..'f' }) return k
        }
    }

    /** A password for the download program's page, only ever typed by Sykino. */
    fun newPassword(): String {
        val chars = "abcdefghijkmnopqrstuvwxyzABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        return (1..20).map { chars[random.nextInt(chars.length)] }.joinToString("")
    }

    /**
     * Radarr's, Sonarr's or Prowlarr's settings before their first start: its port and key, and a sign-in asked from
     * everywhere, the home network too (Sykino uses the key; the name and password come with Wiring's one sign-in).
     */
    fun servarrConfig(s: Service, port: Int, key: String) = """
        <Config>
          <BindAddress>*</BindAddress>
          <Port>$port</Port>
          <UrlBase></UrlBase>
          <ApiKey>$key</ApiKey>
          <AuthenticationMethod>Forms</AuthenticationMethod>
          <AuthenticationRequired>Enabled</AuthenticationRequired>
          <UpdateMechanism>Docker</UpdateMechanism>
          <LogLevel>info</LogLevel>
          <InstanceName>${s.label}</InstanceName>
        </Config>
    """.trimIndent() + "\n"

    /** qBittorrent's password as it stores it: PBKDF2-SHA512, 100 000 rounds, a 16-byte salt. */
    fun qbitHash(password: String, salt: ByteArray = ByteArray(16).also(random::nextBytes)): String {
        val key = app.sykino.sys.pbkdf2Sha512(password, salt, 100_000, 64)
        @OptIn(kotlin.io.encoding.ExperimentalEncodingApi::class)
        val b64 = kotlin.io.encoding.Base64
        return "@ByteArray(${b64.encode(salt)}:${b64.encode(key)})"
    }

    /** qBittorrent's settings before its first start: its page's port, name and password, and where downloads go. */
    fun qbitConfig(port: Int, user: String, password: String, downloads: String) = """
        [BitTorrent]
        Session\DefaultSavePath=$downloads
        Session\TempPath=$downloads/.incomplete
        Session\TempPathEnabled=true

        [LegalNotice]
        Accepted=true

        [Preferences]
        WebUI\Port=$port
        WebUI\Username=$user
        WebUI\Password_PBKDF2="${qbitHash(password)}"
        WebUI\HostHeaderValidation=false
        WebUI\LocalHostAuth=true
    """.trimIndent() + "\n"

    /**
     * SABnzbd's settings before its first start: its port and keys, where downloads go, the person's provider, and
     * the categories Radarr and Sonarr use.
     */
    fun sabConfig(port: Int, key: String, nzbKey: String, downloads: String, p: UsenetProvider) = """
        [misc]
        api_key = $key
        nzb_key = $nzbKey
        port = $port
        host = 0.0.0.0
        host_whitelist = ,
        download_dir = $downloads/.usenet-incomplete
        complete_dir = $downloads
        [servers]
        [[${sabHost(p.host)}]]
        name = ${sabValue(sabHost(p.host))}
        displayname = ${sabValue(sabHost(p.host))}
        host = ${sabValue(sabHost(p.host))}
        port = ${p.port}
        ssl = ${if (p.ssl) 1 else 0}
        username = ${sabValue(p.user)}
        password = ${sabValue(p.password)}
        connections = ${p.connections}
        enable = 1
        [categories]
        [[films]]
        name = films
        dir = films
        [[shows]]
        name = shows
        dir = shows
    """.trimIndent() + "\n"

    /** A provider's address as a section name: one line, no brackets. */
    internal fun sabHost(host: String) = host.filter { it !in "[]\r\n" }.trim()

    /**
     * What the person typed, as SABnzbd's ini reads it back: a bare "," makes a list and "#" a comment, so such a
     * value is put in triple quotes (all on one line).
     */
    internal fun sabValue(s: String): String {
        val t = s.filter { it != '\r' && it != '\n' }
        val tq = "\"\"\""
        return when {
            t.none { it in ",#\"'[]" } && t == t.trim() -> t
            tq !in t && !t.endsWith("\"") -> tq + t + tq
            else -> "'''$t'''"
        }
    }

    /** Bazarr's port before its first start (it fills in everything else, its key too, by itself). */
    fun bazarrConfig(port: Int) = "general:\n  port: $port\n"

    /** Bazarr's own settings [text] with its page on [port] (the "port:" under "general:", nobody else's). */
    fun bazarrPort(text: String, port: Int): String {
        var general = false
        return text.lines().joinToString("\n") { l ->
            if (l.isNotBlank() && !l[0].isWhitespace()) general = l.trimEnd() == "general:"
            if (general && Regex("^ +port: .*").matches(l)) l.substringBefore("port:") + "port: $port" else l
        }
    }

    /**
     * The `docker run` words for [s] (quoted for sh): on the PC's own network (so they reach each other and Jellyfin at
     * 127.0.0.1, with no firewall between them), as the person (their files stay theirs), restarted with the computer.
     * [folders] are shared at the same paths they have on the PC, so a path means the same thing everywhere.
     */
    fun dockerRun(s: Service, config: String, folders: List<String>, uid: Int, gid: Int, timeZone: String, port: Int,
                  prefix: String = NAME_PREFIX, label: String = LABEL, image: String = images.getValue(s),
                  /** "host", or "container:<the VPN's>" for qBittorrent behind it. */
                  network: String = "host",
                  /** Docker Desktop's way instead: [folders] and [config] are then unused (see [DesktopDocker]). */
                  desktop: DesktopDocker? = null): List<String> = buildList {
        val q: (String) -> String = if (desktop != null) { w -> w } else JellyfinInstall::quote
        val name = container(s, prefix)
        val shared = network.startsWith("container:")
        addAll(listOf("docker", "run", "-d", "--name", name, "--label", "$label=yes", "--restart", "unless-stopped",
            "--network", if (desktop != null && !shared) DesktopDocker.NETWORK else network))
        if (desktop != null && !shared) addAll(listOf("-p", "$port:$port"))
        if (desktop == null) addAll(JellyfinInstall.NO_LABELS)
        addAll(listOf("-e", "PUID=$uid", "-e", "PGID=$gid", "-e", q("TZ=$timeZone")))
        val inside = if (s == Service.Seerr) "/app/config" else "/config"
        // Seerr runs as its own user and keeps its settings in /app/config; its port comes from PORT
        when (s) {
            Service.Seerr -> addAll(listOf("-e", "PORT=$port", "-e", "LOG_LEVEL=info", "--user", "$uid:$gid"))
            Service.QBittorrent -> addAll(listOf("-e", "WEBUI_PORT=$port"))
            Service.FlareSolverr -> addAll(listOf("-e", "PORT=$port", "-e", "LOG_LEVEL=info"))
            else -> {}
        }
        if (desktop != null) addAll(listOf("-v", "$name:$inside")) else addAll(listOf("--mount", q(JellyfinInstall.mount(config, inside, false))))
        if (s != Service.Seerr && s != Service.Prowlarr && s != Service.FlareSolverr) {
            if (desktop != null) for ((pc, there) in desktop.shares) addAll(listOf("-v", "$pc:$there"))
            else for (f in folders.distinct()) addAll(listOf("--mount", q(JellyfinInstall.mount(f, f, false))))
        }
        add(image)
    }

    /**
     * The VPN's container: its own network, which qBittorrent then shares, with qBittorrent's page ([qbitPort]) on the
     * home network too (so an admin's phone can pause and resume downloads) and the VPN's control page ([controlPort],
     * locked with [key]) reachable from this PC only. [homeNetworks] stay reachable for qBittorrent (the home network
     * isn't sent through the VPN).
     */
    fun vpnRun(vpn: VpnSettings, qbitPort: Int, controlPort: Int, key: String, homeNetworks: List<String>, timeZone: String,
               prefix: String = NAME_PREFIX, label: String = LABEL, image: String = images.getValue(Service.Vpn),
               /** Docker Desktop's way: on Sykino's network, where it answers for qBittorrent by qBittorrent's name. */
               desktop: Boolean = false): List<String> = buildList {
        val q: (String) -> String = if (desktop) { w -> w } else JellyfinInstall::quote
        addAll(listOf("docker", "run", "-d", "--name", container(Service.Vpn, prefix), "--label", "$label=yes", "--restart", "unless-stopped"))
        if (desktop) addAll(listOf("--network", DesktopDocker.NETWORK, "--network-alias", container(Service.QBittorrent, prefix)))
        addAll(listOf("--cap-add", "NET_ADMIN", "--device", "/dev/net/tun"))
        addAll(listOf("-p", "$qbitPort:$qbitPort", "-p", "127.0.0.1:$controlPort:8000"))
        val env = vpn.env() + listOf("FIREWALL_INPUT_PORTS" to "$qbitPort", "HTTP_CONTROL_SERVER_ADDRESS" to ":8000",
            "HTTP_CONTROL_SERVER_AUTH_DEFAULT_ROLE" to """{"auth":"apikey","apikey":"$key"}""", "TZ" to timeZone) +
            (if (homeNetworks.isEmpty()) emptyList() else listOf("FIREWALL_OUTBOUND_SUBNETS" to homeNetworks.joinToString(",")))
        for ((k, v) in env) addAll(listOf("-e", q("$k=$v")))
        add(image)
    }

    /**
     * Downarr's container: on the PC's network (it reaches Radarr and Sonarr at [radarr]/[sonarr]), as the person,
     * its database and log in [config], told where JDownloader's files show up on the PC ([direct]).
     */
    fun downarrRun(d: DownarrSettings, config: String, port: Int, key: String, radarr: ServiceLink?, sonarr: ServiceLink?, direct: String,
                   uid: Int, gid: Int, timeZone: String, prefix: String = NAME_PREFIX, label: String = LABEL,
                   image: String = images.getValue(Service.Downarr),
                   /** Docker Desktop's way: Sykino's network, its port published, its settings and log in its volume. */
                   desktop: Boolean = false): List<String> = buildList {
        val q: (String) -> String = if (desktop) { w -> w } else JellyfinInstall::quote
        val name = container(Service.Downarr, prefix)
        addAll(listOf("docker", "run", "-d", "--name", name, "--label", "$label=yes", "--restart", "unless-stopped",
            "--network", if (desktop) DesktopDocker.NETWORK else "host"))
        // (Docker Desktop's volume takes the image's own owner, which is who the image runs as)
        if (!desktop) addAll(listOf("--user", "$uid:$gid") + JellyfinInstall.NO_LABELS)
        if (desktop) addAll(listOf("-p", "$port:$port", "-v", "$name:/app/config"))
        else addAll(listOf("--mount", q(JellyfinInstall.mount(config, "/app/config", false)), "--mount", q(JellyfinInstall.mount("$config/logs", "/app/logs", false))))
        val env = listOf("TZ" to timeZone, "HOME" to "/app/config", "WEB_PORT" to "$port", "API_KEY" to key,
            "DB_PATH" to "/app/config/downarr.db", "LOG_FILE" to if (desktop) "/app/config/downarr.log" else "/app/logs/downarr.log",
            "RADARR_URL" to (radarr?.url ?: ""), "RADARR_API_KEY" to (radarr?.key ?: ""),
            "SONARR_URL" to (sonarr?.url ?: ""), "SONARR_API_KEY" to (sonarr?.key ?: ""),
            "DEBRID_PROVIDER" to d.debrid, (if (d.debrid == "realdebrid") "REAL_DEBRID_API_KEY" else "ALLDEBRID_API_KEY") to d.debridKey,
            "MYJD_EMAIL" to d.myjdEmail, "MYJD_PASSWORD" to d.myjdPassword, "MYJD_DEVICE_NAME" to DownarrSettings.DEVICE,
            "OUTPUT_MOVIES" to "/output/films", "OUTPUT_SERIES" to "/output/shows", "PATH_MAPPING_FROM" to "/output", "PATH_MAPPING_TO" to direct)
        for ((k, v) in env) addAll(listOf("-e", q("$k=$v")))
        add(image)
    }

    /** JDownloader, signed in to the person's MyJDownloader, saving into [direct] (seen as /output inside). No ports open. */
    fun jdownloaderRun(d: DownarrSettings, config: String, direct: String, uid: Int, gid: Int, timeZone: String, prefix: String = NAME_PREFIX,
                       label: String = LABEL, image: String = images.getValue(Service.JDownloader),
                       /** Docker Desktop's way: Sykino's network, its settings in its volume ([direct] is the folder on the PC). */
                       desktop: Boolean = false): List<String> = buildList {
        val q: (String) -> String = if (desktop) { w -> w } else JellyfinInstall::quote
        val name = container(Service.JDownloader, prefix)
        addAll(listOf("docker", "run", "-d", "--name", name, "--label", "$label=yes", "--restart", "unless-stopped"))
        if (desktop) addAll(listOf("--network", DesktopDocker.NETWORK, "-v", "$name:/config", "-v", "$direct:/output"))
        else addAll(JellyfinInstall.NO_LABELS + listOf("--mount", q(JellyfinInstall.mount(config, "/config", false)), "--mount", q(JellyfinInstall.mount(direct, "/output", false))))
        for ((k, v) in listOf("USER_ID" to "$uid", "GROUP_ID" to "$gid", "TZ" to timeZone, "MYJDOWNLOADER_EMAIL" to d.myjdEmail,
                "MYJDOWNLOADER_PASSWORD" to d.myjdPassword, "MYJDOWNLOADER_DEVICE_NAME" to DownarrSettings.DEVICE)) addAll(listOf("-e", q("$k=$v")))
        add(image)
    }

    /**
     * Swaps [s]'s container for [run] (a new version): the old one is renamed aside and stopped, the new one started.
     * [rollBack] puts the old one back; [tidy] removes it once the new one answers.
     */
    fun swap(s: Service, run: List<String>, prefix: String = NAME_PREFIX): String = buildString {
        val name = container(s, prefix)
        appendLine("docker rename $name $name-old")
        appendLine("docker stop $name-old >/dev/null || true")
        // one that won't start doesn't stop the others' update: it's told apart by this line and gets its old one back
        appendLine("${run.joinToString(" ")} || echo '$NOT_STARTED${s.name}'")
    }
    /** In a script's output: this service's new container couldn't be started. */
    const val NOT_STARTED = "Could not start the new "

    /**
     * The whole update as POSIX sh: what an update cut short left behind put right first, then every download (one that
     * fails changes nothing), and only then the swaps.
     */
    fun updateScript(runs: Map<Service, List<String>>, prefix: String = NAME_PREFIX): String = buildString {
        appendLine("set -e")
        runs.keys.forEach { append(mend(it, prefix)) }
        appendLine(JellyfinInstall.PULL)
        append(JellyfinInstall.pulls(runs.values.map { it.last() }))
        for ((s, run) in runs) append(swap(s, run, prefix))
    }

    /**
     * An update that was cut short (the PC switched off, Sykino closed) left the old container aside, stopped, and no
     * new one, or one nobody checked: the old one, which worked, has its name again and runs. (Stopped first: Docker may
     * still be at the stop the update asked for, and would end what's started here.)
     */
    fun mend(s: Service, prefix: String = NAME_PREFIX): String = container(s, prefix).let { n ->
        "if docker inspect $n-old >/dev/null 2>&1; then docker rm -f $n >/dev/null 2>&1 || true; docker stop $n-old >/dev/null 2>&1 || true; docker rename $n-old $n; docker start $n >/dev/null 2>&1 || true; fi\n"
    }
    fun rollBack(s: Service, prefix: String = NAME_PREFIX) = container(s, prefix).let { "docker rm -f $it >/dev/null 2>&1 || true\ndocker rename $it-old $it\ndocker start $it >/dev/null\n" }
    fun tidy(s: Service, prefix: String = NAME_PREFIX) = "docker rm -f ${container(s, prefix)}-old >/dev/null 2>&1 || true\n"

    /**
     * Downloads every image, then starts each container, as POSIX sh: a container of the same name is only replaced
     * when Sykino made it (its label), anything else stops the script with a message instead.
     */
    fun script(runs: Map<Service, List<String>>, prefix: String = NAME_PREFIX, label: String = LABEL): String = buildString {
        appendLine("set -e")
        appendLine("echo '${JellyfinInstall.MARK}Automation'")
        // the image is the run's last word
        appendLine(JellyfinInstall.PULL)
        append(JellyfinInstall.pulls(runs.values.map { it.last() }))
        appendLine("echo '${JellyfinInstall.MARK}Connect'")
        appendLine("ours() { [ \"\$(docker inspect -f '{{index .Config.Labels \"$label\"}}' \"\$1\" 2>/dev/null)\" = yes ]; }")
        for ((s, words) in runs) {
            val name = container(s, prefix)
            appendLine("if docker inspect $name >/dev/null 2>&1; then")
            appendLine("  if ours $name; then docker rm -f $name >/dev/null; else echo ${JellyfinInstall.quote("Another container is already called $name.")}; exit 3; fi")
            appendLine("fi")
            appendLine(words.joinToString(" "))
        }
    }

    /** The firewall entry for Seerr (and the services' own pages for the owner's phone), from the home network only. */
    fun firewallCommands(fw: JellyfinInstall.Firewall, ports: List<Int>, networks: List<String>, tailscale: Boolean, sudo: Boolean = false): List<String> {
        val s = if (sudo) "sudo " else ""
        val from = networks + if (tailscale) listOf(JellyfinInstall.TAILSCALE) else emptyList()
        val list = ports.distinct().sorted()
        return when (fw) {
            JellyfinInstall.Firewall.Ufw -> listOf(
                "printf '[$UFW_APP]\\ntitle=Sykino automation\\ndescription=Requests and downloads, set up by Sykino\\nports=${list.joinToString("|") { "$it/tcp" }}\\n' | ${s}tee /etc/ufw/applications.d/sykino-automation >/dev/null",
            ) + from.map { "${s}ufw allow from $it to any app $UFW_APP comment Sykino" }
            JellyfinInstall.Firewall.Firewalld -> listOf(
                "printf '<?xml version=\"1.0\" encoding=\"utf-8\"?>\\n<service><short>Sykino automation</short><description>Requests and downloads, set up by Sykino</description>" +
                    list.joinToString("") { "<port protocol=\"tcp\" port=\"$it\"/>" } + "</service>\\n' | ${s}tee /etc/firewalld/services/$FIREWALLD_SERVICE.xml >/dev/null",
                "${s}firewall-cmd --reload",
            ) + from.map { "${s}firewall-cmd --permanent --add-rich-rule='rule family=\"ipv4\" source address=\"$it\" service name=\"$FIREWALLD_SERVICE\" accept'" } +
                "${s}firewall-cmd --reload"
        }
    }

    const val UFW_APP = "Sykino-Automation"
    const val FIREWALLD_SERVICE = "sykino-automation"
}
