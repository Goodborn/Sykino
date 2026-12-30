// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import app.sykino.sys.format
import app.sykino.sys.time.*
import app.sykino.sys.fmt
import app.sykino.sys.nowMs
import androidx.compose.animation.animateContentSize

import app.sykino.client.ui.focusRing
import app.sykino.client.ui.hint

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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.layout.layout
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.scale
import androidx.compose.animation.core.animateFloat
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalDensity
import app.sykino.client.data.Chapter
import app.sykino.client.data.meaningful
import coil3.compose.AsyncImage
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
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
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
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
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.graphics.Brush
import androidx.compose.animation.togetherWith
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.sykino.client.data.Item
import app.sykino.client.res.logo
import androidx.compose.animation.core.tween
import app.sykino.client.data.Jellyfin
import app.sykino.client.data.PlayInfo
import app.sykino.client.data.Settings
import app.sykino.client.data.formatClock
import app.sykino.client.ui.Jb
import app.sykino.client.ui.tvRow
import app.sykino.client.ui.rowEdges
import app.sykino.client.ui.JbButton
import app.sykino.client.ui.JbIcons
import app.sykino.client.ui.LocalIsTv
import app.sykino.client.ui.LogoLoader
import app.sykino.client.ui.Spinner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

// The player's on-screen parts, shared by the phone/TV app (Media3) and the PC app (mpv).

/** Menu ids; audio and subtitles use Media3's track type numbers so both apps can pass them straight on. */
const val AUDIO_MENU = 1
const val TEXT_MENU = 3

/** One audio or subtitle track in the menu; [ref] is whatever the player needs to pick it. */
data class TrackChoice(val label: String, val selected: Boolean, val ref: Any? = null)

/** Fit (the whole picture) and Fill (the screen, edges cropped), as the big streaming apps have. */
enum class ViewMode(val label: String) { Fit("Fit"), Fill("Fill") }

fun ViewMode.contentScale() = when (this) {
    ViewMode.Fit -> ContentScale.Fit
    ViewMode.Fill -> ContentScale.Crop
}

/** The player's look: black glass with a fine champagne edge; champagne is the accent: buttons are white, champagne when lit or on. */
val playerGlass = Color(0xF20D0D0D)
val playerEdge = Color(0x33E8C27E)
private val playerInk = Color(0xFF0D0D0D)
private val champagneLight = Color(0xFFF5DFB2)

/** A group of tool buttons, loose on the film in champagne. */
@Composable
fun ToolGroup(modifier: Modifier = Modifier, content: @Composable () -> Unit) =
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) { content() }

/**
 * A round icon button on the film: see-through until the mouse (or a remote's focus) lights it;
 * [on] fills it champagne, for things that are switched on. With a [label] it's a pill with words.
 */
@Composable
fun PlayerButton(icon: androidx.compose.ui.graphics.vector.ImageVector, description: String, onClick: () -> Unit, modifier: Modifier = Modifier,
                 size: androidx.compose.ui.unit.Dp = 44.dp, iconSize: androidx.compose.ui.unit.Dp = 22.dp, on: Boolean = false,
                 badge: String? = null, label: String? = null, solid: Boolean = false,
                 // kept for the callers: every button now shares one look (white, champagne when lit or on)
                 classic: Boolean = false,
                 // over a picture that can be white (a film's page): a dark glass circle with a fine edge behind it
                 glass: Boolean = false) {
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    val focused = source.collectIsFocusedAsState().value && LocalIsTv.current
    val pressed by source.collectIsPressedAsState()
    val lit = hovered || focused
    // the small round buttons grow on a TV, so they can be seen and aimed at from the sofa
    val k = if (LocalIsTv.current && size < 60.dp) 1.3f else 1f
    val size = size * k
    val iconSize = iconSize * k
    // every button is white at rest; under the mouse or remote, and when switched on, it turns champagne
    val bgTarget = when {
        // the big play / pause disc: white, champagne when lit
        solid -> if (lit) champagneLight else Color.White
        on -> if (lit) champagneLight else Jb.accent
        glass && lit -> Color(0xFF2A2620).copy(alpha = 0.75f)
        glass -> Color.Black.copy(alpha = 0.42f)
        lit -> Jb.accent.copy(alpha = 0.2f)
        else -> Jb.accent.copy(alpha = 0f)
    }
    val bg by androidx.compose.animation.animateColorAsState(bgTarget, tween(160), label = "bg")
    val inkTarget = when {
        solid -> playerInk
        on -> Jb.onAccent
        lit -> champagneLight
        else -> Color.White
    }
    val ink by androidx.compose.animation.animateColorAsState(inkTarget, tween(160), label = "ink")
    val scale by androidx.compose.animation.core.animateFloatAsState(if (pressed) 0.92f else if (lit) 1.06f else 1f, tween(180), label = "scale")
    val hint = app.sykino.client.ui.rememberHint()
    val shape = if (label == null) CircleShape else RoundedCornerShape(50)
    // what the remote is on: a champagne ring (white round a champagne fill)
    val ring = if (on || solid) Color.White else Jb.accent
    Box(
        modifier.hint(hint).scale(scale)
            .then(if (label == null) Modifier.size(size) else Modifier.height(size))
            .clip(shape).background(bg)
            .then(if (glass && !on) Modifier.border(1.dp, Color.White.copy(alpha = if (lit) 0.22f else 0.14f), shape) else Modifier)
            .focusRing(focused, shape, 2.dp * k, ring)
            .clickable(interactionSource = source, indication = null, onClick = onClick)
            .padding(horizontal = if (label == null) 0.dp else 14.dp * k),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(contentAlignment = Alignment.Center) {
                androidx.compose.foundation.Image(icon, description, Modifier.size(iconSize),
                    colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(ink))
                // the seconds sit in the very middle of the circle (the arrow's tip is outside it)
                if (badge != null) Text(badge, fontSize = (iconSize.value * 0.3f).sp, fontWeight = FontWeight.Bold, color = ink,
                    style = androidx.compose.ui.text.TextStyle(lineHeight = (iconSize.value * 0.3f).sp,
                        lineHeightStyle = androidx.compose.ui.text.style.LineHeightStyle(
                            androidx.compose.ui.text.style.LineHeightStyle.Alignment.Center, androidx.compose.ui.text.style.LineHeightStyle.Trim.Both)))
            }
            if (label != null) Text(label, fontSize = tvSp(13f), fontWeight = FontWeight.SemiBold, color = ink, maxLines = 1)
        }
        if (label == null) app.sykino.client.ui.HintBubble(hint, description)
    }
}

