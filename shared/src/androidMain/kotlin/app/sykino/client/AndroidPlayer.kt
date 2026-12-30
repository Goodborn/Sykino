// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import android.app.Activity
import android.media.audiofx.DynamicsProcessing
import android.content.Context
import android.content.pm.ActivityInfo
import android.view.KeyEvent as AndroidKey
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.withFrameNanos
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.border
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.scale
import androidx.compose.animation.core.animateFloat
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import app.sykino.client.data.Chapter
import app.sykino.client.data.meaningful
import app.sykino.client.data.timedSubtitles
import coil3.compose.AsyncImage
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import app.sykino.client.ui.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioCapabilities
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.SubtitleView
import androidx.media3.ui.compose.PlayerSurface
import androidx.media3.ui.compose.SURFACE_TYPE_SURFACE_VIEW
import androidx.media3.ui.compose.modifiers.resizeWithContentScale
import androidx.media3.ui.compose.state.rememberPresentationState
import app.sykino.client.data.Item
import app.sykino.client.res.logo
import androidx.compose.animation.core.tween
import app.sykino.client.data.Jellyfin
import app.sykino.client.data.PlayInfo
import app.sykino.client.data.Settings
import app.sykino.client.data.formatClock
import app.sykino.client.ui.Jb
import app.sykino.client.ui.JbButton
import app.sykino.client.ui.JbIcons
import app.sykino.client.ui.LocalIsTv
import app.sykino.client.ui.Spinner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Reports that must outlive the player screen (the "stopped" report on exit). */
private val reportScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

@OptIn(UnstableApi::class)
private fun buildPlayer(context: Context, api: Jellyfin, passthrough: Boolean, dolbyVision: Boolean = true): ExoPlayer {
    val http = OkHttpDataSource.Factory(app.sykino.sys.JvmHttp.client)
        .setDefaultRequestProperties(mapOf("Authorization" to api.authHeader()))
    // The device's own decoders (sound it can't decode is converted by the server, see DeviceCaps).
    // Passthrough off: pretend the output is plain stereo PCM, so surround audio is decoded here.
    val renderers = object : DefaultRenderersFactory(context) {
        override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean): AudioSink? =
            if (passthrough) super.buildAudioSink(context, enableFloatOutput, enableAudioTrackPlaybackParams)
            else DefaultAudioSink.Builder(context)
                .setAudioCapabilities(AudioCapabilities.DEFAULT_AUDIO_CAPABILITIES)
                .setEnableFloatOutput(enableFloatOutput)
                .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                .build()
    }
        .setEnableDecoderFallback(true)
        // No Dolby Vision: its decoders are left out, so Media3 plays the HDR10, HLG or SDR picture underneath
        .apply { if (!dolbyVision) setMediaCodecSelector { mime, secure, tunneling ->
            if (mime == androidx.media3.common.MimeTypes.VIDEO_DOLBY_VISION) emptyList()
            else androidx.media3.exoplayer.mediacodec.MediaCodecSelector.DEFAULT.getDecoderInfos(mime, secure, tunneling)
        } }
    return ExoPlayer.Builder(context, renderers)
        // downloaded films play from the phone's own storage; everything else goes through the signed-in client
        .setMediaSourceFactory(DefaultMediaSourceFactory(androidx.media3.datasource.DefaultDataSource.Factory(context, StartTimeFix.Factory(http))))
        // starts once 1 s is in (not 2.5), carries on 2 s after running dry (not 5), and fetches up to 2 minutes
        // ahead (not 50 s) to ride out Wi-Fi and Tailscale dips; the memory it may take follows what the app may use
        // on this device (see DeviceClass), so a 4K film can't run a small TV stick out of memory
        .setLoadControl(androidx.media3.exoplayer.DefaultLoadControl.Builder()
            .setBufferDurationsMs(minOf(30_000, app.sykino.client.data.DeviceClass.playerAheadMs), app.sykino.client.data.DeviceClass.playerAheadMs, 1_000, 2_000)
            .setTargetBufferBytes(app.sykino.client.data.DeviceClass.playerBufferBytes)
            .setBackBuffer(15_000, true)
            .build())
        .setHandleAudioBecomingNoisy(true)
        .setAudioAttributes(
            AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(),
            true,
        )
        .build()
}

/**
 * Hush: loud scenes brought down and quiet ones (voices) lifted, with a limiter so nothing jumps out.
 * One compressor band over the whole range, the same on every channel.
 */
private fun hushEffect(session: Int): DynamicsProcessing {
    val channels = 8   // enough for 7.1; stereo simply uses the first two
    val mbc = DynamicsProcessing.Mbc(true, true, 1).apply {
        setBand(0, DynamicsProcessing.MbcBand(true, 20_000f, 10f, 250f, 4f, -26f, 6f, -90f, 1f, 0f, 8f))
    }
    val config = DynamicsProcessing.Config.Builder(DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION, channels, false, 0, true, 1, false, 0, true)
        .setMbcAllChannelsTo(mbc)
        .setLimiterAllChannelsTo(DynamicsProcessing.Limiter(true, true, 0, 1f, 60f, 10f, -3f, 0f))
        .build()
    return DynamicsProcessing(0, session, config).apply { enabled = true }
}

private fun mediaItem(info: PlayInfo): MediaItem = MediaItem.Builder()
    .setUri(info.url)
    .apply { if (info.converted) setMimeType(MimeTypes.APPLICATION_M3U8) }
    .setSubtitleConfigurations(info.subtitles.mapNotNull { s ->
        val mime = when (s.codec) {
            "srt", "subrip" -> MimeTypes.APPLICATION_SUBRIP
            "ass", "ssa" -> MimeTypes.TEXT_SSA
            "vtt", "webvtt" -> MimeTypes.TEXT_VTT
            else -> null
        } ?: return@mapNotNull null
        MediaItem.SubtitleConfiguration.Builder(android.net.Uri.parse(s.url))
            .setMimeType(mime)
            .setLanguage(s.language)
            .setLabel(s.title)
            .build()
    })
    .build()


@OptIn(UnstableApi::class)
private fun choices(tracks: Tracks, type: Int): List<TrackChoice> {
    val out = mutableListOf<TrackChoice>()
    for (g in tracks.groups) {
        if (g.type != type) continue
        for (i in 0 until g.length) {
            if (!g.isTrackSupported(i)) continue
            val f = g.getTrackFormat(i)
            val lang = f.language?.takeIf { it != "und" }?.let { java.util.Locale.forLanguageTag(it).displayLanguage }
            val extra = buildList {
                if (type == C.TRACK_TYPE_AUDIO) {
                    codecName(f.sampleMimeType)?.let { add(it) }
                    if (f.channelCount > 0) add(if (f.channelCount == 6) "5.1" else if (f.channelCount == 8) "7.1" else "${f.channelCount}ch")
                }
                if (f.selectionFlags and C.SELECTION_FLAG_FORCED != 0) add("forced")
            }.joinToString(" · ")
            val name = f.label ?: lang ?: "Track ${out.size + 1}"
            out += TrackChoice(if (extra.isEmpty()) name else "$name  ·  $extra", g.isTrackSelected(i), g to i)
        }
    }
    return out
}

