// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.data

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.Credentials
import okhttp3.OkHttpClient
import okhttp3.Request
import app.sykino.json.JSONArray
import app.sykino.json.JSONObject

/** What a download is doing. */
enum class TransferState { Downloading, Waiting, Paused, Seeding, Done, Checking, Stuck, Failed }

/** One download in a download program. [speed] in bytes a second, [etaSeconds] null when unknown. */
data class Transfer(
    val id: String, val service: Service, val name: String, val fraction: Float, val speed: Long,
    val etaSeconds: Long?, val state: TransferState, val size: Long, val problem: String? = null,
    /** Its files were deleted from the folder while it was still downloading. */
    val gone: Boolean = false,
)

/**
 * A download program, whichever it is: what it's downloading, and pause, go on and remove. Sykino only ever
 * installs qBittorrent (and SABnzbd for Usenet); the others are there for people who already run one.
 */
interface Downloader {
    val service: Service
    /** Its version; also proves the address and sign-in work. */
    suspend fun version(): String
    suspend fun transfers(): List<Transfer>
    suspend fun pause(id: String)
    suspend fun resume(id: String)
    /** Takes it out of the program; with [files], what it downloaded goes too. */
    suspend fun remove(id: String, files: Boolean)

    companion object {
        fun of(link: ServiceLink, http: OkHttpClient = ServiceHttp.client): Downloader = when (link.service) {
            Service.QBittorrent -> QBittorrent(link, http)
            Service.Transmission -> Transmission(link, http)
            Service.Deluge -> Deluge(link, http)
            Service.UTorrent -> UTorrent(link, http)
            Service.Sabnzbd -> Sabnzbd(link, http)
            else -> error("${link.service.label} isn't a download program")
        }
    }
}

/** A download program that signs in once and then carries a cookie: signs in again by itself when it runs out. */
abstract class SessionDownloader(link: ServiceLink, http: OkHttpClient) : ServiceHttp(link, http), Downloader {
    protected var cookie: String? = null
    private val signing = Mutex()

    override fun headers(b: Request.Builder) { cookie?.let { b.header("Cookie", it) } }

    /** Gets a fresh [cookie]; throws when the program says no. */
    protected abstract suspend fun signIn()

    /** [block], signed in first when needed, and once more after a refusal (the session ran out). */
    protected suspend fun <T> signed(block: suspend () -> T): T {
        if (cookie == null) signing.withLock { if (cookie == null) signIn() }
        return try { block() } catch (e: ServiceException) {
            if (!e.refused) throw e
            signing.withLock { cookie = null; signIn() }
            block()
        }
    }

    protected fun cookieFrom(r: Response, name: (String) -> Boolean): String? =
        r.cookies.map { it.substringBefore(';') }.firstOrNull { name(it.substringBefore('=')) }
}

/** qBittorrent's Web API (v2). Version 5 renamed pause/resume to stop/start; both are tried. */
class QBittorrent(link: ServiceLink, http: OkHttpClient = ServiceHttp.client) : SessionDownloader(link, http) {

    override fun headers(b: Request.Builder) {
        super.headers(b)
        // its cross-site check wants the request to come from its own page
        b.header("Referer", link.base + "/").header("Origin", link.base)
    }

    override suspend fun signIn() {
        val r = send("POST", "/api/v2/auth/login", form = mapOf("username" to link.user, "password" to link.password))
        // older versions answer 200 "Fails." for a wrong password
        if (r.code !in 200..299 || r.text.trim().equals("Fails.", true)) throw ServiceException(service, 401, "qBittorrent didn't accept the name and password")
        // SID, or QBT_SID_<port> since 5.0; none at all when it lets this address in without signing in
        cookie = cookieFrom(r) { it == "SID" || it.startsWith("QBT_SID") } ?: ""
    }

    override suspend fun version() = signed { ok("GET", "/api/v2/app/version").trim() }

    /** Changes only the given preferences (seeding limits, save path…). */
    suspend fun setPreferences(prefs: JSONObject) { signed { ok("POST", "/api/v2/app/setPreferences", form = mapOf("json" to prefs.toString())) } }

    /** All its preferences, as it keeps them. */
    suspend fun preferences(): JSONObject = signed { JSONObject(ok("GET", "/api/v2/app/preferences")) }

    /**
     * "Append .!qB extension to incomplete files": a file still downloading is called "Film.mkv.!qB", so Jellyfin
     * doesn't list it (it only looks at video names) until it's whole and gets its real name back.
     */
    suspend fun unfinishedHidden(): Boolean = preferences().optBoolean(INCOMPLETE_EXT, false)

