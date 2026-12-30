// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.ui

import app.sykino.sys.nowMs
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import app.sykino.client.ui.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import app.sykino.client.LocalPlatform
import app.sykino.client.PlayerButton
import app.sykino.client.SeekBar
import app.sykino.client.cast.CastFinder
import app.sykino.client.cast.CastSession
import app.sykino.client.cast.CastTarget
import app.sykino.client.cast.Casting
import app.sykino.client.cast.Way
import app.sykino.client.data.Item
import app.sykino.client.data.Jellyfin
import app.sykino.client.data.formatClock
import app.sykino.client.swallowsTaps
import app.sykino.client.tapToClose
import coil3.compose.AsyncImage
import kotlinx.coroutines.delay

/** Someone pressed Cast: the film and where in it, with the tracks picked. The app shows the TV picker for it. */
data class CastRequest(val item: Item, val startMs: Long, val sourceId: String? = null, val audio: Int? = null, val subtitle: Int? = null,
                       /** From the player: it closes once the film plays on the TV. */
                       val fromPlayer: Boolean = false)

object CastUi {
    var request by mutableStateOf<CastRequest?>(null)
    /** The PC's player shows the picker itself: its film is a window of its own, over everything the app draws. */
    var shownByPlayer by mutableStateOf(false)
    /** A TV was picked: the app goes to its remote (set by the app, for a picker shown by the player). */
    var onCast: (CastSession) -> Unit = {}
    /** TVs found the last time, shown straight away the next time while it looks again. */
    internal var lastFound by mutableStateOf<List<CastTarget>>(emptyList())
}

/** The Cast button's picker: every TV and app on the network the film can play on. */
@Composable
fun CastPicker(api: Jellyfin, request: CastRequest, onCast: (CastSession) -> Unit, onDismiss: () -> Unit) {
    BackHandler(onBack = onDismiss)
    val platform = LocalPlatform.current
    val appear by rememberAppear()
    var found by remember { mutableStateOf(CastUi.lastFound) }
    var searching by remember { mutableStateOf(true) }
    var round by remember { mutableIntStateOf(0) }
    LaunchedEffect(round) {
        searching = true
        // looks a few times: TVs waking up or slow to answer turn up on a later look
        repeat(3) { i ->
            val now = CastFinder.find(api, platform::multicastLock, timeoutMs = if (i == 0) 2200 else 3000)
            val keep = found.filter { old -> now.none { it.key == old.key } && i > 0 }
            found = (now + keep).sortedWith(compareBy({ !it.tv }, { it.name.lowercase() }))
            CastUi.lastFound = found
            if (i < 2) delay(1500)
        }
        searching = false
    }
    val first = rememberStartFocus()
    var chosen by remember { mutableStateOf(request.item) }
    var chooseEp by remember { mutableStateOf(false) }
    var fromStart by remember { mutableStateOf(false) }
    // the episode's saved spot as the server has it (the request's own for the film it came with)
    val resumeMs = if (chosen.id == request.item.id) request.startMs
        else if (chosen.resumable) chosen.positionTicks / 10_000 else 0L
    Box(
        Modifier.fillMaxSize().graphicsLayer { alpha = appear }.background(Color.Black.copy(alpha = 0.6f)).tapToClose(onDismiss),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier.padding(24.dp).widthIn(min = 280.dp, max = 420.dp).fillMaxWidth().heightIn(max = 560.dp)
                .graphicsLayer { scaleX = 0.95f + 0.05f * appear; scaleY = scaleX }
                .clip(RoundedCornerShape(22.dp))
                .background(Brush.verticalGradient(listOf(Color(0xFF1C1C21), Color(0xFF121215))))
                .border(1.dp, Jb.cardBorder, RoundedCornerShape(22.dp))
                .swallowsTaps().verticalScroll(rememberScrollState()).padding(vertical = 14.dp),
        ) {
            Row(Modifier.padding(horizontal = 20.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Image(JbIcons.cast, null, Modifier.size(22.dp), colorFilter = ColorFilter.tint(Jb.accent))
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text("Play on a TV", fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                    Text(chosen.title, fontSize = 13.sp, color = Jb.textDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (searching) Spinner(20.dp)
            }
            // what plays: the episode (another can be picked) and from where (the saved spot or the start)
            CastWhat(api, chosen, chooseEp, resumeMs, fromStart,
                onToggleEpisodes = { chooseEp = !chooseEp },
                onEpisode = { chosen = it; chooseEp = false; fromStart = false },
                onFromStart = { fromStart = it })
            Spacer(Modifier.height(6.dp))
            // the TV already playing comes first
            val playing = Casting.session?.takeIf { it.active }?.target?.key
            found.sortedBy { it.key != playing }.forEachIndexed { i, t ->
                TargetRow(t, if (i == 0) Modifier.startFocus(first) else Modifier, playingNow = t.key == playing) {
                    val same = chosen.id == request.item.id
                    onCast(Casting.start(api, t, chosen, if (fromStart) 0L else resumeMs,
                        if (same) request.sourceId else null, if (same) request.audio else null, if (same) request.subtitle else null))
                }
            }
            if (found.isEmpty() && !searching) {
                Text("No TVs found", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 8.dp))
                Text("Turn the TV on and make sure it's on the same Wi-Fi as this ${if (platform.isPc) "computer" else "phone"}. " +
                    "Chromecast, Google TV, Android TV and most smart TVs (DLNA) work; so does Sykino open on a TV.",
                    fontSize = 13.sp, color = Jb.textDim, lineHeight = 19.sp, modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp))
            } else if (found.isEmpty()) {
                Text("Looking for TVs…", fontSize = 14.sp, color = Jb.textDim, modifier = Modifier.padding(horizontal = 20.dp, vertical = 14.dp))
            }
            if (!searching) Box(Modifier.padding(start = 14.dp, top = 6.dp)) {
                JbButton("Look again", { round++ }, icon = JbIcons.refresh, light = true)
            }
        }
    }
}

