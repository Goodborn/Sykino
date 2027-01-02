// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.desktop

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.Arrangement
import app.sykino.client.ui.JbButton
import app.sykino.client.ui.JbIcons
import androidx.compose.foundation.border
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import app.sykino.client.ui.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.sykino.client.AUDIO_MENU
import app.sykino.client.Controls
import app.sykino.client.NetworkHealth
import app.sykino.client.OptionMenu
import app.sykino.client.PlaybackError
import app.sykino.client.SLEEP_MENU
import app.sykino.client.LocalSyncPlay
import app.sykino.client.PartyButton
import app.sykino.client.RoomNotices
import app.sykino.client.RoomSync
import app.sykino.client.StatsCard
import app.sykino.client.resolutionLabel
import app.sykino.client.TEXT_MENU
import app.sykino.client.TrackChoice
import app.sykino.client.TrackMenu
import app.sykino.client.UpNextCard
import app.sykino.client.VIEW_MENU
import app.sykino.client.ViewMode
import app.sykino.client.data.Chapter
import app.sykino.client.data.Item
import app.sykino.client.data.Jellyfin
import app.sykino.client.data.PlayInfo
import app.sykino.client.data.Settings
import app.sykino.client.data.meaningful
import app.sykino.client.ui.BackHandler
import app.sykino.client.ui.Jb
import app.sykino.client.ui.LogoLoader
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt
import app.sykino.client.contentScale
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo

private val reportScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

/** An invisible mouse pointer while the controls are hidden. */
private val noCursor = PointerIcon(java.awt.Toolkit.getDefaultToolkit().createCustomCursor(
    java.awt.image.BufferedImage(1, 1, java.awt.image.BufferedImage.TYPE_INT_ARGB), java.awt.Point(0, 0), "none"))

/** Hush: loud scenes brought down, quiet ones (voices) lifted, and a limiter so nothing jumps out. */
private const val HUSH = "lavfi=[acompressor=threshold=0.05:ratio=4:attack=10:release=250:makeup=3,alimiter=limit=0.9]"

/** The film's own black bars in mpv's picture right now (see [app.sykino.client.edgeBars]), or null. */
private fun shotBars(engine: MpvEngine, shot: java.io.File): Float? = runCatching {
    shot.delete()
    engine.command("screenshot-to-file", shot.path, "video")
    val full = javax.imageio.ImageIO.read(shot) ?: return null
    val small = java.awt.image.BufferedImage(96, 216, java.awt.image.BufferedImage.TYPE_INT_RGB)
    small.createGraphics().apply {
        setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION, java.awt.RenderingHints.VALUE_INTERPOLATION_BILINEAR)
        drawImage(full, 0, 0, 96, 216, null); dispose()
    }
    app.sykino.client.edgeBars(small.getRGB(0, 0, 96, 216, null, 0, 96), 96, 216)
}.getOrNull()

/** How often mpv's own window failed to show a picture since Sykino started (a PC without a usable graphics chip, a remote desktop). */
@Volatile private var nativeFailures = 0

private data class MpvTrack(val id: String, val type: String, val label: String, val selected: Boolean)

/**
 * The PC player: mpv draws into its own window with the shared controls in a see-through layer
 * on top. If that isn't possible, mpv's frames are copied into Compose instead.
 */
