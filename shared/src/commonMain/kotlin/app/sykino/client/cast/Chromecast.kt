// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.cast

import app.sykino.sys.ConcurrentSet
import app.sykino.sys.nanoTime
import app.sykino.sys.nowMs
import app.sykino.sys.sysEnv
import app.sykino.sys.sysProp
import kotlin.concurrent.Volatile
import kotlinx.coroutines.IO
import kotlinx.io.IOException
import app.sykino.sys.ConcurrentMap
import app.sykino.sys.AtomicCount
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import app.sykino.json.JSONArray
import app.sykino.json.JSONObject

/**
 * A Chromecast, or a TV with Chromecast built-in (most Google TV, Android TV, Sony, Philips, TCL, Hisense,
 * Xiaomi…). The film plays in Sykino's own player on the TV when it opens there ([SYKINO_APP_ID]), else in Google's
 * Default Media Receiver: just the picture with its own small controls on the TV, while the phone is the remote. The TV plays on by itself when the phone locks or goes away.
 */
class Chromecast(private val host: String, private val port: Int = 8009, private val log: (String) -> Unit = {}) : Receiver {
    override val state = MutableStateFlow(RemoteState())
    private val scope = castScope(Dispatchers.IO)
    private var channel: CastChannel? = null
    private val ids = AtomicCount(1)
    private val waiting = ConcurrentMap<Int, CompletableDeferred<JSONObject>>()
    private var transportId: String? = null
    private var sessionId: String? = null
    private var mediaSessionId: Int? = null
    // a LOAD on its way: the film it replaces says it was interrupted, which isn't a stop on the TV
    @Volatile private var loading = false
    private var reader: Job? = null
    @Volatile private var lastHeard = nowMs()
    /** The player open on the TV: Sykino's own ([SYKINO_APP_ID]) when it opened, else Google's. */
    @Volatile private var appId = APP_ID
    /** Sykino's own player is playing: subtitles that move and grow, Hush, the TV's statistics. */
    val sykino get() = appId != APP_ID && transportId != null

    override suspend fun connect() = withContext(Dispatchers.IO) {
        if (channel != null) return@withContext
        val c = CastChannel.open(host, port)
        channel = c
        c.send(CastChannel.NS_CONNECTION, JSONObject().put("type", "CONNECT").put("userAgent", "Sykino"))
        reader = scope.launch {
            try { while (isActive) handle(c.read()) }
            catch (e: Exception) { if (isActive) { log("cast: connection lost: $e"); lost() } }
        }
        // both sides ping; a TV that stops answering is gone
        scope.launch {
            while (isActive) {
                delay(5000)
                runCatching { c.send(CastChannel.NS_HEARTBEAT, JSONObject().put("type", "PING")) }
                if (nowMs() - lastHeard > 20_000) { log("cast: no answer for 20 s"); lost(); break }
            }
        }
        // the media's own status, now and then, in case a change was missed
        scope.launch {
            while (isActive) {
                delay(4000)
                val t = transportId ?: continue
                runCatching { c.send(CastChannel.NS_MEDIA, JSONObject().put("type", "GET_STATUS").put("requestId", ids.getAndIncrement()), t) }
            }
        }
        receiverStatus(request(CastChannel.NS_RECEIVER, JSONObject().put("type", "GET_STATUS")))
    }

    private fun lost() {
        runCatching { channel?.close() }
        channel = null
        state.update { if (it.ended || it.closed) it else it.copy(failed = it.failed ?: "Lost the TV", buffering = false, playing = false) }
    }