@OptIn(UnstableApi::class)
@Composable
fun PlayerScreen(api: Jellyfin, settings: Settings, start: Item, fromStart: Boolean, sourceId: String?, onClose: () -> Unit) {
    val context = LocalContext.current
    val view = LocalView.current
    val isTv = LocalIsTv.current
    val scope = rememberCoroutineScope()
    // a new one for every next episode or film, as if it were opened again (see play)
    var player by remember { mutableStateOf(buildPlayer(context, api, settings.passthrough, settings.picture == Settings.Picture.Auto)) }
    val presentation = rememberPresentationState(player)

    var current by remember { mutableStateOf<Item?>(null) }
    var info by remember { mutableStateOf<PlayInfo?>(null) }
    var offline by remember { mutableStateOf(false) }
    // the film whose starting sound and subtitles were already set (once per film)
    var appliedTracks by remember { mutableStateOf<String?>(null) }
    // admins with Bazarr: subtitles' timing fixed, or translated, on the server
    val subTools = remember { SubtitleTools(api, scope) }
    // where "Skip intro / credits" jumps to while its button shows (OK on the remote does it)
    var skipTo by remember { mutableStateOf<Long?>(null) }
    // "Smoother playback": this film converted by the server, offered only when it keeps stuttering
    var smoother by remember { mutableStateOf(false) }
    var stutterOffered by remember { mutableStateOf(false) }
    val platform = LocalPlatform.current
    var error by remember { mutableStateOf<String?>(null) }         // fatal: the calm error screen
    var networkLost by remember { mutableStateOf(false) }             // that error is the network's
    var cantDecode by remember { mutableStateOf(false) }              // that error is this device's decoder
    var reconnecting by remember { mutableStateOf(false) }            // dropped mid-film, quietly trying again
    var nextFilm by remember { mutableStateOf<Item?>(null) }          // the next film of its collection
    var nextDismissed by remember { mutableStateOf(false) }
    var ended by remember { mutableStateOf(false) }
    var started by remember { mutableStateOf(false) }
    var isPlaying by remember { mutableStateOf(false) }
    var buffering by remember { mutableStateOf(true) }
    // until the file is open: where it will start and how long it is, so the seek bar starts at the resume point
    var startAt by remember { mutableLongStateOf(if (fromStart) 0L else start.positionTicks / 10_000) }
    var runtimeMs by remember { mutableLongStateOf(start.runTimeTicks / 10_000) }
    var position by remember { mutableLongStateOf(startAt) }
    var duration by remember { mutableLongStateOf(runtimeMs) }
    var tracks by remember { mutableStateOf(Tracks.EMPTY) }
    var cues by remember { mutableStateOf<CueGroup?>(null) }
    // subtitle timing for the film playing (+ later, - earlier). ExoPlayer can't shift subtitles, so
    // while it isn't 0 the track's lines come from the server and are drawn at the shifted time
    var subDelay by remember { mutableLongStateOf(0L) }
    var controls by remember { mutableStateOf(true) }
    var poke by remember { mutableIntStateOf(0) }
    var menu by remember { mutableStateOf<Int?>(null) } // C.TRACK_TYPE_AUDIO / TEXT, or SLEEP_MENU
    var sleepAt by remember { mutableLongStateOf(0L) }     // wall-clock ms, 0 = off
    // a phone casting here turns the film's own loudness (0..1) within the TV's volume; each film starts at full
    var castGain by remember { mutableFloatStateOf(1f) }
    var sleepLength by remember { mutableLongStateOf(1L) }  // how long the running timer was set for, ms
    var sleepAfterEpisode by remember { mutableStateOf(false) }
    var viewMode by remember { mutableStateOf(runCatching { ViewMode.valueOf(settings.viewMode) }.getOrDefault(ViewMode.Fit)) }
    var brightness by remember { mutableFloatStateOf(-1f) }   // -1 = the phone's own setting
    var chapters by remember { mutableStateOf<List<Chapter>>(emptyList()) }
    var showChapters by remember { mutableStateOf(false) }
    var showEpisodes by remember { mutableStateOf(false) }
    var switching by remember { mutableStateOf(false) }
    var showStats by remember { mutableStateOf(false) }
    val stats = remember { PlaybackStats() }
    var jumpedAt by remember { mutableLongStateOf(System.currentTimeMillis()) }   // start or last seek
    val playFocus = remember { FocusRequester() }
    // where the remote is: on something of the player (anyFocus), or on the player itself only (rootFocused)
    var anyFocus by remember { mutableStateOf(false) }
    var rootFocused by remember { mutableStateOf(false) }
    fun remoteSomewhere() = anyFocus && !rootFocused
    val seekFocus = remember { FocusRequester() }
    // the controls came up from skipping with the remote: it lands on the seek bar, so the next presses skip on
    // (with the buttons in the middle it stays on play, which skips with left and right itself)
    var fromSkip by remember { mutableStateOf(false) }
    val rootFocus = remember { FocusRequester() }

    // the lock: a child watching can't stop, skip or leave the film
    val lock = remember { PlayerLock() }
    // "Still watching?" after a few episodes in a row with nobody pressing anything
    val still = remember { StillWatching() }
    // (never in a watch party: episodes move on there by the host, not by playing on)
    fun carryOn() { if (still.dimmed) player.play(); still.pressed() }
    fun show() { if (lock.locked) return; if (still.active) { carryOn(); return }; still.pressed(); controls = true; poke++ }
    // the controls are on screen (not just asked for: the film's end and an error draw no controls)
    fun controlsShown() = controls && error == null && !ended

    // Watch together: in a room, play / pause / seek are asked of the room, and RoomSync
    // carries out what the server decides for everyone
    val room = LocalSyncPlay.current
    val inRoom = room?.room != null
    fun seekTo(ms: Long) { if (inRoom) room!!.requestSeek(ms) else player.seekTo(ms) }
    fun togglePause() {
        if (!inRoom) player.playWhenReady = !player.playWhenReady
        else if (player.playWhenReady) room!!.requestPause() else room!!.requestPlay()
    }

    val skipMs = settings.skipSeconds * 1000L
    fun jump(ms: Long) {
        val d = player.duration
        // not quite to the end: a seek onto the very last frame can leave the player waiting there
        seekTo((player.currentPosition + ms).let { if (d > 0) it.coerceIn(0, (d - 1000).coerceAtLeast(0)) else it.coerceAtLeast(0) })
        show()
    }

    fun stopReport() {
        val it = current ?: return
        val inf = info ?: return
        android.util.Log.i("Sykino", "leaving ${it.title} at ${player.currentPosition / 1000}s (started=$started, downloaded=$offline)")
        if (!started) return
        val pos = player.currentPosition
        started = false
        // the show's sound and subtitles, for its next episode (a conversion carries the ones it started with)
        if (!inf.converted && !offline) runCatching {
            val groups = player.currentTracks.groups
            val audio = groups.filter { it.type == C.TRACK_TYPE_AUDIO }.indexOfFirst { it.isSelected }.takeIf { it >= 0 }
            val text = groups.filter { it.type == C.TRACK_TYPE_TEXT }.indexOfFirst { it.isSelected }.takeIf { it >= 0 }
            ShowTracks.remember(platform.prefs("tracks"), it, inf.source, audio, text)
        }
        // a downloaded film remembers where it was left, and tells the server when it can
        if (offline) platform.downloads?.let { d ->
            val dur = player.duration
            d.rememberPosition(it.id, pos, dur > 0 && pos >= dur * 0.92)
            reportScope.launch { d.sync(api) }
        }
        reportScope.launch {
            api.report(Jellyfin.Report.Stop, it, inf, pos, false); api.stopConversion(inf)
            // an episode just watched may make room for the next one (downloads that keep themselves current)
            if (it.isEpisode) platform.downloads?.let { d -> runCatching { app.sykino.client.data.DownloadKeeper.run(api, d, settings, platform.unmetered) } }
        }
    }

    suspend fun play(item: Item, fromStart: Boolean = false, source: String? = null) {
        settings.filmStarts(item, before = current)
        if (current?.id != item.id) smoother = false   // a new film starts as the original again
        android.util.Log.i("Sykino", "asked to play ${item.title}")
        // the next episode (or film) gets a fresh player, like opening it again: one that played to the
        // end can keep its decoders and sound output in a state the next file never gets going from,
        // stuck loading on "Your connection is slow" (the old one is let go with its listeners)
        if (needsFreshPlayer(current?.id, item.id)) player = buildPlayer(context, api, settings.passthrough, settings.picture == Settings.Picture.Auto)
        jumpedAt = System.currentTimeMillis()   // starting counts as a jump: loading at first is normal
        startAt = if (fromStart) 0L else item.positionTicks / 10_000
        runtimeMs = item.runTimeTicks / 10_000
        position = startAt
        duration = runtimeMs
        error = null
        networkLost = false
        cantDecode = false
        reconnecting = false
        ended = false
        nextFilm = null
        nextDismissed = false
        buffering = true
        subDelay = 0
        // downloaded: play the phone's copy, even online (no data used); progress is kept for the server
        platform.downloads?.file(item.id)?.takeIf { !smoother }?.let { local ->
            val at = if (fromStart) 0L else platform.downloads?.position(item.id) ?: (item.positionTicks / 10_000)
            val inf = PlayInfo(local, item.sources.firstOrNull()?.id ?: item.id, "", at / 1000.0, emptyList())
            android.util.Log.i("Sykino", "playing the downloaded copy of ${item.title} from ${at / 1000}s")
            current = item; info = inf; offline = true
            chapters = item.chapters.meaningful()
            player.setMediaItem(mediaItem(inf), at)
            player.prepare()
            player.playWhenReady = room?.room == null
            return
        }
        offline = false
        var p = try { api.playable(item) } catch (_: Exception) { null } ?: run {
            networkLost = !api.reachable(); error = "Nothing to play here."; return
        }
        // the picture always plays as the original; the server converts it only when asked (smoother
        // playback, or after this device failed to play it)
        val decodable: (String, Int, Int, Double) -> Boolean = if (smoother) { _, _, _, _ -> false } else { _, _, _, _ -> true }
        suspend fun ask(p: Item): PlayInfo {
            val picked = startTracks?.takeIf { it.itemId == p.id } ?: ShowTracks.start(platform.prefs("tracks"), p, p.sources.firstOrNull())
                ?: defaultTracks(p.id, null)
            return api.playbackInfo(p, fromStart, source.takeIf { p.id == item.id }, decodable, reencode = smoother,
                canPlayAudio = { DeviceCaps.canPlayAudio(context, it, settings.passthrough) },
                pictureRanges = DeviceCaps.pictureRanges(baseLayer = api.serverAtLeast(12, 2), dolbyVision = settings.picture == Settings.Picture.Auto),
                audioIndex = picked?.audio, subtitleIndex = picked?.subtitle, clarity = settings.clarity,
                sdrOnly = settings.picture == Settings.Picture.SdrOnly)
        }
        val inf = try { ask(p) } catch (_: Exception) {
            // it may have a new id since its page was read (it just came in, or a better copy replaced it): once
            // more with the server's own, else once more after a moment (a file still being read in)
            runCatching { api.refound(p) }.getOrNull()?.let { p = it } ?: delay(1500)
            try { ask(p) } catch (_: Exception) {
                networkLost = !api.reachable(); error = "The server couldn't find a playable file."; return
            }
        }
        current = p
        info = inf
        scope.launch { api.viewing(p.id) }
        chapters = emptyList()
        scope.launch { chapters = api.item(p.id)?.chapters.orEmpty().meaningful() }
        // the next film of its collection: looked up once the film is under way (it reads the whole film list,
        // which got in the way of the film starting), and only kept if this film is still the one playing
        scope.launch { delay(15_000); api.nextFilm(p).let { n -> if (current?.id == p.id) nextFilm = n } }
        player.setMediaItem(mediaItem(inf), (inf.startSeconds * 1000).toLong())
        player.prepare()
        player.playWhenReady = room?.room == null   // a room starts everyone together
    }

    fun endedFilm() { ended = true; controls = false }

    // an episode picked from the row under the bar: the one playing stops (its spot kept) and the new one starts
    // where it was left; in a watch party the host's pick goes to everyone. One switch at a time.
    fun pickEpisode(ep: Item) {
        showEpisodes = false
        if (ep.id == current?.id || switching) return
        val startMs = if (ep.played) 0L else ep.positionTicks / 10_000
        switching = true
        if (inRoom) scope.launch { try { room!!.moveOn(ep.id, startMs) } finally { switching = false } }
        else { stopReport(); scope.launch { try { play(ep, fromStart = startMs == 0L) } finally { switching = false } } }
    }

    // the version playing now, for starting it again: the one picked on the page belongs to the first
    // episode only, not to the ones after it
    fun playingSource(): String? = restartSource(info?.mediaSourceId, offline, sourceId, current?.id, start.id)

    // the same moment again from scratch (new link, new decoders), like changing Clarity
    fun restartHere(why: String) {
        val cur = current ?: return
        val pos = player.currentPosition
        android.util.Log.w("Sykino", "starting ${cur.title} again at ${pos / 1000}s: $why")
        stopReport()
        scope.launch { play(cur.copy(positionTicks = pos * 10_000), false, playingSource()) }
    }
    // the subtitles on now, as Jellyfin numbers them (null: none, or a conversion carrying its own)
    fun subtitleNow(): Int? {
        val inf = info?.takeIf { !it.converted } ?: return null
        val n = player.currentTracks.groups.filter { it.type == C.TRACK_TYPE_TEXT }.indexOfFirst { it.isSelected }
        return subtitleIndexAt(inf.source, n)
    }
    // Bazarr fixes the subtitles' timing (or translates them); once done, the film starts again at this moment with them
    fun fixSubtitles(index: Int, translate: Boolean) {
        val cur = current ?: return; val inf = info ?: return
        val audioNow = audioIndexAt(inf.source, player.currentTracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }.indexOfFirst { it.isSelected })
        fun again(sub: Int) {
            // a watch party, or another film by now: it shows from the next start
            if (current?.id != cur.id || inRoom) return
            startTracks = StartTracks(cur.id, audioNow, sub)
            appliedTracks = null
            restartHere("subtitles ${if (translate) "translated" else "fixed"}")
        }
        if (translate) subTools.translate(cur.id, inf.mediaSourceId, index) { made -> again(made ?: index) }
        else subTools.fix(cur.id, inf.mediaSourceId, index) { again(index) }
    }
    // something broke mid-film (a dropped connection, a decoder that didn't survive the TV's
    // screensaver): carry on quietly, unless it keeps happening
    val healedAt = remember { mutableListOf<Long>() }
    fun heal(why: String): Boolean {
        val now = System.currentTimeMillis()
        if (current == null || !mayHealQuietly(healedAt, now)) return false
        healedAt += now
        restartHere(why)
        return true
    }
    var pausedAt by remember { mutableLongStateOf(0L) }

    // Player events -> UI state
    DisposableEffect(player) {
        val l = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) { isPlaying = playing }
            // how long a film took to start, for problem reports
            override fun onRenderedFirstFrame() { android.util.Log.i("Sykino", "playing (first picture)") }
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                val now = System.currentTimeMillis()
                if (!playWhenReady) { pausedAt = now; return }
                val longPause = pausedAt > 0 && now - pausedAt > LONG_PAUSE_MS
                pausedAt = 0
                // a room keeps everyone at the same moment itself
                if (longPause && started && room?.room == null) restartHere("played again after a long pause")
            }
            override fun onPlaybackStateChanged(state: Int) {
                buffering = state == Player.STATE_BUFFERING || state == Player.STATE_IDLE
                duration = player.duration.takeIf { it > 0 } ?: runtimeMs
                if (state == Player.STATE_READY && !started) {
                    started = true
                    val it = current; val inf = info
                    if (it != null && inf != null) scope.launch { api.report(Jellyfin.Report.Start, it, inf, player.currentPosition, false) }
                }
                if (state == Player.STATE_ENDED) {
                    stopReport()
                    sleepAt = 0   // a timer longer than the film doesn't carry over into the next one
                    val finished = current
                    scope.launch {
                        val next = finished?.takeIf { it.isEpisode && !sleepAfterEpisode && settings.autoplay }?.let { api.nextInLine(it) }
                        when {
                            // a watch party: the host's app moves everyone on; a guest waits for it (then leaves)
                            next != null && inRoom -> if (!room!!.moveOn(next.id, 0)) { room.waitingForHost(); delay(30_000); onClose() }
                            next != null -> { still.playedOn(); play(next) }
                            nextFilm != null && !nextDismissed && !sleepAfterEpisode -> endedFilm()
                            else -> onClose()
                        }
                    }
                }
            }
            override fun onTracksChanged(t: Tracks) {
                tracks = t
                // the sound and subtitles picked on the film's page, once the file's tracks are known
                val inf = info; val cur = current
                if (inf == null || cur == null || t.groups.isEmpty() || inf.converted) return
                if (appliedTracks == cur.id) return
                appliedTracks = cur.id
                val want = takeStartTracks(cur.id) ?: ShowTracks.start(platform.prefs("tracks"), cur, inf.source) ?: defaultTracks(cur.id, inf.source)
                val params = player.trackSelectionParameters.buildUpon()
                want.audio?.let { audioOrdinal(inf.source, it) }?.let { n ->
                    t.groups.filter { it.type == C.TRACK_TYPE_AUDIO }.getOrNull(n)?.let { g ->
                        params.setOverrideForType(TrackSelectionOverride(g.mediaTrackGroup, 0))
                    }
                }
                want.subtitle?.let { s ->
                    if (s == -1) params.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                    else subtitleOrdinal(inf.source, s)?.let { n ->
                        t.groups.filter { it.type == C.TRACK_TYPE_TEXT }.getOrNull(n)?.let { g ->
                            params.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                            params.setOverrideForType(TrackSelectionOverride(g.mediaTrackGroup, 0))
                        }
                    }
                }
                player.trackSelectionParameters = params.build()
            }
            override fun onPositionDiscontinuity(old: Player.PositionInfo, new: Player.PositionInfo, reason: Int) {
                if (reason == Player.DISCONTINUITY_REASON_SEEK) jumpedAt = System.currentTimeMillis()
            }
            override fun onCues(c: CueGroup) { cues = c }
            override fun onPlayerError(e: PlaybackException) {
                android.util.Log.w("Sykino", "playback error ${e.errorCodeName}", e)
                val network = e.errorCode in 2000..2999
                if (network && started) {
                    // Wi-Fi dropped mid-film: a quiet notice, and carry on by itself once it's back
                    reconnecting = true
                } else if (started && heal(e.errorCodeName)) {
                    // carrying on from the same moment
                } else {
                    networkLost = network
                    cantDecode = e.errorCode in 4000..4999
                    error = e.errorCodeName
                }
            }
            override fun onIsLoadingChanged(isLoading: Boolean) {}
        }
        val p = player
        p.addListener(l)
        onDispose {
            p.removeListener(l)
            if (p === player) stopReport()   // the screen closes (not just on to the next episode's player)
            p.release()
        }
    }

    LaunchedEffect(start) { play(start, fromStart, sourceId) }
    // switches between the original and the server's conversion, carrying on from the same moment
    fun setSmoother(on: Boolean) {
        val cur = current ?: return
        val pos = player.currentPosition
        stopReport()
        smoother = on
        scope.launch { play(cur.copy(positionTicks = pos * 10_000), false, playingSource()) }
    }
    // Clarity changed: the same moment again, at the new size (a downloaded copy stays as it is)
    var clarityShown by remember { mutableStateOf(settings.clarity) }
    LaunchedEffect(settings.clarity) {
        if (settings.clarity == clarityShown) return@LaunchedEffect
        clarityShown = settings.clarity
        val cur = current ?: return@LaunchedEffect
        if (offline) return@LaunchedEffect
        val pos = player.currentPosition
        stopReport()
        play(cur.copy(positionTicks = pos * 10_000), false, playingSource())
    }

    // Film Pace: the screen switches to a mode made for the film's frame rate, at the size it has now,
    // and back to the screen's own choice when the film closes or Film Pace is turned off
    val fps = info?.source?.fps?.takeIf { it > 0 }
    LaunchedEffect(settings.filmPace, fps) {
        val activity = context as? Activity ?: return@LaunchedEffect
        val w = activity.window
        if (!settings.filmPace || fps == null) {
            if (w.attributes.preferredDisplayModeId != 0) w.attributes = w.attributes.apply { preferredDisplayModeId = 0 }
            return@LaunchedEffect
        }
        @Suppress("DEPRECATION")
        val display = (if (android.os.Build.VERSION.SDK_INT >= 30) activity.display else activity.windowManager.defaultDisplay) ?: return@LaunchedEffect
        val now = display.mode
        val same = display.supportedModes.filter { it.physicalWidth == now.physicalWidth && it.physicalHeight == now.physicalHeight }
        val rate = paceRate(now.refreshRate, same.map { it.refreshRate }, fps) ?: return@LaunchedEffect
        val mode = same.first { it.refreshRate == rate }
        android.util.Log.i("Sykino", "Film Pace: ${"%.3f".format(java.util.Locale.ROOT, fps)} fps, screen ${now.refreshRate} -> ${mode.refreshRate} Hz")
        w.attributes = w.attributes.apply { preferredDisplayModeId = mode.modeId }
    }
    DisposableEffect(Unit) {
        onDispose { (context as? Activity)?.window?.let { w -> w.attributes = w.attributes.apply { preferredDisplayModeId = 0 } } }
    }

    // Hush: a gentle compressor on the film's sound (the device's own effect; it can't reach sound
    // sent untouched to a soundbar)
    var audioSession by remember { mutableIntStateOf(player.audioSessionId) }
    DisposableEffect(player) {
        val p = player
        audioSession = p.audioSessionId
        val l = object : Player.Listener { override fun onAudioSessionIdChanged(id: Int) { audioSession = id } }
        p.addListener(l)
        onDispose { p.removeListener(l) }
    }
    DisposableEffect(settings.hush, audioSession) {
        val fx = if (settings.hush && audioSession != C.AUDIO_SESSION_ID_UNSET) runCatching { hushEffect(audioSession) }
            .onFailure { android.util.Log.w("Sykino", "Hush unavailable", it) }.getOrNull() else null
        onDispose { runCatching { fx?.release() } }
    }

    // the phone casting here picked another sound or subtitle track (Jellyfin index, subtitles -1 = off): switched
    // in the file as it plays; a conversion carries its tracks, so that one starts again at the same moment
    fun remoteTrack(audio: Boolean, index: Int) {
        val inf = info ?: return; val cur = current ?: return
        android.util.Log.i("Sykino", "remote: ${if (audio) "sound" else "subtitles"} $index${if (inf.converted) " (starting the conversion again)" else ""}")
        if (inf.converted) {
            val pos = player.currentPosition
            stopReport()
            startTracks = StartTracks(cur.id, if (audio) index else null, if (audio) null else index)
            scope.launch { play(cur.copy(positionTicks = pos * 10_000), false, playingSource()) }
            return
        }
        val type = if (audio) C.TRACK_TYPE_AUDIO else C.TRACK_TYPE_TEXT
        val params = player.trackSelectionParameters.buildUpon()
        if (!audio && index < 0) params.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
        else {
            val n = (if (audio) audioOrdinal(inf.source, index) else subtitleOrdinal(inf.source, index)) ?: return
            val g = player.currentTracks.groups.filter { it.type == type }.getOrNull(n) ?: return
            params.setTrackTypeDisabled(type, false)
            params.setOverrideForType(TrackSelectionOverride(g.mediaTrackGroup, 0))
        }
        player.trackSelectionParameters = params.build()
    }

    // a phone casting here is this player's remote (not in a watch party, where the room decides)
    if (room != null && !inRoom) LaunchedEffect(room, player) {
        room.remote.collect { c ->
            if (c.name in app.sykino.client.data.SyncPlay.TRACKS) { remoteTrack(c.name == "SetAudioStreamIndex", c.value ?: return@collect); return@collect }
            when (c.name) {
                "Pause" -> player.playWhenReady = false
                "Unpause" -> player.playWhenReady = true
                "PlayPause" -> player.playWhenReady = !player.playWhenReady
                "Seek" -> player.seekTo(c.positionMs)
                "SetVolume" -> { castGain = ((c.value ?: 100) / 100f).coerceIn(0f, 1f); return@collect }
                else -> return@collect
            }
            show()
            // straight away, so the phone shows it
            val it = current; val inf = info
            if (it != null && inf != null) scope.launch {
                api.report(Jellyfin.Report.Progress, it, inf, if (c.name == "Seek") c.positionMs else player.currentPosition, !player.playWhenReady)
            }
        }
    }

    if (room != null && inRoom) DisposableEffect(player) {
        // runs on the main thread, like every other ExoPlayer call here
        val job = RoomSync(room, object : RoomSync.Control {
            override val positionMs get() = player.currentPosition
            override val isPlaying get() = player.playWhenReady
            override val isBuffering get() = player.playbackState == Player.STATE_BUFFERING || player.playbackState == Player.STATE_IDLE
            override fun play() { player.playWhenReady = true }
            override fun pause() { player.playWhenReady = false }
            override fun seekTo(ms: Long) = player.seekTo(ms)
        }).start(scope)
        onDispose { job.cancel() }
    }

    fun retry() {
        val cur = current
        val inf = info
        if (cur == null || inf == null) { scope.launch { play(start, fromStart, sourceId) }; return }
        error = null
        reconnecting = false
        if (!inf.url.startsWith(api.session.serverUrl)) {
            // the server is now reached on its other address (home <-> Tailscale): same spot, new link
            val pos = player.currentPosition
            scope.launch { play(cur, false, playingSource()); player.seekTo(pos) }
            return
        }
        player.prepare()
        player.play()
    }

    // after a network drop: wait for the server, then pick up where it stopped. Still gone after
    // half a minute: the full "Network Error" screen, which keeps waiting too.
    LaunchedEffect(reconnecting, networkLost, error) {
        if (!reconnecting && !(networkLost && error != null)) return@LaunchedEffect
        val since = System.currentTimeMillis()
        while (isActive) {
            delay(3000)
            if (api.reachable()) { retry(); break }
            if (reconnecting && System.currentTimeMillis() - since > 30_000) {
                reconnecting = false; networkLost = true; error = "network"; break
            }
        }
    }

    // the phone locks or the app goes to the background: pause, and stay paused when back
    fun pauseForGood() {
        if (!player.playWhenReady) return
        player.pause()
        val it = current; val inf = info
        val pos = player.currentPosition   // the player only answers on the main thread
        if (it != null && inf != null && started) reportScope.launch { api.report(Jellyfin.Report.Progress, it, inf, pos, true) }
    }
    // a TV left for its home screen (or turned off): the film stops there for good, so a phone casting to it sees it
    // stopped (paused, the phone's Play started it again behind the home screen, sound only)
    fun leave() {
        if (!isTv) { pauseForGood(); return }
        player.pause()
        stopReport()
        onClose()
    }
    val lifecycle = (context as? androidx.lifecycle.LifecycleOwner)?.lifecycle
    DisposableEffect(lifecycle) {
        val watcher = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_STOP) leave()
        }
        lifecycle?.addObserver(watcher)
        // the screen going off doesn't always stop the app (no lock screen set), so listen for it too
        val screenOff = object : android.content.BroadcastReceiver() {
            override fun onReceive(c: Context, i: android.content.Intent) = leave()
        }
        androidx.core.content.ContextCompat.registerReceiver(context, screenOff,
            android.content.IntentFilter(android.content.Intent.ACTION_SCREEN_OFF), androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED)
        onDispose {
            lifecycle?.removeObserver(watcher)
            runCatching { context.unregisterReceiver(screenOff) }
        }
    }

    // "Up next": 10 s after the film ends the next one starts, unless cancelled
    var countdown by remember { mutableIntStateOf(10) }
    LaunchedEffect(ended) {
        // Autoplay off: the card waits for Play or Not now
        if (!ended || !settings.autoplay) return@LaunchedEffect
        for (i in 10 downTo 1) { countdown = i; delay(1000) }
        // its own coroutine: play() resets [ended], which would cancel this one
        nextFilm?.let { scope.launch { play(it) } } ?: onClose()
    }
    // what the server converts with (only while converting)
    LaunchedEffect(info) { if (info?.converted == true) { delay(3000); stats.serverHw = api.conversionHardware() } }

    // decoder names, dropped frames and network speed for the stats / bad-network dot
    DisposableEffect(player) {
        val l = object : androidx.media3.exoplayer.analytics.AnalyticsListener {
            override fun onVideoDecoderInitialized(e: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime, name: String, a: Long, b: Long) { stats.videoDecoder = name }
            override fun onAudioDecoderInitialized(e: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime, name: String, a: Long, b: Long) { stats.audioDecoder = name }
            override fun onDroppedVideoFrames(e: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime, count: Int, elapsed: Long) { stats.dropped += count }
            override fun onBandwidthEstimate(e: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime, ms: Int, bytes: Long, bitrate: Long) { stats.bandwidth = bitrate }
            override fun onAudioSinkError(e: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime, error: Exception) {}
        }
        val p = player
        p.addAnalyticsListener(l)
        onDispose { p.removeAnalyticsListener(l) }
    }

    // the sleep timer's time left once it's in its last minute (Long.MAX_VALUE before that), kept by the ticker
    // below: worked out while building the screen, it had the whole player built again on every tick
    var sleepLeftShown by remember { mutableLongStateOf(Long.MAX_VALUE) }

    // Position ticker + progress reports every 10 s
    LaunchedEffect(player) {
        var lastReport = 0L
        while (isActive) {
            position = if (started) player.currentPosition else startAt
            duration = player.duration.takeIf { it > 0 } ?: runtimeMs
            stats.buffered = player.totalBufferedDuration
            // the network can't keep up: stalled mid-film, or almost nothing buffered while playing.
            // Loading right after a jump is normal, so the first 5 s after one don't count.
            stats.badNetwork = started && player.playWhenReady && System.currentTimeMillis() - jumpedAt > 5000 &&
                (player.playbackState == Player.STATE_BUFFERING || (player.isPlaying && stats.buffered in 0..1500))
            val now = System.currentTimeMillis()
            // the sleep timer's last minutes: the sound eases down a little, then fades out in the last ten seconds
            val sleepLeft = when { sleepAt > 0 -> sleepAt - now; sleepAfterEpisode && duration > 0 -> duration - position; else -> Long.MAX_VALUE }
            // squared: the player's volume is plain loudness, and halving that barely sounds quieter
            player.volume = (sleepVolume(sleepLeft) * castGain).let { it * it }
            sleepLeftShown = if (sleepLeft > 61_000) Long.MAX_VALUE else sleepLeft
            if (sleepAt in 1..now) {   // sleep timer: the film stops and the player closes (its place is saved)
                sleepAt = 0
                player.pause()
                onClose()
            }
            if (started && now - lastReport > 10_000) {
                lastReport = now
                val it = current; val inf = info
                if (it != null && inf != null) launch { api.report(Jellyfin.Report.Progress, it, inf, position, !player.playWhenReady) }
            }
            delay(250)
        }
    }

    // Controls hide after a few seconds while playing
    LaunchedEffect(poke, isPlaying, menu, showChapters, showEpisodes) {
        if (controls && isPlaying && menu == null && !showChapters && !showEpisodes) {
            delay(4000)
            controls = false
            runCatching { rootFocus.requestFocus() }
        }
    }
    LaunchedEffect(controls) {
        if (controls) runCatching { (if (fromSkip) seekFocus else playFocus).requestFocus() } else runCatching { rootFocus.requestFocus() }
        fromSkip = false
    }
    // a menu closed (Back, or something picked): the remote's focus goes back to the button that opened it,
    // so the next press moves on from there instead of landing nowhere
    var lastMenu by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(menu) {
        val closed = lastMenu
        lastMenu = menu
        if (menu == null && closed != null && controls) {
            withFrameNanos { }
            if (!MenuAnchors.refocus(closed)) runCatching { playFocus.requestFocus() }
            // the button that opened it may be gone (Back, a list that moved): then play, never nowhere
            withFrameNanos { }
            if (!remoteSomewhere()) runCatching { playFocus.requestFocus() }
        }
    }
    // the chapters closed: back on play
    LaunchedEffect(showChapters, showEpisodes) { if (!showChapters && !showEpisodes && controls) runCatching { playFocus.requestFocus() } }

    LaunchedEffect(brightness) {
        val w = (context as? Activity)?.window ?: return@LaunchedEffect
        if (!isTv && brightness >= 0f) w.attributes = w.attributes.apply { screenBrightness = brightness }
    }
    DisposableEffect(Unit) {
        onDispose {
            (context as? Activity)?.window?.let { w -> w.attributes = w.attributes.apply { screenBrightness = -1f } }
        }
    }

    // Full screen, landscape on phones, screen stays on
    LaunchedEffect(isPlaying) { view.keepScreenOn = isPlaying }

    // A phone: Home (or the app switcher) while a film plays keeps it playing in a small window over everything,
    // with play/pause and a jump back and on; the window's ✕ pauses it, as leaving the app always did
    val pipActivity = context as? androidx.activity.ComponentActivity
    var pip by remember { mutableStateOf(pipActivity?.isInPictureInPictureMode == true) }
    if (!isTv && pipActivity != null) {
        DisposableEffect(pipActivity) {
            val l = androidx.core.util.Consumer<androidx.core.app.PictureInPictureModeChangedInfo> { m ->
                pip = m.isInPictureInPictureMode
                if (pip) { controls = false; menu = null; showChapters = false; showEpisodes = false }
            }
            pipActivity.addOnPictureInPictureModeChangedListener(l)
            val buttons = object : android.content.BroadcastReceiver() {
                override fun onReceive(c: Context, i: android.content.Intent) {
                    when (i.getStringExtra(SmallWindow.DO)) {
                        "pause" -> togglePause()
                        "back" -> jump(-skipMs)
                        "on" -> jump(skipMs)
                    }
                }
            }
            androidx.core.content.ContextCompat.registerReceiver(context, buttons,
                android.content.IntentFilter(SmallWindow.action(context)), androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED)
            onDispose {
                pipActivity.removeOnPictureInPictureModeChangedListener(l)
                runCatching { context.unregisterReceiver(buttons) }
                SmallWindow.off(pipActivity)
            }
        }
        LaunchedEffect(isPlaying, error, ended, started) {
            SmallWindow.set(pipActivity, on = isPlaying && error == null && !ended && started, playing = isPlaying,
                width = player.videoSize.width, height = player.videoSize.height, skipSeconds = settings.skipSeconds)
        }
    }

    DisposableEffect(Unit) {
        val activity = context as? Activity
        val window = activity?.window
        val oldOrientation = activity?.requestedOrientation
        if (!isTv) activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        view.keepScreenOn = true
        val insets = window?.let { WindowCompat.getInsetsController(it, view) }
        insets?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        insets?.hide(WindowInsetsCompat.Type.systemBars())
        onDispose {
            view.keepScreenOn = false
            insets?.show(WindowInsetsCompat.Type.systemBars())
            if (oldOrientation != null) activity.requestedOrientation = oldOrientation
        }
    }

    // one Back press reaches this twice on newer Android (the remote's key below and Android's back callback): it
    // counted as two steps, so a press with the controls up both hid them and closed the player, and a press without
    // closed the player and the film's page under it
    val lastBack = remember { longArrayOf(0) }
    fun goBack() {
        val now = android.os.SystemClock.uptimeMillis()
        if (now - lastBack[0] < 300) return
        lastBack[0] = now
        when {
            still.active -> carryOn()
            lock.locked -> lock.poked++
            menu != null -> menu = null
            showChapters && controlsShown() -> showChapters = false
            showEpisodes && controlsShown() -> showEpisodes = false
            controlsShown() && isTv -> { controls = false; showChapters = false; showEpisodes = false }
            else -> onClose()
        }
    }
    // phones' back gesture; a TV remote's Back is taken first below, as the focus system would otherwise spend it
    // on dropping the remote's spot, leaving the player deaf until a second Back
    BackHandler { goBack() }

    // the sleep timer's last minute asks Keep watching: the remote is the card's until it's answered
    val sleepAsking = sleepLeftShown in 1..60_000 && !lock.locked
    LaunchedEffect(sleepAsking) { if (sleepAsking) { controls = false; menu = null; showChapters = false; showEpisodes = false } }

    // never deaf to the remote: should the remote's spot vanish from under it (a button going away, a focus asked for
    // too early), nothing would get the keys; while this window has them (no menu or popup open), it's put back
    val window = LocalView.current
    LaunchedEffect(Unit) {
        while (isActive) {
            delay(600)
            val lost = !anyFocus || (controlsShown() && rootFocused)
            // (not while a finger is what's in use: Android gives no spot to anything then, so on a phone this asked
            // again every 0.6 s for the whole film and never could succeed; the first key pressed ends touch mode)
            if (lost && window.hasWindowFocus() && menu == null && !sleepAsking && !window.isInTouchMode) {
                android.util.Log.w("Sykino", "player: the remote had nowhere to go, taking it back")
                if (!(controlsShown() && runCatching { playFocus.requestFocus() }.isSuccess)) runCatching { rootFocus.requestFocus() }
            }
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .onFocusChanged { anyFocus = it.hasFocus; rootFocused = it.isFocused }
            .focusRequester(rootFocus)
            .focusable()
            .onPreviewKeyEvent { e ->
                // "Still watching?": any button, Back too, only answers it (volume keys stay the device's)
                if (still.active) {
                    val code = e.nativeKeyEvent.keyCode
                    if (code == AndroidKey.KEYCODE_VOLUME_UP || code == AndroidKey.KEYCODE_VOLUME_DOWN || code == AndroidKey.KEYCODE_VOLUME_MUTE)
                        return@onPreviewKeyEvent false
                    if (e.type == KeyEventType.KeyUp) carryOn()
                    return@onPreviewKeyEvent true
                }
                if (e.nativeKeyEvent.keyCode == AndroidKey.KEYCODE_BACK) {
                    if (e.type == KeyEventType.KeyUp) goBack()
                    return@onPreviewKeyEvent true
                }
                // locked: every key does nothing (but the volume, the device's own), OK held unlocks
                if (lock.locked) {
                    val code = e.nativeKeyEvent.keyCode
                    if (code == AndroidKey.KEYCODE_VOLUME_UP || code == AndroidKey.KEYCODE_VOLUME_DOWN || code == AndroidKey.KEYCODE_VOLUME_MUTE)
                        return@onPreviewKeyEvent false
                    val unlockKey = code == AndroidKey.KEYCODE_DPAD_CENTER || code == AndroidKey.KEYCODE_ENTER ||
                        code == AndroidKey.KEYCODE_NUMPAD_ENTER || code == AndroidKey.KEYCODE_BUTTON_A
                    if (e.type == KeyEventType.KeyDown) lock.keyDown(unlockKey) else if (unlockKey) lock.keyUp()
                    return@onPreviewKeyEvent true
                }
                // the sleep card is asking: its buttons get the keys (OK = Keep watching)
                if (sleepAsking) return@onPreviewKeyEvent false
                if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (e.nativeKeyEvent.keyCode) {
                    AndroidKey.KEYCODE_MEDIA_PLAY_PAUSE, AndroidKey.KEYCODE_SPACE -> { togglePause(); show(); true }
                    AndroidKey.KEYCODE_MEDIA_PLAY -> { if (inRoom) room!!.requestPlay() else player.play(); true }
                    AndroidKey.KEYCODE_MEDIA_PAUSE -> { if (inRoom) room!!.requestPause() else player.pause(); show(); true }
                    AndroidKey.KEYCODE_MEDIA_FAST_FORWARD -> { jump(skipMs); true }
                    AndroidKey.KEYCODE_MEDIA_REWIND -> { jump(-skipMs); true }
                    AndroidKey.KEYCODE_MENU, AndroidKey.KEYCODE_INFO -> { show(); true }
                    else -> if (controlsShown()) {
                        poke++
                        // the remote is on none of the controls (what it was on went away): the press brings it to play
                        if (!remoteSomewhere() && menu == null && e.key in listOf(Key.DirectionUp, Key.DirectionDown, Key.DirectionLeft,
                                Key.DirectionRight, Key.DirectionCenter, Key.Enter)) {
                            runCatching { playFocus.requestFocus() }; true
                        } else false
                    } else if (error != null) false else when (e.key) {
                        // Controls hidden: the remote seeks / pauses directly (or skips, while Skip shows).
                        Key.DirectionLeft -> { fromSkip = settings.controlsAt != Settings.ControlsAt.Middle; jump(-skipMs); true }
                        Key.DirectionRight -> { fromSkip = settings.controlsAt != Settings.ControlsAt.Middle; jump(skipMs); true }
                        Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> {
                            skipTo?.let { seekTo(it); skipTo = null } ?: run { togglePause(); show() }; true
                        }
                        Key.DirectionUp, Key.DirectionDown -> { show(); true }
                        else -> false
                    }
                }
            }
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = { if (controls) controls = false else show() },
                    onDoubleTap = { o -> jump(if (o.x < size.width / 2) -skipMs else skipMs) },
                )
            },
    ) {
        Box(Modifier.fillMaxSize().clipToBounds(), contentAlignment = Alignment.Center) {
            PlayerSurface(
                player = player,
                surfaceType = SURFACE_TYPE_SURFACE_VIEW,
                modifier = Modifier.resizeWithContentScale(viewMode.contentScale(), presentation.videoSizeDp),
            )
        }
        if (presentation.coverSurface) Box(Modifier.fillMaxSize().background(Color.Black))

        // shifted subtitles: the chosen track's lines, and a finer clock than the 250 ms ticker
        val subLang = remember(tracks) {
            tracks.groups.firstOrNull { it.type == C.TRACK_TYPE_TEXT && it.isSelected }?.let { g ->
                (0 until g.length).firstOrNull { g.isTrackSelected(it) }?.let { g.getTrackFormat(it).language }
            }
        }
        val shifting = subDelay != 0L && !offline
        val timed by androidx.compose.runtime.produceState<List<app.sykino.client.data.TimedLine>?>(null, shifting, current?.id, subLang) {
            value = null
            val it = current
            if (shifting && it != null) value = api.timedSubtitles(it.id, info?.mediaSourceId, subLang)
        }
        var subClock by remember { mutableLongStateOf(0L) }
        if (shifting && !timed.isNullOrEmpty()) LaunchedEffect(Unit) { while (isActive) { subClock = player.currentPosition; delay(50) } }
        // the lines showing now: only a new line redraws the player, not every step of that finer clock
        val shiftedLines by remember(shifting) { androidx.compose.runtime.derivedStateOf {
            timed?.takeIf { shifting && it.isNotEmpty() }?.let { lines -> app.sykino.client.data.activeLines(lines, subClock, subDelay) }
        } }
        val shownCues = shiftedLines?.map { androidx.media3.common.text.Cue.Builder().setText(it.text).build() } ?: cues?.cues ?: emptyList()
        // in the black under the picture when there's room for two lines there (the film's own bars, or Fit's)
        val burned by rememberBurnedBars(current?.id)
        var subArea by remember { mutableStateOf(androidx.compose.ui.unit.IntSize.Zero) }
        val place = subtitlePlace(subArea.width, subArea.height, presentation.videoSizeDp?.width ?: 0f, presentation.videoSizeDp?.height ?: 0f,
            viewMode.contentScale(), burned, settings.subScale, if (isTv) 0.07f else 0.06f, SubtitleView.DEFAULT_TEXT_SIZE_FRACTION)
        // picture subtitles (Blu-ray PGS, DVD) carry their own place and size, which the text settings don't reach:
        // each one is sized and moved here instead, from where it sits
        val pictureScale = settings.subScale / 1.1f
        val placedCues = if (shownCues.none { it.bitmap != null }) shownCues
            else shownCues.map { placePicture(it, pictureScale, settings.subLift, subArea) }
        // for the position slider: how much room the subtitles have under them (a picture's own, while one shows)
        val pictureRoom = shownCues.firstNotNullOfOrNull { pictureBottom(it, subArea) }?.let { 1f - it }
        var lastPictures by remember(current?.id) { mutableStateOf<Float?>(null) }
        if (pictureRoom != null && pictureRoom != lastPictures) lastPictures = pictureRoom
        androidx.compose.runtime.SideEffect {
            SubtitleRoom.now = lastPictures ?: place.first
            SubtitleRoom.pictures = lastPictures != null
        }
        DisposableEffect(Unit) { onDispose { SubtitleRoom.now = null; SubtitleRoom.pictures = false } }
        AndroidView(
            factory = { ctx -> SubtitleView(ctx) },
            update = {
                val box = settings.subBackground
                it.setStyle(CaptionStyleCompat(android.graphics.Color.WHITE, if (box) 0xB3000000.toInt() else 0, 0,
                    if (box) CaptionStyleCompat.EDGE_TYPE_NONE else CaptionStyleCompat.EDGE_TYPE_OUTLINE, android.graphics.Color.BLACK, null))
                // styled subtitles (SSA, TTML, WebVTT) bring sizes of their own, which would win over the chosen size
                it.setApplyEmbeddedFontSizes(false)
                // with the dark box, a styled subtitle's own colours and edges give way to it (as on a PC)
                it.setApplyEmbeddedStyles(!box)
                // lifted: that much more room under them
                // Position: lifted, or lowered by that share of the room under them (SubtitleView places styled ones the same way)
                it.setBottomPaddingFraction(app.sykino.client.data.subRoom(place.first, settings.subLift))
                if (place.second > 0f) it.setFixedTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, place.second)
                else it.setFractionalTextSize(SubtitleView.DEFAULT_TEXT_SIZE_FRACTION * settings.subScale)
                it.setCues(placedCues)
            },
            modifier = Modifier.fillMaxSize().onSizeChanged { subArea = it },
        )

        // the small window (picture in picture) shows the film and its subtitles only
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = if (pip) 0f else 1f }) {
        SleepCountdown(sleepLeftShown,
            onKeep = { sleepAt = 0; sleepAfterEpisode = false; sleepLeftShown = Long.MAX_VALUE; show() })

        if (room != null) ChatOverlay(room, settings, controls, Modifier.windowInsetsPadding(WindowInsets.safeDrawing))
        if (room != null) RoomNotices(room,
            Modifier.align(Alignment.TopEnd).windowInsetsPadding(WindowInsets.safeDrawing).padding(top = if (controls) 72.dp else 16.dp))
        androidx.compose.runtime.SideEffect { stats.reconnecting = reconnecting }
        if (showStats) StatsOverlay(player, info, stats, Modifier.align(Alignment.TopEnd)
            .windowInsetsPadding(WindowInsets.safeDrawing).padding(end = 16.dp, top = 76.dp))

        // the sound and subtitle choices, worked out once per change of tracks (the controls are built again
        // several times a second while they show, and naming every track each time added up)
        val textChoices = remember(tracks) { choices(tracks, C.TRACK_TYPE_TEXT) }
        val audioChoices = remember(tracks) { choices(tracks, C.TRACK_TYPE_AUDIO) }
        fun choicesOf(type: Int) = if (type == C.TRACK_TYPE_AUDIO) audioChoices else textChoices

        // skip intro / recap / credits, find a line
        val playing = current ?: start
        val extras = rememberPlayerExtras(api, playing, info?.mediaSourceId)
        val features = LocalFeatures.current
        if (error == null && !ended && features.skipIntro) SkipButton(extras.segments, { position }, onSkip = { seekTo(it); show() },
            onShown = { skipTo = it },
            modifier = Modifier.align(Alignment.BottomEnd).windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(end = 24.dp, bottom = if (controls) 150.dp else 36.dp))
        // the next episode, while the credits roll: only with Autoplay on
        AutoplayNote(api, playing, extras.segments, { position }, duration,
            on = settings.autoplay && error == null && !ended && !sleepAfterEpisode,
            onPlay = if (inRoom) null else ({ n -> stopReport(); scope.launch { still.playedOn(); play(n) } }),
            modifier = Modifier.align(Alignment.CenterEnd).windowInsetsPadding(WindowInsets.safeDrawing).padding(end = 24.dp))

        AnimatedVisibility(controls && error == null && !ended, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.fillMaxSize()) {
            Controls(
                item = current ?: start,
                isPlaying = isPlaying,
                position = position,
                duration = duration,
                skipMs = skipMs,
                playFocus = playFocus,
                seekFocus = seekFocus,
                onBack = onClose,
                onPlayPause = { togglePause(); show() },
                onSeekBy = { jump(it) },
                onSeekTo = { seekTo(it); show() },
                onMenu = { menu = it },
                hasSubs = textChoices.isNotEmpty(),
                hasAudioChoice = audioChoices.size > 1,
                viewLabel = viewMode.label,
                chapters = chapters,
                chapterImage = { i, c -> if (features.chapterPictures) (current ?: start).let { api.chapterImage(it.id, i, c, 320) } else null },
                showChapters = showChapters,
                onChapters = { showChapters = it; poke++ },
                at = settings.controlsAt,
                loading = (!started || reconnecting) && error == null,
                showStats = showStats,
                onStats = { showStats = !showStats; poke++ },
                sleepLabel = when {
                    sleepAfterEpisode -> if ((current ?: start).isEpisode) "End of episode" else "End of film"
                    sleepAt > 0 -> "${((sleepAt - System.currentTimeMillis()) / 60_000 + 1).coerceAtLeast(1)} min"
                    else -> null
                },
                onPoke = { poke++ },
                // only while subtitles are on: the lines come from them
                onFindLine = if (features.findLine && textChoices.any { it.selected }) ({ menu = FIND_MENU }) else null,
                onLock = { menu = null; showChapters = false; showEpisodes = false; controls = false; lock.lock() },
                onEpisodes = (current ?: start).takeIf { it.isEpisode && it.seriesId != null && (!inRoom || room!!.hosting) }
                    ?.let { { open: Boolean -> showEpisodes = open; poke++ } },
                showEpisodes = showEpisodes,
                episodes = { m -> EpisodeRow(api, current ?: start, platform.downloads?.all().orEmpty().filter { it.done }.map { it.item }, m, ::pickEpisode) },
                party = room?.takeIf { it.room != null }?.let { sp -> { ChatButton(sp, settings) { poke++ }; PartyButton(sp) { poke++ } } },
                // the film goes on on a TV from here; this player closes once it plays there
                onCast = if (room?.room == null) ({
                    app.sykino.client.ui.CastUi.request = app.sykino.client.ui.CastRequest(current ?: start, position, playingSource(), fromPlayer = true)
                }) else null,
            )
        }

        // in the play / pause button's place, over the controls
        BufferingIndicator((buffering || !started || reconnecting) && error == null && !ended, Modifier.fillMaxSize(),
            starting = !started, slow = stats.badNetwork, offline = reconnecting)

        // frames dropping every second for 5 seconds: offer the server's conversion (never switches by
        // itself). The decoder's live count, as Android only reports drops in batches of 50.
        LaunchedEffect(current?.id, smoother) {
            fun drops() = player.videoDecoderCounters?.let { it.droppedBufferCount + it.skippedOutputBufferCount } ?: 0
            var last = drops()
            val window = ArrayDeque<Int>()
            while (!smoother && !stutterOffered) {
                kotlinx.coroutines.delay(1000)
                val now = drops()
                window.addLast(if (isPlaying && !buffering) (now - last).coerceAtLeast(0) else 0); last = now
                if (window.size > 5) window.removeFirst()
                // and 10+ seconds downloaded ahead: the network is keeping up, it's the device that isn't
                val ahead = player.totalBufferedDuration
                if (keepsStuttering(window.toList()) && ahead >= 10_000 && features.smoother && !offline) stutterOffered = true
            }
        }
        // the sound plays on but no new pictures come: start that moment again
        LaunchedEffect(current?.id) {
            fun shown() = player.videoDecoderCounters?.run { ensureUpdated(); renderedOutputBufferCount } ?: -1
            var last = shown()
            val window = ArrayDeque<Int>()
            while (isActive) {
                delay(1000)
                val now = shown()
                val watching = isPlaying && !buffering && error == null && now >= 0 && last >= 0 &&
                    System.currentTimeMillis() - jumpedAt > 3000
                if (watching) window.addLast(now - last) else window.clear()
                last = now
                if (window.size > 4) window.removeFirst()
                if (pictureFrozen(window.toList())) {
                    window.clear()
                    if (!heal("the picture froze")) { player.pause(); error = "frozen" }
                }
            }
        }
        var stutterDismissed by remember(current?.id) { mutableStateOf(false) }
        AnimatedVisibility(stutterOffered && !stutterDismissed && !smoother && error == null && !ended, enter = fadeIn(), exit = fadeOut(),
            // bottom right: under the thumb on a phone
            modifier = Modifier.align(Alignment.BottomEnd).windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(end = 20.dp, bottom = if (controls) 110.dp else 20.dp)) {
            Row(
                Modifier.widthIn(max = 420.dp).clip(RoundedCornerShape(18.dp)).background(app.sykino.client.playerGlass)
                    .border(1.dp, app.sykino.client.playerEdge, RoundedCornerShape(18.dp)).padding(12.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("Stuttering? The server can convert this film so it plays smoothly.", fontSize = 13.sp, color = Jb.text,
                    modifier = Modifier.weight(1f, fill = false))
                app.sykino.client.PlayerButton(JbIcons.close, "Not now", { stutterDismissed = true }, label = "Not now", size = 40.dp, iconSize = 14.dp)
                app.sykino.client.PlayerWhiteButton("Convert", { stutterDismissed = true; setSmoother(true) })
            }
        }

        // the film keeps running dry while it plays: a small hint at a lower Clarity (Not now: not again this run)
        val runsDry = rememberRunsDry(current?.id to settings.clarity, stalled = buffering && isPlaying.not() && player.playWhenReady,
            started = started) { jumpedAt }
        val lowerTo = SlowHint.lower(settings.clarity, info?.source?.height ?: 0)
        AnimatedVisibility(runsDry && lowerTo != null && !SlowHint.dismissed && !offline && !inRoom && error == null && !ended &&
                !(stutterOffered && !stutterDismissed), enter = fadeIn(), exit = fadeOut(),
            modifier = Modifier.align(Alignment.BottomEnd).windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(end = 20.dp, bottom = if (controls) 110.dp else 20.dp)) {
            SlowConnectionHint(lowerTo ?: settings.clarity, { lowerTo?.let { settings.clarity = it } })
        }

        // the next film: from the credits (or the last 90 s) on, and after the film ends
        val next = nextFilm
        // from the credits (or the last 90 s) on; only the moment it's reached redraws anything
        val inCredits by remember { androidx.compose.runtime.derivedStateOf {
            val creditsAt = chapters.firstOrNull { c -> c.name.contains("credit", true) }?.startMs ?: (duration - 90_000)
            duration > 0 && position >= creditsAt
        } }
        AnimatedVisibility(next != null && !nextDismissed && error == null && (ended || inCredits),
            enter = fadeIn(tween(500)), exit = fadeOut(tween(300)),
            // above the seek bar while the controls show
            modifier = Modifier.align(Alignment.BottomEnd).windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(end = 20.dp, bottom = if (controls && !ended) 110.dp else 20.dp)) {
            if (next != null) UpNextCard(api, next, if (ended && settings.autoplay) countdown else null,
                onPlay = { stopReport(); scope.launch { play(next) } },
                onCancel = { nextDismissed = true; if (ended) onClose() })
        }

        error?.let {
            PlaybackError(networkLost, onRetry = ::retry, onBack = onClose,
                onConvert = if (cantDecode && !smoother && !offline) ({ setSmoother(true) }) else null)
        }

        // TVs can't change backlight: dim the picture instead
        if (isTv && brightness in 0f..0.999f) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = (1f - brightness) * 0.85f)))

        // a menu that closes fades away (the one closing stays while it goes)
        app.sykino.client.ui.Leaving(menu) { shown ->
        if (shown == FIND_MENU) {
            FindLineDialog(api, playing, info?.mediaSourceId, onPick = { seekTo(it); menu = null; show() }, onDismiss = { menu = null })
        } else if (shown == VIEW_MENU) {
            OptionMenu("View", ViewMode.entries.map { it.label + when (it) {
                ViewMode.Fit -> "  (whole picture)"; ViewMode.Fill -> "  (fill the screen, crops edges)" } },
                selected = viewMode.ordinal, onPick = { viewMode = ViewMode.entries[it]; settings.viewMode = viewMode.name; menu = null; show() }, onDismiss = { menu = null },
                anchor = MenuAnchors[VIEW_MENU])
        } else if (shown == SETTINGS_MENU) {
            // no volume of its own here (the device's buttons do that): surround sound instead
            PlayerSettingsPanel(settings, volumeBoost = platform.hasOwnVolume, surround = true, onDismiss = { menu = null; show() },
                anchor = MenuAnchors[SETTINGS_MENU], filmPace = true, hdrModes = true,
                clarityNote = if (offline) "This film plays the copy on this device, at its own size" else null,
                subDelayMs = subDelay,
                onSubDelay = if (textChoices.any { it.selected }) ({ subDelay = it }) else null,
                // picture subtitles (PGS, VobSub) have no text to redraw at another time
                subDelayNote = if (subDelay != 0L && timed?.isEmpty() == true) "These subtitles are pictures, so their timing can't be changed here"
                    else if (offline) "Downloaded films keep their subtitles' own timing" else null,
                subTools = subTools.takeIf { !offline && info?.converted == false },
                subLanguage = subtitleNow()?.let { idx -> info?.source?.subtitles?.firstOrNull { it.index == idx }?.language }
                    ?.let(app.sykino.client.data.SubtitleHelp::twoLetter),
                onFixTiming = subtitleNow()?.let { idx -> { fixSubtitles(idx, translate = false) } },
                onTranslate = subtitleNow()?.let { idx -> { fixSubtitles(idx, translate = true) } })
        } else if (shown == BRIGHT_MENU) {
            BrightnessPanel(if (brightness < 0f) currentBrightness(context) else brightness, { brightness = it; poke++ }, { menu = null })
        } else if (shown == SLEEP_MENU) {
            SleepMenu(
                isEpisode = (current ?: start).isEpisode,
                leftMs = if (duration > 0) duration - position else Long.MAX_VALUE,
                minutesLeft = if (sleepAt > 0) ((sleepAt - System.currentTimeMillis()) / 60_000 + 1).toInt().coerceAtLeast(1) else 0,
                endOfFilm = sleepAfterEpisode,
                left = if (sleepAt > 0) (sleepAt - System.currentTimeMillis()) / sleepLength.toFloat() else 1f,
                onPick = { m ->
                    sleepAfterEpisode = m == -1
                    sleepAt = if (m > 0) System.currentTimeMillis() + m * 60_000L else 0
                    if (m > 0) sleepLength = m * 60_000L
                    menu = null
                    show()
                },
                onDismiss = { menu = null },
                anchor = MenuAnchors[SLEEP_MENU],
            )
        } else shown.let { type ->
            TrackMenu(
                title = if (type == C.TRACK_TYPE_AUDIO) "Audio" else "Subtitles",
                options = choicesOf(type),
                allowOff = type == C.TRACK_TYPE_TEXT,
                offSelected = type == C.TRACK_TYPE_TEXT && choicesOf(type).none { it.selected },
                onPick = { choice ->
                    val params = player.trackSelectionParameters.buildUpon()
                    if (choice == null) {
                        params.setTrackTypeDisabled(type, true)
                    } else {
                        params.setTrackTypeDisabled(type, false)
                        @Suppress("UNCHECKED_CAST") val (g, idx) = choice.ref as Pair<Tracks.Group, Int>
                        params.setOverrideForType(TrackSelectionOverride(g.mediaTrackGroup, idx))
                    }
                    player.trackSelectionParameters = params.build()
                    menu = null
                    show()
                },
                onDismiss = { menu = null },
                anchor = MenuAnchors[type],
                timingMs = subDelay,
                onTiming = if (type == C.TRACK_TYPE_TEXT && choicesOf(type).any { it.selected } && !offline) ({ subDelay = it }) else null,
            )
        }
        }
        StillWatchingCard(still, onPause = { player.pause() }, onCarryOn = ::carryOn)
        // over everything: while locked, every touch stops here
        LockLayer(lock)
        }
    }
}