@Composable
fun MpvPlayerScreen(api: Jellyfin, settings: Settings, start: Item, fromStart: Boolean, sourceId: String?, platform: DesktopPlatform, onClose: () -> Unit) {
    // films play through the system's mpv library: without it, how to get it on this PC instead of a crash
    if (!mpvThere) { NoMpv(onClose); return }
    // (a PC where mpv's own window failed twice since Sykino started isn't asked a third time: each try cost the
    // film's first two and a half seconds before the backup way took over, on every film)
    var native by remember { mutableStateOf(canEmbedVideo(platform) && nativeFailures < 2) }
    var resumeAt by remember { mutableStateOf<Double?>(null) }
    val options = remember {
        buildMap {
            // the size is mpv's sub-scale, which styled (ASS) subtitles follow too; sub-font-size alone only reaches plain ones
            put("sub-font-size", "40"); put("sub-scale", "%.2f".format(java.util.Locale.ROOT, settings.subScale))
            // lifted: mpv's sub-pos, which styled subtitles follow too (sub-margin-y only reaches plain ones)
            put("sub-pos", (100 - settings.subLift.coerceAtLeast(0)).toString())
            subBox(settings.subBackground).forEach { (k, v) -> put(k, v) }
            put("volume", platform.volume.coerceAtMost(settings.maxVolume).toString())
            put("volume-max", settings.maxVolume.toString())
        }
    }
    val fallBack: (Double?) -> Unit = { at ->
        nativeFailures++
        PlayerLog.write("video: native mpv window failed ($nativeFailures), copying frames instead"); resumeAt = at; native = false
    }
    val owner = platform.window
    if (native && owner != null) {
        var wid by remember { mutableStateOf<Long?>(null) }
        val video = remember { VideoWindow(owner) { wid = it } }
        var engine by remember { mutableStateOf<MpvEngine?>(null) }
        DisposableEffect(Unit) {
            video.open()
            onDispose { video.close { engine?.destroy() } }
        }
        // behind mpv's window, in case any edge of the main window shows
        Box(Modifier.fillMaxSize().background(Color.Black))
        // leaving: the film and its controls disappear first, then the app changes screen
        var leaving by remember { mutableStateOf(false) }
        val scope = rememberCoroutineScope()
        val close: () -> Unit = {
            if (!leaving) {
                leaving = true
                video.hide()
                scope.launch { delay(120); onClose() }
            }
        }
        DisposableEffect(Unit) {
            platform.closePlayer = close
            onDispose { if (platform.closePlayer === close) platform.closePlayer = null }
        }
        val w = wid ?: return
        if (engine == null) engine = MpvEngine(options, wid = w)
        val e = engine ?: return
        VideoOverlay(video.window, visible = !leaving, onPreviewKeyEvent = { e ->
            if (e.type != KeyEventType.KeyDown) false
            else if (platform.playerKeys?.invoke(e.key) == true) true
            else when (e.key) {
                Key.Escape -> platform.back()
                Key.F11 -> { platform.fullscreen.value = !platform.fullscreen.value; true }
                else -> false
            }
        }) {
            PlayerBody(api, settings, start, fromStart, sourceId, platform, close, e, resumeAt, fallBack)
        }
    } else {
        val engine = remember { MpvEngine(options) }
        PlayerBody(api, settings, start, fromStart, sourceId, platform, onClose, engine, resumeAt, null)
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun PlayerBody(
    api: Jellyfin, settings: Settings, start: Item, fromStart: Boolean, sourceId: String?, platform: DesktopPlatform, onClose: () -> Unit,
    engine: MpvEngine, resumeAt: Double?, onNativeFailed: ((Double?) -> Unit)?,
) {
    val native = engine.wid != null
    val scope = rememberCoroutineScope()
    // Watch together: in a room, play / pause / seek are asked of the room, and RoomSync
    // carries out what the server decides for everyone
    val room = LocalSyncPlay.current
    val inRoom = room?.room != null
    LaunchedEffect(room) { room?.log = { PlayerLog.write(it) } }

    var current by remember { mutableStateOf<Item?>(null) }
    var info by remember { mutableStateOf<PlayInfo?>(null) }
    // playing the copy downloaded to this computer
    var offline by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var networkLost by remember { mutableStateOf(false) }
    var reconnecting by remember { mutableStateOf(false) }
    var started by remember { mutableStateOf(false) }
    var ended by remember { mutableStateOf(false) }
    // "Smoother playback": this film converted by the server, offered only when it keeps stuttering
    var smoother by remember { mutableStateOf(false) }
    // test runs: JB_TEST_STUTTER=1 shows the offer straight away (for screenshots)
    var stutterOffered by remember { mutableStateOf(System.getenv("JB_TEST_STUTTER") != null && System.getenv("JB_TEST_SERVER") != null) }
    var isPlaying by remember { mutableStateOf(false) }
    var buffering by remember { mutableStateOf(true) }
    // when the film was last started or moved (running dry just after that is normal, see rememberRunsDry)
    var jumpedAt by remember { androidx.compose.runtime.mutableLongStateOf(System.currentTimeMillis()) }
    var stalledSince by remember { mutableLongStateOf(0L) }
    var badNetwork by remember { mutableStateOf(false) }
    // until the file is open: where it will start and how long it is, so the seek bar starts at the resume point
    var position by remember { mutableLongStateOf(if (fromStart) 0L else start.positionTicks / 10_000) }
    var duration by remember { mutableLongStateOf(start.runTimeTicks / 10_000) }
    var tracks by remember { mutableStateOf<List<MpvTrack>>(emptyList()) }
    var controls by remember { mutableStateOf(true) }
    var poke by remember { mutableIntStateOf(0) }
    var menu by remember { mutableStateOf<Int?>(null) }
    var sleepAt by remember { mutableLongStateOf(0L) }
    var sleepLength by remember { mutableLongStateOf(1L) }  // how long the running timer was set for, ms
    var sleepAfterEpisode by remember { mutableStateOf(false) }
    // the sound turned down for the sleep timer's last minute (restored when it ends)
    var sleepQuiet by remember { mutableStateOf(1f) }
    // a phone casting here turns the film's own loudness (0..1) within this PC's volume; each film starts at full
    var castGain by remember { mutableStateOf(1f) }
    var viewMode by remember { mutableStateOf(runCatching { ViewMode.valueOf(settings.viewMode) }.getOrDefault(ViewMode.Fill)) }
    var chapters by remember { mutableStateOf<List<Chapter>>(emptyList()) }
    var showChapters by remember { mutableStateOf(false) }
    var showEpisodes by remember { mutableStateOf(false) }
    var switching by remember { mutableStateOf(false) }
    var showStats by remember { mutableStateOf(System.getenv("JB_TEST_STATS") != null) }
    var nextFilm by remember { mutableStateOf<Item?>(null) }
    var nextDismissed by remember { mutableStateOf(false) }
    var countdown by remember { mutableIntStateOf(10) }
    var frame by remember { mutableStateOf<ImageBitmap?>(null) }
    var volumeShownAt by remember { mutableLongStateOf(0L) }
    var volumeVisible by remember { mutableStateOf(false) }
    // subtitle timing for the film playing (+ later, - earlier), and when it last changed (for its note)
    var subDelay by remember { mutableLongStateOf(0L) }
    var subDelayShownAt by remember { mutableLongStateOf(0L) }
    val focus = remember { FocusRequester() }
    val playFocus = remember { FocusRequester() }
    val skipMs = settings.skipSeconds * 1000L

    // the lock: a child watching can't stop, skip or leave the film
    val lock = remember { app.sykino.client.PlayerLock() }
    // "Still watching?" after a few episodes in a row with nobody pressing anything
    val still = remember { app.sykino.client.StillWatching() }
    // (never in a watch party: episodes move on there by the host, not by playing on)
    fun carryOn() { if (still.dimmed) engine.set("pause", "no"); still.pressed() }
    fun show() { if (lock.locked) return; if (still.active) { carryOn(); return }; still.pressed(); controls = true; poke++ }
    fun withKey(url: String) = if ("api_key=" in url) url else url + (if ('?' in url) "&" else "?") + "api_key=" + api.session.token

    fun stopReport() {
        val it = current ?: return
        val inf = info ?: return
        if (!started) return
        started = false
        val pos = position
        // the show's sound and subtitles, for its next episode (mpv counts tracks from 1; a conversion carries its own)
        if (!inf.converted) runCatching {
            app.sykino.client.ShowTracks.remember(platform.prefs("tracks"), it, inf.source,
                engine.get("aid")?.toIntOrNull()?.minus(1), engine.get("sid")?.toIntOrNull()?.minus(1))
        }
        // a downloaded film remembers where it was left, and tells the server when it can
        if (offline) platform.downloads?.let { d ->
            d.rememberPosition(it.id, pos, duration > 0 && pos >= duration * 0.92)
            // (and, an episode watched, the shows kept up to date make room and fetch the next, as online)
            reportScope.launch {
                d.sync(api)
                if (it.isEpisode) runCatching { app.sykino.client.data.DownloadKeeper.run(api, d, settings, platform.unmetered) }
            }
            return
        }
        reportScope.launch {
            api.report(Jellyfin.Report.Stop, it, inf, pos, false); api.stopConversion(inf)
            if (it.isEpisode) platform.downloads?.let { d -> runCatching { app.sykino.client.data.DownloadKeeper.run(api, d, settings, platform.unmetered) } }
        }
    }

    suspend fun play(item: Item, fromStart: Boolean = false, source: String? = null, at: Double? = null) {
        settings.filmStarts(item, before = current)
        if (current?.id != item.id) smoother = false   // a new film starts as the original again
        engine.log("asked to play ${item.name}")
        error = null; networkLost = false; reconnecting = false; ended = false
        nextFilm = null; nextDismissed = false; buffering = true; started = false; subDelay = 0; jumpedAt = System.currentTimeMillis()
        position = at?.let { (it * 1000).toLong() } ?: if (fromStart) 0L else item.positionTicks / 10_000
        duration = item.runTimeTicks / 10_000
        // downloaded: the copy on this computer, even online (progress is kept for the server)
        platform.downloads?.file(item.id)?.takeIf { !smoother }?.let { local ->
            val startMs = at?.let { (it * 1000).toLong() } ?: if (fromStart) 0L else platform.downloads?.position(item.id) ?: (item.positionTicks / 10_000)
            current = item; offline = true
            info = app.sykino.client.data.PlayInfo(local, item.sources.firstOrNull()?.id ?: item.id, "", startMs / 1000.0, emptyList(), source = item.sources.firstOrNull())
            position = startMs
            chapters = item.chapters.meaningful()
            kotlinx.coroutines.withContext(Dispatchers.IO) { engine.awaitReady() }
            engine.log("play ${item.name} · the downloaded copy · video ${engine.mode}")
            engine.load(local, startMs / 1000.0, paused = room?.room != null)
            return
        }
        offline = false
        var p = try { api.playable(item) } catch (_: Exception) { null } ?: run {
            networkLost = !api.reachable(); error = "Nothing to play here."; return
        }
        // mpv plays the original; the server converts only when they chose smoother playback for a
        // film that kept stuttering
        suspend fun ask(p: Item): app.sykino.client.data.PlayInfo {
            val picked = app.sykino.client.startTracks?.takeIf { it.itemId == p.id }
                ?: app.sykino.client.ShowTracks.start(platform.prefs("tracks"), p, p.sources.firstOrNull()) ?: app.sykino.client.defaultTracks(p.id, null)
            return api.playbackInfo(p, fromStart, source.takeIf { p.id == item.id }, { _, _, _, _ -> !smoother }, reencode = smoother,
                audioIndex = picked?.audio, subtitleIndex = picked?.subtitle, clarity = settings.clarity)
        }
        val inf = try { ask(p) } catch (_: Exception) {
            // it may have a new id since its page was read (it just came in, or a better copy replaced it): once
            // more with the server's own, else once more after a moment (a file still being read in)
            runCatching { api.refound(p) }.getOrNull()?.let { p = it } ?: delay(1500)
            try { ask(p) } catch (_: Exception) {
                networkLost = !api.reachable(); error = "The server couldn't find a playable file."; return
            }
        }
        current = p; info = inf
        scope.launch { api.viewing(p.id) }
        chapters = emptyList()
        scope.launch { chapters = api.item(p.id)?.chapters.orEmpty().meaningful() }
        // the next film of its collection: looked up once the film is under way (it reads the whole film list,
        // which got in the way of the film starting), and only kept if this film is still the one playing
        scope.launch { delay(15_000); api.nextFilm(p).let { n -> if (current?.id == p.id) nextFilm = n } }
        kotlinx.coroutines.withContext(Dispatchers.IO) { engine.awaitReady() }
        engine.log("play ${p.name} · ${inf.source?.label ?: "?"} · ${if (inf.converted) "converted" else "direct"} · video ${engine.mode}")
        // a room starts everyone together; otherwise it plays, also after the last episode ended paused
        engine.load(withKey(inf.url), at ?: inf.startSeconds, paused = room?.room != null)
    }

    fun seekTo(ms: Long) {
        jumpedAt = System.currentTimeMillis()
        if (inRoom) room!!.requestSeek(ms) else engine.command("seek", "%.3f".format(Locale.ROOT, ms / 1000.0), "absolute")
    }

    fun togglePause() {
        if (!inRoom) engine.command("cycle", "pause")
        else if (engine.flag("pause")) room!!.requestPlay() else room!!.requestPause()
    }

    // full screen on or off; from the small window, it grows back first
    fun bigScreen(on: Boolean) {
        if (!platform.smallWindow.value) { platform.fullscreen.value = on; return }
        platform.smallWindow.value = false
        if (on) scope.launch { delay(400); platform.fullscreen.value = true }
    }
    fun jump(ms: Long) {
        // not quite to the end (a clip under a second long has no room for that: coerceIn would throw)
        val target = (position + ms).let { if (duration > 0) it.coerceIn(0, (duration - 1000).coerceAtLeast(0)) else it.coerceAtLeast(0) }
        seekTo(target)
        position = target
        show()
    }

    fun setVolume(v: Int) {
        platform.volume = v.coerceIn(0, settings.maxVolume)
        engine.set("volume", platform.volume.toString())
        volumeShownAt = System.currentTimeMillis()
    }

    fun retry() {
        val cur = current
        error = null; reconnecting = false
        if (cur == null) { scope.launch { play(start, fromStart, sourceId) }; return }
        scope.launch { play(cur, false, sourceId, at = position / 1000.0) }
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

    // admins with Bazarr: subtitles' timing fixed, or translated, on the server
    val subTools = remember { app.sykino.client.SubtitleTools(api, scope) }
    // the subtitles on now, as Jellyfin numbers them (null: none, a conversion, or a file dropped on the player)
    fun subtitleNow(): Int? {
        val inf = info?.takeIf { !it.converted } ?: return null
        val n = tracks.filter { it.type == "sub" }.indexOfFirst { it.selected }
        return app.sykino.client.subtitleIndexAt(inf.source, n)
    }
    // Bazarr fixes the subtitles' timing (or translates them); once done, the film starts again at this moment with them
    fun fixSubtitles(index: Int, translate: Boolean) {
        val cur = current ?: return; val inf = info ?: return
        val audioNow = app.sykino.client.audioIndexAt(inf.source, tracks.filter { it.type == "audio" }.indexOfFirst { it.selected })
        fun again(sub: Int) {
            if (current?.id != cur.id || inRoom) return
            app.sykino.client.startTracks = app.sykino.client.StartTracks(cur.id, audioNow, sub)
            subDelay = 0
            stopReport()
            scope.launch { play(cur, false, sourceId, at = position / 1000.0) }
        }
        if (translate) subTools.translate(cur.id, inf.mediaSourceId, index) { made -> again(made ?: index) }
        else subTools.fix(cur.id, inf.mediaSourceId, index) { again(index) }
    }

    // switches to the server's conversion, carrying on from the same moment
    fun smootherNow() {
        val cur = current ?: return
        smoother = true
        scope.launch { play(cur, false, sourceId, at = position / 1000.0) }
    }

    // mpv's events arrive on its own thread
    DisposableEffect(engine) {
        // this film's file was opened (a broken one never is): what fails after that can be the picture's output
        val opened = java.util.concurrent.atomic.AtomicBoolean(false)
        engine.onLoaded = {
            opened.set(true)
            engine.log("loaded · decoder ${engine.get("hwdec-current") ?: "?"} · ${engine.get("video-params/gamma") ?: "?"} · DV ${videoTrack(engine, "dolby-vision-profile") ?: "no"}")
            scope.launch {
                info?.subtitles?.forEach { s -> engine.command("sub-add", withKey(s.url), "auto", s.title, s.language ?: "") }
                // the sound and subtitles picked on the film's page (a conversion already carries them)
                val inf = info; val cur = current
                if (inf != null && cur != null) (app.sykino.client.takeStartTracks(cur.id)
                    ?: app.sykino.client.ShowTracks.start(platform.prefs("tracks"), cur, inf.source) ?: app.sykino.client.defaultTracks(cur.id, inf.source))
                    .takeIf { !inf.converted }?.let { t ->
                    t.audio?.let { app.sykino.client.audioOrdinal(inf.source, it) }?.let { engine.set("aid", (it + 1).toString()) }
                    t.subtitle?.let { s ->
                        if (s == -1) engine.set("sid", "no")
                        else app.sykino.client.subtitleOrdinal(inf.source, s)?.let { engine.set("sid", (it + 1).toString()) }
                    }
                }
            }
            // mpv couldn't open its video output in our window: switch to copying frames
            if (onNativeFailed != null) scope.launch {
                delay(2500)
                // any picture in the file: mpv drops the video track itself when its output won't open
                val hasVideo = hasPicture(engine)
                engine.log("native video: vo ${engine.get("vo-configured")} · ${engine.get("current-gpu-context") ?: "?"} · decoder ${engine.get("hwdec-current") ?: "?"}")
                if (hasVideo && engine.get("vo-configured") != "yes") {
                    // mpv put back Xlib's default error handler when its output gave up, which would close the app
                    // on the next harmless X error (the window going away); Java's goes back first
                    XErrors.restore()
                    onNativeFailed(position / 1000.0)
                }
            }
        }
        engine.onEnded = { reason, code ->
            val wasOpened = opened.getAndSet(false)
            if (reason == 4) engine.log("stream ended with an error ($reason, $code)")
            if (reason == 4) scope.launch {
                // couldn't load / lost the stream
                if (started) { reconnecting = true; return@launch }
                networkLost = !api.reachable()
                // no picture output opened, and nothing to play the sound on either: mpv calls that a film that failed,
                // before the look above gets its turn. The copied frames are tried first (drawn without a graphics card too)
                if (!networkLost && onNativeFailed != null && wasOpened && code !in BROKEN_FILE && engine.get("vo-configured") != "yes") {
                    engine.log("no output of mpv's own opened: copying frames instead")
                    XErrors.restore()
                    onNativeFailed(position / 1000.0)
                } else {
                    // the backup way couldn't play it either: it's the film, and the next one gets the better picture again
                    if (onNativeFailed == null && wasOpened && nativeFailures > 0) nativeFailures--
                    error = "load"
                }
            }
        }
        // the film opens in the window as it is; full screen only when asked for (F, double-click, the button)
        onDispose {
            platform.fullscreen.value = false
            stopReport()
            Thread { engine.destroy() }.start()
        }
    }

    LaunchedEffect(start) { play(start, fromStart, sourceId, at = resumeAt) }
    // the phone casting here picked another sound or subtitle track (Jellyfin index, subtitles -1 = off): switched
    // in the file as it plays; a conversion carries its tracks, so that one starts again at the same moment
    fun remoteTrack(audio: Boolean, index: Int) {
        val inf = info ?: return; val cur = current ?: return
        if (inf.converted) {
            app.sykino.client.startTracks = app.sykino.client.StartTracks(cur.id, if (audio) index else null, if (audio) null else index)
            scope.launch { play(cur, false, sourceId, at = position / 1000.0) }
            return
        }
        if (!audio && index < 0) { engine.set("sid", "no"); return }
        val n = (if (audio) app.sykino.client.audioOrdinal(inf.source, index) else app.sykino.client.subtitleOrdinal(inf.source, index)) ?: return
        engine.set(if (audio) "aid" else "sid", (n + 1).toString())
    }

    // a phone casting here is this player's remote (not in a watch party, where the room decides)
    if (room != null && !inRoom) LaunchedEffect(room, engine) {
        room.remote.collect { c ->
            if (c.name in app.sykino.client.data.SyncPlay.TRACKS) { remoteTrack(c.name == "SetAudioStreamIndex", c.value ?: return@collect); return@collect }
            when (c.name) {
                "Pause" -> engine.set("pause", "yes")
                "Unpause" -> engine.set("pause", "no")
                "PlayPause" -> engine.command("cycle", "pause")
                "Seek" -> { seekTo(c.positionMs); position = c.positionMs }
                "SetVolume" -> {
                    castGain = ((c.value ?: 100) / 100f).coerceIn(0f, 1f)
                    engine.set("volume", (platform.volume * sleepQuiet * castGain).toInt().toString())
                    return@collect
                }
                else -> return@collect
            }
            show()
            val it = current; val inf = info
            if (it != null && inf != null) scope.launch {
                api.report(Jellyfin.Report.Progress, it, inf, position, c.name == "Pause" || (c.name != "Unpause" && engine.flag("pause")))
            }
        }
    }

    if (room != null && inRoom) DisposableEffect(engine) {
        val job = RoomSync(room, object : RoomSync.Control {
            override val positionMs get() = ((engine.double("time-pos") ?: 0.0) * 1000).toLong()
            override val isPlaying get() = !engine.flag("pause")
            override val isBuffering get() = engine.flag("paused-for-cache") || engine.flag("seeking") || engine.get("time-pos") == null
            override fun play() = engine.set("pause", "no")
            override fun pause() = engine.set("pause", "yes")
            override fun seekTo(ms: Long) { jumpedAt = System.currentTimeMillis(); engine.command("seek", "%.3f".format(Locale.ROOT, ms / 1000.0), "absolute") }
        }).start(scope)
        onDispose { job.cancel() }
    }
    // test runs: JB_TEST_CLOSE=<seconds> leaves the player like Esc would
    System.getenv("JB_TEST_CLOSE")?.toLongOrNull()?.let { s -> LaunchedEffect(Unit) { delay(s * 1000); onClose() } }

    // the sleep timer's time left once it's in its last minute (Long.MAX_VALUE before that), kept by the ticker
    // below: worked out while building the screen, it had the whole player built again on every tick
    var sleepLeftShown by remember { mutableLongStateOf(Long.MAX_VALUE) }

    // position, state and progress reports
    LaunchedEffect(engine) {
        var lastReport = 0L
        var lastTrackCount = -1
        while (isActive) {
            val t = engine.double("time-pos")
            val d = engine.double("duration")
            val paused = engine.flag("pause")
            val cache = engine.flag("paused-for-cache")
            val idle = engine.flag("core-idle")
            if (t != null && started) position = (t * 1000).toLong()   // before that: the resume point, set by play
            if (d != null) duration = (d * 1000).toLong()
            isPlaying = !paused && !idle
            buffering = cache || (t == null && error == null)
            stalledSince = if (cache && started) (stalledSince.takeIf { it > 0 } ?: System.currentTimeMillis()) else 0L
            badNetwork = stalledSince > 0 && System.currentTimeMillis() - stalledSince > 3000
            if (!started && t != null && !idle && current != null) {
                started = true
                engine.log("playing")
                val it = current!!; val inf = info!!
                if (!offline) launch { api.report(Jellyfin.Report.Start, it, inf, position, false) }
            }
            val count = engine.get("track-list/count")?.toIntOrNull() ?: 0
            if (count != lastTrackCount || System.currentTimeMillis() % 3000 < 250) { lastTrackCount = count; tracks = readTracks(engine, count) }
            val now = System.currentTimeMillis()
            // the sleep timer's last minutes: the sound eases down a little, then fades out in the last ten seconds
            // (mpv's volume already follows the ear, so a straight line sounds even)
            val sleepLeft = when { sleepAt > 0 -> sleepAt - now; sleepAfterEpisode && duration > 0 -> duration - position; else -> Long.MAX_VALUE }
            sleepLeftShown = if (sleepLeft > 61_000) Long.MAX_VALUE else sleepLeft
            val quiet = app.sykino.client.sleepVolume(sleepLeft)
            if (quiet < 1f || quiet != sleepQuiet) { sleepQuiet = quiet; engine.set("volume", (platform.volume * quiet * castGain).toInt().toString()) }
            // sleep timer: the film stops and the player closes (its place is saved)
            if (sleepAt in 1..now) {
                sleepAt = 0
                engine.set("pause", "yes")
                onClose()
            }
            if (started && now - lastReport > 10_000) {
                lastReport = now
                val it = current; val inf = info
                if (it != null && inf != null && !offline) launch { api.report(Jellyfin.Report.Progress, it, inf, position, paused) }
            }
            // the end: next episode, the next film of the collection, or back
            if (started && !ended && engine.flag("eof-reached")) {
                stopReport()
                sleepAt = 0
                val finished = current
                launch {
                    val next = finished?.takeIf { it.isEpisode && !sleepAfterEpisode && settings.autoplay }?.let { api.nextInLine(it) }
                    when {
                        // a watch party: the host's app moves everyone on; a guest waits for it (then leaves)
                        next != null && inRoom -> if (!room!!.moveOn(next.id, 0)) { room.waitingForHost(); delay(30_000); onClose() }
                        next != null -> { still.playedOn(); play(next) }
                        nextFilm != null && !nextDismissed && !sleepAfterEpisode -> endedFilm()
                        else -> onClose()
                    }
                }
                ended = true
            }
            delay(200)
        }
    }

    // each new video frame -> an image for Compose
    if (!native) LaunchedEffect(engine) {
        var last = -1L
        // Each frame's picture is memory outside Java's own (4 MB for a small window, 33 MB for a 4K one), which Java
        // only gave back when it next tidied up, and it rarely had reason to: a film played this way took 2 to 3 GB
        // within a minute and kept it. Each picture is now let go by hand a few frames after the next one replaced it
        // (not at once: the frame being drawn may still be the one before).
        val shown = ArrayDeque<org.jetbrains.skia.Bitmap>()
        while (isActive) {
            withFrameNanos { }
            val f = engine.latest.get()
            if (f != null && f.seq != last) {
                val picture = org.jetbrains.skia.Bitmap()
                // (copied out under the frame's lock: the player fills the same three frames again and again)
                val copied = synchronized(f) {
                    last = f.seq
                    picture.installPixels(ImageInfo(f.w, f.h, ColorType.RGBA_8888, ColorAlphaType.OPAQUE), f.rgba, f.w * 4)
                }
                if (copied) {
                    picture.setImmutable()
                    frame = picture.asComposeImageBitmap()
                    shown.addLast(picture)
                    while (shown.size > 4) runCatching { shown.removeFirst().close() }
                } else runCatching { picture.close() }
            }
        }
    }

    // after a drop: wait for the server, then carry on from the same spot
    // the backup way drew nothing either: say so rather than leave a black screen with sound
    LaunchedEffect(started) {
        if (native || !started) return@LaunchedEffect
        delay(6000)
        if (error == null && hasPicture(engine) && engine.latest.get() == null) { engine.log("no picture in the backup way either"); error = NO_PICTURE }
    }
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

    LaunchedEffect(ended) {
        if (!ended || nextFilm == null || nextDismissed || !settings.autoplay) return@LaunchedEffect
        for (i in 10 downTo 1) { countdown = i; delay(1000) }
        nextFilm?.let { scope.launch { play(it) } } ?: onClose()
    }

    // controls fade after a few seconds without the mouse moving
    LaunchedEffect(poke, isPlaying, menu, showChapters, showEpisodes) {
        if (controls && isPlaying && menu == null && !showChapters && !showEpisodes && System.getenv("JB_TEST_CONTROLS") == null) { delay(3000); controls = false }
    }

    LaunchedEffect(viewMode) {
        engine.set("panscan", if (viewMode == ViewMode.Fill) "1.0" else "0.0")
    }
    // the settings in the player's own panel show on the film straight away
    LaunchedEffect(settings.subBackground) {
        engine.set("sub-border-style", if (settings.subBackground) "background-box" else "outline-and-shadow")
        if (settings.subBackground) engine.set("sub-back-color", "#B3000000")
    }
    // subtitles in the black under the picture when there's room for two lines there (the film's own bars, or the
    // window's), as on the TV and phone: the film's bars from a small copy of the picture now and then
    var burned by remember { mutableStateOf(0f) }
    LaunchedEffect(current?.id) {
        burned = 0f
        if (current == null) return@LaunchedEffect
        val shot = java.io.File(System.getProperty("java.io.tmpdir"), "sykino-bars-${ProcessHandle.current().pid()}.jpg")
        val seen = ArrayDeque<Float>()
        var taken = 0
        delay(2500)
        try {
            while (isActive) {
                withContext(Dispatchers.IO) { shotBars(engine, shot) }?.let { b ->
                    seen.addLast(b); taken++
                    if (seen.size > 15) seen.removeFirst()
                    burned = app.sykino.client.burnedBars(seen.toList())
                }
                delay(if (taken < 8) 3_000 else 20_000)
            }
        } finally { shot.delete() }
    }
    LaunchedEffect(settings.subBackground) { subBox(settings.subBackground).forEach { (k, v) -> engine.set(k, v) } }
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { app.sykino.client.SubtitleRoom.now = null; app.sykino.client.SubtitleRoom.pictures = false } }
    LaunchedEffect(burned, viewMode, settings.subPercent, settings.subLift) {
        var last = ""
        while (isActive) {
            val w = engine.get("osd-width")?.toIntOrNull() ?: 0
            val h = engine.get("osd-height")?.toIntOrNull() ?: 0
            // mpv's sizes are of a 720-high window: 22 above the bottom, 40 high
            val (pad, size) = app.sykino.client.subtitlePlace(w, h, engine.double("video-params/dw")?.toFloat() ?: 0f,
                engine.double("video-params/dh")?.toFloat() ?: 0f, viewMode.contentScale(), burned, settings.subScale,
                22 / 720f, 40 / (720f - 22))
            // Position. Higher: sub-pos, which styled subtitles follow too. Lower: plain ones get less room under them;
            // styled ones (which keep their own room, sub-margin-y doesn't reach them) are moved down by sub-pos past 100
            val lift = settings.subLift
            val codec = engine.get("current-tracks/sub/codec")
            // picture subtitles (Blu-ray PGS, DVD) only follow sub-pos and sub-scale, like styled ones; their room is the usual one
            val picture = engine.get("current-tracks/sub/image") == "yes"
            val styled = codec == "ass" || codec == "ssa" || picture
            val room = when {
                picture -> app.sykino.client.PICTURE_ROOM
                styled -> app.sykino.client.assRoom(engine.get("sub-ass-extradata")) ?: 0f
                else -> pad
            }
            app.sykino.client.SubtitleRoom.now = room
            app.sykino.client.SubtitleRoom.pictures = picture
            val margin = ((if (!styled && lift < 0) app.sykino.client.data.subRoom(pad, lift) else pad) * 720).roundToInt().toString()
            val pos = "%.2f".format(java.util.Locale.ROOT, 100f - lift.coerceAtLeast(0) + if (styled) room * app.sykino.client.data.subDown(lift) * 100 else 0f)
            // the placed size, split into mpv's base size and its scale (which styled subtitles follow as well)
            val scale = settings.subScale
            val font = (if (h > 0) size / h * 720 / scale else 40f).roundToInt().toString()
            // pictures at 100 % are their own size (text is drawn a touch over a player's default, see subScale)
            val scaled = "%.2f".format(java.util.Locale.ROOT, if (picture) scale / 1.1f else scale)
            if ("$margin/$font/$scaled/$pos" != last) {
                last = "$margin/$font/$scaled/$pos"
                engine.set("sub-margin-y", margin); engine.set("sub-font-size", font); engine.set("sub-scale", scaled); engine.set("sub-pos", pos)
            }
            delay(1000)
        }
    }
    LaunchedEffect(settings.hush) { engine.set("af", if (settings.hush) HUSH else "") }
    // Clarity changed: the same moment again, at the new size
    var clarityShown by remember { mutableStateOf(settings.clarity) }
    LaunchedEffect(settings.clarity) {
        if (settings.clarity == clarityShown) return@LaunchedEffect
        clarityShown = settings.clarity
        val cur = current ?: return@LaunchedEffect
        stopReport()
        play(cur, false, sourceId, at = position / 1000.0)
    }
    LaunchedEffect(subDelay) { engine.set("sub-delay", "%.3f".format(java.util.Locale.ROOT, subDelay / 1000.0)) }
    LaunchedEffect(settings.maxVolume) {
        engine.set("volume-max", settings.maxVolume.toString())
        if (platform.volume > settings.maxVolume) setVolume(settings.maxVolume)
    }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    // test runs: JB_TEST_FIND=<words> opens Find a line with them typed in (for screenshots)
    if (System.getenv("JB_TEST_FIND") != null && System.getenv("JB_TEST_SERVER") != null)
        LaunchedEffect(Unit) { delay(6000); menu = app.sykino.client.FIND_MENU }

    // "Play on a TV" open: over the film, so it's shown by the player where the film has a window of its own
    val pickingTv = app.sykino.client.ui.CastUi.request?.fromPlayer == true
    DisposableEffect(native) {
        app.sykino.client.ui.CastUi.shownByPlayer = native
        onDispose { app.sykino.client.ui.CastUi.shownByPlayer = false; app.sykino.client.ui.CastUi.request = null }
    }

    // the player's keys work at window level: they must not depend on which button has focus
    // (a click on the picture hides the controls, and a focused button going away left no focus)
    // (a key going down; true when the player used it)
    val keys = androidx.compose.runtime.rememberUpdatedState { key: Key ->
        // locked: every key is used up doing nothing; Enter or L held opens it
        if (lock.locked) { lock.keyDown(key == Key.Enter || key == Key.NumPadEnter || key == Key.L); return@rememberUpdatedState true }
        if (still.active) { carryOn(); return@rememberUpdatedState true }
        if (menu != null || pickingTv) return@rememberUpdatedState false
        when (key) {
            Key.Spacebar, Key.K -> { togglePause(); show(); true }
            Key.DirectionLeft -> { jump(-skipMs); true }
            Key.DirectionRight -> { jump(skipMs); true }
            Key.DirectionUp -> { setVolume(platform.volume + 5); true }
            Key.DirectionDown -> { setVolume(platform.volume - 5); true }
            // subtitles earlier / later, as in mpv
            Key.Z -> { subDelay -= 250; subDelayShownAt = System.currentTimeMillis(); true }
            Key.X -> { subDelay += 250; subDelayShownAt = System.currentTimeMillis(); true }
            Key.M -> { engine.command("cycle", "mute"); volumeShownAt = System.currentTimeMillis(); true }
            Key.F -> { bigScreen(!platform.fullscreen.value); true }
            // full screen: Esc leaves full screen first (the small window: grows back); in a window it's Back as usual
            Key.Escape -> if (platform.smallWindow.value) { platform.smallWindow.value = false; true }
                else if (platform.fullscreen.value) { platform.fullscreen.value = false; true } else false
            else -> false
        }
    }
    // subtitle files dragged onto the player: added to the film and picked
    DisposableEffect(engine) {
        val drop: (List<java.io.File>) -> Unit = { files ->
            scope.launch {
                files.forEach { f -> engine.command("sub-add", f.absolutePath, "select", f.nameWithoutExtension) }
                delay(300)
                tracks = readTracks(engine, engine.get("track-list/count")?.toIntOrNull() ?: 0)
                subDelayShownAt = 0
                show()
            }
        }
        app.sykino.desktop.SubtitleDrop.handler = drop
        onDispose { if (app.sykino.desktop.SubtitleDrop.handler === drop) app.sykino.desktop.SubtitleDrop.handler = null }
    }
    DisposableEffect(Unit) {
        val h: (Key) -> Boolean = { keys.value(it) }
        val up: (Key) -> Unit = { if (it == Key.Enter || it == Key.NumPadEnter || it == Key.L) lock.keyUp() }
        platform.playerKeys = h
        platform.playerKeyUp = up
        onDispose {
            if (platform.playerKeys === h) platform.playerKeys = null
            if (platform.playerKeyUp === up) platform.playerKeyUp = null
        }
    }

    BackHandler {
        when {
            still.active -> carryOn()
            lock.locked -> lock.poked++
            menu != null -> menu = null
            showChapters -> showChapters = false
            showEpisodes -> showEpisodes = false
            else -> onClose()
        }
    }

    val lastMove = remember { longArrayOf(0L) }
    // the small window goes with the player
    DisposableEffect(Unit) { onDispose { platform.smallWindow.value = false } }

    Box(
        Modifier.fillMaxSize().then(if (native) Modifier else Modifier.background(Color.Black))
            .onSizeChanged { engine.targetW = it.width; engine.targetH = it.height }
            .focusRequester(focus).focusable()
            .then(if (!controls && menu == null && !pickingTv && !lock.locked) Modifier.pointerHoverIcon(noCursor) else Modifier)
            // the mouse moving keeps the controls up. A mouse says so hundreds of times a second, and each time had the
            // whole player built again (as often as the screen draws, while the film plays): now at most a few times a
            // second while the controls are already showing, and at once when they're hidden
            .onPointerEvent(PointerEventType.Move) {
                val now = System.nanoTime()
                if (!controls || now - lastMove[0] > 250_000_000L) { lastMove[0] = now; show() }
            }
            .onPointerEvent(PointerEventType.Scroll) { e ->
                val dy = e.changes.firstOrNull()?.scrollDelta?.y ?: 0f
                // a list that is open (subtitles, audio…) takes the wheel for itself
                if (menu != null || pickingTv || showChapters || showEpisodes || e.changes.any { it.isConsumed }) return@onPointerEvent
                if (lock.locked) lock.poked++ else setVolume(platform.volume + if (dy < 0) 5 else -5)
            }
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = { togglePause(); show() },
                    onDoubleTap = { if (platform.smallWindow.value) platform.smallWindow.value = false else bigScreen(!platform.fullscreen.value) },
                )
            },
    ) {
        frame?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds) }


        app.sykino.client.SleepCountdown(sleepLeftShown,
            onKeep = { sleepAt = 0; sleepAfterEpisode = false; sleepLeftShown = Long.MAX_VALUE; show() })

        // subtitle timing, for a moment after Z or X
        var subDelayVisible by remember { mutableStateOf(false) }
        LaunchedEffect(subDelayShownAt) { if (subDelayShownAt > 0) { subDelayVisible = true; delay(1500); subDelayVisible = false } }
        AnimatedVisibility(subDelayVisible, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.align(Alignment.TopCenter).padding(top = 72.dp)) {
            Text(when {
                subDelay == 0L -> "Subtitles: on time"
                subDelay > 0 -> "Subtitles: ${java.text.DecimalFormat("0.##").format(subDelay / 1000.0)} s later"
                else -> "Subtitles: ${java.text.DecimalFormat("0.##").format(-subDelay / 1000.0)} s earlier"
            }, fontSize = 15.sp, color = Jb.text,
                modifier = Modifier.clip(RoundedCornerShape(50)).background(Color.Black.copy(alpha = 0.6f)).padding(horizontal = 16.dp, vertical = 8.dp))
        }

        // volume, for a moment after it changes
        LaunchedEffect(volumeShownAt) { if (volumeShownAt > 0) { volumeVisible = true; delay(1200); volumeVisible = false } }
        app.sykino.client.VolumeOsd(volumeVisible, platform.volume, settings.maxVolume, engine.flag("mute"),
            Modifier.align(Alignment.TopCenter).padding(top = 28.dp))


        if (room != null) app.sykino.client.ChatOverlay(room, settings, controls && error == null && !ended)
        if (room != null) RoomNotices(room, Modifier.align(Alignment.TopEnd).padding(top = if (controls) 72.dp else 16.dp))

        if (showStats) Stats(engine, info, when {
            reconnecting || badNetwork -> NetworkHealth.Bad
            (engine.double("demuxer-cache-duration") ?: 0.0) < 5.0 -> NetworkHealth.Weak
            else -> NetworkHealth.Good
        }, Modifier.align(Alignment.TopEnd).padding(end = 16.dp, top = 76.dp))

        // skip intro / recap / credits, find a line
        val playing = current ?: start
        val extras = app.sykino.client.rememberPlayerExtras(api, playing, info?.mediaSourceId)
        val features = app.sykino.client.LocalFeatures.current
        if (error == null && !ended && features.skipIntro) app.sykino.client.SkipButton(extras.segments, { position },
            onSkip = { seekTo(it); position = it },
            modifier = Modifier.align(Alignment.BottomEnd).padding(end = 24.dp, bottom = if (controls) 150.dp else 40.dp))
        // the next episode, while the credits roll: only with Autoplay on
        app.sykino.client.AutoplayNote(api, playing, extras.segments, { position }, duration,
            on = settings.autoplay && error == null && !ended && !sleepAfterEpisode,
            onPlay = if (inRoom) null else ({ n -> stopReport(); scope.launch { play(n) } }),
            modifier = Modifier.align(Alignment.CenterEnd).padding(end = 24.dp))

        val small = platform.smallWindow.value
        if (small) AnimatedVisibility(controls && error == null && !ended, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.fillMaxSize()) {
            SmallWindowControls(isPlaying, position, duration, onPlayPause = { togglePause(); show() },
                onGrow = { platform.smallWindow.value = false }, onClose = onClose)
        }
        AnimatedVisibility(controls && error == null && !ended && !small, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.fillMaxSize()) {
            Controls(
                item = current ?: start,
                isPlaying = isPlaying,
                position = position,
                duration = duration,
                skipMs = skipMs,
                playFocus = playFocus,
                onBack = onClose,
                onPlayPause = { togglePause(); show() },
                onSeekBy = { jump(it) },
                onSeekTo = { seekTo(it); position = it; show() },
                onMenu = { menu = it },
                hasSubs = tracks.any { it.type == "sub" },
                hasAudioChoice = tracks.count { it.type == "audio" } > 1,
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
                showBrightness = false,
                // only while subtitles are on: the lines come from them
                onFindLine = if (features.findLine && tracks.any { it.type == "sub" && it.selected }) ({ menu = app.sykino.client.FIND_MENU }) else null,
                fullscreen = platform.fullscreen.value,
                onLock = { menu = null; showChapters = false; showEpisodes = false; controls = false; lock.lock() },
                onEpisodes = (current ?: start).takeIf { it.isEpisode && it.seriesId != null && (!inRoom || room!!.hosting) }
                    ?.let { { open: Boolean -> showEpisodes = open; poke++ } },
                showEpisodes = showEpisodes,
                episodes = { m -> app.sykino.client.EpisodeRow(api, current ?: start, platform.downloads?.all().orEmpty().filter { it.done }.map { it.item }, m, ::pickEpisode) },
                party = room?.takeIf { it.room != null }?.let { sp -> { app.sykino.client.ChatButton(sp, settings) { poke++ }; PartyButton(sp) { poke++ } } },
                // the film goes on on a TV from here; this player closes once it plays there
                onCast = if (room?.room == null) ({
                    app.sykino.client.ui.CastUi.request = app.sykino.client.ui.CastRequest(current ?: start, position, info?.mediaSourceId, fromPlayer = true)
                }) else null,
                onSmallWindow = { menu = null; showChapters = false; showEpisodes = false; platform.smallWindow.value = true },
                onFullscreen = {
                    platform.fullscreen.value = !platform.fullscreen.value; poke++
                    PlayerLog.write("full screen button: full screen ${platform.fullscreen.value}")
                },
            )
        }

        // in the play / pause button's place, over the controls
        app.sykino.client.BufferingIndicator((buffering || !started || reconnecting) && error == null && !ended, Modifier.fillMaxSize(),
            starting = !started, slow = badNetwork, offline = reconnecting)

        // frames dropping every second for 5 seconds: offer the server's conversion (never switches by itself)
        LaunchedEffect(current?.id, smoother) {
            fun drops() = ((engine.double("frame-drop-count") ?: 0.0) + (engine.double("decoder-frame-drop-count") ?: 0.0)).toInt()
            var last = drops()
            val window = ArrayDeque<Int>()
            while (!smoother && !stutterOffered) {
                delay(1000)
                val now = drops()
                window.addLast(if (isPlaying && !buffering) (now - last).coerceAtLeast(0) else 0); last = now
                if (window.size > 5) window.removeFirst()
                // and 10+ seconds downloaded ahead: the network is keeping up, it's the device that isn't
                val ahead = engine.double("demuxer-cache-duration") ?: 0.0
                if (app.sykino.client.keepsStuttering(window.toList()) && ahead >= 10.0 && features.smoother) stutterOffered = true
            }
        }
        var stutterDismissed by remember(current?.id) { mutableStateOf(false) }
        AnimatedVisibility(stutterOffered && !stutterDismissed && !smoother && error == null && !ended, enter = fadeIn(), exit = fadeOut(),
            modifier = Modifier.align(Alignment.BottomEnd).padding(end = 20.dp, bottom = if (controls) 110.dp else 20.dp)) {
            Row(
                Modifier.widthIn(max = 460.dp).clip(RoundedCornerShape(18.dp)).background(app.sykino.client.playerGlass)
                    .border(1.dp, app.sykino.client.playerEdge, RoundedCornerShape(18.dp)).padding(12.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("Stuttering? The server can convert this film so it plays smoothly.", fontSize = 13.sp, color = Jb.text,
                    modifier = Modifier.weight(1f, fill = false))
                app.sykino.client.PlayerButton(JbIcons.close, "Not now", { stutterDismissed = true }, label = "Not now", size = 40.dp, iconSize = 14.dp)
                app.sykino.client.PlayerWhiteButton("Convert", { stutterDismissed = true; smootherNow() })
            }
        }

        // the film keeps running dry while it plays: a small hint at a lower Clarity (Not now: not again this run)
        val runsDry = app.sykino.client.rememberRunsDry(current?.id to settings.clarity, stalled = buffering && !engine.flag("pause"),
            started = started) { jumpedAt }
        val lowerTo = app.sykino.client.SlowHint.lower(settings.clarity, info?.source?.height ?: 0)
        AnimatedVisibility(runsDry && lowerTo != null && !app.sykino.client.SlowHint.dismissed && !offline && !inRoom && error == null && !ended &&
                !(stutterOffered && !stutterDismissed), enter = fadeIn(), exit = fadeOut(),
            modifier = Modifier.align(Alignment.BottomEnd).padding(end = 20.dp, bottom = if (controls) 110.dp else 20.dp)) {
            app.sykino.client.SlowConnectionHint(lowerTo ?: settings.clarity, { lowerTo?.let { settings.clarity = it } })
        }

        val next = nextFilm
        // from the credits (or the last 90 s) on; only the moment it's reached redraws anything
        val inCredits by remember { androidx.compose.runtime.derivedStateOf {
            val creditsAt = chapters.firstOrNull { c -> c.name.contains("credit", true) }?.startMs ?: (duration - 90_000)
            duration > 0 && position >= creditsAt
        } }
        AnimatedVisibility(next != null && !nextDismissed && error == null && (ended || inCredits),
            enter = fadeIn(tween(500)), exit = fadeOut(tween(300)),
            modifier = Modifier.align(Alignment.BottomEnd).padding(end = 20.dp, bottom = if (controls && !ended) 110.dp else 20.dp)) {
            if (next != null) UpNextCard(api, next, if (ended && settings.autoplay) countdown else null,
                onPlay = { stopReport(); scope.launch { play(next) } },
                onCancel = { nextDismissed = true; if (ended) onClose() })
        }

        error?.let { PlaybackError(networkLost, onRetry = ::retry, onBack = onClose, noPicture = it == NO_PICTURE) }

        // typing a line needs the keyboard in the controls layer (it never has it otherwise)
        val typing = menu == app.sykino.client.FIND_MENU
        LaunchedEffect(typing) { if (native) Layers.typing(typing, platform.window) }
        // a menu that closes fades away (the one closing stays while it goes)
        app.sykino.client.ui.Leaving(menu) { shown -> when (shown) {
            app.sykino.client.FIND_MENU -> app.sykino.client.FindLineDialog(api, playing, info?.mediaSourceId,
                onPick = { seekTo(it); position = it; menu = null; show() }, onDismiss = { menu = null },
                startWith = System.getenv("JB_TEST_FIND").orEmpty())
            app.sykino.client.SETTINGS_MENU -> {
              app.sykino.client.PlayerSettingsPanel(settings, volumeBoost = true, surround = false,
                subDelayMs = subDelay, onSubDelay = if (tracks.any { it.type == "sub" }) ({ subDelay = it }) else null,
                subDelayNote = "Lines too early or too late? Nudge them for this film (Z and X work too)",
                // (not for a downloaded copy: the fixed or translated subtitles are on the server, not in it)
                subTools = subTools.takeIf { !offline && info?.converted == false },
                subLanguage = subtitleNow()?.let { idx -> info?.source?.subtitles?.firstOrNull { it.index == idx }?.language }
                    ?.let(app.sykino.client.data.SubtitleHelp::twoLetter),
                onFixTiming = subtitleNow()?.let { idx -> { fixSubtitles(idx, translate = false) } },
                onTranslate = subtitleNow()?.let { idx -> { fixSubtitles(idx, translate = true) } },
                onDismiss = { menu = null; show() }, anchor = app.sykino.client.MenuAnchors[app.sykino.client.SETTINGS_MENU])
            }
            VIEW_MENU -> OptionMenu("View", ViewMode.entries.map { it.label + when (it) {
                ViewMode.Fit -> "  (whole picture)"; ViewMode.Fill -> "  (fill the screen, crops edges)" } },
                selected = viewMode.ordinal, onPick = { viewMode = ViewMode.entries[it]; settings.viewMode = viewMode.name; menu = null; show() },
                onDismiss = { menu = null }, anchor = app.sykino.client.MenuAnchors[VIEW_MENU])
            SLEEP_MENU -> app.sykino.client.SleepMenu(
                isEpisode = (current ?: start).isEpisode,
                leftMs = if (duration > 0) duration - position else Long.MAX_VALUE,
                minutesLeft = if (sleepAt > 0) ((sleepAt - System.currentTimeMillis()) / 60_000 + 1).toInt().coerceAtLeast(1) else 0,
                endOfFilm = sleepAfterEpisode,
                left = if (sleepAt > 0) (sleepAt - System.currentTimeMillis()) / sleepLength.toFloat() else 1f,
                onPick = { m ->
                    sleepAfterEpisode = m == -1
                    sleepAt = if (m > 0) System.currentTimeMillis() + m * 60_000L else 0
                    if (m > 0) sleepLength = m * 60_000L
                    menu = null; show()
                },
                onDismiss = { menu = null }, anchor = app.sykino.client.MenuAnchors[SLEEP_MENU])
            AUDIO_MENU, TEXT_MENU -> {
                val type = if (shown == AUDIO_MENU) "audio" else "sub"
                val list = tracks.filter { it.type == type }
                TrackMenu(
                    title = if (type == "audio") "Audio" else "Subtitles",
                    options = list.map { TrackChoice(it.label, it.selected, it.id) },
                    allowOff = type == "sub",
                    offSelected = type == "sub" && list.none { it.selected },
                    onPick = { choice ->
                        engine.set(if (type == "audio") "aid" else "sid", (choice?.ref as String?) ?: "no")
                        tracks = readTracks(engine, tracks.size)
                        menu = null; show()
                    },
                    onDismiss = { menu = null },
                    anchor = app.sykino.client.MenuAnchors[shown],
                    timingMs = subDelay,
                    onTiming = if (type == "sub" && list.any { it.selected }) ({ subDelay = it; subDelayShownAt = System.currentTimeMillis() }) else null,
                )
            }
        } }
        if (native) app.sykino.client.ui.CastUi.request?.takeIf { it.fromPlayer }?.let { req ->
            app.sykino.client.ui.CastPicker(api, req, onCast = { app.sykino.client.ui.CastUi.onCast(it) },
                onDismiss = { app.sykino.client.ui.CastUi.request = null; show() })
        }
        app.sykino.client.StillWatchingCard(still, onPause = { engine.set("pause", "yes") }, onCarryOn = ::carryOn)
        // over everything: while locked, every click stops here
        app.sykino.client.LockLayer(lock)
    }
}

