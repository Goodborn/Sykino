// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.ui

import app.sykino.client.keepsFocus
import app.sykino.client.swallowsTaps
import app.sykino.client.tapToClose
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import app.sykino.client.ui.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// The website's quiet look, for the pages with a side rail (User settings, Server admin): near-black,
// faint glass, hairlines, one warm light from the top left, champagne for what's on.
internal val railBg = Color(0xFF050506)
internal val glass = Color.White.copy(alpha = 0.055f)
internal val glass2 = Color.White.copy(alpha = 0.09f)
internal val hairline = Color.White.copy(alpha = 0.07f)
internal val hairline2 = Color.White.copy(alpha = 0.12f)
/** Glass and edge under the mouse or remote: faintly champagne instead of white. */
internal val glassLit = Jb.focus.copy(alpha = 0.10f)
internal val hairlineLit = Jb.focus.copy(alpha = 0.30f)
internal val panelFill = Color(0xFF0F0F12)
internal val sheetFill = Color(0xFF121215)
internal val good = Color(0xFF7FCFA6)
internal val warn = Color(0xFFE2B77A)
internal val bad = Color(0xFFE58A95)
// the names stay; the colours are the website's champagne now
internal val lavender = Color(0xFFE8C27E)
internal val rose = Color(0xFFC9974A)
internal val railGradient = Brush.horizontalGradient(listOf(Color(0xFFF6E4BD), Color(0xFFE8C27E), rose))
private val ease = CubicBezierEasing(0.2f, 0.8f, 0.2f, 1f)

/** The page's one light: a faint warm glow from the top left. */
fun Modifier.railGlow(): Modifier = drawBehind {
    val c = Offset(size.width * 0.3f, -80.dp.toPx())
    val r = 620.dp.toPx()
    drawCircle(Brush.radialGradient(listOf(Jb.accent.copy(alpha = 0.07f), Color.Transparent), c, r), r, c)
}

/** A rail page's backdrop: near-black with the warm light. */
fun Modifier.railBackground(): Modifier = background(railBg).railGlow()

/** A light champagne ring on the thing a TV remote is on (the mouse only gets the softer fill). */
@Composable
internal fun Modifier.tvRing(on: Boolean, shape: androidx.compose.ui.graphics.Shape): Modifier =
    if (on && LocalIsTv.current) border(2.dp, Jb.focus, shape) else this

/** A round topic pill: phones' topics, the Devices filter. */
@Composable
fun RailPill(label: String, selected: Boolean, icon: ImageVector? = null, count: Int? = null, hint: String? = null, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val lit by source.collectIsHighlightedAsState()
    val shape = RoundedCornerShape(50)
    Row(
        Modifier.height(38.dp).clip(shape).background(if (selected) glass2 else if (lit) glassLit else Color.Transparent)
            .border(1.dp, if (selected) hairline2 else hairline, shape).tvRing(lit, shape)
            .hoverable(source).clickable(interactionSource = source, indication = null, onClick = onClick)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) { Image(icon, null, Modifier.size(16.dp), colorFilter = ColorFilter.tint(if (selected) Jb.text else Jb.textDim)); Spacer(Modifier.width(7.dp)) }
        Text(label, fontSize = 13.5.sp, fontWeight = FontWeight.Medium, color = if (selected || lit) Jb.text else Jb.textDim, maxLines = 1, softWrap = false)
        // the app behind it, quieter
        hint?.let { Text(it, fontSize = 12.sp, color = Jb.textFaint, maxLines = 1, softWrap = false, modifier = Modifier.padding(start = 6.dp)) }
        count?.takeIf { it > 0 }?.let { CountBadge(it, Modifier.padding(start = 7.dp)) }
    }
}

@Composable
private fun CountBadge(n: Int, modifier: Modifier = Modifier) {
    Box(modifier.heightIn(min = 20.dp).widthIn(min = 20.dp).clip(RoundedCornerShape(50)).background(Color.White.copy(alpha = 0.1f))
        .padding(horizontal = 6.dp), contentAlignment = Alignment.Center) {
        Text("$n", fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = Jb.text)
    }
}