/** A white pill with words, for the one thing to do on a card (Skip intro, Play, Convert). */
@Composable
fun PlayerWhiteButton(label: String, onClick: () -> Unit, modifier: Modifier = Modifier, icon: androidx.compose.ui.graphics.vector.ImageVector? = null) {
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    val focused by source.collectIsFocusedAsState()
    val pressed by source.collectIsPressedAsState()
    val scale by androidx.compose.animation.core.animateFloatAsState(if (pressed) 0.95f else if (hovered || focused) 1.04f else 1f, tween(180), label = "scale")
    Row(
        modifier.scale(scale).height(tvDp(40.dp)).clip(RoundedCornerShape(50))
            .background(if (hovered || focused) Color(0xFFE6E6E6) else Color.White)
            .border(if (focused && LocalIsTv.current) 2.dp else 0.dp, if (focused && LocalIsTv.current) Color(0xFF7A7A7A) else Color.Transparent, RoundedCornerShape(50))
            .clickable(interactionSource = source, indication = null, onClick = onClick).padding(horizontal = 18.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (icon != null) androidx.compose.foundation.Image(icon, null, Modifier.size(16.dp), colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(playerInk))
        Text(label, fontSize = tvSp(14f), fontWeight = FontWeight.SemiBold, color = playerInk, maxLines = 1)
    }
}

@Composable
fun Controls(
    item: Item,
    isPlaying: Boolean,
    position: Long,
    duration: Long,
    skipMs: Long,
    playFocus: FocusRequester,
    onBack: () -> Unit,
    onPlayPause: () -> Unit,
    onSeekBy: (Long) -> Unit,
    onSeekTo: (Long) -> Unit,
    onMenu: (Int) -> Unit,
    hasSubs: Boolean,
    hasAudioChoice: Boolean,
    sleepLabel: String?,
    viewLabel: String,
    chapters: List<Chapter>,
    chapterImage: (Int, Chapter) -> String?,   // null when the server has no picture for it (or they're switched off)
    showChapters: Boolean,
    onChapters: (Boolean) -> Unit,
    at: Settings.ControlsAt,
    showStats: Boolean,
    onStats: () -> Unit,
    onPoke: () -> Unit,
    showBrightness: Boolean = true,   // phones and TVs; a PC screen has its own
    onFindLine: (() -> Unit)? = null,
    // locks the player against taps and keys (a child watching)
    onLock: (() -> Unit)? = null,
    // PC: full screen on and off
    fullscreen: Boolean = false,
    onFullscreen: (() -> Unit)? = null,
    // PC: the film in a small window in a corner, over everything else
    onSmallWindow: (() -> Unit)? = null,
    // a watch party: its button, first among the ones at the top right
    party: (@Composable () -> Unit)? = null,
    // play on a TV instead (phones and PCs)
    onCast: (() -> Unit)? = null,
    // the seek bar, for the remote to land on when the controls came up from skipping
    seekFocus: FocusRequester? = null,
    // the film is loading: the loading logo sits in the play button's place, so the button itself steps aside
    loading: Boolean = false,
    // an episode: its button opens the season's episodes under the bar, like the chapters (null: no button,
    // a film, or a watch party this device didn't open)
    onEpisodes: ((Boolean) -> Unit)? = null,
    showEpisodes: Boolean = false,
    episodes: @Composable (Modifier) -> Unit = {},
) {
    // PC and TV: bigger play buttons, seen from the sofa (phones keep smaller ones)
    val large = LocalPlatform.current.let { it.isTv || it.isPc }
    val compact = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() } < 720.dp
    val tv = LocalIsTv.current
    // back, play / pause and forward: a white play button between two see-through skips
    val playButtons: @Composable (Boolean) -> Unit = { big ->
        val play = if (big) (if (large) 68.dp else 56.dp) else 46.dp
        val skip = if (big) (if (large) 64.dp else 52.dp) else 44.dp
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(if (big) 28.dp else 6.dp)) {
            val secs = (skipMs / 1000).toString()
            // a TV with the buttons in the middle: left and right on the remote always skip; the skip buttons can't
            // be landed on, they flash white instead to show the skip
            val remoteSkips = big && tv
            var flash by remember { mutableIntStateOf(0) }
            var flashes by remember { mutableIntStateOf(0) }
            LaunchedEffect(flashes) { if (flash != 0) { kotlinx.coroutines.delay(220); flash = 0 } }
            val noFocus = if (remoteSkips) Modifier.focusProperties { canFocus = false } else Modifier
            PlayerButton(JbIcons.replay, "Back $secs seconds", { onSeekBy(-skipMs) }, noFocus, size = skip, iconSize = skip * 0.5f, badge = secs, on = flash < 0, classic = true)
            val playShown by androidx.compose.animation.core.animateFloatAsState(if (loading) 0f else 1f,
                tween(if (loading) 0 else 260), label = "playShown")
            PlayerButton(if (isPlaying) JbIcons.pause else JbIcons.play, if (isPlaying) "Pause" else "Play", onPlayPause,
                Modifier.graphicsLayer { alpha = playShown }.focusRequester(playFocus).then(if (remoteSkips) Modifier.onPreviewKeyEvent { e ->
                    val dir = when (e.key) { Key.DirectionLeft -> -1; Key.DirectionRight -> 1; else -> 0 }
                    if (dir != 0 && e.type == KeyEventType.KeyDown) { onSeekBy(dir * skipMs); flash = dir; flashes++ }
                    dir != 0
                } else Modifier), size = play, iconSize = play * 0.42f, solid = true)
            PlayerButton(JbIcons.forward, "Forward $secs seconds", { onSeekBy(skipMs) }, noFocus, size = skip, iconSize = skip * 0.5f, badge = secs, on = flash > 0, classic = true)
        }
    }
    // sound, subtitles, picture fit and the player's settings: bottom right (at the top on an
    // upright phone, where the bottom row is taken by the play buttons)
    val trackTools: @Composable () -> Unit = {
        // sound, subtitles and picture are drawn low and wide: a little bigger, so they look as big as the top row's
        if (hasAudioChoice) PlayerButton(JbIcons.audio, "Audio", { onMenu(AUDIO_MENU) }, MenuAnchors.at(AUDIO_MENU), iconSize = 24.dp)
        if (hasSubs) PlayerButton(JbIcons.subtitles, "Subtitles", { onMenu(TEXT_MENU) }, MenuAnchors.at(TEXT_MENU), iconSize = 25.dp)
        PlayerButton(JbIcons.aspect, "Picture: $viewLabel", { onMenu(VIEW_MENU) }, MenuAnchors.at(VIEW_MENU), iconSize = 25.5.dp)
        PlayerButton(JbIcons.gear, "Settings", { onMenu(SETTINGS_MENU) }, MenuAnchors.at(SETTINGS_MENU))
    }
    // find a line, brightness, sleep timer, stats and lock
    val topTools: @Composable () -> Unit = {
        if (onFindLine != null) PlayerButton(JbIcons.search, "Find a line", onFindLine, MenuAnchors.at(FIND_MENU))
        if (showBrightness) PlayerButton(JbIcons.sun, "Brightness", { onMenu(BRIGHT_MENU) }, MenuAnchors.at(BRIGHT_MENU))
        PlayerButton(JbIcons.moon, "Sleep timer", { onMenu(SLEEP_MENU) }, MenuAnchors.at(SLEEP_MENU),
            iconSize = if (sleepLabel != null) 16.dp else 22.dp, on = sleepLabel != null, label = sleepLabel)
        PlayerButton(JbIcons.info, "Playback stats", onStats, on = showStats)
        if (onLock != null) PlayerButton(JbIcons.lock, "Lock the player", onLock)
    }
    // bottom right: the track tools
    val trackButtons: @Composable () -> Unit = { ToolGroup { trackTools() } }
    // the chapters open only from their button (Up out of them closes them)
    val chaptersButton: @Composable () -> Unit = {
        if (chapters.isNotEmpty()) PlayerButton(JbIcons.chapters, "Chapters", {
            if (!showChapters && showEpisodes) onEpisodes?.invoke(false)
            onChapters(!showChapters)
        }, on = showChapters)
        // one row open at a time
        if (onEpisodes != null) PlayerButton(JbIcons.stack, "Episodes", {
            if (!showEpisodes && showChapters) onChapters(false)
            onEpisodes(!showEpisodes)
        }, on = showEpisodes)
    }
    // PC: full screen on and off, at the far right of the bottom row
    val screenButton: @Composable () -> Unit = {
        if (onSmallWindow != null) PlayerButton(JbIcons.smallWindow, "Small window", onSmallWindow)
        if (onFullscreen != null) PlayerButton(if (fullscreen) JbIcons.exitFullscreen else JbIcons.fullscreen,
            if (fullscreen) "Leave full screen" else "Full screen", onFullscreen)
    }
    Box(Modifier.fillMaxSize()) {
        // a light, short shade top and bottom, just enough for white to read on a bright scene
        Box(Modifier.fillMaxWidth().height(110.dp).background(Brush.verticalGradient(
            listOf(Color.Black.copy(alpha = 0.5f), Color.Black.copy(alpha = 0.18f), Color.Transparent))))
        Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(if (showChapters || showEpisodes) 300.dp else 150.dp)
            .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.3f), Color.Black.copy(alpha = 0.62f)))))

        // a little below the middle: the eye rests there more easily than dead centre
        if (at == Settings.ControlsAt.Middle) Box(Modifier.align(Alignment.Center).offset(y = 16.dp)) { playButtons(true) }

        // only top/bottom safe areas: back arrow, title and the seek bar go right to the side edges
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical)).padding(top = 14.dp, bottom = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = if (compact) 6.dp else 14.dp, end = if (compact) 6.dp else 14.dp)) {
                PlayerButton(JbIcons.back, "Back", onBack)
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text(item.title, fontSize = if (compact) 17.sp else tvSp(20f), fontWeight = FontWeight.SemiBold, color = Color.White,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (item.isEpisode) Text(item.subtitle, color = Color.White.copy(alpha = 0.65f), fontSize = 13.sp, maxLines = 1,
                        overflow = TextOverflow.Ellipsis)
                }
                // find a line, brightness, sleep timer and stats up here, out of the way of the playback buttons
                // (an upright phone: more buttons than fit, so they slide sideways)
                Row(if (compact) Modifier.horizontalScroll(rememberScrollState()) else Modifier,
                    horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (onCast != null && !LocalPlatform.current.isTv) PlayerButton(JbIcons.cast, "Play on a TV", onCast)
                    party?.invoke()
                    ToolGroup {
                        if (compact) trackTools()
                        topTools()
                    }
                }
            }
            Spacer(Modifier.weight(1f))
            Column(
                Modifier.padding(horizontal = if (compact) 12.dp else 24.dp)
                    // swipe up under the bar for chapters, down to close them
                    .pointerInput(chapters.size) {
                        var total = 0f
                        detectVerticalDragGestures(onDragStart = { total = 0f }) { _, dy ->
                            total += dy
                            if (total < -60 && !showChapters && chapters.isNotEmpty()) { onChapters(true); total = 0f }
                            if (total > 60 && showChapters) { onChapters(false); total = 0f }
                        }
                    },
            ) {
                // while dragging, the picture of the chapter you'd land in
                val thumb: (@Composable (Long) -> Unit)? = if (chapters.indices.any { chapterImage(it, chapters[it]) != null }) {
                    { at -> ChapterThumb(chapters, chapterImage, at, 180.dp) }
                } else null
                Box(MenuAnchors.bar()) { SeekBar(position, duration, chapters, skipMs, onSeekTo, onSeekBy, onPoke, thumb, seekFocus) }
                Box(Modifier.fillMaxWidth().padding(top = 4.dp).heightIn(min = 50.dp)) {
                    when (at) {
                        Settings.ControlsAt.Left -> Box(Modifier.align(Alignment.CenterStart)) { playButtons(false) }
                        Settings.ControlsAt.Center -> Box(Modifier.align(Alignment.Center)) { playButtons(false) }
                        Settings.ControlsAt.Right -> {
                            if (!compact) Box(Modifier.align(Alignment.CenterStart)) { trackButtons() }
                            Row(Modifier.align(Alignment.CenterEnd), verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                chaptersButton(); Spacer(Modifier.width(6.dp)); playButtons(false); Spacer(Modifier.width(6.dp)); screenButton()
                            }
                        }
                        Settings.ControlsAt.Middle -> {}
                    }
                    if (at != Settings.ControlsAt.Right) Row(Modifier.align(Alignment.CenterEnd), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        chaptersButton()
                        if (!compact) trackButtons()
                        screenButton()
                    }
                }
                AnimatedVisibility(showChapters, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
                    ChapterRow(chapters, position, chapterImage, Modifier.onPreviewKeyEvent { e ->
                        if (e.key == Key.DirectionUp) {
                            if (e.type == KeyEventType.KeyDown) onChapters(false)
                            true
                        } else false
                    }) { onSeekTo(it.startMs); onChapters(false) }
                }
                AnimatedVisibility(showEpisodes && onEpisodes != null, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
                    episodes(Modifier.onPreviewKeyEvent { e ->
                        if (e.key == Key.DirectionUp) {
                            if (e.type == KeyEventType.KeyDown) onEpisodes?.invoke(false)
                            true
                        } else false
                    })
                }
            }
        }
    }
}

