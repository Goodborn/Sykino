// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.data

import app.sykino.sys.sysProp
import app.sykino.sys.urlEncode
import app.sykino.sys.webAddress
import app.sykino.json.JSONArray
import app.sykino.json.JSONObject
import app.sykino.sys.dedicatedFolder
import app.sykino.sys.pathJoin
import app.sykino.sys.pathParent

/**
 * Automation from nothing to working, on the PC that runs Jellyfin, signed in as its owner: the services installed
 * ([installer]), Jellyfin given the new folders ([server]) and libraries for them, the services connected to each
 * other and to Jellyfin, and the keys kept for the owner's other devices. Safe to run again after it stopped
 * halfway: every part looks before it adds.
 */
class AutomationSetup(private val api: Jellyfin, private val installer: AutomationInstaller, private val server: ServerInstaller?,
                      /** Told when it starts and when it all works, so one that stopped halfway is found again. */
                      private val unfinished: AutomationUnfinished? = null) {

    /**
     * Where new ones go: into the films and shows folders Jellyfin already has (the first of each), with downloads
     * beside the films so they're on the same drive; folders next to the films for whatever's missing. When the
     * films are right in the home folder (~/Videos), downloads go in a hidden folder inside the films instead
     * (Jellyfin leaves it alone), so the download apps never need the whole home folder to move films instantly.
     */
    suspend fun folders(home: String = sysProp("user.home").orEmpty()): AutoFolders {
        val libs = runCatching { api.getArr("/Library/VirtualFolders").objects() }.getOrDefault(emptyList())
        fun first(kind: String) = libs.filter { it.optString("CollectionType") == kind }
            .flatMap { it.optJSONArray("Locations").strings() }.firstOrNull()
        val films = first("movies") ?: pathJoin(home, "Videos/Films")
        val beside = pathParent(films) ?: home
        val wide = !dedicated(beside, home)
        val shows = first("tvshows") ?: pathJoin(beside, "Shows")
        return AutoFolders(films, shows, if (wide) pathJoin(films, HIDDEN_DOWNLOADS) else pathJoin(beside, DOWNLOADS))
    }

    /**
     * Everything, [owner] and [password] being the Jellyfin owner's (Seerr's first sign-in needs them once), into
     * [where] (tests) or the [folders] beside the films.
     * Null when it all worked; otherwise what's wrong, in words.
     */
    suspend fun run(owner: String, password: String, openFirewall: Boolean, progress: SetupProgress, where: AutoFolders? = null,
                    /** Bazarr's subtitle languages, first one first ([SubtitleLanguages]). */
                    subtitles: List<String>? = null,
                    /** qBittorrent keeps downloads out of Jellyfin until they're whole ([QBittorrent.hideUnfinished]); null leaves it. */
                    hideUnfinished: Boolean? = null): String? {
        unfinished?.begin(api.session.serverId, hideUnfinished, subtitles)
        installer.comesBack(true)
        try { return setUp(owner, password, openFirewall, progress, where ?: folders(), subtitles, hideUnfinished) }
        finally { kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { installer.comesBack(false) } }
    }

    private suspend fun setUp(owner: String, password: String, openFirewall: Boolean, progress: SetupProgress, folders: AutoFolders,
                              subtitles: List<String>?, hideUnfinished: Boolean?): String? {
        val (keys, problem) = installer.install(folders, openFirewall, progress)
        if (keys == null) return problem ?: "The automation apps couldn't be installed."
        progress.step(SetupStep.Connect)
        progress.log("Giving Jellyfin the new folders…")
        // the downloads too: a finished film is a hard link to its download, with that folder's rights, so Jellyfin
        // (Windows' Network Service) couldn't read one that came in, play it or tell Seerr it's here
        server?.share(listOf(folders.films, folders.shows, folders.downloads))?.let { progress.log(it) }
        runCatching { libraries(folders) }.onFailure { progress.log("Libraries: ${it.message}") }
        val jellyfinKey = runCatching { serviceKey() }.getOrElse { return "Jellyfin didn't make a key for the automation apps." }
        val problems = wiring(keys, folders, jellyfinKey, owner, password, progress, subtitles).all()
        problems.forEach(progress::log)
        if (hideUnfinished != null) keys.downloader?.takeIf { it.service == Service.QBittorrent }?.let { q ->
            runCatching { QBittorrent(q).hideUnfinished(hideUnfinished) }.onFailure { progress.log("qBittorrent: ${it.message}") }
        }
        runCatching { api.saveAutomationKeys(keys) }.onFailure { return "Installed, but the keys couldn't be saved on the server." }
        runCatching { kidsOff() }
        problems.firstOrNull()?.let { return "Installed, but not everything connected. $it" }
        unfinished?.done()
        return null
    }

    /**
     * Usenet downloads next to the others: SABnzbd installed with [provider], then Radarr and Sonarr told about it.
     * Null when it worked, else what's wrong.
     */
    suspend fun addUsenet(provider: UsenetProvider, progress: SetupProgress): String? {
        val keys = api.automationKeys() ?: return "Automation isn't set up."
        val where = installer.folders() ?: folders()
        val (link, problem) = installer.addUsenet(provider, where, progress)
        if (link == null) return problem ?: "SABnzbd couldn't be installed."
        val all = keys.with(link)
        val problems = wiring(all, where, runCatching { serviceKey() }.getOrDefault(""), api.session.userName, "", progress).all()
        api.saveAutomationKeys(all)
        return problems.firstOrNull()
    }

    /**
     * FlareSolverr for a setup made before Sykino brought it: installed, then connected to Prowlarr, with every source
     * tagged for it. Null when it worked (or it was there already), else what's wrong.
     */
    suspend fun addFlareSolverr(progress: SetupProgress): String? {
        val keys = api.automationKeys() ?: return "Automation isn't set up."
        if (keys[Service.FlareSolverr] != null || !installer.installed()) return null
        val (link, problem) = installer.addFlareSolverr(progress)
        if (link == null) return problem ?: "FlareSolverr couldn't be installed."
        val all = keys.with(link)
        val where = installer.folders() ?: folders()
        val problems = wiring(all, where, runCatching { serviceKey() }.getOrDefault(""), api.session.userName, "", progress).all()
        api.saveAutomationKeys(all)
        problems.forEach(progress::log)
        // only what concerns FlareSolverr itself (the others' own troubles show on the Health tab)
        return problems.firstOrNull { "Prowlarr" in it || "FlareSolverr" in it }
    }

    /** qBittorrent behind [vpn] (null: on the PC's own connection again). Null when it worked, else what's wrong. */
    suspend fun setVpn(vpn: VpnSettings?, progress: SetupProgress): String? {
        val keys = api.automationKeys() ?: return "Automation isn't set up."
        val (link, problem) = installer.setVpn(vpn, installer.folders() ?: folders(), progress)
        // a VPN that didn't connect is still on (its kill switch holds downloads): kept, so every device shows it
        if (problem != null && link == null) return problem
        api.saveAutomationKeys(if (link != null) keys.with(link) else keys.without(Service.Vpn))
        return problem
    }

    /** Direct downloads on with [d] (Downarr + JDownloader), or off with null. Null when it worked, else what's wrong. */
    suspend fun setDownarr(d: DownarrSettings?, progress: SetupProgress): String? {
        val keys = api.automationKeys() ?: return "Automation isn't set up."
        val (link, problem) = installer.setDownarr(d, installer.folders() ?: folders(), progress)
        if (problem != null) return problem
        api.saveAutomationKeys(if (link != null) keys.with(link) else keys.without(Service.Downarr))
        return null
    }

    /**
     * The services connected as they reach each other and Jellyfin (on Linux the PC's own network, so as Sykino does
     * here; on Windows by their containers' names), with [folders] as they see them.
     */
    private fun wiring(keys: AutomationKeys, folders: AutoFolders, jellyfinKey: String, owner: String, password: String, progress: SetupProgress,
                       subtitles: List<String>? = null): Wiring {
        val port = runCatching { webAddress(api.session.serverUrl).port }.getOrNull()?.takeIf { it > 0 } ?: 8096
        val seen = installer.seen(folders)
        return Wiring(keys, installer.inside(keys), installer.jellyfinInside(port) to jellyfinKey, seen.films, seen.shows, owner, password,
            subtitles = subtitles, say = progress::log, pc = folders.takeIf { it != seen })
    }

    /** A library for each new folder Jellyfin doesn't have yet. */
    private suspend fun libraries(f: AutoFolders) {
        val libs = api.getArr("/Library/VirtualFolders").objects()
        val have = libs.flatMap { it.optJSONArray("Locations").strings() }.map { it.trimEnd('/') }.toSet()
        val names = libs.map { it.optString("Name") }.toSet()
        for ((path, kind, name) in listOf(Triple(f.films, "movies", "Films"), Triple(f.shows, "tvshows", "Shows"))) {
            if (path.trimEnd('/') in have) continue
            val n = generateSequence(name) { if (it == name) "$name 2" else "$name ${it.substringAfterLast(' ').toInt() + 1}" }.first { it !in names }
            api.post("/Library/VirtualFolders?name=${enc(n)}&collectionType=$kind&paths=${enc(path)}&refreshLibrary=false",
                JSONObject().put("LibraryOptions", newLibraryOptions(kind)))
        }
    }

    /** Jellyfin's key for the automation apps, made once (Jellyfin keeps it under the app's name). */
    private suspend fun serviceKey(): String {
        fun find(a: JSONArray?) = a.objects().firstOrNull { it.optString("AppName") == KEY_APP }?.optString("AccessToken")
        find(api.getObj("/Auth/Keys").optJSONArray("Items"))?.let { return it }
        api.post("/Auth/Keys?app=${enc(KEY_APP)}", JSONObject())
        return find(api.getObj("/Auth/Keys").optJSONArray("Items")) ?: error("no key")
    }

    /** Asking for films starts off for children's profiles. */
    private suspend fun kidsOff() {
        api.getArr("/Users").objects()
            .filter { u -> u.optJSONObject("Policy")?.let { it.has("MaxParentalRating") && !it.isNull("MaxParentalRating") } == true }
            .forEach { api.setFeature(it.optString("Id"), Features.REQUESTS, false) }
    }

    private fun enc(s: String) = urlEncode(s)

    companion object {
        const val DOWNLOADS = "Sykino downloads"
        /** Inside the films folder, when beside it is the home folder: hidden, with Jellyfin's .ignore in it. */
        const val HIDDEN_DOWNLOADS = ".sykino-downloads"

        /** A folder fit to hand to the download apps whole: not the home folder or above it, not a top folder like /mnt. */
        fun dedicated(f: String, home: String): Boolean = dedicatedFolder(f, home)
        const val KEY_APP = "Sykino Automation"
    }
}
