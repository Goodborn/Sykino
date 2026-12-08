// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.data

import app.sykino.sys.synced
import app.sykino.sys.sysProp
import kotlinx.coroutines.IO
import app.sykino.client.Platform
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import app.sykino.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * "Send a problem report": what's going on with this device, its server and the last things Sykino did, sent to the
 * Sykino team's inbox. Passwords, keys and addresses are taken out first. One that can't go now waits and goes later.
 */
object ProblemReport {
    private const val INBOX = "https://inbox.sykino-reports.workers.dev/report"
    private val lines = ArrayDeque<String>()
    private val client by lazy { OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS).build() }

    /** Keeps the last few hundred things Sykino noted (casting and the like), for the next report. */
    fun log(line: String) = synced(lines) {
        lines.addLast("${java.time.LocalTime.now().withNano(0)} $line")
        while (lines.size > 400) lines.removeFirst()
    }

    /** A crash is kept for the next report (the app is going down, so it can't be sent now). */
    fun watchCrashes(platform: Platform) {
        val before = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            runCatching { platform.prefs("problemReport").putString("crash", "${java.time.Instant.now()} on ${t.name}\n${e.stackTraceToString().take(20_000)}") }
            before?.uncaughtException(t, e)
        }
    }

    /** Builds and sends a report; [progress] goes 0..1 on the way. True once it's in. */
    suspend fun send(api: Jellyfin?, platform: Platform, where: String, progress: (Float) -> Unit): Boolean {
        progress(0.1f)
        val prefs = platform.prefs("problemReport")
        val server = api?.let { a ->
            runCatching { withContext(Dispatchers.IO) { JSONObject(a.call("GET", a.session.serverUrl.trimEnd('/') + "/System/Info/Public")) } }.getOrNull()
        }
        progress(0.3f)
        val log = buildString {
            prefs.getString("crash", null)?.let { append("=== Last crash ===\n").append(it).append("\n\n") }
            append("=== Sykino ===\n")
            synced(lines) { lines.forEach { append(it).append('\n') } }
            val system = runCatching { platform.recentLog() }.getOrDefault("")
            if (system.isNotBlank()) append("\n=== Device log ===\n").append(system.takeLast(150_000))
        }
        progress(0.5f)
        val report = JSONObject()
            .put("app", if (platform.beta) "Sykino Beta" else "Sykino")
            .put("version", platform.versionName)
            .put("channel", platform.updateChannel)
            // a phone's or TV's model; a PC's own name is often its owner's ("Anna-PC"), so only what kind of PC it is
            .put("device", (if (platform.isPc) "${sysProp("os.name")} PC" else platform.deviceName) + if (platform.isTv) " (TV)" else "")
            .put("system", "${sysProp("os.name")} ${sysProp("os.version")}")
            .put("where", where)
            .put("deviceId", (api?.session?.deviceId ?: platform.deviceName).hashCode().toString(16))
            .put("signedIn", api != null)
            .put("jellyfin", server?.optString("Version") ?: "not reachable")
            .put("log", clean(log, names = listOfNotNull(platform.deviceName, api?.session?.serverName, api?.session?.userName,
                sysProp("user.name"))))
        progress(0.6f)
        val ok = post(report.toString(), api)
        progress(1f)
        if (ok) prefs.putString("crash", null) else prefs.putString("waiting", report.toString())
        return ok
    }

    /** A report that couldn't go before goes now, quietly. */
    suspend fun sendWaiting(platform: Platform, api: Jellyfin? = null) {
        val prefs = platform.prefs("problemReport")
        val waiting = prefs.getString("waiting", null) ?: return
        if (post(waiting, api)) { prefs.putString("waiting", null); prefs.putString("crash", null) }
    }

    private suspend fun post(json: String, api: Jellyfin?): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            client.newCall(Request.Builder().url(INBOX).post(json.toRequestBody("application/json".toMediaType())).build()).execute().use { it.isSuccessful }
        }.getOrDefault(false) || (api != null && toServer(json, api))
    }

    /**
     * The inbox can't be reached (some networks block it): the report goes to the person's own Jellyfin server
     * instead, as an app log its admin finds in the server's log folder (Jellyfin's own place for these).
     */
    private fun toServer(json: String, api: Jellyfin): Boolean = runCatching {
        val o = JSONObject(json)
        val text = buildString {
            for (k in o.keys()) if (k != "log") append(k).append(": ").append(o.opt(k)).append('\n')
            append('\n').append(o.optString("log"))
        }
        api.http.newCall(Request.Builder().url(api.session.serverUrl.trimEnd('/') + "/ClientLog/Document")
            .header("Authorization", api.authHeader())
            .post(text.toRequestBody("text/plain".toMediaType())).build()).execute().use { it.isSuccessful }
    }.getOrDefault(false)

    /**
     * Takes out what's nobody else's business: keys, tokens, passwords, addresses, e-mails, network and hardware
     * addresses, and [names] (this computer's, the server's and the person's own) wherever they show up.
     */
    fun clean(s: String, names: List<String> = emptyList()): String = names.filter { it.trim().length >= 3 }.distinct()
        .sortedByDescending { it.length }
        .fold(s) { acc, n -> acc.replace(Regex("(?i)" + Regex.escape(n.trim())), "•name•") }
        .replace(Regex("""(?i)(api_?key|token|password|pw|secret|auth[a-z]*)(["']?\s*[=:]\s*["']?)[^\s"'&,;}]+"""), "$1$2•••")
        .replace(Regex("""(?i)(Bearer|MediaBrowser[^"\n]*Token=")\s*[^\s"]+"""), "$1 •••")
        .replace(Regex("""[\w.+-]+@[\w-]+\.[\w.]+"""), "•@•")
        .replace(Regex("""\b\d{1,3}(\.\d{1,3}){3}\b"""), "x.x.x.x")
        .replace(Regex("""\b([0-9a-fA-F]{1,4}:){3,7}[0-9a-fA-F]{1,4}\b"""), "x:x::x")
        .replace(Regex("""(?i)\b[0-9a-f]{32,}\b"""), "•••")
        .replace(Regex("""(?i)(https?|wss?)://[^/\s"']+"""), "$1://•••")
        // network names (nas.local, tv.lan, laptop.tail1234.ts.net) and hardware addresses (aa:bb:cc:dd:ee:ff)
        .replace(Regex("""(?i)\b[a-z0-9][a-z0-9-]*(\.[a-z0-9-]+)*\.(local|lan|home|internal|localdomain|ts\.net|home\.arpa)\b"""), "•host•")
        .replace(Regex("""(?i)\b([0-9a-f]{2}[:-]){5}[0-9a-f]{2}\b"""), "xx:xx:xx:xx:xx:xx")
        .replace(Regex("""/home/[^/\s"']+"""), "/home/•")
        .replace(Regex("""(?i)C:\\Users\\[^\\\s"']+"""), """C:\\Users\\•""")
}