@Composable
fun ChapterRow(chapters: List<Chapter>, position: Long, image: (Int, Chapter) -> String?, modifier: Modifier = Modifier, onPick: (Chapter) -> Unit) {
    val current = chapters.indexOfLast { it.startMs <= position }.coerceAtLeast(0)
    val first = remember { FocusRequester() }
    val state = rememberLazyListState(initialFirstVisibleItemIndex = (current - 1).coerceAtLeast(0))
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
    LazyRow(state = state, horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = modifier.padding(top = 12.dp).tvRow()) {
        itemsIndexed(chapters) { i, c ->
            val source = remember { MutableInteractionSource() }
            val focused by source.collectIsFocusedAsState()
            Column(
                (if (i == current) Modifier.focusRequester(first) else Modifier).rowEdges(i, chapters.size).width(160.dp)
                    .clickable(interactionSource = source, indication = null) { onPick(c) },
            ) {
                Box(
                    Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(10.dp)).background(Color(0xFF161616))
                        .border(if (focused) 3.dp else if (i == current) 2.dp else 1.dp,
                            if (focused) Jb.focus else if (i == current) Jb.focus.copy(alpha = 0.6f) else playerEdge, RoundedCornerShape(10.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(formatClock(c.startMs), color = Jb.textFaint, fontSize = 13.sp)
                    image(i, c)?.let { AsyncImage(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
                }
                Text(c.name.ifBlank { "Chapter ${i + 1}" }, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    color = if (focused) Jb.text else Jb.textDim, modifier = Modifier.padding(top = 5.dp))
                Text(formatClock(c.startMs), fontSize = 12.sp, color = Jb.textFaint)
            }
        }
    }
}

/**
 * The season's episodes under the bar, the playing one ringed. Other seasons are a tap away above them.
 * [downloaded]: what's on this device, shown when the server can't be reached.
 */
@Composable
fun EpisodeRow(api: Jellyfin, playing: Item, downloaded: List<Item>, modifier: Modifier = Modifier, onPick: (Item) -> Unit) {
    val seriesId = playing.seriesId
    var seasons by remember(seriesId) { mutableStateOf<List<Item>>(emptyList()) }
    var season by remember(seriesId) { mutableStateOf(playing.seasonId) }
    var eps by remember(seriesId) { mutableStateOf<List<Item>?>(null) }
    LaunchedEffect(seriesId) {
        if (seriesId != null) seasons = runCatching { api.seasons(seriesId) }.getOrNull().orEmpty()
    }
    LaunchedEffect(seriesId, season) {
        eps = null
        val fetched = if (seriesId != null && season != null) runCatching { api.episodes(seriesId, season!!) }.getOrNull() else null
        eps = fetched?.takeIf { it.isNotEmpty() }
            ?: downloaded.filter { it.seriesId == seriesId && (season == null || it.seasonId == season) }
                .sortedWith(compareBy({ it.parentIndexNumber ?: 0 }, { it.indexNumber ?: 0 }))
    }
    Column(modifier.padding(top = 12.dp)) {
        if (seasons.size > 1) Row(Modifier.horizontalScroll(rememberScrollState()).padding(bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            seasons.forEach { s ->
                val source = remember { MutableInteractionSource() }
                val focused by source.collectIsFocusedAsState()
                val on = s.id == season
                Text(s.name, fontSize = 13.sp, color = if (on || focused) Jb.text else Jb.textDim, maxLines = 1,
                    modifier = Modifier.clip(RoundedCornerShape(50)).background(if (on) Color.White.copy(alpha = 0.16f) else Color.Transparent)
                        .border(if (focused) 2.dp else 1.dp, if (focused) Jb.focus else playerEdge, RoundedCornerShape(50))
                        .clickable(interactionSource = source, indication = null) { season = s.id }
                        .padding(horizontal = 12.dp, vertical = 5.dp))
            }
        }
        val list = eps
        when {
            list == null -> Box(Modifier.height(150.dp))
            list.isEmpty() -> Box(Modifier.height(60.dp), contentAlignment = Alignment.CenterStart) {
                Text("No episodes to show right now", color = Jb.textFaint, fontSize = 13.sp)
            }
            else -> {
                val current = list.indexOfFirst { it.id == playing.id }
                val first = remember { FocusRequester() }
                val state = rememberLazyListState(initialFirstVisibleItemIndex = (current - 1).coerceAtLeast(0))
                LaunchedEffect(list) { runCatching { first.requestFocus() } }
                LazyRow(state = state, horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.tvRow()) {
                    itemsIndexed(list, key = { _, e -> e.id }) { i, e ->
                        val source = remember { MutableInteractionSource() }
                        val focused by source.collectIsFocusedAsState()
                        val here = i == current
                        Column(
                            (if (i == current.coerceAtLeast(0)) Modifier.focusRequester(first) else Modifier).rowEdges(i, list.size).width(160.dp)
                                // the one playing is already playing: picking it just closes the row
                                .clickable(interactionSource = source, indication = null) { onPick(e) },
                        ) {
                            Box(
                                Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(10.dp)).background(Color(0xFF161616))
                                    .border(if (focused) 3.dp else if (here) 2.dp else 1.dp,
                                        if (focused) Jb.focus else if (here) Jb.focus.copy(alpha = 0.6f) else playerEdge, RoundedCornerShape(10.dp)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(e.indexNumber?.let { "E$it" } ?: "", color = Jb.textFaint, fontSize = 13.sp)
                                api.wideImage(e, 320)?.let { AsyncImage(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
                                if (here) Text("Playing", fontSize = 11.sp, color = Color.Black, fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.align(Alignment.TopStart).padding(6.dp).clip(RoundedCornerShape(50))
                                        .background(Jb.focus).padding(horizontal = 7.dp, vertical = 2.dp))
                                else if (e.played) Text("✓", fontSize = 12.sp, color = Color.White,
                                    modifier = Modifier.align(Alignment.TopEnd).padding(6.dp).clip(CircleShape)
                                        .background(Color.Black.copy(alpha = 0.55f)).padding(horizontal = 6.dp, vertical = 1.dp))
                                val seen = if (e.runTimeTicks > 0) (e.positionTicks.toFloat() / e.runTimeTicks).coerceIn(0f, 1f) else 0f
                                if (!here && seen > 0.01f) Box(Modifier.align(Alignment.BottomStart).fillMaxWidth(seen).height(3.dp).background(Jb.focus))
                            }
                            Text((e.indexNumber?.let { "$it. " } ?: "") + e.name, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                color = if (focused) Jb.text else Jb.textDim, modifier = Modifier.padding(top = 5.dp))
                            if (e.runTimeTicks > 0) Text("${e.runTimeTicks / 600_000_000} min", fontSize = 12.sp, color = Jb.textFaint)
                        }
                    }
                }
            }
        }
    }
}

/** The picture of the chapter playing at [atMs], for the seek bar's bubble. */
@Composable
fun ChapterThumb(chapters: List<Chapter>, image: (Int, Chapter) -> String?, atMs: Long, width: Dp) {
    val i = chapters.indexOfLast { it.startMs <= atMs }.coerceAtLeast(0)
    Box(Modifier.width(width).aspectRatio(16f / 9f).clip(RoundedCornerShape(6.dp)).background(Color.Black)) {
        chapters.getOrNull(i)?.let { c -> image(i, c)?.let { AsyncImage(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) } }
    }
}

/** Seek bar for touch, mouse and remote. A bubble shows the time and chapter while dragging. */
@Composable
fun SeekBar(position: Long, duration: Long, chapters: List<Chapter>, skipMs: Long, onSeekTo: (Long) -> Unit, onSeekBy: (Long) -> Unit, onPoke: () -> Unit,
            thumb: (@Composable (Long) -> Unit)? = null, focus: FocusRequester? = null) {
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    var size by remember { mutableStateOf(IntSize.Zero) }
    var dragFraction by remember { mutableFloatStateOf(-1f) }
    // a mouse resting over the bar (PC), or the remote's last jump (TV): both show where you'd land
    var hoverFraction by remember { mutableFloatStateOf(-1f) }
    var keyJumpAt by remember { mutableLongStateOf(0L) }
    LaunchedEffect(keyJumpAt) { if (keyJumpAt > 0) { kotlinx.coroutines.delay(1500); keyJumpAt = 0L } }
    val fraction = if (dragFraction >= 0) dragFraction else if (duration > 0) position.toFloat() / duration else 0f
    val preview = when {
        dragFraction >= 0 -> dragFraction
        hoverFraction >= 0 && thumb != null -> hoverFraction
        keyJumpAt > 0 && thumb != null && duration > 0 -> position.toFloat() / duration
        else -> -1f
    }
    val density = LocalDensity.current
    val tall = preview >= 0 && thumb != null
    Box(Modifier.fillMaxWidth().height(if (tall) 190.dp else if (preview >= 0) 86.dp else 50.dp), contentAlignment = Alignment.BottomStart) {
        // where you are (follows the ball) and the film's length (right end), when not dragging
        if (preview < 0 && duration > 0) {
            val labelW = 70.dp
            val x = with(density) { (fraction * size.width).toDp() - labelW / 2 }
                .coerceIn(0.dp, (with(density) { size.width.toDp() } - labelW - 72.dp).coerceAtLeast(0.dp))
            Text(formatClock(position), fontSize = 12.sp, color = champagneLight, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                modifier = Modifier.offset(x = x).width(labelW).padding(bottom = 26.dp))
            Text(formatClock(duration), fontSize = 12.sp, color = Jb.textDim,
                modifier = Modifier.align(Alignment.BottomEnd).padding(bottom = 26.dp))
        }
        if (preview >= 0 && duration > 0) {
            val at = (preview * duration).toLong()
            val chapter = chapters.lastOrNull { it.startMs <= at }?.name?.takeIf { it.isNotBlank() }
            val bubbleW = if (thumb != null) 190.dp else 150.dp
            val x = with(density) { (preview * size.width).toDp() - bubbleW / 2 }
                .coerceIn(0.dp, (with(density) { size.width.toDp() } - bubbleW).coerceAtLeast(0.dp))
            Column(
                Modifier.offset(x = x).width(bubbleW).padding(bottom = 30.dp).clip(RoundedCornerShape(10.dp))
                    .background(playerGlass).border(1.dp, playerEdge, RoundedCornerShape(10.dp))
                    .padding(horizontal = if (thumb != null) 4.dp else 8.dp, vertical = 5.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                thumb?.invoke(at)
                Text(formatClock(at), fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = champagneLight, modifier = Modifier.padding(top = if (thumb != null) 4.dp else 0.dp))
                chapter?.let { Text(it, fontSize = 11.sp, color = Jb.textDim, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
        }
        Box(
            Modifier
                .fillMaxWidth()
                .height(28.dp)
                .onSizeChanged { size = it }
                .then(if (focus != null) Modifier.focusRequester(focus) else Modifier)
                .focusable(interactionSource = source)
                .onKeyEvent { e ->
                    if (e.type != KeyEventType.KeyDown) return@onKeyEvent false
                    when (e.key) {
                        Key.DirectionLeft -> { onSeekBy(-skipMs); keyJumpAt = nowMs(); true }
                        Key.DirectionRight -> { onSeekBy(skipMs); keyJumpAt = nowMs(); true }
                        else -> false
                    }
                }
                .pointerInput(duration) {
                    detectTapGestures { o -> if (duration > 0) onSeekTo((o.x / size.width * duration).toLong()) }
                }
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            val e = awaitPointerEvent()
                            val c = e.changes.firstOrNull() ?: continue
                            if (c.type != androidx.compose.ui.input.pointer.PointerType.Mouse) continue
                            hoverFraction = if (e.type == androidx.compose.ui.input.pointer.PointerEventType.Exit) -1f
                                else (c.position.x / size.width).coerceIn(0f, 1f)
                        }
                    }
                }
                .pointerInput(duration) {
                    detectHorizontalDragGestures(
                        onDragStart = { o -> dragFraction = (o.x / size.width).coerceIn(0f, 1f); onPoke() },
                        onDragEnd = { if (duration > 0) onSeekTo((dragFraction * duration).toLong()); dragFraction = -1f },
                        onDragCancel = { dragFraction = -1f },
                    ) { change, _ -> dragFraction = (change.position.x / size.width).coerceIn(0f, 1f); onPoke() }
                },
            contentAlignment = Alignment.CenterStart,
        ) {
            // one unbroken champagne line (no chapter notches, no dashes) that thickens under the mouse,
            // the remote or a finger; the chapter's name shows in the bubble instead
            val thick = focused || dragFraction >= 0 || hoverFraction >= 0
            val h by androidx.compose.animation.core.animateDpAsState(if (thick) 6.dp else 4.dp, tween(160), label = "bar")
            Box(Modifier.fillMaxWidth().height(h).clip(RoundedCornerShape(4.dp)).background(Color.White.copy(alpha = 0.22f))) {
                if (hoverFraction >= 0 && dragFraction < 0) Box(Modifier.fillMaxHeight().fillMaxWidth(hoverFraction).background(Jb.accent.copy(alpha = 0.25f)))
                Box(Modifier.fillMaxHeight().fillMaxWidth(fraction.coerceIn(0f, 1f))
                    .background(Brush.horizontalGradient(listOf(Color(0xFFC9A05E), Jb.accent, champagneLight))))
            }
            // the ball: white, bigger when the bar is being used
            val ball by androidx.compose.animation.core.animateDpAsState(if (focused || dragFraction >= 0) 20.dp else if (thick) 16.dp else 12.dp,
                tween(160), label = "ball")
            Box(
                Modifier.fillMaxWidth(fraction.coerceIn(0.001f, 1f)).height(20.dp),
                contentAlignment = Alignment.CenterEnd,
            ) {
                Box(Modifier.offset(x = ball / 2).size(ball).shadow(4.dp, CircleShape).clip(CircleShape).background(champagneLight))
            }
        }
    }
}

/** Screen brightness for this film only (phones); on a TV the picture is dimmed instead. */
@Composable
fun BrightnessPanel(value: Float, onChange: (Float) -> Unit, onDismiss: () -> Unit) {
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
    var size by remember { mutableStateOf(IntSize.Zero) }
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.35f)).tapToClose(onDismiss), contentAlignment = Alignment.CenterEnd) {
        Column(
            Modifier.padding(28.dp).width(tvDp(320.dp)).keepsFocus().clip(RoundedCornerShape(18.dp)).background(playerGlass).border(1.dp, playerEdge, RoundedCornerShape(18.dp))
                .swallowsTaps().padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                androidx.compose.foundation.Image(JbIcons.sun, null, Modifier.size(22.dp),
                    colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(Jb.text))
                Spacer(Modifier.width(10.dp))
                Text("Brightness", fontSize = tvSp(17f), fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                Text("${(value * 100).toInt()}%", color = Jb.textDim, fontSize = tvSp(14f))
            }
            Box(
                Modifier.fillMaxWidth().height(36.dp).onSizeChanged { size = it }
                    .focusRequester(first).focusable(interactionSource = source)
                    .onKeyEvent { e ->
                        if (e.type != KeyEventType.KeyDown) return@onKeyEvent false
                        when (e.key) {
                            Key.DirectionLeft -> { onChange((value - 0.05f).coerceIn(0.05f, 1f)); true }
                            Key.DirectionRight -> { onChange((value + 0.05f).coerceIn(0.05f, 1f)); true }
                            else -> false
                        }
                    }
                    .pointerInput(Unit) { detectTapGestures { o -> onChange((o.x / size.width).coerceIn(0.05f, 1f)) } }
                    .pointerInput(Unit) { detectHorizontalDragGestures { ch, _ -> onChange((ch.position.x / size.width).coerceIn(0.05f, 1f)) } },
                contentAlignment = Alignment.CenterStart,
            ) {
                Box(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)).background(Color.White.copy(alpha = 0.2f))) {
                    Box(Modifier.fillMaxHeight().fillMaxWidth(value).background(Color.White))
                }
                Box(Modifier.fillMaxWidth(value.coerceAtLeast(0.001f)), contentAlignment = Alignment.CenterEnd) {
                    Box(Modifier.size(if (focused) 24.dp else 20.dp).shadow(4.dp, CircleShape).clip(CircleShape).background(Color.White))
                }
            }
        }
    }
}

@Composable
fun TrackMenu(
    title: String,
    options: List<TrackChoice>,
    allowOff: Boolean,
    offSelected: Boolean,
    onPick: (TrackChoice?) -> Unit,
    onDismiss: () -> Unit,
    anchor: androidx.compose.ui.geometry.Rect? = null,   // the button that opened it: the menu opens next to it
    // subtitles only: their timing for this film, under the list (where people look when they're off)
    timingMs: Long = 0,
    onTiming: ((Long) -> Unit)? = null,
) {
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
    // the remote starts on what's chosen now
    val rows = (if (allowOff) listOf<TrackChoice?>(null) else emptyList()) + options
    val start = rows.indexOfFirst { it?.selected ?: offSelected }.coerceAtLeast(0)
    // as wide as its longest name (within bounds) and at most most of the screen tall, the list scrolling inside it
    val density = LocalDensity.current
    val screenH = with(density) { LocalWindowInfo.current.containerSize.height.toDp() }
    // never narrower than it has been: picking a track re-reads the list as the menu fades out, and the timing
    // line under it comes and goes with it, which made the menu jump thinner for a moment
    var widest by remember { mutableStateOf(0.dp) }
    MenuFrame(anchor, onDismiss) {
        Column(
            Modifier.width(IntrinsicSize.Max).widthIn(min = maxOf(menuDp(150.dp), widest), max = menuDp(260.dp)).heightIn(max = screenH * 0.72f)
                .onSizeChanged { with(density) { it.width.toDp() }.let { w -> if (w > widest) widest = w } }
                .clip(RoundedCornerShape(14.dp)).background(playerGlass).border(1.dp, playerEdge, RoundedCornerShape(14.dp))
                // a tap between the rows (a missed −) doesn't close the menu
                .pointerInput(Unit) { detectTapGestures {} }
                .verticalScroll(rememberScrollState()).padding(vertical = 6.dp),
        ) {
            MenuTitle(title)
            rows.forEachIndexed { i, c ->
                MenuRow(
                    label = c?.label ?: "Off",
                    selected = c?.selected ?: offSelected,
                    modifier = if (i == start) Modifier.focusRequester(first) else Modifier,
                ) { onPick(c) }
            }
            if (onTiming != null) {
                Box(Modifier.padding(horizontal = 14.dp, vertical = 5.dp).fillMaxWidth().height(1.dp).background(playerEdge))
                Text("Timing", fontSize = menuSp(11.5f), fontWeight = FontWeight.SemiBold, color = Jb.textDim,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 2.dp))
                Box(Modifier.padding(horizontal = 8.dp, vertical = 2.dp)) { SubTiming(timingMs, onTiming) }
            }
        }
    }
}

@Composable
fun MenuRow(label: String, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val tv = LocalIsTv.current
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val hovered by source.collectIsHoveredAsState()
    Row(
        modifier.fillMaxWidth().padding(horizontal = 4.dp).clip(RoundedCornerShape(8.dp))
            .background(if (focused || hovered) Jb.focus.copy(alpha = if (tv) 0.18f else 0.12f) else Color.Transparent)
            .focusRing(focused && tv, RoundedCornerShape(8.dp))
            .clickable(interactionSource = source, indication = null, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = if (tv) 6.dp else 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(menuDp(16.dp))) {
            if (selected) androidx.compose.foundation.Image(JbIcons.check, null, Modifier.size(menuDp(15.dp)),
                colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(Jb.accent))
        }
        Spacer(Modifier.width(8.dp))
        Text(label, color = if (selected) Jb.accent else if (focused) Jb.text else Jb.textDim, fontSize = menuSp(13f))
    }
}

/** A menu's small heading. */
@Composable
private fun MenuTitle(title: String) =
    Text(title, fontSize = menuSp(11.5f), fontWeight = FontWeight.SemiBold, color = Jb.textDim, modifier = Modifier.padding(horizontal = 14.dp, vertical = 5.dp))

const val SLEEP_MENU = 1000
const val VIEW_MENU = 1001
const val BRIGHT_MENU = 1002
const val SETTINGS_MENU = 1004   // 1003 is Find a line (PlayerExtras.kt)

@Composable
fun OptionMenu(title: String, options: List<String>, selected: Int, onPick: (Int) -> Unit, onDismiss: () -> Unit,
               anchor: androidx.compose.ui.geometry.Rect? = null) {
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
    MenuFrame(anchor, onDismiss) {
        Column(
            Modifier.widthIn(min = menuDp(170.dp), max = menuDp(280.dp))
                .clip(RoundedCornerShape(14.dp)).background(playerGlass).border(1.dp, playerEdge, RoundedCornerShape(14.dp))
                .verticalScroll(rememberScrollState()).padding(vertical = 6.dp),
        ) {
            MenuTitle(title)
            val start = selected.coerceIn(0, (options.size - 1).coerceAtLeast(0))
            options.forEachIndexed { i, o ->
                MenuRow(o, i == selected, if (i == start) Modifier.focusRequester(first) else Modifier) { onPick(i) }
            }
        }
    }
}


/** How the connection is doing, as a dot in the stats: keeping up, only just, or not at all. */
enum class NetworkHealth(val color: Color) { Good(Color(0xFF3DDC84)), Weak(Color(0xFFFFB547)), Bad(Color(0xFFFF4D4D)) }

/** Instead of error codes: the logo and one calm line. Network trouble fixes itself when the server is back. */
@Composable
fun PlaybackError(network: Boolean, onRetry: () -> Unit, onBack: () -> Unit, onConvert: (() -> Unit)? = null,
                  /** The film plays but this device can't draw its picture (the graphics, not the file). */
                  noPicture: Boolean = false) {
    val a by app.sykino.client.ui.endless(0.45f, 1f, androidx.compose.animation.core.infiniteRepeatable(
        tween(1800), androidx.compose.animation.core.RepeatMode.Reverse), still = 1f, label = "err")
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { delay(100); runCatching { focus.requestFocus() } }
    Box(Modifier.fillMaxSize().background(Jb.bg).pointerInput(Unit) { detectTapGestures { } }, contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier.padding(24.dp)) {
            androidx.compose.foundation.Image(org.jetbrains.compose.resources.painterResource(app.sykino.client.res.Res.drawable.logo),
                null, Modifier.size(84.dp))
            Text(if (network) "Network Error" else if (noPicture) "The picture can't be shown on this computer" else "This film can't be played", fontSize = 24.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.graphicsLayer { alpha = a })
            Text(when {
                network -> "Waiting for the connection to come back…"
                noPicture -> "The film itself is fine, but this computer's graphics can't draw it. Updating or installing its graphics driver usually fixes it."
                onConvert != null -> "This device can't play its picture format. The server can convert it so it plays."
                else -> "Try again, or pick another version on the film's page."
            },
                color = Jb.textDim, fontSize = 14.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(top = 8.dp)) {
                JbButton("Back", onBack)
                if (onConvert != null) JbButton("Let the server convert it", onConvert, primary = true, modifier = Modifier.focusRequester(focus))
                else JbButton("Try again", onRetry, primary = true, modifier = Modifier.focusRequester(focus))
            }
            if (!network) app.sykino.client.ui.ReportProblem("Player: can't be played", Modifier.widthIn(max = 440.dp).padding(top = 6.dp))
        }
    }
}

