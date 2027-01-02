// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.ui

import app.sykino.sys.nowMs
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import app.sykino.client.ui.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import app.sykino.client.data.automationKeys
import androidx.compose.runtime.getValue
import androidx.compose.animation.core.animateFloat
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.boundsInParent
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.layout.layout
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val tabs = listOf(Section.Home, Section.Movies, Section.Shows, Section.Franchises)
/** The tabs there's something on: without the server, those that show this device's downloads. */
@Composable
private fun openTabs() = if (onlyDownloads()) tabs - Section.Franchises else tabs

/** Sizes for the screen it's on: a phone, a TV (seen from the sofa), a PC window or something in between. */
private class BarSizes(val phone: Boolean, val tv: Boolean, val wide: Boolean, val modern: Boolean = false) {
    /** A PC window: the face is big. */
    val pc = !phone && !tv
    /** A PC or TV: search is the last tab, next to Franchises; a phone has it beside the face. */
    val searchTab = !phone
    val logo = when { modern -> 48.dp; wide -> 48.dp; tv -> 46.dp; phone -> 36.dp; else -> 42.dp }
    val face = when { modern -> 56.dp; wide -> 84.dp; tv -> 50.dp; phone -> 38.dp; else -> 72.dp }
    /** How far the logo and face sit below the words' middle on a PC, so they're level with the words and their gold line together. */
    val level = if (pc && !modern) 6.dp else 0.dp
    val text = when { wide || tv -> 17.sp; phone -> 14.sp; else -> 15.sp }
    val icon = when { wide || tv -> 22.dp; phone -> 19.dp; else -> 20.dp }
    val word = when { wide -> 21.sp; tv -> 20.sp; phone -> 18.sp; else -> 19.sp }
    /** Side padding of the glass pill's icons and words: tighter on a phone, so the whole pill fits its width. */
    val pillIcon = when { wide -> 18.dp; phone -> 8.dp; else -> 14.dp }
    val pillWord = when { wide -> 20.dp; phone -> 8.dp; else -> 16.dp }
    /** The pill's height: a little taller than a phone's logo, an easy thumb target. */
    val pill = if (phone) 42.dp else logo
}

/** Room for the logo, a centred pill of tabs and the round buttons on one line. */
@Composable
private fun isModern() = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() } >= 820.dp

@Composable
private fun isWide() = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() } >= 1000.dp && !LocalIsTv.current

/** How far down pages start, so they begin under the bar. */
@Composable
fun barSpace(compact: Boolean): Dp = (if (compact) 110.dp else 100.dp) + barExtra(compact)

/** The extra room the bar would need with its tabs on a line of their own; none now that a phone's fit beside search and the face. */
@Composable
fun barExtra(compact: Boolean): Dp = 0.dp

private val barShade = Baked { drawRect(Brush.verticalGradient(0f to Color.Black.copy(alpha = 0.42f), 1f to Color.Transparent)) }
private val barSolid = Baked { drawRect(Brush.verticalGradient(0f to Jb.bg, 0.82f to Jb.bg, 1f to Color.Transparent)) }

/** Top bar for home and browse pages: logo, sections and the profile face. */
@Composable
fun NavBar(current: Section, solid: () -> Float, compact: Boolean, gutter: Dp, onSection: (Section) -> Unit,
           onSettings: () -> Unit, onLogout: () -> Unit, page: FocusRequester? = null, faceDown: FocusRequester? = null,
           reachable: () -> Boolean = { true },
           /** what the page draws under the bar, for the bar's see-through blur (null: plain dark glass) */
           haze: dev.chrisbanes.haze.HazeState? = null,
           /** the logo: a fresh look at the page (Home's rows, Continue watching included); null: just the logo */
           onLogo: (suspend () -> Unit)? = null,
           /** the tab of the page you're on, pressed again: back to the page's top (null: it opens the tab as any other) */
           onTop: (() -> Unit)? = null) {
    var open by remember { mutableStateOf(false) }
    val pick: (Section) -> Unit = { t -> if (t == current && onTop != null) onTop() else onSection(t) }
    // the logo's fresh look: its beam sweeps while it runs, and pressing it again meanwhile starts no second one
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    val logo: (() -> Unit)? = onLogo?.let { fresh -> {
        if (!busy) { busy = true; scope.launch { try { fresh() } finally { busy = false } } }
    } }
    val tv = LocalIsTv.current
    val s = BarSizes(compact, tv, isWide(), modern = !compact && isModern())
    // Down on the remote goes back to where it was on the page; set on every button of the bar itself, as a
    // scrolling row of tabs would otherwise keep it from the tabs inside
    val down = if (page != null) Modifier.focusProperties { this.down = page } else Modifier
    val profile: @Composable (Frame) -> Unit = { frame ->
        ProfileButton(open, { open = !open }, onSettings, onLogout, s.face, frame) { open = false }
    }
    androidx.compose.runtime.CompositionLocalProvider(LocalBarDown provides page, LocalBarReachable provides reachable) {
    Column(
        Modifier.fillMaxWidth()
            // read while drawing, so the page scrolling only repaints the bar instead of rebuilding the page
            .drawBehind {
                // a soft shade from the top keeps the words readable over a bright picture; the page colour comes in
                // under the bar as the page scrolls (both painted once, see [Baked])
                if (haze == null) drawBaked(barShade)
                drawBaked(barSolid, alpha = solid())
            }
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
            .padding(horizontal = gutter).padding(top = if (s.wide) 18.dp else if (tv) 14.dp else 4.dp, bottom = 22.dp),
    ) {
        Underline(current, s, down, pick, profile, faceDown ?: page, haze, logo, busy)
    }
    }
}