    private fun handle(m: CastChannel.Message) {
        lastHeard = nowMs()
        val type = m.json.optString("type")
        when (m.namespace) {
            CastChannel.NS_HEARTBEAT -> if (type == "PING") runCatching { channel?.send(CastChannel.NS_HEARTBEAT, JSONObject().put("type", "PONG"), m.source) }
            CastChannel.NS_CONNECTION -> if (type == "CLOSE" && m.source == transportId) {
                log("cast: the TV closed the film")
                transportId = null; mediaSessionId = null
                state.update { it.copy(closed = true, playing = false, buffering = false) }
            }
            CastChannel.NS_RECEIVER -> if (type == "RECEIVER_STATUS") receiverStatus(m.json)
            NS_SYKINO -> {}
            CastChannel.NS_MEDIA -> when (type) {
                "MEDIA_STATUS" -> mediaStatus(m.json)
                "LOAD_FAILED", "LOAD_CANCELLED", "INVALID_REQUEST", "INVALID_PLAYER_STATE" -> {
                    log("cast: $type ${m.json}")
                    if (type == "LOAD_FAILED" || type == "LOAD_CANCELLED") state.update { it.copy(failed = "The TV couldn't play it", buffering = false, playing = false) }
                }
            }
        }
        val id = m.json.optInt("requestId", 0)
        if (id != 0) waiting.remove(id)?.complete(m.json)
    }

    private fun receiverStatus(o: JSONObject) {
        val s = o.optJSONObject("status") ?: return
        // (the TV's own volume is the TV remote's: the phone turns only the film's, see [setVolume])
        val app = s.optJSONArray("applications")?.let { a -> (0 until a.length()).map { a.getJSONObject(it) } }
            ?.firstOrNull { it.optString("appId") == appId }
        if (app == null && transportId != null) {
            // the TV went back to its home screen, or another app took it over
            transportId = null; mediaSessionId = null
            state.update { if (it.ended) it else it.copy(closed = true, playing = false, buffering = false) }
        }
    }

    internal fun mediaStatus(o: JSONObject) {
        val st = o.optJSONArray("status")?.optJSONObject(0) ?: return
        val player = st.optString("playerState")
        val idle = st.optString("idleReason")
        val sid = st.optInt("mediaSessionId")
        // the film a new LOAD (other subtitles, sound, a jump) replaces: its last words aren't about the new one
        if (loading && player == "IDLE") return
        if (sid != 0 && (mediaSessionId ?: 0) > sid) return
        mediaSessionId = sid.takeIf { it != 0 } ?: mediaSessionId
        st.optJSONObject("media")?.let { md -> (md.optString("contentId", null) ?: md.optString("contentUrl", null))?.let { playingUrl = it } }
        val duration = st.optJSONObject("media")?.optDouble("duration")?.takeIf { !it.isNaN() && it > 0 }
        state.update {
            it.copy(
                positionMs = (st.optDouble("currentTime", it.positionMs / 1000.0) * 1000).toLong(),
                durationMs = duration?.let { d -> (d * 1000).toLong() } ?: it.durationMs,
                playing = player == "PLAYING" || player == "BUFFERING",
                buffering = player == "BUFFERING" || player == "LOADING",
                ended = player == "IDLE" && idle == "FINISHED",
                failed = if (player == "IDLE" && idle == "ERROR") "The TV couldn't play it" else it.failed,
                closed = it.closed || (player == "IDLE" && (idle == "CANCELLED" || idle == "INTERRUPTED")),
                at = nanoTime(),
            )
        }
        st.optJSONObject("volume")?.let { v -> if (v.has("level")) state.update { it.copy(volume = v.optDouble("level").toFloat()) } }
    }

    private suspend fun request(ns: String, body: JSONObject, to: String = CastChannel.RECEIVER, timeoutMs: Long = 10_000): JSONObject {
        val c = channel ?: throw IOException("Not connected to the TV")
        val id = ids.getAndIncrement()
        val answer = CompletableDeferred<JSONObject>()
        waiting[id] = answer
        withContext(Dispatchers.IO) { c.send(ns, body.put("requestId", id), to) }
        return try { withTimeout(timeoutMs) { answer.await() } } finally { waiting.remove(id) }
    }

    private fun fire(ns: String, body: JSONObject, to: String) {
        val c = channel ?: throw IOException("Not connected to the TV")
        c.send(ns, body.put("requestId", ids.getAndIncrement()), to)
    }