    /** Sets [unfinishedHidden], then reads it back: true only when qBittorrent kept it. */
    suspend fun hideUnfinished(on: Boolean): Boolean {
        setPreferences(JSONObject().put(INCOMPLETE_EXT, on))
        return unfinishedHidden() == on
    }

    override suspend fun transfers(): List<Transfer> = signed {
        JSONArray(ok("GET", "/api/v2/torrents/info")).objects().map { t ->
            Transfer(t.optString("hash"), service, t.optString("name"), t.optDouble("progress", 0.0).toFloat(), t.optLong("dlspeed"),
                t.optLong("eta").takeIf { it in 1 until 8_640_000 }, state(t.optString("state")), t.optLong("size"),
                gone = t.optString("state") == "missingFiles")
        }
    }

    private suspend fun either(new: String, old: String, id: String) = signed {
        val r = send("POST", "/api/v2/torrents/$new", form = mapOf("hashes" to id))
        if (r.code == 404) ok("POST", "/api/v2/torrents/$old", form = mapOf("hashes" to id))
        else if (r.code !in 200..299) throw ServiceException(service, r.code, "qBittorrent answered ${r.code}")
    }

    override suspend fun pause(id: String) { either("stop", "pause", id) }
    override suspend fun resume(id: String) { either("start", "resume", id) }
    override suspend fun remove(id: String, files: Boolean) {
        signed { ok("POST", "/api/v2/torrents/delete", form = mapOf("hashes" to id, "deleteFiles" to files.toString())) }
    }

    companion object {
        const val INCOMPLETE_EXT = "incomplete_files_ext"

        internal fun state(s: String) = when (s) {
            "downloading", "forcedDL", "metaDL", "forcedMetaDL", "allocating" -> TransferState.Downloading
            "queuedDL", "queuedUP" -> TransferState.Waiting
            "pausedDL", "stoppedDL" -> TransferState.Paused
            "pausedUP", "stoppedUP" -> TransferState.Done
            "uploading", "forcedUP", "stalledUP" -> TransferState.Seeding
            "checkingDL", "checkingUP", "checkingResumeData", "moving" -> TransferState.Checking
            "stalledDL" -> TransferState.Stuck
            "error", "missingFiles" -> TransferState.Failed
            else -> TransferState.Waiting
        }
    }
}

/** Transmission's RPC: a session id it hands out on the first call (409) and wants back on every call. */
class Transmission(link: ServiceLink, http: OkHttpClient = ServiceHttp.client) : ServiceHttp(link, http), Downloader {
    private var session: String? = null
    private val path = if (link.base.endsWith("/rpc")) "" else "/transmission/rpc"

    override fun headers(b: Request.Builder) {
        session?.let { b.header("X-Transmission-Session-Id", it) }
        if (link.user.isNotEmpty() || link.password.isNotEmpty()) b.header("Authorization", Credentials.basic(link.user, link.password))
    }

    private suspend fun rpc(method: String, args: JSONObject = JSONObject()): JSONObject {
        val body = JSONObject().put("method", method).put("arguments", args)
        var r = send("POST", path, body)
        if (r.code == 409) { session = r.transmissionId; r = send("POST", path, body) }
        if (r.code !in 200..299) throw ServiceException(service, r.code, if (r.code == 401) "Transmission didn't accept the name and password" else "Transmission answered ${r.code}")
        val o = JSONObject(r.text)
        if (o.optString("result") != "success") throw ServiceException(service, 500, "Transmission: ${o.optString("result")}")
        return o.optJSONObject("arguments") ?: JSONObject()
    }

    override suspend fun version() = rpc("session-get", JSONObject().put("fields", JSONArray(listOf("version")))).optString("version")

    override suspend fun transfers(): List<Transfer> {
        val fields = listOf("hashString", "name", "percentDone", "rateDownload", "eta", "status", "totalSize", "error", "errorString")
        return rpc("torrent-get", JSONObject().put("fields", JSONArray(fields))).optJSONArray("torrents").objects().map { t ->
            val failed = t.optInt("error") != 0
            Transfer(t.optString("hashString"), service, t.optString("name"), t.optDouble("percentDone", 0.0).toFloat(), t.optLong("rateDownload"),
                t.optLong("eta").takeIf { it > 0 }, if (failed) TransferState.Failed else state(t.optInt("status"), t.optDouble("percentDone", 0.0)),
                t.optLong("totalSize"), t.optString("errorString").ifBlank { null }?.takeIf { failed })
        }
    }

    private fun ids(id: String) = JSONObject().put("ids", JSONArray(listOf(id)))
    override suspend fun pause(id: String) { rpc("torrent-stop", ids(id)) }
    override suspend fun resume(id: String) { rpc("torrent-start", ids(id)) }
    override suspend fun remove(id: String, files: Boolean) { rpc("torrent-remove", ids(id).put("delete-local-data", files)) }