/**
 * The picker's "what plays" part: a series' episode, with every episode of the show to pick from, and Resume at the
 * saved spot or From the start, so a cast never silently starts somewhere the person didn't mean.
 */
@Composable
private fun CastWhat(api: Jellyfin, item: Item, open: Boolean, resumeMs: Long, fromStart: Boolean,
                     onToggleEpisodes: () -> Unit, onEpisode: (Item) -> Unit, onFromStart: (Boolean) -> Unit) {
    Column(Modifier.padding(horizontal = 14.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (item.isEpisode && item.seriesId != null) {
            val label = buildString {
                item.parentIndexNumber?.let { append("S$it") }
                item.indexNumber?.let { append(if (isEmpty()) "E$it" else ":E$it") }
                if (isNotEmpty()) append(" · ")
                append(item.name)
            }
            ChoiceRow(label, if (open) "Close" else "Other episode", onToggleEpisodes)
            if (open) EpisodeChooser(api, item, onEpisode)
        }
        if (resumeMs > 60_000) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ChoicePill("Resume at ${formatClock(resumeMs)}", !fromStart, Modifier.weight(1f)) { onFromStart(false) }
            ChoicePill("From the start", fromStart, Modifier.weight(1f)) { onFromStart(true) }
        }
    }
}

@Composable
private fun ChoiceRow(label: String, action: String, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val lit = source.collectIsHighlightedAsState().value || source.collectIsHoveredAsState().value
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Color.White.copy(alpha = if (lit) 0.12f else 0.06f))
        .hoverable(source).clickable(interactionSource = source, indication = null, onClick = onClick)
        .padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(8.dp))
        Text(action, fontSize = 12.5.sp, color = Jb.accent, maxLines = 1)
    }
}