/** "Up next" for films of a collection; [countdown] once the film has ended. */
@Composable
fun UpNextCard(api: Jellyfin, next: Item, countdown: Int?, onPlay: () -> Unit, onCancel: () -> Unit) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { delay(100); runCatching { focus.requestFocus() } }
    Row(
        Modifier.widthIn(max = 420.dp).clip(RoundedCornerShape(18.dp)).background(playerGlass)
            .border(1.dp, playerEdge, RoundedCornerShape(18.dp)).padding(12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        api.wideImage(next, 360)?.let {
            coil3.compose.AsyncImage(it, null, Modifier.width(128.dp).aspectRatio(16f / 9f).clip(RoundedCornerShape(8.dp)),
                contentScale = androidx.compose.ui.layout.ContentScale.Crop)
        }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(if (countdown != null) "Up next in $countdown s" else "Up next", fontSize = 12.sp, color = Jb.textDim, fontWeight = FontWeight.SemiBold)
            Text(next.name, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PlayerButton(JbIcons.close, "Cancel", onCancel, label = "Cancel", size = 40.dp, iconSize = 14.dp)
                PlayerWhiteButton("Play", onPlay, Modifier.focusRequester(focus), icon = JbIcons.play)
            }
        }
    }
}


/** "4K", "1080p", "720p"… from a picture size. */
fun resolutionLabel(w: Int, h: Int): String = when {
    w >= 3200 || h >= 2000 -> "4K"
    w >= 1800 || h >= 1000 -> "1080p"
    w >= 1200 || h >= 700 -> "720p"
    h > 0 -> "${h}p"
    else -> "–"
}

/**
 * Playback stats, read at a glance: how it plays (direct or converted) at the top, then a small tile
 * per subject with the one thing that matters big ("4K", "HDR10", "5.1") and the rest quietly under
 * it. Pointing at a part (or tapping it) says under the tiles what it means, in a few plain words; a converted
 * part has a "?" and says why. With a TV's remote only the "?" ones are stops.
 */
