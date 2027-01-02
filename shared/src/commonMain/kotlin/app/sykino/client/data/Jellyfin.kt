// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.data

import kotlinx.datetime.toLocalDateTime
import app.sykino.sys.time.*
import app.sykino.sys.ConcurrentMap
import app.sykino.sys.Http
import app.sykino.sys.nanoTime
import app.sykino.sys.nowMs
import app.sykino.sys.stripAccents
import app.sykino.sys.synced
import app.sykino.sys.sysEnv
import app.sykino.sys.urlEncode
import app.sykino.sys.urlHost
import app.sykino.sys.webAddress
import kotlin.concurrent.Volatile
import kotlinx.coroutines.IO
import app.sykino.client.Prefs
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import app.sykino.json.JSONArray
import app.sykino.json.JSONObject
import kotlinx.io.IOException

internal const val WRONG_SIGN_IN = "Wrong name or password."

class ApiException(val status: Int, message: String) : IOException(message)

/** A film or show's page as [Jellyfin.fetchedAhead] found it. */
class AheadPage(val item: Item, val nextUp: Item?, val seasons: List<Item>, val season: Item?, val episodes: List<Item>?, val includedIn: List<Franchise>)

/**
 * The server's answers kept on the device, so a screen can show what it showed last time at once: run
 * [Jellyfin] calls inside withContext(Answers(map, reuse = false)) and each GET answer is noted in [saved];
 * with reuse = true they're answered from [saved] without asking the server (one not kept fails like an error).
 */
class Answers(val saved: MutableMap<String, String>, val reuse: Boolean,
              /** Read into data on the thread that asks, not handed to another: for [Jellyfin.fetchedAhead], which waits for the answer anyway. */
              val here: Boolean = false) : kotlin.coroutines.AbstractCoroutineContextElement(Key) {
    fun toJson(): String = JSONObject(saved as Map<*, *>).toString()

    companion object Key : kotlin.coroutines.CoroutineContext.Key<Answers> {
        fun of(json: String?): Answers? = runCatching {
            val j = JSONObject(json ?: return null)
            Answers(ConcurrentMap(j.keys().asSequence().associateWith { j.getString(it) }), reuse = true)
        }.getOrNull()
    }
}

/** The signed-in server and user, kept across app starts. */
class Session(private val prefs: Prefs) {
    init { ServerBrands.prefs = prefs }


    var serverUrl by mutableStateOf(prefs.getString("serverUrl", "")!!)
        private set
    var serverName by mutableStateOf(prefs.getString("serverName", "")!!)
        private set
    var token by mutableStateOf(prefs.getString("token", "")!!)
        private set
    var userId by mutableStateOf(prefs.getString("userId", "")!!)
        private set
    var userName by mutableStateOf(prefs.getString("userName", "")!!)
        private set
    var serverId: String = prefs.getString("serverId", "")!!
        private set

    val deviceId: String = prefs.getString("deviceId", null)
        ?: ("sykino-" + @OptIn(kotlin.uuid.ExperimentalUuidApi::class) kotlin.uuid.Uuid.random().toHexString().take(16)).also { prefs.putString("deviceId", it) }

    // a sign-in without its server or profile (an iPhone keeps the one, in its Keychain, when Sykino is deleted, and not
    // the others) belongs to nothing here: it must not go to the server that's connected to next
    init { if (token.isNotEmpty() && (serverUrl.isEmpty() || userId.isEmpty())) { token = ""; prefs.putString("token", "") } }

    val signedIn get() = serverUrl.isNotEmpty() && token.isNotEmpty() && userId.isNotEmpty()

    /** Family-friendly poster URLs for the sign-in screen's wall, saved while signed in: this server's own. */
    var wallPosters: List<String> = savedWall()
        private set

    /** The posters kept for the server in use; ones from before they were kept per server only when they're its own. */
    private fun savedWall(): List<String> {
        fun read(key: String) = prefs.getString(key, null)?.let { runCatching { JSONArray(it).strings() }.getOrNull() }
        if (serverUrl.isEmpty()) return emptyList()
        return read(wallKey) ?: read("wallPosters")?.filter { u -> (addresses(serverId) + serverUrl).any { u.startsWith(it.trimEnd('/') + "/") } }.orEmpty()
    }

    private val wallKey get() = "wallPosters-" + serverId.ifEmpty { serverUrl }

    /** This person's Seerr session on this server (made when they sign in, see [Requests]), so asking for a film needs no password. */
    var seerrCookie: String?
        get() = prefs.getString("seerr:$serverId:$userId", null)
        set(v) { prefs.putString("seerr:$serverId:$userId", v) }

    /** Signed in with an empty PIN: the profile's password was removed, so skip the box again. */
    fun rememberOneTap(name: String) {
        prefs.putStringSet("needsPassword", prefs.getStringSet("needsPassword") - name.lowercase())
    }

    /** Profiles that turned down an empty sign-in here, so the password box shows straight away. */
    fun needsPassword(name: String) = name.lowercase() in prefs.getStringSet("needsPassword")

    fun rememberNeedsPassword(name: String) {
        prefs.putStringSet("needsPassword", prefs.getStringSet("needsPassword") + name.lowercase())
    }

    /** The face the picker showed for the signed-in profile (or its own picture). */
    val avatarSlot get() = prefs.getInt("avatarSlot", 0)
    val avatarTag: String? get() = prefs.getString("avatarTag", null)

    fun saveAvatar(slot: Int, imageTag: String?) {
        prefs.putInt("avatarSlot", slot); prefs.putString("avatarTag", imageTag)
    }

    // where a film or episode was left in its first minutes: Jellyfin forgets a stop inside the
    // first 5% (it counts as never started), so the next play began at the intro again
    private val earlyStops: JSONObject = prefs.getString("earlyStops", null)
        ?.let { runCatching { JSONObject(it) }.getOrNull() } ?: JSONObject()

    fun earlyStop(itemId: String): Long? = synced(earlyStops) {
        earlyStops.optJSONObject("$userId/$itemId")?.optLong("ms")?.takeIf { it > 0 }
    }

    /** When it was left early on this device (epoch ms, 0 = not). */
    fun earlyStopAt(itemId: String): Long = synced(earlyStops) {
        earlyStops.optJSONObject("$userId/$itemId")?.optLong("at") ?: 0
    }

    /** The items left early on this device, newest first (the server's own Continue watching leaves them out). */
    fun earlyStopIds(): List<String> = synced(earlyStops) {
        earlyStops.keys().asSequence().filter { it.startsWith("$userId/") }
            .sortedByDescending { earlyStops.getJSONObject(it).optLong("at") }.map { it.substringAfter('/') }.toList()
    }

    /** null forgets it (the server knows better now). */
    fun rememberEarlyStop(itemId: String, ms: Long?) = synced(earlyStops) {
        val key = "$userId/$itemId"
        if (ms == null) { if (earlyStops.remove(key) == null) return }
        else earlyStops.put(key, JSONObject().put("ms", ms).put("at", nowMs()))
        // only the latest few
        if (earlyStops.length() > 60) earlyStops.keys().asSequence().toList()
            .minByOrNull { earlyStops.getJSONObject(it).optLong("at") }?.let(earlyStops::remove)
        prefs.putString("earlyStops", earlyStops.toString())
    }

    fun saveWallPosters(urls: List<String>) {
        wallPosters = urls
        prefs.putString(wallKey, JSONArray(urls).toString())
    }

    fun setServer(url: String, name: String, id: String = "") {
        if (url != serverUrl && (id.isEmpty() || id != serverId)) setUser("", "", "")
        serverUrl = url
        serverName = name
        if (id.isNotEmpty()) serverId = id
        prefs.putString("serverUrl", url); prefs.putString("serverName", name); prefs.putString("serverId", serverId)
        wallPosters = savedWall()
        if (url.isNotEmpty()) {
            saveRecent(listOf(ServerInfo(serverId, name, url)) + recentServers.filter { it.address != url && (it.id.isEmpty() || it.id != serverId) })
            if (serverId.isNotEmpty()) addAddress(serverId, url)
        }
    }

    /** Every address this server answers on (home, Tailscale…); the app uses whichever works. */
    fun addresses(id: String): List<String> =
        prefs.getString("addr-$id", null)?.let { runCatching { JSONArray(it).strings() }.getOrNull() } ?: emptyList()

    fun addAddress(id: String, url: String) {
        val list = addresses(id)
        if (url !in list) prefs.putString("addr-$id", JSONArray(list + url).toString())
    }

    fun removeAddress(id: String, url: String) {
        prefs.putString("addr-$id", JSONArray(addresses(id) - url).toString())
    }

    /** Addresses of the server [id] that aren't good any more go; saved with one of them, it's saved with [good] instead. */
    fun dropAddresses(id: String, gone: Set<String>, good: String) {
        val drop = gone.filter { a -> a != good && pinned.none { it.address == a } && !(id == serverId && a == serverUrl) }.toSet()
        if (drop.isEmpty()) return
        prefs.putString("addr-$id", JSONArray(addresses(id).filter { it !in drop }).toString())
        saveRecent(recentServers.map { if (it.id == id && it.address in drop) ServerInfo(it.id, it.name, good) else it })
    }

    /** Up to four servers/addresses shown at the top of the Servers screen, one tap to connect. */
    val pinned: List<ServerInfo>
        get() = prefs.getString("pinned", null)?.let { raw ->
            runCatching { JSONArray(raw).objects().map { ServerInfo(it.optString("id"), it.optString("name"), it.optString("address")) } }.getOrNull()
        } ?: emptyList()

    fun pin(s: ServerInfo): Boolean {
        val now = pinned
        if (now.size >= 4 || now.any { it.address == s.address }) return false
        savePinned(now + s)
        return true
    }

    fun unpin(address: String) = savePinned(pinned.filter { it.address != address })

    private fun savePinned(list: List<ServerInfo>) {
        prefs.putString("pinned", JSONArray(list.map {
            JSONObject().put("id", it.id).put("name", it.name).put("address", it.address)
        }).toString())
    }

    /** The address was picked by hand (a pinned one): keep it while it answers. */
    var manualAddress: Boolean
        get() = prefs.getBoolean("manualAddress", false)
        set(v) = prefs.putBoolean("manualAddress", v)

    /** Same server, other address: nothing else changes. */
    fun useAddress(url: String) {
        if (serverId.isNotEmpty()) addAddress(serverId, url)
        serverUrl = url
        prefs.putString("serverUrl", url)
        saveRecent(listOf(ServerInfo(serverId, serverName, url)) + recentServers.filter { it.id != serverId })
    }

    private fun saveRecent(list: List<ServerInfo>) {
        prefs.putString("recentServers", JSONArray(list.take(5).map {
            JSONObject().put("id", it.id).put("name", it.name).put("address", it.address)
        }).toString())
    }

    /** Removes a server from this device; forgetting the current one signs out of it too. */
    fun forgetServer(address: String) {
        saveRecent(recentServers.filter { it.address != address })
        if (address == serverUrl) {
            setUser("", "", "")
            prefs.putString("addr-$serverId", null)
            prefs.putString(wallKey, null); wallPosters = emptyList()
            serverUrl = ""; serverName = ""; serverId = ""
            prefs.putString("serverUrl", ""); prefs.putString("serverName", ""); prefs.putString("serverId", "")
        }
    }

    /** Servers used on this device, most recent first (kept after "Change server"). */
    val recentServers: List<ServerInfo>
        get() = prefs.getString("recentServers", null)?.let { raw ->
            runCatching { JSONArray(raw).objects().map { ServerInfo(it.optString("id"), it.optString("name"), it.optString("address")) } }.getOrNull()
        } ?: serverUrl.takeIf { it.isNotEmpty() }?.let { listOf(ServerInfo(serverId, serverName, it)) }.orEmpty()

    /** Signed-in profile runs the server (shows the Dashboard link). */
    var isAdmin by mutableStateOf(prefs.getBoolean("isAdmin", false))
        private set

    fun markAdmin(admin: Boolean) { isAdmin = admin; prefs.putBoolean("isAdmin", admin) }

    /**
     * A profile's watching hours and whether it's paused, as last seen while it could watch: once
     * the server shuts it out it won't say, and the rest screen wants to tell them when it opens.
     */
    fun rememberHours(name: String, hours: Hours, paused: Boolean) =
        prefs.putString("hours-$serverId-${name.lowercase()}", JSONObject().put("s", hours.toSchedules("")).put("p", paused).toString())

    /**
     * Whether "Who's watching?" ever listed this profile. Paused profiles drop off that list (hidden
     * ones never show), so one that showed before and is gone now has been paused.
     */
    fun markListed(name: String) = prefs.putBoolean("listed-$serverId-${name.lowercase()}", true)
    fun wasListed(name: String) = prefs.getBoolean("listed-$serverId-${name.lowercase()}", false)

    fun hoursOf(name: String): Pair<Hours, Boolean>? = prefs.getString("hours-$serverId-${name.lowercase()}", null)?.let { raw ->
        runCatching { JSONObject(raw).let { Hours.from(it.optJSONArray("s")) to it.optBoolean("p") } }.getOrNull()
    }

    /**
     * The features the admin switched off for the signed-in profile, as last read from the server: when it
     * can't be asked, they stay off rather than coming back on.
     */
    fun featuresOff(): Set<String> =
        prefs.getString("featuresOff-$serverId-$userId", null)?.let { runCatching { JSONArray(it).strings().toSet() }.getOrNull() }.orEmpty()

    fun rememberFeaturesOff(off: Set<String>) = prefs.putString("featuresOff-$serverId-$userId", JSONArray(off.toList()).toString())

    /** This device (signed in as an admin) has turned switches from before the markers into markers on this server. */
    var featureMarkersMoved: Boolean
        get() = prefs.getBoolean("featureMarkers-$serverId", false)
        set(v) = prefs.putBoolean("featureMarkers-$serverId", v)

    /** This device (signed in as an admin) has switched every feature on for everyone on this server. */
    var everyFeatureOn: Boolean
        get() = prefs.getBoolean("everyFeatureOn-$serverId", false)
        set(v) = prefs.putBoolean("everyFeatureOn-$serverId", v)

    fun setUser(token: String, userId: String, userName: String) {
        if (token.isEmpty()) markAdmin(false)
        this.token = token
        this.userId = userId
        this.userName = userName
        prefs.putString("token", token); prefs.putString("userId", userId); prefs.putString("userName", userName)
    }
}

class Jellyfin(val session: Session, val deviceName: String, val http: Http = defaultClient()) {
    /** When this device last saved the automation keys: a Seerr just set up is looked for again at once (see Requests.seerr). */
    @Volatile var keysSavedAt = 0L

    fun authHeader(withToken: Boolean = true): String {
        val base = """MediaBrowser Client="Sykino", Device="${deviceName.replace("\"", "")}", """ +
            """DeviceId="${session.deviceId}", Version="$VERSION""""
        return if (withToken && session.token.isNotEmpty()) """$base, Token="${session.token}"""" else base
    }

    // --- HTTP -----------------------------------------------------------------

    /**
     * Whether [url] is on the signed-in server. Only that server gets the sign-in token: probing other
     * addresses (servers found on the network, a fresh one being set up) never
     * hands it to whatever answers there.
     */
    internal fun ownServer(url: String): Boolean {
        val base = session.serverUrl.trimEnd('/')
        return base.isNotEmpty() && (url == base || url.startsWith("$base/") || url.startsWith("$base?"))
    }

