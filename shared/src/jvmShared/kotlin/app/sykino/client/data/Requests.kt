// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.net.URI

/**
 * Asking for films and shows that aren't on the server yet, through Seerr, for whoever is signed in. Admins use
 * the automation keys; everyone else has their own Seerr session, made from their Jellyfin name and password
 * when they sign in to Sykino ([signInQuietly]) and kept, so they never type anything for it. Seerr is found
 * by itself: where the keys say, or next to Jellyfin on its usual port.
 */
class Requests(private val api: Jellyfin) {
    /** Where this person stands: still looking, no Seerr here, needs their password once, or ready. */
    enum class State { Looking, None, NeedsPassword, Ready }

    var state by mutableStateOf(State.Looking)
        private set
    /** Admins (or anyone Seerr lets approve) see the Requests list and can say yes or no. */
    var approves by mutableStateOf(false)
        private set
    /** Their requests go through without waiting for anyone. */
    var autoApproved by mutableStateOf(false)
        private set

    private var client: SeerrClient? = null
    private val lock = Mutex()
    /** Titles and posters of requests already looked up. */
    val known = mutableMapOf<String, Findable>()

    /** The Seerr to use, found once (and again after [forget]); null when there's none or no way in yet. */
    suspend fun seerr(): SeerrClient? = lock.withLock {
        client?.let { return it }
        val keys = runCatching { api.automationKeys() }.getOrNull()
        val link = keys?.get(Service.Seerr)?.reachFrom(api.session.serverUrl)
        if (link != null) {
            val c = SeerrClient(link)
            val me = runCatching { c.me() }.getOrNull()
            if (me != null) { approves = true; autoApproved = true; state = State.Ready; client = c; return c }
        }
        val url = link?.url ?: findSeerr(api) ?: run { state = State.None; return null }
        val c = SeerrClient(ServiceLink(Service.Seerr, url), cookie = api.session.seerrCookie)
        val me = if (c.cookie != null) runCatching { c.me() }.getOrNull() else null
        if (me == null) { state = State.NeedsPassword; return null }
        approves = me.approves; autoApproved = me.autoApproved
        state = State.Ready
        client = c
        c
    }

    /**
     * Films deleted from the disk that Seerr still calls "on your server" (it only notices on its own slow scans):
     * every Seerr entry whose Jellyfin item is gone is cleared, so it can be asked for again, and Radarr stops
     * wanting the film, so it doesn't download it again by itself. Downloads whose files were deleted from the
     * folder are tidied away the same way ([Board.downloads]). Owners only, on a pull-down. Returns how many were cleared.
     */
    suspend fun clearDeleted(): Int {
        val seerr = seerr() ?: return 0
        if (!approves) return 0
        val keys = runCatching { api.automationKeys() }.getOrNull()?.reachFrom(api.session.serverUrl)
        keys?.let { runCatching { Board(it).downloads() } }
        val radarr = keys?.get(Service.Radarr)?.let(::ArrClient)
        val listed = runCatching { seerr.onServer() }.getOrNull() ?: return 0
        if (listed.isEmpty()) return 0
        val there = api.stillThere(listed.map { it.jellyfinId }) ?: return 0
        // the server answered with none at all: something is wrong with it, not with every film
        if (there.isEmpty()) return 0
        return listed.filter { it.jellyfinId !in there }.count { m ->
            if (!m.tv && m.tmdbId > 0) radarr?.let { runCatching { it.stopWantingFilm(m.tmdbId) } }
            seerr.forget(m.mediaId)
        }
    }

    /** Signs in to Seerr with this person's Jellyfin password (once, when the kept session has run out). */
    suspend fun signIn(password: String): String? {
        val url = findSeerr(api) ?: return "Can't find the requests server"
        val c = SeerrClient(ServiceLink(Service.Seerr, url))
        c.signIn(api.session.userName, password)?.let { return it }
        api.session.seerrCookie = c.cookie
        forget()
        seerr()
        return null
    }

    /** Looks again next time (keys or a session changed). */
    fun forget() { client = null; state = State.Looking }

    companion object {
        /** For sign-in's own Seerr session, which never holds the sign-in up. */
        val background = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        /**
         * Where Seerr answers for this device: the address the admin shared on the server, else Seerr's usual port
         * on the same computer as Jellyfin (where Sykino's own setup puts it).
         */
        suspend fun findSeerr(api: Jellyfin): String? {
            val serverUrl = api.session.serverUrl
            val shared = api.sharedSeerr()?.let { ServiceLink(Service.Seerr, it).reachFrom(serverUrl).url }
            val host = runCatching { URI(serverUrl) }.getOrNull()?.takeIf { it.host != null }
            val usual = host?.let { URI(it.scheme ?: "http", null, it.host, Service.Seerr.port, null, null, null).toString() }
            return listOfNotNull(shared, usual).distinct().firstOrNull { url ->
                runCatching { SeerrClient(ServiceLink(Service.Seerr, url)).version() }.isSuccess
            }
        }

        /** Right after a Jellyfin sign-in: the same name and password open this person's Seerr session too. Quiet when there's no Seerr. */
        suspend fun signInQuietly(api: Jellyfin, name: String, password: String) {
            val url = findSeerr(api) ?: return
            val c = SeerrClient(ServiceLink(Service.Seerr, url))
            if (runCatching { c.signIn(name, password) }.getOrNull() == null) api.session.seerrCookie = c.cookie
        }
    }
}

/**
 * The same service seen from this device: an address on "this computer" (127.0.0.1, localhost) means the
 * computer that runs Jellyfin, so on a phone or TV it becomes that computer's address.
 */
fun ServiceLink.reachableFrom(serverUrl: String): ServiceLink {
    val mine = runCatching { URI(url) }.getOrNull() ?: return this
    if (mine.host !in setOf("127.0.0.1", "localhost", "::1")) return this
    val server = runCatching { URI(serverUrl).host }.getOrNull() ?: return this
    if (server in setOf("127.0.0.1", "localhost", "::1")) return this
    return copy(url = URI(mine.scheme, mine.userInfo, server, mine.port, mine.path, mine.query, null).toString())
}

/**
 * [reachableFrom], and when that address doesn't answer from this device (another network's, say a Tailscale
 * address on a phone at home), the same port on the computer this device reaches Jellyfin at, if that answers.
 * Only for this device: what's saved stays as the owner set it.
 */
suspend fun ServiceLink.reachFrom(serverUrl: String): ServiceLink {
    val near = reachableFrom(serverUrl)
    val mine = runCatching { URI(near.url) }.getOrNull()?.takeIf { it.host != null } ?: return near
    val server = runCatching { URI(serverUrl).host }.getOrNull() ?: return near
    if (mine.host == server || answers(mine.host, port(mine))) return near
    if (!answers(server, port(mine))) return near
    return near.copy(url = URI(mine.scheme, mine.userInfo, server, mine.port, mine.path, mine.query, null).toString())
}

/** Every link in [keys] as this device reaches it ([reachFrom]), all at once. */
suspend fun AutomationKeys.reachFrom(serverUrl: String): AutomationKeys = kotlinx.coroutines.coroutineScope {
    copy(links = links.map { l -> async { l.reachFrom(serverUrl) } }.map { it.await() })
}

private fun port(u: URI) = if (u.port > 0) u.port else if (u.scheme == "https") 443 else 80

/** Whether something listens at [host]:[port], within a second and a half. */
private suspend fun answers(host: String, port: Int): Boolean = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
    runCatching { java.net.Socket().use { it.connect(java.net.InetSocketAddress(host, port), 1500) }; true }.getOrDefault(false)
}