/** A round glass button with one icon (back, close, and Message / Stop on a card). */
@Composable
fun RoundButton(icon: ImageVector, description: String, size: Dp = 38.dp, tint: Color = Jb.text, solid: Boolean = false,
                modifier: Modifier = Modifier, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val lit by source.collectIsHighlightedAsState()
    Box(
        modifier.size(size).clip(CircleShape)
            .background(if (solid) Color(0xFF0A0B10).copy(alpha = if (lit) 0.85f else 0.6f) else if (lit) glassLit else glass)
            .border(if (lit && LocalIsTv.current) 2.dp else 1.dp, if (lit && LocalIsTv.current) Jb.focus else if (lit) hairlineLit else hairline, CircleShape)
            .hoverable(source).clickable(interactionSource = source, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Image(icon, description, Modifier.size(size * 0.45f), colorFilter = ColorFilter.tint(if (lit) Jb.text else tint.copy(alpha = if (tint == Jb.text) 0.85f else 1f)))
    }
}

/** Small capitals over a group ("PREVIEW", "ALSO CONNECTED"). */
@Composable
fun Eyebrow(text: String, modifier: Modifier = Modifier) =
    Text(Words.tr(text).uppercase(), fontSize = 12.sp, color = Jb.textFaint, fontWeight = FontWeight.SemiBold, letterSpacing = 1.4.sp, modifier = modifier)

/** A quiet glass pill button with an icon (the website's secondary button). */
@Composable
fun GlassButton(label: String, icon: ImageVector?, onClick: () -> Unit, modifier: Modifier = Modifier, small: Boolean = false, tint: Color = Jb.text) {
    val source = remember { MutableInteractionSource() }
    val lit by source.collectIsHighlightedAsState()
    val shape = RoundedCornerShape(50)
    Row(
        modifier.height(if (small) 34.dp else 40.dp).clip(shape).background(if (lit) glassLit else glass)
            .border(if (lit && LocalIsTv.current) 2.dp else 1.dp, if (lit && LocalIsTv.current) Jb.focus else if (lit) hairlineLit else hairline, shape)
            .hoverable(source).clickable(interactionSource = source, indication = null, onClick = onClick)
            .padding(horizontal = if (small) 14.dp else 18.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center,
    ) {
        if (icon != null) { Image(icon, null, Modifier.size(if (small) 15.dp else 17.dp), colorFilter = ColorFilter.tint(tint)); Spacer(Modifier.width(8.dp)) }
        Text(label, fontSize = if (small) 13.sp else 14.sp, fontWeight = FontWeight.SemiBold, color = tint, maxLines = 1, softWrap = false)
    }
}

/** The one strong button: a champagne pill ([danger]: a soft red one). */
@Composable
fun GradientButton(label: String, onClick: () -> Unit, modifier: Modifier = Modifier, danger: Boolean = false, busy: Boolean = false) {
    val source = remember { MutableInteractionSource() }
    val lit by source.collectIsHighlightedAsState()
    val shape = RoundedCornerShape(50)
    Box(
        modifier.height(44.dp).clip(shape)
            .background(if (danger) SolidColor(bad.copy(alpha = if (lit) 0.3f else 0.2f)) else railGradient)
            .then(if (!danger && lit) Modifier.background(Color.White.copy(alpha = 0.12f)) else Modifier)
            .border(if (lit && LocalIsTv.current) 2.dp else if (danger) 1.dp else 0.dp,
                if (lit && LocalIsTv.current) Jb.focus else if (danger) bad.copy(alpha = 0.35f) else Color.Transparent, shape)
            .hoverable(source).clickable(interactionSource = source, indication = null, enabled = !busy, onClick = onClick)
            .padding(horizontal = 22.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (busy) Spinner(18.dp, brush = SolidColor(if (danger) bad else railBg))
        else Text(label, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold, color = if (danger) bad else railBg, maxLines = 1)
    }
}

/** On / off: champagne when on, faint glass when off, a white dot sliding across. */
@Composable
fun RailSwitch(on: Boolean, modifier: Modifier = Modifier) {
    val knob by animateFloatAsState(if (on) 1f else 0f, tween(260, easing = ease), label = "knob")
    Box(modifier.size(44.dp, 26.dp).clip(RoundedCornerShape(50)).background(Color.White.copy(alpha = 0.14f))) {
        Box(Modifier.matchParentSize().graphicsLayer { alpha = knob }.background(railGradient))
        Box(Modifier.padding(3.dp).offset(x = 18.dp * knob).size(20.dp).shadow(2.dp, CircleShape).clip(CircleShape).background(Color.White))
    }
}

/** A small coloured word in a soft pill: Connected, Original · 4K, Paused. */
@Composable
fun StatusChip(label: String, color: Color, modifier: Modifier = Modifier, /** A small "i" after it: there's more to say. */ info: Boolean = false) {
    Row(modifier.clip(RoundedCornerShape(50)).background(color.copy(alpha = 0.13f)).padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(label, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = color, letterSpacing = 0.2.sp, maxLines = 1, softWrap = false)
        if (info) ChipInfo(color)
    }
}

/** The small "i" in a chip that has more to say. */
@Composable
internal fun ChipInfo(color: Color, size: Dp = 13.dp) =
    Image(JbIcons.info, null, Modifier.padding(start = 5.dp).size(size), colorFilter = ColorFilter.tint(color))

/** [StatusChip] on a poster: a darker backing, a little more of its colour and a fine edge, so it reads on any picture without shouting over it. */
@Composable
fun PosterChip(label: String, color: Color, modifier: Modifier = Modifier, info: Boolean = false) {
    val shape = RoundedCornerShape(50)
    Row(modifier.clip(shape).background(Color.Black.copy(alpha = 0.7f)).background(color.copy(alpha = 0.2f))
        .border(1.dp, color.copy(alpha = 0.45f), shape).padding(horizontal = 10.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = color, letterSpacing = 0.2.sp, maxLines = 1, softWrap = false)
        if (info) ChipInfo(color)
    }
}

/** An icon on a small glass square, at the start of a row. */
@Composable
fun IconTile(icon: ImageVector, tint: Color = Jb.text, size: Dp = 36.dp) {
    Box(Modifier.size(size).clip(RoundedCornerShape(10.dp)).background(glass).border(1.dp, hairline, RoundedCornerShape(10.dp)),
        contentAlignment = Alignment.Center) {
        Image(icon, null, Modifier.size(size * 0.5f), colorFilter = ColorFilter.tint(tint.copy(alpha = 0.9f)))
    }
}

/** A rounded card of rows split by hairlines (settings, devices, a person's options). */
@Composable
fun GroupCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(18.dp)
    Column(modifier.fillMaxWidth().clip(shape).background(panelFill).border(1.dp, hairline, shape), content = content)
}

/** The hairline between two rows of a [GroupCard]. */
@Composable
fun RowLine() = Box(Modifier.fillMaxWidth().height(1.dp).background(hairline))

/**
 * One row of a [GroupCard]: an optional icon tile, a name and a line under it, and what sits at the
 * end (a switch, a chevron, a button). The whole row is one target for the mouse and the remote.
 */
@Composable
fun GroupRow(
    title: String, line: String? = null, icon: ImageVector? = null, modifier: Modifier = Modifier,
    danger: Boolean = false, onClick: (() -> Unit)? = null, end: @Composable RowScope.() -> Unit = {},
) {
    val source = remember { MutableInteractionSource() }
    val lit by source.collectIsHighlightedAsState()
    val on = lit && onClick != null
    val fill by animateColorAsState(if (on) Jb.focus.copy(alpha = 0.05f) else Color.Transparent, tween(160), label = "row")
    Row(
        modifier.fillMaxWidth().heightIn(min = 64.dp).background(fill)
            .then(if (on && LocalIsTv.current) Modifier.border(2.dp, Jb.focus) else Modifier)
            .then(if (onClick != null) Modifier.hoverable(source).clickable(interactionSource = source, indication = null, onClick = onClick) else Modifier)
            .padding(horizontal = 18.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) { IconTile(icon, if (danger) bad else Jb.text); Spacer(Modifier.width(14.dp)) }
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, fontSize = 15.sp, fontWeight = FontWeight.Medium, color = if (danger) bad else Jb.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (line != null) Text(line, fontSize = 13.sp, lineHeight = 17.sp, color = Jb.textFaint, maxLines = 2, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 2.dp))
        }
        end()
    }
}

