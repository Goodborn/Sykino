// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.ui

import app.sykino.sys.nanoTime
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import kotlinx.coroutines.launch
import androidx.compose.foundation.gestures.stopScroll
import androidx.compose.ui.composed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.background
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.runtime.Composable
import androidx.compose.animation.core.animateFloat
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.DecayAnimationSpec
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.foundation.gestures.FlingBehavior
import androidx.compose.foundation.gestures.ScrollScope
import androidx.compose.foundation.gestures.ScrollableDefaults
import kotlin.math.abs
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import org.jetbrains.compose.resources.Font
import app.sykino.client.res.Res
import app.sykino.client.res.inter
import app.sykino.client.LocalPlatform
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.dp
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle

/** The Sykino look, shared with the v1 web theme. */
object Jb {
    // black and champagne, like the website
    val bg = Color(0xFF0A0A0C)
    val bgDeep = Color(0xFF050506)
    val surface = Color(0xFF141417)
    val surfaceHi = Color(0xFF1C1C21)
    val line = Color(0xFF27272E)
    val text = Color(0xFFF4F1EA)
    val textDim = Color(0xFFB0AEB6)
    val textFaint = Color(0xFF706E78)
    val accent = Color(0xFFE8C27E)
    /** What the remote or mouse is on: a light, faded champagne (rings, and the fill of a lit button). */
    val focus = Color(0xFFF3DEB4)
    /** Words and icons on the champagne accent: a warm near-black. */
    val onAccent = Color(0xFF15110A)
    /** The logo's two colours: the projector's warm light and its blue lens. */
    val gold = Color(0xFFFFC65C)
    val lens = Color(0xFF4A6CF0)
    val danger = Color(0xFFFF6B7D)

    /** The beam: warm white into gold into amber. */
    val logoGradient = Brush.linearGradient(listOf(Color(0xFFFFE7A8), gold, Color(0xFFFFA63D)))
    val pageGradient = Brush.verticalGradient(listOf(Color(0xFF121215), bgDeep))
    /** Cards on settings-type pages: a faint glass fill with a champagne edge. */
    val cardFill = Brush.verticalGradient(listOf(Color(0x16FFFFFF), Color(0x07FFFFFF)))
    val cardBorder = Brush.linearGradient(listOf(accent.copy(alpha = 0.45f), accent.copy(alpha = 0.14f), Color(0x10FFFFFF)))

    @Composable
    private fun inter(weight: Int) = Font(
        Res.font.inter,
        FontWeight(weight),
        variationSettings = FontVariation.Settings(FontVariation.weight(weight)),
    )

    /** Inter (variable weight), bundled with the app. */
    val font: FontFamily
        @Composable get() = FontFamily(inter(400), inter(500), inter(600), inter(700))
}

val LocalIsTv = compositionLocalOf { false }

/** App-wide things the top bar needs everywhere. */
val LocalSettings = compositionLocalOf<app.sykino.client.data.Settings?> { null }
val LocalApi = compositionLocalOf<app.sykino.client.data.Jellyfin?> { null }
val LocalOpenProfile = compositionLocalOf<() -> Unit> { {} }
val LocalOpenAbout = compositionLocalOf<() -> Unit> { {} }
val LocalOpenAdmin = compositionLocalOf<() -> Unit> { {} }
/** Back to the Home page from any page deeper than one step; null when Back already goes there. */
val LocalGoHome = compositionLocalOf<(() -> Unit)?> { null }
val LocalOpenDownloads = compositionLocalOf<() -> Unit> { {} }
val LocalOpenPlaylists = compositionLocalOf<() -> Unit> { {} }
val LocalOpenHistory = compositionLocalOf<() -> Unit> { {} }

/** Show names under posters (Settings). */
val LocalShowTitles = compositionLocalOf { false }

/**
 * Performance mode (Beautify off): everything that moves on its own holds still, pictures and
 * pages change at once, and the glows and moving backdrops are left out, for slower TVs and phones.
 */
val LocalPerformance = compositionLocalOf { false }

/**
 * A never-ending animation from [from] to [to]; in performance mode it holds at [still] with no clock
 * running at all, so nothing is redrawn for it.
 */