/**
 * Whether the remote may go up into the bar: only once the page is scrolled to its top (Up from a row further
 * down goes to the row above it, never straight to the bar over it).
 */
internal val LocalBarReachable = androidx.compose.runtime.compositionLocalOf<() -> Boolean> { { true } }

/** Where Down goes from the bar's buttons: the page under it. */
internal val LocalBarDown = androidx.compose.runtime.compositionLocalOf<FocusRequester?> { null }

/** Plain tab words; the one you're on has a glowing gold line under it. Face in a brand ring. */
@Composable
private fun Underline(current: Section, s: BarSizes, down: Modifier, onSection: (Section) -> Unit, profile: @Composable (Frame) -> Unit,
                      faceDown: FocusRequester?, haze: dev.chrisbanes.haze.HazeState?, onLogo: (() -> Unit)?, busy: Boolean) {
    // Jeva-style: the tabs in one glass pill, the open one filled in the brand colour
    @Composable fun Pill(modifier: Modifier) {
        // one gold pill for the whole bar: it slides from the tab you were on to the new one
        val places = remember { androidx.compose.runtime.mutableStateMapOf<Section, androidx.compose.ui.geometry.Rect>() }
        val mark = slidingMark(places[current])
        // a tab's words turn dark once the pill is under them
        fun on(t: Section) = covered(mark(), places[t])
        Row(
            modifier.height(s.pill).glassPill(haze).padding(4.dp)
                .drawBehind { mark()?.let { m -> drawRoundRect(Jb.accent, m.topLeft, m.size, androidx.compose.ui.geometry.CornerRadius(m.height / 2)) } },
            // a phone's pill spans the bar, its buttons spread evenly across it (so it fits any phone's width)
            horizontalArrangement = if (s.phone) Arrangement.SpaceBetween else Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            openTabs().forEach { t ->
                Box(Modifier.onPlaced { places[t] = it.boundsInParent() }) {
                    // Home is a word like the other tabs
                    BarItem({ onSection(t) }, tab = t, current = current) { lit ->
                        Text(t.label, fontSize = s.text, maxLines = 1, fontWeight = if (t == current) FontWeight.Bold else FontWeight.Medium,
                            color = if (on(t)) Jb.onAccent else ink(if (lit) Color.White else pillInk),
                            // a faint shadow under the words keeps them clear over the brightest picture
                            style = androidx.compose.material3.LocalTextStyle.current.copy(shadow = if (on(t)) null else
                                androidx.compose.ui.graphics.Shadow(Color.Black.copy(alpha = 0.55f), androidx.compose.ui.geometry.Offset(0f, 1f), 4f)),
                            modifier = Modifier.padding(horizontal = s.pillWord, vertical = 9.dp))
                    }
                }
            }
            // search is the last of the tabs, as before, an icon as tall as the words
            if (!onlyDownloads()) Box(Modifier.onPlaced { places[Section.Search] = it.boundsInParent() }) {
                BarItem({ onSection(Section.Search) }, hint = "Search") { lit ->
                    val icon = with(LocalDensity.current) { s.text.toDp() } * 1.25f
                    Box(Modifier.padding(horizontal = s.pillIcon, vertical = 9.dp).height(icon), contentAlignment = Alignment.Center) {
                        Image(JbIcons.search, "Search", Modifier.size(icon), colorFilter = ColorFilter.tint(if (on(Section.Search)) Jb.onAccent else ink(if (lit) Color.White else pillInk)))
                    }
                }
            }
            // a fine divider, then the gear: the profile and settings menu (it was the face at the bar's end)
            Box(Modifier.padding(horizontal = 4.dp).width(1.dp).height(18.dp).background(Brush.verticalGradient(
                listOf(Color.White.copy(alpha = 0f), Color.White.copy(alpha = 0.16f), Color.White.copy(alpha = 0f)))))
            Box(Modifier.then(if (faceDown != null) Modifier.focusProperties { this.down = faceDown } else Modifier)) {
                profile(Frame.Gear)
            }
        }
    }
    @Composable fun Words(modifier: Modifier) {
        // one gold line for the whole bar, hanging under the open tab: it slides from the tab you were on to the new one
        val places = remember { androidx.compose.runtime.mutableStateMapOf<Section, androidx.compose.ui.geometry.Rect>() }
        val mark = slidingMark(places[current])
        Row(modifier.drawBehind { mark()?.let { goldLineUnder(it) } }, horizontalArrangement = Arrangement.spacedBy(if (s.phone) 16.dp else 28.dp)) {
            openTabs().forEach { t ->
                Box(Modifier.onPlaced { places[t] = it.boundsInParent() }) {
                    BarItem({ onSection(t) }, tab = t, current = current, spread = 14.dp) { lit ->
                        // the gold line hangs under the word without taking room, so the words sit on the logo's centre line
                        Text(t.label, fontSize = s.text, maxLines = 1, fontWeight = if (t == current) FontWeight.Bold else FontWeight.Medium,
                            color = ink(if (t == current || lit) Jb.text else Jb.textDim),
                            modifier = Modifier.padding(vertical = 6.dp))
                    }
                }
            }
            // on a PC or TV, search is the last tab: an icon as tall as the words
            if (s.searchTab && !onlyDownloads()) Box(Modifier.onPlaced { places[Section.Search] = it.boundsInParent() }) {
                BarItem({ onSection(Section.Search) }, hint = "Search", spread = 14.dp) { lit ->
                    val on = current == Section.Search
                    val icon = with(LocalDensity.current) { s.text.toDp() } * 1.3f
                    Box(contentAlignment = Alignment.Center) {
                        // an empty line of words gives it the words' height, so the gold line hangs where theirs does
                        Text("", fontSize = s.text, maxLines = 1, modifier = Modifier.width(icon).padding(vertical = 6.dp))
                        // lifted onto the middle of the capitals (the words' own middle is lower, room left for tails)
                        Image(JbIcons.search, "Search", Modifier.offset(y = (-1.5).dp).size(icon), colorFilter = ColorFilter.tint(ink(if (on || lit) Jb.text else Jb.textDim)))
                    }
                }
            }
        }
    }
    // the bar's buttons each send Down to the page themselves; the face sends it to [faceDown] (Home's watch party)
    if (s.modern) Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        // the logo: a fresh look at the page (Continue watching and the rest)
        BarLogo(s, Modifier.align(Alignment.CenterStart), onLogo, busy)
        // the tabs' pill sits at the right, an admin's bell just before it
        Row(Modifier.align(Alignment.CenterEnd), verticalAlignment = Alignment.CenterVertically) {
            NotificationsButton(s)
            Pill(Modifier)
        }
    } else if (s.phone) Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        // a phone: the PC's glass pill (tabs, search, the gear) across the bar, with no logo for want of room
        // the bell (only when there is something to read) hangs just under the gear, outside the row, so the pill
        // keeps the bar's whole width and the bar keeps its height
        Pill(Modifier.fillMaxWidth())
        Box(Modifier.align(Alignment.TopEnd).offset(x = (-3).dp, y = s.pill + 6.dp).wrapContentSize(unbounded = true)) { NotificationsButton(s) }
    } else Row(verticalAlignment = Alignment.CenterVertically) {
        // a PC window too narrow for the pill: the logo, the tabs as words, the face
        run {
            BarLogo(s, Modifier.offset(y = s.level), onLogo, busy)
            Words(Modifier.padding(start = if (s.wide) 40.dp else 28.dp))
            Spacer(Modifier.weight(1f))
        }
        if (!s.searchTab && !onlyDownloads()) {
            SearchButton(current, s, onSection)
            Spacer(Modifier.width(6.dp))
        }
        NotificationsButton(s)
        // the big PC face hangs past the bar's line of words rather than making it taller
        Box(Modifier.offset(y = s.level).height(s.logo).wrapContentHeight(unbounded = true)
            .then(if (faceDown != null) Modifier.focusProperties { this.down = faceDown } else Modifier)) { profile(Frame.Gear) }
    }
}

