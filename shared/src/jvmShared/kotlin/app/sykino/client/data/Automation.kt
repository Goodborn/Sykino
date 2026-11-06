// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * The programs behind "new films by themselves": what each is for, the port it listens on by default, and
 * how Sykino signs in to it. Seerr takes requests, Radarr and Sonarr find films and shows, Prowlarr keeps the
 * sources for both, Bazarr fetches subtitles, and the rest download.
 */
enum class Service(val label: String, val port: Int, val what: String, val sign: Sign) {
    Seerr("Seerr", 5055, "Requests", Sign.Key),
    Radarr("Radarr", 7878, "Films", Sign.Key),
    Sonarr("Sonarr", 8989, "Shows", Sign.Key),
    Prowlarr("Prowlarr", 9696, "Sources", Sign.Key),
    Bazarr("Bazarr", 6767, "Subtitles", Sign.Key),
    QBittorrent("qBittorrent", 8080, "Downloads", Sign.Password),
    Transmission("Transmission", 9091, "Downloads", Sign.Password),
    Deluge("Deluge", 8112, "Downloads", Sign.Password),
    UTorrent("µTorrent", 8080, "Downloads", Sign.Password),
    Sabnzbd("SABnzbd", 8080, "Usenet downloads", Sign.Key),
    Downarr("Downarr", 8083, "Direct downloads", Sign.Key),
    /** Downarr's downloader: JDownloader, reached through MyJDownloader (no page of its own here). */
    JDownloader("JDownloader", 5800, "Direct downloads", Sign.Password),
    /** Gluetun: qBittorrent's way out to the internet through the person's VPN, and nothing else ([port]: its control page). */
    Vpn("VPN", 8000, "Private downloads", Sign.Key),
    /** Gets Prowlarr past the "are you a person?" check (Cloudflare) some sites put in front; no sign-in, no page. */
    FlareSolverr("FlareSolverr", 8191, "Site checks", Sign.Key);

    /** What it does, in a few words (Server admin → Automation). */
    val does: String get() = when (this) {
        Seerr -> "Takes requests from your family"
        Prowlarr -> "Keeps the sites downloads are found on"
        Radarr -> "Finds films and picks the best copy"
        Sonarr -> "Follows shows and gets new episodes"
        Bazarr -> "Adds subtitles"
        Sabnzbd -> "Downloads from Usenet"
        Downarr -> "Direct downloads through a debrid account"
        JDownloader -> "Downloads for Downarr"
        Vpn -> "Sends downloads through your VPN"
        FlareSolverr -> "Gets past the checks some sites put up, so they keep working"
        else -> "Downloads what Radarr and Sonarr pick"
    }

    /** Where it sits in the chain, request to subtitles: the order Automation lists them in. */
    val step: Int get() = when (this) {
        Seerr -> 0; Prowlarr -> 1; Radarr -> 2; Sonarr -> 3; Bazarr -> 6; Vpn -> 7; FlareSolverr -> 8; else -> if (downloads) 4 else 5
    }

    /** How a service lets Sykino in: an API key, or a name and password (some download programs need none). */
    enum class Sign { Key, Password }

    val downloads get() = this in DOWNLOADERS

    companion object {
        val DOWNLOADERS = setOf(QBittorrent, Transmission, Deluge, UTorrent, Sabnzbd)
        fun named(name: String) = entries.firstOrNull { it.name.equals(name, true) }
    }
}

/**
 * Where one service answers and how to get in: [key] or [user] + [password], whichever it uses. [savedAs]: the address
 * as kept on the server, when this device reaches the service by another one ([seenFrom]). [alt]: the same service at
 * the server's address, tried when [url] (a home-network one) can't be reached, as when away from home over a VPN.
 */
