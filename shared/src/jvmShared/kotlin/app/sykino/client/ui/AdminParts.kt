// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.ui

import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.unit.Dp
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.animation.core.tween
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.sykino.client.data.Admin
import app.sykino.client.data.Hours
import app.sykino.client.data.Jellyfin
import java.time.DayOfWeek
import java.time.LocalDateTime
import coil3.compose.AsyncImage

// ---- People: a card each, like the website's --------------------------------------------------

/** Online now (green), paused (red), or nothing. */
internal fun Admin.Person.dot(online: Boolean): Color? = when {
    paused -> bad
    online -> good
    else -> null
}

internal fun Admin.Person.picture(api: Jellyfin): String? = imageTag?.let { api.image(id, "Primary", 240, it)?.replace("/Items/", "/Users/") }

/** People as a grid of cards with a face each, and an "Add person" card at the end. */
@Composable
internal fun PeopleGrid(api: Jellyfin, people: List<Admin.Person>, online: Set<String>, watching: Map<String, String>,
                        openId: String?, onOpen: (Admin.Person) -> Unit, onAdd: () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val gap = 16.dp
        val cols = ((maxWidth + gap) / (184.dp + gap)).toInt().coerceIn(2, 6)
        val cells: List<Admin.Person?> = people + listOf(null)
        val cardHeight = if (maxWidth < 500.dp) 168.dp else 184.dp
        Column(verticalArrangement = Arrangement.spacedBy(gap)) {
            cells.chunked(cols).forEach { row ->
                Row(Modifier.fillMaxWidth().height(cardHeight), horizontalArrangement = Arrangement.spacedBy(gap)) {
                    row.forEach { p ->
                        Box(Modifier.weight(1f).fillMaxHeight()) {
                            if (p == null) AddCard(onAdd)
                            else PersonCard(api, p, p.id in online, watching[p.id], p.id == api.session.userId, p.id == openId) { onOpen(p) }
                        }
                    }
                    repeat(cols - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

@Composable
private fun PersonCard(api: Jellyfin, p: Admin.Person, online: Boolean, film: String?, isMe: Boolean, open: Boolean, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val lit by source.collectIsHighlightedAsState()
    val shape = RoundedCornerShape(20.dp)
    Box(
        Modifier.fillMaxSize().clip(shape).background(if (open || lit) Jb.focus.copy(alpha = 0.06f) else panelFill)
            .border(if (lit && LocalIsTv.current) 2.dp else 1.dp, if (lit && LocalIsTv.current) Jb.focus else if (open || lit) hairlineLit else hairline, shape)
            .hoverable(source).clickable(interactionSource = source, indication = null, onClick = onClick),
    ) {
        val badge = when { p.paused -> "Paused" to bad; p.offHours() -> "Off hours" to warn; p.admin -> "Admin" to lavender; else -> null }
        badge?.let { (t, c) -> StatusChip(t, c, Modifier.align(Alignment.TopEnd).padding(10.dp)) }
        Column(Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 18.dp), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center) {
            Box(Modifier.then(if (p.paused) Modifier.graphicsLayerAlpha(0.45f) else Modifier)) { FaceCircle(p.name, 68.dp, p.picture(api), p.dot(online), id = p.id) }
            Text(p.name, fontSize = 15.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = if (p.paused) Jb.textDim else Jb.text, modifier = Modifier.padding(top = 14.dp))
            Text(personLine(p, online, film, isMe), fontSize = 12.5.sp, color = Jb.textFaint, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 3.dp))
        }
    }
}

private fun Modifier.graphicsLayerAlpha(a: Float) = graphicsLayer { alpha = a }

@Composable
private fun AddCard(onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val lit by source.collectIsHighlightedAsState()
    val shape = RoundedCornerShape(20.dp)
    Column(
        Modifier.fillMaxSize().clip(shape).background(if (lit) glass else Color.Transparent)
            .dashed(if (lit) Jb.focus.copy(alpha = 0.4f) else hairline2, 20.dp).tvRing(lit, shape)
            .hoverable(source).clickable(interactionSource = source, indication = null, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
    ) {
        Box(Modifier.size(48.dp).clip(CircleShape).background(if (lit) glassLit else glass), contentAlignment = Alignment.Center) {
            androidx.compose.foundation.Image(JbIcons.plus, null, Modifier.size(20.dp), colorFilter = ColorFilter.tint(if (lit) Jb.text else Jb.textDim))
        }
        Text("Add person", fontSize = 14.5.sp, fontWeight = FontWeight.Medium, color = if (lit) Jb.text else Jb.textDim, modifier = Modifier.padding(top = 12.dp))
    }
}

/** "You · online", "Watching Up", "Paused", "3 days ago". */
internal fun personLine(p: Admin.Person, online: Boolean, film: String?, isMe: Boolean) = when {
    isMe -> "You · online"
    p.paused -> "Paused"
    p.offHours() -> p.hours.nextStart(LocalDateTime.now())?.let { "Can watch from ${whenText(it)}" } ?: "Off hours"
    film != null -> "Watching $film"
    online -> "Online now"
    p.lastSeen != null -> agoText(p.lastSeen)
    else -> "Never signed in"
}

/** "just now", "5 min ago", "3 h ago", "2 days ago". */
internal fun agoText(ms: Long): String {
    if (ms <= 0) return "a while ago"
    val m = (System.currentTimeMillis() - ms) / 60_000
    return when {
        m < 1 -> "just now"
        m < 60 -> "$m min ago"
        m < 48 * 60 -> "${m / 60} h ago"
        else -> "${m / (24 * 60)} days ago"
    }
}

/**
 * Tap a person: everything about them in a popup. Their face and whether they're on,
 * what they're watching, then what you can change, and Remove at the foot, away from the rest.
 */
@Composable
internal fun PersonPanel(api: Jellyfin, p: Admin.Person, now: Admin.Watching?, online: Boolean, onDismiss: () -> Unit,
                         onDownloads: (Boolean) -> Unit, onRequests: (Boolean) -> Unit, onPassword: () -> Unit, onHours: () -> Unit, onPause: () -> Unit, onRemove: () -> Unit) = PopupSheet(onDismiss) {
    val isMe = p.id == api.session.userId
    val first = rememberStartFocus()
    val film = now?.takeIf { it.film != null }
    Box(Modifier.fillMaxWidth().height(150.dp)) {
        // the film they're watching glows softly behind their face
        val pic = film?.let { f -> f.item?.let { api.backdrop(it, 780) } ?: f.filmId?.let { api.image(it, "Backdrop", 780, null) } }
        if (pic != null) AsyncImage(pic, null, Modifier.fillMaxSize().graphicsLayerAlpha(0.55f), contentScale = ContentScale.Crop)
        else Box(Modifier.fillMaxSize().background(Brush.radialGradient(listOf(lavender.copy(alpha = 0.16f), Color.Transparent),
            center = Offset(120f, 40f), radius = 700f)))
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(sheetFill.copy(alpha = 0.2f), sheetFill))))
        RoundButton(JbIcons.close, "Close", solid = true, modifier = Modifier.align(Alignment.TopEnd).padding(18.dp), onClick = onDismiss)
        Box(Modifier.align(Alignment.BottomStart).padding(start = 28.dp)) { FaceCircle(p.name, 84.dp, p.picture(api), id = p.id) }
    }
    // scrolls when the screen is too short for all of it
    Column(Modifier.weight(1f, fill = false).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 28.dp)) {
        Row(Modifier.padding(top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(p.name, fontSize = 28.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.7).sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false))
            Spacer(Modifier.width(12.dp))
            when {
                p.paused -> StatusChip("Paused", bad)
                p.offHours() -> StatusChip("Off hours", warn)
                online -> StatusChip("Online", good)
                p.admin -> StatusChip("Admin", lavender)
            }
        }
        Text(when {
            online && now != null -> "Signed in now on ${now.device}"
            p.lastSeen != null -> "Last seen ${agoText(p.lastSeen)}"
            else -> "Hasn't signed in yet"
        }, fontSize = 14.5.sp, color = Jb.textDim, modifier = Modifier.padding(top = 6.dp))
        if (film != null) NowCard(api, film, Modifier.padding(top = 22.dp))
        GroupCard(Modifier.padding(top = 18.dp)) {
            GroupRow("Can download films", "To watch on a phone without internet; off until you allow it", JbIcons.download, Modifier.startFocus(first),
                onClick = { onDownloads(!p.downloads) }) { RailSwitch(p.downloads) }
            RowLine()
            GroupRow("Can ask for films", "Films and shows that aren't here yet, when New films by themselves is on", JbIcons.plus,
                onClick = { onRequests(!p.requests) }) { RailSwitch(p.requests) }
            RowLine()
            GroupRow(if (isMe) "Change your password" else "Change password", "Or leave it empty for one-tap sign in", JbIcons.lock, onClick = onPassword) { Chevron() }
            // admins are never held to hours, so only the others get them
            if (!isMe && !p.admin) {
                RowLine()
                GroupRow("Watching hours", hoursSummary(p.hours), JbIcons.moon, onClick = onHours) { Chevron() }
            }
            if (!isMe) {
                RowLine()
                GroupRow(if (p.paused) "Allow ${p.name} again" else "Pause ${p.name}",
                    if (p.paused) "They can sign in and watch again" else "Blocks watching until you allow them again",
                    if (p.paused) JbIcons.playLine else JbIcons.pauseLine, onClick = onPause) { Chevron() }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
    if (!isMe) Column(Modifier.fillMaxWidth().padding(horizontal = 28.dp)) {
        RowLine()
        Row(Modifier.fillMaxWidth().padding(vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Profile, history and favourites", fontSize = 13.5.sp, color = Jb.textFaint, modifier = Modifier.weight(1f), maxLines = 1)
            GlassButton("Remove ${p.name}", JbIcons.trash, onRemove, small = true, tint = bad)
        }
    }
}

/** What someone is watching, small: the film's picture, its name, how far in and where. */
@Composable
private fun NowCard(api: Jellyfin, s: Admin.Watching, modifier: Modifier) {
    val shape = RoundedCornerShape(16.dp)
    Row(modifier.fillMaxWidth().clip(shape).background(panelFill).border(1.dp, hairline, shape).padding(14.dp),
        verticalAlignment = Alignment.CenterVertically) {
        val pic = s.item?.let { api.backdrop(it, 320) } ?: s.filmId?.let { api.image(it, "Backdrop", 320, null) }
        Box(Modifier.size(84.dp, 50.dp).clip(RoundedCornerShape(9.dp)).background(glass)) {
            if (pic != null) AsyncImage(pic, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(s.film.orEmpty(), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val at = if (s.positionMs > 0) app.sykino.client.data.formatClock(s.positionMs) + " in" else null
            Text(listOfNotNull(at, s.device, (if (s.converted) "Converting" else "Original") + (s.quality?.let { " $it" } ?: "")).joinToString(" · "),
                fontSize = 12.5.sp, color = Jb.textFaint, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
            Progress(s.progress, Modifier.padding(top = 9.dp))
        }
    }
}

/** How far in: a thin lavender-to-rose line on a faint track. */
@Composable
internal fun Progress(f: Float, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(3.dp)).background(Color.White.copy(alpha = 0.13f))) {
        Box(Modifier.fillMaxHeight().fillMaxWidth(f.coerceIn(0f, 1f)).clip(RoundedCornerShape(3.dp)).background(railGradient))
    }
}

/** "Add person": an adult or a child, as two rows to pick from. */
@Composable
internal fun AddChooser(onPick: (kids: Boolean) -> Unit, onDismiss: () -> Unit) =
    RailDialog("Who is this for?", null, {}, onDismiss, detail = "You can change what they see later.") {
        val first = rememberStartFocus()
        GroupCard {
            GroupRow("An adult", "Sees every film and show", JbIcons.user, Modifier.startFocus(first), onClick = { onPick(false) }) { Chevron() }
            RowLine()
            GroupRow("A child", "Only family films, nothing scary", JbIcons.spark, onClick = { onPick(true) }) { Chevron() }
        }
    }

// ---- Features: a list like User settings, and the picked one explained beside it -----------------

internal class FeatureTile(
    val section: String, val title: String, val line: String, val about: String, val icon: ImageVector,
    val from: Color, val to: Color, val on: Boolean,
    // a word when it isn't simply on or off: "Needs a plugin", "Switching…"
    val note: String?, val picture: DrawScope.(Color) -> Unit, val onClick: () -> Unit,
)

/**
 * The features: PC and TV get the list with a preview of the picked one beside it (as User settings
 * does); a phone gets the list, a feature opening in place.
 */
@Composable
internal fun FeatureList(tiles: List<FeatureTile>, compact: Boolean) {
    // a phone starts with them all closed; beside the list, the first is shown
    var picked by remember(compact) { mutableStateOf(if (compact) -1 else 0) }
    val sections = tiles.withIndex().groupBy { it.value.section }
    @Composable
    fun list(modifier: Modifier) = Column(modifier, verticalArrangement = Arrangement.spacedBy(22.dp)) {
        sections.forEach { (name, rows) ->
            Column {
                Eyebrow(name, Modifier.padding(start = 4.dp, bottom = 10.dp))
                GroupCard {
                    rows.forEachIndexed { n, (i, t) ->
                        if (n > 0) RowLine()
                        FeatureRow(t, chosen = !compact && i == picked, open = compact && i == picked) { picked = if (compact && picked == i) -1 else i }
                    }
                }
            }
        }
    }
    if (compact) { list(Modifier.fillMaxWidth()); return }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val listWidth = (maxWidth * 0.46f).coerceIn(340.dp, 460.dp)
        Row(Modifier.fillMaxWidth()) {
            list(Modifier.width(listWidth))
            Spacer(Modifier.width(28.dp))
            Box(Modifier.weight(1f)) {
                Column(Modifier.widthIn(max = 540.dp)) {
                    Eyebrow("Preview", Modifier.padding(start = 4.dp, bottom = 10.dp))
                    androidx.compose.animation.Crossfade(tiles[picked.coerceIn(0, tiles.lastIndex)], animationSpec = tween(220), label = "feature") { t ->
                        FeatureDetail(t)
                    }
                }
            }
        }
    }
}

/** One feature: its icon, name and line; the line picks it, the switch flips it. */
@Composable
private fun FeatureRow(t: FeatureTile, chosen: Boolean, open: Boolean, onPick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val lit by source.collectIsHighlightedAsState()
    val focused by source.collectIsFocusedAsState()
    // a remote moving down the list shows each one in the preview
    LaunchedEffect(focused) { if (focused && !open) onPick() }
    val fill by animateColorAsState(
        if (chosen || open) lavender.copy(alpha = 0.07f) else if (lit) Jb.focus.copy(alpha = 0.05f) else Color.Transparent, tween(180), label = "row")
    Column(Modifier.fillMaxWidth().background(fill).animateContentSize()) {
        Row(
            Modifier.fillMaxWidth()
                // the picked one: a violet edge on its left, as in User settings
                .drawBehind { if (chosen) drawRect(lavender, size = Size(3.dp.toPx(), size.height)) }
                .then(if (focused && LocalIsTv.current) Modifier.border(2.dp, Jb.focus) else Modifier)
                .hoverable(source).clickable(interactionSource = source, indication = null, onClick = onPick)
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FeatureIcon(t, 38.dp)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f).padding(end = 10.dp)) {
                Text(t.title, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(t.line, fontSize = 12.5.sp, lineHeight = 17.sp, color = Jb.textFaint, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 1.dp))
            }
            t.note?.let { Text(it, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = warn, maxLines = 1, modifier = Modifier.padding(end = 10.dp)) }
            RailSwitch(t.on, Modifier.clip(RoundedCornerShape(50)).clickable(indication = null,
                interactionSource = remember { MutableInteractionSource() }) { if (!open) onPick(); t.onClick() })
        }
        if (open) FeatureDetail(t, Modifier.padding(start = 12.dp, end = 12.dp, bottom = 14.dp))
    }
}

/** The feature's own colour on a small rounded square, faded to grey while it's off. */
@Composable
private fun FeatureIcon(t: FeatureTile, size: Dp) {
    val tint by animateColorAsState(if (t.on) t.to else Jb.textFaint, tween(220), label = "icon")
    Box(Modifier.size(size).clip(RoundedCornerShape(11.dp)).background(tint.copy(alpha = 0.14f))
        .border(1.dp, tint.copy(alpha = 0.22f), RoundedCornerShape(11.dp)), contentAlignment = Alignment.Center) {
        Image(t.icon, null, Modifier.size(size * 0.5f), colorFilter = ColorFilter.tint(tint))
    }
}

/** The big picture of what a feature does, what it means for everyone, and where it stands. */
@Composable
private fun FeatureDetail(t: FeatureTile, modifier: Modifier = Modifier) {
    val grey = Color(0xFF2A2C34)
    val a = if (t.on) lerp(t.from, railBg, 0.3f) else lerp(t.from, grey, 0.82f)
    val b = if (t.on) lerp(t.to, railBg, 0.45f) else lerp(t.to, grey, 0.82f)
    val shape = RoundedCornerShape(18.dp)
    Column(modifier.fillMaxWidth().clip(shape).background(panelFill).border(1.dp, hairline, shape)) {
        Canvas(Modifier.fillMaxWidth().aspectRatio(120f / 60f).background(Brush.linearGradient(listOf(a, b)))) {
            val s = size.height / 64f
            translate(left = (size.width - 120f * s) / 2f, top = -2f * s) { scale(s, Offset.Zero) { t.picture.invoke(this, a) } }
        }
        Column(Modifier.padding(horizontal = 20.dp, vertical = 18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(t.title, fontSize = 19.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.3).sp, modifier = Modifier.weight(1f, fill = false),
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.width(10.dp))
                when {
                    t.note != null -> StatusChip(t.note, warn)
                    t.on -> StatusChip("On for everyone", good)
                    else -> StatusChip("Off", Jb.textDim)
                }
            }
            Text(t.about, fontSize = 14.sp, lineHeight = 21.sp, color = Jb.textDim, modifier = Modifier.padding(top = 8.dp))
        }
    }
}

