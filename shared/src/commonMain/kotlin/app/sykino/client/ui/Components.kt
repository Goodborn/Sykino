// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.ui

import app.sykino.sys.nowMs
import kotlinx.coroutines.IO
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collectLatest
import app.sykino.client.keepsFocus
import app.sykino.client.swallowsTaps
import app.sykino.client.tapToClose
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.foundation.hoverable
import androidx.compose.animation.animateColorAsState
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.foundation.focusGroup
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.layout.Column
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.aspectRatio
import coil3.request.crossfade
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import app.sykino.client.ui.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import org.jetbrains.compose.resources.painterResource
import app.sykino.client.res.Res
import app.sykino.client.res.logo
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Pages fetched ahead keep going after their tile is gone (the page it opened covers it). */
private val aheadScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO)

/**
 * Gets [item]'s page ready ([Jellyfin.ahead]) and its big picture into the cache when its tile looks about to be
 * opened: the mouse resting on it, a finger down on it, the remote on it for a moment. Once a minute at most.
 */
@Composable
fun GetReady(api: app.sykino.client.data.Jellyfin, item: app.sykino.client.data.Item, source: androidx.compose.foundation.interaction.InteractionSource) {
    val context = coil3.compose.LocalPlatformContext.current
    val window = androidx.compose.ui.platform.LocalWindowInfo.current
    val asked = remember { longArrayOf(0) }
    LaunchedEffect(item.id, source) {
        source.interactions.collectLatest { i ->
            kotlinx.coroutines.delay(when (i) {
                is androidx.compose.foundation.interaction.PressInteraction.Press -> 0L
                is androidx.compose.foundation.interaction.HoverInteraction.Enter -> 150L
                is androidx.compose.foundation.interaction.FocusInteraction.Focus -> 400L
                else -> return@collectLatest
            })
            if (nowMs() - asked[0] < 60_000) return@collectLatest
            asked[0] = nowMs()
            aheadScope.launch { api.ahead(item) }
            // the page's picture at the size it asks for (the window's width, an upright poster in a tall window)
            val size = window.containerSize
            api.background(item, size.width.coerceAtMost(1920), size.width < size.height * 0.8f)?.let { url ->
                aheadScope.launch { coil3.SingletonImageLoader.get(context).execute(coil3.request.ImageRequest.Builder(context).data(url).build()) }
            }
        }
    }
}

/** Click without the ripple (we draw our own focus/press states). */
fun Modifier.clickableQuiet(onClick: () -> Unit): Modifier = composed {
    val source = remember { MutableInteractionSource() }
    // no ripple, but a TV remote always shows where it is: a white outline and a slight lift
    val focused by source.collectIsFocusedAsState()
    val onTv = focused && LocalIsTv.current
    val scale by animateFloatAsState(if (onTv) 1.05f else 1f, tween(160), label = "quiet")
    graphicsLayer { scaleX = scale; scaleY = scale }
        .border(if (onTv) 2.dp else 0.dp, if (onTv) Jb.focus else Color.Transparent, RoundedCornerShape(50))
        .clickable(interactionSource = source, indication = null, onClick = onClick)
}