/** The tabs fade out at an edge they run on past (a narrow phone), instead of being cut off there. */
private fun Modifier.fadeEdges(scroll: androidx.compose.foundation.ScrollState): Modifier =
    // the fade's layer cuts off whatever is drawn outside it, and the open tab's gold line hangs below the words:
    // the layer reaches 12 dp further up and down than the room the tabs take in the bar
    layout { m, c ->
        val e = 12.dp.roundToPx()
        val p = m.measure(c.copy(maxHeight = if (c.hasBoundedHeight) c.maxHeight + 2 * e else c.maxHeight))
        layout(p.width, (p.height - 2 * e).coerceAtLeast(0)) { p.place(0, -e) }
    }.graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }.drawWithContent {
        drawContent()
        val w = 28.dp.toPx()
        if (scroll.canScrollForward) drawRect(Brush.horizontalGradient(0f to Color.Transparent, 1f to Color.Black, startX = size.width - w, endX = size.width),
            blendMode = androidx.compose.ui.graphics.BlendMode.DstOut)
        if (scroll.canScrollBackward) drawRect(Brush.horizontalGradient(0f to Color.Black, 1f to Color.Transparent, startX = 0f, endX = w),
            blendMode = androidx.compose.ui.graphics.BlendMode.DstOut)
    }.padding(vertical = 12.dp)