data class ServiceLink(val service: Service, val url: String, val key: String = "", val user: String = "", val password: String = "",
                       val savedAs: String? = null, val alt: String? = null) {
    val base get() = url.trimEnd('/')

    fun toJson(): JSONObject = JSONObject().put("service", service.name).put("url", savedAs ?: url).put("key", key).put("user", user).put("password", password)

    /**
     * As a device other than the server reaches it: Sykino's own setup keeps "http://127.0.0.1:7878" (the services sit
     * on the server's computer), which on a phone or TV is the phone itself, so they go by the server's [host] there.
     */
    /** Typed as Jellyfin's own address ([host]): kept as "127.0.0.1", which each device reads as wherever Jellyfin is ([seenFrom]). */
    fun onJellyfinsComputer(host: String): ServiceLink {
        if (savedAs != null) return this
        val u = runCatching { java.net.URI(url) }.getOrNull() ?: return this
        if (!u.host.trim('[', ']').equals(host, ignoreCase = true)) return this
        val local = runCatching { java.net.URI(u.scheme, u.userInfo, "127.0.0.1", u.port, u.path, u.query, u.fragment).toString() }.getOrNull() ?: return this
        return copy(savedAs = local)
    }

    fun seenFrom(host: String): ServiceLink {
        val u = runCatching { java.net.URI(url) }.getOrNull() ?: return this
        if (u.host == host) return this
        if (u.host !in LOOPBACK) {
            // a home-network address can't be reached from elsewhere; the server's address may reach it
            if (!isPrivate(u.host)) return this
            val alt = runCatching { java.net.URI(u.scheme, u.userInfo, host, u.port, u.path, u.query, u.fragment).toString() }.getOrNull() ?: return this
            return copy(alt = alt.trimEnd('/'))
        }
        val moved = runCatching { java.net.URI(u.scheme, u.userInfo, host, u.port, u.path, u.query, u.fragment).toString() }.getOrNull() ?: return this
        return copy(url = moved, savedAs = url)
    }

    companion object {
        fun fromJson(o: JSONObject): ServiceLink? = Service.named(o.optString("service"))?.let {
            ServiceLink(it, o.optString("url"), o.optString("key"), o.optString("user"), o.optString("password"))
        }?.takeIf { it.url.isNotBlank() }
    }
}

/**
 * Every service the owner's Sykino can reach, and whether Sykino put them there ([installed], so it may also
 * update and remove them). Kept in the owner's own Jellyfin display preferences: only the owner's sign-in can
 * read those, so the owner's phone and TV get them without typing anything, and nobody else's device ever sees
 * a key.
 */
/** [flareOff]: the owner switched FlareSolverr off (Prowlarr doesn't send sources through it, and a setup doesn't turn it back on). */
data class AutomationKeys(val links: List<ServiceLink> = emptyList(), val installed: Boolean = false, val flareOff: Boolean = false) {
    operator fun get(s: Service) = links.firstOrNull { it.service == s }
    /** The download program in use (the first one, when several are linked). */
    val downloader get() = links.firstOrNull { it.service.downloads && it.service != Service.Sabnzbd }
    val usenet get() = get(Service.Sabnzbd)
    val empty get() = links.isEmpty()

    fun with(link: ServiceLink) = copy(links = links.filter { it.service != link.service } + link)
    fun without(s: Service) = copy(links = links.filter { it.service != s })

    fun toJson(): String = JSONObject().put("v", 1).put("installed", installed).put("flareOff", flareOff)
        .put("links", JSONArray(links.map { it.toJson() })).toString()

    companion object {
        fun fromJson(text: String?): AutomationKeys = runCatching {
            val o = JSONObject(text ?: return AutomationKeys())
            val a = o.optJSONArray("links") ?: JSONArray()
            AutomationKeys((0 until a.length()).mapNotNull { ServiceLink.fromJson(a.getJSONObject(it)) }, o.optBoolean("installed"), o.optBoolean("flareOff"))
        }.getOrDefault(AutomationKeys())
    }
}

/** A service said no (wrong key, wrong password) or answered with an error; [status] 0 = couldn't reach it, -1 = it was reached but didn't answer in time. */
class ServiceException(val service: Service, val status: Int, message: String) : java.io.IOException(message) {
    /** Unreachable rather than refusing: down, wrong address, or a firewall. */
    val unreachable get() = status == 0
    val refused get() = status == 401 || status == 403
}