    companion object {
        internal fun state(status: Int, done: Double) = when (status) {
            0 -> if (done >= 1.0) TransferState.Done else TransferState.Paused
            1, 2 -> TransferState.Checking
            3, 5 -> TransferState.Waiting
            4 -> TransferState.Downloading
            6 -> TransferState.Seeding
            else -> TransferState.Waiting
        }
    }
}

/** Deluge's web JSON-RPC: a password (no name), then the web page connects to its daemon if it isn't yet. */
class Deluge(link: ServiceLink, http: OkHttpClient = ServiceHttp.client) : SessionDownloader(link, http) {
    private var n = 0

    private suspend fun call(method: String, vararg params: Any?): Any? {
        val r = send("POST", "/json", JSONObject().put("method", method).put("params", JSONArray(params.toList())).put("id", ++n))
        if (r.code !in 200..299) throw ServiceException(service, r.code, "Deluge answered ${r.code}")
        val o = JSONObject(r.text)
        o.optJSONObject("error")?.let { e ->
            // code 1: not signed in
            throw ServiceException(service, if (e.optInt("code") == 1) 401 else 500, "Deluge: ${e.optString("message")}")
        }
        return o.opt("result")
    }

    override suspend fun signIn() {
        cookie = null
        val r = send("POST", "/json", JSONObject().put("method", "auth.login").put("params", JSONArray(listOf(link.password))).put("id", ++n))
        if (r.code !in 200..299 || JSONObject(r.text).optBoolean("result") != true) throw ServiceException(service, 401, "Deluge didn't accept the password")
        cookie = cookieFrom(r) { it == "_session_id" }
        if (call("web.connected") != true) {
            val host = (call("web.get_hosts") as? JSONArray)?.optJSONArray(0)?.optString(0)
                ?: throw ServiceException(service, 500, "Deluge has no daemon to connect to")
            call("web.connect", host)
        }
    }

    override suspend fun version() = signed { call("daemon.get_version")?.toString().orEmpty() }

    override suspend fun transfers(): List<Transfer> = signed {
        val fields = JSONArray(listOf("name", "progress", "download_payload_rate", "eta", "state", "total_size", "message"))
        val all = call("core.get_torrents_status", JSONObject(), fields) as? JSONObject ?: JSONObject()
        all.keys().asSequence().map { id ->
            val t = all.getJSONObject(id)
            val st = state(t.optString("state"))
            Transfer(id, service, t.optString("name"), (t.optDouble("progress", 0.0) / 100).toFloat(), t.optLong("download_payload_rate"),
                t.optLong("eta").takeIf { it > 0 }, st, t.optLong("total_size"), t.optString("message").takeIf { st == TransferState.Failed })
        }.toList()
    }

    override suspend fun pause(id: String) { signed { call("core.pause_torrent", JSONArray(listOf(id))) } }
    override suspend fun resume(id: String) { signed { call("core.resume_torrent", JSONArray(listOf(id))) } }
    override suspend fun remove(id: String, files: Boolean) { signed { call("core.remove_torrent", id, files) } }

    companion object {
        internal fun state(s: String) = when (s) {
            "Downloading" -> TransferState.Downloading; "Seeding" -> TransferState.Seeding
            "Paused" -> TransferState.Paused; "Checking", "Moving", "Allocating" -> TransferState.Checking
            "Error" -> TransferState.Failed; else -> TransferState.Waiting
        }
    }
}

/** µTorrent's web page API: a name and password, then a token from token.html on every call. */
class UTorrent(link: ServiceLink, http: OkHttpClient = ServiceHttp.client) : SessionDownloader(link, http) {
    private var token = ""

    override fun headers(b: Request.Builder) {
        super.headers(b)
        b.header("Authorization", Credentials.basic(link.user, link.password))
    }

    override suspend fun signIn() {
        cookie = null
        val r = send("GET", "/gui/token.html")
        if (r.code !in 200..299) throw ServiceException(service, r.code, if (r.code == 401) "µTorrent didn't accept the name and password" else "µTorrent answered ${r.code}")
        token = Regex("<div[^>]*id=['\"]token['\"][^>]*>([^<]+)</div>").find(r.text)?.groupValues?.get(1)
            ?: throw ServiceException(service, 500, "µTorrent gave no token")
        cookie = cookieFrom(r) { it == "GUID" }
    }

    private suspend fun gui(q: String) = signed { ok("GET", "/gui/?token=${enc(token)}&$q") }

    override suspend fun version() = signed { JSONObject(gui("action=getversion")).optJSONObject("version")?.optString("ui_version") ?: "?" }