private fun DrawScope.pill(x: Float, y: Float, w: Float, h: Float, c: Color, a: Float = 1f) =
    drawRoundRect(c.copy(alpha = a), Offset(x, y), Size(w, h), CornerRadius(h / 2))
private fun DrawScope.box(x: Float, y: Float, w: Float, h: Float, r: Float, c: Color, a: Float = 1f) =
    drawRoundRect(c.copy(alpha = a), Offset(x, y), Size(w, h), CornerRadius(r))
private fun DrawScope.line(path: Path, c: Color, w: Float, a: Float = 1f) =
    drawPath(path, c.copy(alpha = a), style = Stroke(w, cap = StrokeCap.Round, join = StrokeJoin.Round))

/** A search box with a quote, and the matching line of subtitles. */
internal val findLinePicture: DrawScope.(Color) -> Unit = { c ->
    pill(18f, 14f, 84f, 18f, Color.White, 0.95f)
    drawCircle(c, 4f, Offset(29f, 23f), style = Stroke(1.8f))
    pill(37f, 21f, 52f, 4f, c, 0.55f)
    box(26f, 44f, 68f, 14f, 4f, Color.Black, 0.3f)
    pill(34f, 49f, 52f, 4f, Color.White)
}
/** A search box above a row of posters, one picked out. */
internal val storySearchPicture: DrawScope.(Color) -> Unit = { c ->
    pill(16f, 12f, 88f, 16f, Color.White, 0.95f)
    drawCircle(c, 3.5f, Offset(26f, 20f), style = Stroke(1.8f))
    for (i in 0..3) box(18f + i * 22f, 36f, 18f, 26f, 3f, Color.White, if (i == 0) 0.95f else 0.5f)
}
/** A shaky line smoothed out. */
internal val smootherPicture: DrawScope.(Color) -> Unit = {
    line(Path().apply { moveTo(12f, 44f); lineTo(20f, 30f); lineTo(26f, 48f); lineTo(33f, 28f); lineTo(40f, 46f); lineTo(46f, 36f) }, Color.White, 2.4f, 0.5f)
    line(Path().apply { moveTo(50f, 38f); lineTo(56f, 38f); moveTo(53f, 35f); lineTo(56f, 38f); lineTo(53f, 41f) }, Color.White, 1.6f)
    line(Path().apply { moveTo(60f, 38f); cubicTo(72f, 30f, 82f, 46f, 94f, 38f); cubicTo(102f, 33f, 108f, 35f, 110f, 36f) }, Color.White, 3f)
}
/** Two chat bubbles over a scene, one each side. */
internal val chatPicture: DrawScope.(Color) -> Unit = { c ->
    box(14f, 10f, 92f, 52f, 6f, Color.Black, 0.2f)
    box(20f, 18f, 46f, 13f, 6f, Color.White, 0.9f)
    pill(25f, 23f, 30f, 3f, c)
    box(54f, 36f, 46f, 13f, 6f, c, 0.95f)
    pill(60f, 41f, 32f, 3f, Color.White)
}
/** A scene with the Skip intro button in its corner. */
internal val skipPicture: DrawScope.(Color) -> Unit = { c ->
    box(14f, 10f, 92f, 52f, 6f, Color.Black, 0.2f)
    pill(58f, 40f, 42f, 14f, Color.White)
    drawPath(Path().apply { moveTo(66f, 44.5f); lineTo(71f, 47f); lineTo(66f, 49.5f); close() }, c)
    pill(74f, 45.5f, 20f, 3f, c)
}
/** A row of chapter pictures, the one playing picked out, above the seek bar. */
internal val chapterPicture: DrawScope.(Color) -> Unit = { c ->
    for ((i, x) in listOf(12f, 46f, 80f).withIndex()) {
        box(x, 10f, 28f, 17f, 3f, Color.White, if (i == 1) 0.95f else 0.55f)
        drawPath(Path().apply { moveTo(x, 24f); lineTo(x + 8f, 17f); lineTo(x + 14f, 22f); lineTo(x + 19f, 18f); lineTo(x + 28f, 25f); lineTo(x + 28f, 27f); lineTo(x, 27f); close() },
            c.copy(alpha = if (i == 1) 0.6f else 0.35f))
        pill(x, 31f, if (i == 1) 22f else 18f, 3f, Color.White, if (i == 1) 0.9f else 0.45f)
    }
    pill(14f, 48f, 92f, 4f, Color.White, 0.4f)
    pill(14f, 48f, 46f, 4f, Color.White)
    drawCircle(Color.White, 5.5f, Offset(60f, 50f))
}

