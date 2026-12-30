// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.UIKitInteropInteractionMode
import androidx.compose.ui.viewinterop.UIKitInteropProperties
import androidx.compose.ui.viewinterop.UIKitView
import app.sykino.client.data.Chapter
import app.sykino.client.data.Item
import app.sykino.client.data.Jellyfin
import app.sykino.client.data.PlayInfo
import app.sykino.client.data.Settings
import app.sykino.client.data.TimedLine
import app.sykino.client.data.activeLines
import app.sykino.client.data.meaningful
import app.sykino.client.data.parseSrtTimed
import app.sykino.client.ui.Jb
import app.sykino.client.ui.JbIcons
import app.sykino.client.ui.Text
import app.sykino.sys.nowMs
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.readValue
import kotlinx.cinterop.useContents
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import platform.AVFAudio.AVAudioSession
import platform.AVFAudio.AVAudioSessionCategoryPlayback
import platform.AVFAudio.AVAudioSessionModeMoviePlayback
import platform.AVFAudio.setActive
import platform.AVFoundation.accessLog
import platform.AVFoundation.allowsExternalPlayback
import platform.AVFoundation.appliesMediaSelectionCriteriaAutomatically
import platform.AVFoundation.asset
import platform.AVFoundation.loadedTimeRanges
import platform.AVFoundation.preferredForwardBufferDuration
import platform.AVFoundation.AVMediaSelectionGroup
import platform.AVFoundation.AVLayerVideoGravityResizeAspect
import platform.AVFoundation.AVLayerVideoGravityResizeAspectFill
import platform.AVFoundation.AVMediaCharacteristicAudible
import platform.AVFoundation.AVMediaCharacteristicLegible
import platform.AVFoundation.AVMediaSelectionOption
import platform.AVFoundation.AVPlayer
import platform.AVFoundation.AVPlayerItem
import platform.AVFoundation.AVPlayerItemAccessLogEvent
import platform.AVFoundation.AVPlayerItemDidPlayToEndTimeNotification
import platform.AVFoundation.AVPlayerItemFailedToPlayToEndTimeNotification
import platform.AVFoundation.AVPlayerItemStatusFailed
import platform.AVFoundation.AVPlayerItemStatusReadyToPlay
import platform.AVFoundation.AVPlayerLayer
import platform.AVFoundation.AVPlayerTimeControlStatusPaused
import platform.AVFoundation.AVPlayerTimeControlStatusPlaying
import platform.AVFoundation.AVPlayerTimeControlStatusWaitingToPlayAtSpecifiedRate
import platform.AVFoundation.AVURLAsset
import platform.AVFoundation.CMTimeRangeValue
import platform.AVFoundation.currentItem
import platform.AVFoundation.currentTime
import platform.AVFoundation.duration
import platform.AVFoundation.mediaSelectionGroupForMediaCharacteristic
import platform.AVFoundation.pause
import platform.AVFoundation.play
import platform.AVFoundation.presentationSize
import platform.AVFoundation.rate
import platform.AVFoundation.replaceCurrentItemWithPlayerItem
import platform.AVFoundation.seekToTime
import platform.AVFoundation.selectMediaOption
import platform.AVFoundation.setVolume
import platform.AVFoundation.timeControlStatus
import platform.AVKit.AVPictureInPictureController
import platform.AVKit.AVPictureInPictureControllerDelegateProtocol
import platform.AVKit.AVRoutePickerView
import platform.CoreGraphics.CGRectMake
import platform.CoreMedia.CMTimeGetSeconds
import platform.CoreMedia.CMTimeMake
import platform.CoreMedia.CMTimeMakeWithSeconds
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSOperationQueue
import platform.Foundation.NSURL
import platform.Foundation.NSURLErrorDomain
import platform.Foundation.NSValue
import platform.QuartzCore.CATransaction
import platform.UIKit.UIColor
import platform.UIKit.UIScreen
import platform.UIKit.UIView
import platform.darwin.NSObject

/** Reports that must outlive the player screen (the "stopped" report on leaving). */
private val reportScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

/** The film's picture: a view holding the player's layer, which follows its size. */
@OptIn(ExperimentalForeignApi::class)
private class VideoView(val playerLayer: AVPlayerLayer) : UIView(frame = CGRectMake(0.0, 0.0, 0.0, 0.0)) {
    init {
        layer.addSublayer(playerLayer)
        backgroundColor = UIColor.blackColor
    }

    override fun layoutSubviews() {
        super.layoutSubviews()
        CATransaction.begin()
        CATransaction.setDisableActions(true)
        playerLayer.frame = bounds
        CATransaction.commit()
    }
}

@OptIn(ExperimentalForeignApi::class)
private fun AVPlayer.positionMs(): Long = CMTimeGetSeconds(currentTime()).let { if (it.isNaN()) 0L else (it * 1000).toLong() }

@OptIn(ExperimentalForeignApi::class)
private fun AVPlayerItem.lengthMs(): Long = CMTimeGetSeconds(duration).let { if (it.isNaN() || it.isInfinite()) 0L else (it * 1000).toLong() }

@OptIn(ExperimentalForeignApi::class)
private fun AVPlayer.seekMs(ms: Long) = seekToTime(CMTimeMakeWithSeconds(ms / 1000.0, 600), toleranceBefore = CMTimeMake(0, 1), toleranceAfter = CMTimeMake(0, 1))

/** How much is loaded ahead of [posMs], in ms. */
@OptIn(ExperimentalForeignApi::class)
private fun AVPlayerItem.aheadMs(posMs: Long): Long = loadedTimeRanges.mapNotNull { (it as? NSValue)?.CMTimeRangeValue }.maxOfOrNull { r ->
    r.useContents { ((CMTimeGetSeconds(start.readValue()) + CMTimeGetSeconds(duration.readValue())) * 1000).toLong() }
}?.let { (it - posMs).coerceAtLeast(0) } ?: 0L

/** What the stats card shows that only the player's own log says. */
private class IosStats {
    var dropped by mutableIntStateOf(0)
    var bandwidth by mutableLongStateOf(0L)
    var buffered by mutableLongStateOf(0L)
    var serverHw by mutableStateOf<String?>(null)
    var badNetwork by mutableStateOf(false)
    var reconnecting by mutableStateOf(false)
}