/** Pill button: primary (accent fill) or quiet; `round` = icon only. */
@Composable
fun JbButton(
    text: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    primary: Boolean = false,
    round: Boolean = false,
    busy: Boolean = false,
    enabled: Boolean = true,
    iconSize: Dp = if (round) 24.dp else 18.dp,
    badge: String? = null,
    tint: Color? = null,
    description: String? = null,
    /** Only the mouse lights it up, not keyboard focus (the player's buttons on a PC). */
    hoverOnly: Boolean = false,
    /** Quiet dark glass with a thin edge, readable on any backdrop without standing out (Home's More info next to Play). */
    light: Boolean = false,
) {
    val source = remember { MutableInteractionSource() }
    val highlighted by source.collectIsHighlightedAsState()
    val hovered by source.collectIsHoveredAsState()
    val focused = if (hoverOnly) hovered else highlighted
    val pressed by source.collectIsPressedAsState()
    // a click with the mouse gives the button focus, which would keep it lit after the mouse leaves: let go of it again
    // (keyboard and remote keep theirs)
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    val onTv = LocalIsTv.current
    val bg by animateColorAsState(
        when {
            primary && focused -> Jb.focus
            primary -> Jb.accent
            light && focused -> Jb.focus.copy(alpha = 0.22f)
            light -> Color.Black.copy(alpha = 0.32f)
            focused -> Jb.focus.copy(alpha = 0.24f)
            round -> Color.White.copy(alpha = 0.0f)
            else -> Color.White.copy(alpha = 0.09f)
        }, tween(160), label = "bg",
    )
    val fg = when { primary && focused -> Jb.onAccent; primary -> Jb.onAccent; else -> Jb.text }
    val iconTint = if (focused || tint == null) fg else tint
    val scale by animateFloatAsState(if (pressed) 0.95f else if (focused) 1.06f else 1f, tween(200), label = "scale")
    val shape = if (round) CircleShape else RoundedCornerShape(50)
    val hint = rememberHint()
    Box(
        modifier
            .hint(hint)
            .scale(scale)
            .heightIn(min = if (round) 52.dp else 46.dp)
            .then(if (round) Modifier.size(52.dp) else Modifier)
            .background(bg, shape)
            // light: a thin hairline edge, champagne when it's chosen
            .then(if (light) Modifier.border(1.dp, if (focused) Jb.focus.copy(alpha = 0.6f) else Color.White.copy(alpha = 0.2f), shape) else Modifier)
            .hoverable(source).clickable(interactionSource = source, indication = null, enabled = enabled && !busy,
                onClick = { if (hovered && !onTv) focusManager.clearFocus(); onClick() })
            .padding(horizontal = if (round) 0.dp else 22.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            if (busy) Spinner(18.dp)
            else if (icon != null) Box(contentAlignment = Alignment.Center) {
                Image(icon, description ?: text, Modifier.size(iconSize), colorFilter = ColorFilter.tint(iconTint))
                if (badge != null) Text(badge, fontSize = 8.sp, fontWeight = FontWeight.Bold, color = fg, modifier = Modifier.padding(top = 3.dp))
            }
            if (text != null) Text(text, color = fg, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        }
        // icon-only buttons say what they do when the mouse rests on them
        if (text == null) HintBubble(hint, description)
    }
}

@Composable
fun JbField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    password: Boolean = false,
    keyboardType: KeyboardType = KeyboardType.Text,
    imeAction: ImeAction = ImeAction.Done,
    onDone: () -> Unit = {},
    /** Something at the field's right end (a password's show/hide). */
    trailing: (@Composable () -> Unit)? = null,
) {
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsHighlightedAsState()
    val border by animateColorAsState(if (focused) Jb.accent else Jb.line, tween(160), label = "border")
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        singleLine = true,
        interactionSource = source,
        textStyle = TextStyle(fontFamily = Jb.font, color = Jb.text, fontSize = 16.sp),
        cursorBrush = SolidColor(Jb.accent),
        visualTransformation = if (password) PasswordVisualTransformation('•') else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(
            keyboardType = if (password) KeyboardType.Password else keyboardType,
            imeAction = imeAction,
            autoCorrectEnabled = false,
            // On a TV the keyboard opens when the field is clicked, not as soon as it gets focus.
            showKeyboardOnFocus = !LocalIsTv.current,
        ),
        keyboardActions = KeyboardActions(onAny = { onDone() }),
        modifier = modifier,
        decorationBox = { inner ->
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(54.dp)
                    .background(Jb.surface, RoundedCornerShape(10.dp))
                    .border(if (focused) 2.dp else 1.dp, border, RoundedCornerShape(10.dp))
                    .padding(start = 18.dp, end = if (trailing != null) 6.dp else 18.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                        if (value.isEmpty()) Text(placeholder, color = Jb.textFaint, fontSize = 16.sp)
                        inner()
                    }
                    trailing?.invoke()
                }
            }
        },
    )
}

/** Rotating arc in the logo's gold light, or [brush] (dark on a gold button, where gold wouldn't show). */
@Composable
fun Spinner(size: Dp = 36.dp, modifier: Modifier = Modifier, brush: androidx.compose.ui.graphics.Brush = Jb.logoGradient) {
    val angle by endlessWhile(true, 0f, 360f, infiniteRepeatable(tween(900, easing = LinearEasing)), label = "angle")
    Canvas(modifier.size(size)) {
        val w = this.size.width / 10f
        drawArc(
            brush = brush,
            startAngle = angle,
            sweepAngle = 250f,
            useCenter = false,
            topLeft = Offset(w / 2, w / 2),
            size = Size(this.size.width - w, this.size.height - w),
            style = Stroke(width = w, cap = StrokeCap.Round),
        )
    }
}