// ---- Watching hours ---------------------------------------------------------------------------

/** Outside their watching hours right now (by this device's clock). */
internal fun Admin.Person.offHours() = !admin && !paused && !hours.allowsAt(LocalDateTime.now())

/** 19:00 -> "7pm", 19:30 -> "7:30pm", 0 -> "midnight", 12:00 -> "noon". */
internal fun clockText(min: Int): String {
    val m = ((min % 1440) + 1440) % 1440
    if (m == 0) return "midnight"
    if (m == 720) return "noon"
    val h = m / 60 % 12
    return (if (h == 0) "12" else "$h") + (if (m % 60 != 0) ":%02d".format(m % 60) else "") + (if (m < 720) "am" else "pm")
}

/** "7pm" today, "Sat 9am" later in the week. */
private fun whenText(t: LocalDateTime): String {
    val clock = clockText(t.hour * 60 + t.minute)
    return when (t.toLocalDate()) {
        LocalDateTime.now().toLocalDate() -> clock
        LocalDateTime.now().toLocalDate().plusDays(1) -> "tomorrow $clock"
        else -> t.dayOfWeek.getDisplayName(java.time.format.TextStyle.SHORT, java.util.Locale.getDefault()) + " " + clock
    }
}

private fun span(w: Pair<Int, Int>) = if (w.first == w.second && w.first == 0) "all day" else "${clockText(w.first)}–${clockText(w.second)}"