/** The small › at the end of a row that opens something. */
@Composable
fun Chevron() = Image(JbIcons.chevron, null, Modifier.size(16.dp), colorFilter = ColorFilter.tint(Jb.textFaint))

/** A round face: their picture, or the smiley they have on Who's watching (the same person, the same face everywhere). */
@Composable
fun FaceCircle(name: String, size: Dp, picture: String? = null, dot: Color? = null, id: String? = null) {
    Box(Modifier.size(size)) {
        Box(Modifier.fillMaxSize().clip(CircleShape), contentAlignment = Alignment.Center) {
            GenericAvatars.Face(GenericAvatars.slotFor(id, name), GenericAvatars.isKids(name), Modifier.fillMaxSize())
            if (picture != null) coil3.compose.AsyncImage(picture, null, Modifier.fillMaxSize().clip(CircleShape),
                contentScale = androidx.compose.ui.layout.ContentScale.Crop)
        }
        if (dot != null) Box(Modifier.align(Alignment.BottomEnd).offset((-size * 0.04f), (-size * 0.04f)).size(size * 0.2f)
            .clip(CircleShape).background(railBg).padding(size * 0.035f).clip(CircleShape).background(dot))
    }
}

/** A dashed rounded outline, for "add" cards. */
fun Modifier.dashed(color: Color, radius: Dp): Modifier = drawBehind {
    val r = radius.toPx()
    drawRoundRect(color, cornerRadius = androidx.compose.ui.geometry.CornerRadius(r, r),
        style = Stroke(1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 5.dp.toPx()))))
}