@Composable
fun Logo(size: Dp = 32.dp, showName: Boolean = true, modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        LogoMark(size)
        if (showName) {
            Spacer(Modifier.width(size * 0.28f))
            Text(
                sykinoName(),
                fontSize = (size.value * 0.66f).sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = (-0.3).sp,
            )
        }
    }
}

/**
 * A popup (dialog, sheet, menu) that's open while [value] isn't null, and fades away when it's set to
 * null instead of vanishing: the last [value] is kept on screen while it goes. The popup itself does
 * its own way in.
 */
@Composable
fun <T : Any> Leaving(value: T?, content: @Composable (T) -> Unit) {
    val last = remember { androidx.compose.runtime.mutableStateOf(value) }
    if (value != null) last.value = value
    androidx.compose.animation.AnimatedVisibility(value != null, enter = androidx.compose.animation.EnterTransition.None,
        exit = androidx.compose.animation.fadeOut(tween(180, easing = androidx.compose.animation.core.FastOutLinearInEasing))) {
        last.value?.let { content(it) }
    }
}

/** [Leaving] for a popup that's simply open or not. */
@Composable
fun Leaving(open: Boolean, content: @Composable () -> Unit) = Leaving(if (open) Unit else null) { content() }

/** The way a sheet or menu comes in: fades up and settles from a touch smaller, over 260 ms. */
@Composable
fun rememberAppear(): androidx.compose.runtime.State<Float> {
    val appear = remember { androidx.compose.animation.core.Animatable(0f) }
    LaunchedEffect(Unit) { appear.animateTo(1f, tween(260, easing = androidx.compose.animation.core.CubicBezierEasing(0.2f, 0.8f, 0.3f, 1f))) }
    return appear.asState()
}

/** Hands [content], a scrolling page's popups, to [popups]: drawn there over the whole screen, not in the page at the bottom of it. */
@Composable
internal fun OverPage(popups: androidx.compose.runtime.MutableState<(@Composable () -> Unit)?>, content: @Composable () -> Unit) {
    val latest by androidx.compose.runtime.rememberUpdatedState(content)
    val shown: @Composable () -> Unit = remember { { latest() } }
    androidx.compose.runtime.SideEffect { if (popups.value !== shown) popups.value = shown }
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { if (popups.value === shown) popups.value = null } }
}

/** Small centred question with a confirm button (remote- and touch-friendly). */
@Composable
fun ConfirmDialog(
    text: String, confirm: String, onConfirm: () -> Unit, onDismiss: () -> Unit,
    detail: String? = null, image: String? = null, extra: (@Composable () -> Unit)? = null,
) {
    BackHandler(onBack = onDismiss)
    val safe = rememberStartFocus()
    // fades and settles in, instead of popping up
    val appear = remember { androidx.compose.animation.core.Animatable(0f) }
    LaunchedEffect(Unit) {
        appear.animateTo(1f, androidx.compose.animation.core.tween(260, easing = androidx.compose.animation.core.CubicBezierEasing(0.2f, 0.8f, 0.3f, 1f)))
    }
    Box(
        Modifier.fillMaxSize().graphicsLayer { alpha = appear.value }.background(Color.Black.copy(alpha = 0.65f)).tapToClose(onDismiss),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier.padding(24.dp).widthIn(max = 400.dp).fillMaxWidth()
                .graphicsLayer { scaleX = 0.94f + 0.06f * appear.value; scaleY = scaleX }
                .clip(RoundedCornerShape(22.dp))
                .background(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Color(0xFF1C1C21), Color(0xFF121215))))
                .border(1.dp, Jb.cardBorder, RoundedCornerShape(22.dp))
                // taps on the card itself don't close it; the remote stays on the card
                .swallowsTaps().keepsFocus(),
        ) {
            image?.let {
                Box(Modifier.fillMaxWidth().aspectRatio(16f / 7f)) {
                    coil3.compose.AsyncImage(it, null, Modifier.fillMaxSize(), contentScale = androidx.compose.ui.layout.ContentScale.Crop)
                    Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Brush.verticalGradient(
                        0.4f to Color.Transparent, 1f to Color(0xFF1C1C21))))
                }
            }
            Column(Modifier.padding(start = 22.dp, end = 22.dp, bottom = 20.dp, top = if (image != null) 4.dp else 22.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, lineHeight = 24.sp)
                detail?.let { Text(it, fontSize = 14.sp, color = Jb.textDim, lineHeight = 20.sp) }
                extra?.invoke()
                // Cancel on the left, the action on the right
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(top = 12.dp)) {
                    DialogButton("Cancel", onDismiss, Modifier.weight(1f).startFocus(safe), strong = false)
                    DialogButton(confirm, onConfirm, Modifier.weight(1f), strong = true)
                }
            }
        }
    }
}