private fun readTracks(engine: MpvEngine, count: Int): List<MpvTrack> = (0 until count).mapNotNull { i ->
    val p = "track-list/$i"
    val type = engine.get("$p/type") ?: return@mapNotNull null
    if (type == "video") return@mapNotNull null
    val lang = engine.get("$p/lang")?.takeIf { it.isNotBlank() && it != "und" }
        ?.let { Locale.forLanguageTag(it).displayLanguage.ifBlank { it } }
    val title = engine.get("$p/title")?.takeIf { it.isNotBlank() }
    val extra = buildList {
        if (type == "audio") {
            engine.get("$p/codec")?.uppercase()?.let { add(it) }
            engine.get("$p/demux-channel-count")?.toIntOrNull()?.let { add(if (it == 6) "5.1" else if (it == 8) "7.1" else "${it}ch") }
        }
        if (engine.get("$p/forced") == "yes") add("forced")
    }.joinToString(" · ")
    val name = title ?: lang ?: "Track ${i + 1}"
    MpvTrack(engine.get("$p/id") ?: return@mapNotNull null, type, if (extra.isEmpty()) name else "$name  ·  $extra", engine.get("$p/selected") == "yes")
}

/** What's playing and how, in a few short rows. */
@Composable
private fun Stats(engine: MpvEngine, info: PlayInfo?, network: NetworkHealth, modifier: Modifier) {
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { while (true) { delay(1000); tick++ } }
    tick
    val w = engine.get("width")?.toIntOrNull() ?: 0
    val h = engine.get("height")?.toIntOrNull() ?: 0
    val tenBit = engine.get("video-params/pixelformat")?.contains("10") == true
    val fps = engine.get("container-fps")?.toDoubleOrNull()
    val dv = videoTrack(engine, "dolby-vision-profile")
    val gamma = engine.get("video-params/gamma")
    val native = engine.mode == "native"
    val hw = engine.get("hwdec-current")?.takeIf { it != "no" && it.isNotBlank() }
    val ch = engine.get("audio-params/channel-count")?.toIntOrNull()
    val rows = listOf(
        "Video" to listOfNotNull(resolutionLabel(w, h), engine.get("video-format")?.uppercase()?.let { if (tenBit) "$it 10-bit" else it },
            fps?.let { "%.3f fps".format(java.util.Locale.ROOT, it).replace(".000", "") }).joinToString(" · "),
        "Range" to when {
            dv != null && native -> "Dolby Vision $dv · fully processed"
            dv != null -> "Dolby Vision $dv · HDR base only"
            gamma == "pq" -> "HDR10"
            gamma == "hlg" -> "HLG"
            else -> "SDR"
        },
        "Audio" to listOfNotNull(engine.get("audio-codec-name")?.uppercase(),
            ch?.let { when (it) { 8 -> "7.1"; 6 -> "5.1"; 2 -> "stereo"; 1 -> "mono"; else -> "$it ch" } },
            // mpv decodes the sound here: Atmos's surround sound is heard, not the part from above
            if (info?.converted != true && hasAtmos(engine, info)) app.sykino.client.NO_ATMOS else null).joinToString(" · ").ifEmpty { "–" },
        "Graphics" to (when (engine.mode) { "native" -> "mpv gpu-next"; "gpu" -> "GPU (copied)"; "cpu" -> "CPU"; else -> engine.mode } +
            " · decoded on " + (if (hw != null) "GPU" else "CPU")),
        "Network" to listOfNotNull(engine.double("cache-speed")?.takeIf { it > 0 }?.let { "%.1f Mb/s".format(java.util.Locale.ROOT, it * 8 / 1_000_000) },
            info?.source?.bitrate?.takeIf { it > 0 }?.let { "file %.1f Mb/s".format(java.util.Locale.ROOT, it / 1_000_000.0) }).joinToString(" · ").ifEmpty { "–" },
        "Smooth" to "${engine.get("frame-drop-count") ?: "0"} dropped · ${engine.double("demuxer-cache-duration")?.let { "%.0f s".format(java.util.Locale.ROOT, it) } ?: "–"} buffered",
    )
    StatsCard(direct = info?.converted != true, rows = rows, modifier = modifier, network = network,
        help = info?.why?.takeIf { info.converted }?.let { mapOf((if (info.soundOnly) "Audio" else "Video") to it) } ?: emptyMap())
}