/**
 * A popup in the middle of the page (a person, on Server admin): the page behind dims, and tapping it
 * or Back closes it. As tall as what's in it, up to most of the screen; on a phone nearly full width.
 */
@Composable
fun PopupSheet(onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    BackHandler(onBack = onDismiss)
    val appear = remember { Animatable(0f) }
    LaunchedEffect(Unit) { appear.animateTo(1f, tween(260, easing = ease)) }
    BoxWithConstraints(
        Modifier.fillMaxSize().graphicsLayer { alpha = appear.value }.background(Color.Black.copy(alpha = 0.65f)).tapToClose(onDismiss),
        contentAlignment = Alignment.Center,
    ) {
        val shape = RoundedCornerShape(24.dp)
        val edge = if (maxWidth < 600.dp) 12.dp else 24.dp
        Column(
            Modifier.padding(edge).widthIn(max = 500.dp).fillMaxWidth().heightIn(max = (maxHeight * 0.9f).coerceAtLeast(320.dp))
                .graphicsLayer { scaleX = 0.96f + 0.04f * appear.value; scaleY = scaleX; translationY = (1f - appear.value) * 12.dp.toPx() }
                .shadow(36.dp, shape).clip(shape).background(sheetFill).border(1.dp, hairline2, shape)
                .swallowsTaps().keepsFocus(),
            content = content,
        )
    }
}

/**
 * A question in the middle of the rail pages: title, a line under it, anything extra (fields), and
 * Cancel beside the action. [danger] makes the action the soft red one.
 */