/** "Any time", "Every day 8am–9pm", "Weekdays 4pm–8pm, weekends 9am–10pm", "5 days a week". */
internal fun hoursSummary(h: Hours): String {
    if (h.anyTime) return "Any time"
    val week = DayOfWeek.entries.take(5).map { h.days[it] }
    val weekend = listOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY).map { h.days[it] }
    fun same(l: List<Pair<Int, Int>?>) = l.all { it != null && it == l[0] }
    return when {
        same(week + weekend) -> "Every day ${span(week[0]!!)}"
        same(week) && same(weekend) -> "Weekdays ${span(week[0]!!)}, weekends ${span(weekend[0]!!)}"
        same(week) && weekend.all { it == null } -> "Weekdays ${span(week[0]!!)}, not weekends"
        else -> "${h.days.size} day${if (h.days.size == 1) "" else "s"} a week, set times"
    }
}

/**
 * Setting someone's watching hours: off (any time), or a stretch for each day they may watch.
 * The server holds them to it on every app, so nothing here has to stay running.
 */
@Composable
internal fun HoursDialog(p: Admin.Person, serverOffsetMin: Int?, busy: Boolean, onSave: (Hours) -> Unit, onDismiss: () -> Unit) {
    var days by remember { mutableStateOf(p.hours.days) }
    var limited by remember { mutableStateOf(!p.hours.anyTime) }
    // a sensible start when they're switched on: every day, 8am to 9pm
    val usual = 8 * 60 to 21 * 60
    RailDialog("${p.name}'s watching hours", if (limited && days.isEmpty()) null else "Save",
        onConfirm = { onSave(if (limited) Hours(days) else Hours(emptyMap())) }, onDismiss = onDismiss, busy = busy,
        detail = if (limited) "Outside these times ${p.name} can't sign in or start a film, on any device. A film already playing stops."
            else "${p.name} can watch at any time.",
    ) {
        val first = rememberStartFocus()
        GroupCard {
            GroupRow("Only at set times", null, JbIcons.moon, Modifier.startFocus(first),
                onClick = { limited = !limited; if (limited && days.isEmpty()) days = DayOfWeek.entries.associateWith { usual } }) { RailSwitch(limited) }
        }
        if (limited) GroupCard {
            DayOfWeek.entries.forEachIndexed { i, d ->
                if (i > 0) RowLine()
                DayRow(d, days[d], onChange = { w -> days = if (w == null) days - d else days + (d to w) }, onToggle = {
                    days = if (d in days) days - d else days + (d to (days.values.firstOrNull() ?: usual))
                })
            }
        }
        if (limited && days.isNotEmpty() && days.size > 1 && days.values.toSet().size > 1) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            // copy Monday's (or the first day's) times to every day that's on
            val pick = days.toSortedMap().values.first()
            GlassButton("Same times every day", null, { days = days.mapValues { pick } }, small = true)
        }
        if (limited && days.isEmpty()) Text("Pick at least one day, or switch set times off.", fontSize = 13.sp, color = warn)
        // the server keeps the times by its own clock
        val here = java.time.ZoneId.systemDefault().rules.getOffset(java.time.Instant.now()).totalSeconds / 60
        if (limited && serverOffsetMin != null && serverOffsetMin != here) {
            val diff = here - serverOffsetMin
            val hrs = (if (Math.abs(diff) % 60 == 0) "${Math.abs(diff) / 60} hour" else "${Math.abs(diff)} minute") + if (Math.abs(diff) != 60 && Math.abs(diff) != 1) "s" else ""
            Text("Your server's clock is $hrs ${if (diff > 0) "behind" else "ahead of"} this device (its time zone isn't set), so these times would " +
                "start $hrs ${if (diff > 0) "late" else "early"}. Set the server's time zone to fix it.",
                fontSize = 13.sp, color = warn, lineHeight = 18.sp)
        }
    }
}