@Composable
fun endless(from: Float, to: Float, spec: androidx.compose.animation.core.InfiniteRepeatableSpec<Float>, still: Float = from,
            label: String = "endless"): androidx.compose.runtime.State<Float> =
    // also held on a page under another one: it isn't seen, and its clock would keep the app drawing every frame
    if (LocalPerformance.current || !LocalPageOnTop.current) androidx.compose.runtime.rememberUpdatedState(still)
    else androidx.compose.animation.core.rememberInfiniteTransition(label).animateFloat(from, to, spec, label)

/**
 * A never-ending animation that runs while [active] and its page is on top (also in performance mode: it shows that
 * something is happening, a spinner say); otherwise it holds at [still] with no clock running.
 */
@Composable
fun endlessWhile(active: Boolean, from: Float, to: Float, spec: androidx.compose.animation.core.InfiniteRepeatableSpec<Float>,
                 still: Float = from, label: String = "endless"): androidx.compose.runtime.State<Float> =
    if (!active || !LocalPageOnTop.current) androidx.compose.runtime.rememberUpdatedState(still)
    else androidx.compose.animation.core.rememberInfiniteTransition(label).animateFloat(from, to, spec, label)

/** [spec] as it is, or at once in performance mode. */
@Composable
fun <T> motion(spec: androidx.compose.animation.core.FiniteAnimationSpec<T>): androidx.compose.animation.core.FiniteAnimationSpec<T> =
    if (LocalPerformance.current) androidx.compose.animation.core.snap() else spec

/**
 * The page is on its way out (the next one is fading in over it): its own never-ending animations can
 * hold still, so it isn't painted again underneath on every frame of the move.
 */
val LocalPageLeaving = compositionLocalOf { false }

/**
 * The page is the one on top. The pages under it stay built (so Back shows them at once, see SykinoApp) but aren't
 * seen: they don't answer Back, and their timed work (the banner turning, asking the server) waits until they're back.
 */
val LocalPageOnTop = compositionLocalOf { true }

/**
 * The same as [LocalPageOnTop], as one value a page keeps: read when something happens (a poster losing the remote
 * as a film opens over its page) rather than while building, so nothing is built again when it changes.
 */
val LocalPageTop = androidx.compose.runtime.staticCompositionLocalOf<androidx.compose.runtime.State<Boolean>> { androidx.compose.runtime.mutableStateOf(true) }

/** Flings glide further and ease out (off in performance mode). */
@Composable
fun rememberGlide(): FlingBehavior {
    val perf = LocalPerformance.current
    val default = ScrollableDefaults.flingBehavior()
    return remember(perf) { if (perf) default else Glide(exponentialDecay(frictionMultiplier = 0.7f)) }
}

private class Glide(private val decay: DecayAnimationSpec<Float>) : FlingBehavior {
    override suspend fun ScrollScope.performFling(initialVelocity: Float): Float {
        if (abs(initialVelocity) < 1f) return initialVelocity
        var left = initialVelocity
        var last = 0f
        AnimationState(0f, initialVelocity).animateDecay(decay) {
            val delta = value - last
            val used = scrollBy(delta)
            last = value
            left = velocity
            if (abs(delta - used) > 0.5f) cancelAnimation()   // hit the end of the list
            // too slow to see: stop here, otherwise the next tap only stops the list instead of opening a film
            if (abs(velocity) < 120f) { left = 0f; cancelAnimation() }
        }
        return left
    }
}

/**
 * A row's fling that always comes to rest on a poster's edge. The settle ends once it's within half a
 * pixel: left to the usual spring it crept on unseen for another quarter second, and a tap then only
 * stopped the row instead of opening the poster.
 */
@Composable
fun rowSnap(state: androidx.compose.foundation.lazy.LazyListState): FlingBehavior {
    val decay = androidx.compose.animation.rememberSplineBasedDecay<Float>()
    return remember(state, decay) {
        androidx.compose.foundation.gestures.snapping.snapFlingBehavior(
            androidx.compose.foundation.gestures.snapping.SnapLayoutInfoProvider(state), decay,
            androidx.compose.animation.core.spring(stiffness = androidx.compose.animation.core.Spring.StiffnessMediumLow, visibilityThreshold = 0.5f))
    }
}

@Composable
fun SykinoTheme(content: @Composable () -> Unit) {
    val isTv = LocalPlatform.current.isTv
    CompositionLocalProvider(
        LocalIsTv provides isTv,
        LocalContentColor provides Jb.text,
        LocalTextStyle provides TextStyle(fontFamily = Jb.font, color = Jb.text, fontSize = 15.sp),
        androidx.compose.foundation.LocalIndication provides JbIndication,
    ) {
        if (isTv) RemoteArrows(content) else content()
    }
}