@Composable
private fun DialogButton(label: String, onClick: () -> Unit, modifier: Modifier, strong: Boolean) {
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsHighlightedAsState()
    Box(
        modifier.height(46.dp).clip(RoundedCornerShape(50))
            .background(
                if (strong) androidx.compose.ui.graphics.Brush.horizontalGradient(listOf(Jb.danger, Jb.gold))
                else androidx.compose.ui.graphics.SolidColor(if (focused) Jb.focus.copy(alpha = 0.24f) else Color.White.copy(alpha = 0.09f)),
            )
            .focusRing(focused, RoundedCornerShape(50))
            .hoverable(source).clickable(interactionSource = source, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Jb.text)
    }
}

/** A list of options in a panel (filters, choices); remote- and touch-friendly. */
@Composable
fun ChoiceSheet(title: String, options: List<String>, selected: Int, onPick: (Int) -> Unit, onDismiss: () -> Unit) {
    BackHandler(onBack = onDismiss)
    val first = rememberStartFocus()
    val appear by rememberAppear()
    Box(
        Modifier.fillMaxSize().graphicsLayer { alpha = appear }.background(Color.Black.copy(alpha = 0.55f)).clickableQuiet(onDismiss),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier.padding(24.dp).widthIn(min = 260.dp, max = 420.dp).heightIn(max = 520.dp)
                .graphicsLayer { scaleX = 0.96f + 0.04f * appear; scaleY = scaleX }
                .clip(RoundedCornerShape(16.dp)).background(Jb.surface)
                .verticalScroll(rememberScrollState()).padding(vertical = 10.dp),
        ) {
            Text(title, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp))
            options.forEachIndexed { i, o ->
                val source = remember { MutableInteractionSource() }
                val focused by source.collectIsHighlightedAsState()
                Row(
                    (if (i == maxOf(selected, 0)) Modifier.startFocus(first) else Modifier).fillMaxWidth()
                        .background(if (focused) Jb.focus.copy(alpha = 0.14f) else Color.Transparent)
                        .hoverable(source).clickable(interactionSource = source, indication = null) { onPick(i) }
                        .padding(horizontal = 20.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(o, fontSize = 15.sp, color = if (i == selected || focused) Jb.text else Jb.textDim,
                        fontWeight = if (i == selected) FontWeight.SemiBold else FontWeight.Normal, modifier = Modifier.weight(1f))
                    if (i == selected) Image(JbIcons.check, null, Modifier.size(18.dp), colorFilter = ColorFilter.tint(Jb.accent))
                }
            }
        }
    }
}

/**
 * A soft dark oval just behind a title, a little wider and taller than its words, so a white name reads on a white
 * picture; on a dark one it's barely seen. Drawn once per size (a baked picture would cost the same).
 */
fun Modifier.titleGlow(): Modifier = this.drawWithCache {
    val w = size.width; val h = size.height
    val brush = Brush.radialGradient(0f to Color.Black.copy(alpha = 0.42f), 0.55f to Color.Black.copy(alpha = 0.2f), 1f to Color.Transparent,
        center = androidx.compose.ui.geometry.Offset(w / 2f, h / 2f), radius = w * 0.62f)
    onDrawBehind {
        // stretched to the words' shape: wide and low
        scale(1f, (h * 2.2f / w).coerceIn(0.15f, 1f), androidx.compose.ui.geometry.Offset(w / 2f, h / 2f)) {
            drawRect(brush, topLeft = androidx.compose.ui.geometry.Offset(-w * 0.15f, h / 2f - w * 0.62f), size = androidx.compose.ui.geometry.Size(w * 1.3f, w * 1.24f))
        }
    }
}