/**
 * Plain HTTP for the automation services. Never carries Jellyfin's sign-in (each service gets only its own
 * key), and every call gives up after a few seconds so a service that's down can't hold a screen up.
 */
open class ServiceHttp(val link: ServiceLink, val http: OkHttpClient = client) {
    val service: Service get() = link.service

    /** Headers every call to this service carries (its key, a session cookie). */
    protected open fun headers(b: Request.Builder) {}

    suspend fun send(method: String, path: String, body: Any? = null, form: Map<String, Any>? = null,
                     extra: Map<String, String> = emptyMap()): Response = withContext(Dispatchers.IO) {
        val alt = link.alt?.takeIf { !path.startsWith("http") }
        // the address that answered last time first, so being away from home costs one wait, not one per call
        val bases = if (alt != null && working[link.base] == alt) listOf(alt, link.base) else listOfNotNull(link.base, alt)
        var slow = false
        for (base in bases) {
            try { return@withContext call(method, if (path.startsWith("http")) path else base + path, body, form, extra).also { if (alt != null) working[link.base] = base } }
            catch (e: java.io.IOException) {
                // reached, but the answer is taking long (a source being tried, a search): it's there, and a change
                // may still go through, so it's never sent again to the other address (that could make it twice)
                if (e is java.net.SocketTimeoutException && e.message?.contains("connect", ignoreCase = true) != true) {
                    if (method != "GET") throw ServiceException(service, -1, "${service.label} is taking long to answer")
                    slow = true
                }
            }
        }
        throw ServiceException(service, if (slow) -1 else 0, if (slow) "${service.label} is taking long to answer" else "Can't reach ${service.label}")
    }

    private fun call(method: String, url: String, body: Any?, form: Map<String, Any>?, extra: Map<String, String>): Response {
        val b = try { Request.Builder().url(url) } catch (e: IllegalArgumentException) {
            throw ServiceException(service, 0, "${service.label}'s address isn't a web address")
        }
        headers(b)
        extra.forEach { (k, v) -> b.header(k, v) }
        val rb = when {
            // a list is the same field once per value
            form != null -> okhttp3.FormBody.Builder().apply {
                form.forEach { (k, v) -> if (v is List<*>) v.forEach { add(k, it.toString()) } else add(k, v.toString()) }
            }.build()
            body != null -> body.toString().toRequestBody(JSON)
            method == "POST" || method == "PUT" -> "".toRequestBody(JSON)
            else -> null
        }
        b.method(method, rb)
        val built = b.build()
        // reached at the server's address: a page's own-site headers ([QBittorrent]) name that address too
        val alt = link.alt
        val req = if (alt == null || !url.startsWith(alt)) built else built.newBuilder().apply {
            listOf("Origin", "Referer").forEach { h -> built.header(h)?.let { header(h, it.replace(link.base, alt)) } }
        }.build()
        return http.newCall(req).execute().use { res ->
            Response(res.code, res.body.string(), res.headers("Set-Cookie"), res.header("X-Transmission-Session-Id"))
        }
    }

    /** [send], and an error for anything but 2xx. */
    suspend fun ok(method: String, path: String, body: Any? = null, form: Map<String, Any>? = null): String {
        val r = send(method, path, body, form)
        if (r.code !in 200..299) throw ServiceException(service, r.code, when (r.code) {
            401, 403 -> "${service.label} didn't accept the key"
            404 -> "${service.label} doesn't know $path"
            else -> "${service.label} answered ${r.code}" + (ArrClient.reason(r.text) ?: r.text.trim().take(200)).let { if (it.isEmpty()) "" else ": $it" }
        })
        return r.text
    }

    suspend fun obj(path: String) = JSONObject(ok("GET", path))
    suspend fun arr(path: String) = JSONArray(ok("GET", path))

    data class Response(val code: Int, val text: String, val cookies: List<String>, val transmissionId: String?)