    /** Opens the Default Media Receiver on the TV (or uses it when it's already open) and connects to it. */
    private suspend fun launch(): String {
        transportId?.let { return it }
        val running = request(CastChannel.NS_RECEIVER, JSONObject().put("type", "GET_STATUS"))
        // Sykino's own player first (unless this TV couldn't open it before), else Google's, which every TV has
        val own = sykinoAppId().takeIf { it.isNotEmpty() && host !in noSykino }
        var app = own?.let { id -> apps(running).firstOrNull { it.optString("appId") == id } }
            ?: apps(running).firstOrNull { it.optString("appId") == APP_ID }
        if (app == null && own != null) {
            app = runCatching { open(own, 15_000) }.onFailure { log("cast: Sykino's player didn't open ($it): Google's instead") }.getOrNull()
            if (app == null) noSykino += host
        }
        if (app == null) app = open(APP_ID, 25_000)
        app ?: throw IOException("The TV didn't open the player")
        appId = app.optString("appId")
        val t = app.optString("transportId")
        sessionId = app.optString("sessionId")
        withContext(Dispatchers.IO) {
            channel!!.send(CastChannel.NS_CONNECTION, JSONObject().put("type", "CONNECT").put("userAgent", "Sykino"), t)
        }
        transportId = t
        return t
    }

    /** Opens [id] on the TV and waits until it's up (some TVs answer before it is); null when it doesn't come. */
    private suspend fun open(id: String, timeoutMs: Long): JSONObject? {
        val r = request(CastChannel.NS_RECEIVER, JSONObject().put("type", "LAUNCH").put("appId", id), timeoutMs = timeoutMs)
        if (r.optString("type") == "LAUNCH_ERROR") throw IOException("launch error ${r.optString("reason")}")
        var app = apps(r).firstOrNull { it.optString("appId") == id }
        var tries = 0
        while (app == null && tries++ < 20) {
            delay(500)
            app = apps(request(CastChannel.NS_RECEIVER, JSONObject().put("type", "GET_STATUS"))).firstOrNull { it.optString("appId") == id }
        }
        return app
    }

    private fun apps(o: JSONObject) = o.optJSONObject("status")?.optJSONArray("applications")
        ?.let { a -> (0 until a.length()).map { a.getJSONObject(it) } }.orEmpty()

    override suspend fun load(media: CastMedia, startMs: Long) {
        val t = launch()
        // a new film plays at the TV's own volume
        state.value = RemoteState(durationMs = media.durationMs, volume = 1f)
        val meta = JSONObject().put("metadataType", 0).put("title", media.title)
            .apply { media.subtitle?.let { put("subtitle", it) } }
            // the poster first (Google's player shows that one), then the wide picture Sykino's player shows behind it
            .apply { media.imageUrl?.let { put("images", JSONArray().put(JSONObject().put("url", it)).apply { media.backdropUrl?.let { b -> put(JSONObject().put("url", b)) } }) } }
        val m = JSONObject()
            .put("contentId", media.url).put("contentUrl", media.url)
            .put("contentType", media.contentType)
            .put("streamType", "BUFFERED")
            .put("metadata", meta)
            .apply { if (media.durationMs > 0) put("duration", media.durationMs / 1000.0) }
            .apply {
                if (media.textTracks.isNotEmpty()) put("tracks", JSONArray(media.textTracks.map { tr ->
                    JSONObject().put("trackId", tr.id).put("type", "TEXT").put("subtype", "SUBTITLES")
                        .put("trackContentId", tr.url).put("trackContentType", "text/vtt").put("name", tr.name)
                        .apply { tr.language?.let { put("language", it) } }
                }))
                // white text with a soft shadow, like Sykino's own subtitles, at the person's size (and dark box)
                put("textTrackStyle", googleStyle())
            }
        if (sykino) {
            // Sykino's player draws the subtitles itself (they move, grow and shift), so the TV's own don't come
            m.remove("tracks"); m.remove("textTrackStyle")
            m.put("customData", JSONObject().put("sykino", JSONObject()
                .put("tracks", JSONArray(media.textTracks.map { JSONObject().put("id", it.id).put("url", it.url) }))
                .put("active", media.activeText ?: JSONObject.NULL)
                .put("cors", media.cors)
                .put("style", style)))
        }
        val load = JSONObject().put("type", "LOAD").put("media", m).put("autoplay", true)
            .put("currentTime", (startMs - media.offsetMs).coerceAtLeast(0) / 1000.0)
            .apply { if (!sykino) media.activeText?.let { put("activeTrackIds", JSONArray().put(it)) } }
        // (a receiver opened again counts its films from 1: the new film's number is taken as it comes)
        loading = true; mediaSessionId = null
        val r = try { request(CastChannel.NS_MEDIA, load, t, timeoutMs = 45_000) } finally { loading = false }
        // (its answer is the new film's status, which [handle] may have skipped while loading)
        mediaStatus(r)
        if (r.optString("type") != "MEDIA_STATUS") throw IOException("The TV said ${r.optString("type").ifEmpty { "no" }}")
    }