/**
 * How anything tappable that draws no look of its own shows the remote, mouse or finger on it: a champagne tint while
 * the remote (or a keyboard) is on it, a faint light under the mouse, a little more while pressed. Compose's own was a
 * black veil, which on Sykino's near-black pages couldn't be seen, so on a TV the remote's place in a list of rows
 * (playlists, downloads, servers…) was invisible.
 */
private object JbIndication : androidx.compose.foundation.IndicationNodeFactory {
    override fun create(interactionSource: androidx.compose.foundation.interaction.InteractionSource): androidx.compose.ui.node.DelegatableNode =
        JbIndicationNode(interactionSource)
    override fun equals(other: Any?) = other === this
    override fun hashCode() = 0x5c1a
}

private class JbIndicationNode(private val source: androidx.compose.foundation.interaction.InteractionSource) :
    Modifier.Node(), androidx.compose.ui.node.DrawModifierNode {
    private var pressed = false
    private var focused = false
    private var hovered = false

    override fun onAttach() {
        coroutineScope.launch {
            val presses = HashSet<androidx.compose.foundation.interaction.PressInteraction.Press>()
            val focuses = HashSet<androidx.compose.foundation.interaction.FocusInteraction.Focus>()
            val hovers = HashSet<androidx.compose.foundation.interaction.HoverInteraction.Enter>()
            source.interactions.collect { i ->
                when (i) {
                    is androidx.compose.foundation.interaction.PressInteraction.Press -> presses += i
                    is androidx.compose.foundation.interaction.PressInteraction.Release -> presses -= i.press
                    is androidx.compose.foundation.interaction.PressInteraction.Cancel -> presses -= i.press
                    is androidx.compose.foundation.interaction.FocusInteraction.Focus -> focuses += i
                    is androidx.compose.foundation.interaction.FocusInteraction.Unfocus -> focuses -= i.focus
                    is androidx.compose.foundation.interaction.HoverInteraction.Enter -> hovers += i
                    is androidx.compose.foundation.interaction.HoverInteraction.Exit -> hovers -= i.enter
                    else -> return@collect
                }
                val p = presses.isNotEmpty(); val f = focuses.isNotEmpty(); val h = hovers.isNotEmpty()
                if (p != pressed || f != focused || h != hovered) { pressed = p; focused = f; hovered = h; invalidateDraw() }
            }
        }
    }

    override fun androidx.compose.ui.graphics.drawscope.ContentDrawScope.draw() {
        drawContent()
        when {
            focused -> drawRect(Jb.focus.copy(alpha = if (pressed) 0.26f else 0.19f))
            pressed -> drawRect(Color.White.copy(alpha = 0.10f))
            hovered -> drawRect(Color.White.copy(alpha = 0.05f))
        }
    }
}

/**
 * The remote's arrows only ever move between things on the screen. Left alone, an arrow with nothing
 * that way (the end of a row) falls through to Android, which wraps around to the other side of the
 * screen, usually the top bar, and then gets stuck there. Screens that use the arrows themselves (the
 * player, text fields) still get them first.
 */
@Composable
private fun RemoteArrows(content: @Composable () -> Unit) {
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    val last = remember { longArrayOf(0L) }
    androidx.compose.foundation.layout.Box(
        androidx.compose.ui.Modifier.onPreviewKeyEvent { e ->
            // the rest of an OK press that already opened something (held OK) goes nowhere
            if (!HeldOk.used || e.key !in HeldOk.keys) return@onPreviewKeyEvent false
            if (e.type == KeyEventType.KeyUp) HeldOk.used = false
            true
        }.onKeyEvent { e ->
            val dir = when (e.key) {
                Key.DirectionLeft -> FocusDirection.Left
                Key.DirectionRight -> FocusDirection.Right
                Key.DirectionUp -> FocusDirection.Up
                Key.DirectionDown -> FocusDirection.Down
                else -> return@onKeyEvent false
            }
            // holding an arrow repeats faster than a row can glide; a steady pace keeps it smooth
            if (e.type == KeyEventType.KeyDown) {
                val now = nanoTime()
                if (now - last[0] >= 110_000_000L) { last[0] = now; focus.moveFocus(dir) }
            }
            true
        },
    ) { content() }
}