@Composable
fun StatsCard(direct: Boolean, rows: List<Pair<String, String>>, modifier: Modifier = Modifier, help: Map<String, String> = emptyMap(),
              network: NetworkHealth? = null) {
    var open by remember { mutableStateOf<String?>(null) }
    var pointed by remember { mutableStateOf<String?>(null) }
    val tv = LocalIsTv.current
    val warm = Color(0xFFFFB547)
    // not "clickable": that would take the keyboard's focus from the player
    @Composable
    fun explains(label: String): Modifier {
        val source = remember { MutableInteractionSource() }
        val hovered by source.collectIsHoveredAsState()
        LaunchedEffect(hovered) { if (hovered) pointed = label else if (pointed == label) pointed = null }
        return Modifier.hoverable(source).pointerInput(label) { detectTapGestures { open = if (open == label) null else label } }
    }
    // taps anywhere on the card are its own: they never bring up the play controls underneath
    Box(modifier.pointerInput(Unit) { detectTapGestures { } }) {
        Column(
            Modifier.width(340.dp).shadow(16.dp, RoundedCornerShape(16.dp)).clip(RoundedCornerShape(16.dp))
                .background(Color(0xEB0E1015)).border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(16.dp))
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(Modifier.padding(start = 4.dp, end = 2.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Playback", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Jb.textDim, modifier = Modifier.weight(1f))
                val tone = if (direct) Color(0xFF3DDC84) else warm
                Row(Modifier.clip(RoundedCornerShape(50)).background(tone.copy(alpha = if ((pointed ?: open) == HOW) 0.26f else 0.14f))
                    .then(if (tv) Modifier else explains(HOW)).padding(horizontal = 9.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(6.dp).clip(CircleShape).background(tone))
                    Spacer(Modifier.width(6.dp))
                    Text(if (direct) "Direct play" else "Converted", fontSize = 11.5.sp, fontWeight = FontWeight.Medium, color = tone)
                }
            }
            rows.chunked(2).forEach { pair ->
                Row(Modifier.fillMaxWidth().height(androidx.compose.foundation.layout.IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    pair.forEach { (label, value) ->
                        val why = help[label]
                        val parts = value.split(" · ")
                        Column(
                            Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(10.dp))
                                .background(if ((pointed ?: open) != label) Color.White.copy(alpha = 0.04f) else if (why != null) warm.copy(alpha = 0.10f) else Color.White.copy(alpha = 0.09f))
                                .then(if (!tv) explains(label) else if (why != null) Modifier.clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                                    open = if (open == label) null else label } else Modifier)
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(statName(label), fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.6.sp, color = Jb.textFaint,
                                    modifier = Modifier.weight(1f), maxLines = 1)
                                if (label == "Network" && network != null) Box(Modifier.size(7.dp).clip(CircleShape).background(network.color))
                                if (why != null) Text("?", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = warm)
                            }
                            Text(parts.first(), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Jb.text, maxLines = 1,
                                overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
                            if (parts.size > 1) Text(parts.drop(1).joinToString(" · ") { app.sykino.client.ui.Words.tr(it) }, fontSize = 11.5.sp, lineHeight = 14.sp, color = Jb.textDim, maxLines = 2,
                                overflow = TextOverflow.Ellipsis)
                        }
                    }
                    if (pair.size == 1 && rows.size % 2 == 1 && rows.size > 1) Spacer(Modifier.weight(1f))
                }
            }
            val shown = pointed ?: open
            val said = when {
                shown == null -> null
                shown == HOW -> howItPlays(direct, soundOnly = "Audio" in help)
                else -> help[shown] ?: rows.firstOrNull { it.first == shown }?.let { statMeaning(it.first, it.second) }
            }
            // always two lines of room, so the card keeps its size while the mouse goes over it
            if (said != null || !tv) Text(said ?: "Point at or tap anything here to see what it means.", fontSize = 12.sp,
                color = if (said != null) Jb.text else Jb.textFaint, lineHeight = 16.sp, minLines = if (tv) 1 else 2, modifier = Modifier.padding(horizontal = 4.dp))
        }
    }
}

/** The "Direct play" or "Converted" at the top of the stats, as something to point at. */
private const val HOW = "How"

/** On the stats' sound: the film has Dolby Atmos, but this device can't play the part of it that comes from above. */
const val NO_ATMOS = "Atmos not possible here"

private fun howItPlays(direct: Boolean, soundOnly: Boolean) = when {
    direct -> "Your film plays exactly as it is, in full quality."
    soundOnly -> "The server changes only the sound, so this device can play it. The picture stays as it is."
    else -> "The server remakes the film so this device can play it. It can look a little less sharp."
}

/** What one of the stats means, short and without technical words. */
private fun statMeaning(label: String, value: String): String? = when (label) {
    "Video" -> "How sharp the picture is, how it's stored, and how many pictures it shows a second."
    "Range" -> when {
        "HDR base only" in value || "shown as HDR" in value -> "The film has Dolby Vision, but here you see its simpler HDR picture."
        value.startsWith("Dolby Vision") -> "The best kind of HDR: light and colours set scene by scene."
        value == "SDR" -> "Normal light and colours, without HDR."
        else -> "HDR: brighter lights and richer colours."
    }
    "Audio" -> when {
        NO_ATMOS in value -> "This film has Dolby Atmos, which adds sound from above. This device plays it as normal surround sound."
        "Atmos" in value && "soundbar" in value -> "The Atmos sound goes to your soundbar or receiver as it is."
        "Atmos" in value -> "Dolby Atmos: surround sound that also comes from above."
        else -> "The kind of sound, and how many speakers it's made for."
    }
    "Network" -> "How fast the film is coming in right now, and how much it needs on average."
    "Smooth" -> "Dropped: pictures that were skipped, best near 0. Buffered: seconds already loaded."
    "Graphics" -> "What draws the film. GPU means the graphics card does the work."
    else -> null
}

/** The stats' short names as people say them. */
private fun statName(label: String) = when (label) {
    "Range" -> "PICTURE"; "Audio" -> "SOUND"; "Network" -> "CONNECTION"; "Smooth" -> "SMOOTHNESS"; "Graphics" -> "DECODING"
    else -> label.uppercase()
}

/** Takes the width it's given without asking for more: long text wraps instead of widening its card. */
private object NoWidthOfItsOwn : androidx.compose.ui.layout.LayoutModifier {
    override fun androidx.compose.ui.layout.MeasureScope.measure(measurable: androidx.compose.ui.layout.Measurable, constraints: androidx.compose.ui.unit.Constraints) =
        measurable.measure(constraints).let { p -> layout(p.width, p.height) { p.place(0, 0) } }
    override fun androidx.compose.ui.layout.IntrinsicMeasureScope.minIntrinsicWidth(measurable: androidx.compose.ui.layout.IntrinsicMeasurable, height: Int) = 0
    override fun androidx.compose.ui.layout.IntrinsicMeasureScope.maxIntrinsicWidth(measurable: androidx.compose.ui.layout.IntrinsicMeasurable, height: Int) = 0
}

/** Android's names for formats, as people know them: "audio/mp4a-latm" -> "AAC". */
fun codecName(mime: String?): String? = when (val m = mime?.substringAfter('/')?.lowercase()) {
    null -> null
    "mp4a-latm", "aac" -> "AAC"
    "eac3", "eac3-joc" -> "Dolby Digital Plus"
    "ac3" -> "Dolby Digital"
    "true-hd" -> "Dolby TrueHD"
    "vnd.dts", "dts" -> "DTS"
    "vnd.dts.hd" -> "DTS-HD"
    "mpeg" -> "MP3"
    "raw" -> "PCM"
    "avc" -> "H.264"
    "hevc" -> "HEVC"
    "av01" -> "AV1"
    "x-vnd.on2.vp9" -> "VP9"
    "dolby-vision" -> "Dolby Vision"
    else -> m.uppercase()
}


/**
 * Where each menu's button is on screen, so the menu can open right next to it, and how to put the
 * remote's focus back on that button once its menu closes.
 */
object MenuAnchors {
    private val bounds = androidx.compose.runtime.mutableStateMapOf<Int, androidx.compose.ui.geometry.Rect>()
    private val focus = mutableMapOf<Int, FocusRequester>()
    operator fun get(menu: Int?): androidx.compose.ui.geometry.Rect? = menu?.let { bounds[it] }
    fun at(menu: Int): Modifier = Modifier.onGloballyPositioned { bounds[menu] = it.boundsInRoot() }
        .focusRequester(focus.getOrPut(menu) { FocusRequester() })
    /** The top of the progress bar: menus opened from the buttons under it sit right on top of it. */
    var barTop by androidx.compose.runtime.mutableStateOf<Float?>(null)
        private set
    fun bar(): Modifier = Modifier.onGloballyPositioned { barTop = it.boundsInRoot().top }
    /** Focus back on [menu]'s button; false when it isn't on screen. */
    fun refocus(menu: Int): Boolean = focus[menu]?.let { runCatching { it.requestFocus() }.isSuccess } ?: false
}

/** Sizes on a TV, seen from the sofa: about a third bigger than on a phone or PC. */
/** The player's menus stay compact: a TV gets them only a little bigger, so they never cover the film. */
private const val MENU_TV = 1.1f
@Composable
private fun menuDp(dp: androidx.compose.ui.unit.Dp): androidx.compose.ui.unit.Dp = if (LocalIsTv.current) dp * MENU_TV else dp
@Composable
private fun menuSp(sp: Float): androidx.compose.ui.unit.TextUnit = (if (LocalIsTv.current) sp * 1.08f else sp).sp
@Composable
internal fun tvDp(dp: androidx.compose.ui.unit.Dp): androidx.compose.ui.unit.Dp = if (LocalIsTv.current) dp * 1.3f else dp
@Composable
internal fun tvSp(sp: Float): androidx.compose.ui.unit.TextUnit = (if (LocalIsTv.current) sp * 1.22f else sp).sp

/** The remote's focus stays inside (a menu): it can't wander onto the buttons behind it; Back closes it. */
fun Modifier.keepsFocus(): Modifier = focusProperties { onExit = { cancelFocusChange() } }.focusGroup()

/** Taps here go no further (a popup's card), without making it a stop for the remote's focus. */
fun Modifier.swallowsTaps(): Modifier = pointerInput(Unit) { detectTapGestures {} }

/** A popup's dimmed backdrop: a tap closes it; never a stop for the remote's focus. */
fun Modifier.tapToClose(onDismiss: () -> Unit): Modifier = pointerInput(onDismiss) { detectTapGestures { onDismiss() } }

/**
 * The dimmed backdrop (a click on it closes the menu) and the menu, lined up with its button and
 * kept on screen: for the buttons under the progress bar, sitting right on top of the bar; for
 * other buttons, above them in the lower half of the screen and below them in the upper half;
 * without a button, at the right edge.
 */
@Composable
private fun MenuFrame(anchor: androidx.compose.ui.geometry.Rect?, onDismiss: () -> Unit, dim: Float = 0.3f, card: @Composable () -> Unit) {
    // fades in and settles from a touch smaller, out of its button
    val appear by app.sykino.client.ui.rememberAppear()
    // no press shade: the default one greys the whole screen for a moment as the menu closes
    val backdrop = Modifier.fillMaxSize().graphicsLayer { alpha = appear }.background(Color.Black.copy(alpha = dim)).tapToClose(onDismiss)
    val settle = Modifier.graphicsLayer { scaleX = 0.95f + 0.05f * appear; scaleY = scaleX }
    if (anchor == null) {
        Box(backdrop, contentAlignment = Alignment.CenterEnd) { Box(Modifier.padding(28.dp).then(settle).keepsFocus()) { card() } }
        return
    }
    androidx.compose.ui.layout.Layout(content = { Box(settle.keepsFocus()) { card() } }, modifier = backdrop) { measurables, c ->
        val gap = 8.dp.roundToPx()
        val edge = 12.dp.roundToPx()
        val bar = MenuAnchors.barTop?.takeIf { anchor.top >= it }
        val above = bar != null || anchor.center.y > c.maxHeight / 2f
        val base = (bar ?: anchor.top).toInt() - gap
        val room = if (above) base - edge else c.maxHeight - anchor.bottom.toInt() - gap - edge
        val p = measurables.first().measure(androidx.compose.ui.unit.Constraints(
            maxWidth = (c.maxWidth - 2 * edge).coerceAtLeast(0), maxHeight = room.coerceAtLeast(0)))
        layout(c.maxWidth, c.maxHeight) {
            val x = (anchor.center.x.toInt() - p.width / 2).coerceIn(edge, (c.maxWidth - p.width - edge).coerceAtLeast(edge))
            val y = if (above) base - p.height else anchor.bottom.toInt() + gap
            p.place(x, y)
        }
    }
}