    /**
     * Back on a film already playing on the TV (after the connection dropped, or this app started again): its player
     * and where it is. Never opens a player there. [url] / [playSessionId]: only when it's that film still.
     */
    suspend fun rejoin(url: String? = null, playSessionId: String? = null) {
        val t = transportId ?: joinOpen() ?: throw IOException("Nothing playing on the TV")
        val r = request(CastChannel.NS_MEDIA, JSONObject().put("type", "GET_STATUS"), t)
        if (mediaSessionId == null) throw IOException("Nothing playing on the TV")
        mediaStatus(r)
        if (url != null) {
            val now = playingUrl
            if (now == null || (now != url && (playSessionId.isNullOrEmpty() || playSessionId !in now))) throw IOException("The TV plays something else now")
        }
    }

    /** The player already open on the TV (Sykino's or Google's), connected to; null when neither is open. */
    private suspend fun joinOpen(): String? {
        val running = apps(request(CastChannel.NS_RECEIVER, JSONObject().put("type", "GET_STATUS")))
        val own = sykinoAppId()
        val app = running.firstOrNull { own.isNotEmpty() && it.optString("appId") == own } ?: running.firstOrNull { it.optString("appId") == APP_ID } ?: return null
        appId = app.optString("appId")
        val t = app.optString("transportId").ifEmpty { return null }
        sessionId = app.optString("sessionId")
        withContext(Dispatchers.IO) { channel!!.send(CastChannel.NS_CONNECTION, JSONObject().put("type", "CONNECT").put("userAgent", "Sykino"), t) }
        transportId = t
        return t
    }

    /** The address of the film the TV has open, as its player last said. */
    @Volatile private var playingUrl: String? = null

    private fun media(body: JSONObject) {
        val t = transportId ?: throw IOException("Nothing playing on the TV")
        val id = mediaSessionId ?: throw IOException("Nothing playing on the TV")
        fire(CastChannel.NS_MEDIA, body.put("mediaSessionId", id), t)
    }

    override suspend fun play() = withContext(Dispatchers.IO) { media(JSONObject().put("type", "PLAY")); state.update { it.copy(playing = true, at = nanoTime()) } }
    override suspend fun pause() = withContext(Dispatchers.IO) {
        media(JSONObject().put("type", "PAUSE"))
        state.update { it.copy(positionMs = it.positionNow(), playing = false, at = nanoTime()) }
    }
    override suspend fun seek(ms: Long) = withContext(Dispatchers.IO) {
        media(JSONObject().put("type", "SEEK").put("currentTime", ms / 1000.0))
        state.update { it.copy(positionMs = ms, at = nanoTime()) }
    }
    override suspend fun setVolume(level: Float) = withContext(Dispatchers.IO) {
        // the film's own volume (the media's), not the TV's
        media(JSONObject().put("type", "SET_VOLUME").put("volume", JSONObject().put("level", level.coerceIn(0f, 1f).toDouble())))
        state.update { it.copy(volume = level.coerceIn(0f, 1f), muted = false) }
    }
    override suspend fun setText(id: Int?): Boolean = withContext(Dispatchers.IO) {
        if (sykino) return@withContext runCatching { fire(NS_SYKINO, JSONObject().put("type", "text").put("id", id ?: JSONObject.NULL), transportId!!) }.isSuccess
        runCatching { media(JSONObject().put("type", "EDIT_TRACKS_INFO").put("activeTrackIds", if (id == null) JSONArray() else JSONArray().put(id))) }.isSuccess
    }
    /** Subtitles' size/height/box/timing and Hush, as Sykino's player takes them (kept for the next film too). */
    var style = JSONObject()
        private set

