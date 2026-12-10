// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.cast

import app.sykino.sys.nanoTime
import app.sykino.sys.nowMs
import app.sykino.sys.urlEncode
import kotlinx.coroutines.IO
import app.sykino.client.data.SyncPlay
import app.sykino.client.data.Jellyfin
import kotlinx.io.IOException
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
import app.sykino.json.JSONObject

/**
 * Sykino (or another Jellyfin app) open on a TV: Jellyfin passes it the film and every button press. It plays
 * the file with its own player, so every format, sound track and subtitle works as when started on the TV.
 */
class AppRemote(
    private val api: Jellyfin, val sessionId: String, private val deviceId: String, private val log: (String) -> Unit = {},
    // Sykino on the TV says when its player opens the film; one that hasn't within this long never will (closed, or in
    // the background), so the next way is tried. Other apps don't say, so they get till the film plays.
    private val gotItMs: Long? = null,
) : Receiver {
    override val state = MutableStateFlow(RemoteState())
    override val playsFromServer get() = true
    private val scope = castScope(Dispatchers.IO)
    private var poll: Job? = null
    private var itemId: String? = null
    private var sentAt = 0L
    private var seen = false
    private var gotIt = false
    private var lastTicks = -1L
    private var lastPos = 0L
    private var commands: Set<String> = emptySet()
    private var sid = sessionId

    override suspend fun connect() { now() ?: throw IOException("The app on the TV closed") }

    // by device: the app's session id changes when it signs in again, its device id doesn't
    // throws when the server can't be reached (that's not the app closing)
    private suspend fun now(): JSONObject? = run {
        val all = api.getArr("/Sessions?deviceId=${urlEncode(deviceId)}").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }
        all.firstOrNull { it.optString("Id") == sessionId } ?: all.firstOrNull()
    }?.also { s ->
        s.optString("Id").ifEmpty { null }?.let { sid = it }
        val c = s.optJSONArray("SupportedCommands") ?: s.optJSONObject("Capabilities")?.optJSONArray("SupportedCommands")
        if (c != null) commands = (0 until c.length()).map { c.optString(it) }.toSet()
    }

    /** Starts [id] on the app at [startMs] with these tracks (Jellyfin stream indexes). */
    suspend fun playItem(id: String, startMs: Long, durationMs: Long, sourceId: String?, audio: Int?, subtitle: Int?) {
        itemId = id; seen = false; gotIt = false; lastTicks = -1; sentAt = nowMs()
        // a new film plays at the TV's own volume
        state.value = RemoteState(durationMs = durationMs, volume = 1f)
        val q = buildString {
            append("/Sessions/$sid/Playing?playCommand=PlayNow&itemIds=$id&startPositionTicks=${startMs * 10_000}")
            sourceId?.let { append("&mediaSourceId=$it") }
            audio?.let { append("&audioStreamIndex=$it") }
            subtitle?.let { append("&subtitleStreamIndex=$it") }
        }
        api.post(q, JSONObject())
        follow()
    }

    /** Follows [id], already playing in the app (this device's app started again meanwhile); false when it isn't. */
    suspend fun follow(id: String, durationMs: Long): Boolean {
        if (now()?.optJSONObject("NowPlayingItem")?.optString("Id") != id) return false
        itemId = id; seen = true; gotIt = true; lastTicks = -1; sentAt = nowMs()
        state.value = RemoteState(durationMs = durationMs, volume = 1f)
        follow()
        return true
    }

    private fun follow() {
        poll?.cancel()
        poll = scope.launch {
            var aliveAt = 0L
            while (isActive) {
                runCatching { refresh() }
                // Sykino on the TV pauses the film when this goes quiet (this app closed, the phone gone)
                if ("SendString" in commands && nowMs() - aliveAt >= SyncPlay.CAST_ALIVE_EVERY_MS) {
                    aliveAt = nowMs()
                    runCatching { general("SendString", JSONObject().put("String", SyncPlay.CAST_ALIVE)) }
                }
                delay(1000)
            }
        }
    }

    override suspend fun load(media: CastMedia, startMs: Long) = throw IOException("Use playItem")

    private suspend fun refresh() {
        val s = try { now() } catch (e: Exception) {
            // the phone can't reach the server for now: the film plays on, nothing changes
            state.update { it.copy(unreachable = true) }
            return
        }
        if (state.value.unreachable) state.update { it.copy(unreachable = false) }
        val playingThis = s?.optJSONObject("NowPlayingItem")?.optString("Id") == itemId
        val ps = s?.optJSONObject("PlayState")
        if (playingThis) seen = true
        if (playingThis || s?.optJSONObject("NowViewingItem")?.optString("Id") == itemId) gotIt = true
        val since = nowMs() - sentAt
        if (!playingThis) {
            state.update {
                when {
                    seen -> if (it.durationMs > 0 && lastPos > it.durationMs - 90_000) it.copy(ended = true, playing = false, buffering = false)
                            else it.copy(closed = true, playing = false, buffering = false)
                    since > 30_000 || (!gotIt && gotItMs != null && since > gotItMs) -> it.copy(failed = if (s == null) "The app on the TV closed" else "The app on the TV didn't start it", buffering = false)
                    else -> it
                }
            }
            return
        }
        val ticks = ps?.optLong("PositionTicks") ?: 0
        val paused = ps?.optBoolean("IsPaused") ?: false
        val pos = ticks / 10_000
        lastPos = pos
        state.update {
            // the app reports every few seconds: count on from when this report was new
            val fresh = ticks != lastTicks
            it.copy(
                positionMs = if (fresh) pos else it.positionMs,
                at = if (fresh || !it.playing) nanoTime() else it.at,
                durationMs = s?.optJSONObject("NowPlayingItem")?.optLong("RunTimeTicks")?.takeIf { t -> t > 0 }?.let { t -> t / 10_000 } ?: it.durationMs,
                playing = !paused, buffering = false,
                // (the film's volume is what the phone set: the app reports the TV's own, which isn't the phone's)
            )
        }
        lastTicks = ticks
    }

    private suspend fun playstate(cmd: String, extra: String = "") { api.post("/Sessions/$sid/Playing/$cmd$extra", JSONObject()) }
    private suspend fun general(name: String, args: JSONObject) {
        api.post("/Sessions/$sid/Command", JSONObject().put("Name", name).put("Arguments", args))
    }

    override suspend fun play() { playstate("Unpause"); state.update { it.copy(playing = true, at = nanoTime()) } }
    override suspend fun pause() { playstate("Pause"); state.update { it.copy(positionMs = it.positionNow(), playing = false, at = nanoTime()) } }
    override suspend fun seek(ms: Long) { playstate("Seek", "?seekPositionTicks=${ms * 10_000}"); state.update { it.copy(positionMs = ms, at = nanoTime()) } }
    override suspend fun setVolume(level: Float) {
        general("SetVolume", JSONObject().put("Volume", (level.coerceIn(0f, 1f) * 100).toInt().toString()))
        state.update { it.copy(volume = level.coerceIn(0f, 1f)) }
    }
    override suspend fun setText(id: Int?): Boolean {
        if ("SetSubtitleStreamIndex" !in commands) return false
        general("SetSubtitleStreamIndex", JSONObject().put("Index", (id ?: -1).toString()))
        return true
    }
    /** Switches the sound track on the TV; false when the app can't be told to. */
    suspend fun setAudio(index: Int): Boolean {
        if ("SetAudioStreamIndex" !in commands) return false
        general("SetAudioStreamIndex", JSONObject().put("Index", index.toString()))
        return true
    }
    /** The film's volume can be turned from here (Sykino's players take SetVolume as the film's own loudness). */
    val hasVolume get() = "SetVolume" in commands
    override suspend fun stop() { poll?.cancel(); runCatching { playstate("Stop") } }
    override fun close() { scope.cancel() }
}