@Composable
private fun ChoicePill(label: String, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val lit = source.collectIsHighlightedAsState().value || source.collectIsHoveredAsState().value
    Box(modifier.clip(RoundedCornerShape(50)).background(when { on -> Jb.accent.copy(alpha = 0.22f); lit -> Color.White.copy(alpha = 0.12f); else -> Color.White.copy(alpha = 0.06f) })
        .border(1.dp, if (on) Jb.accent else Color.Transparent, RoundedCornerShape(50))
        .hoverable(source).clickable(interactionSource = source, indication = null, onClick = onClick)
        .padding(horizontal = 10.dp, vertical = 9.dp), contentAlignment = Alignment.Center) {
        Text(label, fontSize = 13.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
            color = if (on) Jb.text else Jb.textDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Every season of the show and its episodes, the one picked marked; watched ones dimmer, started ones with their spot. */
@Composable
private fun EpisodeChooser(api: Jellyfin, current: Item, onPick: (Item) -> Unit) {
    val seriesId = current.seriesId ?: return
    var seasons by remember(seriesId) { mutableStateOf<List<Item>?>(null) }
    var season by remember(seriesId) { mutableStateOf(current.seasonId) }
    var eps by remember { mutableStateOf<List<Item>?>(null) }
    LaunchedEffect(seriesId) { seasons = runCatching { api.seasons(seriesId) }.getOrNull().orEmpty().also { l ->
        if (season == null || l.none { it.id == season }) season = l.firstOrNull { it.indexNumber == current.parentIndexNumber }?.id ?: l.firstOrNull()?.id } }
    LaunchedEffect(season) { eps = null; season?.let { id -> eps = runCatching { api.episodes(seriesId, id) }.getOrNull().orEmpty() } }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Color.White.copy(alpha = 0.04f)).padding(vertical = 6.dp)) {
        val list = seasons
        if (list == null) Box(Modifier.fillMaxWidth().padding(12.dp), contentAlignment = Alignment.Center) { Spinner(20.dp) }
        else {
            if (list.size > 1) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                list.forEach { s -> ChoicePill(s.indexNumber?.let { "Season $it" } ?: s.name, s.id == season, Modifier) { season = s.id } }
            }
            val e = eps
            if (e == null) Box(Modifier.fillMaxWidth().padding(12.dp), contentAlignment = Alignment.Center) { Spinner(20.dp) }
            else e.forEach { ep ->
                val source = remember { MutableInteractionSource() }
                val lit = source.collectIsHighlightedAsState().value || source.collectIsHoveredAsState().value
                val picked = ep.id == current.id
                Row(Modifier.fillMaxWidth().background(when { picked -> Jb.accent.copy(alpha = 0.16f); lit -> Color.White.copy(alpha = 0.08f); else -> Color.Transparent })
                    .hoverable(source).clickable(interactionSource = source, indication = null) { onPick(ep) }
                    .padding(horizontal = 12.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(ep.indexNumber?.toString() ?: "·", fontSize = 13.sp, color = Jb.textFaint, modifier = Modifier.width(28.dp))
                    Column(Modifier.weight(1f)) {
                        Text(ep.name, fontSize = 14.sp, fontWeight = if (picked) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (ep.played && !picked) Jb.textDim else Jb.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val state = when {
                            ep.resumable -> "Stopped at ${formatClock(ep.positionTicks / 10_000)}"
                            ep.played -> "Watched"
                            else -> null
                        }
                        state?.let { Text(it, fontSize = 11.5.sp, color = if (ep.resumable) Jb.accent else Jb.textFaint) }
                    }
                }
            }
        }
    }
}

@Composable
private fun TargetRow(t: CastTarget, modifier: Modifier, playingNow: Boolean = false, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsHighlightedAsState()
    val hovered by source.collectIsHoveredAsState()
    val lit = focused || hovered
    Row(
        modifier.fillMaxWidth().background(if (lit) Jb.focus.copy(alpha = 0.12f) else Color.Transparent)
            .hoverable(source).clickable(interactionSource = source, indication = null, onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(40.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.07f)), contentAlignment = Alignment.Center) {
            Image(if (t.tv) JbIcons.tv else JbIcons.devices, null, Modifier.size(22.dp), colorFilter = ColorFilter.tint(Jb.text))
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(t.name, fontSize = 16.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            // how: the app if it's open there, then the TV's own ways (tried in that order)
            val app = t.ways.firstOrNull { it is Way.App } as? Way.App
            val how = buildList {
                if (app != null) add(if (app.sykino) "Sykino is open" else "${app.client} is open")
                addAll(t.ways.filter { it !is Way.App }.map { it.label })
            }.distinct().joinToString(" · ")
            Text(if (playingNow) "Playing now · $how" else how, fontSize = 12.5.sp,
                color = if (playingNow || app?.sykino == true) Jb.accent else Jb.textDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Image(JbIcons.chevron, null, Modifier.size(18.dp), colorFilter = ColorFilter.tint(Jb.textFaint))
    }
}

/**
 * The phone as the TV's remote: the film's poster, where it is, play / pause, skips, the volume, sound and
 * subtitles, and Stop. The film plays on the TV whatever the phone does: locked, another app, or this closed.
 */
@Composable
fun CastRemote(api: Jellyfin, s: CastSession, skipMs: Long, onBack: () -> Unit, onPlayHere: (Item, Long) -> Unit) {
    BackHandler(onBack = onBack)
    // the clock moves on by itself between the TV's reports
    var tick by remember { mutableLongStateOf(0L) }
    LaunchedEffect(s) { while (true) { app.sykino.client.AppVisibility.awaitVisible(); delay(250); tick++ } }
    val r = s.remote
    @Suppress("UNUSED_EXPRESSION") tick
    val pos = s.positionNow()
    var menu by remember { mutableStateOf<String?>(null) }
    val item = s.item
    Box(Modifier.fillMaxSize().background(Jb.bg)) {
        api.backdrop(item, 1280)?.let { AsyncImage(it, null, Modifier.fillMaxSize().graphicsLayer { alpha = 0.28f }, contentScale = ContentScale.Crop) }
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Jb.bg.copy(alpha = 0.55f), Jb.bg.copy(alpha = 0.85f), Jb.bg))))
        BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding()) {
            val wide = maxWidth > maxHeight && maxWidth > 640.dp
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    PlayerButton(JbIcons.back, "Back", onBack)
                    Spacer(Modifier.width(6.dp))
                    Image(JbIcons.cast, null, Modifier.size(18.dp), colorFilter = ColorFilter.tint(Jb.accent))
                    Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Playing on", fontSize = 12.sp, color = Jb.textDim)
                        Text(s.target.name, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    s.way?.let { Text(it.label, fontSize = 12.sp, color = Jb.textFaint) }
                }
                Spacer(Modifier.height(if (wide) 8.dp else 24.dp))
                val posterW = if (wide) 150.dp else 220.dp
                Box(Modifier.width(posterW).aspectRatio(2f / 3f).shadow(24.dp, RoundedCornerShape(14.dp)).clip(RoundedCornerShape(14.dp))
                    .background(Jb.surfaceHi)) {
                    api.poster(item, 500)?.let { AsyncImage(it, item.title, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
                }
                Spacer(Modifier.height(18.dp))
                Text(item.title, fontSize = 22.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (item.isEpisode) Text(item.subtitle, fontSize = 14.sp, color = Jb.textDim, textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val status = when (s.phase) {
                    CastSession.Phase.Connecting -> s.note ?: "Connecting to ${s.target.name}…"
                    CastSession.Phase.Pairing -> s.note
                    CastSession.Phase.Starting -> s.note ?: "Starting on the TV…"
                    CastSession.Phase.Playing -> s.note ?: if (r.buffering) "Loading…" else null
                    else -> s.note
                }
                // a long one (why it couldn't play) takes the lines it needs, above the buttons
                Box(Modifier.heightIn(min = 26.dp).padding(top = 6.dp)) {
                    if (status != null) Row(verticalAlignment = Alignment.CenterVertically) {
                        if (s.active) { Spinner(14.dp); Spacer(Modifier.width(8.dp)) }
                        Text(status, fontSize = 13.sp, color = if (s.phase == CastSession.Phase.Failed) Jb.danger else Jb.textDim,
                            textAlign = TextAlign.Center, lineHeight = 18.sp)
                    }
                }
                Spacer(Modifier.height(8.dp))
                if (s.phase == CastSession.Phase.Pairing) {
                    PairWithTv(s)
                    Spacer(Modifier.height(18.dp))
                    JbButton("Stop casting", { s.end(stopTv = true); onBack() }, icon = JbIcons.stop, light = true)
                } else if (s.active) {
                    // dimmed until the TV plays it (pressed then, they did nothing good)
                    val dim = Modifier.alpha(if (s.ready) 1f else 0.4f)
                    Box(Modifier.widthIn(max = 560.dp).fillMaxWidth().then(dim)) {
                        SeekBar(pos, r.durationMs, item.chapters, skipMs, onSeekTo = s::seekTo, onSeekBy = s::seekBy, onPoke = {})
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(dim, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(30.dp)) {
                        val secs = (skipMs / 1000).toString()
                        PlayerButton(JbIcons.replay, "Back $secs seconds", { s.seekBy(-skipMs) }, size = 58.dp, iconSize = 29.dp, badge = secs, classic = true)
                        PlayerButton(if (r.playing) JbIcons.pause else JbIcons.play, if (r.playing) "Pause" else "Play", s::playPause,
                            size = 74.dp, iconSize = 31.dp, solid = true)
                        PlayerButton(JbIcons.forward, "Forward $secs seconds", { s.seekBy(skipMs) }, size = 58.dp, iconSize = 29.dp, badge = secs, classic = true)
                    }
                    Spacer(Modifier.height(22.dp))
                    // the film's own volume: full is as loud as the TV is set (the TV remote for more)
                    if (s.hasVolume) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            val v = r.volume ?: 1f
                            PlayerButton(JbIcons.minus, "Quieter", { s.setVolume(v - 0.05f) })
                            VolumeBar(v, onChange = s::setVolume, modifier = Modifier.width(150.dp))
                            PlayerButton(JbIcons.plus, "Louder", { s.setVolume(v + 0.05f) })
                        }
                        Spacer(Modifier.height(22.dp))
                    }
                    // chapters, the subtitles' look and Hush, and what the TV is getting
                    Row(Modifier.padding(bottom = 18.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        if (item.chapters.isNotEmpty()) PlayerButton(JbIcons.chapters, "Chapters", { menu = "chapters" })
                        if (s.hasLook) PlayerButton(JbIcons.gear, "Subtitles and sound", { menu = "look" })
                        PlayerButton(JbIcons.info, "Playback statistics", { menu = "stats" })
                    }
                    // sound on the left of Stop, subtitles on the right; the slots keep Stop in the middle when one is missing
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        val src = s.source
                        Box(Modifier.size(44.dp)) {
                            if ((src?.audio?.size ?: 0) > 1) PlayerButton(JbIcons.audio, "Audio", { menu = "audio" })
                        }
                        JbButton("Stop casting", { s.end(stopTv = true); onBack() }, icon = JbIcons.stop, light = true)
                        Box(Modifier.size(44.dp)) {
                            if ((src?.subtitles?.size ?: 0) > 0) PlayerButton(JbIcons.subtitles, "Subtitles", { menu = "subs" }, on = s.subtitleIndex != null)
                        }
                    }
                    Text("The film keeps playing on the TV when this ${if (LocalPlatform.current.isPc) "window closes" else "phone locks"}.",
                        fontSize = 12.sp, color = Jb.textFaint, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 10.dp))
                } else {
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (s.phase == CastSession.Phase.Failed || s.phase == CastSession.Phase.Stopped)
                            JbButton("Play here", { onPlayHere(item, pos) }, icon = JbIcons.play, primary = true)
                        JbButton("Close", onBack, light = true)
                    }
                }
            }
        }
        val src = s.source
        if (menu == "audio" && src != null) {
            val list = src.audio
            ChoiceSheet("Audio", list.map { listOfNotNull(it.languageName, it.format, it.channelLabel).joinToString(" · ").ifEmpty { it.title } },
                list.indexOfFirst { it.index == (s.audioIndex ?: src.defaultAudio) }, onPick = { s.setAudio(list[it].index); menu = null }, onDismiss = { menu = null })
        }
        if (menu == "chapters") {
            val ch = item.chapters
            val now = ch.indexOfLast { it.startMs <= pos }.coerceAtLeast(0)
            ChoiceSheet("Chapters", ch.mapIndexed { i, c -> "${app.sykino.client.data.formatClock(c.startMs)}   ${c.name.ifBlank { "Chapter ${i + 1}" }}" }, now,
                onPick = { s.seekTo(ch[it].startMs); menu = null }, onDismiss = { menu = null })
        }
        if (menu == "look") CastLookSheet(s) { menu = null }
        if (menu == "stats") CastStatsSheet(s) { menu = null }
        if (menu == "subs" && src != null) {
            val list = src.subtitles
            ChoiceSheet("Subtitles", listOf("Off") + list.map { listOfNotNull(it.languageName, it.title.ifEmpty { null }, it.format).distinct().joinToString(" · ") },
                list.indexOfFirst { it.index == s.subtitleIndex } + 1, onPick = { s.setSubtitle(if (it == 0) null else list[it - 1].index); menu = null },
                onDismiss = { menu = null })
        }
    }
}