    override suspend fun transfers(): List<Transfer> {
        val list = JSONObject(gui("list=1")).optJSONArray("torrents") ?: JSONArray()
        return (0 until list.length()).mapNotNull { list.optJSONArray(it) }.map { t ->
            val status = t.optInt(1); val done = t.optInt(4) / 1000f
            Transfer(t.optString(0), service, t.optString(2), done, t.optLong(9), t.optLong(10).takeIf { it > 0 }, state(status, done), t.optLong(3))
        }
    }

    override suspend fun pause(id: String) { gui("action=pause&hash=${enc(id)}") }
    override suspend fun resume(id: String) { gui("action=unpause&hash=${enc(id)}") }
    override suspend fun remove(id: String, files: Boolean) { gui("action=${if (files) "removedata" else "remove"}&hash=${enc(id)}") }

    companion object {
        /** µTorrent's status bits: 1 started, 2 checking, 16 error, 32 paused, 64 queued. */
        internal fun state(status: Int, done: Float) = when {
            status and 16 != 0 -> TransferState.Failed
            status and 2 != 0 -> TransferState.Checking
            status and 32 != 0 -> TransferState.Paused
            status and 1 != 0 -> if (done >= 1f) TransferState.Seeding else TransferState.Downloading
            status and 64 != 0 -> TransferState.Waiting
            done >= 1f -> TransferState.Done
            else -> TransferState.Paused
        }
    }
}

/** SABnzbd's API: Usenet downloads, with its API key on every call. */
class Sabnzbd(link: ServiceLink, http: OkHttpClient = ServiceHttp.client) : ServiceHttp(link, http), Downloader {

    private suspend fun api(q: String): JSONObject {
        val o = JSONObject(ok("GET", "/api?output=json&apikey=${enc(link.key)}&$q"))
        // a wrong key is a 200 with an error in it
        if (o.has("error")) throw ServiceException(service, 401, "SABnzbd: ${o.optString("error")}")
        return o
    }

    override suspend fun version() = api("mode=version").optString("version")

    /**
     * Its page asks for [user] and [password] from now on, unless it already has a sign-in of its own (kept). Sykino
     * and Radarr/Sonarr carry on through the API key, which needs no sign-in.
     */
    suspend fun signIn(user: String, password: String) {
        val misc = api("mode=get_config&section=misc").optJSONObject("config")?.optJSONObject("misc") ?: return
        if (misc.optString("username").isNotBlank()) return
        api("mode=set_config&section=misc&keyword=username&value=${enc(user)}")
        api("mode=set_config&section=misc&keyword=password&value=${enc(password)}")
    }

    override suspend fun transfers(): List<Transfer> {
        val q = api("mode=queue").optJSONObject("queue") ?: return emptyList()
        // the whole queue's speed, in KB/s; the first download running gets it
        val speed = (q.optString("kbpersec").toDoubleOrNull() ?: 0.0).times(1024).toLong()
        return q.optJSONArray("slots").objects().mapIndexed { i, s ->
            val mb = s.optString("mb").toDoubleOrNull() ?: 0.0
            val left = s.optString("mbleft").toDoubleOrNull() ?: 0.0
            val st = when (s.optString("status")) {
                "Downloading" -> TransferState.Downloading; "Paused" -> TransferState.Paused
                "Checking", "QuickCheck", "Verifying", "Repairing", "Extracting" -> TransferState.Checking
                "Failed" -> TransferState.Failed; else -> TransferState.Waiting
            }
            Transfer(s.optString("nzo_id"), service, s.optString("filename"), if (mb > 0) ((mb - left) / mb).toFloat() else 0f,
                if (i == 0 && st == TransferState.Downloading) speed else 0, timeLeft(s.optString("timeleft")), st, (mb * 1024 * 1024).toLong())
        }
    }

    override suspend fun pause(id: String) { api("mode=queue&name=pause&value=${enc(id)}") }
    override suspend fun resume(id: String) { api("mode=queue&name=resume&value=${enc(id)}") }
    override suspend fun remove(id: String, files: Boolean) { api("mode=queue&name=delete&value=${enc(id)}&del_files=${if (files) 1 else 0}") }

    companion object {
        /** "1:02:03" or "2:01:02:03" (days first) in seconds; null for 0 or nonsense. */
        internal fun timeLeft(s: String): Long? {
            val p = s.split(':').map { it.toLongOrNull() ?: return null }
            val days = if (p.size == 4) p[0] else 0
            return (days * 86400 + p.takeLast(3).fold(0L) { acc, v -> acc * 60 + v }).takeIf { it > 0 }
        }
    }
}