/** Whether the playing sound track has Dolby Atmos, by Jellyfin's word for it or the file's own. */
private fun hasAtmos(engine: MpvEngine, info: PlayInfo?): Boolean {
    val n = engine.get("track-list/count")?.toIntOrNull() ?: return false
    val audio = (0 until n).filter { engine.get("track-list/$it/type") == "audio" }
    val at = audio.indexOfFirst { engine.get("track-list/$it/selected") == "yes" }
    if (at < 0) return false
    return info?.source?.audio?.getOrNull(at)?.format == "Dolby Atmos" ||
        listOf("codec-profile", "title").any { engine.get("track-list/${audio[at]}/$it")?.contains("atmos", ignoreCase = true) == true }
}

/** A property of the playing video track (e.g. "dolby-vision-profile"), if mpv knows it. */
private fun videoTrack(engine: MpvEngine, prop: String): String? {
    val n = engine.get("track-list/count")?.toIntOrNull() ?: return null
    for (i in 0 until n) if (engine.get("track-list/$i/type") == "video" && engine.get("track-list/$i/selected") == "yes")
        return engine.get("track-list/$i/$prop")?.takeIf { it.isNotBlank() && it != "0" }
    return null
}

/** The player's error for a film that plays without a picture this device can draw. */
private const val NO_PICTURE = "no picture"
/**
 * mpv's reasons that are the film's own: it couldn't be loaded (-13), or isn't a kind mpv knows (-17, -18). An output that
 * won't open has reasons of its own only in newer ones (an older mpv says just "something", -20).
 */