/** Background picture: a poster fits the width and fades out below; a backdrop fills the box. */
@Composable
fun BackdropImage(url: String, poster: Boolean, crossfadeMs: Int = 400, fadeTop: Boolean = false, height: Dp? = null, topFade: Dp = 28.dp,
                  /** Where a poster's foot starts fading, in px from its top (a film's page: its title), else half-way down. */
                  fadeFrom: (() -> Float?)? = null) {
    val context = coil3.compose.LocalPlatformContext.current
    // built once per picture, not on every redraw of the page around it (a scrolling film page redraws it each frame)
    val request = remember(url, crossfadeMs) { coil3.request.ImageRequest.Builder(context).data(url).crossfade(crossfadeMs).build() }
    // the poster fades out to see-through (never to a colour), at its foot and, under a phone's top icons, at its top:
    // whatever lies behind it (the film's soft colours on Home) shows through with no edge or band, on any screen
    // given a height, the poster fills that box (cropped) and only its top fades: the caller fades its foot
    if (poster) Box(Modifier.fillMaxWidth().then(if (height != null) Modifier.height(height) else Modifier.aspectRatio(2f / 3f))
        .graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }
        .drawWithContent {
            drawContent()
            // the top fade is a fixed length whatever the poster's size (as soft as the foot's: half-way at 55 %)
            val top = if (fadeTop) (topFade.toPx() / size.height).coerceIn(0f, 0.45f) else 0f
            drawRect(androidx.compose.ui.graphics.Brush.verticalGradient(
                0f to (if (fadeTop) Color.Transparent else Color.Black),
                top * 0.55f to (if (fadeTop) Color.Black.copy(alpha = 0.5f) else Color.Black),
                top to Color.Black,
                *(if (height != null && fadeFrom == null) arrayOf(1f to Color.Black)
                  else (fadeFrom?.invoke()?.let { (it / size.height).coerceIn(0.3f, 0.72f) } ?: 0.5f).let { f ->
                      // eased in many small steps from the start to the foot, so no line shows where it begins or ends
                      (0..10).map { i -> val t = i / 10f; val e = t * t * (3f - 2f * t); f + (1f - f) * t to Color.Black.copy(alpha = 1f - e) }
                          .toTypedArray() })),
                blendMode = androidx.compose.ui.graphics.BlendMode.DstIn)
        }) {
        coil3.compose.AsyncImage(request, null, Modifier.fillMaxSize(), contentScale = androidx.compose.ui.layout.ContentScale.Crop)
    } else coil3.compose.AsyncImage(request, null, Modifier.fillMaxSize(),
        contentScale = androidx.compose.ui.layout.ContentScale.Crop, alignment = Alignment.TopCenter)
}


/** A labelled on/off row with a pill switch. */
@Composable
fun ToggleRow(label: String, on: Boolean, onChange: (Boolean) -> Unit) {
    val source = remember { MutableInteractionSource() }
    val lit by source.collectIsHighlightedAsState()
    val knob by androidx.compose.animation.core.animateFloatAsState(if (on) 1f else 0f, androidx.compose.animation.core.tween(220), label = "knob")
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(if (lit) Jb.focus.copy(alpha = 0.10f) else Color.Transparent)
            .hoverable(source).clickable(interactionSource = source, indication = null) { onChange(!on) }.padding(horizontal = 4.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, fontSize = 15.sp, modifier = Modifier.weight(1f))
        Box(Modifier.size(46.dp, 26.dp).clip(RoundedCornerShape(50))
            .background(if (on) Jb.accent else Color.White.copy(alpha = 0.18f))) {
            Box(Modifier.padding(3.dp).offset(x = 20.dp * knob).size(20.dp).clip(CircleShape).background(Color.White))
        }
    }
}

/**
 * The remote's ring around what it's on: it fades and settles in as focus arrives and fades out as it
 * leaves, so moving around a TV glides instead of jumping from outline to outline.
 */
@Composable
fun Modifier.focusRing(focused: Boolean, shape: androidx.compose.ui.graphics.Shape, width: androidx.compose.ui.unit.Dp = 2.dp,
                       color: Color = Jb.focus): Modifier {
    val a by androidx.compose.animation.core.animateFloatAsState(if (focused) 1f else 0f,
        androidx.compose.animation.core.tween(if (focused) 220 else 280, easing = androidx.compose.animation.core.CubicBezierEasing(0.2f, 0.8f, 0.3f, 1f)),
        label = "ring")
    return if (a <= 0.01f) this else border(width, color.copy(alpha = color.alpha * a), shape)
}

/** What the remote is on grows a touch, easing in and out. */
@Composable
fun Modifier.focusGrow(focused: Boolean, amount: Float = 0.05f): Modifier {
    val k by androidx.compose.animation.core.animateFloatAsState(if (focused) 1f else 0f,
        androidx.compose.animation.core.tween(300, easing = androidx.compose.animation.core.CubicBezierEasing(0.2f, 0.8f, 0.3f, 1f)), label = "grow")
    return graphicsLayer { val sc = 1f + amount * k; scaleX = sc; scaleY = sc }
}