/**
 * Holding OK opens something (Remove from Continue watching?): the remote lands on its Cancel, and
 * letting go of OK would press it straight away. [use] marks the press as spent until OK comes up.
 */
object HeldOk {
    internal val keys = setOf(Key.DirectionCenter, Key.Enter, Key.NumPadEnter)
    internal var used = false
    fun use() { used = true }
}

/** Rows claim sideways drags after half the usual distance, so slanted swipes move the row. */
@Composable
fun EagerSideways(content: @Composable () -> Unit) {
    val base = androidx.compose.ui.platform.LocalViewConfiguration.current
    val eager = remember(base) {
        object : androidx.compose.ui.platform.ViewConfiguration by base {
            override val touchSlop get() = base.touchSlop * 0.5f
        }
    }
    CompositionLocalProvider(androidx.compose.ui.platform.LocalViewConfiguration provides eager, content = content)
}

/**
 * Settings-type pages: the page gradient lit by two soft brand glows. Painted once into a half-size
 * picture (the glows are soft, so it looks the same): a TV can't repaint them every frame while scrolling.
 */
fun Modifier.jbPage(): Modifier = drawWithCache {
    val w = (size.width / 2).toInt().coerceAtLeast(1)
    val h = (size.height / 2).toInt().coerceAtLeast(1)
    val picture = ImageBitmap(w, h)
    CanvasDrawScope().draw(this, layoutDirection, Canvas(picture), Size(w.toFloat(), h.toFloat())) {
        drawRect(Jb.pageGradient)
        val r = size.maxDimension * 0.6f
        val a = Offset(size.width * 0.05f, 0f)
        val b = Offset(size.width, size.height)
        drawCircle(Brush.radialGradient(listOf(Jb.lens.copy(alpha = 0.22f), Color.Transparent), center = a, radius = r), radius = r, center = a)
        drawCircle(Brush.radialGradient(listOf(Jb.gold.copy(alpha = 0.10f), Color.Transparent), center = b, radius = r), radius = r, center = b)
    }
    onDrawBehind { drawImage(picture, dstSize = IntSize(size.width.toInt(), size.height.toInt())) }
}

/** Mouse drag-to-scroll for rows, with a glide on release; a drag never opens the tile. */
fun Modifier.mouseDrag(state: androidx.compose.foundation.gestures.ScrollableState, fling: FlingBehavior? = null): Modifier = composed {
    val glide = rememberGlide()
    val behavior = fling ?: glide
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    pointerInput(state, behavior) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            if (down.type != PointerType.Mouse) return@awaitEachGesture
            scope.launch { state.stopScroll() }   // grabbing a gliding row stops it
            val tracker = androidx.compose.ui.input.pointer.util.VelocityTracker()
            tracker.addPosition(down.uptimeMillis, down.position)
            var total = 0f
            var dragging = false
            while (true) {
                val ev = awaitPointerEvent(PointerEventPass.Initial)
                val c = ev.changes.firstOrNull { it.id == down.id } ?: break
                tracker.addPosition(c.uptimeMillis, c.position)
                if (!c.pressed) {
                    if (dragging) {
                        c.consume()
                        val v = tracker.calculateVelocity().x
                        scope.launch { state.scroll { with(behavior) { performFling(-v) } } }
                    }
                    break
                }
                val dx = c.position.x - c.previousPosition.x
                total += dx
                if (!dragging && abs(total) > viewConfiguration.touchSlop) dragging = true
                if (dragging) { state.dispatchRawDelta(-dx); c.consume() }
            }
        }
    }
}

/** The side margin of the browsing pages (Home, Movies, a film): near the screen's edge, about 20 dp on a TV, 32 on a PC. */
fun pageGutter(width: androidx.compose.ui.unit.Dp, compact: Boolean): androidx.compose.ui.unit.Dp =
    if (compact) 14.dp else (width * 0.02f).coerceIn(20.dp, 32.dp)

/** Focused (remote, keyboard) or under the mouse: both get the same highlight. */
@androidx.compose.runtime.Composable
fun androidx.compose.foundation.interaction.InteractionSource.collectIsHighlightedAsState(): androidx.compose.runtime.State<Boolean> {
    val focused = collectIsFocusedAsState()
    val hovered = collectIsHoveredAsState()
    return androidx.compose.runtime.remember { androidx.compose.runtime.derivedStateOf { focused.value || hovered.value } }
}