/**
 * The film in a small window over everything (picture in picture) on a phone: entered by itself on Home while a film
 * plays (Android 12+, or through [MainActivity]'s leave hint before that), with play/pause and a jump back and on.
 */
object SmallWindow {
    const val DO = "do"
    fun action(context: Context) = context.packageName + ".SMALL_WINDOW"
    /** Before Android 12: the app asks for it itself when Home is pressed (Android 12 on does it by itself). */
    @Volatile var wanted = false; private set
    @Volatile var params: android.app.PictureInPictureParams? = null; private set

    fun set(activity: Activity, on: Boolean, playing: Boolean, width: Int, height: Int, skipSeconds: Int) {
        if (!activity.packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_PICTURE_IN_PICTURE)) return
        fun button(icon: Int, title: String, what: String, code: Int) = android.app.RemoteAction(
            android.graphics.drawable.Icon.createWithResource(activity, icon), app.sykino.client.ui.Words.tr(title), app.sykino.client.ui.Words.tr(title),
            android.app.PendingIntent.getBroadcast(activity, code,
                android.content.Intent(action(activity)).setPackage(activity.packageName).putExtra(DO, what),
                android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT))
        val b = android.app.PictureInPictureParams.Builder()
        // the film's own shape, within what Android allows for the window (between 1:2.39 and 2.39:1)
        if (width > 0 && height > 0) {
            val r = (width.toFloat() / height).coerceIn(1 / 2.39f, 2.39f)
            b.setAspectRatio(android.util.Rational((r * 1000).toInt(), 1000))
        } else b.setAspectRatio(android.util.Rational(16, 9))
        b.setActions(listOf(
            button(android.R.drawable.ic_media_rew, "Back $skipSeconds seconds", "back", 1),
            if (playing) button(android.R.drawable.ic_media_pause, "Pause", "pause", 2) else button(android.R.drawable.ic_media_play, "Play", "pause", 2),
            button(android.R.drawable.ic_media_ff, "Forward $skipSeconds seconds", "on", 3),
        ))
        if (android.os.Build.VERSION.SDK_INT >= 31) { b.setAutoEnterEnabled(on); b.setSeamlessResizeEnabled(true) }
        val p = b.build()
        params = p
        wanted = on
        runCatching { activity.setPictureInPictureParams(p) }
    }

    /** The player closed: Home no longer makes a small window. */
    fun off(activity: Activity) {
        wanted = false; params = null
        if (android.os.Build.VERSION.SDK_INT >= 31) runCatching {
            activity.setPictureInPictureParams(android.app.PictureInPictureParams.Builder().setAutoEnterEnabled(false).build())
        }
    }
}



