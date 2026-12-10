// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.cast

import app.sykino.client.data.Jellyfin
import app.sykino.json.JSONArray
import app.sykino.json.JSONObject
import app.sykino.sys.nowMs
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The film on a TV, kept on this device while it's cast. An app that closes without stopping it (an update, the
 * system ending the app) leaves the TV playing on; at the app's next start it picks that film up again, with its
 * remote and mini bar, instead of leaving it there with no way to control it from here.
 */
internal object CastResume {
    private const val KEY = "castNow"
    /** Not picked up after this long (a film left paused on a TV isn't taken up again the next evening). */
    private const val KEEP_MS = 12 * 3_600_000L

    fun save(api: Jellyfin, target: CastTarget, way: Way, itemId: String, sourceId: String?, audio: Int?, subtitle: Int?, media: CastMedia?) {
        val p = TvMemory.prefs ?: return
        val w = wayJson(way) ?: return
        p.putString(KEY, JSONObject()
            .put("at", nowMs()).put("server", api.session.serverUrl).put("user", api.session.userId)
            .put("key", target.key).put("name", target.name).putOpt("model", target.model)
            .put("way", w).put("item", itemId).putOpt("source", sourceId).putOpt("audio", audio).putOpt("subtitle", subtitle)
            .putOpt("media", media?.let(::mediaJson))
            .toString())
    }

    fun clear() { TvMemory.prefs?.putString(KEY, null) }