/**
 * The player's own settings, on the film itself: subtitles, the picture, then skipping and sound,
 * each change showing straight away behind the panel. [volumeBoost]: the PC, which has its own volume;
 * [surround]: phones and TVs, which can send Dolby and DTS on to a soundbar; [filmPace]: screens that
 * can switch to the film's frame rate (phones and TVs).
 */
@Composable
fun PlayerSettingsPanel(settings: Settings, volumeBoost: Boolean, surround: Boolean, onDismiss: () -> Unit,
                        anchor: androidx.compose.ui.geometry.Rect? = null,
                        // subtitle timing for this film: + shows them later, - earlier; null hides it
                        subDelayMs: Long = 0, onSubDelay: ((Long) -> Unit)? = null, subDelayNote: String? = null,
                        filmPace: Boolean = false,
                        // phones and TVs: HDR as it is, without Dolby Vision, or converted to SDR
                        hdrModes: Boolean = false,
                        // a downloaded film plays the copy on this device: Clarity has nothing to change
                        clarityNote: String? = null,
                        // admins with Bazarr: fix the subtitles' timing, or translate them ([subLanguage]: theirs, two letters)
                        subTools: SubtitleTools? = null, subLanguage: String? = null,
                        onFixTiming: (() -> Unit)? = null, onTranslate: (() -> Unit)? = null,
                        startTab: Int = 0) {
    // the sound has a switch or so only, so it sits with the player's own settings, not in a tab of its own
    val tabs = listOf("Subtitles", "Picture", "Player")
    var tab by remember { mutableIntStateOf(startTab) }
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
    val skips = listOf(5, 10, 15, 20, 30)
    // a light dim only: the film stays in view, so each change shows on it
    MenuFrame(anchor, onDismiss, dim = 0.15f) {
        Column(
            Modifier.width(menuDp(290.dp)).shadow(16.dp, RoundedCornerShape(14.dp)).clip(RoundedCornerShape(14.dp))
                .background(playerGlass).border(1.dp, playerEdge, RoundedCornerShape(14.dp))
                // a click inside the panel doesn't reach the backdrop behind it
                .pointerInput(Unit) { detectTapGestures {} }
                .verticalScroll(rememberScrollState()).padding(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Segments(tabs, tab, { tab = it }, Modifier.weight(1f), first = first, pickOnFocus = true)
                Spacer(Modifier.width(4.dp))
                PlayerButton(JbIcons.close, "Close", onDismiss, size = menuDp(28.dp), iconSize = menuDp(13.dp))
            }
            // as tall as the tab showing, easing to the next one's height (it sits on the bar, so it grows upwards)
            Box(Modifier.animateContentSize(tween(200))) {
                val i = tab
                Column(Modifier.fillMaxWidth().padding(top = 2.dp)) {
                    when (tabs[i]) {
                        "Subtitles" -> {
                            PanelLine("Text size", "How big subtitles are. Drag, or press - and +") {
                                PanelSlider(settings.subPercent, app.sykino.client.data.SUB_MIN, app.sykino.client.data.SUB_MAX,
                                    app.sykino.client.data.SUB_STEP, 100, "${settings.subPercent} %", "Smaller subtitles", "Bigger subtitles") { settings.subPercent = it }
                            }
                            PanelLine("Position", "How high up the screen they sit") {
                                // below the usual place only as far as the subtitles showing can go: none when they're already on the edge
                                val room = SubtitleRoom.now
                                val lowest = if (room != null && room > 0.004f) app.sykino.client.data.LIFT_MIN else 0
                                val lift = settings.subLift.coerceAtLeast(lowest)
                                PanelSlider(lift, lowest, app.sykino.client.data.LIFT_MAX, app.sykino.client.data.LIFT_STEP, 0,
                                    when {
                                        lift <= app.sykino.client.data.LIFT_MIN -> "Bottom edge"
                                        lift < 0 -> "${(app.sykino.client.data.subDown(lift) * 100).toInt()} % of the way down"
                                        lift == 0 -> "Usual place"
                                        else -> "$lift % higher"
                                    },
                                    "Subtitles lower", "Subtitles higher") { settings.subLift = it }
                            }
                            PanelSwitch("Dark box behind text",
                                if (SubtitleRoom.pictures) "Not for these: they're pictures (from a Blu-ray or DVD) with their own outline" else "Easier to read on bright scenes",
                                settings.subBackground) { settings.subBackground = it }
                            if (onSubDelay != null) PanelLine("Timing", subDelayNote ?: "Lines too early or too late? Nudge them for this film") {
                                SubTiming(subDelayMs, onSubDelay)
                            }
                            if (subTools?.available == true) {
                                if (onFixTiming != null) PanelLine("Fix timing for me",
                                    "Bazarr listens to the film and lines the subtitles up with the speech. Takes a minute or two") {
                                    PanelAction(if (subTools.busy != null) "Working…" else "Fix it", subTools.busy == null, onFixTiming)
                                }
                                val to = subTools.wanted
                                if (onTranslate != null && to != null && subLanguage != to) PanelLine("Translate",
                                    "No ${app.sykino.client.data.SubtitleHelp.name(to, app.sykino.client.ui.Words.language.code)} subtitles? Bazarr sends these to its translator (Google Translate unless changed there) and keeps the copy next to the film") {
                                    PanelAction("Into ${app.sykino.client.data.SubtitleHelp.name(to, app.sykino.client.ui.Words.language.code)}", subTools.busy == null, onTranslate)
                                }
                                (subTools.busy ?: subTools.note)?.let {
                                    Text(it, fontSize = menuSp(10.5f), lineHeight = menuSp(14f),
                                        color = if (subTools.busy != null) Jb.focus else Jb.textDim, modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp))
                                }
                            }
                        }
                        "Picture" -> {
                            PanelLine("Clarity", clarityNote ?: "How sharp a picture the server sends. Lower for slow Wi-Fi") {
                                Segments(Settings.Clarity.entries.map { it.label }, settings.clarity.ordinal,
                                    { settings.clarity = Settings.Clarity.entries[it] })
                            }
                            if (filmPace) PanelSwitch("Film Pace", "The screen switches to the film's own frame rate, so pans glide",
                                settings.filmPace) { settings.filmPace = it }
                            if (hdrModes) PanelLine("HDR", "Colours too dark, green or washed out? Try another. Starts with the next film") {
                                Segments(Settings.Picture.entries.map { it.label }, settings.picture.ordinal,
                                    { settings.picture = Settings.Picture.entries[it] })
                            }
                        }
                        else -> {
                            PanelLine("Skip by", "How far the skip buttons and arrows jump") {
                                Segments(skips.map { "${it}s" }, skips.indexOf(settings.skipSeconds), { settings.skipSeconds = skips[it] })
                            }
                            PanelSwitch("Autoplay", "The next episode starts by itself when one ends. Off: the player stops at the end",
                                settings.autoplay) { settings.autoplay = it }
                            PanelSwitch("Hush", "Softens loud scenes and lifts voices, for late nights" +
                                if (surround) ". Not while surround goes to a soundbar" else "", settings.hush) { settings.hush = it }
                            if (volumeBoost) PanelSwitch("Volume above 100%", "For quiet films; very loud can sound distorted",
                                settings.volumeBoost) { settings.volumeBoost = it }
                            if (surround) PanelSwitch("Surround sound to soundbar",
                                "Sends Dolby and DTS straight to your soundbar; turn off if you hear nothing. Starts with the next film.",
                                settings.passthrough) { settings.passthrough = it }
                        }
                    }
                }
            }
        }
    }
}

/** − and + a quarter second at a time, what that means in words, and Reset. */
@Composable
internal fun SubTiming(ms: Long, set: (Long) -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(9.dp)).background(Color.White.copy(alpha = 0.06f)).padding(2.dp),
        verticalAlignment = Alignment.CenterVertically) {
        PlayerButton(JbIcons.minus, "Show subtitles earlier", { set(ms - 250) }, size = menuDp(28.dp), iconSize = menuDp(12.dp))
        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(subDelayLabel(ms), fontSize = menuSp(12.5f), fontWeight = FontWeight.SemiBold, color = Color.White)
            if (ms != 0L) ResetLink { set(0) }
        }
        PlayerButton(JbIcons.plus, "Show subtitles later", { set(ms + 250) }, size = menuDp(28.dp), iconSize = menuDp(12.dp))
    }
}

/**
 * A track to drag or tap between [lo] and [hi] in steps of [step], with [less] and [more] buttons either
 * side (what the remote uses) and [label] under it; [usual] is marked on the track and is what Reset goes back to.
 */
@Composable
internal fun PanelSlider(value: Int, lo: Int, hi: Int, step: Int, usual: Int, label: String, less: String, more: String, set: (Int) -> Unit) {
    val pick by androidx.compose.runtime.rememberUpdatedState(set)
    fun at(x: Float, w: Int) = lo + ((x / w).coerceIn(0f, 1f) * (hi - lo) / step).let { kotlin.math.round(it).toInt() } * step
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(9.dp)).background(Color.White.copy(alpha = 0.06f)).padding(2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            PlayerButton(JbIcons.minus, less, { set((value - step).coerceAtLeast(lo)) }, size = menuDp(28.dp), iconSize = menuDp(12.dp))
            androidx.compose.foundation.layout.BoxWithConstraints(Modifier.weight(1f).height(menuDp(28.dp)).padding(horizontal = 8.dp)
                .pointerInput(lo, hi) { detectTapGestures { pick(at(it.x, size.width)) } }
                .pointerInput(lo, hi) { detectHorizontalDragGestures { c, _ -> c.consume(); pick(at(c.position.x, size.width)) } },
                contentAlignment = Alignment.CenterStart) {
                val k = (value - lo).toFloat() / (hi - lo)
                val knob = menuDp(14.dp)
                Box(Modifier.fillMaxWidth().height(4.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.18f)))
                Box(Modifier.fillMaxWidth(k).height(4.dp).clip(CircleShape).background(Jb.focus))
                // where the usual one is
                if (usual > lo) Box(Modifier.offset(x = maxWidth * ((usual - lo).toFloat() / (hi - lo)) - 1.dp).size(2.dp, 10.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.35f)))
                Box(Modifier.offset(x = (maxWidth - knob) * k).size(knob).shadow(3.dp, CircleShape).clip(CircleShape).background(Color.White))
            }
            PlayerButton(JbIcons.plus, more, { set((value + step).coerceAtMost(hi)) }, size = menuDp(28.dp), iconSize = menuDp(12.dp))
        }
        Row(Modifier.fillMaxWidth().padding(bottom = 2.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            Text(label, fontSize = menuSp(12.5f), fontWeight = FontWeight.SemiBold, color = Color.White)
            if (value != usual) { Spacer(Modifier.width(6.dp)); ResetLink { set(usual) } }
        }
    }
}

/** Reset, small; lit with a ring when the remote is on it. */
@Composable
private fun ResetLink(onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val focused = source.collectIsFocusedAsState().value && LocalIsTv.current
    Text("Reset", fontSize = menuSp(10.5f), color = if (focused) Jb.text else Jb.textDim, modifier = Modifier.clip(RoundedCornerShape(50))
        .background(if (focused) Jb.focus.copy(alpha = 0.18f) else Color.Transparent)
        .focusRing(focused, RoundedCornerShape(50))
        .clickable(interactionSource = source, indication = null, onClick = onClick).padding(horizontal = 8.dp, vertical = 1.dp))
}

