// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.cast

import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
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
import org.json.JSONArray
import org.json.JSONObject

/**
 * A Chromecast, or a TV with Chromecast built-in (most Google TV, Android TV, Sony, Philips, TCL, Hisense,
 * Xiaomi…). The film plays in Google's Default Media Receiver: just the picture with its own small controls
 * on the TV, while the phone is the remote. The TV plays on by itself when the phone locks or goes away.
 */
class Chromecast(private val host: String, private val port: Int = 8009, private val log: (String) -> Unit = {}) : Receiver {
    override val state = MutableStateFlow(RemoteState())
    private val scope = castScope(Dispatchers.IO)
    private var channel: CastChannel? = null
    private val ids = AtomicInteger(1)
    private val waiting = ConcurrentHashMap<Int, CompletableDeferred<JSONObject>>()
    private var transportId: String? = null
    private var sessionId: String? = null
    private var mediaSessionId: Int? = null
    // a LOAD on its way: the film it replaces says it was interrupted, which isn't a stop on the TV
    @Volatile private var loading = false
    private var reader: Job? = null
    @Volatile private var lastHeard = System.currentTimeMillis()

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
                if (System.currentTimeMillis() - lastHeard > 20_000) { log("cast: no answer for 20 s"); lost(); break }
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
        lastHeard = System.currentTimeMillis()
        val type = m.json.optString("type")
        when (m.namespace) {
            CastChannel.NS_HEARTBEAT -> if (type == "PING") runCatching { channel?.send(CastChannel.NS_HEARTBEAT, JSONObject().put("type", "PONG"), m.source) }
            CastChannel.NS_CONNECTION -> if (type == "CLOSE" && m.source == transportId) {
                log("cast: the TV closed the film")
                transportId = null; mediaSessionId = null
                state.update { it.copy(closed = true, playing = false, buffering = false) }
            }
            CastChannel.NS_RECEIVER -> if (type == "RECEIVER_STATUS") receiverStatus(m.json)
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
        s.optJSONObject("volume")?.let { v ->
            val level = if (v.has("level")) v.optDouble("level").toFloat() else null
            // a fixed volume (a TV whose sound the remote can't change from here) stays unshown
            val fixed = v.optString("controlType") == "fixed"
            state.update { it.copy(volume = if (fixed) null else level, muted = v.optBoolean("muted")) }
        }
        val app = s.optJSONArray("applications")?.let { a -> (0 until a.length()).map { a.getJSONObject(it) } }
            ?.firstOrNull { it.optString("appId") == APP_ID }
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
                at = System.nanoTime(),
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
        var app = apps(running).firstOrNull { it.optString("appId") == APP_ID }
        if (app == null) {
            val r = request(CastChannel.NS_RECEIVER, JSONObject().put("type", "LAUNCH").put("appId", APP_ID), timeoutMs = 25_000)
            app = apps(r).firstOrNull { it.optString("appId") == APP_ID }
            // some TVs answer the launch before the app is up: ask again until it is
            var tries = 0
            while (app == null && tries++ < 20) {
                delay(500)
                app = apps(request(CastChannel.NS_RECEIVER, JSONObject().put("type", "GET_STATUS"))).firstOrNull { it.optString("appId") == APP_ID }
            }
        }
        app ?: throw IOException("The TV didn't open the player")
        val t = app.optString("transportId")
        sessionId = app.optString("sessionId")
        withContext(Dispatchers.IO) {
            channel!!.send(CastChannel.NS_CONNECTION, JSONObject().put("type", "CONNECT").put("userAgent", "Sykino"), t)
        }
        transportId = t
        return t
    }

    private fun apps(o: JSONObject) = o.optJSONObject("status")?.optJSONArray("applications")
        ?.let { a -> (0 until a.length()).map { a.getJSONObject(it) } }.orEmpty()

    override suspend fun load(media: CastMedia, startMs: Long) {
        val t = launch()
        state.value = RemoteState(durationMs = media.durationMs, volume = state.value.volume, muted = state.value.muted)
        val meta = JSONObject().put("metadataType", 0).put("title", media.title)
            .apply { media.subtitle?.let { put("subtitle", it) } }
            .apply { media.imageUrl?.let { put("images", JSONArray().put(JSONObject().put("url", it))) } }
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
                // white text with a soft shadow, like Sykino's own subtitles
                put("textTrackStyle", JSONObject().put("backgroundColor", "#00000000").put("foregroundColor", "#FFFFFFFF")
                    .put("edgeType", "DROP_SHADOW").put("edgeColor", "#000000AA").put("fontScale", 1.0).put("fontGenericFamily", "SANS_SERIF"))
            }
        val load = JSONObject().put("type", "LOAD").put("media", m).put("autoplay", true)
            .put("currentTime", (startMs - media.offsetMs).coerceAtLeast(0) / 1000.0)
            .apply { media.activeText?.let { put("activeTrackIds", JSONArray().put(it)) } }
        // (a receiver opened again counts its films from 1: the new film's number is taken as it comes)
        loading = true; mediaSessionId = null
        val r = try { request(CastChannel.NS_MEDIA, load, t, timeoutMs = 45_000) } finally { loading = false }
        // (its answer is the new film's status, which [handle] may have skipped while loading)
        mediaStatus(r)
        if (r.optString("type") != "MEDIA_STATUS") throw IOException("The TV said ${r.optString("type").ifEmpty { "no" }}")
    }

    /** Back on a film already playing on the TV (after the connection dropped): its player and where it is. */
    suspend fun rejoin() {
        val t = launch()
        val r = request(CastChannel.NS_MEDIA, JSONObject().put("type", "GET_STATUS"), t)
        if (mediaSessionId == null) throw IOException("Nothing playing on the TV")
        mediaStatus(r)
    }

    private fun media(body: JSONObject) {
        val t = transportId ?: throw IOException("Nothing playing on the TV")
        val id = mediaSessionId ?: throw IOException("Nothing playing on the TV")
        fire(CastChannel.NS_MEDIA, body.put("mediaSessionId", id), t)
    }

    override suspend fun play() = withContext(Dispatchers.IO) { media(JSONObject().put("type", "PLAY")); state.update { it.copy(playing = true, at = System.nanoTime()) } }
    override suspend fun pause() = withContext(Dispatchers.IO) {
        media(JSONObject().put("type", "PAUSE"))
        state.update { it.copy(positionMs = it.positionNow(), playing = false, at = System.nanoTime()) }
    }
    override suspend fun seek(ms: Long) = withContext(Dispatchers.IO) {
        media(JSONObject().put("type", "SEEK").put("currentTime", ms / 1000.0))
        state.update { it.copy(positionMs = ms, at = System.nanoTime()) }
    }
    override suspend fun setVolume(level: Float) = withContext(Dispatchers.IO) {
        fire(CastChannel.NS_RECEIVER, JSONObject().put("type", "SET_VOLUME").put("volume", JSONObject().put("level", level.coerceIn(0f, 1f).toDouble())), CastChannel.RECEIVER)
        state.update { it.copy(volume = level.coerceIn(0f, 1f), muted = false) }
    }
    override suspend fun setText(id: Int?): Boolean = withContext(Dispatchers.IO) {
        runCatching { media(JSONObject().put("type", "EDIT_TRACKS_INFO").put("activeTrackIds", if (id == null) JSONArray() else JSONArray().put(id))) }.isSuccess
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
    }
}