/** A small bar while a film plays on a TV and the remote isn't open: what's on, play / pause, Stop, and a tap opens the remote. */
@Composable
fun CastBar(api: Jellyfin, s: CastSession, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    var tick by remember { mutableLongStateOf(0L) }
    LaunchedEffect(s) { while (true) { app.sykino.client.AppVisibility.awaitVisible(); delay(1000); tick++ } }
    @Suppress("UNUSED_EXPRESSION") tick
    val r = s.remote
    Row(
        modifier.widthIn(max = 520.dp).fillMaxWidth().shadow(16.dp, RoundedCornerShape(18.dp)).clip(RoundedCornerShape(18.dp))
            .background(Color(0xF01C1C21)).border(1.dp, Jb.cardBorder, RoundedCornerShape(18.dp))
            .clickable(onClick = onOpen).padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(36.dp).aspectRatio(2f / 3f).clip(RoundedCornerShape(6.dp)).background(Jb.surfaceHi)) {
            api.poster(s.item, 120)?.let { AsyncImage(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(s.item.title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Image(JbIcons.cast, null, Modifier.size(13.dp), colorFilter = ColorFilter.tint(Jb.accent))
                Spacer(Modifier.width(5.dp))
                Text(s.target.name + (if (r.durationMs > 0 && s.phase == CastSession.Phase.Playing) " · ${formatClock(s.positionNow())}" else ""),
                    fontSize = 12.sp, color = Jb.textDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (s.phase == CastSession.Phase.Playing) PlayerButton(if (r.playing) JbIcons.pause else JbIcons.play, if (r.playing) "Pause" else "Play", s::playPause)
        else Spinner(18.dp, Modifier.padding(horizontal = 12.dp))
        // always there, also while it keeps trying and never gets going
        PlayerButton(JbIcons.stop, "Stop casting", { s.end(stopTv = true) })
    }
}

/**
 * The film's volume as a bar to drag or tap, like the seek bar. While a finger is on it, it follows the finger (not the
 * TV's slower reports) and tells the TV a few times a second; the last spot is always sent.
 */
@Composable
private fun VolumeBar(level: Float, onChange: (Float) -> Unit, modifier: Modifier = Modifier) {
    var dragging by remember { mutableStateOf<Float?>(null) }
    var sentAt by remember { mutableLongStateOf(0L) }
    var width by remember { mutableIntStateOf(1) }
    val shown = (dragging ?: level).coerceIn(0f, 1f)
    fun at(x: Float) = (x / width).coerceIn(0f, 1f)
    fun send(v: Float, force: Boolean) {
        val now = nowMs()
        if (force || now - sentAt > 150) { sentAt = now; onChange(v) }
    }
    Box(
        modifier.height(36.dp).onSizeChanged { width = it.width.coerceAtLeast(1) }
            .pointerInput(Unit) { detectTapGestures { o -> at(o.x).let { send(it, true) } } }
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragStart = { o -> dragging = at(o.x); send(at(o.x), false) },
                    onDragEnd = { dragging?.let { send(it, true) }; dragging = null },
                    onDragCancel = { dragging?.let { send(it, true) }; dragging = null },
                ) { change, _ -> at(change.position.x).let { dragging = it; send(it, false) } }
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(50)).background(Color.White.copy(alpha = 0.15f))) {
            Box(Modifier.fillMaxHeight().fillMaxWidth(shown).background(Jb.accent))
        }
        // the handle, a little bigger while it's held
        val knob = if (dragging != null) 18.dp else 14.dp
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            Box(Modifier.offset(x = (maxWidth - knob) * shown).size(knob).clip(CircleShape).background(Jb.focus))
        }
        if (dragging != null) Text("${(shown * 100).toInt()}", fontSize = 11.sp, color = Jb.textDim,
            modifier = Modifier.align(Alignment.TopCenter).offset(y = (-14).dp))
    }
}