/** How far the remote's white pill has come in on this bar item (0 to 1); its words and icons turn dark with it. */
private val LocalBarFocus = androidx.compose.runtime.compositionLocalOf { 0f }
private val barInk = Color(0xFF0B0B0E)
/** The glass pill's tab words: near white, so they read over a bright picture too. */
private val pillInk = Color.White.copy(alpha = 0.88f)

/** [c], turning dark as the remote's white pill comes in behind it. */
@Composable
private fun ink(c: Color): Color = androidx.compose.ui.graphics.lerp(c, barInk, LocalBarFocus.current)

/**
 * The tab the remote just switched to. Every page has its own bar, so the new page's bar puts the
 * remote back on that tab (and Home doesn't pull it down to the first poster).
 */
internal object BarRemote {
    private var tab: Section? = null
    private var at = 0L
    fun switched(t: Section) { tab = t; at = nowMs() }
    /** True for a moment after the remote switched to [t] from the bar. */
    fun wants(t: Section) = tab == t && nowMs() - at < 2000
}

/**
 * Something in the bar you can press: the remote lands on it as a white pill with dark words, the mouse gets a hint.
 * Moving over a [tab] only lights it up; OK opens its page, and the remote stays on that tab in the new page's bar.
 */
@Composable
private fun BarItem(onClick: () -> Unit, hint: String? = null, tab: Section? = null, current: Section? = null,
                    spread: Dp = 0.dp, content: @Composable (lit: Boolean) -> Unit) {
    val source = remember { MutableInteractionSource() }
    val lit by source.collectIsHighlightedAsState()
    val focused by source.collectIsFocusedAsState()
    val isTv = LocalIsTv.current
    val h = rememberHint()
    val page = LocalBarDown.current
    val reachable = LocalBarReachable.current
    val follows = isTv && tab != null && tab != Section.Search
    // the page just opened from this tab: the remote stays on it, and its pill is already there,
    // so it doesn't blink out and grow back while the new page takes over
    val fromBar = remember { follows && tab == current && BarRemote.wants(tab!!) }
    var arriving by remember { mutableStateOf(fromBar) }
    // the tab OK was pressed on keeps its pill while its page gives way to the new one
    var leaving by remember { mutableStateOf(false) }
    // Home stays built under the page it opened: back on top, the tab pressed then is just a tab again
    val onTop = LocalPageOnTop.current
    LaunchedEffect(onTop) { if (onTop) leaving = false }
    if (fromBar) LaunchedEffect(focused) { if (focused) arriving = false else { kotlinx.coroutines.delay(1200); arriving = false } }
    val back = rememberStartFocus(fromBar)
    val press = { if (follows && tab != current) { BarRemote.switched(tab!!); leaving = true }; onClick() }
    val shown = isTv && (focused || arriving || leaving)
    val k by androidx.compose.animation.core.animateFloatAsState(if (shown) 1f else 0f,
        androidx.compose.animation.core.tween(200, easing = androidx.compose.animation.core.CubicBezierEasing(0.2f, 0.8f, 0.3f, 1f)), label = "fill")
    Box(
        Modifier.then(if (follows) Modifier.startFocus(back) else Modifier)
            .hint(h).focusGrow(shown, 0.06f)
            // [spread] reaches the light out past bare words, which have no room of their own around them
            .drawBehind {
                val x = spread.toPx()
                if (k > 0f) drawRoundRect(Color.White.copy(alpha = k), androidx.compose.ui.geometry.Offset(-x, 0f), androidx.compose.ui.geometry.Size(size.width + 2 * x, size.height),
                    androidx.compose.ui.geometry.CornerRadius(size.height / 2))
            }
            // only the TV remote moves focus here; a click or tap mustn't leave an outline. Down: the page
            .then(if (isTv) Modifier.focusProperties { if (page != null) down = page; canFocus = reachable() || focused } else Modifier.focusProperties { canFocus = false })
            .hoverable(source).clickable(interactionSource = source, indication = null, onClick = press),
    ) {
        androidx.compose.runtime.CompositionLocalProvider(LocalBarFocus provides k) { content(lit) }
        if (hint != null) HintBubble(h, hint)
    }
}