private fun currentBrightness(context: Context): Float =
    ((context as? Activity)?.window?.attributes?.screenBrightness?.takeIf { it >= 0f })
        ?: (android.provider.Settings.System.getInt(context.contentResolver, android.provider.Settings.System.SCREEN_BRIGHTNESS, 128) / 255f)
/** Things the stats overlay shows that the player only tells us through events. */
private class PlaybackStats {
    var videoDecoder by mutableStateOf<String?>(null)
    var audioDecoder by mutableStateOf<String?>(null)
    var dropped by mutableIntStateOf(0)
    var bandwidth by mutableLongStateOf(0L)
    var buffered by mutableLongStateOf(0L)
    var serverHw by mutableStateOf<String?>(null)
    var badNetwork by mutableStateOf(false)
    var reconnecting by mutableStateOf(false)
}
@OptIn(UnstableApi::class)
@Composable
private fun StatsOverlay(player: ExoPlayer, info: PlayInfo?, stats: PlaybackStats, modifier: Modifier) {
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { while (true) { delay(1000); tick++ } }
    @Suppress("UNUSED_EXPRESSION") tick
    val v = player.videoFormat
    val a = player.audioFormat
    fun mbps(bits: Long) = if (bits > 0) "%.1f Mb/s".format(java.util.Locale.ROOT, bits / 1_000_000.0) else "–"
    val dvDecoder = stats.videoDecoder?.lowercase()?.let { "dolby" in it || "dvhe" in it || "dvav" in it || ".dv." in it } == true
    val hdr = when {
        v?.sampleMimeType == MimeTypes.VIDEO_DOLBY_VISION || v?.codecs?.startsWith("dv") == true ->
            if (dvDecoder) "Dolby Vision (full, by this device)" else "Dolby Vision shown as HDR (no Dolby Vision decoder here)"
        v?.colorInfo?.colorTransfer == C.COLOR_TRANSFER_ST2084 -> "HDR10"
        v?.colorInfo?.colorTransfer == C.COLOR_TRANSFER_HLG -> "HLG"
        else -> "SDR"
    }
    val rows = buildList {
        v?.let { f ->
            add("Video" to listOfNotNull(resolutionLabel(f.width, f.height), codecName(f.sampleMimeType),
                // the file's own rate: a converted stream only reports it rounded (23 for 23.976)
                (info?.source?.fps?.takeIf { it > 0 } ?: f.frameRate.toDouble().takeIf { it > 0 })?.let { "%.3f fps".format(java.util.Locale.ROOT, it).replace(".000", "") }).joinToString(" · "))
            add("Range" to hdr)
        }
        a?.let { f ->
            val ch = when (f.channelCount) { 6 -> "5.1"; 8 -> "7.1"; 2 -> "stereo"; 1 -> "mono"; else -> "${f.channelCount} ch" }
            val how = when {
                info?.soundOnly == true -> "converted"
                stats.audioDecoder == null -> "to the soundbar"
                else -> null
            }
            // Atmos in the film: passed on or played by a decoder that knows it, else only the surround sound under it
            val track = player.currentTracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }.indexOfFirst { it.isSelected }
            val atmos = info?.converted != true && (f.sampleMimeType == MimeTypes.AUDIO_E_AC3_JOC || info?.source?.audio?.getOrNull(track)?.format == "Dolby Atmos")
            val height = if (!atmos) null else if (stats.audioDecoder?.let { DeviceCaps.decodesAtmos(it) } != false) "Atmos" else NO_ATMOS
            add("Audio" to listOfNotNull(codecName(f.sampleMimeType), ch, height, how).joinToString(" · "))
        }
        add("Network" to listOfNotNull(mbps(stats.bandwidth), info?.source?.bitrate?.takeIf { it > 0 }?.let { "file ${mbps(it)}" }).joinToString(" · "))
        add("Smooth" to "${stats.dropped} dropped · ${"%.0f".format(java.util.Locale.ROOT, stats.buffered / 1000.0)} s buffered")
    }
    val why = info?.why?.takeIf { info.converted }
    val help = when {
        why == null -> emptyMap()
        info.soundOnly -> mapOf("Audio" to why)
        else -> mapOf("Video" to why)
    }
    // red: stalled or reconnecting; orange: the connection barely beats the film, or little is buffered
    val bitrate = info?.source?.bitrate ?: 0L
    val network = when {
        stats.reconnecting || stats.badNetwork -> NetworkHealth.Bad
        (bitrate > 0 && stats.bandwidth in 1 until bitrate * 3 / 2) || stats.buffered in 0 until 5_000 -> NetworkHealth.Weak
        else -> NetworkHealth.Good
    }
    StatsCard(direct = info?.converted != true, rows = rows, modifier = modifier, help = help, network = network)
}