/** A row of posters for a TV remote: coming back to it lands on the poster you left. */
fun Modifier.tvRow(): Modifier = focusRestorer()

/**
 * A row the remote comes into from above or below always lands on its first thing ([first], put on it
 * with focusRequester), not on whatever happens to sit nearest where it came from. Sideways lists fall
 * back to the nearest when their first one is scrolled away.
 */
@Suppress("DEPRECATION")
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
fun Modifier.enterFirst(first: FocusRequester): Modifier = focusProperties {
    enter = { dir ->
        if (dir == androidx.compose.ui.focus.FocusDirection.Up || dir == androidx.compose.ui.focus.FocusDirection.Down) first
        else FocusRequester.Default
    }
}.focusGroup()

/**
 * The first and last things in a row: Left and Right stop there, instead of jumping to whatever
 * sits that way on screen (like the top bar).
 */
fun Modifier.rowEdges(index: Int, count: Int): Modifier = focusProperties {
    if (index == 0) left = androidx.compose.ui.focus.FocusRequester.Cancel
    if (index == count - 1) right = androidx.compose.ui.focus.FocusRequester.Cancel
}

/** A page under the top bar: Down from the bar ([focus]) lands on the first thing showing on it. */
fun Modifier.tvPage(focus: androidx.compose.ui.focus.FocusRequester): Modifier = focusRequester(focus)

/** Where the remote starts on a page or popup: made by [rememberStartFocus], put on the thing with [startFocus]. */
class StartFocus {
    internal val requester = FocusRequester()
    internal var landed by androidx.compose.runtime.mutableStateOf(false)
}

/**
 * The remote starts on one thing (marked with [startFocus]). Asking right away often does nothing,
 * because the window or the thing isn't ready yet, so this asks again every 100 ms, for up to a
 * second, until it has really landed there. Asks afresh whenever [keys] change.
 */
@Composable
fun rememberStartFocus(enabled: Boolean = true, vararg keys: Any?): StartFocus {
    val start = remember { StartFocus() }
    // a page under the top one (still built, see SykinoApp) leaves the remote alone, and takes it back to its start
    // when it's on top again
    val ask = enabled && LocalPageOnTop.current
    LaunchedEffect(ask, *keys) {
        if (!ask) return@LaunchedEffect
        start.landed = false
        repeat(10) {
            runCatching { start.requester.requestFocus() }
            kotlinx.coroutines.delay(100)
            if (start.landed) return@LaunchedEffect
        }
    }
    return start
}

/** The thing the remote starts on; see [rememberStartFocus]. */
fun Modifier.startFocus(start: StartFocus): Modifier =
    focusRequester(start.requester).onFocusChanged { if (it.hasFocus) start.landed = true }

/**
 * Painted once and reused: for big still things like a backdrop and its shading. A TV's graphics
 * chip can't repaint full-screen gradients on every frame while a row scrolls over them.
 */
fun Modifier.paintOnce(): Modifier = graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }

/** Bumped by a page's refresh: a [RowImage] that failed (offline, say) is asked for again; the ones that loaded stay as they are. */
val LocalImageRound = androidx.compose.runtime.compositionLocalOf { 0 }

/**
 * A poster or picture in a row. One already saved on the device (in memory or on disk) shows at once,
 * so a fast swipe or coming back to a row looks solid; only a picture still coming from the server fades in.
 */
@Composable
fun RowImage(data: Any, modifier: Modifier = Modifier, contentScale: androidx.compose.ui.layout.ContentScale = androidx.compose.ui.layout.ContentScale.Crop,
             alignment: Alignment = Alignment.Center) {
    val round = LocalImageRound.current
    // set once it failed: from then on each refresh asks for it again
    var failedIn by remember(data) { androidx.compose.runtime.mutableStateOf<Int?>(null) }
    val ask = if (failedIn != null) round else null
    val context = coil3.compose.LocalPlatformContext.current
    val request = remember(data, ask) { coil3.request.ImageRequest.Builder(context).data(data).build() }
    val fade = remember(data) { androidx.compose.animation.core.Animatable(1f) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    coil3.compose.AsyncImage(request, null, modifier.graphicsLayer { alpha = fade.value }, contentScale = contentScale, alignment = alignment,
        onSuccess = { s ->
            failedIn = null
            // started at once, so the picture's first frame is already see-through
            if (s.result.dataSource == coil3.decode.DataSource.NETWORK) scope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                fade.snapTo(0f); fade.animateTo(1f, tween(350))
            }
        },
        onError = { failedIn = round })
}