    companion object {
        private val JSON = "application/json".toMediaType()
        /** Which address answered for each saved one: its home-network address or the server's ([ServiceLink.alt]). */
        private val working = java.util.concurrent.ConcurrentHashMap<String, String>()
        /** Shorter than Jellyfin's: these are glanced at, never streamed from. */
        val client: OkHttpClient by lazy {
            OkHttpClient.Builder().connectTimeout(4, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS).build()
        }
        /** URL-encoded, a space as %20 (Seerr refuses "+"). */
        internal fun enc(s: String) = java.net.URLEncoder.encode(s, "UTF-8").replace("+", "%20")
    }
}

/** Display-preference id and client the owner's keys are kept under on the Jellyfin server. */
private const val KEYS_PREFS = "/DisplayPreferences/sykino-automation?userId=%s&client=sykino-automation"
private const val KEYS_FIELD = "sykino.automation"

/** The owner's automation keys from the server, or null when this person can't read them (not the owner) or there are none. */
suspend fun Jellyfin.automationKeys(): AutomationKeys? {
    if (!session.isAdmin) return null
    val o = runCatching { getObj(KEYS_PREFS.format(session.userId)) }.getOrNull() ?: return null
    val keys = AutomationKeys.fromJson(o.optJSONObject("CustomPrefs")?.optString(KEYS_FIELD)?.ifBlank { null }).takeIf { !it.empty } ?: return null
    // on another device than the server, the server's own "127.0.0.1" is the server's address
    val host = runCatching { java.net.URI(session.serverUrl).host }.getOrNull()?.trim('[', ']')
    if (host == null || host in LOOPBACK || isThisDevice(host)) return keys
    return keys.copy(links = keys.links.map { it.seenFrom(host) })
}

/** A home-network address (10.x, 172.16–31.x, 192.168.x), reachable only from inside that network. */
internal fun isPrivate(host: String?): Boolean {
    val n = host?.split('.')?.map { it.toIntOrNull() ?: return false }?.takeIf { it.size == 4 } ?: return false
    return n[0] == 10 || (n[0] == 172 && n[1] in 16..31) || (n[0] == 192 && n[1] == 168)
}

internal val LOOPBACK = setOf("127.0.0.1", "localhost", "::1", "[::1]", "0:0:0:0:0:0:0:1")

/** [host] is one of this device's own addresses (the server's own computer, reached by its home or Tailscale address). */
private fun isThisDevice(host: String): Boolean = runCatching {
    java.net.NetworkInterface.getNetworkInterfaces().toList().flatMap { it.inetAddresses.toList() }
        .any { it.hostAddress.substringBefore('%') == host }
}.getOrDefault(false)

/**
 * Saves [keys] for every admin on the server, so any admin's devices can look after the downloads (only an
 * admin can do this; Jellyfin refuses one person's preferences to anyone else, tested on 12.2).
 */
suspend fun Jellyfin.saveAutomationKeys(given: AutomationKeys) {
    // services on Jellyfin's own computer are kept as "127.0.0.1", so every device finds them by Jellyfin's address,
    // even after the router gives that computer a new one
    val host = runCatching { java.net.URI(session.serverUrl).host }.getOrNull()?.trim('[', ']')
    val keys = if (host == null || host in LOOPBACK) given else given.copy(links = given.links.map { it.onJellyfinsComputer(host) })
    val custom = JSONObject().put(KEYS_FIELD, keys.toJson())
    val body = JSONObject().put("Id", "sykino-automation").put("Client", "sykino-automation")
        .put("SortBy", "SortName").put("SortOrder", "Ascending").put("RememberIndexing", false).put("RememberSorting", false)
        .put("ShowBackdrop", true).put("ShowSidebar", false).put("ScrollDirection", "Horizontal").put("CustomPrefs", custom)
    val admins = runCatching {
        getArr("/Users").objects().filter { it.optJSONObject("Policy")?.optBoolean("IsAdministrator") == true }.map { it.optString("Id") }
    }.getOrDefault(emptyList())
    for (id in (listOf(session.userId) + admins).distinct()) post(KEYS_PREFS.format(id), body)
    shareSeerr(keys[Service.Seerr]?.url)
}