/** A picture subtitle's height, as a fraction of the view's height; null for text or one placed some other way. */
private fun pictureHeight(c: androidx.media3.common.text.Cue, area: androidx.compose.ui.unit.IntSize): Float? {
    val bmp = c.bitmap ?: return null
    if (c.lineType != androidx.media3.common.text.Cue.LINE_TYPE_FRACTION || c.line == androidx.media3.common.text.Cue.DIMEN_UNSET) return null
    if (c.bitmapHeight != androidx.media3.common.text.Cue.DIMEN_UNSET) return c.bitmapHeight
    if (c.size == androidx.media3.common.text.Cue.DIMEN_UNSET || area.height <= 0 || bmp.width <= 0) return null
    return c.size * bmp.height / bmp.width * area.width / area.height
}

private fun anchor(type: Int) = when (type) {
    androidx.media3.common.text.Cue.ANCHOR_TYPE_MIDDLE -> 0.5f
    androidx.media3.common.text.Cue.ANCHOR_TYPE_END -> 1f
    else -> 0f
}

/** Where a picture subtitle's bottom is, as a fraction of the view's height. */
private fun pictureBottom(c: androidx.media3.common.text.Cue, area: androidx.compose.ui.unit.IntSize): Float? {
    val h = pictureHeight(c, area) ?: return null
    return c.line - h * anchor(c.lineAnchor) + h
}

/** A picture subtitle [scale]d about its bottom middle and moved for [lift] (see pictureTop). */
private fun placePicture(c: androidx.media3.common.text.Cue, scale: Float, lift: Int, area: androidx.compose.ui.unit.IntSize): androidx.media3.common.text.Cue {
    val h = pictureHeight(c, area) ?: return c
    if (c.size == androidx.media3.common.text.Cue.DIMEN_UNSET) return c
    val top = c.line - h * anchor(c.lineAnchor)
    val left = (if (c.position == androidx.media3.common.text.Cue.DIMEN_UNSET) 0.5f else c.position) - c.size * anchor(c.positionAnchor)
    val middle = left + c.size / 2
    return c.buildUpon()
        .setLine(pictureTop(top, h, scale, lift), androidx.media3.common.text.Cue.LINE_TYPE_FRACTION)
        .setLineAnchor(androidx.media3.common.text.Cue.ANCHOR_TYPE_START)
        .setPosition(middle - c.size * scale / 2).setPositionAnchor(androidx.media3.common.text.Cue.ANCHOR_TYPE_START)
        .setSize(c.size * scale).setBitmapHeight(h * scale)
        .build()
}