/** The logo, just the logo (its beam says how the connection is, see [SignalLogo]), as tall as the lit pill of Home or Search (their icon plus the pill's padding above and below). */
@Composable
private fun BarLogo(s: BarSizes, modifier: Modifier = Modifier, onClick: (() -> Unit)?, busy: Boolean = false) {
    val size = (with(LocalDensity.current) { s.text.toDp() } * 1.25f + 18.dp) * 1.3f
    Box(modifier.focusProperties { canFocus = false }.then(if (onClick != null) Modifier.clickableQuiet(onClick) else Modifier)) {
        // while the page loads fresh, the beam sweeps as it does wherever Sykino is loading
        if (busy) LogoLoader(size, dim = Signal.now != Signal.Good) else SignalLogo(size)
    }
}

/**
 * The bar's pill as frosted glass: what's under it shows through blurred (when the page shares its drawing in
 * [haze]), a dark see-through tint over that, a fine light edge and a soft shadow under it.
 */
@Composable
private fun Modifier.glassPill(haze: dev.chrisbanes.haze.HazeState?): Modifier {
    val shape = RoundedCornerShape(50)
    return this.shadow(18.dp, shape, ambientColor = Color.Black.copy(alpha = 0.3f), spotColor = Color.Black.copy(alpha = 0.3f))
        .clip(shape)
        // dark enough that its words read over a white picture too
        .then(if (haze != null) Modifier.hazeBlurGlass(haze, tint = Color(0xFF0E0E10).copy(alpha = 0.58f)) else Modifier.background(Color(0xFF0E0E10).copy(alpha = 0.7f)))
        .border(1.dp, Color.White.copy(alpha = 0.07f), shape)
        // a hairline of light along the top edge
        .drawBehind { drawLine(Color.White.copy(alpha = 0.07f), androidx.compose.ui.geometry.Offset(size.height / 2, 0.5f),
            androidx.compose.ui.geometry.Offset(size.width - size.height / 2, 0.5f), 1.dp.toPx()) }
}

/** The open tab's glowing gold line, hanging just under [tab] (its place in the bar) without taking room. */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.goldLineUnder(tab: androidx.compose.ui.geometry.Rect) {
    val top = tab.bottom + 5.dp.toPx()
    val h = 3.dp.toPx()
    // a soft glow, then the line
    drawRoundRect(Jb.gold.copy(alpha = 0.28f), androidx.compose.ui.geometry.Offset(tab.left - 2.dp.toPx(), top - 2.dp.toPx()),
        androidx.compose.ui.geometry.Size(tab.width + 4.dp.toPx(), h + 4.dp.toPx()), androidx.compose.ui.geometry.CornerRadius(h + 2.dp.toPx()))
    drawRoundRect(Jb.logoGradient, androidx.compose.ui.geometry.Offset(tab.left, top), androidx.compose.ui.geometry.Size(tab.width, h),
        androidx.compose.ui.geometry.CornerRadius(h / 2))
}

/** Where the open tab's mark was last, in whichever page's bar: the next page's bar slides it on from there. */
private object BarSlide { var last: androidx.compose.ui.geometry.Rect? = null }

/**
 * The open tab's mark, sliding: each page has its own bar, so a new one starts the mark where the last bar left it
 * and glides it to [target] (the open tab's place), stretching a little on the way. Read while drawing.
 */
