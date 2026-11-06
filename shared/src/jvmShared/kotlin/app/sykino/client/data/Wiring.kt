// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.data

import org.json.JSONArray
import org.json.JSONObject

/**
 * Connects the automation services to each other and to Jellyfin, all through their own APIs, so nobody has
 * to open a web page. Every step reads first and only adds what's missing, so running it again (after a cut,
 * an update, or a service that was down) never doubles anything up.
 *
 * [keys]: how Sykino reaches each service. [inside]: how the services reach each other (on Sykino's Docker
 * network that's "http://radarr:7878", not Sykino's "http://127.0.0.1:7878"). [jellyfin]: Jellyfin as the
 * services reach it, with an API key Sykino made for them. [films]/[shows]: the folders new ones go into, as
 * Radarr and Sonarr see them, and [pc] the same folders on the PC when that's another path (Docker Desktop: Jellyfin
 * is told where a new film is on the PC, not in Radarr's container). [owner]/[ownerPassword]: the Jellyfin owner,
 * who becomes Seerr's admin.
 */
class Wiring(
    private val keys: AutomationKeys,
    private val inside: Map<Service, String>,
    private val jellyfin: Pair<String, String>,
    private val films: String,
    private val shows: String,
    private val owner: String,
    private val ownerPassword: String,
    private val language: String = java.util.Locale.getDefault().language.ifBlank { "en" },
    private val say: (String) -> Unit = {},
    private val pc: AutoFolders? = null,
) {
    private var keepExisting = false
    /** Set by [link]: the services weren't set up by Sykino, so where they see each other is found by trying. */
    private var serverHost: String? = null
    private var probing = false
    private fun link(s: Service) = keys[s]
    private fun insideUrl(s: Service) = inside[s] ?: link(s)?.url ?: error("No address for ${s.label}")
    private fun host(url: String) = java.net.URI(url).host
    private fun port(url: String, s: Service) = java.net.URI(url).port.takeIf { it > 0 } ?: s.port
    private fun jellyfinPort() = java.net.URI(jellyfin.first).port.takeIf { it > 0 } ?: 8096

    /** Everything, in order; returns the problems in words (empty = all connected). Later steps still run after one fails. */
    suspend fun all(): List<String> {
        val problems = mutableListOf<String>()
        suspend fun step(what: String, block: suspend () -> Unit) {
            say(what)
            try { block() } catch (e: Exception) { problems += "$what: ${e.message ?: e::class.simpleName}" }
        }
        keys.downloader?.takeIf { it.service == Service.QBittorrent }?.let { q -> step("Setting up qBittorrent") { qbittorrent(q) } }
        // the apps' own pages: the same name and password as qBittorrent's, so there's one to remember
        keys.downloader?.takeIf { it.service == Service.QBittorrent && it.password.isNotBlank() }?.let { q -> step("One sign-in for the apps") { oneSignIn(q.user, q.password) } }
        link(Service.Radarr)?.let { r -> step("Connecting Radarr") { arr(ArrClient(r), films, "films") } }
        link(Service.Sonarr)?.let { s -> step("Connecting Sonarr") { arr(ArrClient(s), shows, "shows") } }
        link(Service.Prowlarr)?.let { p -> step("Connecting Prowlarr") { prowlarr(ArrClient(p, ArrClient.patientHttp)) } }
        link(Service.Bazarr)?.let { b -> step("Connecting Bazarr") { bazarr(b) } }
        // Seerr's first sign-in needs the owner's password; later rounds (an extra added) leave Seerr as it is
        if (ownerPassword.isNotEmpty()) link(Service.Seerr)?.let { s -> step("Connecting Seerr") { seerr(s) } }
        // their health pages are checked on a timer; now, so they don't show what was missing a minute ago
        for (s in listOf(Service.Radarr, Service.Sonarr, Service.Prowlarr)) link(s)?.let { l ->
            runCatching { ArrClient(l).let { a -> a.ok("POST", "${a.api}/command", JSONObject().put("name", "CheckHealth")) } }
        }
        return problems
    }

    /**
     * For services that were already there and only got connected to Sykino: Radarr and Sonarr get the download
     * program and rename what comes in ([ArrClient.keepRenaming]), and Prowlarr gets Radarr and Sonarr, so sources added
     * in Prowlarr reach both. Folders, name patterns and quality are left as the person set them. Returns the problems in words (empty = all connected).
     */
    suspend fun link(serverHost: String? = null): List<String> {
        // addresses typed into Sykino (127.0.0.1, the PC's name) aren't how the services see each other (Docker names):
        // what's already set up between them is left alone, and what's new is tried at each likely address ([routes])
        keepExisting = true
        probing = true
        this.serverHost = serverHost
        val problems = mutableListOf<String>()
        suspend fun step(what: String, block: suspend () -> Unit) {
            say(what)
            try { block() } catch (e: Exception) { problems += "$what: ${e.message ?: e::class.simpleName}" }
        }
        link(Service.Radarr)?.let { r -> step("Connecting Radarr") { downloadClients(ArrClient(r), "films"); ArrClient(r).keepDeletedGone(); ArrClient(r).keepRenaming() } }
        link(Service.Sonarr)?.let { s -> step("Connecting Sonarr") { downloadClients(ArrClient(s), "shows"); ArrClient(s).keepDeletedGone(); ArrClient(s).keepRenaming() } }
        link(Service.Prowlarr)?.let { p -> step("Connecting Prowlarr") { prowlarr(ArrClient(p, ArrClient.patientHttp)); runCatching { ArrClient(p).restFailingSources() } } }
        for (s in listOf(Service.Radarr, Service.Sonarr, Service.Prowlarr)) link(s)?.let { l ->
            runCatching { ArrClient(l).let { a -> a.ok("POST", "${a.api}/command", JSONObject().put("name", "CheckHealth")) } }
        }
        return problems
    }

    // --- qBittorrent ------------------------------------------------------------------------------

    /** Seeds until a ratio of 1 or 7 days, then stops (Radarr/Sonarr then tidy it away); downloads under /data/downloads. */
    suspend fun qbittorrent(link: ServiceLink) {
        val q = QBittorrent(link)
        q.version()
        val prefs = JSONObject()
            .put("max_ratio_enabled", true).put("max_ratio", 1.0)
            .put("max_seeding_time_enabled", true).put("max_seeding_time", 7 * 24 * 60)
            // 0: stop the torrent (Radarr and Sonarr remove it once it's imported and stopped)
            .put("max_ratio_act", 0)
        q.setPreferences(prefs)
    }

    // --- the apps' own pages ---------------------------------------------------------------------------

    /**
     * Radarr, Sonarr, Prowlarr and Bazarr ask for [user] and [password] on their pages, like qBittorrent's, at home too
     * (Radarr 6 only lets the home in without one given a list of the exact names it's reached by, which a wrong guess
     * would lock out); Sykino and the apps reach each other by their keys, so nothing else changes. An app that already
     * has a sign-in keeps it: one changed by its owner is never written over. Seerr signs in with Jellyfin's names.
     */
    private suspend fun oneSignIn(user: String, password: String) {
        for (s in listOf(Service.Radarr, Service.Sonarr, Service.Prowlarr)) link(s)?.let { l ->
            val a = ArrClient(l)
            val host = a.obj("${a.api}/config/host")
            if (host.optString("username").isNotBlank()) return@let
            host.put("authenticationMethod", "forms").put("authenticationRequired", "enabled")
                .put("username", user).put("password", password).put("passwordConfirmation", password)
            a.ok("PUT", "${a.api}/config/host/${host.optInt("id")}", host)
        }
        link(Service.Bazarr)?.let { b ->
            val http = BazarrHttp(b)
            val auth = JSONObject(http.ok("GET", "/api/system/settings")).optJSONObject("auth")
            if (auth != null && auth.optString("type").let { it.isNotBlank() && it != "None" && it != "null" }) return@let
            // (Bazarr keeps only a hash of what it's sent)
            http.ok("POST", "/api/system/settings", form = mapOf("settings-auth-type" to "form", "settings-auth-username" to user, "settings-auth-password" to password))
        }
        // SABnzbd's page shows its API key, so it gets the same sign-in
        keys.usenet?.let { Sabnzbd(it).signIn(user, password) }
    }

    // --- Radarr / Sonarr --------------------------------------------------------------------------

    /** The download program (and SABnzbd, when there is one) as a download client of [a]; what's already there is kept. */
    private suspend fun downloadClients(a: ArrClient, category: String) {
        val v = a.api
        keys.downloader?.let { d ->
            val ways = routes(d.service).map { url -> mapOf(
                "host" to host(url), "port" to port(url, d.service), "useSsl" to false,
                "username" to d.user, "password" to d.password,
                (if (a.service == Service.Radarr) "movieCategory" else "tvCategory") to category,
            ) }
            addOnce(a, "downloadclient", d.service.implementation(), d.service.label, ways.first(), ways.drop(1),
                extra = { it.put("enable", true).put("removeCompletedDownloads", true).put("removeFailedDownloads", true) })
        }
        keys.usenet?.let { u -> addOnce(a, "downloadclient", "Sabnzbd", "SABnzbd", mapOf(
            "host" to host(insideUrl(Service.Sabnzbd)), "port" to port(insideUrl(Service.Sabnzbd), Service.Sabnzbd),
            "apiKey" to u.key, (if (a.service == Service.Radarr) "movieCategory" else "tvCategory") to category,
        ), extra = { it.put("enable", true) }) }
    }

    private suspend fun arr(a: ArrClient, folder: String, category: String) {
        val v = a.api
        // where the films go
        if (a.rootFolders().none { same(it.path, folder) }) a.ok("POST", "$v/rootfolder", JSONObject().put("path", folder))
        downloadClients(a, category)
        // Jellyfin hears about every new film at once
        addOnce(a, "notification", "MediaBrowser", "Jellyfin", mapOf(
            "host" to host(jellyfin.first), "port" to jellyfinPort(),
            "useSsl" to false, "apiKey" to jellyfin.second, "notify" to false, "updateLibrary" to true,
        ) + (pc?.let { p -> mapOf("mapFrom" to folder, "mapTo" to if (a.service == Service.Radarr) p.films else p.shows) } ?: emptyMap()), extra = { n ->
            for (k in listOf("onDownload", "onUpgrade", "onRename", "onMovieDelete", "onMovieFileDelete", "onSeriesDelete", "onEpisodeFileDelete", "onImportComplete"))
                if (n.has(k)) n.put(k, true)
        })
        // names Jellyfin recognises at once (the TMDB/TVDB id in the folder name)
        val naming = a.obj("$v/config/naming")
        if (a.service == Service.Radarr) {
            naming.put("renameMovies", true)
                .put("movieFolderFormat", "{Movie CleanTitle} ({Release Year}) [tmdbid-{TmdbId}]")
                .put("standardMovieFormat", "{Movie CleanTitle} ({Release Year}) [tmdbid-{TmdbId}] - {Quality Full}")
        } else {
            naming.put("renameEpisodes", true)
                .put("seriesFolderFormat", "{Series TitleYear} [tvdbid-{TvdbId}]")
                .put("seasonFolderFormat", "Season {season:00}")
        }
        a.ok("PUT", "$v/config/naming", naming)
        // instant moves (hardlinks) from downloads to the library, and room kept free on the drive
        val mm = a.obj("$v/config/mediamanagement")
        mm.put("copyUsingHardlinks", true).put("minimumFreeSpaceWhenImporting", 20 * 1024).put("deleteEmptyFolders", true)
        a.ok("PUT", "$v/config/mediamanagement", mm)
        a.keepDeletedGone()
        qualityProfile(a)
    }

    suspend fun qualityProfile(a: ArrClient): Int = Wiring.qualityProfile(a, Quality.DEFAULT)

    // --- Prowlarr ---------------------------------------------------------------------------------

    /** Radarr and Sonarr as Prowlarr's apps, fully synced: a source added once reaches both. */
    private suspend fun prowlarr(p: ArrClient) {
        for (s in listOf(Service.Radarr, Service.Sonarr)) {
            val l = link(s) ?: continue
            // Radarr reaches Prowlarr the same way Prowlarr reaches Radarr (both by Docker name, or both by an address)
            val ways = routes(s).zip(routes(Service.Prowlarr)).map { (app, back) -> mapOf("prowlarrUrl" to back, "baseUrl" to app, "apiKey" to l.key) }
            addOnce(p, "applications", s.name, s.label, ways.first(), ways.drop(1), extra = { it.put("syncLevel", "fullSync") })
        }
        // FlareSolverr: sources tagged with it (Sykino tags each it adds) get past sites' "are you a person?" checks
        if (link(Service.FlareSolverr) != null && !keys.flareOff) {
            val tag = p.flareTagMade()
            val ways = routes(Service.FlareSolverr).map { mapOf("host" to it.trimEnd('/') + "/", "requestTimeout" to 60) }
            addOnce(p, "indexerproxy", "FlareSolverr", "FlareSolverr", ways.first(), ways.drop(1), extra = { it.put("tags", JSONArray().put(tag)) })
            // sources added before it was there get the tag too
            for (ix in p.arr("${p.api}/indexer").objects()) {
                val tags = ix.optJSONArray("tags")?.let { a -> (0 until a.length()).map(a::getInt) } ?: emptyList()
                if (tag !in tags) runCatching { p.ok("PUT", "${p.api}/indexer/${ix.optInt("id")}?forceSave=true", ix.put("tags", JSONArray(tags + tag))) }
            }
        }
    }

    // --- Bazarr -----------------------------------------------------------------------------------

    /** Radarr and Sonarr linked, subtitles in this device's language and English, from sources that need no account. */
    private suspend fun bazarr(b: ServiceLink) {
        val http = BazarrHttp(b)
        val langs = listOf(language, "en").distinct()
        val profile = JSONArray().put(JSONObject().put("profileId", 1).put("name", "Sykino").put("cutoff", JSONObject.NULL)
            .put("items", JSONArray(langs.mapIndexed { i, l ->
                // every field Bazarr reads: without audio_only_include its missing-subtitles scan stops at the first film (Bazarr 1.6)
                JSONObject().put("id", i + 1).put("language", l).put("audio_exclude", "False").put("audio_only_include", "False")
                    .put("hi", "False").put("forced", "False")
            })).put("mustContain", JSONArray()).put("mustNotContain", JSONArray()).put("originalFormat", false).put("tag", JSONObject.NULL))
        val form = mutableMapOf<String, Any>(
            "languages-enabled" to langs,
            "languages-profiles" to profile.toString(),
            "settings-general-serie_default_enabled" to "true", "settings-general-serie_default_profile" to "1",
            "settings-general-movie_default_enabled" to "true", "settings-general-movie_default_profile" to "1",
            "settings-general-enabled_providers" to listOf("podnapisi", "yifysubtitles", "subf2m", "embeddedsubtitles"),
        )
        for (s in listOf(Service.Radarr, Service.Sonarr)) {
            val l = link(s) ?: continue
            val u = insideUrl(s); val k = s.name.lowercase()
            form["settings-general-use_$k"] = "true"
            form["settings-$k-ip"] = host(u)
            form["settings-$k-port"] = port(u, s).toString()
            form["settings-$k-apikey"] = l.key
            form["settings-$k-ssl"] = "false"
            form["settings-$k-base_url"] = "/"
        }
        http.ok("POST", "/api/system/settings", form = form)
    }

    private class BazarrHttp(link: ServiceLink) : ServiceHttp(link) {
        override fun headers(b: okhttp3.Request.Builder) { b.header("X-API-KEY", link.key) }
    }

    // --- Seerr ------------------------------------------------------------------------------------

    /**
     * Signs the Jellyfin owner in as Seerr's admin (the first sign-in also tells Seerr where Jellyfin is), turns
     * on the film and show libraries, adds Radarr and Sonarr as defaults, and finishes Seerr's setup. Everyone
     * else at home can then sign in with their own Jellyfin name; their requests wait for the owner's yes.
     */
    private suspend fun seerr(link: ServiceLink) {
        val s = SeerrClient(link.copy(key = ""))
        val fresh = !s.initialized()
        val body = JSONObject().put("username", owner).put("password", ownerPassword)
        if (fresh) {
            val j = jellyfin.first
            body.put("hostname", host(j)).put("port", jellyfinPort())
                .put("useSsl", false).put("urlBase", "").put("email", "$owner@sykino.local").put("serverType", 2)
        }
        var r = s.send("POST", "/api/v1/auth/jellyfin", body)
        // a try that stopped halfway already told Seerr where Jellyfin is, and it won't be told twice
        if (r.code == 500 && "already configured" in r.text) {
            for (k in listOf("hostname", "port", "useSsl", "urlBase", "email", "serverType")) body.remove(k)
            r = s.send("POST", "/api/v1/auth/jellyfin", body)
        }
        if (r.code !in 200..299) throw ServiceException(Service.Seerr, r.code, "Seerr didn't accept the owner (${r.code}: ${r.text.take(160)})")
        s.cookie = r.cookies.map { it.substringBefore(';') }.firstOrNull { it.startsWith("connect.sid=") }
        // the film and show libraries
        // (Seerr 3.5 lists only film and show libraries; a fresh Jellyfin with none answers 404)
        val libs = runCatching { JSONArray(s.ok("POST", "/api/v1/settings/jellyfin/library/sync")).objects() }.getOrDefault(emptyList())
        for (l in libs) if (!l.optBoolean("enabled")) s.ok("PUT", "/api/v1/settings/jellyfin/library/${l.optString("id")}", JSONObject().put("enabled", true))
        // Radarr and Sonarr, once each
        for ((svc, folder) in listOf(Service.Radarr to films, Service.Sonarr to shows)) {
            val l = link(svc) ?: continue
            val path = "/api/v1/settings/${svc.name.lowercase()}"
            val have = JSONArray(s.ok("GET", path)).objects().firstOrNull { !it.optBoolean("is4k") }
            val arr = ArrClient(l)
            val profileId = qualityProfile(arr)
            val u = insideUrl(svc)
            val o = JSONObject().put("name", svc.label).put("hostname", host(u)).put("port", port(u, svc)).put("apiKey", l.key)
                .put("useSsl", false).put("baseUrl", "").put("activeProfileId", profileId).put("activeProfileName", Quality.DEFAULT.profile)
                .put("activeDirectory", folder).put("is4k", false).put("isDefault", true).put("syncEnabled", true)
                .put("preventSearch", false).put("externalUrl", "").put("tags", JSONArray())
            if (svc == Service.Radarr) o.put("minimumAvailability", "released")
            else o.put("activeAnimeProfileId", profileId).put("activeAnimeDirectory", folder).put("enableSeasonFolders", true)
                .put("seriesType", "standard").put("animeSeriesType", "anime")
            // one already there is brought up to date (a new key or address), never added twice
            if (have != null) s.ok("PUT", "$path/${have.optInt("id")}", o) else s.ok("POST", path, o)
        }
        // others may ask (REQUEST); they don't get it without the owner's yes
        // (only what changes: Seerr refuses its read-only fields, like its key, being sent back)
        s.ok("POST", "/api/v1/settings/main", JSONObject().put("defaultPermissions", 32).put("newPlexLogin", true).put("localLogin", false))
        if (fresh) s.ok("POST", "/api/v1/settings/initialize")
    }

    // --- shared -----------------------------------------------------------------------------------

    /**
     * Makes sure there's a [kind] ("downloadclient", "notification", "applications") of [implementation] with
     * [values] by field name: added from the service's own schema when there's none, put right when one is
     * there with an old address or key (a password stays as it is: services never send passwords back).
     */
    /**
     * The addresses [s] may be seen at by the other services, the likeliest first: as Sykino set it up ([inside]),
     * or, for services that were already there ([probing]), its Docker name, the address Sykino has, the server's
     * address, then Docker's ways to the computer itself. Always as many as there are for any other service, in
     * the same order, so a pair can be matched up.
     */
    private fun routes(s: Service): List<String> {
        val saved = insideUrl(s)
        if (!probing) return listOf(saved)
        val u = java.net.URI(saved)
        val scheme = u.scheme ?: "http"; val port = port(saved, s)
        val loopback = u.host in setOf("127.0.0.1", "localhost", "::1")
        val name = s.name.lowercase()
        // inside Docker it usually listens on its usual port, whatever it's published on
        return listOf("$scheme://$name:${s.port}", "$scheme://$name:$port") +
            listOf(if (loopback) null else u.host, serverHost, "host.docker.internal", "172.17.0.1", if (loopback) u.host else null)
                .map { h -> h?.let { "$scheme://$it:$port" } ?: saved }
    }

    private suspend fun addOnce(a: ArrClient, kind: String, implementation: String, name: String, values: Map<String, Any?>,
                                others: List<Map<String, Any?>> = emptyList(), extra: (JSONObject) -> Unit = {}) {
        val v = a.api
        a.arr("$v/$kind").objects().firstOrNull { it.optString("implementation").equals(implementation, true) }?.let { have ->
            if (keepExisting) return
            var changed = false
            for (f in have.optJSONArray("fields").objects()) {
                val want = values[f.optString("name")] ?: continue
                if (f.optString("privacy") == "password") continue
                if (f.opt("value")?.toString() != want.toString()) { f.put("value", want); changed = true }
            }
            if (changed) a.ok("PUT", "$v/$kind/${have.optInt("id")}?forceSave=true", have)
            return
        }
        val schema = a.arr("$v/$kind/schema").objects().firstOrNull { it.optString("implementation").equals(implementation, true) }
            ?: throw ServiceException(a.service, 404, "${a.service.label} has no $implementation")
        fun filled(with: Map<String, Any?>) = JSONObject(schema.toString()).also { o ->
            o.put("name", name)
            for (f in o.optJSONArray("fields").objects()) with[f.optString("name")]?.let { f.put("value", it) }
            extra(o)
        }
        // each way tried with the service's own test; the first that works is kept, else the first one, said as a problem
        val tries = (listOf(values) + others).distinct()
        val works = if (tries.size == 1) tries.first() else tries.firstOrNull { w -> a.send("POST", "$v/$kind/test", filled(w)).code in 200..299 }
        a.ok("POST", "$v/$kind?forceSave=true", filled(works ?: values))
        if (works == null) throw ServiceException(a.service, 0, "${a.service.label} couldn't reach $name at any of its addresses; check it in ${a.service.label}")
    }

    private fun same(a: String, b: String) = a.trimEnd('/') == b.trimEnd('/')

    private fun Service.implementation() = when (this) {
        Service.QBittorrent -> "QBittorrent"; Service.Transmission -> "Transmission"; Service.Deluge -> "Deluge"
        Service.UTorrent -> "UTorrent"; Service.Sabnzbd -> "Sabnzbd"; else -> error("not a download program")
    }

    companion object {
        /** The profile a fresh setup downloads with. */
        val PROFILE = Quality.DEFAULT.profile

        /**
         * [q]'s profile in Radarr or Sonarr, made the first time: its resolutions wanted, the next one down taken when
         * that's all there is, never remuxes or raw discs; HEVC preferred when [q] asks for it (a smaller file at the
         * same picture). Sizes capped through the 720p/1080p quality sizes (about 15 GB a film, 3 GB an episode).
         * Returns its id.
         */
        suspend fun qualityProfile(a: ArrClient, q: Quality): Int {
            val v = a.api
            a.arr("$v/qualityprofile").objects().firstOrNull { it.optString("name") == q.profile }?.let { return it.optInt("id") }
            val p = a.obj("$v/qualityprofile/schema")
            fun allowed(x: JSONObject): Boolean {
                val res = x.optInt("resolution"); val src = x.optString("source").lowercase(); val name = x.optString("name").lowercase()
                return res in q.resolutions && "remux" !in name && "raw" !in src && "remux" !in src
            }
            var cutoff: Int? = null
            for (item in p.optJSONArray("items").objects()) {
                val inner = item.optJSONArray("items").objects()
                val qs = if (inner.isEmpty()) listOfNotNull(item.optJSONObject("quality")) else inner.mapNotNull { it.optJSONObject("quality") }
                val ok = qs.isNotEmpty() && qs.all(::allowed)
                item.put("allowed", ok)
                inner.forEach { it.put("allowed", ok) }
                if (ok && qs.any { it.optInt("resolution") == q.resolutions.max() } && cutoff == null) cutoff = if (inner.isEmpty()) qs.first().optInt("id") else item.optInt("id")
            }
            p.put("name", q.profile).put("upgradeAllowed", true).put("cutoff", cutoff ?: 0)
            // HEVC first: a release with it in its name scores higher, others are still taken when there's nothing better
            if (q.hevc) runCatching { hevcFormat(a) }.getOrNull()?.let { cf ->
                val items = p.optJSONArray("formatItems") ?: JSONArray().also { p.put("formatItems", it) }
                val have = items.objects().firstOrNull { it.optInt("format") == cf }
                if (have != null) have.put("score", 100) else items.put(JSONObject().put("format", cf).put("name", HEVC).put("score", 100))
                p.put("minFormatScore", 0).put("cutoffFormatScore", 100)
            }
            val id = JSONObject(a.ok("POST", "$v/qualityprofile", p)).optInt("id")
            // size caps, MB a minute: films ~15 GB for two hours, episodes ~3 GB for 45 minutes
            val cap = if (a.service == Service.Radarr) 125.0 else 65.0
            val defs = a.arr("$v/qualitydefinition")
            for (d in defs.objects()) if (d.optJSONObject("quality")?.optInt("resolution") in setOf(720, 1080)) {
                d.put("maxSize", cap); d.put("preferredSize", cap * 0.6)
            }
            a.ok("PUT", "$v/qualitydefinition/update", defs)
            return id
        }

        private const val HEVC = "Sykino HEVC"

        /** The "Sykino HEVC" custom format (x265, H.265 or HEVC in the release's name), made once; its id. */
        private suspend fun hevcFormat(a: ArrClient): Int {
            val v = a.api
            a.arr("$v/customformat").objects().firstOrNull { it.optString("name") == HEVC }?.let { return it.optInt("id") }
            val spec = JSONObject().put("name", "x265 / HEVC").put("implementation", "ReleaseTitleSpecification")
                .put("negate", false).put("required", true)
                .put("fields", JSONArray().put(JSONObject().put("name", "value").put("value", "\\b(x265|h\\.?265|hevc)\\b")))
            val cf = JSONObject().put("name", HEVC).put("includeCustomFormatWhenRenaming", false).put("specifications", JSONArray().put(spec))
            return JSONObject(a.ok("POST", "$v/customformat", cf)).optInt("id")
        }
    }
}

/**
 * How films and episodes are downloaded, as the owner picks it on the Requests tab: each is a Radarr/Sonarr
 * profile Sykino makes ([profile]), and Seerr's default for new requests. [size] is roughly what a two-hour film takes.
 */
enum class Quality(val profile: String, val label: String, val size: String, val resolutions: Set<Int>, val hevc: Boolean) {
    Hevc1080("Sykino 1080p HEVC", "1080p HEVC", "about 2 to 5 GB a film. Sharp on any TV", setOf(720, 1080), true),
    Full1080("Sykino 1080p", "1080p", "about 5 to 15 GB a film", setOf(720, 1080), false),
    Small720("Sykino 720p", "720p", "about 1 to 4 GB a film. Smallest, fine on phones", setOf(720), false),
    Uhd4k("Sykino 4K", "4K", "about 20 to 60 GB a film. Needs far more disk space and a 4K TV", setOf(1080, 2160), false);

    companion object {
        val DEFAULT = Hevc1080
        fun ofProfile(name: String?) = entries.firstOrNull { it.profile == name }
    }
}