@Composable
fun RailDialog(
    title: String, confirm: String?, onConfirm: () -> Unit, onDismiss: () -> Unit,
    detail: String? = null, danger: Boolean = false, busy: Boolean = false, showCancel: Boolean = true,
    extra: (@Composable ColumnScope.() -> Unit)? = null,
) {
    BackHandler(onBack = onDismiss)
    val safe = remember { FocusRequester() }
    val appear = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        if (confirm != null) runCatching { safe.requestFocus() }
        appear.animateTo(1f, tween(260, easing = ease))
    }
    Box(
        Modifier.fillMaxSize().graphicsLayer { alpha = appear.value }.background(Color.Black.copy(alpha = 0.65f)).tapToClose(onDismiss),
        contentAlignment = Alignment.Center,
    ) {
        val shape = RoundedCornerShape(22.dp)
        Column(
            Modifier.padding(20.dp).widthIn(max = 440.dp).fillMaxWidth()
                .graphicsLayer { scaleX = 0.96f + 0.04f * appear.value; scaleY = scaleX }
                .shadow(30.dp, shape).clip(shape).background(sheetFill).border(1.dp, hairline2, shape)
                .swallowsTaps().keepsFocus()
                .padding(horizontal = 24.dp, vertical = 22.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(title, fontSize = 19.sp, fontWeight = FontWeight.SemiBold, lineHeight = 25.sp, letterSpacing = (-0.3).sp)
            detail?.let { Text(it, fontSize = 14.sp, color = Jb.textDim, lineHeight = 20.sp) }
            // scrolls when it's taller than the screen, so the buttons below always show
            extra?.let { Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(top = 4.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp), content = it) }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth().padding(top = 10.dp)) {
                if (showCancel) GlassButton("Cancel", null, onDismiss, Modifier.weight(1f).height(44.dp).then(if (confirm != null) Modifier.focusRequester(safe) else Modifier))
                if (confirm != null) GradientButton(confirm, onConfirm, Modifier.weight(1f).then(if (!showCancel) Modifier.focusRequester(safe) else Modifier), danger = danger, busy = busy)
            }
        }
    }
}

/** A text box in the rail pages' look. */
@Composable
fun RailField(
    value: String, onValueChange: (String) -> Unit, placeholder: String, modifier: Modifier = Modifier,
    password: Boolean = false, onDone: () -> Unit = {},
    /** Digits only (a code): the number pad. */
    digits: Boolean = false,
) {
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsHighlightedAsState()
    val edge by animateColorAsState(if (focused) lavender.copy(alpha = 0.8f) else hairline2, tween(160), label = "edge")
    BasicTextField(
        value = value, onValueChange = onValueChange, singleLine = true, interactionSource = source,
        textStyle = TextStyle(fontFamily = Jb.font, color = Jb.text, fontSize = 15.sp),
        cursorBrush = SolidColor(lavender),
        visualTransformation = if (password) PasswordVisualTransformation('•') else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(keyboardType = if (digits) KeyboardType.Number else if (password) KeyboardType.Password else KeyboardType.Text, imeAction = ImeAction.Done,
            autoCorrectEnabled = false, showKeyboardOnFocus = !LocalIsTv.current),
        keyboardActions = KeyboardActions(onAny = { onDone() }),
        modifier = modifier.fillMaxWidth(),
        decorationBox = { inner ->
            Box(Modifier.fillMaxWidth().height(50.dp).background(Color.White.copy(alpha = 0.03f), RoundedCornerShape(12.dp))
                .border(if (focused) 1.5.dp else 1.dp, edge, RoundedCornerShape(12.dp)).padding(horizontal = 16.dp),
                contentAlignment = Alignment.CenterStart) {
                if (value.isEmpty()) Text(placeholder, color = Jb.textFaint, fontSize = 15.sp)
                inner()
            }
        },
    )
}

/** The Home button that sits right after a page's Back button; absent when Back already lands on Home. */
@Composable
fun HomeNextToBack(size: Dp = 38.dp, modifier: Modifier = Modifier) {
    val goHome = LocalGoHome.current ?: return
    Spacer(Modifier.width(8.dp))
    RoundButton(JbIcons.home, "Home", size = size, modifier = modifier, onClick = goHome)
}