@Composable
private fun slidingMark(target: androidx.compose.ui.geometry.Rect?): () -> androidx.compose.ui.geometry.Rect? {
    val perf = LocalPerformance.current
    val move = remember { androidx.compose.animation.core.Animatable(1f) }
    var from by remember { mutableStateOf<androidx.compose.ui.geometry.Rect?>(null) }
    var to by remember { mutableStateOf<androidx.compose.ui.geometry.Rect?>(null) }
    LaunchedEffect(target) {
        val t = target ?: return@LaunchedEffect
        // mid-slide: on from where it is now
        val now = to?.let { end -> from?.let { androidx.compose.ui.geometry.lerp(it, end, move.value) } ?: end }
        val start = now ?: BarSlide.last ?: t
        from = start; to = t
        BarSlide.last = t
        if (perf || start == t) { move.snapTo(1f); return@LaunchedEffect }
        move.snapTo(0f)
        move.animateTo(1f, androidx.compose.animation.core.tween(420, easing = androidx.compose.animation.core.CubicBezierEasing(0.25f, 0.9f, 0.25f, 1f)))
    }
    return {
        val end = to
        val start = from
        if (end == null) null
        else if (start == null) end
        else {
            val k = move.value
            val r = androidx.compose.ui.geometry.lerp(start, end, k)
            // the front runs a little ahead of the back, so it stretches as it goes and settles at the end
            val ahead = (1f - k) * k * 0.6f
            val goingRight = end.left >= start.left
            val left = if (goingRight) r.left else r.left - (start.left - end.left) * ahead
            val right = if (goingRight) r.right + (end.right - start.right).coerceAtLeast(end.left - start.left) * ahead else r.right
            androidx.compose.ui.geometry.Rect(left, r.top, right, r.bottom)
        }
    }
}

/** Most of [tab] lies under [mark]. */
private fun covered(mark: androidx.compose.ui.geometry.Rect?, tab: androidx.compose.ui.geometry.Rect?): Boolean {
    if (mark == null || tab == null || tab.width <= 0f) return false
    return (minOf(mark.right, tab.right) - maxOf(mark.left, tab.left)) / tab.width > 0.5f
}

/** "sykino", "sy" in the beam's gold. */
@Composable
fun Wordmark(size: TextUnit) = Text(
    sykinoName(),
    fontSize = size, fontWeight = FontWeight.Bold, letterSpacing = (-0.3).sp, maxLines = 1,
)

/** Search, beside the profile face; lit up while you're searching. */
@Composable
private fun SearchButton(current: Section, s: BarSizes, onSection: (Section) -> Unit) {
    BarItem({ onSection(Section.Search) }, hint = "Search") { lit ->
        Box(Modifier.size(s.icon + 18.dp).clip(CircleShape)
            .background(if (current == Section.Search) Color.White.copy(alpha = 0.16f) else if (s.modern) Color.Black.copy(alpha = 0.4f) else Color.Transparent)
            .then(if (s.modern) Modifier.border(1.dp, Color.White.copy(alpha = 0.1f), CircleShape) else Modifier),
            contentAlignment = Alignment.Center) {
            Image(JbIcons.search, "Search", Modifier.size(s.icon), colorFilter = ColorFilter.tint(ink(if (lit || current == Section.Search) Jb.text else Jb.text.copy(alpha = 0.85f))))
        }
    }
}

/** Fix on the health light: Free up space for the drive, else Automation's Health page. */
private fun healthFix(light: app.sykino.client.data.HealthLight.Light, openAdmin: () -> Unit) {
    app.sykino.client.data.HealthLight.asking = false
    when (light.fix) {
        app.sykino.client.data.HealthLight.Fix.FreeUp -> app.sykino.client.data.HealthLight.freeUp = true
        app.sykino.client.data.HealthLight.Fix.Sources -> { AdminStart.tab = 5; AdminStart.automationTab = "Sources"; openAdmin() }
        else -> { AdminStart.tab = 5; AdminStart.automationTab = "Health"; openAdmin() }
    }
}

/** The health dot's sentence and Fix, over the whole screen; drawn at the app's root so the bar's row doesn't squeeze it. */
@Composable
fun HealthAsk() {
    val light = app.sykino.client.data.HealthLight.now
    val sentence = light?.sentence
    val asking = app.sykino.client.data.HealthLight.asking
    val api = LocalApi.current
    // tapped: looked at once more first, so what it says is how things are now; all fine again, it just goes
    var checking by remember { mutableStateOf(false) }
    LaunchedEffect(asking) {
        if (!asking || api == null) return@LaunchedEffect
        checking = true
        runCatching { api.automationKeys() }.getOrNull()?.let { keys ->
            val board = app.sykino.client.data.Board(keys)
            val now = app.sykino.client.data.HealthLight.of(PcSwitch.settling(board.health()), app.sykino.client.data.HealthLight.disk, board.hasSources())
            app.sykino.client.data.HealthLight.checked(now)
            if (now.level == app.sykino.client.data.HealthLight.Level.Green) app.sykino.client.data.HealthLight.asking = false
        }
        checking = false
    }
    if (!asking || light == null || sentence == null) return
    val open = LocalOpenAdmin.current
    RailDialog(sentence, "Fix", busy = checking, detail = if (checking) "Checking again…" else null,
        onConfirm = { if (!checking) healthFix(light, open) }, onDismiss = { app.sykino.client.data.HealthLight.asking = false })
}