/** Once per TV: the code the TV shows, so Sykino can be opened there from now on. */
@Composable
private fun PairWithTv(s: CastSession) {
    var code by remember { mutableStateOf("") }
    Column(Modifier.widthIn(max = 360.dp).fillMaxWidth().padding(horizontal = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text("Open Sykino on ${s.target.name}", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
        Text("Type the code shown on the TV. This is needed once: after that Sykino opens on the TV by itself, " +
            "and films start and jump faster than through Chromecast.",
            fontSize = 13.sp, color = Jb.textDim, lineHeight = 19.sp, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 6.dp, bottom = 14.dp))
        val send = { if (code.length == 6) s.submitCode(code) }
        JbField(code, { code = it.uppercase().filter { c -> c.isDigit() || c in 'A'..'F' }.take(6) }, "Code on the TV", onDone = send)
        Spacer(Modifier.height(14.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            JbButton("Pair", send, primary = true)
            JbButton("Use Chromecast", s::skipPairing, light = true)
        }
    }
}

/** A panel over the remote: [title], what's in it, and a tap outside (or Back) closes it. */
@Composable
private fun RemoteSheet(title: String, onDismiss: () -> Unit, content: @Composable () -> Unit) {
    BackHandler(onBack = onDismiss)
    val appear by rememberAppear()
    Box(Modifier.fillMaxSize().graphicsLayer { alpha = appear }.background(Color.Black.copy(alpha = 0.55f)).clickableQuiet(onDismiss),
        contentAlignment = Alignment.Center) {
        Column(Modifier.padding(20.dp).widthIn(min = 280.dp, max = 440.dp).heightIn(max = 600.dp)
            .graphicsLayer { scaleX = 0.96f + 0.04f * appear; scaleY = scaleX }
            .clip(RoundedCornerShape(16.dp)).background(Jb.surface).clickableQuiet {}
            .verticalScroll(rememberScrollState()).padding(14.dp)) {
            Text(title, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 4.dp, bottom = 8.dp))
            content()
        }
    }
}

/**
 * The subtitles' size, height, dark box and timing, and Hush, for the film on the TV: the same settings as the
 * player's own (they stay for the next film too). Sykino's player on the TV takes them all at once; Google's player
 * only the size and the box.
 */
@Composable
private fun CastLookSheet(s: CastSession, onDismiss: () -> Unit) {
    val settings = LocalSettings.current ?: return
    // every change goes to the TV as it's made
    LaunchedEffect(settings.subPercent, settings.subLift, settings.subBackground, settings.hush, s.subDelayMs) { s.applyLook() }
    val full = s.sykinoPlayer
    RemoteSheet("Subtitles and sound", onDismiss) {
        // picture subtitles (from a DVD or Blu-ray) are drawn into the film by the server: size and box can't reach them
        val pictures = s.pictureSubs
        Column(Modifier.then(if (pictures) Modifier.alpha(0.4f) else Modifier)) {
            app.sykino.client.PanelLine("Text size", "How big subtitles are on the TV") {
                app.sykino.client.PanelSlider(settings.subPercent, app.sykino.client.data.SUB_MIN, app.sykino.client.data.SUB_MAX,
                    app.sykino.client.data.SUB_STEP, 100, "${settings.subPercent} %", "Smaller subtitles", "Bigger subtitles") { if (!pictures) settings.subPercent = it }
            }
            app.sykino.client.PanelSwitch("Dark box behind text", "Easier to read on bright scenes", settings.subBackground) { if (!pictures) settings.subBackground = it }
        }
        if (pictures) Text("These subtitles come from the disc as pictures, so the server draws them into the film and their size and box " +
            "can't change. Text subtitles (SRT) can: Bazarr can download them for this film.", fontSize = 12.sp, lineHeight = 16.sp,
            color = Color(0xFFE6B36B), modifier = Modifier.padding(4.dp, 2.dp, 4.dp, 8.dp))
        if (full) {
            app.sykino.client.PanelLine("Position", "How high up the screen they sit") {
                val lift = settings.subLift
                app.sykino.client.PanelSlider(lift, app.sykino.client.data.LIFT_MIN, app.sykino.client.data.LIFT_MAX, app.sykino.client.data.LIFT_STEP, 0,
                    when {
                        lift <= app.sykino.client.data.LIFT_MIN -> "Bottom edge"
                        lift < 0 -> "${(app.sykino.client.data.subDown(lift) * 100).toInt()} % of the way down"
                        lift == 0 -> "Usual place"
                        else -> "$lift % higher"
                    }, "Subtitles lower", "Subtitles higher") { settings.subLift = it }
            }
            app.sykino.client.PanelLine("Timing", "Lines too early or too late? Nudge them for this film") {
                app.sykino.client.SubTiming(s.subDelayMs) { s.subDelayMs = it }
            }
            app.sykino.client.PanelSwitch("Hush", "Softens loud scenes and lifts voices, for late nights", settings.hush) { settings.hush = it }
        } else {
            Text("Moving subtitles, their timing and Hush need Sykino's player on the TV. This TV is using Google's player, which " +
                "can only change their size and the box.", fontSize = 12.sp, lineHeight = 16.sp, color = Jb.textFaint,
                modifier = Modifier.padding(4.dp, 10.dp, 4.dp, 2.dp))
        }
    }
}

/** How the film reaches the TV: the file, what the TV gets of it and why, the way there, and (Sykino's player) what it shows. */
@Composable
private fun CastStatsSheet(s: CastSession, onDismiss: () -> Unit) {
    var tv by remember { mutableStateOf<app.sykino.json.JSONObject?>(null) }
    LaunchedEffect(s) { while (true) { tv = s.tvStats(); delay(2000) } }
    RemoteSheet("Playback statistics", onDismiss) {
        @Composable fun line(name: String, value: String?) {
            if (value.isNullOrBlank()) return
            Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 6.dp)) {
                Text(name, fontSize = 12.sp, color = Jb.textFaint)
                Text(value, fontSize = 14.sp, color = Jb.text, lineHeight = 19.sp)
            }
        }
        val st = s.sent
        line("TV", "${s.target.name}${s.target.model?.let { " · $it" } ?: ""}")
        line("Player on the TV", when { s.sykinoPlayer -> "Sykino's player"; s.way is app.sykino.client.cast.Way.Cast -> "Google's player"; else -> s.way?.label })
        line("The file", st?.file ?: s.source?.label)
        line("The TV gets", st?.sent ?: "Starting…")
        line("Why", st?.why)
        line("Way there", st?.through ?: "Straight from the server")
        tv?.let { t ->
            val w = t.optInt("width"); val h = t.optInt("height")
            line("On screen now", if (w > 0) "${w} × ${h}" + " on a ${t.optInt("screenW")} × ${t.optInt("screenH")} screen" else null)
            val frames = t.optInt("frames"); val dropped = t.optInt("dropped")
            line("Dropped pictures", if (frames > 0) "$dropped of $frames" + if (frames > 0 && dropped * 100 > frames) " (the TV is struggling)" else "" else null)
            line("Loaded ahead", "${t.optInt("aheadS")} s")
            line("Hush", if (t.optBoolean("hush")) "On" else null)
        }
        if (tv == null && !s.sykinoPlayer) Text("What the TV shows right now is only known with Sykino's player on the TV.",
            fontSize = 12.sp, lineHeight = 16.sp, color = Jb.textFaint, modifier = Modifier.padding(4.dp, 8.dp, 4.dp, 2.dp))
    }
}