private val BROKEN_FILE = setOf(-13, -17, -18)

/** Whether the file has a picture to show (a video track that isn't a cover image), chosen or not. */
private fun hasPicture(engine: MpvEngine): Boolean {
    val n = engine.get("track-list/count")?.toIntOrNull() ?: return false
    return (0 until n).any { engine.get("track-list/$it/type") == "video" && engine.get("track-list/$it/albumart") != "yes" }
}

/**
 * mpv's options for subtitles with or without the dark box. Styled (ASS) subtitles only get the box when
 * mpv draws them in its own plain style ("force"); without the box they keep their own look ("scale",
 * which still follows the size setting).
 */
private fun subBox(on: Boolean): List<Pair<String, String>> =
    if (on) listOf("sub-border-style" to "background-box", "sub-back-color" to "#B3000000", "sub-ass-override" to "force")
    else listOf("sub-border-style" to "outline-and-shadow", "sub-ass-override" to "scale")

/** Whether libmpv could be loaded (Linux has it from the system; the Windows app carries its own). */
private val mpvThere: Boolean by lazy { runCatching { Mpv.lib; true }.getOrDefault(false) }

/** The way to get libmpv on this Linux, by the package tool it has; null when it can't tell. */
internal fun mpvInstallHint(has: (String) -> Boolean = { tool -> System.getenv("PATH").orEmpty().split(':').any { java.io.File(it, tool).canExecute() } }): String? = when {
    // (Ubuntu 22.04 and its relatives still call it libmpv1)
    has("apt-get") -> "sudo apt install libmpv2 || sudo apt install libmpv1"
    has("dnf") -> "sudo dnf install mpv-libs"
    has("zypper") -> "sudo zypper install libmpv2"
    has("pacman") -> "sudo pacman -S mpv"
    has("apk") -> "sudo apk add mpv-libs"
    else -> null
}