/** "On time", "0.5 s later", "1.25 s earlier". */
fun subDelayLabel(ms: Long): String = when {
    ms == 0L -> "On time"
    else -> "%s s %s".fmt(app.sykino.sys.decimals(kotlin.math.abs(ms) / 1000.0), if (ms > 0) "later" else "earlier")
}

/** A setting's name and hint with its choices under them. */
@Composable
internal fun PanelLine(title: String, hint: String, choices: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 6.dp)) {
        Text(title, fontSize = menuSp(12.5f), fontWeight = FontWeight.SemiBold, color = Jb.text)
        Text(hint, fontSize = menuSp(10.5f), lineHeight = menuSp(14f), color = Jb.textFaint, modifier = Modifier.padding(top = 1.dp, bottom = 5.dp))
        choices()
    }
}

/** One thing to do, as a wide pill; faint while it can't be pressed. */
@Composable
internal fun PanelAction(label: String, enabled: Boolean, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val focused = source.collectIsFocusedAsState().value && LocalIsTv.current
    val hovered by source.collectIsHoveredAsState()
    Box(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(9.dp))
            .background(if (!enabled) Color.White.copy(alpha = 0.04f) else if (focused || hovered) Jb.focus else Color.White.copy(alpha = 0.10f))
            .focusRing(focused, RoundedCornerShape(9.dp), color = Color(0xFF7A6A4E))
            .clickable(enabled = enabled, interactionSource = source, indication = null, onClick = onClick)
            .padding(vertical = menuDp(6.dp)),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, fontSize = menuSp(11.5f), fontWeight = FontWeight.Medium, maxLines = 1,
            color = if (!enabled) Jb.textFaint else if (focused || hovered) Color(0xFF0D0D0D) else Jb.text)
    }
}

/** An on / off setting: the whole line flips it. */
@Composable
internal fun PanelSwitch(title: String, hint: String, on: Boolean, set: (Boolean) -> Unit) {
    val source = remember { MutableInteractionSource() }
    val focused = source.collectIsFocusedAsState().value && LocalIsTv.current
    val hovered by source.collectIsHoveredAsState()
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(9.dp))
            .background(if (focused || hovered) Jb.focus.copy(alpha = 0.10f) else Color.Transparent)
            .focusRing(focused, RoundedCornerShape(9.dp))
            .clickable(interactionSource = source, indication = null) { set(!on) }
            .padding(horizontal = 4.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 10.dp)) {
            Text(title, fontSize = menuSp(12.5f), fontWeight = FontWeight.SemiBold, color = Jb.text)
            Text(hint, fontSize = menuSp(10.5f), lineHeight = menuSp(14f), color = Jb.textFaint, modifier = Modifier.padding(top = 1.dp))
        }
        // white when on, faint glass when off, the knob sliding across
        val knob by androidx.compose.animation.core.animateFloatAsState(if (on) 1f else 0f, tween(220), label = "knob")
        val track by androidx.compose.animation.animateColorAsState(
            if (on) Color.White else Color.White.copy(alpha = 0.16f), tween(220), label = "track")
        val k = if (LocalIsTv.current) MENU_TV else 1f
        Box(Modifier.size(34.dp * k, 20.dp * k).clip(RoundedCornerShape(50)).background(track)) {
            Box(Modifier.padding(3.dp * k).offset(x = 14.dp * k * knob).size(14.dp * k).clip(CircleShape)
                .background(if (on) Color(0xFF0D0D0D) else Color.White))
        }
    }
}

/** Choices side by side; the picked one turns white. */
@Composable
private fun Segments(options: List<String>, selected: Int, onPick: (Int) -> Unit, modifier: Modifier = Modifier, first: FocusRequester? = null,
                     /** Tabs: on a TV, moving onto one opens it (no extra OK press). */ pickOnFocus: Boolean = false) {
    val tv = LocalIsTv.current
    Row(modifier.fillMaxWidth().clip(RoundedCornerShape(9.dp)).background(Color.White.copy(alpha = 0.06f)).padding(2.dp)) {
        options.forEachIndexed { i, o ->
            val source = remember { MutableInteractionSource() }
            // focus shows only with a remote: on a PC the clicked one keeps focus
            val focused = source.collectIsFocusedAsState().value && LocalIsTv.current
            val hovered by source.collectIsHoveredAsState()
            val on = i == selected
            val fill by androidx.compose.animation.animateColorAsState(
                if (on) Jb.focus else if (focused || hovered) Jb.focus.copy(alpha = 0.16f) else Color.Transparent, tween(200), label = "seg")
            Box(
                Modifier.weight(1f).then(if (i == 0 && first != null) Modifier.focusRequester(first) else Modifier)
                    .clip(RoundedCornerShape(7.dp)).background(fill)
                    // the remote's ring: light champagne, or grey on the champagne of the picked one
                    .focusRing(focused, RoundedCornerShape(7.dp), color = if (on) Color(0xFF7A6A4E) else Jb.focus)
                    .then(if (pickOnFocus && tv) Modifier.onFocusChanged { if (it.isFocused && i != selected) onPick(i) } else Modifier)
                    .clickable(interactionSource = source, indication = null) { onPick(i) }
                    .padding(vertical = menuDp(5.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Text(o, fontSize = menuSp(11.5f), fontWeight = FontWeight.Medium, maxLines = 1,
                    color = if (on) Color(0xFF0D0D0D) else Jb.textDim)
            }
        }
    }
}

/**
 * The sleep timer: one plain list. Off, a few lengths that end before the film does, or the end of the
 * film; each shows the clock time it stops at, and one press sets it. A running timer sits above the
 * list, large, with a bar that empties as it runs (OK there just closes the menu). [onPick] gets
 * minutes: 0 is off, -1 the end of the film. [minutesLeft]: the running timer's, 0 when none;
 * [left]: how much of it is still to run, 1 to 0.
 */
@Composable
fun SleepMenu(isEpisode: Boolean, leftMs: Long, minutesLeft: Int, endOfFilm: Boolean, onPick: (Int) -> Unit, onDismiss: () -> Unit,
              anchor: androidx.compose.ui.geometry.Rect? = null, left: Float = 1f) {
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
    MenuFrame(anchor, onDismiss) {
        Column(
            Modifier.width(menuDp(240.dp)).clip(RoundedCornerShape(20.dp)).background(playerGlass).border(1.dp, playerEdge, RoundedCornerShape(20.dp))
                .verticalScroll(rememberScrollState()).padding(6.dp),
        ) {
            Row(Modifier.padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                androidx.compose.foundation.Image(JbIcons.moon, null, Modifier.size(menuDp(13.dp)),
                    colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(Jb.textDim))
                Text("Sleep timer", fontSize = menuSp(12f), fontWeight = FontWeight.SemiBold, color = Jb.textDim, modifier = Modifier.padding(start = 7.dp))
            }
            // the remote starts on what's set now
            if (minutesLeft > 0) SleepNow(minutesLeft, left, Modifier.focusRequester(first), onDismiss)
            val off = minutesLeft == 0 && !endOfFilm
            SleepRow("Off", null, off, if (off) Modifier.focusRequester(first) else Modifier) { onPick(0) }
            listOf(15, 30, 45, 60).filter { it * 60_000L < leftMs }.forEach { m ->
                SleepRow(sleepLength(m), sleepClock(m * 60_000L), false, Modifier) { onPick(m) }
            }
            Box(Modifier.padding(horizontal = 12.dp, vertical = 4.dp).fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = 0.07f)))
            SleepRow(if (isEpisode) "End of this episode" else "End of this film", sleepClock(leftMs), endOfFilm,
                if (endOfFilm) Modifier.focusRequester(first) else Modifier) { onPick(-1) }
        }
    }
}

/** The running timer: its minutes large, the time it stops at, and a bar of what's still to run. */
@Composable
private fun SleepNow(minutes: Int, left: Float, modifier: Modifier, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val ring = source.collectIsFocusedAsState().value && LocalIsTv.current
    val bar by androidx.compose.animation.core.animateFloatAsState(left.coerceIn(0f, 1f), tween(600), label = "sleepBar")
    Column(
        modifier.fillMaxWidth().padding(bottom = 6.dp).clip(RoundedCornerShape(14.dp)).background(Color.White.copy(alpha = 0.08f))
            .focusRing(ring, RoundedCornerShape(14.dp))
            .clickable(interactionSource = source, indication = null, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text("$minutes", fontSize = menuSp(24f), fontWeight = FontWeight.SemiBold, color = Color.White, lineHeight = menuSp(26f))
            Text(" min left", fontSize = menuSp(12.5f), color = Jb.textDim, modifier = Modifier.padding(bottom = 3.dp).weight(1f))
            sleepClock(minutes * 60_000L)?.let {
                Text("until $it", fontSize = menuSp(11.5f), color = Jb.textFaint, modifier = Modifier.padding(bottom = 3.dp))
            }
        }
        Box(Modifier.padding(top = 8.dp).fillMaxWidth().height(menuDp(4.dp)).clip(RoundedCornerShape(50)).background(Color.White.copy(alpha = 0.12f))) {
            Box(Modifier.fillMaxHeight().fillMaxWidth(bar).clip(RoundedCornerShape(50)).background(Color.White))
        }
    }
}

/** One of the sleep timer's choices: a soft pill, white when it's the one set, the stop time at the far end. */
@Composable
private fun SleepRow(label: String, time: String?, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val tv = LocalIsTv.current
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val hovered by source.collectIsHoveredAsState()
    val fill by androidx.compose.animation.animateColorAsState(when {
        selected -> Color.White.copy(alpha = 0.14f)
        focused || hovered -> Jb.focus.copy(alpha = if (tv) 0.14f else 0.09f)
        else -> Color.Transparent
    }, tween(180), label = "sleepRow")
    Row(
        modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(fill)
            .focusRing(focused && tv, RoundedCornerShape(12.dp))
            .clickable(interactionSource = source, indication = null, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = menuDp(8.dp)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, fontSize = menuSp(13f), maxLines = 1, modifier = Modifier.weight(1f),
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected || focused || hovered) Color.White else Jb.textDim)
        if (selected) androidx.compose.foundation.Image(JbIcons.check, null, Modifier.padding(start = 10.dp).size(menuDp(13.dp)),
            colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(Color.White))
        else if (time != null) Text(time, fontSize = menuSp(11.5f), color = Jb.textFaint, maxLines = 1, modifier = Modifier.padding(start = 10.dp))
    }
}

/** "15 minutes", "1 hour", "2 hours". */
fun sleepLength(minutes: Int): String = when {
    minutes < 60 -> "$minutes minutes"
    minutes == 60 -> "1 hour"
    minutes % 60 == 0 -> "${minutes / 60} hours"
    else -> "$minutes minutes"
}

/** The clock time [ms] from now, "23:40"; null when unknown or a day or more away. */
fun sleepClock(ms: Long, now: kotlinx.datetime.LocalTime = kotlinx.datetime.LocalTime.now()): String? =
    if (ms in 0 until 24 * 3_600_000L) now.plusSeconds(ms / 1000).format("HH:mm") else null

/** How far into the sleep timer's last minute we are: 0 until then, rising to 1 as it runs out. */
fun sleepFade(leftMs: Long): Float = if (leftMs in 0..60_000) 1f - leftMs / 60_000f else 0f