/**
 * A bell left of the face, only while there's something to know (what they were told: a request ready or approved,
 * new episodes; and for admins requests waiting for a yes, something wrong with the automation; see
 * [app.sykino.client.data.Inbox]), with how many are unread on its corner. It opens the list:
 * each one opens where it's dealt with, or is cleared with its ×; Mark all read and Clear all at the top.
 */
@Composable
private fun NotificationsButton(s: BarSizes) {
    val api = LocalApi.current ?: return
    val platform = app.sykino.client.LocalPlatform.current
    val prefs = remember { platform.prefs("inbox") }
    val owner = "${api.session.serverId}|${api.session.userId}"
    val waiting = rememberWaitingRequests()
    val health = app.sykino.client.data.HealthLight.now
    @Suppress("UNUSED_VARIABLE") val changed = app.sykino.client.data.Inbox.version   // a read or clear shows at once
    val notes = app.sykino.client.data.Inbox.notes(prefs, owner, waiting, health)
    var open by remember { mutableStateOf(false) }
    if (notes.isEmpty()) { open = false; return }
    val unread = notes.count { it.unread }
    val openAdmin = LocalOpenAdmin.current
    Box {
        BarItem({ open = !open }, hint = "Notifications") { lit ->
            Box(Modifier.size(s.icon + 18.dp)) {
                Box(Modifier.matchParentSize().clip(CircleShape)
                    .background(if (s.modern || s.phone) Color.Black.copy(alpha = 0.4f) else Color.Transparent)
                    .then(if (s.modern || s.phone) Modifier.border(1.dp, Color.White.copy(alpha = 0.1f), CircleShape) else Modifier),
                    contentAlignment = Alignment.Center) {
                    Image(JbIcons.bell, "Notifications", Modifier.size(s.icon), colorFilter = ColorFilter.tint(ink(if (lit || open) Jb.text else Jb.text.copy(alpha = 0.85f))))
                }
                // how many are unread, in a small gold dot on the bell's corner (none once they're all read)
                if (unread > 0) Box(Modifier.align(Alignment.TopEnd).offset(x = 2.dp, y = (-2).dp).size(18.dp).clip(CircleShape).background(Color(0xFFE8C27E)),
                    contentAlignment = Alignment.Center) {
                    Text(if (unread > 9) "9+" else "$unread", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = Color(0xFF16120A))
                }
            }
        }
        DropDown(open, { open = false }, s.icon + 26.dp) {
            Inbox(notes,
                onOpen = { n ->
                    app.sykino.client.data.Inbox.read(prefs, owner, n); open = false
                    when (n.kind) {
                        app.sykino.client.data.Inbox.Kind.Requests -> { AdminStart.tab = 5; openAdmin() }
                        // something reported in a watch party's chat: everyone's profiles
                        app.sykino.client.data.Inbox.Kind.Report -> { AdminStart.tab = 1; openAdmin() }
                        // its sentence and Fix, looked at once more first (see HealthAsk)
                        app.sykino.client.data.Inbox.Kind.Health -> app.sykino.client.data.HealthLight.asking = true
                        // a film, show or episode they were told of: its page (see SykinoApp)
                        // one kept before its link carried the name: the name from its sentence, in case the id went stale
                        app.sykino.client.data.Inbox.Kind.Ready, app.sykino.client.data.Inbox.Kind.Approved, app.sykino.client.data.Inbox.Kind.Episodes -> n.open?.let { o ->
                            Arrivals.open = if (o.startsWith(app.sykino.client.data.Inbox.Find.PREFIX)) o
                                else app.sykino.client.data.Inbox.Find.of(null, app.sykino.client.data.Inbox.Find.titleIn(n.text), o)
                        }
                        else -> n.open?.let { Arrivals.open = it }
                    }
                },
                onClear = { n -> app.sykino.client.data.Inbox.clear(prefs, owner, n) },
                onReadAll = { notes.forEach { app.sykino.client.data.Inbox.read(prefs, owner, it) } },
                onClearAll = { notes.forEach { app.sykino.client.data.Inbox.clear(prefs, owner, it) }; open = false })
        }
    }
    Spacer(Modifier.width(14.dp))
}