    suspend fun setStyle(s: JSONObject) = withContext(Dispatchers.IO) {
        val before = style.toString()
        style = s
        if (sykino) runCatching { fire(NS_SYKINO, JSONObject(s.toString()).put("type", "style"), transportId!!) }
        // Google's player: only the size and the dark box can change (it can't move subtitles or soften the sound)
        else if (before != s.toString()) runCatching { media(JSONObject().put("type", "EDIT_TRACKS_INFO").put("textTrackStyle", googleStyle())) }
    }

    private fun googleStyle(): JSONObject = JSONObject()
        .put("backgroundColor", if (style.optBoolean("box")) "#000000A0" else "#00000000").put("foregroundColor", "#FFFFFFFF")
        .put("edgeType", if (style.optBoolean("box")) "NONE" else "DROP_SHADOW").put("edgeColor", "#000000AA")
        .put("fontScale", style.optInt("size", 100) / 100.0).put("fontGenericFamily", "SANS_SERIF")

    /** What the TV can show, asked of it by Sykino's player there (null with Google's). */
    suspend fun askCaps(): TvCaps? {
        val t = transportId?.takeIf { sykino } ?: return null
        return runCatching { TvCaps.from(request(NS_SYKINO, JSONObject().put("type", "caps"), t, timeoutMs = 5000)) }.getOrNull()
    }

    /** What Sykino's player on the TV is showing (picture size, dropped frames, how far ahead it has); null with Google's. */
    suspend fun tvStats(): JSONObject? {
        val t = transportId?.takeIf { sykino } ?: return null
        return runCatching { request(NS_SYKINO, JSONObject().put("type", "stats"), t, timeoutMs = 4000) }.getOrNull()
    }

    override suspend fun stop() {
        withContext(Dispatchers.IO) {
            runCatching { sessionId?.let { fire(CastChannel.NS_RECEIVER, JSONObject().put("type", "STOP").put("sessionId", it), CastChannel.RECEIVER) } }
        }
        transportId = null; mediaSessionId = null
    }

    override fun close() {
        runCatching { transportId?.let { channel?.send(CastChannel.NS_CONNECTION, JSONObject().put("type", "CLOSE"), it) } }
        runCatching { channel?.send(CastChannel.NS_CONNECTION, JSONObject().put("type", "CLOSE")) }
        scope.cancel()
        channel?.close(); channel = null
    }

    companion object {
        /** Google's Default Media Receiver: open to every app, no sign-up. */
        const val APP_ID = "CC1AD845"
        /**
         * Sykino's own player on the TV (cast-receiver/index.html), registered with Google's Cast console. Empty until
         * it is: then only Google's player is used. JB_CAST_APP_ID overrides it (tests).
         */
        const val SYKINO_APP_ID = ""
        const val NS_SYKINO = "urn:x-cast:app.sykino"
        fun sykinoAppId(): String = sysEnv("JB_CAST_APP_ID") ?: sysProp("jb.castAppId") ?: SYKINO_APP_ID
        /** TVs that couldn't open Sykino's player (blocked network, unregistered TV): Google's from then on, this run. */
        private val noSykino: MutableSet<String> = ConcurrentSet()
    }
}