    /**
     * The film this device was casting when the app closed, when the TV still plays it: connected again and followed
     * as before. Null when there's none, or the TV moved on (then it's forgotten); a TV that can't be reached now is
     * looked for again at the next start, for a while.
     */
    suspend fun resume(api: Jellyfin): CastSession? {
        val o = TvMemory.prefs?.getString(KEY, null)?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return null
        if (nowMs() - o.optLong("at") > KEEP_MS || o.optString("user") != api.session.userId || o.optString("server") != api.session.serverUrl) {
            clear(); return null
        }
        val way = o.optJSONObject("way")?.let(::wayFrom) ?: run { clear(); return null }
        val media = o.optJSONObject("media")?.let(::mediaFrom)
        val itemId = o.optString("item")
        val log = Casting.log
        val r: Receiver = when (way) {
            is Way.Cast -> Chromecast(way.host, way.port, log)
            is Way.Upnp -> Dlna(way.device, log = log)
            is Way.App -> AppRemote(api, way.sessionId, way.deviceId, log)
            is Way.Wake -> { clear(); return null }
        }
        if (way !is Way.App && media == null) { clear(); return null }
        // not reachable now (another network, the TV off): kept for the next start
        val connected = withTimeoutOrNull(10_000) { runCatching { r.connect() }.onFailure { log("picking up the cast: can't reach ${o.optString("name")}: $it") }.isSuccess } ?: false
        if (!connected) { runCatching { r.close() }; return null }
        val item = runCatching { api.item(itemId) }.getOrNull()
        if (item == null) { runCatching { r.close() }; return null }
        val ours = withTimeoutOrNull(10_000) {
            runCatching {
                when (r) {
                    is Chromecast -> { r.rejoin(media!!.url, media.playSessionId); true }
                    is Dlna -> r.rejoin(media!!)
                    is AppRemote -> r.follow(itemId, item.runTimeTicks / 10_000)
                    else -> false
                }
            }.onFailure { log("picking up the cast: $it") }.getOrDefault(false)
        } ?: false
        if (!ours || Casting.session != null) {
            log("picking up the cast: ${if (ours) "another one started meanwhile" else "the TV doesn't play it any more"}")
            runCatching { r.close() }
            if (!ours) clear()
            return null
        }
        log("picking up the cast: ${way.label} still plays it")
        val target = CastTarget(o.optString("key"), o.optString("name"), o.optString("model", null), listOf(way))
        val s = CastSession(api, target, item, o.optString("source", null), o.optInt("audio", -1).takeIf { o.has("audio") }, o.optInt("subtitle", -1).takeIf { o.has("subtitle") })
        Casting.picked(api, s)
        s.rejoin(way, r, media)
        return s
    }

    private fun wayJson(w: Way): JSONObject? = when (w) {
        is Way.Cast -> JSONObject().put("kind", "cast").put("host", w.host).put("port", w.port).putOpt("model", w.model)
            .put("alts", JSONArray(w.alts)).putOpt("id", w.id)
        is Way.Upnp -> JSONObject().put("kind", "dlna").put("location", w.device.location).put("name", w.device.name).putOpt("model", w.device.model)
            .put("host", w.device.host).put("transport", w.device.transport).putOpt("rendering", w.device.rendering).putOpt("connection", w.device.connection)
        is Way.App -> JSONObject().put("kind", "app").put("session", w.sessionId).put("device", w.deviceId).put("client", w.client).put("deviceName", w.device)
        is Way.Wake -> null
    }

    private fun wayFrom(o: JSONObject): Way? = when (o.optString("kind")) {
        "cast" -> Way.Cast(o.optString("host"), o.optInt("port", 8009), o.optString("model", null),
            o.optJSONArray("alts")?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty(), o.optString("id", null))
        "dlna" -> Way.Upnp(DlnaDevice(o.optString("location"), o.optString("name"), o.optString("model", null), o.optString("host"),
            o.optString("transport"), o.optString("rendering", null), o.optString("connection", null)))
        "app" -> Way.App(o.optString("session"), o.optString("device"), o.optString("client"), o.optString("deviceName"))
        else -> null
    }

    private fun mediaJson(m: CastMedia): JSONObject = JSONObject()
        .put("url", m.url).put("type", m.contentType).put("title", m.title).putOpt("subtitle", m.subtitle).putOpt("image", m.imageUrl)
        .put("duration", m.durationMs).putOpt("backdrop", m.backdropUrl)
        .put("tracks", JSONArray(m.textTracks.map { JSONObject().put("id", it.id).put("url", it.url).put("name", it.name).putOpt("language", it.language) }))
        .putOpt("activeText", m.activeText).put("offset", m.offsetMs).put("seekable", m.seekable)
        .put("source", m.mediaSourceId).put("session", m.playSessionId).put("converted", m.converted).put("burnt", m.burnt)
        .putOpt("subtitleFile", m.subtitleFile).put("left", m.subtitlesLeftOut).put("rung", m.rung).put("cors", m.cors)
        .putOpt("stats", m.stats?.let { JSONObject().put("file", it.file).put("sent", it.sent).putOpt("why", it.why).putOpt("through", it.through) })

    private fun mediaFrom(o: JSONObject): CastMedia = CastMedia(
        url = o.optString("url"), contentType = o.optString("type"), title = o.optString("title"), subtitle = o.optString("subtitle", null),
        imageUrl = o.optString("image", null), durationMs = o.optLong("duration"), backdropUrl = o.optString("backdrop", null),
        textTracks = o.optJSONArray("tracks")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map {
            TextTrack(it.optInt("id"), it.optString("url"), it.optString("name"), it.optString("language", null))
        } }.orEmpty(),
        activeText = o.optInt("activeText", -1).takeIf { o.has("activeText") }, offsetMs = o.optLong("offset"), seekable = o.optBoolean("seekable", true),
        mediaSourceId = o.optString("source"), playSessionId = o.optString("session"), converted = o.optBoolean("converted"), burnt = o.optBoolean("burnt"),
        subtitleFile = o.optString("subtitleFile", null), subtitlesLeftOut = o.optBoolean("left"), rung = o.optInt("rung"), cors = o.optBoolean("cors", true),
        stats = o.optJSONObject("stats")?.let { CastStats(it.optString("file"), it.optString("sent"), it.optString("why", null), it.optString("through", null)) },
    )
}