@Composable
private fun NoMpv(onClose: () -> Unit) {
    Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
        Column(Modifier.widthIn(max = 520.dp).padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Sykino needs mpv to play films", fontSize = 20.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold, color = Color.White)
            Text(if (mpvInstallHint() != null) "Install mpv from your software store, then open Sykino again. Or in a terminal:"
                else "Install mpv from your software store, then open Sykino again.", fontSize = 14.sp, color = Color(0xFFB0AEB6), lineHeight = 20.sp)
            mpvInstallHint()?.let {
                Text(it, fontSize = 15.sp, color = Color.White, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                    modifier = Modifier.clip(androidx.compose.foundation.shape.RoundedCornerShape(10.dp)).background(Color.White.copy(alpha = 0.08f)).padding(12.dp))
            }
            JbButton("Back", onClose, primary = true)
        }
    }
}

/**
 * The small window's controls, over the film while the mouse is on it: play/pause in the middle, back to the full
 * window and close at the top, and how far in along the bottom. A double-click or Esc grows it back too.
 */
@Composable
private fun SmallWindowControls(isPlaying: Boolean, position: Long, duration: Long, onPlayPause: () -> Unit, onGrow: () -> Unit, onClose: () -> Unit) {
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.35f))) {
        Row(Modifier.align(Alignment.TopEnd).padding(8.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            app.sykino.client.PlayerButton(JbIcons.fullscreen, "Back to the big window", onGrow, size = 36.dp, iconSize = 18.dp)
            app.sykino.client.PlayerButton(JbIcons.close, "Stop", onClose, size = 36.dp, iconSize = 16.dp)
        }
        app.sykino.client.PlayerButton(if (isPlaying) JbIcons.pause else JbIcons.play, if (isPlaying) "Pause" else "Play", onPlayPause,
            Modifier.align(Alignment.Center), size = 56.dp, iconSize = 26.dp)
        if (duration > 0) Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp)
            .height(3.dp).clip(RoundedCornerShape(50)).background(Color.White.copy(alpha = 0.25f))) {
            Box(Modifier.fillMaxHeight().fillMaxWidth((position.toFloat() / duration).coerceIn(0f, 1f)).background(Jb.accent))
        }
    }
}