/**
 * The iPhone's player: Apple's own (AVPlayer), with Sykino's controls over it, as on Android. It plays MP4 and MOV
 * files with H.264 or HEVC as they are (HDR and Dolby Vision included); anything else the server repackages or
 * converts. Text subtitles are drawn by Sykino (so their size, place and timing follow the settings, downloaded
 * films too); picture subtitles (Blu-ray, DVD) are burned into the picture by the server. Home while a film plays
 * carries it on in a small window (picture in picture); AirPlay plays it on an Apple TV.
 */
@OptIn(ExperimentalForeignApi::class)
@Composable
fun IosPlayerScreen(api: Jellyfin, settings: Settings, start: Item, fromStart: Boolean, sourceId: String?, onClose: () -> Unit) {
    val platform = LocalPlatform.current
    val scope = rememberCoroutineScope()
    val player = remember { AVPlayer().apply { appliesMediaSelectionCriteriaAutomatically = false; allowsExternalPlayback = true } }
    val playerLayer = remember { AVPlayerLayer.playerLayerWithPlayer(player) }

    var current by remember { mutableStateOf<Item?>(null) }
    var info by remember { mutableStateOf<PlayInfo?>(null) }
    var offline by remember { mutableStateOf(false) }
    val subTools = remember { SubtitleTools(api, scope) }
    var skipTo by remember { mutableStateOf<Long?>(null) }
    var smoother by remember { mutableStateOf(false) }
    var stutterOffered by remember { mutableStateOf(false) }
    // the sound picked can't play here as it is: the server converts it (until the next film)
    var audioConvert by remember { mutableStateOf(false) }
    // picture subtitles on: the server burns them into the picture (until they're turned off)
    var burn by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var networkLost by remember { mutableStateOf(false) }
    var cantDecode by remember { mutableStateOf(false) }
    var reconnecting by remember { mutableStateOf(false) }
    var nextFilm by remember { mutableStateOf<Item?>(null) }
    var nextDismissed by remember { mutableStateOf(false) }
    var ended by remember { mutableStateOf(false) }
    var started by remember { mutableStateOf(false) }
    var isPlaying by remember { mutableStateOf(false) }
    var buffering by remember { mutableStateOf(true) }
    var startAt by remember { mutableLongStateOf(if (fromStart) 0L else start.positionTicks / 10_000) }
    var runtimeMs by remember { mutableLongStateOf(start.runTimeTicks / 10_000) }
    var position by remember { mutableLongStateOf(startAt) }
    var duration by remember { mutableLongStateOf(runtimeMs) }
    // the sound and subtitles on now, as Jellyfin numbers them (subtitles -1 = off)
    var audioNow by remember { mutableStateOf<Int?>(null) }
    var subNow by remember { mutableIntStateOf(-1) }
    var subDelay by remember { mutableLongStateOf(0L) }
    var appliedTracks by remember { mutableStateOf<String?>(null) }
    var controls by remember { mutableStateOf(true) }
    var poke by remember { mutableIntStateOf(0) }
    var menu by remember { mutableStateOf<Int?>(null) }
    var sleepAt by remember { mutableLongStateOf(0L) }
    var castGain by remember { mutableFloatStateOf(1f) }
    var sleepLength by remember { mutableLongStateOf(1L) }
    var sleepAfterEpisode by remember { mutableStateOf(false) }
    var viewMode by remember { mutableStateOf(runCatching { ViewMode.valueOf(settings.viewMode) }.getOrDefault(ViewMode.Fit)) }
    val screenBrightness = remember { UIScreen.mainScreen.brightness.toFloat() }
    var brightness by remember { mutableFloatStateOf(-1f) }
    var chapters by remember { mutableStateOf<List<Chapter>>(emptyList()) }
    var showChapters by remember { mutableStateOf(false) }
    var showEpisodes by remember { mutableStateOf(false) }
    var switching by remember { mutableStateOf(false) }
    var showStats by remember { mutableStateOf(false) }
    val stats = remember { IosStats() }
    var jumpedAt by remember { mutableLongStateOf(nowMs()) }
    var pip by remember { mutableStateOf(false) }
    val playFocus = remember { FocusRequester() }
    val seekFocus = remember { FocusRequester() }

    val lock = remember { PlayerLock() }
    val still = remember { StillWatching() }
    fun wants() = player.rate != 0f
    fun carryOn() { if (still.dimmed) player.play(); still.pressed() }
    fun show() { if (lock.locked) return; if (still.active) { carryOn(); return }; still.pressed(); controls = true; poke++ }
    fun controlsShown() = controls && error == null && !ended

    val room = LocalSyncPlay.current
    val inRoom = room?.room != null
    fun seekTo(ms: Long) { if (inRoom) room!!.requestSeek(ms) else { player.seekMs(ms); jumpedAt = nowMs() } }
    fun togglePause() {
        if (!inRoom) { if (wants()) player.pause() else player.play() }
        else if (wants()) room!!.requestPause() else room!!.requestPlay()
    }

    val skipMs = settings.skipSeconds * 1000L
    fun jump(ms: Long) {
        val d = duration
        seekTo((player.positionMs() + ms).let { if (d > 0) it.coerceIn(0, (d - 1000).coerceAtLeast(0)) else it.coerceAtLeast(0) })
        show()
    }

    fun stopReport() {
        val it = current ?: return
        val inf = info ?: return
        println("player: leaving ${it.title} at ${player.positionMs() / 1000}s (started=$started, downloaded=$offline)")
        if (!started) return
        val pos = player.positionMs()
        started = false
        if (!offline) runCatching {
            ShowTracks.remember(platform.prefs("tracks"), it, inf.source, audioNow?.let { a -> audioOrdinal(inf.source, a) },
                subNow.takeIf { s -> s >= 0 }?.let { s -> subtitleOrdinal(inf.source, s) })
        }
        if (offline) platform.downloads?.let { d ->
            val dur = duration
            d.rememberPosition(it.id, pos, dur > 0 && pos >= dur * 0.92)
            reportScope.launch { d.sync(api) }
        }
        reportScope.launch {
            api.report(Jellyfin.Report.Stop, it, inf, pos, false); api.stopConversion(inf)
            if (it.isEpisode) platform.downloads?.let { d -> runCatching { app.sykino.client.data.DownloadKeeper.run(api, d, settings, platform.unmetered) } }
        }
    }

    fun load(inf: PlayInfo, local: Boolean, atMs: Long) {
        val url = if (local) NSURL.fileURLWithPath(inf.url) else NSURL.URLWithString(
            if (inf.url.contains("api_key=") || inf.url.contains("ApiKey=")) inf.url
            else inf.url + (if ('?' in inf.url) "&" else "?") + "api_key=" + api.session.token) ?: return
        val asset = AVURLAsset.URLAssetWithURL(url, if (local) null else mapOf<Any?, Any?>("AVURLAssetHTTPHeaderFieldsKey" to mapOf("Authorization" to api.authHeader())))
        val item = AVPlayerItem.playerItemWithAsset(asset)
        // rides out Wi-Fi dips like the Android player (up to two minutes ahead)
        item.preferredForwardBufferDuration = 120.0
        player.replaceCurrentItemWithPlayerItem(item)
        if (atMs > 0) player.seekMs(atMs)
        if (room?.room == null) player.play()
    }

    suspend fun play(item: Item, fromStart: Boolean = false, source: String? = null) {
        settings.filmStarts(item, before = current)
        if (current?.id != item.id) { smoother = false; audioConvert = false; burn = false }
        println("player: asked to play ${item.title}")
        jumpedAt = nowMs()
        startAt = if (fromStart) 0L else item.positionTicks / 10_000
        runtimeMs = item.runTimeTicks / 10_000
        position = startAt; duration = runtimeMs
        error = null; networkLost = false; cantDecode = false; reconnecting = false
        ended = false; nextFilm = null; nextDismissed = false; buffering = true; subDelay = 0; appliedTracks = null
        val picked = takeStartTracks(item.id) ?: ShowTracks.start(platform.prefs("tracks"), item, item.sources.firstOrNull())
        // downloaded: the phone's own copy, even online
        platform.downloads?.file(item.id)?.takeIf { !smoother }?.let { local ->
            val at = if (fromStart) 0L else platform.downloads?.position(item.id) ?: (item.positionTicks / 10_000)
            val src = item.sources.firstOrNull()
            val inf = PlayInfo(local, src?.id ?: item.id, "", at / 1000.0, emptyList(), source = src)
            println("player: playing the downloaded copy of ${item.title} from ${at / 1000}s")
            current = item; info = inf; offline = true
            audioNow = picked?.audio ?: originalAudio(src)
            subNow = picked?.subtitle?.takeIf { s -> src?.subtitles?.any { it.index == s && IosCodecs.textSubtitle(it.codec) } == true } ?: -1
            chapters = item.chapters.meaningful()
            load(inf, true, at)
            return
        }
        offline = false
        var p = try { api.playable(item) } catch (_: Exception) { null } ?: run {
            networkLost = !api.reachable(); error = "Nothing to play here."; return
        }
        val first = picked ?: defaultTracks(p.id, p.sources.firstOrNull { it.id == source } ?: p.sources.firstOrNull())
        // picture subtitles picked: burned in by the server
        val firstSource = p.sources.firstOrNull { it.id == source } ?: p.sources.firstOrNull()
        if (first.subtitle?.let { s -> firstSource?.subtitles?.firstOrNull { it.index == s } }?.let { !IosCodecs.textSubtitle(it.codec) } == true) burn = true
        suspend fun ask(p: Item): PlayInfo = api.playbackInfo(p, fromStart, source.takeIf { p.id == item.id },
            canDecode = { codec, _, _, _ -> !smoother && !burn && IosCodecs.canDecode(codec) },
            reencode = smoother,
            canPlayAudio = { !audioConvert && IosCodecs.canPlayAudio(it) },
            pictureRanges = if (settings.picture == Settings.Picture.Auto) IosCodecs.pictureRanges else IosCodecs.pictureRanges.filter { !it.startsWith("DOVI") },
            audioIndex = first.audio, subtitleIndex = first.subtitle?.takeIf { burn },
            clarity = settings.clarity, sdrOnly = settings.picture == Settings.Picture.SdrOnly,
            canOpen = IosCodecs::canOpen, textSubtitlesOnly = true)
        val inf = try { ask(p) } catch (_: Exception) {
            runCatching { api.refound(p) }.getOrNull()?.let { p = it } ?: delay(1500)
            try { ask(p) } catch (_: Exception) {
                networkLost = !api.reachable(); error = "The server couldn't find a playable file."; return
            }
        }
        current = p
        info = inf
        audioNow = first.audio ?: originalAudio(inf.source)
        subNow = first.subtitle ?: -1
        println("player: ${if (inf.converted) "converted (${inf.why})" else "the original file"}")
        scope.launch { api.viewing(p.id) }
        chapters = emptyList()
        scope.launch { chapters = api.item(p.id)?.chapters.orEmpty().meaningful() }
        scope.launch { delay(15_000); api.nextFilm(p).let { n -> if (current?.id == p.id) nextFilm = n } }
        load(inf, false, (inf.startSeconds * 1000).toLong())
    }

    fun endedFilm() { ended = true; controls = false }

    fun pickEpisode(ep: Item) {
        showEpisodes = false
        if (ep.id == current?.id || switching) return
        val startMs = if (ep.played) 0L else ep.positionTicks / 10_000
        switching = true
        if (inRoom) scope.launch { try { room!!.moveOn(ep.id, startMs) } finally { switching = false } }
        else { stopReport(); scope.launch { try { play(ep, fromStart = startMs == 0L) } finally { switching = false } } }
    }

    fun playingSource(): String? = restartSource(info?.mediaSourceId, offline, sourceId, current?.id, start.id)

    fun restartHere(why: String) {
        val cur = current ?: return
        val pos = player.positionMs()
        println("player: starting ${cur.title} again at ${pos / 1000}s: $why")
        stopReport()
        scope.launch { play(cur.copy(positionTicks = pos * 10_000), false, playingSource()) }
    }

    // a sound track: switched in the file where it can be, else the server converts with that one
    fun pickAudio(index: Int) {
        val inf = info ?: return; val cur = current ?: return
        if (index == audioNow) return
        if (!inf.converted) {
            val item = player.currentItem
            val group = item?.asset?.mediaSelectionGroupForMediaCharacteristic(AVMediaCharacteristicAudible)
            val options = group?.options.orEmpty().filterIsInstance<AVMediaSelectionOption>()
            val n = audioOrdinal(inf.source, index)
            val stream = inf.source?.audio?.firstOrNull { it.index == index }
            if (group != null && n != null && options.size == inf.source?.audio?.size && (stream == null || IosCodecs.canPlayAudio(stream.codec))) {
                item.selectMediaOption(options[n], group)
                audioNow = index
                return
            }
            if (offline) return
            audioConvert = true
        }
        startTracks = StartTracks(cur.id, index, subNow)
        restartHere("sound track $index")
    }

    // subtitles: text ones are drawn here at once; picture ones need the server to burn them in
    fun pickSubtitle(index: Int) {
        val inf = info ?: return; val cur = current ?: return
        val stream = inf.source?.subtitles?.firstOrNull { it.index == index }
        val picture = stream != null && !IosCodecs.textSubtitle(stream.codec)
        if (picture) {
            if (offline || inRoom) return
            burn = true
            startTracks = StartTracks(cur.id, audioNow, index)
            restartHere("picture subtitles $index")
            return
        }
        if (burn) {
            burn = false
            startTracks = StartTracks(cur.id, audioNow, index)
            restartHere("subtitles off the picture")
            return
        }
        subNow = index
    }

    fun fixSubtitles(index: Int, translate: Boolean) {
        val cur = current ?: return; val inf = info ?: return
        fun again(sub: Int) {
            if (current?.id != cur.id || inRoom) return
            startTracks = StartTracks(cur.id, audioNow, sub)
            restartHere("subtitles ${if (translate) "translated" else "fixed"}")
        }
        if (translate) subTools.translate(cur.id, inf.mediaSourceId, index) { made -> again(made ?: index) }
        else subTools.fix(cur.id, inf.mediaSourceId, index) { again(index) }
    }

    val healedAt = remember { mutableListOf<Long>() }
    fun heal(why: String): Boolean {
        val now = nowMs()
        if (current == null || !mayHealQuietly(healedAt, now)) return false
        healedAt += now
        restartHere(why)
        return true
    }

    fun setSmoother(on: Boolean) {
        val cur = current ?: return
        val pos = player.positionMs()
        stopReport()
        smoother = on
        scope.launch { play(cur.copy(positionTicks = pos * 10_000), false, playingSource()) }
    }

    fun failed(network: Boolean, what: String) {
        println("player: playback error ($what)")
        if (network && started) reconnecting = true
        else if (started && heal(what)) Unit
        else { networkLost = network; cantDecode = !network; error = what }
    }

    fun finished() {
        stopReport()
        sleepAt = 0
        val done = current
        scope.launch {
            val next = done?.takeIf { it.isEpisode && !sleepAfterEpisode && settings.autoplay }?.let { api.nextInLine(it) }
            when {
                next != null && inRoom -> if (!room!!.moveOn(next.id, 0)) { room.waitingForHost(); delay(30_000); onClose() }
                next != null -> { still.playedOn(); play(next) }
                nextFilm != null && !nextDismissed && !sleepAfterEpisode -> endedFilm()
                else -> onClose()
            }
        }
    }

    // the film's end, and a stream that broke off
    DisposableEffect(player) {
        val center = NSNotificationCenter.defaultCenter
        val end = center.addObserverForName(AVPlayerItemDidPlayToEndTimeNotification, null, NSOperationQueue.mainQueue) { note ->
            if (note?.`object` === player.currentItem) finished()
        }
        val broke = center.addObserverForName(AVPlayerItemFailedToPlayToEndTimeNotification, null, NSOperationQueue.mainQueue) { note ->
            if (note?.`object` === player.currentItem) failed(true, "the stream broke off")
        }
        onDispose {
            center.removeObserver(end); center.removeObserver(broke)
            stopReport()
            player.pause()
            player.replaceCurrentItemWithPlayerItem(null)
        }
    }

    LaunchedEffect(start) { play(start, fromStart, sourceId) }

    var clarityShown by remember { mutableStateOf(settings.clarity) }
    LaunchedEffect(settings.clarity) {
        if (settings.clarity == clarityShown) return@LaunchedEffect
        clarityShown = settings.clarity
        val cur = current ?: return@LaunchedEffect
        if (offline) return@LaunchedEffect
        val pos = player.positionMs()
        stopReport()
        play(cur.copy(positionTicks = pos * 10_000), false, playingSource())
    }

    // a phone casting here is this player's remote (not in a watch party, where the room decides)
    if (room != null && !inRoom) LaunchedEffect(room) {
        room.remote.collect { c ->
            if (c.name in app.sykino.client.data.SyncPlay.TRACKS) {
                val v = c.value ?: return@collect
                if (c.name == "SetAudioStreamIndex") pickAudio(v) else pickSubtitle(v)
                return@collect
            }
            when (c.name) {
                "Pause" -> player.pause()
                "Unpause" -> player.play()
                "PlayPause" -> togglePause()
                "Seek" -> player.seekMs(c.positionMs)
                "SetVolume" -> { castGain = ((c.value ?: 100) / 100f).coerceIn(0f, 1f); return@collect }
                else -> return@collect
            }
            show()
            val it = current; val inf = info
            if (it != null && inf != null) scope.launch {
                api.report(Jellyfin.Report.Progress, it, inf, if (c.name == "Seek") c.positionMs else player.positionMs(), !wants())
            }
        }
    }

    if (room != null && inRoom) DisposableEffect(player) {
        val job = RoomSync(room, object : RoomSync.Control {
            override val positionMs get() = player.positionMs()
            override val isPlaying get() = wants()
            override val isBuffering get() = player.timeControlStatus == AVPlayerTimeControlStatusWaitingToPlayAtSpecifiedRate ||
                player.currentItem?.status != AVPlayerItemStatusReadyToPlay
            override fun play() = player.play()
            override fun pause() = player.pause()
            override fun seekTo(ms: Long) = player.seekMs(ms)
        }).start(scope)
        onDispose { job.cancel() }
    }

    fun retry() {
        val cur = current
        val inf = info
        if (cur == null || inf == null) { scope.launch { play(start, fromStart, sourceId) }; return }
        error = null
        reconnecting = false
        val pos = player.positionMs().takeIf { started } ?: startAt
        scope.launch { play(cur.copy(positionTicks = pos * 10_000), false, playingSource()) }
    }

    LaunchedEffect(reconnecting, networkLost, error) {
        if (!reconnecting && !(networkLost && error != null)) return@LaunchedEffect
        val since = nowMs()
        while (isActive) {
            delay(3000)
            if (api.reachable()) { retry(); break }
            if (reconnecting && nowMs() - since > 30_000) { reconnecting = false; networkLost = true; error = "network"; break }
        }
    }

    // leaving Sykino (Home, the lock button): the film goes on in the small window if it can, else it pauses
    fun pauseForGood() {
        if (!wants()) return
        player.pause()
        val it = current; val inf = info
        val pos = player.positionMs()
        if (it != null && inf != null && started) reportScope.launch { api.report(Jellyfin.Report.Progress, it, inf, pos, true) }
    }
    LaunchedEffect(Unit) {
        while (isActive) {
            snapshotFlow { AppVisibility.visible }.first { !it }
            delay(1500)
            if (!AppVisibility.visible && !pip) pauseForGood()
            snapshotFlow { AppVisibility.visible }.first { it }
        }
    }

    var countdown by remember { mutableIntStateOf(10) }
    LaunchedEffect(ended) {
        if (!ended || !settings.autoplay) return@LaunchedEffect
        for (i in 10 downTo 1) { countdown = i; delay(1000) }
        nextFilm?.let { scope.launch { play(it) } } ?: onClose()
    }
    LaunchedEffect(info) { if (info?.converted == true) { delay(3000); stats.serverHw = api.conversionHardware() } }

    var sleepLeftShown by remember { mutableLongStateOf(Long.MAX_VALUE) }
    var pausedAt by remember { mutableLongStateOf(0L) }

    // the player's state, a few times a second; reports every 10 s
    LaunchedEffect(player) {
        var lastReport = 0L
        var lastDropped = 0
        while (isActive) {
            val item = player.currentItem
            val status = player.timeControlStatus
            isPlaying = status == AVPlayerTimeControlStatusPlaying
            buffering = item == null || item.status != AVPlayerItemStatusReadyToPlay || status == AVPlayerTimeControlStatusWaitingToPlayAtSpecifiedRate
            val now = nowMs()
            if (item != null && item.status == AVPlayerItemStatusFailed && error == null && !reconnecting) {
                val e = item.error
                failed(e?.domain == NSURLErrorDomain, e?.localizedDescription ?: "can't play")
            }
            if (item != null && item.status == AVPlayerItemStatusReadyToPlay) {
                duration = item.lengthMs().takeIf { it > 0 } ?: runtimeMs
                // the tracks picked, once the file is open: subtitles in the file are never shown by the player itself
                val cur = current; val inf = info
                if (cur != null && inf != null && appliedTracks != cur.id) {
                    appliedTracks = cur.id
                    runCatching { item.asset.mediaSelectionGroupForMediaCharacteristic(AVMediaCharacteristicLegible)?.let { item.selectMediaOption(null, it) } }
                    if (!inf.converted) runCatching {
                        val group = item.asset.mediaSelectionGroupForMediaCharacteristic(AVMediaCharacteristicAudible)
                        val n = audioNow?.let { audioOrdinal(inf.source, it) }
                        val options = group?.options.orEmpty().filterIsInstance<AVMediaSelectionOption>()
                        if (group != null && n != null && options.size == inf.source?.audio?.size) item.selectMediaOption(options[n], group)
                    }
                }
                if (!started && (isPlaying || (room?.room != null && status == AVPlayerTimeControlStatusPaused))) {
                    started = true
                    println("player: playing (first picture)")
                    if (cur != null && inf != null) launch { api.report(Jellyfin.Report.Start, cur, inf, player.positionMs(), false) }
                }
            }
            position = if (started) player.positionMs() else startAt
            stats.buffered = item?.aheadMs(position) ?: 0
            (item?.accessLog()?.events?.lastOrNull() as? AVPlayerItemAccessLogEvent)?.let { ev ->
                stats.bandwidth = ev.observedBitrate.toLong().coerceAtLeast(0)
                val d = ev.numberOfDroppedVideoFrames.toInt()
                if (d >= lastDropped) stats.dropped += d - lastDropped
                lastDropped = d
            }
            stats.badNetwork = started && wants() && now - jumpedAt > 5000 &&
                (status == AVPlayerTimeControlStatusWaitingToPlayAtSpecifiedRate || (isPlaying && stats.buffered in 0..1500))
            // a long pause: the same moment again, freshly (the server may have dropped the stream meanwhile)
            if (!wants()) { if (pausedAt == 0L) pausedAt = now }
            else if (pausedAt > 0) {
                val long = now - pausedAt > LONG_PAUSE_MS
                pausedAt = 0
                if (long && started && room?.room == null && !offline) restartHere("played again after a long pause")
            }
            val sleepLeft = when { sleepAt > 0 -> sleepAt - now; sleepAfterEpisode && duration > 0 -> duration - position; else -> Long.MAX_VALUE }
            player.setVolume((sleepVolume(sleepLeft) * castGain).let { it * it })
            sleepLeftShown = if (sleepLeft > 61_000) Long.MAX_VALUE else sleepLeft
            if (sleepAt in 1..now) { sleepAt = 0; player.pause(); onClose() }
            if (started && now - lastReport > 10_000) {
                lastReport = now
                val it = current; val inf = info
                if (it != null && inf != null) launch { api.report(Jellyfin.Report.Progress, it, inf, position, !wants()) }
            }
            delay(250)
        }
    }

    LaunchedEffect(poke, isPlaying, menu, showChapters, showEpisodes) {
        if (controls && isPlaying && menu == null && !showChapters && !showEpisodes) { delay(4000); controls = false }
    }

    LaunchedEffect(brightness) { if (brightness >= 0f) UIScreen.mainScreen.brightness = brightness.toDouble() }
    LaunchedEffect(isPlaying) { IosScreen.keepAwake(isPlaying) }
    LaunchedEffect(viewMode) {
        playerLayer.videoGravity = if (viewMode == ViewMode.Fit) AVLayerVideoGravityResizeAspect else AVLayerVideoGravityResizeAspectFill
    }

    // sideways, without the status bar, the sound set up for films; and the small window on Home
    val pipDelegate = remember {
        object : NSObject(), AVPictureInPictureControllerDelegateProtocol {
            override fun pictureInPictureControllerWillStartPictureInPicture(pictureInPictureController: AVPictureInPictureController) {
                pip = true; controls = false; menu = null; showChapters = false; showEpisodes = false
            }
            override fun pictureInPictureControllerDidStopPictureInPicture(pictureInPictureController: AVPictureInPictureController) { pip = false }
        }
    }
    DisposableEffect(Unit) {
        IosScreen.landscape(true)
        IosScreen.hideBars(true)
        runCatching {
            val session = AVAudioSession.sharedInstance()
            session.setCategory(AVAudioSessionCategoryPlayback, AVAudioSessionModeMoviePlayback, 0u, null)
            session.setActive(true, null)
        }
        val pipController = if (AVPictureInPictureController.isPictureInPictureSupported())
            AVPictureInPictureController(playerLayer = playerLayer).apply {
                canStartPictureInPictureAutomaticallyFromInline = true
                delegate = pipDelegate
            } else null
        onDispose {
            pipController?.delegate = null
            IosScreen.keepAwake(false)
            IosScreen.hideBars(false)
            IosScreen.landscape(false)
            UIScreen.mainScreen.brightness = screenBrightness.toDouble()
            runCatching { AVAudioSession.sharedInstance().setActive(false, null) }
        }
    }

    fun goBack() {
        when {
            still.active -> carryOn()
            lock.locked -> lock.poked++
            menu != null -> menu = null
            showChapters && controlsShown() -> showChapters = false
            showEpisodes && controlsShown() -> showEpisodes = false
            else -> onClose()
        }
    }
    platform.BackHandler(true) { goBack() }

    val sleepAsking = sleepLeftShown in 1..60_000 && !lock.locked
    LaunchedEffect(sleepAsking) { if (sleepAsking) { controls = false; menu = null; showChapters = false; showEpisodes = false } }

    // the text subtitles on now, as timed lines (from the server, or kept with a download)
    val subLines by produceState<List<TimedLine>?>(null, current?.id, subNow, offline, info?.mediaSourceId) {
        value = null
        val cur = current ?: return@produceState
        val inf = info ?: return@produceState
        val idx = subNow.takeIf { it >= 0 } ?: return@produceState
        val stream = inf.source?.subtitles?.firstOrNull { it.index == idx }
        if (stream != null && !IosCodecs.textSubtitle(stream.codec)) return@produceState
        val text = if (offline) (platform.downloads as? IosDownloads)?.subtitle(cur.id, idx)
            else runCatching { api.getText("/Videos/${cur.id}/${inf.mediaSourceId}/Subtitles/$idx/0/Stream.srt") }.getOrNull()
        value = text?.let { parseSrtTimed(it) }.orEmpty()
    }
    var subClock by remember { mutableLongStateOf(0L) }
    if (!subLines.isNullOrEmpty()) LaunchedEffect(Unit) { while (isActive) { subClock = player.positionMs(); delay(50) } }
    val shownLines by remember { derivedStateOf { subLines?.takeIf { it.isNotEmpty() }?.let { activeLines(it, subClock, subDelay) }.orEmpty() } }

    val features = LocalFeatures.current
    val textChoices = remember(info, subNow) {
        info?.source?.subtitles.orEmpty().filter { !offline || IosCodecs.textSubtitle(it.codec) }.mapIndexed { i, s ->
            TrackChoice(listOfNotNull(s.title.ifBlank { s.languageName ?: "Subtitles ${i + 1}" }, if (s.isForced && "forced" !in s.title.lowercase()) "forced" else null)
                .joinToString("  ·  "), s.index == subNow, s.index)
        }
    }
    val audioChoices = remember(info, audioNow) {
        info?.source?.audio.orEmpty().mapIndexed { i, s ->
            TrackChoice(s.title.ifBlank { s.languageName ?: "Track ${i + 1}" }, s.index == audioNow, s.index)
        }
    }

    Box(
        Modifier.fillMaxSize().background(Color.Black).pointerInput(Unit) {
            detectTapGestures(
                onTap = { if (controls) controls = false else show() },
                onDoubleTap = { o -> jump(if (o.x < size.width / 2) -skipMs else skipMs) },
            )
        },
    ) {
        UIKitView(
            factory = { VideoView(playerLayer) },
            modifier = Modifier.fillMaxSize(),
            properties = UIKitInteropProperties(interactionMode = null),
        )

        // text subtitles, drawn here: their size, place, box and timing follow the settings
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val density = LocalDensity.current
            val heightPx = with(density) { maxHeight.toPx() }
            val size = with(density) { (heightPx * 0.0533f * settings.subScale).toSp() }
            val lift = app.sykino.client.data.subRoom(0.06f, settings.subLift)
            SideEffect { SubtitleRoom.now = 0.06f; SubtitleRoom.pictures = burn }
            if (shownLines.isNotEmpty()) Column(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(bottom = maxHeight * lift, start = 48.dp, end = 48.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                val words = shownLines.joinToString("\n") { it.text }
                val box = settings.subBackground
                val base = TextStyle(fontSize = size, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center, color = Color.White)
                Box(if (box) Modifier.clip(RoundedCornerShape(4.dp)).background(Color.Black.copy(alpha = 0.7f)).padding(horizontal = 8.dp, vertical = 2.dp) else Modifier) {
                    if (!box) BasicText(words, style = base.copy(color = Color.Black, drawStyle = Stroke(width = with(density) { 3.dp.toPx() }, join = StrokeJoin.Round)))
                    BasicText(words, style = base)
                }
            }
        }
        DisposableEffect(Unit) { onDispose { SubtitleRoom.now = null; SubtitleRoom.pictures = false } }

        // the small window shows the film only
        if (!pip) Box(Modifier.fillMaxSize()) {
            SleepCountdown(sleepLeftShown, onKeep = { sleepAt = 0; sleepAfterEpisode = false; sleepLeftShown = Long.MAX_VALUE; show() })

            if (room != null) ChatOverlay(room, settings, controls, Modifier.windowInsetsPadding(WindowInsets.safeDrawing))
            if (room != null) RoomNotices(room, Modifier.align(Alignment.TopEnd).windowInsetsPadding(WindowInsets.safeDrawing).padding(top = if (controls) 72.dp else 16.dp))
            SideEffect { stats.reconnecting = reconnecting }
            if (showStats) IosStatsOverlay(player, info, audioNow, stats, Modifier.align(Alignment.TopEnd)
                .windowInsetsPadding(WindowInsets.safeDrawing).padding(end = 16.dp, top = 76.dp))

            val playing = current ?: start
            val extras = rememberPlayerExtras(api, playing, info?.mediaSourceId)
            if (error == null && !ended && features.skipIntro) SkipButton(extras.segments, { position }, onSkip = { seekTo(it); show() },
                onShown = { skipTo = it },
                modifier = Modifier.align(Alignment.BottomEnd).windowInsetsPadding(WindowInsets.safeDrawing)
                    .padding(end = 24.dp, bottom = if (controls) 150.dp else 36.dp))
            AutoplayNote(api, playing, extras.segments, { position }, duration,
                on = settings.autoplay && error == null && !ended && !sleepAfterEpisode,
                onPlay = if (inRoom) null else ({ n -> stopReport(); scope.launch { still.playedOn(); play(n) } }),
                modifier = Modifier.align(Alignment.CenterEnd).windowInsetsPadding(WindowInsets.safeDrawing).padding(end = 24.dp))

            AnimatedVisibility(controls && error == null && !ended, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.fillMaxSize()) {
                Box(Modifier.fillMaxSize()) {
                    Controls(
                        item = playing,
                        isPlaying = isPlaying || (wants() && buffering),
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
                        chapterImage = { i, c -> if (features.chapterPictures) api.chapterImage(playing.id, i, c, 320) else null },
                        showChapters = showChapters,
                        onChapters = { showChapters = it; poke++ },
                        at = settings.controlsAt,
                        loading = (!started || reconnecting) && error == null,
                        showStats = showStats,
                        onStats = { showStats = !showStats; poke++ },
                        sleepLabel = when {
                            sleepAfterEpisode -> if (playing.isEpisode) "End of episode" else "End of film"
                            sleepAt > 0 -> "${((sleepAt - nowMs()) / 60_000 + 1).coerceAtLeast(1)} min"
                            else -> null
                        },
                        onPoke = { poke++ },
                        onFindLine = if (features.findLine && subNow >= 0) ({ menu = FIND_MENU }) else null,
                        onLock = { menu = null; showChapters = false; showEpisodes = false; controls = false; lock.lock() },
                        onEpisodes = playing.takeIf { it.isEpisode && it.seriesId != null && (!inRoom || room!!.hosting) }
                            ?.let { { open: Boolean -> showEpisodes = open; poke++ } },
                        showEpisodes = showEpisodes,
                        episodes = { m -> EpisodeRow(api, playing, platform.downloads?.all().orEmpty().filter { it.done }.map { it.item }, m, ::pickEpisode) },
                        party = room?.takeIf { it.room != null }?.let { sp -> { ChatButton(sp, settings) { poke++ }; PartyButton(sp) { poke++ } } },
                        onCast = if (room?.room == null) ({
                            app.sykino.client.ui.CastUi.request = app.sykino.client.ui.CastRequest(playing, position, playingSource(), fromPlayer = true)
                        }) else null,
                    )
                    // AirPlay: the iPhone's own list of Apple TVs and AirPlay speakers
                    UIKitView(
                        factory = { AVRoutePickerView(CGRectMake(0.0, 0.0, 44.0, 44.0)).apply {
                            prioritizesVideoDevices = true
                            tintColor = UIColor.whiteColor
                            activeTintColor = UIColor(red = 0.91, green = 0.76, blue = 0.49, alpha = 1.0)
                        } },
                        modifier = Modifier.align(Alignment.TopStart).windowInsetsPadding(WindowInsets.safeDrawing).padding(start = 16.dp, top = 72.dp).size(44.dp),
                        properties = UIKitInteropProperties(interactionMode = UIKitInteropInteractionMode.NonCooperative),
                    )
                }
            }

            BufferingIndicator((buffering || !started || reconnecting) && error == null && !ended, Modifier.fillMaxSize(),
                starting = !started, slow = stats.badNetwork, offline = reconnecting)

            // frames dropping every second for 5 s, with plenty loaded ahead: offer the server's conversion
            LaunchedEffect(current?.id, smoother) {
                var last = stats.dropped
                val window = ArrayDeque<Int>()
                while (!smoother && !stutterOffered) {
                    delay(1000)
                    val now = stats.dropped
                    window.addLast(if (isPlaying && !buffering) (now - last).coerceAtLeast(0) else 0); last = now
                    if (window.size > 5) window.removeFirst()
                    if (keepsStuttering(window.toList()) && stats.buffered >= 10_000 && features.smoother && !offline) stutterOffered = true
                }
            }
            var stutterDismissed by remember(current?.id) { mutableStateOf(false) }
            AnimatedVisibility(stutterOffered && !stutterDismissed && !smoother && error == null && !ended, enter = fadeIn(), exit = fadeOut(),
                modifier = Modifier.align(Alignment.BottomEnd).windowInsetsPadding(WindowInsets.safeDrawing)
                    .padding(end = 20.dp, bottom = if (controls) 110.dp else 20.dp)) {
                Row(
                    Modifier.widthIn(max = 420.dp).clip(RoundedCornerShape(18.dp)).background(playerGlass)
                        .border(1.dp, playerEdge, RoundedCornerShape(18.dp)).padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text("Stuttering? The server can convert this film so it plays smoothly.", fontSize = 13.sp, color = Jb.text,
                        modifier = Modifier.weight(1f, fill = false))
                    PlayerButton(JbIcons.close, "Not now", { stutterDismissed = true }, label = "Not now", size = 40.dp, iconSize = 14.dp)
                    PlayerWhiteButton("Convert", { stutterDismissed = true; setSmoother(true) })
                }
            }

            val runsDry = rememberRunsDry(current?.id to settings.clarity, stalled = buffering && !isPlaying && wants(), started = started) { jumpedAt }
            val lowerTo = SlowHint.lower(settings.clarity, info?.source?.height ?: 0)
            AnimatedVisibility(runsDry && lowerTo != null && !SlowHint.dismissed && !offline && !inRoom && error == null && !ended &&
                    !(stutterOffered && !stutterDismissed), enter = fadeIn(), exit = fadeOut(),
                modifier = Modifier.align(Alignment.BottomEnd).windowInsetsPadding(WindowInsets.safeDrawing)
                    .padding(end = 20.dp, bottom = if (controls) 110.dp else 20.dp)) {
                SlowConnectionHint(lowerTo ?: settings.clarity, { lowerTo?.let { settings.clarity = it } })
            }

            val next = nextFilm
            val inCredits by remember { derivedStateOf {
                val creditsAt = chapters.firstOrNull { c -> c.name.contains("credit", true) }?.startMs ?: (duration - 90_000)
                duration > 0 && position >= creditsAt
            } }
            AnimatedVisibility(next != null && !nextDismissed && error == null && (ended || inCredits),
                enter = fadeIn(tween(500)), exit = fadeOut(tween(300)),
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

            app.sykino.client.ui.Leaving(menu) { shown ->
                when (shown) {
                    FIND_MENU -> FindLineDialog(api, playing, info?.mediaSourceId, onPick = { seekTo(it); menu = null; show() }, onDismiss = { menu = null })
                    VIEW_MENU -> OptionMenu("View", ViewMode.entries.map { it.label + when (it) {
                        ViewMode.Fit -> "  (whole picture)"; ViewMode.Fill -> "  (fill the screen, crops edges)" } },
                        selected = viewMode.ordinal, onPick = { viewMode = ViewMode.entries[it]; settings.viewMode = viewMode.name; menu = null; show() },
                        onDismiss = { menu = null }, anchor = MenuAnchors[VIEW_MENU])
                    SETTINGS_MENU -> PlayerSettingsPanel(settings, volumeBoost = false, surround = false, onDismiss = { menu = null; show() },
                        anchor = MenuAnchors[SETTINGS_MENU], filmPace = false, hdrModes = true,
                        clarityNote = if (offline) "This film plays the copy on this device, at its own size" else null,
                        subDelayMs = subDelay,
                        onSubDelay = if (subNow >= 0) ({ subDelay = it }) else null,
                        subDelayNote = if (subDelay != 0L && burn) "These subtitles are pictures, so their timing can't be changed here" else null,
                        subTools = subTools.takeIf { !offline && info?.converted == false },
                        subLanguage = subNow.takeIf { it >= 0 }?.let { idx -> info?.source?.subtitles?.firstOrNull { it.index == idx }?.language }
                            ?.let(app.sykino.client.data.SubtitleHelp::twoLetter),
                        onFixTiming = subNow.takeIf { it >= 0 && !offline }?.let { idx -> { fixSubtitles(idx, translate = false) } },
                        onTranslate = subNow.takeIf { it >= 0 && !offline }?.let { idx -> { fixSubtitles(idx, translate = true) } })
                    BRIGHT_MENU -> BrightnessPanel(if (brightness < 0f) UIScreen.mainScreen.brightness.toFloat() else brightness, { brightness = it; poke++ }, { menu = null })
                    SLEEP_MENU -> SleepMenu(
                        isEpisode = playing.isEpisode,
                        leftMs = if (duration > 0) duration - position else Long.MAX_VALUE,
                        minutesLeft = if (sleepAt > 0) ((sleepAt - nowMs()) / 60_000 + 1).toInt().coerceAtLeast(1) else 0,
                        endOfFilm = sleepAfterEpisode,
                        left = if (sleepAt > 0) (sleepAt - nowMs()) / sleepLength.toFloat() else 1f,
                        onPick = { m ->
                            sleepAfterEpisode = m == -1
                            sleepAt = if (m > 0) nowMs() + m * 60_000L else 0
                            if (m > 0) sleepLength = m * 60_000L
                            menu = null
                            show()
                        },
                        onDismiss = { menu = null },
                        anchor = MenuAnchors[SLEEP_MENU],
                    )
                    else -> {
                        val audio = shown == AUDIO_MENU
                        TrackMenu(
                            title = if (audio) "Audio" else "Subtitles",
                            options = if (audio) audioChoices else textChoices,
                            allowOff = !audio,
                            offSelected = !audio && subNow < 0,
                            onPick = { choice ->
                                val idx = choice?.ref as? Int
                                if (audio) idx?.let(::pickAudio) else pickSubtitle(idx ?: -1)
                                menu = null
                                show()
                            },
                            onDismiss = { menu = null },
                            anchor = MenuAnchors[shown],
                            timingMs = subDelay,
                            onTiming = if (!audio && subNow >= 0 && !burn) ({ subDelay = it }) else null,
                        )
                    }
                }
            }
            StillWatchingCard(still, onPause = { player.pause() }, onCarryOn = ::carryOn)
            LockLayer(lock)
        }
    }
}

@OptIn(ExperimentalForeignApi::class)
@Composable
private fun IosStatsOverlay(player: AVPlayer, info: PlayInfo?, audioNow: Int?, stats: IosStats, modifier: Modifier) {
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { while (true) { delay(1000); tick++ } }
    @Suppress("UNUSED_EXPRESSION") tick
    val src = info?.source
    val (w, h) = player.currentItem?.presentationSize?.useContents { width.toInt() to height.toInt() } ?: (0 to 0)
    fun mbps(bits: Long) = if (bits > 0) "${app.sykino.sys.decimals(bits / 1_000_000.0, 1)} Mb/s" else "–"
    val rows = buildList {
        add("Video" to listOfNotNull(resolutionLabel(w.takeIf { it > 0 } ?: src?.width ?: 0, h.takeIf { it > 0 } ?: src?.height ?: 0),
            src?.video?.uppercase(), src?.fps?.takeIf { it > 0 }?.let { "${app.sykino.sys.decimals(it, 3).removeSuffix(".000")} fps" }).joinToString(" · "))
        add("Range" to (src?.range?.let { if (it.startsWith("DOVI")) "Dolby Vision" else it } ?: "SDR"))
        src?.audio?.firstOrNull { it.index == audioNow }?.let { a ->
            add("Audio" to listOfNotNull(a.codec.uppercase(), a.channelLabel, if (!info.converted && a.format == "Dolby Atmos") "Atmos" else null, if (info.soundOnly) "converted" else null).joinToString(" · "))
        }
        add("Network" to listOfNotNull(mbps(stats.bandwidth), src?.bitrate?.takeIf { it > 0 }?.let { "file ${mbps(it)}" }).joinToString(" · "))
        add("Smooth" to "${stats.dropped} dropped · ${stats.buffered / 1000} s buffered")
    }
    val why = info?.why?.takeIf { info.converted }
    val help = when { why == null -> emptyMap(); info.soundOnly -> mapOf("Audio" to why); else -> mapOf("Video" to why) }
    val bitrate = src?.bitrate ?: 0L
    val network = when {
        stats.reconnecting || stats.badNetwork -> NetworkHealth.Bad
        (bitrate > 0 && stats.bandwidth in 1 until bitrate * 3 / 2) || stats.buffered in 0 until 5_000 -> NetworkHealth.Weak
        else -> NetworkHealth.Good
    }
    StatsCard(direct = info?.converted != true, rows = rows, modifier = modifier, help = help, network = network)
}