/** Where Seerr is, for everyone's devices: a comment in Jellyfin's custom CSS, which anyone can read (no key in it). */
internal val SEERR_MARK = Regex("""/\* sykino-seerr: (\S+) \*/""")

/** Writes (or with null, removes) [url] as Seerr's address in Jellyfin's branding, so family members' devices find it. */
internal suspend fun Jellyfin.shareSeerr(url: String?) {
    val config = getObj("/System/Configuration/branding")
    val rest = config.optString("CustomCss").replace(SEERR_MARK, "").trim()
    val line = url?.let { "/* sykino-seerr: $it */" }
    val css = listOfNotNull(rest.ifEmpty { null }, line).joinToString("\n")
    if (css == config.optString("CustomCss").trim()) return
    config.put("CustomCss", css)
    post("/System/Configuration/branding", config)
}

/** Seerr's address as the admin shared it ([shareSeerr]), or null. */
internal suspend fun Jellyfin.sharedSeerr(): String? = runCatching {
    SEERR_MARK.find(getObj("/Branding/Configuration").optString("CustomCss"))?.groupValues?.get(1)
}.getOrNull()

/** The page of [s] that shows its API key, at [base]; null when it has no key to copy. */
fun keyPage(s: Service, base: String): String? = when (s) {
    Service.Radarr, Service.Sonarr, Service.Prowlarr, Service.Bazarr -> "${base.trimEnd('/')}/settings/general"
    Service.Seerr -> "${base.trimEnd('/')}/settings"
    else -> null
}

/**
 * Looks for automation services on the computer at [serverUrl]'s address, on their usual ports, without any key:
 * each one answers its own way (a 401 from Radarr still says it's there). Several at once, a couple of seconds.
 */
suspend fun findServices(serverUrl: String, alsoHere: Boolean = false): List<ServiceLink> = kotlinx.coroutines.coroutineScope {
    val first = runCatching { java.net.URI(serverUrl).host }.getOrNull() ?: return@coroutineScope emptyList()
    // programs that only listen on their own computer ("127.0.0.1:7878") never answer on the home-network address
    val hosts = if (alsoHere) listOf(first, "127.0.0.1").distinct() else listOf(first)
    hosts.map { h -> async { findServicesAt(h) } }.awaitAll().flatten().distinctBy { it.service }
}

private suspend fun findServicesAt(host: String): List<ServiceLink> = kotlinx.coroutines.coroutineScope {
    val quick = ServiceHttp.client.newBuilder().connectTimeout(1500, TimeUnit.MILLISECONDS).readTimeout(2500, TimeUnit.MILLISECONDS).build()
    suspend fun answers(s: Service, path: String, ok: (ServiceHttp.Response) -> Boolean): ServiceLink? {
        val link = ServiceLink(s, "http://$host:${s.port}")
        val r = runCatching { ServiceHttp(link, quick).send("GET", path) }.getOrNull() ?: return null
        return link.takeIf { ok(r) }
    }
    val checks = listOf<suspend () -> ServiceLink?>(
        { answers(Service.Seerr, "/api/v1/status") { it.code == 200 && "version" in it.text } },
        { answers(Service.Radarr, "/api/v3/system/status") { it.code == 401 || "Radarr" in it.text } },
        { answers(Service.Sonarr, "/api/v3/system/status") { it.code == 401 || "Sonarr" in it.text } },
        { answers(Service.Prowlarr, "/api/v1/system/status") { it.code == 401 || "Prowlarr" in it.text } },
        { answers(Service.Bazarr, "/") { "bazarr" in it.text.lowercase() } },
        { answers(Service.QBittorrent, "/api/v2/app/version") { it.code == 403 || it.text.startsWith("v") } },
        { answers(Service.Transmission, "/transmission/rpc") { it.code == 409 } },
        { answers(Service.Deluge, "/json") { it.code in setOf(200, 400) && "deluge" in it.text.lowercase() } },
        { answers(Service.Downarr, "/api/v1/status") { it.code in setOf(200, 401) && "downarr" in it.text.lowercase() } },
    )
    checks.map { c -> async { c() } }.awaitAll().filterNotNull()
}