/** A day: on or off, and from when until when (half-hour steps); the times go below on a narrow screen. */
@Composable
private fun DayRow(d: DayOfWeek, w: Pair<Int, Int>?, onChange: (Pair<Int, Int>?) -> Unit, onToggle: () -> Unit) =
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
        val narrow = maxWidth < 340.dp
        @Composable fun times() = Row(verticalAlignment = Alignment.CenterVertically) {
            if (w == null) Text("Not this day", fontSize = 13.sp, color = Jb.textFaint)
            else {
                Stepper(w.first) { onChange(it to w.second) }
                Text("–", fontSize = 14.sp, color = Jb.textFaint, modifier = Modifier.padding(horizontal = 2.dp))
                Stepper(w.second) { onChange(w.first to it) }
            }
        }
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(d.getDisplayName(java.time.format.TextStyle.SHORT, java.util.Locale.getDefault()), fontSize = 14.5.sp, fontWeight = FontWeight.Medium,
                    color = if (w != null) Jb.text else Jb.textFaint, modifier = Modifier.width(42.dp))
                Box(Modifier.clip(RoundedCornerShape(50)).clickable(onClick = onToggle).padding(4.dp)) { RailSwitch(w != null) }
                Spacer(Modifier.weight(1f))
                if (!narrow || w == null) times()
            }
            if (narrow && w != null) Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.End) { times() }
        }
    }

/** A time with − and + either side, half an hour a press. */
@Composable
private fun Stepper(min: Int, onChange: (Int) -> Unit) = Row(verticalAlignment = Alignment.CenterVertically) {
    RoundButton(JbIcons.minus, "Earlier", size = 28.dp) { onChange((min - 30 + 1440) % 1440) }
    Text(clockText(min), fontSize = 13.5.sp, fontWeight = FontWeight.Medium, maxLines = 1, softWrap = false,
        textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.width(62.dp))
    RoundButton(JbIcons.plus, "Later", size = 28.dp) { onChange((min + 30) % 1440) }
}
