// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.cast

import app.sykino.sys.nanoTime
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.StateFlow

/**
 * Where casting's background work runs: one job failing never stops the others, and an unexpected error is
 * written to the log instead of closing the app (a TV can answer anything).
 */
fun castScope(dispatcher: CoroutineDispatcher): CoroutineScope =
    CoroutineScope(SupervisorJob() + dispatcher + CoroutineExceptionHandler { _, e -> runCatching { Casting.log("unexpected: $e") } })

/** What the TV is doing, as far as the phone knows. */
data class RemoteState(
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val playing: Boolean = false,
    /** Loading or waiting for more of the film. */
    val buffering: Boolean = true,
    /** 0..1, null while the TV hasn't said (or can't be turned up and down from here). */
    val volume: Float? = null,
    val muted: Boolean = false,
    /** The film played to its end. */
    val ended: Boolean = false,
    /** The TV couldn't play it (or closed it): a short reason. */
    val failed: String? = null,
    /** The TV closed the film itself (someone pressed Back or Home on it, or cast something else). */
    val closed: Boolean = false,
    /** The TV doesn't answer for now (the phone's Wi-Fi dropped for a moment): the film plays on there, the phone waits. */
    val unreachable: Boolean = false,
    /** When [positionMs] was true (System.nanoTime). */
    val at: Long = nanoTime(),
) {
    /** Where the film is now: counted on from the last report while it plays. */
    fun positionNow(): Long {
        val p = if (playing && !buffering) positionMs + (nanoTime() - at) / 1_000_000 else positionMs
        return if (durationMs > 0) p.coerceIn(0, durationMs) else p.coerceAtLeast(0)
    }
    /** It started: the TV played some of it or has it paused (the stream works). */
    val started get() = !buffering && (playing || positionMs > 0)
}

/** A subtitle file the TV can show beside the film (WebVTT). */
data class TextTrack(val id: Int, val url: String, val name: String, val language: String?)

/** One way of sending this film to a TV: the address it plays, and what it's called. */
data class CastMedia(
    val url: String,
    val contentType: String,
    val title: String,
    val subtitle: String?,
    val imageUrl: String?,
    val durationMs: Long,
    /** A wide picture of the film or show, behind the poster while Sykino's player on the TV gets it ready. */
    val backdropUrl: String? = null,
    /** Subtitles the TV can switch on and off by itself (Chromecast); others burn them into the picture. */
    val textTracks: List<TextTrack> = emptyList(),
    val activeText: Int? = null,
    /** The stream starts this far into the film (a conversion started at the resume point): the TV's clock starts at 0 there. */
    val offsetMs: Long = 0,
    /** The TV can jump around in this stream by itself; otherwise a jump loads it again from there. */
    val seekable: Boolean = true,
    /** For Jellyfin's records and to stop its conversion afterwards. */
    val mediaSourceId: String = "",
    val playSessionId: String = "",
    val converted: Boolean = false,
    /** The picked subtitles are drawn into the picture by the server. */
    val burnt: Boolean = false,
    /** A DLNA TV's subtitles as their own file (SRT), shown by the TV itself. */
    val subtitleFile: String? = null,
    /** The picked subtitles can't be shown on this TV (picture subtitles on an older TV). */
    val subtitlesLeftOut: Boolean = false,
    /** Which try this was (see [CastPlan]): the next one is used when this one fails. */
    val rung: Int = 0,
    /** The server answers with the header a TV's browser needs to reach the sound (Sykino's player's Hush). */
    val cors: Boolean = true,
    /** How it's sent, for the remote's statistics: the file's picture and sound, and what the TV gets of them. */
    val stats: CastStats? = null,
)

/** How a film goes to the TV, for the cast remote's statistics. */
data class CastStats(
    val file: String,          // "4K HEVC HDR10 · 62 Mbps · TrueHD 7.1"
    val sent: String,          // "As it is" / "1080p H.264 · 9.6 Mbps · AAC stereo"
    val why: String?,          // "The TV can't play HEVC" (Jellyfin's reasons, in words)
    val through: String?,      // "Through this phone" when the relay passes it on
)

/** A TV (or app) the film is playing on. Every call may throw when the TV isn't there any more. */
interface Receiver : AutoCloseable {
    val state: StateFlow<RemoteState>
    /** Whether the TV takes the film's address ([load]) or plays it from the server by itself (a Jellyfin app). */
    val playsFromServer: Boolean get() = false
    suspend fun connect()
    suspend fun load(media: CastMedia, startMs: Long)
    suspend fun play()
    suspend fun pause()
    suspend fun seek(ms: Long)
    /**
     * The film's own loudness, 0 to 1, within the TV's volume (which stays the TV remote's): 1 is as loud as the TV is
     * set, never louder. Each film starts at 1, so casting never changes how loud the TV is.
     */
    suspend fun setVolume(level: Float)
    /** Shows subtitles [id] (null = off) without loading the film again; false when this TV can't. */
    suspend fun setText(id: Int?): Boolean = false
    /** Stops the film on the TV (it goes back to its home screen). */
    suspend fun stop()
}