/** The bell's list: a heading with Mark all read and Clear all, then each notification (unread ones bright, with a dot). */
@Composable
internal fun Inbox(notes: List<app.sykino.client.data.Inbox.Note>, onOpen: (app.sykino.client.data.Inbox.Note) -> Unit,
                  onClear: (app.sykino.client.data.Inbox.Note) -> Unit, onReadAll: () -> Unit, onClearAll: () -> Unit) {
    val first = rememberStartFocus()
    Column(Modifier.widthIn(min = 280.dp, max = 380.dp)) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Notifications", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Jb.text, modifier = Modifier.weight(1f))
            if (notes.any { it.unread }) InboxAction("Mark all read", onReadAll)
            InboxAction("Clear all", onClearAll)
        }
        // up to forty kept ones: the list scrolls rather than running off the screen
        Column(Modifier.heightIn(max = 460.dp).verticalScroll(androidx.compose.foundation.rememberScrollState())) {
            notes.forEachIndexed { i, n -> InboxLine(n, if (i == 0) Modifier.startFocus(first) else Modifier, { onOpen(n) }, { onClear(n) }) }
        }
    }
}

@Composable
private fun InboxAction(label: String, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val lit by source.collectIsHighlightedAsState()
    Text(label, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = if (lit) Jb.text else Jb.accent, maxLines = 1,
        modifier = Modifier.clip(RoundedCornerShape(50)).background(if (lit) Color.White.copy(alpha = 0.1f) else Color.Transparent)
            .hoverable(source).clickable(interactionSource = source, indication = null, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 7.dp))
}

@Composable
private fun InboxLine(n: app.sykino.client.data.Inbox.Note, modifier: Modifier, onOpen: () -> Unit, onClear: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val lit by source.collectIsHighlightedAsState()
    val color = when {
        n.kind == app.sykino.client.data.Inbox.Kind.Requests -> Jb.accent
        n.red -> Color(0xFFFF4D4D)
        else -> Color(0xFFFFB547)
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp).clip(RoundedCornerShape(12.dp))
        .background(if (lit) Color.White.copy(alpha = 0.08f) else Color.Transparent), verticalAlignment = Alignment.CenterVertically) {
        Row(modifier.weight(1f).hoverable(source).clickable(interactionSource = source, indication = null, onClick = onOpen)
            .padding(start = 10.dp, top = 11.dp, bottom = 11.dp), verticalAlignment = Alignment.CenterVertically) {
            if (n.poster != null) Box(Modifier.size(width = 26.dp, height = 39.dp).clip(RoundedCornerShape(4.dp)).background(Color.White.copy(alpha = 0.06f))) {
                coil3.compose.AsyncImage(n.poster, null, Modifier.matchParentSize(), contentScale = androidx.compose.ui.layout.ContentScale.Crop)
            } else Image(if (n.kind == app.sykino.client.data.Inbox.Kind.Health) JbIcons.gear else JbIcons.bell, null, Modifier.size(18.dp),
                colorFilter = ColorFilter.tint(color))
            Column(Modifier.weight(1f).padding(start = 12.dp, end = 8.dp)) {
                Text(n.text, fontSize = 14.sp, lineHeight = 18.sp, color = if (n.unread) Jb.text else Jb.textDim,
                    fontWeight = if (n.unread) FontWeight.SemiBold else FontWeight.Normal)
                if (n.at > 0) Text(agoWords(n.at), fontSize = 11.sp, color = Jb.textDim)
            }
            // unread: a small gold dot
            if (n.unread) Box(Modifier.size(7.dp).clip(CircleShape).background(Jb.accent))
        }
        val x = remember { MutableInteractionSource() }
        val xLit by x.collectIsHighlightedAsState()
        Box(Modifier.padding(4.dp).size(34.dp).clip(CircleShape).background(if (xLit) Color.White.copy(alpha = 0.12f) else Color.Transparent)
            .hoverable(x).clickable(interactionSource = x, indication = null, onClick = onClear), contentAlignment = Alignment.Center) {
            Image(JbIcons.close, "Clear", Modifier.size(14.dp), colorFilter = ColorFilter.tint(if (xLit) Jb.text else Jb.textDim))
        }
    }
}

/** "Just now", "12 min ago", "3 h ago", "Yesterday", "4 days ago". */
internal fun agoWords(at: Long, now: Long = nowMs()): String {
    val min = (now - at).coerceAtLeast(0) / 60_000
    return when {
        min < 1 -> "Just now"
        min < 60 -> "$min min ago"
        min < 24 * 60 -> "${min / 60} h ago"
        min < 48 * 60 -> "Yesterday"
        else -> "${min / (24 * 60)} days ago"
    }
}

/** What goes around the profile face. */
enum class Frame { None, Ring, Gear }