/**
 * The sleep timer's sound, 1 (as set) to 0: over the last three minutes it eases down a little, hardly
 * noticeable (to 90%), then in the last ten seconds it fades all the way to silence, so nobody is
 * woken by the film stopping.
 */
fun sleepVolume(leftMs: Long): Float = when {
    leftMs < 0 || leftMs >= 180_000 -> 1f
    leftMs >= 10_000 -> 0.9f + 0.1f * (leftMs - 10_000) / 170_000f
    else -> 0.9f * leftMs / 10_000f
}

/**
 * The sleep timer's last minute: the picture fades towards black (the sound eases down from three
 * minutes before, see [sleepVolume]) as it runs out, with a card counting down and Keep watching. When it runs
 * out the player closes, the place saved, as if Back had been pressed.
 */
@Composable
fun SleepCountdown(leftMs: Long, onKeep: () -> Unit, modifier: Modifier = Modifier) {
    val veil by androidx.compose.animation.core.animateFloatAsState(sleepFade(leftMs) * 0.92f, tween(900), label = "veil")
    Box(modifier.fillMaxSize()) {
        if (veil > 0.001f) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = veil)))
        AnimatedVisibility(leftMs in 1..60_000,
            enter = fadeIn(tween(500)) + androidx.compose.animation.slideInVertically(tween(500)) { -it / 2 },
            exit = fadeOut(tween(400)), modifier = Modifier.align(Alignment.TopCenter).padding(top = 24.dp)) {
            val keep = remember { FocusRequester() }
            val tv = LocalIsTv.current
            // on a TV the remote is the card's until it's answered: it starts on Keep watching (OK keeps watching),
            // can't leave the card, and comes straight back if anything else takes it
            var inside by remember { mutableStateOf(false) }
            if (tv) LaunchedEffect(Unit) {
                while (true) {
                    if (!inside) runCatching { keep.requestFocus() }
                    delay(300)
                }
            }
            Row(
                (if (tv) Modifier.onFocusChanged { inside = it.hasFocus }.keepsFocus() else Modifier)
                    .clip(RoundedCornerShape(22.dp)).background(playerGlass).border(1.dp, playerEdge, RoundedCornerShape(22.dp))
                    .padding(start = 14.dp, end = 12.dp, top = 12.dp, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                // a ring that empties with the minute, the moon inside it
                val ring by androidx.compose.animation.core.animateFloatAsState((leftMs / 60_000f).coerceIn(0f, 1f), tween(300), label = "ring")
                Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
                    androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
                        val w = 3.dp.toPx()
                        drawCircle(Color.White.copy(alpha = 0.14f), style = androidx.compose.ui.graphics.drawscope.Stroke(w))
                        drawArc(Color.White, -90f, 360f * ring, false, style = androidx.compose.ui.graphics.drawscope.Stroke(w,
                            cap = androidx.compose.ui.graphics.StrokeCap.Round))
                    }
                    androidx.compose.foundation.Image(JbIcons.moon, null, Modifier.size(18.dp),
                        colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(Color.White))
                }
                Column {
                    Text("Sleep timer", fontSize = 12.sp, color = Jb.textDim)
                    val s = ((leftMs + 999) / 1000).toInt()
                    Text("Stopping in ${s / 60}:${"%02d".fmt(s % 60)}", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                }
                PlayerWhiteButton("Keep watching", onKeep, Modifier.focusRequester(keep))
            }
        }
    }
}

/**
 * Loading and connection trouble: the logo, its beam sweeping, in a champagne ring where the play / pause
 * button sits (the same size, in the same spot, so it takes the button's place while the film loads), with
 * a line under it saying what's going on. Drawn over the controls; taps go through to the button below.
 * It waits a moment before showing, so a quick seek doesn't flash it, and a short hiccup shows the logo
 * alone. [starting]: the film hasn't begun yet; [slow]: the connection can't keep up; [offline]: it
 * dropped, and the film waits to carry on by itself. [modifier] should fill the player.
 */
@Composable
fun BufferingIndicator(visible: Boolean, modifier: Modifier = Modifier, starting: Boolean = false, slow: Boolean = false,
                       offline: Boolean = false, words: Boolean = true) {
    var shown by remember { mutableStateOf(false) }
    var long by remember { mutableStateOf(false) }      // a second and a half: worth a word
    var longer by remember { mutableStateOf(false) }    // four seconds: the connection is the trouble
    LaunchedEffect(visible) {
        // starting: there at once, in the play button's place (a short wait only for a moment's loading mid-film)
        if (visible) { if (!starting) delay(250); shown = true; delay(1250); long = true; delay(2500); longer = true }
        else { shown = false; long = false; longer = false }
    }
    val note = if (!words) null else bufferingNote(starting = starting, long = long, slow = slow || longer, offline = offline)
    // the middle play button's size (see Controls)
    val large = LocalPlatform.current.let { it.isTv || it.isPc }
    val disc = if (large) 68.dp else 56.dp
    Box(modifier) {
        AnimatedVisibility(shown, enter = fadeIn(tween(300)) + androidx.compose.animation.scaleIn(tween(300), initialScale = 0.9f),
            exit = fadeOut(tween(220)),
            // the disc's middle where the play button's is: a little below the centre of the player
            modifier = Modifier.layout { m, c ->
                val p = m.measure(c.copy(minWidth = 0, minHeight = 0))
                layout(c.maxWidth, c.maxHeight) {
                    p.place((c.maxWidth - p.width) / 2, (c.maxHeight / 2 + 16.dp.roundToPx() - disc.roundToPx() / 2).coerceAtLeast(0))
                }
            }) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                // a thin champagne ring round the logo
                Box(Modifier.size(disc).shadow(10.dp, CircleShape).clip(CircleShape).background(Jb.accent), contentAlignment = Alignment.Center) {
                    app.sykino.client.ui.LogoLoader(disc * 0.88f, Modifier.clip(CircleShape), dim = offline)
                }
                androidx.compose.animation.AnimatedContent(note, label = "note",
                    transitionSpec = { (fadeIn(tween(400)) + androidx.compose.animation.slideInVertically(tween(400)) { it / 3 }) togetherWith fadeOut(tween(250)) }) { n ->
                    // a soft shadow keeps the words readable over bright pictures
                    val shade = androidx.compose.ui.text.TextStyle(shadow = androidx.compose.ui.graphics.Shadow(
                        Color.Black.copy(alpha = 0.55f), androidx.compose.ui.geometry.Offset(0f, 1f), blurRadius = 8f))
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(top = if (n != null) 14.dp else 0.dp).widthIn(max = 280.dp)) {
                        if (n != null) {
                            Text(n.first, fontSize = tvSp(14f), fontWeight = FontWeight.SemiBold, color = Color.White,
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center, style = shade)
                            if (n.second != null) Text(n.second!!, fontSize = tvSp(11.5f), lineHeight = tvSp(15.5f), color = Color.White.copy(alpha = 0.8f),
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.padding(top = 3.dp), style = shade)
                        }
                    }
                }
            }
        }
    }
}

/** What the loader says, a heading and a calmer line under it; null while it's only a short wait. */
fun bufferingNote(starting: Boolean, long: Boolean, slow: Boolean, offline: Boolean): Pair<String, String?>? = when {
    offline -> "Connection lost" to "Waiting for it to come back. The film carries on right where it stopped."
    slow -> "Your connection is slow" to "Hang tight, the film will carry on by itself."
    starting && long -> "Getting your film ready" to null
    long -> "Just a moment" to null
    else -> null
}

/**
 * The player's lock: while it's on, taps, keys and Back do nothing (a child can't stop or skip the
 * film); only holding the lock (or OK / Enter / L) for [UNLOCK_MS] opens it again, or closing the app.
 */
class PlayerLock {
    var locked by mutableStateOf(false)
    /** an unlock hold is going on */
    var holding by mutableStateOf(false)
    /** bumped by any tap or key while locked: the badge shows for a moment */
    var poked by androidx.compose.runtime.mutableIntStateOf(0)

    fun lock() { locked = true; holding = false; poked++ }

    /** A key went down while locked: the unlock keys start the hold (repeats of a held key don't). */
    fun keyDown(unlockKey: Boolean) { poked++; if (unlockKey && !holding) holding = true }
    fun keyUp() { holding = false }

    companion object { const val UNLOCK_MS = 1500 }
}

/** While locked: catches every touch and shows the lock, its ring filling as it's held. */
@Composable
fun LockLayer(lock: PlayerLock, modifier: Modifier = Modifier) {
    if (!lock.locked) return
    var badge by remember { mutableStateOf(true) }
    LaunchedEffect(lock.poked, lock.holding) { badge = true; if (!lock.holding) { delay(2500); badge = false } }
    val hold = remember { androidx.compose.animation.core.Animatable(0f) }
    LaunchedEffect(lock.holding) {
        if (lock.holding) {
            hold.animateTo(1f, tween(PlayerLock.UNLOCK_MS, easing = androidx.compose.animation.core.LinearEasing))
            lock.locked = false; lock.holding = false
        } else hold.animateTo(0f, tween(200))
    }
    var layer by remember { mutableStateOf<androidx.compose.ui.layout.LayoutCoordinates?>(null) }
    var icon by remember { mutableStateOf<androidx.compose.ui.layout.LayoutCoordinates?>(null) }
    Box(
        modifier.fillMaxSize().onGloballyPositioned { layer = it }
            // every touch stops here; one on the lock (while it shows) starts the hold
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    down.consume()
                    val target = icon?.takeIf { it.isAttached }?.let { i -> layer?.localBoundingBoxOf(i) }
                    val onLock = badge && target?.inflate(24.dp.toPx())?.contains(down.position) == true
                    lock.poked++
                    if (onLock) lock.holding = true
                    do {
                        val e = awaitPointerEvent()
                        e.changes.forEach { it.consume() }
                    } while (e.changes.any { it.pressed })
                    lock.holding = false
                }
            },
    ) {
        AnimatedVisibility(badge, enter = fadeIn(tween(200)), exit = fadeOut(tween(500)), modifier = Modifier.align(Alignment.Center)) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.size(72.dp).onGloballyPositioned { icon = it }.clip(CircleShape).background(playerGlass), contentAlignment = Alignment.Center) {
                    androidx.compose.foundation.Canvas(Modifier.fillMaxSize().padding(4.dp)) {
                        val w = 3.dp.toPx()
                        drawCircle(Color.White.copy(alpha = 0.14f), style = androidx.compose.ui.graphics.drawscope.Stroke(w))
                        if (hold.value > 0f) drawArc(Color.White, -90f, 360f * hold.value, false,
                            style = androidx.compose.ui.graphics.drawscope.Stroke(w, cap = androidx.compose.ui.graphics.StrokeCap.Round))
                    }
                    androidx.compose.foundation.Image(JbIcons.lock, "Locked", Modifier.size(26.dp),
                        colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(Color.White))
                }
                val words = when {
                    LocalIsTv.current -> "Hold OK to unlock"
                    LocalPlatform.current.isPc -> "Hold the lock, Enter or L to unlock"
                    else -> "Hold the lock to unlock"
                }
                // a soft shadow under the words, so they read on a bright scene
                val shade = androidx.compose.ui.text.TextStyle(shadow = androidx.compose.ui.graphics.Shadow(Color.Black.copy(alpha = 0.7f), blurRadius = 10f))
                Text("Locked", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = Color.White, style = shade, modifier = Modifier.padding(top = 12.dp))
                Text(words, fontSize = 13.sp, color = Color.White.copy(alpha = 0.85f), style = shade, modifier = Modifier.padding(top = 2.dp))
            }
        }
    }
}

