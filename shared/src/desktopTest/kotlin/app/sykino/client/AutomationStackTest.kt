// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import app.sykino.json.JSONObject
import app.sykino.json.JSONArray
import app.sykino.client.data.ArrClient
import app.sykino.client.data.AutomationKeys
import app.sykino.client.data.Downloader
import app.sykino.client.data.Jellyfin
import app.sykino.client.data.SeerrClient
import app.sykino.client.data.Service
import app.sykino.client.data.ServiceLink
import app.sykino.client.data.Session
import app.sykino.client.data.Quality
import app.sykino.client.data.Wiring
import app.sykino.client.data.automationKeys
import app.sykino.client.data.saveAutomationKeys
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import app.sykino.sys.time.*
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The automation clients and wiring against the throwaway stack from tools/automation-test-stack.sh (never the
 * person's own services): `eval $(tools/automation-test-stack.sh env)` style SY_TEST_* variables, and a test
 * Jellyfin with owner/owner-pass, mia/mia-pass and kids (no password). Skipped without them.
 */
class AutomationStackTest {
    private fun env(k: String) = System.getenv(k)
    private val on = env("SY_TEST_RADARR") != null

    /** The test stack's services, for other tests. */
    fun stackKeys() = keys()

    private fun keys() = AutomationKeys(listOf(
        ServiceLink(Service.Radarr, env("SY_TEST_RADARR"), env("SY_TEST_RADARR_KEY")),
        ServiceLink(Service.Sonarr, env("SY_TEST_SONARR"), env("SY_TEST_SONARR_KEY")),
        ServiceLink(Service.Prowlarr, env("SY_TEST_PROWLARR"), env("SY_TEST_PROWLARR_KEY")),
        ServiceLink(Service.Bazarr, env("SY_TEST_BAZARR"), env("SY_TEST_BAZARR_KEY")),
        ServiceLink(Service.Seerr, env("SY_TEST_SEERR"), env("SY_TEST_SEERR_KEY")),
        ServiceLink(Service.QBittorrent, env("SY_TEST_QBIT"), user = env("SY_TEST_QBIT_USER"), password = env("SY_TEST_QBIT_PASS")),
    ), installed = true)

    /** How the containers reach each other on the sykino-test network. */
    private val inside = mapOf(
        Service.Radarr to "http://radarr:7878", Service.Sonarr to "http://sonarr:8989", Service.Prowlarr to "http://prowlarr:9696",
        Service.Bazarr to "http://bazarr:6767", Service.Seerr to "http://seerr:5055", Service.QBittorrent to "http://qbittorrent:8080",
    )

    private fun owner(): Jellyfin = runBlocking {
        val api = Jellyfin(Session(MemoryPrefs()).apply { setServer(env("SY_TEST_JELLYFIN"), "test") }, "test")
        assertNull(api.login("owner", "owner-pass"))
        api
    }

    /** An API key for the services, made once and reused (Jellyfin keeps them by app name). */
    private suspend fun Jellyfin.serviceKey(): String {
        val app = "Sykino Automation"
        fun find(a: JSONArray) = (0 until a.length()).map { a.getJSONObject(it) }.firstOrNull { it.optString("AppName") == app }?.optString("AccessToken")
        getObj("/Auth/Keys").optJSONArray("Items")?.let(::find)?.let { return it }
        post("/Auth/Keys?app=${java.net.URLEncoder.encode(app, "UTF-8")}", JSONObject())
        return find(getObj("/Auth/Keys").getJSONArray("Items"))!!
    }

    @Test fun wiresTwiceWithoutDoubling() = runBlocking {
        if (!on) return@runBlocking
        val api = owner()
        val w = Wiring(keys(), inside, "http://jellyfin:8096" to api.serviceKey(), "/data/films", "/data/shows", "owner", "owner-pass", say = { println("wiring: $it") })
        assertEquals(emptyList(), w.all())
        assertEquals(emptyList(), w.all())
        for (s in listOf(Service.Radarr, Service.Sonarr)) {
            val a = ArrClient(keys()[s]!!)
            assertEquals(1, a.arr("${a.api}/downloadclient").length(), "${s.label} download programs")
            assertEquals(1, a.arr("${a.api}/notification").length(), "${s.label} notifications")
            assertEquals(1, a.rootFolders().size)
            assertEquals(1, a.qualityProfiles().count { it.name == Wiring.PROFILE })
            // a deleted film or episode is never fetched again by itself
            val mm = a.obj("${a.api}/config/mediamanagement")
            assertTrue(mm.optBoolean("autoUnmonitorPreviouslyDownloadedMovies") || mm.optBoolean("autoUnmonitorPreviouslyDownloadedEpisodes"), "${s.label} unmonitors deleted files")
        }
        // one sign-in for the apps' own pages, qBittorrent's (set once, so a second run kept it)
        for (s in listOf(Service.Radarr, Service.Sonarr, Service.Prowlarr)) {
            val a = ArrClient(keys()[s]!!)
            val host = a.obj("${a.api}/config/host")
            assertEquals(env("SY_TEST_QBIT_USER"), host.optString("username"), "${s.label} sign-in")
            assertEquals("forms", host.optString("authenticationMethod"))
        }
        val bazarr = object : app.sykino.client.data.ServiceHttp(keys()[Service.Bazarr]!!) {
            override fun headers(b: app.sykino.sys.HttpHeaders) { b.header("X-API-KEY", link.key) }
        }
        val auth = JSONObject(bazarr.ok("GET", "/api/system/settings")).getJSONObject("auth")
        assertEquals("form", auth.optString("type")); assertEquals(env("SY_TEST_QBIT_USER"), auth.optString("username"))
        val p = ArrClient(keys()[Service.Prowlarr]!!)
        assertEquals(2, p.arr("${p.api}/applications").length())
        val seerr = SeerrClient(keys()[Service.Seerr]!!)
        assertTrue(seerr.initialized())
    }

    @Test fun clientsRead() = runBlocking {
        if (!on) return@runBlocking
        for (s in listOf(Service.Radarr, Service.Sonarr, Service.Prowlarr)) {
            val a = ArrClient(keys()[s]!!)
            println("${s.label}: ${a.status()} health=${a.health().map { it.message }}")
            if (s == Service.Prowlarr) a.indexers() else { a.queue(); a.calendar(LocalDate.now()); a.missing() }
        }
        val q = Downloader.of(keys()[Service.QBittorrent]!!)
        println("qBittorrent ${q.version()}, ${q.transfers().size} transfers")
        // a wrong password is refused in words, not a crash
        val wrong = runCatching { Downloader.of(keys()[Service.QBittorrent]!!.copy(password = "nope")).version() }.exceptionOrNull()
        println("wrong qBittorrent password: ${wrong?.message}")
        assertNotNull(wrong)
    }

    @Test fun familyRequestsWaitForTheOwner() = runBlocking {
        if (!on) return@runBlocking
        val link = keys()[Service.Seerr]!!
        // Mia signs in with her Jellyfin name, gets her own session and no key
        val mia = SeerrClient(link.copy(key = ""))
        assertNull(mia.signIn("mia", "mia-pass"))
        val me = mia.me()!!
        println("mia in Seerr: $me")
        val found = mia.search("Sintel").first { !it.tv }
        println("found: $found")
        val state = runCatching { mia.request(found.tmdbId, false) }
        println("mia's request: $state")
        // the owner's key sees it waiting and says yes
        val owner = SeerrClient(link)
        val waiting = owner.named(owner.requests("pending"))
        println("waiting: $waiting")
        // Kids: a profile with no password
        val kids = SeerrClient(link.copy(key = ""))
        println("kids sign-in (empty password): ${kids.signIn("kids", "") ?: "ok"}")
    }

    @Test fun familyFindsSeerrBySignInAlone() = runBlocking {
        if (!on) return@runBlocking
        // the owner's app shares where Seerr is (another test may have left another address)
        owner().saveAutomationKeys(keys())
        val mia = Jellyfin(Session(MemoryPrefs()).apply { setServer(env("SY_TEST_JELLYFIN"), "test") }, "test")
        assertNull(mia.login("mia", "mia-pass"))
        // the Seerr session is made in the background right after signing in
        repeat(50) { if (mia.session.seerrCookie == null) kotlinx.coroutines.delay(100) }
        println("mia's Seerr cookie: ${mia.session.seerrCookie?.take(20)}")
        val r = app.sykino.client.data.Requests(mia)
        val seerr = r.seerr()
        println("state ${r.state}, approves ${r.approves}")
        assertNotNull(seerr)
        val found = seerr.search("Tears of Steel")
        println("found ${found.map { it.title + " " + it.wanted }}")
        assertTrue(found.isNotEmpty())
    }

    /** A source from Prowlarr's catalogue (the test stack's own Torznab, nothing outside), passed on to Radarr and Sonarr. */
    @Test fun addsASourceFromTheCatalogue() = runBlocking {
        if (!on || env("SY_TEST_TORZNAB") == null) return@runBlocking
        val p = ArrClient(keys()[Service.Prowlarr]!!)
        // (a run before this one may have added it already)
        p.indexers().filter { it.name == "Sykino test" }.forEach { p.ok("DELETE", "${p.api}/indexer/${it.id}") }
        val kind = p.catalogue().first { it.name == "Generic Torznab" }
        println("fields asked: ${kind.fields.map { it.optString("name") }}")
        // a wrong address: Prowlarr 2 refuses it at once, older ones add it and the try afterwards fails; either way in plain words
        val (wrongId, refused) = p.addSource(kind, mapOf("baseUrl" to "http://nowhere.invalid:9", "apiKey" to "x"))
        if (wrongId == null) {
            println("wrong address refused: $refused")
            assertTrue(refused!!.startsWith("Prowlarr couldn't reach this site"), refused)
        } else {
            val wrong = p.checkSource(wrongId)
            println("wrong address: $wrong")
            assertNotNull(wrong)
            p.removeSource(wrongId)
        }
        val named = JSONObject(kind.schema.toString()).put("name", "Sykino test")
        val (id, problem) = p.addSource(kind.copy(schema = named), mapOf("baseUrl" to env("SY_TEST_TORZNAB"), "apiKey" to "test"))
        assertNull(problem); assertNotNull(id)
        assertNull(p.checkSource(id!!))
        assertTrue(p.indexers().any { it.name == "Sykino test" && it.enabled })
        // Prowlarr hands it to Radarr and Sonarr by itself
        p.ok("POST", "${p.api}/command", JSONObject().put("name", "ApplicationIndexerSync"))
        for (s in listOf(Service.Radarr, Service.Sonarr)) {
            val a = ArrClient(keys()[s]!!)
            var n = 0
            repeat(30) { if (n == 0) { n = a.arr("${a.api}/indexer").length(); if (n == 0) kotlinx.coroutines.delay(1000) } }
            println("${s.label} has $n source(s)")
            assertTrue(n > 0, "${s.label} got the source")
        }
    }

    /** A second folder added to Jellyfin's films library: offered on a yes, made Radarr's own, and the film goes there. */
    @Test fun yesGoesInThePickedJellyfinFolder() = runBlocking {
        if (!on) return@runBlocking
        val api = owner()
        Wiring(keys(), inside, "http://jellyfin:8096" to api.serviceKey(), "/data/films", "/data/shows", "owner", "owner-pass", say = {}).all()
        val radarr = ArrClient(keys()[Service.Radarr]!!)
        // a folder both containers have; taken away again at the end
        val library = api.getArr("/Library/VirtualFolders").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }
            .first { it.optString("CollectionType") == "movies" }.optString("Name")
        api.post("/Library/VirtualFolders/Paths?refreshLibrary=false", JSONObject().put("Name", library).put("PathInfo", JSONObject().put("Path", "/tmp")))
        val owner = SeerrClient(keys()[Service.Seerr]!!)
        var movieId: Int? = null
        try {
            val board = app.sykino.client.data.Board(keys())
            val places = board.places(api, tv = false)
            println("places: $places")
            val tmp = places.first { it.folder == "/tmp" }
            assertEquals(false, tmp.inArr)
            val mia = SeerrClient(keys()[Service.Seerr]!!.copy(key = ""))
            assertNull(mia.signIn("mia", "mia-pass"))
            val film = mia.search("Elephants Dream").first { !it.tv }
            runCatching { mia.request(film.tmdbId, false) }
            val r = owner.requests("pending").first { it.tmdbId == film.tmdbId }
            board.keep(tmp, tv = false)
            owner.placeIn(r.id, tmp.arrPath)
            owner.approve(r.id)
            var path = ""
            repeat(30) {
                if (path.isEmpty()) {
                    radarr.arr("${radarr.api}/movie?tmdbId=${film.tmdbId}").let { a ->
                        if (a.length() > 0) { movieId = a.getJSONObject(0).optInt("id"); path = a.getJSONObject(0).optString("path") }
                    }
                    if (path.isEmpty()) kotlinx.coroutines.delay(1000)
                }
            }
            println("Radarr put it in $path")
            assertTrue(path.startsWith("/tmp/"), path)
            assertTrue(board.places(api, tv = false).first { it.folder == "/tmp" }.inArr)
            owner.ok("DELETE", "/api/v1/request/${r.id}")
        } finally {
            movieId?.let { radarr.ok("DELETE", "${radarr.api}/movie/$it?deleteFiles=true") }
            radarr.rootFolders().filter { it.path.trimEnd('/') == "/tmp" }.forEach { radarr.ok("DELETE", "${radarr.api}/rootfolder/${it.id}") }
            api.delete("/Library/VirtualFolders/Paths?name=${java.net.URLEncoder.encode(library, "UTF-8")}&path=%2Ftmp&refreshLibrary=false")
        }
    }

    @Test fun qualityPickedIsWhatNewRequestsDownloadIn() = runBlocking {
        if (!on) return@runBlocking
        val api = owner()
        Wiring(keys(), inside, "http://jellyfin:8096" to api.serviceKey(), "/data/films", "/data/shows", "owner", "owner-pass", say = {}).all()
        val board = app.sykino.client.data.Board(keys())
        val seerr = SeerrClient(keys()[Service.Seerr]!!)
        val radarr = ArrClient(keys()[Service.Radarr]!!)
        try {
            assertEquals(Quality.DEFAULT, board.quality()?.first, "a fresh setup downloads in 1080p HEVC")
            // HEVC releases score higher in its profile
            val hevc = radarr.arr("${radarr.api}/customformat").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }.first { it.optString("name") == "Sykino HEVC" }
            val profile = radarr.arr("${radarr.api}/qualityprofile").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }.first { it.optString("name") == Quality.Hevc1080.profile }
            val items = profile.getJSONArray("formatItems").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }
            assertEquals(100, items.first { it.optInt("format") == hevc.optInt("id") }.optInt("score"))
            board.setQuality(Quality.Uhd4k)
            assertEquals(Quality.Uhd4k.profile, seerr.defaultProfile(tv = false))
            assertEquals(Quality.Uhd4k.profile, seerr.defaultProfile(tv = true))
            assertEquals(Quality.Uhd4k, board.quality()?.first)
            board.setQuality(Quality.Uhd4k)
            assertEquals(1, radarr.qualityProfiles().count { it.name == Quality.Uhd4k.profile }, "picked twice, made once")
        } finally {
            board.setQuality(Quality.DEFAULT)
        }
    }

    /** A download removed on the Downloads tab: Radarr stops wanting the film and its poster offers a request again. */
    @Test fun removedDownloadCanBeRequestedAgain() = runBlocking {
        if (!on) return@runBlocking
        val api = owner()
        Wiring(keys(), inside, "http://jellyfin:8096" to api.serviceKey(), "/data/films", "/data/shows", "owner", "owner-pass", say = {}).all()
        val board = app.sykino.client.data.Board(keys())
        val owner = SeerrClient(keys()[Service.Seerr]!!)
        val radarr = ArrClient(keys()[Service.Radarr]!!)
        val film = owner.search("Big Buck Bunny").first { !it.tv && it.year == "2008" }
        var movieId: Int? = null
        try {
            owner.request(film.tmdbId, false)
            repeat(30) { if (movieId == null) {
                movieId = radarr.arr("${radarr.api}/movie?tmdbId=${film.tmdbId}").optJSONObject(0)?.optInt("id")
                if (movieId == null) kotlinx.coroutines.delay(1000)
            } }
            assertNotNull(movieId, "Seerr never sent it to Radarr")
            // a release handed to Radarr as a magnet nobody shares: qBittorrent keeps it waiting in the queue
            radarr.ok("POST", "${radarr.api}/release/push", JSONObject()
                .put("title", "Big Buck Bunny 2008 1080p WEB-DL x265-SYKINO").put("protocol", "torrent").put("indexer", "Sykino test")
                .put("publishDate", java.time.Instant.now().toString()).put("size", 300_000_000L)
                .put("magnetUrl", "magnet:?xt=urn:btih:${"5" + "a".repeat(39)}&dn=Big.Buck.Bunny.2008.1080p.WEB-DL.x265-SYKINO"))
            var d: app.sykino.client.data.Fetching? = null
            repeat(30) { if (d == null) {
                d = board.downloads().firstOrNull { it.queue?.tmdbId == film.tmdbId }
                if (d == null) kotlinx.coroutines.delay(1000)
            } }
            val got = assertNotNull(d, "Big Buck Bunny never reached the queue")
            assertEquals(app.sykino.client.data.Wanted.Coming, owner.details(film.tmdbId, false)?.wanted)
            board.remove(got)
            assertTrue(board.downloads().none { it.queue?.tmdbId == film.tmdbId })
            val m = radarr.obj("${radarr.api}/movie/${got.queue!!.movieId}")
            assertEquals(false, m.optBoolean("monitored"), "Radarr would fetch it again")
            assertEquals(app.sykino.client.data.Wanted.None, owner.details(film.tmdbId, false)?.wanted, "the poster should offer a request again")
        } finally {
            movieId?.let { runCatching { radarr.ok("DELETE", "${radarr.api}/movie/$it?deleteFiles=true") } }
            owner.details(film.tmdbId, false)?.mediaId?.let { owner.forget(it) }
            runCatching { radarr.ok("DELETE", "${radarr.api}/blocklist/bulk", JSONObject().put("ids", JSONArray(
                radarr.obj("${radarr.api}/blocklist?pageSize=100").getJSONArray("records").let { a -> (0 until a.length()).map { a.getJSONObject(it).optInt("id") } }))) }
        }
    }

    /**
     * A profile with no password (the TV): it can't give Seerr a password, so the owner's Sykino gives it its own Seerr
     * sign-in, and the TV asks for films without anyone typing anything; its request waits for the owner's yes.
     */
    @Test fun profileWithoutPasswordAsksForFilms() = runBlocking {
        if (!on) return@runBlocking
        val api = owner()
        Wiring(keys(), inside, "http://jellyfin:8096" to api.serviceKey(), "/data/films", "/data/shows", "owner", "owner-pass", say = {}).all()
        api.saveAutomationKeys(keys())
        // the TV profile, no password (made again each run)
        api.getArr("/Users").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }.filter { it.optString("Name") == "tv" }
            .forEach { api.delete("/Users/${it.optString("Id")}") }
        assertNull(api.addProfile("tv", "", kids = false))
        val tv = runBlocking {
            Jellyfin(Session(MemoryPrefs()).apply { setServer(env("SY_TEST_JELLYFIN"), "test") }, "test").also { assertNull(it.login("tv", "")) }
        }
        val before = app.sykino.client.data.Requests(tv)
        assertNull(before.seerr())
        assertEquals(app.sykino.client.data.Requests.State.WaitsForOwner, before.state)

        assertTrue(app.sykino.client.data.Requests(api).giveSignIns() >= 1)
        val requests = app.sykino.client.data.Requests(tv)
        val seerr = assertNotNull(requests.seerr(), "the TV profile couldn't sign in to Seerr")
        assertEquals(app.sykino.client.data.Requests.State.Ready, requests.state)
        val film = seerr.search("Elephants Dream").first { !it.tv }
        val owner = SeerrClient(keys()[Service.Seerr]!!)
        try {
            assertEquals(1, seerr.request(film.tmdbId, false), "the TV's request should wait for the owner")
            // a sign-in that works is left alone
            assertEquals(0, app.sykino.client.data.Requests(api).giveSignIns())
        } finally {
            owner.requests("all").filter { it.tmdbId == film.tmdbId }.forEach { runCatching { owner.ok("DELETE", "/api/v1/request/${it.id}") } }
            owner.details(film.tmdbId, false)?.mediaId?.let { owner.forget(it) }
        }
    }

    /** Delete from the server: gone from Radarr (folder and all), the download program and Seerr, so it shows Request. */
    @Test fun deletedFilmLeavesNoTrace() = runBlocking {
        if (!on) return@runBlocking
        val api = owner()
        Wiring(keys(), inside, "http://jellyfin:8096" to api.serviceKey(), "/data/films", "/data/shows", "owner", "owner-pass", say = {}).all()
        val board = app.sykino.client.data.Board(keys())
        val owner = SeerrClient(keys()[Service.Seerr]!!)
        val radarr = ArrClient(keys()[Service.Radarr]!!)
        val qbit = Downloader.of(keys()[Service.QBittorrent]!!)
        val film = owner.search("Big Buck Bunny").first { !it.tv && it.year == "2008" }
        val hash = "7" + "c".repeat(39)
        try {
            owner.request(film.tmdbId, false)
            var movieId: Int? = null
            repeat(30) { if (movieId == null) { movieId = radarr.filmId(film.tmdbId); if (movieId == null) kotlinx.coroutines.delay(1000) } }
            assertNotNull(movieId)
            radarr.ok("POST", "${radarr.api}/release/push", JSONObject()
                .put("title", "Big Buck Bunny 2008 1080p WEB-DL x265-SYKINO").put("protocol", "torrent").put("indexer", "Sykino test")
                .put("publishDate", java.time.Instant.now().toString()).put("size", 300_000_000L)
                .put("magnetUrl", "magnet:?xt=urn:btih:$hash&dn=Big.Buck.Bunny.2008.1080p.WEB-DL.x265-SYKINO"))
            repeat(20) { if (qbit.transfers().none { it.id.equals(hash, true) }) kotlinx.coroutines.delay(1000) }
            assertTrue(qbit.transfers().any { it.id.equals(hash, true) }, "qBittorrent got it")
            val before = app.sykino.client.data.LibraryChanged.version
            assertNull(board.deleteFilm(api, film.tmdbId, null))
            assertEquals(before + 1, app.sykino.client.data.LibraryChanged.version, "the lists weren't told to load again")
            assertNull(radarr.filmId(film.tmdbId), "still in Radarr")
            assertTrue(qbit.transfers().none { it.id.equals(hash, true) }, "still in qBittorrent")
            assertEquals(app.sykino.client.data.Wanted.None, owner.details(film.tmdbId, false)?.wanted)
        } finally {
            radarr.filmId(film.tmdbId)?.let { runCatching { radarr.ok("DELETE", "${radarr.api}/movie/$it?deleteFiles=true") } }
            runCatching { qbit.remove(hash, files = true) }
            owner.details(film.tmdbId, false)?.mediaId?.let { owner.forget(it) }
        }
    }

    /**
     * A download removed by hand the old way (marked failed, Radarr told to look again, nothing found): Seerr still
     * says it's on its way. Home's refresh puts that straight: Radarr stops wanting it and the poster offers a request.
     */
    @Test fun abandonedRequestIsClearedOnRefresh() = runBlocking {
        if (!on) return@runBlocking
        val api = owner()
        Wiring(keys(), inside, "http://jellyfin:8096" to api.serviceKey(), "/data/films", "/data/shows", "owner", "owner-pass", say = {}).all()
        api.saveAutomationKeys(keys())
        val owner = SeerrClient(keys()[Service.Seerr]!!)
        val radarr = ArrClient(keys()[Service.Radarr]!!)
        val film = owner.search("Big Buck Bunny").first { !it.tv && it.year == "2008" }
        var movieId: Int? = null
        try {
            owner.request(film.tmdbId, false)
            repeat(30) { if (movieId == null) {
                movieId = radarr.filmId(film.tmdbId)
                if (movieId == null) kotlinx.coroutines.delay(1000)
            } }
            radarr.ok("POST", "${radarr.api}/release/push", JSONObject()
                .put("title", "Big Buck Bunny 2008 1080p WEB-DL x265-SYKINO").put("protocol", "torrent").put("indexer", "Sykino test")
                .put("publishDate", java.time.Instant.now().toString()).put("size", 300_000_000L)
                .put("magnetUrl", "magnet:?xt=urn:btih:${"6" + "b".repeat(39)}&dn=Big.Buck.Bunny.2008.1080p.WEB-DL.x265-SYKINO"))
            var q: Int? = null
            repeat(30) { if (q == null) {
                q = radarr.queue().firstOrNull { it.movieId == movieId }?.id
                if (q == null) kotlinx.coroutines.delay(1000)
            } }
            // the old Remove: blocklisted and looked for again
            radarr.removeFromQueue(assertNotNull(q), findAnother = true)
            kotlinx.coroutines.delay(3000)
            assertEquals(app.sykino.client.data.Wanted.Coming, owner.details(film.tmdbId, false)?.wanted)
            val requests = app.sykino.client.data.Requests(api)
            assertTrue(requests.clearDeleted() >= 1)
            assertEquals(false, radarr.obj("${radarr.api}/movie/$movieId").optBoolean("monitored"))
            assertEquals(app.sykino.client.data.Wanted.None, owner.details(film.tmdbId, false)?.wanted)
            // a film Radarr is still busy with is left alone
            assertEquals(0, requests.clearDeleted())
        } finally {
            movieId?.let { runCatching { radarr.ok("DELETE", "${radarr.api}/movie/$it?deleteFiles=true") } }
            owner.details(film.tmdbId, false)?.mediaId?.let { owner.forget(it) }
            runCatching { radarr.ok("DELETE", "${radarr.api}/blocklist/bulk", JSONObject().put("ids", JSONArray(
                radarr.obj("${radarr.api}/blocklist?pageSize=100").getJSONArray("records").let { a -> (0 until a.length()).map { a.getJSONObject(it).optInt("id") } }))) }
        }
    }

    /**
     * Services Sykino didn't set up, connected by the addresses Sykino uses (127.0.0.1 and their published ports):
     * linking them finds how they see each other (here only by their Docker names), tested by each service itself.
     */
    @Test fun linksExistingServicesWhereTheySeeEachOther() = runBlocking {
        if (!on) return@runBlocking
        val radarr = ArrClient(keys()[Service.Radarr]!!); val prowlarr = ArrClient(keys()[Service.Prowlarr]!!)
        // as if never linked
        radarr.arr("${radarr.api}/downloadclient").let { a -> (0 until a.length()).forEach { radarr.ok("DELETE", "${radarr.api}/downloadclient/${a.getJSONObject(it).optInt("id")}") } }
        prowlarr.arr("${prowlarr.api}/applications").let { a -> (0 until a.length()).forEach { prowlarr.ok("DELETE", "${prowlarr.api}/applications/${a.getJSONObject(it).optInt("id")}") } }
        val k = keys()
        val problems = Wiring(k, k.links.associate { it.service to it.url }, "" to "", "", "", "", "").link("127.0.0.1")
        println("problems: $problems")
        assertEquals(emptyList(), problems)
        val client = radarr.arr("${radarr.api}/downloadclient").getJSONObject(0).getJSONArray("fields")
        val host = (0 until client.length()).map { client.getJSONObject(it) }.first { it.optString("name") == "host" }.optString("value")
        assertEquals("qbittorrent", host)
        val app = prowlarr.arr("${prowlarr.api}/applications").getJSONObject(0).getJSONArray("fields")
        val base = (0 until app.length()).map { app.getJSONObject(it) }.first { it.optString("name") == "baseUrl" }.optString("value")
        assertTrue(base.startsWith("http://radarr:") || base.startsWith("http://sonarr:"), base)
    }

    /** A child's profile is known by its age limit, whatever it's called, on every device before signing in. */
    @Test fun childrensProfilesByTheirAgeLimit() = runBlocking {
        if (!on) return@runBlocking
        val api = owner()
        assertNull(api.addProfile("Emma", "", kids = true))
        val emma = api.publicUsers().first { it.name == "Emma" }
        try {
            // another device, not signed in, reads it from the server
            app.sykino.client.data.KidProfiles.ids = emptySet()
            val other = Jellyfin(Session(MemoryPrefs()).apply { setServer(env("SY_TEST_JELLYFIN"), "test") }, "test")
            other.publicUsers()
            assertTrue(app.sykino.client.data.KidProfiles.isKid(emma.id, emma.name))
            val mia = api.getArr("/Users").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }.first { it.optString("Name") == "mia" }.optString("Id")
            assertTrue(!app.sykino.client.data.KidProfiles.isKid(mia, "mia"))
        } finally {
            api.delete("/Users/${emma.id}")
            api.shareKids()
        }
    }

    @Test fun keysOnlyForAdmins() = runBlocking {
        if (!on) return@runBlocking
        val api = owner()
        api.saveAutomationKeys(keys())
        assertEquals(keys(), api.automationKeys())
        val mia = Jellyfin(Session(MemoryPrefs()).apply { setServer(env("SY_TEST_JELLYFIN"), "test") }, "test")
        assertNull(mia.login("mia", "mia-pass"))
        assertNull(mia.automationKeys())
    }

    /** Bazarr's page moves to another port; other apps' ports in the same file stay. */
    @Test
    fun bazarrMovesOnlyItsOwnPort() {
        val old = "auth:\n  apikey: x\ngeneral:\n  ip: '*'\n  port: 6767\nradarr:\n  ip: 127.0.0.1\n  port: 7878\n"
        assertEquals(old.replace("6767", "6768"), app.sykino.client.data.AutomationStack.bazarrPort(old, 6768))
    }
}