    internal suspend fun call(method: String, url: String, body: JSONObject? = null): String {
        // inside withContext(Answers(…)): GET answers are kept, or (reuse) taken from what was kept, server not asked
        val answers = if (method == "GET") kotlinx.coroutines.currentCoroutineContext()[Answers] else null
        val key = url.removePrefix(session.serverUrl)
        if (answers?.reuse == true) return answers.saved[key] ?: throw ApiException(0, "not kept")
        // another server or profile now: what was kept was the last one's answers ("/Users/Public" of the server just
        // left, for 15 s, showed its profiles on the new server's sign-in)
        val owner = session.serverUrl + "|" + session.token
        if (owner != keptFor) { keptFor = owner; forget() }
        // anything changed on the server: what was fetched ahead may be out of date (before and after: a question
        // asked while the change was on its way may have the answer from before it)
        if (method != "GET") {
            // (one that only says what this device is doing changes nothing anybody asks for: pages fetched ahead stay)
            if (JUST_SAYS.any { key.startsWith(it) } || "/PlaybackInfo" in key) return fetch(method, url, body)
            forget()
            return try { fetch(method, url, body) } finally { forget() }
        }
        else if (answers == null) early[key]?.takeIf { nowMs() < it.first }?.let { return it.second }
        // the server's small settings answers, asked by several parts at once as the app starts and pages open (the
        // branding note 5 times, the shared notes 4, who's signed in twice at once): the same answer for a few seconds
        val short = method == "GET" && answers == null && BRIEF.any { key.startsWith(it) }
        if (short) {
            brief[key]?.takeIf { nowMs() < it.first }?.let { return it.second }
            // asked twice at the same moment: one question, both get its answer (not one from before a change)
            val since = changes.get(); val asking = "$since $key"
            val job = briefAsking.computeIfAbsent(asking) { briefScope.async(start = kotlinx.coroutines.CoroutineStart.LAZY) { fetch(method, url, body) } }
            if (job.start()) job.invokeOnCompletion { briefAsking.remove(asking, job) }
            return job.await().also { if (changes.get() == since) brief[key] = nowMs() + 15_000 to it }
        }
        return fetch(method, url, body).also { answers?.saved?.set(key, it) }
    }
    private val JUST_SAYS = listOf("/Sessions/Viewing", "/Sessions/Playing/Progress", "/Sessions/Playing/Ping", "/Sessions/Capabilities", "/SyncPlay/")
    @Volatile private var keptFor = ""
    /** Goes up with every change sent to the server: an answer asked for before it is never kept after it. */
    private val changes = app.sykino.sys.Counter()
    private fun forget() { changes.up(); early.clear(); brief.clear() }
    private val briefAsking = ConcurrentMap<String, kotlinx.coroutines.Deferred<String>>()
    private val briefScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.IO)

    /** Answers to [BRIEF] questions, each with when it stops being used; any change sent to the server empties it. */
    private val brief = ConcurrentMap<String, Pair<Long, String>>()

    /** Answers fetched ahead ([ahead]), each with when it stops being used. */
    private val early = ConcurrentMap<String, Pair<Long, String>>()

    /** Runs [block], keeping the server's answers to it for [forMs], so the page that asks the same soon after has them at once. */
    suspend fun <T> ahead(forMs: Long, block: suspend () -> T): T? {
        if (early.size > 300) { val now = nowMs(); early.removeIf { it.value.first < now } }
        val got = Answers(ConcurrentMap(), reuse = false)
        val since = changes.get()
        val result = runCatching { withContext(got) { block() } }.getOrNull()
        val until = nowMs() + forMs
        if (changes.get() == since) got.saved.forEach { (k, v) -> early[k] = until to v }
        return result
    }

    /**
     * A film or show's page asked for before it's opened (the mouse on its tile, a finger down on it, the remote on
     * it), so it's all there when it opens: its details and, for a series, its seasons, next episode and its season.
     */
    suspend fun ahead(item: Item) {
        ahead(30_000) {
            coroutineScope {
                launch { runCatching { item(item.id) } }
                launch { runCatching { cachedFranchises() } }
                if (item.type == "Series") {
                    val next = async { runCatching { playable(item) }.getOrNull() }
                    val all = runCatching { seasons(item.id) }.getOrDefault(emptyList())
                    (all.firstOrNull { it.id == next.await()?.seasonId } ?: all.firstOrNull())?.let { runCatching { episodes(item.id, it.id) } }
                }
            }
        }
    }

    /** What [ahead] fetched for [item]'s page, if it's all there: the page then opens whole, without waiting a frame. */
    fun fetchedAhead(item: Item): AheadPage? {
        val now = nowMs()
        // (read here: the screen's thread waits for this either way, and handing each answer to the shared threads
        // made it wait behind whatever they were busy with, a whole library being read, say)
        val kept = Answers(ConcurrentMap(early.filterValues { now < it.first }.mapValues { it.value.second }), reuse = true, here = true)
        if (kept.saved.isEmpty()) return null
        // answered from what's kept only (never the server), so this takes no time
        return runCatching {
            kotlinx.coroutines.runBlocking(kept) {
                val full = item(item.id) ?: return@runBlocking null
                val owner = "${session.serverUrl}|${session.userId}"
                val sets = franchiseCache?.takeIf { it.first == owner && now - it.second < 10 * 60_000 }?.third
                    ?.filter { f -> f.films.any { it.id == item.id } } ?: return@runBlocking null
                if (item.type != "Series") return@runBlocking AheadPage(full, null, emptyList(), null, null, sets)
                val next = playable(item)
                val all = seasons(item.id)
                val pick = all.firstOrNull { it.id == next?.seasonId } ?: all.firstOrNull()
                AheadPage(full, next, all, pick, pick?.let { episodes(item.id, it.id) }, sets)
            }
        }.getOrNull()
    }

    /** Reads the film series ahead (the whole film list, the slow part of a film's first page), quietly. */
    suspend fun warmFranchises() { cachedFranchises() }

    private suspend fun fetch(method: String, url: String, body: JSONObject?): String = withContext(Dispatchers.IO) {
        // only questions stop with the page that asked; a change (marked watched, a stop reported) is always sent
        // through, even when the page that made it has just closed (Http does both)
        val t0 = if (NET_LOG) nanoTime() else 0L
        val res = http.send(method, url, mapOf("Authorization" to authHeader(withToken = ownServer(url))), body?.toString()?.encodeToByteArray())
        val code = res.code
        val text = res.text
        if (NET_LOG) app.sykino.sys.logError("jb-net $method ${url.removePrefix(session.serverUrl).substringBefore("&api_key")} ${(nanoTime() - t0) / 1_000_000} ms ${text.length} B")
        if ((code == 403 || code == 401) && session.signedIn && ownServer(url)) {
            if (code == 401) notKnown = true
            if (code == 401 || !session.isAdmin) maybeShutOut.tryEmit(Unit)
        }
        if (code !in 200..299) throw ApiException(code, "HTTP $code")
        text
    }

    /** Sends a picture's bytes as the item's image (Jellyfin wants them base64 in the body, the type in the header). */
    internal suspend fun uploadImage(path: String, bytes: ByteArray, contentType: String) = withContext(Dispatchers.IO) {
        val url = session.serverUrl + path
        @OptIn(kotlin.io.encoding.ExperimentalEncodingApi::class)
        val res = http.send("POST", url, mapOf("Authorization" to authHeader(withToken = ownServer(url))),
            kotlin.io.encoding.Base64.encode(bytes).encodeToByteArray(), contentType)
        if (!res.isSuccessful) throw ApiException(res.code, "HTTP ${res.code}")
    }

    // an answer is read into data off the drawing thread: a big one (a page of films, a whole library) parsed there
    // held up the screen while Home or a list loaded, most on a TV or a weaker phone
    internal suspend fun getObj(path: String) = call("GET", session.serverUrl + path).let { parsing { JSONObject(it) } }

    private suspend inline fun <T> parsing(crossinline read: () -> T): T =
        if (kotlinx.coroutines.currentCoroutineContext()[Answers]?.here == true) read() else withContext(Dispatchers.Default) { read() }

    /** [getObj] on a particular address (a server found but not connected to). */
    private suspend fun getObjAt(address: String, path: String) = call("GET", address.trimEnd('/') + path).let { parsing { JSONObject(it) } }

    private val policyLock = kotlinx.coroutines.sync.Mutex()

    /**
     * Changes [userId]'s policy (admins only: the server refuses anyone else), read and saved whole. One
     * change at a time, so two made together (two switches flipped quickly) never save over each other.
     */
    internal suspend fun changePolicy(userId: String, change: (JSONObject) -> Unit) {
        policyLock.withLock {
            val policy = getObj("/Users/$userId").getJSONObject("Policy")
            change(policy)
            post("/Users/$userId/Policy", policy)
        }
        // an age limit may have come or gone
        runCatching { shareKids() }
    }

    /** Children's profiles as shared on the server ([shareKids]); readable before signing in. Null when it couldn't be read. */
    internal suspend fun sharedKids(): Set<String>? = runCatching {
        KIDS_MARK.find(getObj("/Branding/Configuration").optString("CustomCss"))?.groupValues?.get(1)
            ?.split(' ')?.filter { it.isNotBlank() }?.toSet().orEmpty()
    }.getOrNull()

    /**
     * An admin's Sykino shares which profiles are children's (those with an age limit, Jellyfin's own rule, not a
     * name), so every device gives them the children's face and puts them last, before anyone signs in. Kept in
     * Jellyfin's custom CSS as a comment, like [shareTailscale].
     */
    suspend fun shareKids() {
        if (!session.signedIn || !session.isAdmin) return
        val ids = getArr("/Users").objects()
            .filter { u -> u.optJSONObject("Policy")?.let { it.has("MaxParentalRating") && !it.isNull("MaxParentalRating") } == true }
            .map { it.optString("Id") }.sorted()
        KidProfiles.ids = ids.toSet()
        val config = getObj("/System/Configuration/branding")
        val css = config.optString("CustomCss")
        if (KIDS_MARK.find(css)?.groupValues?.get(1)?.split(' ')?.filter { it.isNotBlank() }?.sorted() == ids) return
        if (ids.isEmpty() && KIDS_MARK.find(css) == null) return
        val rest = css.replace(KIDS_MARK, "").trim()
        config.put("CustomCss", listOfNotNull(rest.ifEmpty { null }, ids.takeIf { it.isNotEmpty() }?.let { "/* sykino-kids: ${it.joinToString(" ")} */" }).joinToString("\n"))
        post("/System/Configuration/branding", config)
    }
    internal suspend fun delete(path: String) = call("DELETE", session.serverUrl + path)
    internal suspend fun getArr(path: String) = call("GET", session.serverUrl + path).let { parsing { JSONArray(it) } }
    internal suspend fun getText(path: String) = call("GET", session.serverUrl + path)

    /**
     * Every film and show with its story, cast and genres, kept a few minutes for story search; for one
     * server and profile only ("server|user"), so another profile on this device never searches its films.
     */
    internal var storyCache: Triple<String, Long, List<Item>>? = null
    internal suspend fun post(path: String, body: JSONObject) = call("POST", session.serverUrl + path, body)

    // --- server & sign-in -------------------------------------------------------

    /** "192.168.1.50" -> "http://192.168.1.50:8096" */
    fun normalize(input: String): String {
        var a = input.trim().trimEnd('/')
        if (a.isEmpty()) return ""
        val hadScheme = Regex("^https?://", RegexOption.IGNORE_CASE).containsMatchIn(a)
        if (!hadScheme) a = "http://$a"
        val host = a.substringAfter("://").substringBefore("/")
        if (!hadScheme && !host.contains(":")) a = a.replaceFirst(host, "$host:8096")
        return a.replace(Regex("/web(/.*)?$"), "")
    }

    private var knownVersion: Pair<String, List<Int>>? = null

    /** Whether the connected server is Jellyfin [major].[minor] or newer (asked once per server; false if it can't tell). */
    suspend fun serverAtLeast(major: Int, minor: Int): Boolean {
        val url = session.serverUrl
        val v = knownVersion?.takeIf { it.first == url }?.second
            ?: probe(url)?.version?.split('.')?.mapNotNull { it.toIntOrNull() }?.takeIf { it.isNotEmpty() }?.also { knownVersion = url to it }
            ?: return false
        return compareValues(v.getOrElse(0) { 0 } * 1000 + v.getOrElse(1) { 0 }, major * 1000 + minor) >= 0
    }

    suspend fun probe(address: String): ServerInfo? {
        val url = normalize(address)
        if (url.isEmpty()) return null
        return try {
            val o = JSONObject(call("GET", "$url/System/Info/Public"))
            if (!o.optString("ProductName").contains("Jellyfin")) null
            else ServerInfo(o.optString("Id"), o.optString("ServerName"), url, o.optString("Version"),
                setUp = o.optBoolean("StartupWizardCompleted", true))
        } catch (e: Exception) {
            null
        }
    }

    /**
     * The server at an address someone typed, tried the ways people's servers are reached: "192.168.1.5" is Jellyfin's
     * own port, "films.example.com" is usually behind https. The likeliest that answers within a moment.
     */
    suspend fun probeTyped(input: String): ServerInfo? = coroutineScope {
        val ways = typedAddresses(input)
        if (ways.size < 2) return@coroutineScope ways.firstOrNull()?.let { probe(it) }
        val asked = ways.map { async { probe(it) } }
        var since = 0L
        var best: ServerInfo? = null
        while (true) {
            // the first in the list that answers, once those before it have had their chance
            val i = asked.indexOfFirst { it.isCompleted && it.getCompletedOrNull() != null }
            if (i >= 0) {
                best = asked[i].getCompletedOrNull()
                if (since == 0L) since = nowMs()
                if (asked.take(i).all { it.isCompleted } || nowMs() - since > 2500) break
            } else if (asked.all { it.isCompleted }) break
            kotlinx.coroutines.delay(30)
        }
        asked.forEach { it.cancel() }
        best
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private fun <T> kotlinx.coroutines.Deferred<T>.getCompletedOrNull(): T? = if (isCompleted && !isCancelled) runCatching { getCompleted() }.getOrNull() else null

    /** Where a typed address may lead, likeliest first (see [probeTyped]). */
    internal fun typedAddresses(input: String): List<String> {
        val url = normalize(input)
        if (url.isEmpty()) return emptyList()
        val scheme = Regex("^(https?)://", RegexOption.IGNORE_CASE).find(input.trim())?.groupValues?.get(1)?.lowercase()
        val rest = url.substringAfter("://")
        val at = rest.substringBefore('/'); val path = rest.removePrefix(at)
        val typedPort = ':' in input.trim().substringAfter("://").substringBefore('/')
        val host = if (typedPort) at else at.removeSuffix(":8096")
        return when {
            typedPort -> if (scheme != null) listOf(url) else listOf(url, "https://$at$path")
            // http that a server sends on to https: signing in only works straight at the https address
            scheme == "http" -> listOf("https://$host$path", url, "http://$host:8096$path")
            scheme == "https" -> listOf(url, "https://$host:8920$path")
            else -> listOf(url, "https://$host$path", "https://$host:8920$path", "http://$host$path")
        }
    }

    /** Switches to the best known address that answers, home network first. True if it changed. */
    suspend fun pickAddress(): Boolean = coroutineScope {
        val id = session.serverId.ifEmpty { return@coroutineScope false }
        val all = (listOf(session.serverUrl) + session.addresses(id)).filter { it.isNotEmpty() }.distinct()
        if (all.size < 2) return@coroutineScope false
        // chosen by hand and still answering: leave it
        if (session.manualAddress && quickProbe(session.serverUrl)?.id == id) return@coroutineScope false
        val answers = all.map { a -> async { a to (quickProbe(a)?.id == id) } }.awaitAll().filter { it.second }.map { it.first }
        // Docker's own address for it only when there's no other at home: it's another one after each restart
        val best = answers.minByOrNull { if (inDocker(it)) 1 else if (isHomeNetwork(it)) 0 else 2 } ?: return@coroutineScope false
        if (best == session.serverUrl) return@coroutineScope false
        session.useAddress(best)
        session.manualAddress = false
        true
    }

    /** On a Docker network of this very PC: the container's own address, which nothing else reaches and changes by itself. */
    private fun inDocker(url: String) = Discovery.whereIs(url) == "Docker"

    /**
     * The saved addresses of the server [id] that no longer lead to it: the router gave it a new one, or it's one
     * Docker used for a while. Only while it answers at home, and only ones from that same network (or Docker's), so
     * a Tailscale address or another home's stays.
     */
    suspend fun tidyAddresses(id: String) {
        val all = session.addresses(id)
        if (id.isEmpty() || all.size < 2) return
        val answers = coroutineScope { all.map { a -> async { a to (quickProbe(a)?.id == id) } }.awaitAll() }.filter { it.second }.map { it.first }
        val home = answers.filter { isHomeNetwork(it) && !inDocker(it) && urlHost(it)?.startsWith("127.") != true }
        if (home.isEmpty()) return
        fun net(url: String) = urlHost(url)?.takeIf { h -> h.split('.').let { p -> p.size == 4 && p.all { it.toIntOrNull() != null } } }?.substringBeforeLast('.')
        val nets = home.mapNotNull(::net).toSet()
        session.dropAddresses(id, all.filter { inDocker(it) || it !in answers && net(it) in nets }.toSet(), home.first())
    }

    private val quick by lazy { Http(connectMs = 2_000, readMs = 3_000) }

    private suspend fun quickProbe(url: String): ServerInfo? = withContext(Dispatchers.IO) {
        try {
            quick.get(url.trimEnd('/') + "/System/Info/Public").let { res ->
                if (!res.isSuccessful) null
                else JSONObject(res.text).let { ServerInfo(it.optString("Id"), it.optString("ServerName"), url) }
            }
        } catch (_: Exception) { null }
    }

    /** Is this address answering right now (a quick check for the online dots)? */
    suspend fun status(url: String): ServerInfo? = quickProbe(url)

    enum class Connect { Unreachable, SameServer, NewServer }

    /** Connects to exactly this address (a pinned server). */
    suspend fun connectTo(s: ServerInfo): Connect {
        val info = quickProbe(s.address) ?: probe(s.address) ?: return Connect.Unreachable
        return if (info.id.isNotEmpty() && info.id == session.serverId) {
            session.useAddress(s.address)
            session.manualAddress = true
            Connect.SameServer
        } else {
            session.setServer(s.address, info.name.ifEmpty { s.name }, info.id)
            session.manualAddress = true
            Connect.NewServer
        }
    }

    /**
     * Learns the server's Tailscale addresses and keeps them as more addresses of this server, so the
     * app switches to them away from home (switching checks it's the same server). They come from the
     * server itself, saved there by an admin's Sykino ([shareTailscale]); a server without them is tried
     * under its own name, which Tailscale's DNS knows when Jellyfin is named after its machine.
     */
    suspend fun learnTailscale() {
        val id = session.serverId.ifEmpty { return }
        // an admin's device: notes left in the public CSS by older versions move into everyone's own settings
        runCatching { tidySharedNotes() }
        runCatching { shareTailscale() }
        runCatching { learnRuns() }
        val saved = savedTailscale()
        saved.forEach { session.addAddress(id, it) }
        if (saved.isNotEmpty()) return
        val guess = session.serverName.lowercase().takeIf { Regex("[a-z0-9][a-z0-9-]{0,62}").matches(it) } ?: return
        for (url in listOf("http://$guess:8096", "https://$guess:8920")) {
            if (url in session.addresses(id)) return
            if (quickProbe(url)?.id == id) { session.addAddress(id, url); return }
        }
    }

    /**
     * How the server runs ("docker"), saved in the server by an admin's Sykino like the Tailscale addresses, because
     * an address can't tell: a container and a program on the same PC answer on the same home address. Reads it
     * into [ServerBrands] for the labels, and, signed in as an admin, works it out and saves it for the others.
     */
    suspend fun learnRuns(address: String = session.serverUrl, id: String = session.serverId) {
        if (id.isEmpty()) return
        val saved = runCatching {
            RUNS_MARK.find(getObjAt(address, "/Branding/Configuration").optString("CustomCss"))?.groupValues?.get(1)
        }.getOrNull()
        // a server reached while it was unreachable says nothing: only an answer changes what's known
        if (address == session.serverUrl && session.signedIn && session.isAdmin) runCatching {
            // Jellyfin's Docker images keep everything under /config
            val docker = getObj("/System/Info").optString("ProgramDataPath").startsWith("/config")
            val want = if (docker) "docker" else null
            if (want != saved) {
                val config = getObj("/System/Configuration/branding")
                val rest = config.optString("CustomCss").replace(RUNS_MARK, "").trim()
                config.put("CustomCss", listOfNotNull(rest.ifEmpty { null }, want?.let { "/* sykino-runs: $it */" }).joinToString("\n"))
                post("/System/Configuration/branding", config)
            }
            ServerBrands.set(id, want)
            return
        }
        if (saved != null || runCatching { getObjAt(address, "/Branding/Configuration") }.isSuccess) ServerBrands.set(id, saved)
    }

    /** The server's saved Tailscale addresses (from this profile's own settings; the old public note on an untidied server), or none. */
    internal suspend fun savedTailscale(): List<String> = runCatching {
        (sharedNote(SharedNote.TAILSCALE) ?: TAILSCALE_MARK.find(getObj("/Branding/Configuration").optString("CustomCss"))?.groupValues?.get(1))
            ?.split(' ')?.filter { it.startsWith("http") && isTailscale(it) }.orEmpty()
    }.getOrDefault(emptyList())

    /**
     * An admin's Sykino saves the server's Tailscale addresses in the server, for every other device to
     * find: on the server's own PC it reads them from Tailscale itself (and keeps them current); anywhere
     * else it shares the ones typed in by hand, if the server has none yet. They go into every profile's own
     * settings on the server ([shareNotes]), never into anything the server shows without signing in.
     */
    internal suspend fun shareTailscale() {
        val id = session.serverId.ifEmpty { return }
        if (!session.signedIn || !session.isAdmin) return
        val port = runCatching { webAddress(session.serverUrl).port }.getOrNull()?.takeIf { it > 0 } ?: 8096
        val onThisPc = quickProbe("http://127.0.0.1:$port")?.id == id
        val saved = savedTailscale()
        val urls = if (onThisPc) withContext(Dispatchers.IO) { Discovery.ownTailscale() }.map { "http://$it:$port" }
            else if (saved.isEmpty()) session.addresses(id).filter { isTailscale(it) }
            else return
        if (urls.isEmpty() || urls == saved) return
        shareNotes(mapOf(SharedNote.TAILSCALE to urls.joinToString(" ")))
    }

    /**
     * A server on this very PC, used by its home-network address (the one the TV and phones find, e.g.
     * http://192.168.1.20:8096) instead of 127.0.0.1, which stays as a spare for when the network's off.
     * The address, or null when the server doesn't answer on one.
     */
    suspend fun adoptHomeAddress(): String? {
        val id = session.serverId.ifEmpty { return null }
        val here = session.serverUrl
        val port = runCatching { webAddress(here).port }.getOrNull()?.takeIf { it > 0 } ?: 8096
        for (a in Discovery.homeAddresses()) {
            val url = "http://${a.ip}:$port"
            if (quickProbe(url)?.id == id) {
                session.addAddress(id, here)
                session.useAddress(url)
                return url
            }
        }
        return null
    }

    /**
     * The server's home-network address changed (the router gave it a new one) while a Tailscale address still
     * answers: without this, Sykino sits on Tailscale and never looks at home again. When no home address in the
     * list answers, the server is looked for on this network (and on this PC's own network), and what's found
     * is added, so [pickAddress] can choose it.
     */
    suspend fun learnHomeAddress() {
        val id = session.serverId.ifEmpty { return }
        val known = (listOf(session.serverUrl) + session.addresses(id)).filter(::isHomeNetwork).distinct()
        if (known.map { a -> kotlinx.coroutines.coroutineScope { async { quickProbe(a)?.id == id } } }.awaitAll().any { it }) return
        val port = runCatching { webAddress(session.serverUrl).port }.getOrNull()?.takeIf { it > 0 } ?: 8096
        val here = if (quickProbe("http://127.0.0.1:$port")?.id == id)
            withContext(Dispatchers.IO) { Discovery.homeAddresses() }.map { "http://${it.ip}:$port" } else emptyList()
        val found = (here + Discovery.search({ null }, 1500).filter { it.id == id }.map { it.address })
            .filter { isHomeNetwork(it) && it !in known }.firstOrNull { quickProbe(it)?.id == id } ?: return
        session.addAddress(id, found)
    }

    /** The saved address stopped answering: find the same server (by id) on the network. True if it moved. */
    suspend fun refindServer(multicastLock: () -> AutoCloseable?): Boolean {
        if (pickAddress()) return true
        val here = probe(session.serverUrl)
        if (here != null) {
            if (session.serverId.isEmpty()) session.setServer(session.serverUrl, here.name, here.id)
            return false
        }
        val id = session.serverId.ifEmpty { return false }
        val found = findServers(multicastLock).firstOrNull { it.id == id } ?: return false
        session.setServer(found.address, found.name, found.id)
        return true
    }

    /** Reachable servers: recent ones, broadcast replies, and a port scan (Docker ignores broadcasts). */
    suspend fun findServers(multicastLock: () -> AutoCloseable?): List<ServerInfo> = coroutineScope {
        // every address a known server has (home, Tailscale…), so it's found wherever you are
        val known = session.recentServers.flatMap { r -> listOf(r.address) + session.addresses(r.id) }.distinct()
        val recent = known.map { a -> async { probe(a) } }
        val broadcast = async { Discovery.search(multicastLock).map { async { probe(it.address) ?: nextTo(it) } }.awaitAll().filterNotNull() }
        val scanned = async { Discovery.scan().map { async { probe(it) } }.awaitAll().filterNotNull() }
        // one entry per server, under its quickest address; the others are kept for switching
        val found = recent.awaitAll().filterNotNull().mapIndexed { i, s -> s.copy(lastUsed = i == 0) } + broadcast.await() + scanned.await()
        val order = listOf("Docker", "Virtual machine", "Home", "Tailscale", "Internet")
        // how each runs, as its admin's Sykino saved it, so it can be labelled
        found.filter { it.id.isNotEmpty() }.distinctBy { it.id }.map { f -> async { runCatching { learnRuns(f.address, f.id) } } }.awaitAll()
        found.distinctBy { it.address }.groupBy { it.id.ifEmpty { it.address } }.values.map { all ->
            // on the server's own PC, Docker's address for it answers too: it says how it runs, but isn't one to keep
            // (it's another one after a restart), unless there's no other way in
            val (docker, others) = all.partition { inDocker(it.address) }
            if (docker.isNotEmpty()) ServerBrands.set(docker[0].id, "docker")
            val routes = others.ifEmpty { all }
            routes.forEach { r -> if (r.id.isNotEmpty()) session.addAddress(r.id, r.address) }
            routes.minWith(compareBy({ order.indexOf(it.where) }, { ipOrder(it.address) })).copy(lastUsed = all.any { it.lastUsed })
        }.sortedWith(compareBy({ !it.lastUsed }, { order.indexOf(it.where) }, { ipOrder(it.address) }))
    }

    /**
     * A server that answered the call but not at the address it gave (inside Docker it only knows its address in
     * there): looked for where the answer came from. Null when it isn't there either, rather than a server in the list
     * that can't be opened.
     */
    private suspend fun nextTo(s: ServerInfo): ServerInfo? {
        if (s.heardAt.isEmpty()) return null
        val port = runCatching { webAddress(s.address).port }.getOrNull()?.takeIf { it > 0 } ?: 8096
        return listOf(port, 8096).distinct().firstNotNullOfOrNull { probe("http://${s.heardAt}:$it")?.takeIf { p -> s.id.isEmpty() || p.id == s.id } }
    }

    suspend fun publicUsers(): List<PublicUser> = try {
        // which of them are children's, as an admin's Sykino shared it ([shareKids])
        sharedKids()?.let { KidProfiles.ids = it }
        getArr("/Users/Public").objects().map {
            PublicUser(it.getString("Id"), it.optString("Name"), it.optBoolean("HasPassword"), it.str("PrimaryImageTag"))
        }.onEach { session.markListed(it.name) }
    } catch (e: Exception) {
        emptyList()
    }

    /**
     * Whether [password] is [name]'s, asked as a device of its own (the same one would end the sign-in this app has) and
     * signed out again. Null when the server can't say right now.
     */
    suspend fun passwordRight(name: String, password: String): Boolean? = try {
        val me = authHeader(withToken = false).replace("DeviceId=\"${session.deviceId}\"", "DeviceId=\"${session.deviceId}-check\"")
        withContext(Dispatchers.IO) {
            val r = http.send("POST", session.serverUrl + "/Users/AuthenticateByName", mapOf("Authorization" to me),
                JSONObject().put("Username", name).put("Pw", password).toString().encodeToByteArray(), "application/json")
            when {
                r.code == 401 -> false
                r.code !in 200..299 -> null
                else -> {
                    val token = JSONObject(r.text).getString("AccessToken")
                    runCatching { http.send("POST", session.serverUrl + "/Sessions/Logout", mapOf("Authorization" to "$me, Token=\"$token\"")) }
                    true
                }
            }
        }
    } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { null }

    /** Returns null on success, or a message to show. */
    suspend fun login(name: String, password: String): String? = try {
        val o = JSONObject(post("/Users/AuthenticateByName", JSONObject().put("Username", name).put("Pw", password)))
        val user = o.getJSONObject("User")
        session.setUser(o.getString("AccessToken"), user.getString("Id"), user.optString("Name"))
        session.markAdmin(user.optJSONObject("Policy")?.optBoolean("IsAdministrator") ?: false)
        user.optJSONObject("Policy")?.let { session.rememberHours(name, Hours.from(it.optJSONArray("AccessSchedules")), it.optBoolean("IsDisabled")) }
        resting = null
        rememberFace(user.getString("Id"))
        // their Seerr session too, while the password is at hand (in the background: signing in never waits for it)
        if (password.isNotEmpty()) Requests.background.launch { Requests.signInQuietly(this@Jellyfin, name, password) }
        null
    } catch (e: ApiException) {
        when (e.status) {
            401 -> WRONG_SIGN_IN
            // paused by the admin, or outside the watching hours they set
            403 -> { rest(name, listed = learnHours(name) != null); "This profile can't watch right now. Your Administrator can tell you when 🙂" }
            else -> "Sign-in failed (${e.status})."
        }
    } catch (e: Exception) {
        "Can't reach the server."
    }

    /**
     * Signs in with a Quick Connect [secret] a phone said yes to, but only as [wanted] (the profile picked on this
     * screen): someone else's yes is let go again. Null when signed in, else what to tell them.
     */
    suspend fun signInWithQuickConnect(secret: String, wanted: String): String? = try {
        val o = JSONObject(post("/Users/AuthenticateWithQuickConnect", JSONObject().put("Secret", secret)))
        val user = o.getJSONObject("User")
        if (user.getString("Id") != wanted) {
            // a phone signed in as another profile: that sign-in isn't kept
            val token = o.getString("AccessToken")
            runCatching { withContext(Dispatchers.IO) {
                http.send("POST", session.serverUrl + "/Sessions/Logout", mapOf("Authorization" to authHeader(withToken = false) + ", Token=\"$token\""))
            } }
            "That was ${user.optString("Name").ifBlank { "another profile" }}'s phone. It has to be said yes to on the phone of the profile picked here."
        } else {
            session.setUser(o.getString("AccessToken"), user.getString("Id"), user.optString("Name"))
            session.markAdmin(user.optJSONObject("Policy")?.optBoolean("IsAdministrator") ?: false)
            user.optJSONObject("Policy")?.let { session.rememberHours(user.optString("Name"), Hours.from(it.optJSONArray("AccessSchedules")), it.optBoolean("IsDisabled")) }
            resting = null
            rememberFace(user.getString("Id"))
            null
        }
    } catch (e: Exception) {
        "Couldn't sign in. Try again."
    }

    /** Same face as in "Who's watching?": profiles by id, Kids aside, each gets its own slot. */
    private suspend fun rememberFace(userId: String) {
        val users = publicUsers()
        val slot = users.filterNot { KidProfiles.isKid(it.id, it.name) }.map { it.id }.sorted().indexOf(userId).coerceAtLeast(0)
        session.saveAvatar(slot, users.firstOrNull { it.id == userId }?.imageTag)
    }

    /**
     * Adds a profile to the server; only a signed-in admin can (Jellyfin refuses anyone else).
     * The new profile shows on the picker, can't administer or delete anything, and Kids gets
     * family ratings only. If its safety settings can't be saved, the profile is removed again.
     * Returns null on success, or what to tell the admin.
     */
    suspend fun addProfile(name: String, password: String, kids: Boolean): String? {
        nameProblem(name)?.let { return it }
        val user = try {
            JSONObject(post("/Users/New", JSONObject().put("Name", name).put("Password", password)))
        } catch (e: ApiException) {
            return when (e.status) {
                400 -> "\"$name\" is already a profile. Pick another name."
                401, 403 -> "Only an admin can add profiles."
                else -> "The server couldn't make the profile. Nothing was changed."
            }
        } catch (_: Exception) {
            return "Can't reach the server. Nothing was changed."
        }
        val id = user.getString("Id")
        val policy = (user.optJSONObject("Policy") ?: JSONObject())
            .put("IsHidden", false).put("IsAdministrator", false).put("IsDisabled", false)
            .put("EnableContentDeletion", false).put("EnableContentDeletionFromFolders", JSONArray())
            .put("EnableRemoteControlOfOtherUsers", false)
            .put("EnableCollectionManagement", false).put("EnableSubtitleManagement", false).put("EnableLyricManagement", false)
            .put("EnableLiveTvManagement", false)
            // no downloads until the admin allows them for this person (Server admin → People)
            .put("EnableContentDownloading", false)
        if (kids) policy.put("MaxParentalRating", 10).put("BlockUnratedItems", JSONArray(listOf("Movie", "Series", "Trailer")))
        return try {
            post("/Users/$id/Policy", policy)
            if (kids) runCatching { shareKids() }
            null
        } catch (_: Exception) {
            // never leave a profile behind without its safety settings
            runCatching { delete("/Users/$id") }
            "Couldn't finish setting up the profile. Nothing was changed."
        }
    }

    /**
     * This profile can't watch right now: [paused] by the admin, or outside its watching hours,
     * which open again at [opens] (when known). The app shows its rest screen over everything.
     */
    data class Rest(val name: String, val opens: kotlinx.datetime.LocalDateTime?, val paused: Boolean, val signedIn: Boolean,
                    /** Their watching hours, for the week shown on the screen (empty when not known). */
                    val hours: Hours = Hours(emptyMap()),
                    /** Outside its watching hours, but which hours this device hasn't seen yet. */
                    val hoursUnknown: Boolean = false,
                    /** Today's watching time is used up (its daily limit, see [DailyLimit]); [opens] is when it may watch again. */
                    val dayDone: Boolean = false)

    var resting by mutableStateOf<Rest?>(null)

    /** The server doesn't know this device's sign-in any more: back to "Who's watching?" (App), instead of pages that never load. */
    var signedOutThere by mutableStateOf(false)
    /** Something was just refused as not signed in; [checkRest] finds out why. */
    @Volatile private var notKnown = false

    /** The signed-in profile's daily limit, as this device keeps to it (null: none, or not known yet). See [DailyLimit]. */
    @Volatile internal var limit: LimitToday? = null
    /** Today's watching time just ran out while playing: the player closes (App), and the rest screen follows. */
    val dayOver = kotlinx.coroutines.flow.MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    /** A few minutes of today's watching time left: said once, over the player. */
    val limitNote = kotlinx.coroutines.flow.MutableSharedFlow<Int>(extraBufferCapacity = 1)
    private val watchLock = Any()
    private var unsentSec = 0L
    private var lastTick = 0L
    private var lastPaused = true
    private var lastSent = 0L

    /**
     * Counts what plays against the daily limit, from the player's reports (every few seconds while a film plays,
     * on every device): the time between two reports counts when the first one wasn't paused.
     */
    private fun countWatching(kind: Report, paused: Boolean): Boolean {
        val l = limit ?: return false
        if (session.isAdmin) return false
        val now = nowMs()
        var send: Boolean
        synced(watchLock) {
            if (kind != Report.Start && !lastPaused && lastTick > 0) {
                // a gap longer than a minute (the device slept, the report was late) isn't counted as watching
                val step = (now - lastTick) / 1000
                if (step in 1..60) { unsentSec += step; l.usedSec += step }
            }
            lastTick = if (kind == Report.Stop) 0 else now
            lastPaused = paused || kind == Report.Stop
            send = unsentSec > 0 && (kind == Report.Stop || now - lastSent > 60_000 || l.leftSec <= 0)
            if (send) lastSent = now
        }
        if (l.day == DailyLimit.today()) when {
            l.leftSec <= 0 -> dayOver.tryEmit(Unit)
            l.leftSec <= 5 * 60 && !l.warned -> { l.warned = true; limitNote.tryEmit(((l.leftSec + 59) / 60).toInt().coerceAtLeast(1)) }
        }
        // a new day began while watching: the rest monitor starts the count afresh
        else maybeShutOut.tryEmit(Unit)
        return send
    }

    /** What this device played and the server doesn't know of yet, added to the profile's count there. */
    private suspend fun sendWatched() {
        val s = synced(watchLock) { unsentSec.also { unsentSec = 0 } }
        if (s <= 0) return
        runCatching { DailyLimit.add(this, session.userId, s) }
            .onSuccess { total -> limit?.let { it.usedSec = maxOf(it.usedSec, total) } }
            .onFailure { synced(watchLock) { unsentSec += s } }
    }

    /**
     * The daily limit from the profile's policy (its blocked tags, [tags]) and today's count from the server: shows the
     * rest screen when today's time is used up. True when they may watch.
     */
    private suspend fun keepToLimit(tags: List<String>, hours: Hours): Boolean {
        val minutes = DailyLimit.of(tags)
        if (minutes == null) { limit = null; return true }
        val day = DailyLimit.today()
        val old = limit?.takeIf { it.day == day }
        val server = runCatching { DailyLimit.watched(this, session.userId, day) }.getOrNull()
        val unsent = synced(watchLock) { unsentSec }
        val used = maxOf((server ?: 0) + unsent, old?.usedSec ?: 0)
        val l = LimitToday(minutes, DailyLimit.more(tags, day), used, day).also { it.warned = old?.warned == true && it.leftSec <= 5 * 60 }
        limit = l
        if (l.leftSec > 0) return true
        val midnight = kotlinx.datetime.LocalDate.now().plusDays(1).atStartOfDay()
        val opens = if (hours.anyTime || hours.allowsAt(midnight)) midnight else hours.nextStart(midnight) ?: midnight
        resting = Rest(session.userName, opens, paused = false, signedIn = true, hours = hours, dayDone = true)
        return false
    }

    /** A request was refused (403, or 401): the rest monitor checks at once whether the profile is shut out. */
    val maybeShutOut = kotlinx.coroutines.flow.MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /**
     * Shows the rest screen. Signed in, the server says which it is: 403 outside the watching hours,
     * 401 paused ([status]). At sign-in both are a plain 403 ([status] null): then whether the profile is
     * on "Who's watching?" ([listed]) decides, as paused ones drop off it; failing that, what this device
     * last knew about the profile; knowing nothing, it says neither.
     */
    private fun rest(name: String, signedIn: Boolean = false, status: Int? = null, listed: Boolean? = null) {
        val (hours, cachedPause) = session.hoursOf(name) ?: (Hours(emptyMap()) to false)
        val now = kotlinx.datetime.LocalDateTime.now()
        val outside = !hours.anyTime && !hours.allowsAt(now)
        val paused = when {
            status == 401 -> true
            status == 403 || listed == true -> false
            listed == false && session.wasListed(name) -> true
            else -> cachedPause || (!outside && !hours.anyTime)
        }
        val known = paused || outside
        resting = Rest(name, if (!paused && outside) hours.nextStart(now) else null, paused = paused, signedIn = signedIn,
            hours = if (paused) Hours(emptyMap()) else hours, hoursUnknown = !known || (!paused && hours.anyTime))
    }

    /**
     * Whether the signed-in profile may watch right now (null when the server can't be reached):
     * keeps its hours up to date while it can, and shows or lifts the rest screen.
     */
    suspend fun checkRest(): Boolean? {
        if (!session.signedIn) { resting = null; limit = null; return true }
        if (session.isAdmin) {
            resting = null; limit = null
            // nothing keeps an admin from watching, but the server may not know this device's sign-in any more
            if (notKnown) try { getObj("/Users/Me"); notKnown = false } catch (e: ApiException) { if (e.status == 401) signedOutThere = true } catch (_: Exception) {}
            return true
        }
        // signed out (or someone else signed in) while the server was asked: its answer is about nobody here any more, and
        // read as this profile's it said "paused" to someone who'd only been asked to sign in again
        val token = session.token; val name = session.userName
        fun gone() = session.token != token
        return try {
            val policy = getObj("/Users/Me").optJSONObject("Policy") ?: JSONObject()
            if (gone()) return null
            val hours = Hours.from(policy.optJSONArray("AccessSchedules"))
            session.rememberHours(session.userName, hours, policy.optBoolean("IsDisabled"))
            // within the hours, but today's watching time may be used up
            if (!keepToLimit(policy.optJSONArray("BlockedTags").strings(), hours)) return false
            resting = null
            true
        } catch (e: ApiException) {
            // still on "Who's watching?" and not paused, but refused as unknown: the server forgot this device's sign-in (it
            // was put back from a backup, the password was changed, an admin removed the device). Signing in again is all it takes
            if (gone() || (e.status != 403 && e.status != 401)) return null
            val listed = learnHours(name)
            when {
                gone() -> null
                e.status == 401 && listed?.second == false -> { signedOutThere = true; null }
                else -> { rest(name, signedIn = true, status = e.status); false }
            }
        } catch (_: Exception) { null }
    }

    /**
     * A profile's watching hours and whether it's paused, from the public profile list ("Who's
     * watching?"), which the server shares without signing in; remembered for the rest screen.
     * Null when the profile isn't listed there (hidden, or paused) or the server can't be reached.
     */
    suspend fun learnHours(name: String): Pair<Hours, Boolean>? = runCatching {
        getArr("/Users/Public").objects().firstOrNull { it.optString("Name").equals(name, ignoreCase = true) }?.optJSONObject("Policy")
    }.getOrNull()?.let { p ->
        // admins are never held to hours
        val hours = if (p.optBoolean("IsAdministrator")) Hours(emptyMap()) else Hours.from(p.optJSONArray("AccessSchedules"))
        session.markListed(name)
        (hours to p.optBoolean("IsDisabled")).also { (h, paused) -> session.rememberHours(name, h, paused) }
    }

    /**
     * Before asking for a password: may [name] watch right now? When not (outside its hours, or
     * paused), the rest screen shows and this is true. Not knowing (not listed), it lets sign-in try.
     */
    suspend fun restsNow(name: String): Boolean {
        val (hours, paused) = learnHours(name) ?: return false
        if (!paused && hours.allowsAt(kotlinx.datetime.LocalDateTime.now())) return false
        rest(name, listed = true)
        return true
    }

    suspend fun logout() {
        try { post("/Sessions/Logout", JSONObject()) } catch (_: Exception) {}
        session.setUser("", "", "")
    }

    // --- library ----------------------------------------------------------------

    /**
     * How many films and shows this person sees, and the newest one: changes whenever one is added or deleted (on any
     * device, in Radarr, on the disk once Jellyfin noticed). Null when the server didn't answer.
     */
    /** Jellyfin's library scan is running now (admins only; false when it can't be seen). */
    suspend fun scanRunning(): Boolean = runCatching {
        getArr("/ScheduledTasks?isHidden=false").objects().any { it.optString("Key") == "RefreshLibrary" && it.optString("State") == "Running" }
    }.getOrDefault(false)

    /**
     * Asks Jellyfin to look at its folders (admins), unless it's looking already: asking again in the middle starts its
     * look over, and films it was half-way through (a 4K film takes minutes) lose their match and posters until the
     * next one gets that far.
     */
    suspend fun lookAtFolders() { if (!scanRunning()) post("/Library/Refresh", JSONObject()) }

    suspend fun libraryStamp(): String? = runCatching {
        val o = getObj("/Items?userId=${session.userId}&Recursive=true&IncludeItemTypes=Movie,Series&SortBy=DateCreated" +
            "&SortOrder=Descending&Limit=1&EnableImages=false&EnableUserData=false&EnableTotalRecordCount=true")
        "${o.optInt("TotalRecordCount")}|${o.optJSONArray("Items")?.optJSONObject(0)?.optString("Id").orEmpty()}"
    }.getOrNull()

    suspend fun homeRows(): List<HomeRow> = homeRowsOrNull().orEmpty()

    /**
     * The next episode of each show they're watching (Jellyfin's Next up, shows watched in the last [days]), for
     * Continue watching: placed by when they last watched the show, or by when the episode came onto the server when
     * that was after it ("New episode", so an ongoing show comes back to the front each week). A show back after a
     * long break (a new season months later) comes back too, as long as its next episode is new. A show taken off it
     * ([hideUpNext]) stays off until its next episode is one that came after that, or they watch it again.
     */
    private suspend fun upNext(u: String, f: String, days: Long = 60): List<Item> = coroutineScope {
        val now = kotlin.time.Clock.System.now()
        val ask = "/Shows/NextUp$u&enableRewatching=false&enableResumable=false&disableFirstEpisode=true&Fields=DateCreated,$f"
        fun usable(e: Item) = e.isEpisode && e.seriesId != null && !e.played
        val recent = async { itemsOf("$ask&Limit=16&nextUpDateCutoff=${now - kotlin.time.Duration.parse("${days}d")}").filter(::usable) }
        // shows not watched in that time whose next episode only just came (a new season after a long break)
        val back = async {
            val since = (now - kotlin.time.Duration.parse("30d")).toEpochMilliseconds()
            itemsOf("$ask&Limit=100").filter { usable(it) && it.added >= since }
        }
        val near = recent.await()
        val next = near + back.await().filter { b -> near.none { it.seriesId == b.seriesId } }.map { it.copy(upNext = true) }
        if (next.isEmpty()) return@coroutineScope emptyList()
        val hidden = hiddenUpNext()
        // when they last watched each show, from one list of the episodes they watched last (it was one question per
        // show, two dozen at each Home load for someone following many); only a show not in it is asked about alone
        val lastPlays = runCatching {
            itemsOf("/Items$u&Recursive=true&IncludeItemTypes=Episode&Filters=IsPlayed&SortBy=DatePlayed&SortOrder=Descending&EnableImages=false&EnableTotalRecordCount=false&Limit=$LAST_PLAYS")
        }.getOrNull()
        val lastByShow = HashMap<String, Long>().apply { lastPlays?.forEach { e -> e.seriesId?.let { id -> if (e.lastPlayed > (get(id) ?: 0L)) put(id, e.lastPlayed) } } }
        // the whole list came (fewer than asked for): a show missing from it was never watched
        val complete = lastPlays != null && lastPlays.size < LAST_PLAYS
        val gate = kotlinx.coroutines.sync.Semaphore(6)
        next.map { ep ->
            async {
                gate.withPermit {
                    val base = "/Items$u&ParentId=${ep.seriesId}&Recursive=true&IncludeItemTypes=Episode&EnableImages=false&Limit=1"
                    // when they last watched the show
                    val watched = lastByShow[ep.seriesId] ?: if (complete) 0L else
                        runCatching { itemsOf("$base&Filters=IsPlayed&SortBy=DatePlayed&SortOrder=Descending").firstOrNull()?.lastPlayed }
                        .getOrNull() ?: 0L
                    // taken off: back once the episode waiting for them came after that, or they watched more since
                    hidden[ep.seriesId]?.let { at -> if (ep.added <= at && watched <= at) return@withPermit null }
                    val new = watched > 0 && ep.added > watched
                    // (one from after a long break only counts when it's new to them)
                    if (ep.upNext && !new) return@withPermit null
                    ep.copy(upNext = true, newEpisode = new, upNextAt = if (new) ep.added else watched)
                }
            }
        }.awaitAll().filterNotNull()
    }

    /**
     * [homeRows], telling an empty server from one that couldn't be asked (null): Home then keeps what it shows and
     * tries again, instead of saying there are no films.
     */
    suspend fun homeRowsOrNull(): List<HomeRow>? = coroutineScope {
        val u = "?userId=${session.userId}"
        val f = "&Fields=$FIELDS&ImageTypeLimit=1&EnableImageTypes=Primary,Backdrop,Thumb,Logo"
        // Jellyfin's own Continue watching can leave out films in a collection (with movies grouped into
        // collections), though they keep their place: everything half watched, newest first, fills it in
        val resume = async {
            val listed = runCatching { itemsOf("/UserItems/Resume$u&Limit=24&MediaTypes=Video$f") }.getOrDefault(emptyList())
            val started = runCatching {
                itemsOf("/Items$u&Recursive=true&Filters=IsResumable&IncludeItemTypes=Movie,Episode,Video,MusicVideo" +
                    "&CollapseBoxSetItems=false&SortBy=DatePlayed&SortOrder=Descending&Limit=24$f")
            }.getOrDefault(emptyList())
            // what shows "Resume" on its page always shows here: a stop in the first minutes is only remembered on this
            // device (the server counts it as never started), so those are asked for by name
            val early = session.earlyStopIds().take(24).takeIf { it.isNotEmpty() }?.let { ids ->
                runCatching { itemsOf("/Items$u&Ids=${ids.joinToString(",")}&IncludeItemTypes=Movie,Episode,Video,MusicVideo$f") }.getOrDefault(emptyList())
            }.orEmpty().filter { it.resumable }
            val next = runCatching { upNext(u, f) }.getOrDefault(emptyList())
            mergeResume(early + started, listed, next).take(24)
        }
        val views = try { getObj("/UserViews$u").optJSONArray("Items").objects() }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            // the libraries themselves couldn't be read: the server isn't there (or let nothing through)
            catch (_: Exception) { resume.cancel(); return@coroutineScope null }
        val latest = views
            .filter { it.optString("CollectionType") in setOf("movies", "tvshows", "boxsets", "homevideos", "musicvideos") }
            .map { v ->
                async {
                    val items = try {
                        getArr("/Items/Latest$u&parentId=${v.getString("Id")}&Limit=24$f").objects().parsedOff()
                    } catch (_: Exception) { emptyList() }
                    val movies = v.optString("CollectionType") == "movies"
                    HomeRow(
                        (if (movies) "recent-" else "latest-") + v.getString("Id"),
                        when {
                            movies -> "Recently added"
                            // a series library: named after the series when it's all one ("New episodes · The Day of the Jackal")
                            v.optString("CollectionType") == "tvshows" ->
                                items.map { if (it.type == "Series") it.name else it.seriesName ?: it.name }.distinct().singleOrNull()
                                    ?.let { "New episodes · $it" } ?: "New shows & episodes"
                            else -> "New in " + v.optString("Name")
                        },
                        items,
                    )
                }
            }
        // what an admin's Leaving soon rules will take off the server, soonest first
        val leaving = async {
            runCatching {
                val days = LeavingSoon.shared(this@Jellyfin)
                if (days.isEmpty()) emptyList()
                else itemsOf("/Items$u&Ids=${days.entries.sortedBy { it.value }.take(48).joinToString(",") { it.key }}$f").sortedBy { days[it.id] }
            }.getOrDefault(emptyList())
        }
        // "Suggested for you": one row of films like the last film this profile watched (Jellyfin's own likeness of genre,
        // people and studio), without films they've already seen
        val because = async {
            runCatching {
                val last = itemsOf("/Items$u&Recursive=true&IncludeItemTypes=Movie&Filters=IsPlayed&SortBy=DatePlayed&SortOrder=Descending" +
                    "&Limit=1&EnableImages=false&EnableTotalRecordCount=false").firstOrNull() ?: return@runCatching emptyList()
                val films = itemsOf("/Items/${last.id}/Similar$u&Limit=30$f").filter { it.type == "Movie" && !it.played && it.id != last.id }.take(20)
                if (films.size < 3) emptyList() else listOf(HomeRow("because-similar", "Suggested for you", films))
            }.getOrDefault(emptyList())
        }
        val libs = latest.awaitAll()
        val recent = libs.filter { it.key.startsWith("recent-") }
        // with several film libraries, say which one
        val named = if (recent.size > 1) recent.map { r -> r.copy(title = "Recently added · " +
            views.first { v -> "recent-" + v.getString("Id") == r.key }.optString("Name")) } else recent
        // (Top new releases isn't among them: it's only ever Seerr's list, which Home adds itself)
        (listOf(HomeRow("resume", "Continue watching", resume.await())) + because.await() +
            named + libs.filter { it.key.startsWith("latest-") } + HomeRow("leaving", "Leaving soon · watch them to keep them", leaving.await()))
            .filter { it.items.isNotEmpty() }
    }

    /** Films and shows with a wide picture, in a new order each time, for a TV's screensaver (only what this profile may see). */
    suspend fun screensaverFilms(): List<Item> = itemsOf("/Items?userId=${session.userId}&Recursive=true&IncludeItemTypes=Movie,Series" +
        "&SortBy=Random&Limit=40&ImageTypes=Backdrop&Fields=Genres,ProductionYear&ImageTypeLimit=1&EnableImageTypes=Backdrop,Logo&EnableUserData=false")

    /** Caches family-friendly posters for the sign-in screen (kids see it first). */
    suspend fun refreshWallPosters() {
        val family = setOf("G", "PG", "TV-G", "TV-Y", "TV-Y7", "TV-Y7-FV", "TV-PG", "Approved")
        try {
            val items = getObj("/Items?userId=${session.userId}&Recursive=true&IncludeItemTypes=Movie,Series" +
                "&SortBy=Random&Limit=300&Fields=OfficialRating,ProductionYear&ImageTypes=Primary&EnableImageTypes=Primary&ImageTypeLimit=1")
                .optJSONArray("Items").objects()
            // enough for a big screen to show every film once; a film in two libraries counts once
            val urls = items
                .filter { it.optString("OfficialRating") in family }
                .distinctBy { it.optString("Name").lowercase() + "|" + it.optInt("ProductionYear") }
                .mapNotNull { o -> o.optJSONObject("ImageTags")?.str("Primary")?.let { image(o.getString("Id"), "Primary", 200, it) } }
                .take(100)
            if (urls.isNotEmpty()) session.saveWallPosters(urls)
        } catch (_: Exception) {
        }
    }

    // --- browsing -------------------------------------------------------------------

    /** The item as the server describes it, kept with a download so it shows offline. */
    suspend fun itemJson(id: String): JSONObject? = try {
        getObj("/Items/$id?userId=${session.userId}&Fields=$FIELDS,Genres,People,Studios,PremiereDate,CriticRating,ProductionLocations,OriginalTitle,Chapters,MediaSources")
    } catch (_: Exception) { null }

    /** Whether the admin lets this person download (Jellyfin's own "Allow downloads"). */
    suspend fun canDownload(): Boolean = try {
        getObj("/Users/${session.userId}").optJSONObject("Policy")?.optBoolean("EnableContentDownloading") == true
    } catch (_: Exception) { false }

    /** Watch progress made offline, sent once the server is reachable again. */
    suspend fun saveProgress(itemId: String, positionMs: Long, played: Boolean): Boolean = try {
        post("/UserItems/$itemId/UserData?userId=${session.userId}", JSONObject()
            .put("PlaybackPositionTicks", positionMs * 10_000).put("Played", played))
        true
    } catch (_: Exception) { false }

    suspend fun item(id: String): Item? = try {
        fromServer(getObj("/Items/$id?userId=${session.userId}&Fields=$FIELDS,Genres,People,Studios,PremiereDate,CriticRating,ProductionLocations,OriginalTitle,Chapters,MediaSources"))
            .let { if (it.isEpisode) it.copy(sources = it.sources.map { s -> s.copy(origin = origin(it)) }) else it }
    } catch (_: Exception) { null }

    private val origins = ConcurrentMap<String, List<String>>()

    /** The languages [item] was most likely made in; an episode asks its series (once). */
    suspend fun origin(item: Item): List<String> {
        val id = if (item.isEpisode) item.seriesId ?: return emptyList() else item.id
        if (!item.isEpisode && item.productionLocations.isNotEmpty()) return item.origin
        origins[id]?.let { return it }
        return try {
            Item.from(getObj("/Items/$id?userId=${session.userId}&Fields=ProductionLocations,OriginalTitle")).origin.also { origins[id] = it }
        } catch (_: Exception) { emptyList() }
    }

    /**
     * The person on this server who is [name] on TMDB ([tmdbId]): the one whose TMDB id matches, or else the only one by
     * that exact name. Null when the server knows no one by it (none of their films are here); throws when it can't be asked.
     */
    suspend fun findPerson(name: String, tmdbId: Int): Person? {
        val found = getObj("/Persons?userId=${session.userId}&searchTerm=${urlEncode(name)}&Fields=ProviderIds&Limit=20")
            .optJSONArray("Items").objects()
        fun plain(s: String) = stripAccents(s).trim().lowercase()
        val pick = found.firstOrNull { it.optJSONObject("ProviderIds")?.optString("Tmdb") == tmdbId.toString() }
            ?: found.filter { plain(it.optString("Name")) == plain(name) }.singleOrNull()
        return pick?.let { Person(it.optString("Id"), it.optString("Name"), null, "Actor", it.optJSONObject("ImageTags")?.optString("Primary")?.ifBlank { null }) }
    }

    /** Films and shows on this server that a person appears in. */
    suspend fun filmography(personId: String): List<Item> =
        itemsOf("/Items?userId=${session.userId}&PersonIds=$personId&Recursive=true&IncludeItemTypes=Movie,Series" +
            "&SortBy=PremiereDate,SortName&SortOrder=Descending&Fields=$FIELDS,ProviderIds,Genres,PremiereDate&EnableImageTypes=Primary,Backdrop,Thumb&ImageTypeLimit=1")

    /** What the server knows of a person: born and died ("1974-11-11"), birthplace, biography, TMDB id, followed as a favourite. */
    data class PersonFacts(val bio: String?, val born: String?, val died: String?, val birthplace: String?, val tmdbId: Int?, val favorite: Boolean)

    suspend fun personFacts(personId: String): PersonFacts? = try {
        getObj("/Items/$personId?userId=${session.userId}&Fields=Overview,ProviderIds,ProductionLocations,PremiereDate,EndDate").let { o ->
            PersonFacts(o.str("Overview"), o.str("PremiereDate")?.take(10), o.str("EndDate")?.take(10),
                o.optJSONArray("ProductionLocations").strings().firstOrNull(),
                o.optJSONObject("ProviderIds")?.str("Tmdb")?.toIntOrNull(), o.optJSONObject("UserData")?.optBoolean("IsFavorite") == true)
        }
    } catch (_: Exception) { null }

    /** Watched or not; every page shows it at once ([PlayedMarks]), and goes back if the server says no. */
    suspend fun setPlayed(item: Item, played: Boolean): Boolean {
        val was = PlayedMarks.marks[item.id]
        PlayedMarks.marks[item.id] = played
        return try {
            session.rememberEarlyStop(item.id, null)
            if (played) post("/UserPlayedItems/${item.id}?userId=${session.userId}", JSONObject())
            else delete("/UserPlayedItems/${item.id}?userId=${session.userId}")
            true
        } catch (_: Exception) {
            if (was == null) PlayedMarks.marks.remove(item.id) else PlayedMarks.marks[item.id] = was
            false
        }
    }

    /** Marks anything by its id (a person, say) a favourite or not. */
    suspend fun setFavoriteId(id: String, favorite: Boolean): Boolean = try {
        if (favorite) post("/UserFavoriteItems/$id?userId=${session.userId}", JSONObject())
        else delete("/UserFavoriteItems/$id?userId=${session.userId}")
        true
    } catch (_: Exception) { false }

    suspend fun setFavorite(item: Item, favorite: Boolean): Boolean = try {
        if (favorite) post("/UserFavoriteItems/${item.id}?userId=${session.userId}", JSONObject())
        else delete("/UserFavoriteItems/${item.id}?userId=${session.userId}")
        true
    } catch (_: Exception) { false }

    fun personImage(p: Person, width: Int): String? = p.imageTag?.let { image(p.id, "Primary", width, it) }

    fun chapterImage(itemId: String, index: Int, c: Chapter, width: Int): String? =
        c.imageTag?.let { "${session.serverUrl}/Items/$itemId/Images/Chapter/$index?maxWidth=${Pictures.step(width)}&tag=$it" }

    /** Films (or shows) the server finds like [id]: same genres, people and so on. */
    suspend fun similar(id: String, limit: Int = 12): List<Item> =
        itemsOf("/Items/$id/Similar?userId=${session.userId}&limit=$limit&Fields=$FIELDS&EnableImageTypes=Primary,Backdrop&ImageTypeLimit=1")

    suspend fun seasons(seriesId: String): List<Item> =
        itemsOf("/Shows/$seriesId/Seasons?userId=${session.userId}&Fields=$FIELDS")

    suspend fun episodes(seriesId: String, seasonId: String): List<Item> =
        itemsOf("/Shows/$seriesId/Episodes?userId=${session.userId}&seasonId=$seasonId&Fields=$FIELDS,DateCreated&EnableImageTypes=Primary,Thumb,Backdrop&ImageTypeLimit=1")

    /** One page of films/shows (types = "Movie", "Series" or both), optionally searched and filtered. Nothing when the server couldn't be asked. */
    suspend fun library(types: String, start: Int, filter: Filter = Filter(), term: String = "", limit: Int = 120, random: Boolean = false): Pair<List<Item>, Int> =
        libraryPage(types, start, filter, term, limit, random) ?: (emptyList<Item>() to 0)

    /**
     * [library], telling "the server has nothing (more)" from "the server couldn't be asked" (null): a long list being
     * scrolled must not take one lost answer for its end.
     */
    suspend fun libraryPage(types: String, start: Int, filter: Filter = Filter(), term: String = "", limit: Int = 120, random: Boolean = false): Pair<List<Item>, Int>? = try {
        val q = StringBuilder("/Items?userId=${session.userId}&Recursive=true&IncludeItemTypes=$types&SortBy=${if (random) "Random" else "SortName"}&SortOrder=Ascending" +
            "&Fields=$FIELDS,Genres,ProductionLocations,OriginalTitle&EnableImageTypes=Primary,Backdrop,Thumb,Logo&ImageTypeLimit=1")
        filtered(q, filter, term)
        q.append("&StartIndex=$start&Limit=$limit")
        val o = getObj(q.toString())
        val named = if (o.optInt("TotalRecordCount") == 0) nameAndYear(term) else null
        // nothing is called that: a name with its year after it ("nosferatu 1922")
        if (named != null && "&Years=" !in q) {
            val (name, year) = named
            val y = StringBuilder("/Items?userId=${session.userId}&Recursive=true&IncludeItemTypes=$types&SortBy=SortName&SortOrder=Ascending" +
                "&Fields=$FIELDS,Genres,ProductionLocations,OriginalTitle&EnableImageTypes=Primary,Backdrop,Thumb,Logo&ImageTypeLimit=1")
            filtered(y, filter, name)
            val of = getObj(y.append("&Years=$year&StartIndex=$start&Limit=$limit").toString())
            return of.optJSONArray("Items").objects().parsedOff() to of.optInt("TotalRecordCount")
        }
        o.optJSONArray("Items").objects().parsedOff() to o.optInt("TotalRecordCount")
    } catch (e: kotlinx.coroutines.CancellationException) { throw e
    } catch (_: Exception) { null }

    /**
     * Where [letter] starts in [libraryPage]'s A–Z list with the same filters: how many come before it (the server
     * compares sort names, which leave out a leading "The" or "A", as the list's order does). Null when it couldn't be asked.
     */
    suspend fun countBefore(types: String, filter: Filter, letter: Char): Int? = try {
        val q = StringBuilder("/Items?userId=${session.userId}&Recursive=true&IncludeItemTypes=$types&EnableImages=false&EnableUserData=false")
        filtered(q, filter, "")
        q.append("&NameLessThan=").append(letter.lowercaseChar()).append("&Limit=0")
        getObj(q.toString()).optInt("TotalRecordCount")
    } catch (e: kotlinx.coroutines.CancellationException) { throw e
    } catch (_: Exception) { null }

    /**
     * What this profile watched, the latest first ([types] "Movie", "Episode" or both), [limit] from [start], with how
     * many there are in all. Null when the server couldn't be asked. Things marked watched without being played come last.
     */
    suspend fun watchedPage(types: String, start: Int, limit: Int = 60): Pair<List<Item>, Int>? = try {
        val o = getObj("/Items?userId=${session.userId}&Recursive=true&IncludeItemTypes=$types&IsPlayed=true&SortBy=DatePlayed,SortName" +
            "&SortOrder=Descending,Ascending&Fields=$FIELDS&EnableImageTypes=Primary,Backdrop,Thumb&ImageTypeLimit=1&StartIndex=$start&Limit=$limit")
        o.optJSONArray("Items").objects().parsedOff() to o.optInt("TotalRecordCount")
    } catch (e: kotlinx.coroutines.CancellationException) { throw e
    } catch (_: Exception) { null }

    /**
     * Watched films and episodes matching [term], the latest first: by the film's or episode's own name, and every
     * watched episode of up to six shows with that name (the server's search looks at an episode's name, not its show's).
     */
    suspend fun watchedSearch(types: String, term: String): List<Item>? = coroutineScope {
        val enc = urlEncode(term.trim())
        val u = "userId=${session.userId}"
        val tail = "&IsPlayed=true&SortBy=DatePlayed&SortOrder=Descending&Fields=$FIELDS&EnableImageTypes=Primary,Backdrop,Thumb&ImageTypeLimit=1&Limit=300"
        val own = async { runCatching { itemsOf("/Items?$u&Recursive=true&IncludeItemTypes=$types&SearchTerm=$enc$tail") }.getOrNull() }
        val shows = async {
            if (!types.contains("Episode")) return@async emptyList<Item>()
            val found = runCatching { itemsOf("/Items?$u&Recursive=true&IncludeItemTypes=Series&SearchTerm=$enc&EnableImages=false&Limit=6") }.getOrNull()
                ?: return@async null
            found.map { s -> async { runCatching { itemsOf("/Items?$u&ParentId=${s.id}&Recursive=true&IncludeItemTypes=Episode$tail") }.getOrDefault(emptyList()) } }
                .flatMap { it.await() }
        }
        val a = own.await(); val b = shows.await()
        if (a == null && b == null) null
        else (a.orEmpty() + b.orEmpty()).distinctBy { it.id }.sortedByDescending { it.lastPlayed }
    }

    /** The filters and search words [libraryPage] and [countBefore] share. */
    private fun filtered(q: StringBuilder, filter: Filter, term: String) {
        val enc = { v: String -> urlEncode(v) }
        if (term.isNotBlank()) q.append("&SearchTerm=").append(enc(term.trim()))
        filter.genre?.let { q.append("&Genres=").append(enc(it)) }
        filter.decade?.let { d ->
            val years = if (d == 0) (1900..1969) else (d..d + 9)
            q.append("&Years=").append(years.joinToString(","))
        }
        when (filter.rating) {
            Filter.Rating.Kids -> q.append("&MaxOfficialRating=PG")
            Filter.Rating.Teens -> q.append("&MaxOfficialRating=PG-13")
            Filter.Rating.Adults -> q.append("&MinOfficialRating=R")
            Filter.Rating.Any -> {}
        }
        if (filter.quality == Filter.Quality.UHD) q.append("&Is4K=true")
        if (filter.favorites) q.append("&IsFavorite=true")
        when (filter.watched) {
            Filter.Watched.Watched -> q.append("&IsPlayed=true")
            Filter.Watched.Unwatched -> q.append("&IsPlayed=false")
            Filter.Watched.Any -> {}
        }
    }

    /** Film series with 2+ films: Jellyfin collections plus TMDB series, named from the shared title. */
    suspend fun franchises(): List<Franchise> = franchisesOrNull().orEmpty()

    /** [franchises], or null when the server couldn't be asked (rather than none, which was then believed for ten minutes). */
    suspend fun franchisesOrNull(): List<Franchise>? = try { readFranchises() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { null }

    private suspend fun readFranchises(): List<Franchise> = coroutineScope {
        val u = "userId=${session.userId}"
        val img = "&EnableImageTypes=Primary,Backdrop,Thumb,Logo&ImageTypeLimit=1"
        val sets = async {
            itemsAt("/Items?$u&Recursive=true&IncludeItemTypes=BoxSet&Fields=ChildCount,ProviderIds$img")
        }
        val movies = async {
            itemsAt("/Items?$u&Recursive=true&IncludeItemTypes=Movie&Fields=ProviderIds,$FIELDS&SortBy=PremiereDate,ProductionYear$img")
        }
        val all = movies.await()
        // a few at a time: a big library has hundreds of collections, and asking for all at once swamps a small server
        val gate = kotlinx.coroutines.sync.Semaphore(6)
        val collections = sets.await().map { c ->
            async { gate.withPermit { Franchise("set-" + c.id, c.name, itemsOf("/Items?$u&ParentId=${c.id}&SortBy=PremiereDate,ProductionYear&Fields=$FIELDS$img"),
                collectionId = c.id, posterTag = c.imageTags["Primary"]) } }
        }.awaitAll().filter { it.films.size >= 2 }
        val covered = collections.flatMap { f -> f.films.map { it.id } }.toSet()
        val byTmdb = all.filter { it.tmdbCollection != null && it.id !in covered }.groupBy { it.tmdbCollection!! }
            .filterValues { it.size >= 2 }
            .map { (id, films) -> Franchise("tmdb-$id", seriesName(films.map { it.name }), films.sortedBy { it.year ?: 0 }) }
        (collections + byTmdb).sortedBy { it.name.lowercase() }
    }

    /** A random handful from the whole library (only what this profile may see), for the home banner. */
    suspend fun randomBackdrops(limit: Int = 30, types: String = "Movie,Series"): List<Item> =
        itemsOf("/Items?userId=${session.userId}&Recursive=true&IncludeItemTypes=$types&SortBy=Random&Limit=$limit" +
            "&ImageTypes=Backdrop&Fields=$FIELDS&EnableImageTypes=Primary,Backdrop,Thumb,Logo&ImageTypeLimit=1")

    /** [franchises] as [cachedFranchises] last read them, for one server and profile ("server|user"). */
    private var franchiseCache: Triple<String, Long, List<Franchise>>? = null

    /**
     * [franchises], kept for ten minutes: finding them reads the whole film list, so the next film, an episode,
     * Clarity starting the film again or another film's page don't read it all over again. Null when it can't be read.
     */
    private suspend fun cachedFranchises(): List<Franchise>? {
        val owner = "${session.serverUrl}|${session.userId}"
        return franchiseCache?.takeIf { it.first == owner && nowMs() - it.second < 10 * 60_000 }?.third
            ?: franchiseLock.withLock {
                // one reading at a time: Home's warm-up, a tile's look-ahead and the film page each started the whole
                // film list at once; the ones that waited take what the first one read
                franchiseCache?.takeIf { it.first == owner && nowMs() - it.second < 10 * 60_000 }?.third
                    // a library with no film series is kept too: it read the whole film list again on every film page
                    ?: (franchisesOrNull() ?: return null)
                        .also { franchiseCache = Triple(owner, nowMs(), it) }
            }
    }
    private val franchiseLock = kotlinx.coroutines.sync.Mutex()

    /** Every film series [item] is part of (a film can be in a few collections), for "Included in" on its page. */
    suspend fun franchisesWith(item: Item): List<Franchise> =
        cachedFranchises().orEmpty().filter { f -> f.films.any { it.id == item.id } }

    /** The film after [film] in its collection, in release order, however the film was started. */
    suspend fun nextFilm(film: Item): Item? {
        // a playlist playing: its next one, whatever it is
        PlayQueue.after(film.id)?.let { return it }
        if (film.type != "Movie") return null
        val films = cachedFranchises()?.firstOrNull { f -> f.films.any { it.id == film.id } }?.films ?: return null
        return films.getOrNull(films.indexOfFirst { it.id == film.id } + 1)
    }

    /** True when the server answers on the address in use (no switching to its other one). */
    suspend fun pings(): Boolean = pingMs() != null

    /** How long the server took to answer on the address in use, in milliseconds; null when it didn't. */
    suspend fun pingMs(): Long? = withContext(Dispatchers.IO) {
        try {
            val asked = kotlin.time.TimeSource.Monotonic.markNow()
            if (quick.get(session.serverUrl.trimEnd('/') + "/System/Ping").isSuccessful) asked.elapsedNow().inWholeMilliseconds else null
        } catch (_: Exception) { null }
    }

    /** True once the server answers again (after the network dropped). */
    suspend fun reachable(): Boolean {
        val ok = pings()
        // left home (or came back): the same server may answer on its other address
        return ok || pickAddress()
    }

    private fun seriesName(titles: List<String>): String {
        var prefix = titles.first()
        for (t in titles) while (!t.startsWith(prefix, ignoreCase = true)) prefix = prefix.dropLast(1)
        prefix = prefix.trimEnd(' ', ':', '-', '–', '(').trim()
        return if (prefix.length >= 3) prefix else titles.first()
    }

    data class ProfileInfo(
        val name: String, val admin: Boolean, val maxRating: Int?, val lastLogin: String?,
        val films: Int, val episodes: Int, val favorites: Int,
        val hours: Int = 0, val topGenre: String? = null,
        /** Genres by how many watched films have them, most first. */
        val genres: List<Pair<String, Int>> = emptyList(),
        /** "the 2010s": the decade most of the watched films are from. */
        val decade: String? = null,
        /** Films and episodes watched lately, newest first. */
        val recent: List<Item> = emptyList(),
        /** Plays by hour of day (local time, 0..23) and how many fell on a weekend. */
        val byHour: List<Int> = List(24) { 0 }, val weekendPlays: Int = 0, val plays: Int = 0,
        /** The day each watched film was last watched (Jellyfin keeps only the last time), for the graph over time. */
        val filmDays: List<kotlinx.datetime.LocalDate> = emptyList(),
        /** Their year in films (this year; in January still the one just gone). */
        val year: YearInFilms? = null,
        /** How many shows their latest watched episodes came from. */
        val shows: Int = 0,
    )

    /**
     * A year in films, from what the server keeps: each film's and episode's last time watched, how often, and whether
     * it's a favourite. [top]: up to five films, most watched first, each with a short line ("watched 3 times").
     */
    data class YearInFilms(
        val year: Int, val films: Int, val hours: Int, val episodes: Int, val shows: Int,
        val month: kotlinx.datetime.Month?, val monthFilms: Int, val genre: String?, val genreFilms: Int,
        val top: List<Pair<Item, String>>,
        /** The year is over (December, or January looking back): "in films" rather than "so far". */
        val complete: Boolean,
    )

    /** What the "View profile" page shows. */
    /** Rights can change on the server; checked again on every start. */
    suspend fun refreshAdmin() {
        try { session.markAdmin(getObj("/Users/${session.userId}").optJSONObject("Policy")?.optBoolean("IsAdministrator") ?: false) } catch (_: Exception) {}
    }

    /** The server's own admin pages, in the browser. */
    val dashboardUrl get() = session.serverUrl.trimEnd('/') + "/web/#/dashboard"

    suspend fun profileInfo(): ProfileInfo? = coroutineScope {
        val u = "userId=${session.userId}"
        suspend fun count(q: String) = try { getObj("/Items?$u&Recursive=true&Limit=0&$q").optInt("TotalRecordCount") } catch (_: Exception) { 0 }
        val me = async { try { getObj("/Users/${session.userId}") } catch (_: Exception) { null } }
        val films = async { count("IncludeItemTypes=Movie&IsPlayed=true") }
        val eps = async { count("IncludeItemTypes=Episode&IsPlayed=true") }
        val favs = async { count("IncludeItemTypes=Movie,Series&IsFavorite=true") }
        // every watched film: hours and the favourite genre (only what's counted: a big watched list with every film's
        // story and pictures came to megabytes on a phone, for a few numbers)
        val watchedRaw = async {
            try {
                getObj("/Items?$u&Recursive=true&IncludeItemTypes=Movie&IsPlayed=true&Fields=Genres&EnableImages=false")
                    .optJSONArray("Items").objects()
            } catch (_: Exception) { emptyList() }
        }
        val watched = async { watchedRaw.await().mapNotNull { runCatching { Item.from(it) }.getOrNull() } }
        // when things are watched (the hour and the day), and what was watched lately
        val history = async {
            try {
                getObj("/Items?$u&Recursive=true&IncludeItemTypes=Movie,Episode&IsPlayed=true&SortBy=DatePlayed&SortOrder=Descending&Limit=600" +
                    "&Fields=$FIELDS&EnableImageTypes=Primary,Backdrop,Thumb&ImageTypeLimit=1").optJSONArray("Items").objects()
            } catch (_: Exception) { emptyList() }
        }
        val o = me.await() ?: return@coroutineScope null
        val policy = o.optJSONObject("Policy")
        ProfileInfo(
            name = o.optString("Name"),
            admin = policy?.optBoolean("IsAdministrator") ?: false,
            maxRating = policy?.takeIf { it.has("MaxParentalRating") && !it.isNull("MaxParentalRating") }?.optInt("MaxParentalRating"),
            lastLogin = o.str("LastLoginDate")?.let { formatDate(it) },
            films = films.await(), episodes = eps.await(), favorites = favs.await(),
            hours = (watched.await().sumOf { it.runTimeTicks } / 36_000_000_000L).toInt(),
            topGenre = watched.await().flatMap { it.genres }.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key,
            genres = watched.await().flatMap { it.genres }.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.map { it.key to it.value },
            decade = watched.await().mapNotNull { it.year }.groupingBy { it / 10 * 10 }.eachCount().maxByOrNull { it.value }?.key?.let { "the ${it}s" },
            recent = history.await().mapNotNull { runCatching { Item.from(it) }.getOrNull() }.distinctBy { it.seriesId ?: it.id }.take(14),
            byHour = history.await().mapNotNull { localTime(it.optJSONObject("UserData")?.str("LastPlayedDate")) }
                .groupingBy { it.hour }.eachCount().let { m -> List(24) { h -> m[h] ?: 0 } },
            weekendPlays = history.await().mapNotNull { localTime(it.optJSONObject("UserData")?.str("LastPlayedDate")) }
                .count { it.dayOfWeek == kotlinx.datetime.DayOfWeek.SATURDAY || it.dayOfWeek == kotlinx.datetime.DayOfWeek.SUNDAY },
            plays = history.await().count { it.optJSONObject("UserData")?.str("LastPlayedDate") != null },
            filmDays = watchedRaw.await().mapNotNull { localTime(it.optJSONObject("UserData")?.str("LastPlayedDate"))?.toLocalDate() },
            year = runCatching { yearInFilms(watchedRaw.await(), history.await()) }.getOrNull(),
            shows = history.await().filter { it.optString("Type") == "Episode" }.mapNotNull { it.str("SeriesId") ?: it.str("SeriesName") }.distinct().size,
        )
    }

    /** [YearInFilms] from every watched film ([films], with genres) and the latest plays ([plays], films and episodes with pictures). */
    private fun yearInFilms(films: List<JSONObject>, plays: List<JSONObject>): YearInFilms? {
        val today = kotlinx.datetime.LocalDate.now()
        val year = if (today.monthValue == 1) today.year - 1 else today.year
        fun whenOf(o: JSONObject) = localTime(o.optJSONObject("UserData")?.str("LastPlayedDate"))
        val filmsThisYear = films.filter { whenOf(it)?.year == year }
        if (filmsThisYear.isEmpty()) return null
        val eps = plays.filter { it.optString("Type") == "Episode" && whenOf(it)?.year == year }
        val byMonth = filmsThisYear.mapNotNull { whenOf(it)?.month }.groupingBy { it }.eachCount().maxByOrNull { it.value }
        val genre = filmsThisYear.flatMap { it.optJSONArray("Genres").strings() }.groupingBy { it }.eachCount().maxByOrNull { it.value }
        val ticks = filmsThisYear.sumOf { it.optLong("RunTimeTicks") } + eps.sumOf { it.optLong("RunTimeTicks") }
        val top = plays.filter { it.optString("Type") == "Movie" && whenOf(it)?.year == year }
            .sortedWith(compareByDescending<JSONObject> { it.optJSONObject("UserData")?.optInt("PlayCount") ?: 0 }
                .thenByDescending { it.optJSONObject("UserData")?.optBoolean("IsFavorite") == true }
                .thenByDescending { it.optJSONObject("UserData")?.str("LastPlayedDate").orEmpty() })
            .take(5)
            .mapNotNull { o ->
                val item = runCatching { Item.from(o) }.getOrNull() ?: return@mapNotNull null
                val count = o.optJSONObject("UserData")?.optInt("PlayCount") ?: 0
                item to when {
                    count >= 3 -> "watched $count times"
                    count == 2 -> "watched twice"
                    o.optJSONObject("UserData")?.optBoolean("IsFavorite") == true -> "a favourite"
                    else -> "watched in " + (whenOf(o)?.month?.getDisplayName(app.sykino.sys.NameStyle.Full, app.sykino.client.ui.Words.language.code) ?: "")
                }
            }
        return YearInFilms(year, filmsThisYear.size, (ticks / 36_000_000_000L).toInt(), eps.size,
            eps.mapNotNull { it.str("SeriesId") ?: it.str("SeriesName") }.distinct().size,
            byMonth?.key, byMonth?.value ?: 0, genre?.key, genre?.value ?: 0, top,
            complete = today.year != year || today.monthValue == 12)
    }

    /** A Jellyfin date as this device's local date and time. */
    private fun localTime(iso: String?): kotlinx.datetime.LocalDateTime? = iso?.let {
        parseInstant(it)?.atZone(kotlinx.datetime.TimeZone.currentSystemDefault())
    }

    suspend fun genres(types: String): List<String> = try {
        getObj("/Genres?userId=${session.userId}&IncludeItemTypes=$types&Recursive=true&SortBy=SortName")
            .optJSONArray("Items").objects().map { it.optString("Name") }
    } catch (_: Exception) { emptyList() }

    /** Up to 10 genre rows (8+ films each), each film in one row only, short rows dropped. */
    suspend fun genreRows(): List<HomeRow> = genreRowsOrNull().orEmpty()

    /** [genreRows], or null when the server couldn't be asked. */
    suspend fun genreRowsOrNull(): List<HomeRow>? {
        // a random 1500 at most (600 on a low-memory device, see DeviceClass): the rows are a shuffled pick anyway, and a big library (10 000+ films) no longer
        // sends thousands of films with their stories each time Home loads (nor only its first ones by name)
        val movies = try { itemsAt("/Items?userId=${session.userId}&Recursive=true&IncludeItemTypes=Movie&SortBy=Random&Limit=${DeviceClass.genreSample}" +
            "&Fields=Genres,ProductionYear,OfficialRating,Overview&EnableImageTypes=Primary,Backdrop,Thumb,Logo&ImageTypeLimit=1")
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { return null }
        return withContext(Dispatchers.Default) { genreRowsOf(movies) }
    }

    private fun genreRowsOf(movies: List<Item>): List<HomeRow> {
        val byGenre = HashMap<String, MutableList<Item>>()
        for (m in movies.distinctBy { it.id }) for (g in m.genres.distinct()) byGenre.getOrPut(g) { mutableListOf() }.add(m)
        val names = byGenre.keys.filter { byGenre[it]!!.size >= 8 }.sortedByDescending { byGenre[it]!!.size }.take(10)
        val used = HashSet<String>()
        val rows = HashMap<String, List<Item>>()
        for (g in names.sortedBy { byGenre[it]!!.size }) {
            rows[g] = byGenre[g]!!.shuffled().filter { it.id !in used }.take(20).also { r -> r.forEach { used += it.id } }
        }
        return names.filter { rows[it]!!.size >= 6 }.map { HomeRow("genre-$it", it, rows[it]!!) }
    }

    /** The web theme's ×: forget the position so it leaves Continue watching. */
    suspend fun removeFromResume(item: Item): Boolean = try {
        session.rememberEarlyStop(item.id, null)
        post("/UserItems/${item.id}/UserData?userId=${session.userId}", JSONObject().put("PlaybackPositionTicks", 0))
        true
    } catch (_: Exception) { false }

    /**
     * The TMDB ids of every film ([Pair.first], films in a collection too) and show ([Pair.second]) on the server; null
     * when it couldn't be asked, so nobody acts on a guess. (Seerr's own links to Jellyfin go stale whenever Jellyfin
     * renumbers an item, so films are matched by TMDB id.)
     */
    suspend fun tmdbIds(): Pair<Set<Int>, Set<Int>>? = try {
        val items = getObj("/Items?IncludeItemTypes=Movie,Series&Recursive=true&CollapseBoxSetItems=false&Fields=ProviderIds&EnableImages=false")
            .optJSONArray("Items").objects()
        fun of(type: String) = items.filter { it.optString("Type") == type }
            .mapNotNull { it.optJSONObject("ProviderIds")?.optString("Tmdb")?.toIntOrNull() }.toSet()
        of("Movie") to of("Series")
    } catch (_: Exception) { null }

    /**
     * The TMDB ids of the server's films from this year and last (films in a collection too): what Top new releases
     * leaves out. One short list, not the whole library; null when it couldn't be asked.
     */
    suspend fun newFilmTmdbIds(): Set<Int>? = try {
        val year = kotlinx.datetime.LocalDate.now().year
        getObj("/Items?IncludeItemTypes=Movie&Recursive=true&CollapseBoxSetItems=false&Years=${year - 1},$year&Fields=ProviderIds&EnableImages=false&EnableUserData=false")
            .optJSONArray("Items").objects().mapNotNull { it.optJSONObject("ProviderIds")?.optString("Tmdb")?.toIntOrNull() }.toSet()
    } catch (e: kotlinx.coroutines.CancellationException) { throw e
    } catch (_: Exception) { null }

    /** The TMDB collections the server's films belong to. */
    suspend fun collectionIds(): List<Int> = try {
        getObj("/Items?IncludeItemTypes=Movie&Recursive=true&CollapseBoxSetItems=false&Fields=ProviderIds&EnableImages=false")
            .optJSONArray("Items").objects().mapNotNull { it.optJSONObject("ProviderIds")?.optString("TmdbCollection")?.toIntOrNull() }
            .distinct()
    } catch (_: Exception) { emptyList() }

    /** The server's film with this TMDB id (films in a collection too); null when it has none or couldn't be asked. */
    suspend fun filmByTmdb(tmdbId: Int): String? = try {
        getObj("/Items?IncludeItemTypes=Movie&Recursive=true&CollapseBoxSetItems=false&Fields=ProviderIds&EnableImages=false")
            .optJSONArray("Items").objects().firstOrNull { it.optJSONObject("ProviderIds")?.optString("Tmdb") == tmdbId.toString() }?.optString("Id")
    } catch (_: Exception) { null }

    /** Which of these item [ids] the server still has; null when it couldn't be asked, so nobody acts on a guess. */
    suspend fun stillThere(ids: List<String>): Set<String>? = try {
        ids.chunked(100).flatMap { part ->
            getObj("/Items?Ids=${part.joinToString(",")}&Recursive=true&EnableImages=false").optJSONArray("Items").objects().map { it.optString("Id") }
        }.toSet()
    } catch (_: Exception) { null }

    /** [itemsOf], failing when the server couldn't be asked. */
    private suspend fun itemsAt(path: String): List<Item> = getObj(path).optJSONArray("Items").objects().parsedOff()

    internal suspend fun itemsOf(path: String): List<Item> = try {
        itemsAt(path)
    } catch (_: Exception) {
        emptyList()
    }

    /**
     * The items a list holds, each once. One the app can't read (odd details from a plugin or a broken
     * scan) is left out, instead of the whole row or page coming up empty.
     */
    private fun List<JSONObject>.parsed(): List<Item> = mapNotNull { runCatching { fromServer(it) }.getOrNull() }.distinctBy { it.id }
    /** [parsed], off the drawing thread. */
    private suspend fun List<JSONObject>.parsedOff(): List<Item> = parsing { parsed() }

    /** The item as the server has it, plus an early stop only this device remembers ([Session.earlyStop]). */
    private fun fromServer(o: JSONObject): Item {
        val item = Item.from(o)
        val early = session.earlyStop(item.id) ?: return item
        // watched or further along since (maybe on another device): the server knows better
        if (item.played || item.positionTicks > 0) { session.rememberEarlyStop(item.id, null); return item }
        return item.copy(positionTicks = early * 10_000, lastPlayed = maxOf(item.lastPlayed, session.earlyStopAt(item.id)))
    }

    /** A series or season plays the episode left half-watched last, else its next episode. */
    suspend fun playable(item: Item): Item? {
        if (item.type != "Series" && item.type != "Season") return item
        val seriesId = if (item.type == "Series") item.id else item.seriesId ?: return null
        val u = "?userId=${session.userId}&Fields=$FIELDS"
        // Next Up only counts finished episodes: with E1 done and E3 half-watched it says E2
        val last = itemsOf("/Items$u&ParentId=$seriesId&Recursive=true&IncludeItemTypes=Episode" +
            "&SortBy=DatePlayed&SortOrder=Descending&Limit=1").firstOrNull()
        if (last != null && last.progress > 0.01f) return last
        return itemsOf("/Shows/NextUp$u&seriesId=$seriesId&Limit=1").firstOrNull()
            ?: itemsOf("/Shows/$seriesId/Episodes$u&Limit=1").firstOrNull()
    }

    /**
     * [item] as the server has it now, when its id changed after it was read: an episode that just came in (or a
     * better copy that replaced it) gets a new id, so a page opened before then pointed at one that's gone. Found by
     * show, season and number (a film by name and year); null when the old id still plays or nothing matches.
     */
    suspend fun refound(item: Item): Item? {
        val now = try { getObj("/Items/${item.id}?userId=${session.userId}&Fields=MediaSources&EnableImages=false") } catch (_: Exception) { null }
        if (now != null && now.optString("LocationType") != "Virtual" && now.optJSONArray("MediaSources")?.length() ?: 0 > 0) return null
        val u = "userId=${session.userId}&IsMissing=false&Fields=$FIELDS"
        return if (item.isEpisode) {
            val show = item.seriesId ?: return null
            val number = item.indexNumber ?: return null
            itemsOf("/Shows/$show/Episodes?$u" + (item.parentIndexNumber?.let { "&season=$it" } ?: ""))
                .firstOrNull { it.id != item.id && it.indexNumber == number && it.parentIndexNumber == item.parentIndexNumber }
        } else if (item.type == "Movie") {
            itemsOf("/Items?$u&IncludeItemTypes=Movie&Recursive=true&SearchTerm=${urlEncode(item.name)}")
                .firstOrNull { it.id != item.id && it.name == item.name && (item.year == null || it.year == item.year) }
        } else null
    }

    /** After [item] ends: the playlist's next one when a playlist is playing, else the show's next episode. */
    suspend fun nextInLine(item: Item): Item? = PlayQueue.after(item.id) ?: if (PlayQueue.items.any { it.id == item.id }) null else nextEpisode(item)

    suspend fun nextEpisode(item: Item): Item? {
        val seriesId = item.seriesId ?: return null
        val eps = itemsOf("/Shows/$seriesId/Episodes?userId=${session.userId}&startItemId=${item.id}&Limit=2&Fields=$FIELDS")
        return eps.getOrNull(1)
    }

    // --- playback -----------------------------------------------------------------

    /** The original file when the device can decode it ([canDecode]); otherwise the server converts it. */
    suspend fun playbackInfo(
        item: Item, fromStart: Boolean = false, sourceId: String? = null,
        canDecode: (String, Int, Int, Double) -> Boolean = { _, _, _, _ -> true },
        allowConvert: Boolean = true,
        // smoother playback: a real re-encode to 8-bit H.264, never the same picture copied over
        reencode: Boolean = false,
        // whether the device can play this sound format (codec name, e.g. "dts"); if not, the server
        // converts just the sound and copies the picture as it is
        canPlayAudio: (String) -> Boolean = { true },
        // picked on the film's page (Jellyfin stream indexes; subtitles -1 = off), for a conversion
        audioIndex: Int? = null, subtitleIndex: Int? = null,
        // the HEVC picture kinds this device shows as they are (Jellyfin names: "HDR10", "DOVIWithHDR10"…),
        // so a conversion of just the sound keeps them; null = leave it to the server
        pictureRanges: List<String>? = null,
        // Clarity: the most the server sends; a bigger film is converted down to it (Full = as it is)
        clarity: Settings.Clarity = Settings.Clarity.Full,
        // Settings' SDR only: an HDR film is converted to a plain picture by the server (tone mapped when it's set to)
        sdrOnly: Boolean = false,
        // the kind of file this device's player opens (container name, e.g. "mkv"); if not, the server repackages it,
        // copying the picture as it is (the iPhone's player opens MP4 and MOV only)
        canOpen: (String) -> Boolean = { true },
        // this device draws text subtitles itself and can't show picture ones (Blu-ray, DVD): a conversion burns those in
        textSubtitlesOnly: Boolean = false,
    ): PlayInfo {
        val subs = JSONArray()
        if (!textSubtitlesOnly) for (fmt in listOf("srt", "subrip", "ass", "ssa", "vtt", "webvtt", "pgssub", "dvdsub", "dvbsub"))
            subs.put(JSONObject().put("Format", fmt).put("Method", "Embed"))
        for (fmt in listOf("srt", "subrip", "ass", "ssa", "vtt", "webvtt"))
            subs.put(JSONObject().put("Format", fmt).put("Method", "External"))
        var soundOnly = ""   // the picture's codec, when only the sound needs converting
        var convertAudio = audioIndex   // unless picked: the film's own default sound track, set below
        var smaller = false   // Clarity asks for less than the film has: the picture is made again at that size
        var toSdr = false   // SDR only, and the film is HDR: the picture is made again as SDR
        fun request(convert: Boolean): JSONObject {
            val fresh = reencode || smaller || toSdr
            val profile = JSONObject()
                .put("Name", "Sykino (Media3)")
                .put("MaxStreamingBitrate", if (smaller) clarity.bitrate else 1_000_000_000)
                .put("DirectPlayProfiles", if (convert) JSONArray() else
                    JSONArray().put(JSONObject().put("Type", "Video")).put(JSONObject().put("Type", "Audio")))
                .put("TranscodingProfiles", if (!convert) JSONArray() else JSONArray().put(JSONObject()
                    .put("Type", "Video").put("Protocol", "hls").put("Context", "Streaming")
                    // fMP4 pieces can carry Dolby Vision; the older TS ones make the server strip it
                    .put("Container", if (fresh) "ts" else "mp4")
                    .put("VideoCodec", when { fresh -> "h264"; soundOnly.isNotEmpty() -> soundOnly; else -> "hevc,h264" })
                    .put("AudioCodec", "aac,ac3,eac3").put("MaxAudioChannels", "6")
                    .put("BreakOnNonKeyFrames", true)))
                .put("SubtitleProfiles", subs)
                // conversions in full-quality H.264 (High): without this the server picks
                // "constrained baseline", soft and meant for small screens
                .put("CodecProfiles", if (!convert) JSONArray() else JSONArray().put(JSONObject().put("Type", "Video").put("Codec", "h264").put("Conditions", JSONArray()
                    .put(JSONObject().put("Condition", "EqualsAny").put("Property", "VideoProfile").put("Value", "high|main"))
                    .put(JSONObject().put("Condition", "LessThanEqual").put("Property", "VideoBitDepth").put("Value", "8"))
                    .apply { if (toSdr) put(JSONObject().put("Condition", "EqualsAny").put("Property", "VideoRangeType").put("Value", "SDR")) }
                    .apply {
                        // Clarity: no bigger than asked for (16:9 width for those lines)
                        if (smaller) {
                            put(JSONObject().put("Condition", "LessThanEqual").put("Property", "Height").put("Value", clarity.lines.toString()))
                            put(JSONObject().put("Condition", "LessThanEqual").put("Property", "Width").put("Value", (clarity.lines * 16 / 9).toString()))
                        }
                    }))
                    .apply {
                        // the picture copied as it is: Dolby Vision stays when this device can show it
                        if (!fresh && pictureRanges != null) put(JSONObject().put("Type", "Video").put("Codec", "hevc").put("Conditions", JSONArray()
                            .put(JSONObject().put("Condition", "EqualsAny").put("Property", "VideoRangeType").put("Value", pictureRanges.joinToString("|")))))
                    })
            return JSONObject()
                .put("UserId", session.userId)
                .put("EnableDirectPlay", !convert)
                .put("EnableDirectStream", false)
                .put("EnableTranscoding", convert)
                .apply { if (convert) { convertAudio?.let { put("AudioStreamIndex", it) }; subtitleIndex?.let { put("SubtitleStreamIndex", it) } } }
                .apply { if (fresh) put("AllowVideoStreamCopy", false) }
                .apply { if (smaller) { put("MaxStreamingBitrate", clarity.bitrate); put("MaxHeight", clarity.lines); put("MaxWidth", clarity.lines * 16 / 9) } }
                .put("AutoOpenLiveStream", true)
                .put("DeviceProfile", profile)
                .apply { sourceId?.let { put("MediaSourceId", it) } }
        }
        suspend fun ask(convert: Boolean) = JSONObject(post("/Items/${item.id}/PlaybackInfo?userId=${session.userId}", request(convert)))

        val start = if (fromStart) 0.0 else item.startSeconds
        val o = ask(false)
        val srcJson = o.optJSONArray("MediaSources").objects().let { l -> l.firstOrNull { it.optString("Id") == sourceId } ?: l.firstOrNull() }
            ?: throw IOException("No playable file")
        val source = Source.from(srcJson).copy(origin = origin(item))
        val external = srcJson.optJSONArray("MediaStreams").objects()
            .filter { it.optString("Type") == "Subtitle" && it.optBoolean("IsExternal") && it.str("DeliveryUrl") != null }
            .map {
                ExternalSubtitle(
                    // (one that lives somewhere else comes with its whole address)
                    url = it.getString("DeliveryUrl").let { d -> if (d.startsWith("http")) d else session.serverUrl + d },
                    codec = it.optString("Codec").lowercase(),
                    language = it.str("Language"),
                    title = it.str("DisplayTitle") ?: it.str("Title") ?: "External",
                )
            }
        val codec = source.video?.lowercase()
        // the sound that plays first: the original language, else the file's default track, else its first
        val first = source.audio.firstOrNull { it.index == audioIndex } ?: originalAudioStream(source.audio, source.origin)
        val audio = first?.codec?.lowercase()
        val soundOk = audio == null || canPlayAudio(audio)
        val pictureOk = codec == null || canDecode(codec, source.width, source.height, source.fps)
        val fileOk = source.container.isEmpty() || canOpen(source.container.lowercase())
        // a film taller (or wider) than the Clarity picked, with a little room for odd sizes like 1920×1088
        smaller = allowConvert && clarity.lines > 0 &&
            (source.height > clarity.lines * 1.05 || source.width > clarity.lines * 16 / 9 * 1.05)
        toSdr = sdrOnly && allowConvert && source.range?.let { it != "SDR" && it != "Unknown" } == true
        if ((pictureOk && soundOk && fileOk && !smaller && !toSdr) || !allowConvert) {
            val sessionId = o.optString("PlaySessionId")
            return PlayInfo(
                url = "${session.serverUrl}/Videos/${item.id}/stream?static=true&mediaSourceId=${source.id}" +
                    "&playSessionId=$sessionId&deviceId=${session.deviceId}",
                mediaSourceId = source.id, playSessionId = sessionId, startSeconds = start, subtitles = external, source = source,
            )
        }
        // this device can't decode the picture (or only the sound): let the server convert just this film
        if (pictureOk && codec != null && !smaller && !toSdr) soundOnly = codec
        if (convertAudio == null) convertAudio = first?.index
        val c = ask(true)
        val cs = c.optJSONArray("MediaSources").objects().let { l -> l.firstOrNull { it.optString("Id") == source.id } ?: l.firstOrNull() }
            ?: throw IOException("No playable file")
        val url = cs.str("TranscodingUrl") ?: throw IOException("The server couldn't convert this file")
        return PlayInfo(
            url = session.serverUrl + oneStream(url),
            mediaSourceId = cs.optString("Id"), playSessionId = c.optString("PlaySessionId"), startSeconds = start,
            subtitles = external, source = source, converted = true,
            soundOnly = soundOnly.isNotEmpty(),
            why = when {
                soundOnly.isNotEmpty() && soundOk && !fileOk ->
                    "${source.container.uppercase()} files can't play here, so the server repackages this one. The picture is untouched."
                soundOnly.isNotEmpty() -> {
                    val name = source.audio.firstOrNull { it.index == convertAudio }?.format ?: audio.orEmpty().uppercase()
                    "$name can't play here, so the server converts the sound. The picture is untouched."
                }
                toSdr -> "HDR is set to SDR only, so the server converts this HDR film to a plain picture."
                smaller -> "Clarity ${clarity.label}: the server sends the picture at that size."
                reencode -> "Smoother playback: the server converts the picture to a lighter format."
                else -> "${codec.orEmpty().uppercase()} can't play here, so the server converts the picture."
            },
        )
    }

    /** The server's video encoder, e.g. "NVIDIA GPU (NVENC)". Admins only; null for others. */
    suspend fun serverEncoder(): String? = try {
        encoderLabel(getObj("/System/Configuration/encoding").optString("HardwareAccelerationType"))
    } catch (_: Exception) { null }

    /** While a conversion runs, what the server is really using for it (visible to everyone). */
    suspend fun conversionHardware(): String? = try {
        getArr("/Sessions?deviceId=${session.deviceId}").objects().firstOrNull()
            ?.optJSONObject("TranscodingInfo")?.let { t ->
                val hw = encoderLabel(t.optString("HardwareAccelerationType"))
                val direct = t.optBoolean("IsVideoDirect")
                if (direct) "video copied, audio converted" else hw
            }
    } catch (_: Exception) { null }

    private fun encoderLabel(type: String?) = when (type?.lowercase()) {
        "nvenc" -> "NVIDIA GPU (NVENC)"
        "qsv" -> "Intel graphics (Quick Sync)"
        "amf" -> "AMD GPU (AMF)"
        "vaapi" -> "GPU via VA-API (AMD / Intel)"
        "videotoolbox" -> "Apple (VideoToolbox)"
        "rkmpp" -> "Rockchip hardware"
        "v4l2m2m" -> "ARM hardware (V4L2)"
        null, "", "none" -> "CPU (no hardware acceleration)"
        else -> type
    }

    /** Stops the server's conversion for this device (after leaving a converted film). */
    suspend fun stopConversion(info: PlayInfo) {
        if (!info.converted) return
        try { delete("/Videos/ActiveEncodings?deviceId=${session.deviceId}&playSessionId=${info.playSessionId}") } catch (_: Exception) {}
    }

    enum class Report(val path: String) { Start("/Sessions/Playing"), Progress("/Sessions/Playing/Progress"), Stop("/Sessions/Playing/Stopped") }

    /**
     * The server stopped letting this profile watch while a film played: paused by the admin, or
     * its watching hours ran out. A film already streaming would carry on, so the player closes.
     * True when paused (the server answers 401 then, 403 outside the hours).
     */
    val refused = kotlinx.coroutines.flow.MutableSharedFlow<Boolean>(extraBufferCapacity = 1)

    /** This device's volume (0..100) and whether it's muted, sent with the playback reports; null when it has none to give. */
    var volumeLevel: (() -> Pair<Int, Boolean>?)? = null

    /** This device's player is opening [itemId]: a phone casting here sees the TV got the film (before it plays). */
    suspend fun viewing(itemId: String) { runCatching { post("/Sessions/Viewing?itemId=$itemId", JSONObject()) } }

    suspend fun report(kind: Report, item: Item, info: PlayInfo, positionMs: Long, paused: Boolean) {
        // a daily limit: what played since the last report counts (sent on to the server now and then)
        if (countWatching(kind, paused)) sendWatched()
        // stopped in the first minutes: the server won't keep that, so this device does (anything later
        // is the server's to remember; 10% covers servers set to forget more than the usual 5%)
        if (kind == Report.Stop && item.runTimeTicks > 0)
            session.rememberEarlyStop(item.id, positionMs.takeIf { it >= 10_000 && it * 10_000 < item.runTimeTicks / 10 })
        try {
            post(kind.path, JSONObject()
                .put("ItemId", item.id)
                .put("MediaSourceId", info.mediaSourceId)
                .put("PlaySessionId", info.playSessionId)
                .put("PositionTicks", positionMs * 10_000)
                .put("IsPaused", paused)
                .put("CanSeek", true)
                .put("PlayMethod", if (info.converted) "Transcode" else "DirectPlay")
                // a phone used as this device's remote shows the volume
                .apply { volumeLevel?.invoke()?.let { (v, muted) -> put("VolumeLevel", v); put("IsMuted", muted) } })
        } catch (e: ApiException) {
            if ((e.status == 403 || e.status == 401) && kind == Report.Progress && !session.isAdmin) refused.tryEmit(e.status == 401)
        } catch (e: kotlinx.coroutines.CancellationException) { throw e
        } catch (_: Exception) {
        }
        if (kind != Report.Stop) return
        // the server (or, offline, this device) now knows where it stopped: Continue watching and the film's page,
        // still built under the player, show it
        WatchChanged.bump()
        // and once more if watched-or-not had to be put right after that (it can take a while: it may read the subtitles)
        if (runCatching { settleWatched(item, positionMs) }.getOrDefault(false)) WatchChanged.bump()
    }

    /**
     * Watched means the credits were reached, never the server's own share of the film (90% by default, which on
     * a long film with long credits is well before the end: stopped there, it dropped out of Continue watching and
     * its place was lost). After every stop this puts the server right either way: before the credits the film keeps
     * its place in Continue watching (and stays unwatched if it was); from the credits on it counts as watched.
     */
    /** True when it changed something on the server. */
    private suspend fun settleWatched(item: Item, positionMs: Long): Boolean {
        val runMs = item.runTimeTicks / 10_000
        if (runMs <= 0 || positionMs * 10 < runMs) return false
        val creditsMs = creditsStart(item, runMs, positionMs)
        val saved = runCatching { getObj("/UserItems/${item.id}/UserData?userId=${session.userId}") }.getOrNull() ?: return false
        val url = "/UserItems/${item.id}/UserData?userId=${session.userId}"
        return runCatching {
            if (positionMs >= creditsMs) {
                if (!saved.optBoolean("Played") || saved.optLong("PlaybackPositionTicks") > 0) {
                    post(url, JSONObject().put("Played", true).put("PlaybackPositionTicks", 0)); true
                } else false
            } else if (saved.optLong("PlaybackPositionTicks") == 0L || (saved.optBoolean("Played") && !item.played)) {
                post(url, JSONObject().put("PlaybackPositionTicks", positionMs * 10_000).put("Played", item.played)
                    .put("LastPlayedDate", kotlin.time.Clock.System.now().toString())); true
            } else false
        }.getOrDefault(false)
    }

    /**
     * Where the credits start, erring late (a film counted unfinished can be cleared with a press; one counted
     * watched too early loses its place): the server's credits marker, else a chapter called credits, else 90 s
     * before the end (where Up next shows), brought forward to just after the last subtitle line in the last quarter.
     * A marker can catch only the last minute or two of long credits, so the talking ending first wins over it too.
     */
    private suspend fun creditsStart(item: Item, runMs: Long, positionMs: Long): Long {
        val marked = segments(item.id).firstOrNull { it.type == "Outro" }?.startMs
            ?: item.chapters.lastOrNull { it.name.contains("credit", true) || it.name.contains("abspann", true) }?.startMs
            ?: (runMs - 90_000)
        // only worth fetching the subtitles when the stop is late enough for it to matter
        if (positionMs < runMs / 2) return marked
        val lastLine = runCatching { subtitleLines(item.id, null, null).maxOfOrNull { it.startMs } }.getOrNull() ?: return marked
        return if (lastLine > runMs * 3 / 4) minOf(lastLine + 5_000, marked) else marked
    }

    // --- images -------------------------------------------------------------------

    fun image(id: String?, type: String, width: Int, tag: String?): String? =
        id?.let { "${session.serverUrl}/Items/$it/Images/$type?maxWidth=${Pictures.step(width)}&quality=90" + (tag?.let { t -> "&tag=$t" } ?: "") }

    fun userImage(user: PublicUser, width: Int): String? =
        user.imageTag?.let { "${session.serverUrl}/Users/${user.id}/Images/Primary?maxWidth=${Pictures.step(width)}&tag=$it" }

    /** Wide 3:2 picture: episode still, film thumb/backdrop, series thumb. */
    fun wideImage(it: Item, width: Int): String? = when {
        it.isEpisode && it.imageTags["Primary"] != null -> image(it.id, "Primary", width, it.imageTags["Primary"])
        it.imageTags["Thumb"] != null -> image(it.id, "Thumb", width, it.imageTags["Thumb"])
        it.backdropTags.isNotEmpty() -> image(it.id, "Backdrop", width, it.backdropTags[0])
        it.parentThumbItemId != null -> image(it.parentThumbItemId, "Thumb", width, it.parentThumbTag)
        it.parentBackdropItemId != null && it.parentBackdropTags.isNotEmpty() ->
            image(it.parentBackdropItemId, "Backdrop", width, it.parentBackdropTags[0])
        it.imageTags["Primary"] != null -> image(it.id, "Primary", width, it.imageTags["Primary"])
        else -> null
    }

    fun backdrop(it: Item, width: Int): String? = when {
        it.backdropTags.isNotEmpty() -> image(it.id, "Backdrop", width, it.backdropTags[0])
        it.parentBackdropItemId != null && it.parentBackdropTags.isNotEmpty() ->
            image(it.parentBackdropItemId, "Backdrop", width, it.parentBackdropTags[0])
        else -> wideImage(it, width)
    }

    /** A request's name and poster from this server, for when Seerr can't reach TMDB ([SeerrClient.named]). */
    val onServer: NameFromServer get() = { id -> item(id)?.let { it.name to poster(it, 300) } }

    /** The upright poster (a show's poster for an episode). */
    fun poster(it: Item, width: Int): String? = when {
        !it.isEpisode && it.imageTags["Primary"] != null -> image(it.id, "Primary", width, it.imageTags["Primary"])
        it.seriesId != null -> image(it.seriesId, "Primary", width, null)
        else -> null
    }

    /** Background for a box: a wide backdrop crops away most of the picture in a tall box, so those get the poster. */
    fun background(it: Item, width: Int, tall: Boolean): String? =
        (if (tall) poster(it, width) else null) ?: backdrop(it, width)

    fun logo(it: Item, width: Int): String? = when {
        it.imageTags["Logo"] != null -> image(it.id, "Logo", width, it.imageTags["Logo"])
        it.parentLogoItemId != null -> image(it.parentLogoItemId, "Logo", width, it.parentLogoTag)
        else -> null
    }

    companion object {
        const val VERSION = "0.1.0"
        /** JB_NET_LOG=1: every question to the server on the error output, with its time and size (for finding repeats). */
        private val NET_LOG = sysEnv("JB_NET_LOG") != null
        /** How many of the last watched episodes Continue watching reads to know when each show was last watched. */
        private const val LAST_PLAYS = 300
        /** Small answers that barely change, kept a few seconds (see call). */
        private val BRIEF = listOf("/Branding/Configuration", "/DisplayPreferences/", "/Users/Me", "/Users/Public")
        const val FIELDS = "Overview,PrimaryImageAspectRatio,ProductionYear,OfficialRating,ChildCount"
        /** One for the whole app: each client brings its own threads and open connections, and the phone's
         *  background checks (new episodes, requests) made a fresh one every run. */
        fun defaultClient(): Http = shared
        private val shared: Http by lazy { Http(connectMs = 6_000, readMs = 30_000) }
    }
}

/** A private home-network address (not Tailscale's 100.64.0.0/10, not a public one). */
fun isHomeNetwork(url: String): Boolean {
    val host = urlHost(url) ?: return false
    val p = host.split('.').mapNotNull { it.toIntOrNull() }
    if (p.size != 4) return host.endsWith(".local")
    return p[0] == 10 || (p[0] == 192 && p[1] == 168) || (p[0] == 172 && p[1] in 16..31)
}

/** Where older versions kept the server's Tailscale addresses: a comment in Jellyfin's public custom CSS (see tidySharedNotes). */
internal val KIDS_MARK = Regex("""/\* sykino-kids: ([^*]*?) ?\*/""")

/** Which profiles are children's: an age limit on the server (shared by an admin's Sykino), or simply named Kids. */
object KidProfiles {
    @Volatile var ids: Set<String> = emptySet()
    fun isKid(id: String?, name: String) = (id != null && id in ids) || name.equals("Kids", true)
}

internal val RUNS_MARK = Regex("""/\* sykino-runs: ([^*]*?) ?\*/""")

/** What servers were said to run on ("docker"), by server id; kept on the device so labels show before any connection. */
object ServerBrands {
    internal var prefs: Prefs? = null
    private val known = ConcurrentMap<String, String>()
    fun get(id: String): String? = if (id.isEmpty()) null else known[id] ?: prefs?.getString("runs-$id", null)?.ifEmpty { null }
    fun set(id: String, kind: String?) {
        if (id.isEmpty()) return
        if (kind == null) known.remove(id) else known[id] = kind
        prefs?.putString("runs-$id", kind ?: "")
    }
}

internal val TAILSCALE_MARK = Regex("""/\* sykino-tailscale: ([^*]*?) ?\*/""")

/** Tailscale hands out 100.64.0.0/10 addresses (and *.ts.net names). */
fun isTailscale(url: String): Boolean {
    val host = urlHost(url) ?: return false
    val p = host.split('.').mapNotNull { it.toIntOrNull() }
    return host.endsWith(".ts.net") || (p.size == 4 && p[0] == 100 && p[1] in 64..127)
}

/** Sorts addresses numerically (10.0.0.9 before 10.0.0.10), so the numbers in the names stay put. */
fun ipOrder(url: String): Long = urlHost(url)
    ?.split('.')?.mapNotNull { it.toIntOrNull() }?.takeIf { it.size == 4 }
    ?.fold(0L) { acc, p -> acc * 256 + p } ?: Long.MAX_VALUE

/**
 * Continue watching from both lists: the half-watched ones ([started]) and whatever Jellyfin's own list ([listed])
 * has that they don't, last played first, each film once and each series once: only its episode played last
 * (going back to episode 1 replaces episode 5).
 */
internal fun mergeResume(started: List<Item>, listed: List<Item>, upNext: List<Item> = emptyList()): List<Item> =
    // a show's half-watched episode wins over its next one
    (started + listed + upNext).distinctBy { it.id }.distinctBy { it.seriesId ?: it.id }
        .sortedByDescending { if (it.upNext) it.upNextAt else it.lastPlayed }

