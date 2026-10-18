// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.zIndex
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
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
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.sykino.client.LocalPlatform
import app.sykino.client.data.Jellyfin
import app.sykino.client.data.Settings
import app.sykino.client.data.Updater
import kotlinx.coroutines.launch

/** One setting: its name, a short line, its icon, its answers (short words), which is on, its picture, and what picking does. */
private class Setting(
    val name: String, val help: String, val icon: ImageVector,
    val answers: List<String>, val current: Int,
    val picture: @Composable (option: Int, modifier: Modifier) -> Unit,
    /** A yes / no setting is a switch; [answers] are then "Off" and "On". */
    val switch: Boolean = false,
    /** Its own way of answering in place of the answer chips (Home rows: dragging them into order). */
    val answering: (@Composable () -> Unit)? = null,
    val set: (Int) -> Unit,
) {
    val answer get() = answers[current]
}

/** A few settings that belong together, by where they show (Home, Film pages, Player, Everywhere). */
private class Group(val name: String, val icon: ImageVector, val settings: List<Setting>)

/** Everything a layout draws from: the settings, which one is shown, and the ways out. */
private class Page(
    val groups: List<Group>, val shown: Int, val onShow: (Int) -> Unit, val about: Boolean, val onAbout: (Boolean) -> Unit,
    val who: String, val onBack: () -> Unit, val aboutBody: @Composable () -> Unit, val compact: Boolean, val tv: Boolean, val phone: Boolean,
) {
    val all = groups.flatMap { it.settings }
    val cur get() = all[shown.coerceIn(0, all.lastIndex)]
    val groupAt get() = groups.indexOfFirst { cur in it.settings }
    fun groupOf(x: Setting) = groups.firstOrNull { x in it.settings }?.name ?: ""
}

/** The film the pictures are drawn on, kept while the app runs so it doesn't change every visit. */
private var ownScene: Pair<String, Scene>? = null

/**
 * User settings: the settings in their groups down a rail on the left, the open one to its right. Every setting shows a live picture of itself, drawn on
 * a film from the user's own library (Big Buck Bunny until that has loaded, or if there is none).
 * Subtitles and sound are set in the player itself.
 * [startTopic]: 0 How it looks, 1 Party cards, 2 About. [startSetting]: the setting open first (in rail order).
 */
@Composable
fun SettingsScreen(api: Jellyfin, settings: Settings, updater: UpdateState, onChangeServer: () -> Unit, onBack: () -> Unit, startTopic: Int = -1, startSetting: Int = 0) {
    var credits by remember { mutableStateOf(false) }
    var about by remember { mutableStateOf(startTopic == 2) }
    // -1: Party cards, found once the groups are known
    var shown by remember { mutableStateOf(if (startTopic == 1) -1 else startSetting) }
    // Home rows: the row last picked (it's the one Left and Right move)
    var homeLit by remember { mutableStateOf(0) }
    val owner = api.session.serverUrl + "|" + api.session.userId
    var scene by remember { mutableStateOf(ownScene?.takeIf { it.first == owner }?.second ?: defaultScene) }
    LaunchedEffect(owner) {
        if (ownScene?.first == owner) return@LaunchedEffect
        // not the film the app ships with: a picture of it would look like nothing had loaded
        val items = runCatching { api.randomBackdrops(10) }.getOrNull().orEmpty().filter { api.backdrop(it, 400) != null && it.name != defaultScene.film }
        val main = items.firstOrNull() ?: return@LaunchedEffect
        val meta = listOfNotNull(main.year?.toString(), (main.runTimeTicks / 600_000_000L).takeIf { it > 0 }?.let { "$it min" },
            main.genres.firstOrNull(), main.officialRating).joinToString(" · ")
        val own = Scene(api.backdrop(main, 1280), main.name, meta,
            posters = items.mapNotNull { api.poster(it, 300) }, stills = items.mapNotNull { api.backdrop(it, 480) }, names = items.map { it.name })
        ownScene = owner to own
        scene = own
    }
    BoxWithConstraints(Modifier.fillMaxSize().background(railBg)) {
        BackHandler(onBack = { if (credits) credits = false else onBack() })
        if (credits) { CreditsScreen { credits = false }; return@BoxWithConstraints }
        fun pic(look: Look): @Composable (Int, Modifier) -> Unit = { i, m -> SettingPicture(look, i, scene, m, corner = 0.dp) }
        fun yes(on: Boolean) = if (on) 1 else 0
        // grouped by where each one shows: Home, a film's page, the player, and everywhere
        val groups = listOf(
            Group("Home", JbIcons.home, listOf(
                settings.homeOrder.let { order ->
                    fun move(from: Int, to: Int) {
                        settings.homeOrder = order.toMutableList().apply { add(to, removeAt(from)) }
                        homeLit = to
                    }
                    // short names on a phone, where the rows stand in a column next to the settings
                    val short = maxWidth < 600.dp
                    val labels = order.map { if (!short) it.label else when (it) {
                        Settings.HomeRowKind.Resume -> "Continue"; Settings.HomeRowKind.Recent -> "Recent"; Settings.HomeRowKind.Shows -> "Episodes"; else -> it.label } }
                    Setting("Home rows",
                        if (LocalIsTv.current) "Home's rows, top first. OK picks one up, Left and Right move it, OK puts it down"
                        else "Home's rows, top first. Drag one to where it should go", JbIcons.rows,
                        labels, homeLit.coerceIn(0, order.lastIndex), { i, m -> HomeRowsPicture(order, i, scene, m) },
                        answering = { RowOrder(labels, homeLit.coerceIn(0, order.lastIndex), small = short, vertical = short, onLit = { homeLit = it }, onMove = ::move) }) { homeLit = it }
                },
                Setting("Party cards", "On Home, above Continue watching; click one to join", JbIcons.people,
                    listOf("Name in a corner", "Darker picture", "Band at the bottom"), settings.roomStyle.ordinal,
                    { i, m -> PartyHomePicture(i, settings.roomShare, scene, m, corner = 0.dp) }) { settings.roomStyle = Settings.RoomStyle.entries[it] },
                Setting("Film names", "Names under posters. Off keeps Home, Movies and Shows clean", JbIcons.list,
                    listOf("Off", "On"), yes(settings.showTitles), pic(Look.Names), switch = true) { settings.showTitles = it == 1 },
            )),
            Group("Film pages", JbIcons.film, listOf(
                Setting("Quality labels", "How a film's page shows 4K, Dolby and its languages", JbIcons.stack,
                    listOf("Labels", "List", "Glass", "Badges"), settings.filmDetails.ordinal, pic(Look.FilmInfo)) { settings.filmDetails = Settings.FilmDetails.entries[it] },
                Setting("Director and writers", "Tucked away so the film's page stays calm", JbIcons.info,
                    listOf("More info link", "About button"), settings.filmFacts.ordinal, pic(Look.FilmFacts)) { settings.filmFacts = Settings.FilmFacts.entries[it] },
            )),
            Group("Player", JbIcons.playLine, listOf(
                Setting("Play buttons", "Where play, pause and skip sit in the player", JbIcons.playLine,
                    Settings.ControlsAt.entries.map { it.short }, settings.controlsAt.ordinal, pic(Look.Controls)) { settings.controlsAt = Settings.ControlsAt.entries[it] },
                Setting("Player buttons", "How the buttons around the film look. Play, pause and skip stay the same", JbIcons.palette,
                    Settings.PlayerButtons.entries.map { it.short }, settings.playerButtons.ordinal, pic(Look.Buttons)) { settings.playerButtons = Settings.PlayerButtons.entries[it] },
            )),
            Group("Everywhere", JbIcons.spark, listOf(
                Setting("Smooth animations", "Off: no moving backdrops, glows or slides anywhere, so older TVs and phones run smoothly", JbIcons.spark,
                    listOf("Off", "On"), yes(!settings.performance), pic(Look.Motion), switch = true) { settings.performance = it == 0 },
            )),
        )
        if (shown < 0) shown = groups.flatMap { it.settings }.indexOfFirst { it.name == "Party cards" }.coerceAtLeast(0)
        if (app.sykino.client.TourProbe.on) androidx.compose.runtime.DisposableEffect(Unit) {
            app.sykino.client.TourProbe.showSetting = { shown = it; about = false }
            onDispose { app.sykino.client.TourProbe.showSetting = null }
        }
        val page = Page(groups, shown, { shown = it; about = false }, about, { about = it },
            api.session.userName.ifEmpty { "You" }, onBack, { AppInfo(api, updater, compact = maxWidth < 900.dp, onChangeServer) { credits = true } },
            compact = maxWidth < 900.dp, tv = LocalIsTv.current, phone = maxWidth < 600.dp)
        CompositionLocalProvider(LocalApi provides api) {
            Box(Modifier.fillMaxSize().safeDrawingPadding()) {
                RailLayout(page)
            }
        }
    }
}

/* ------------------------------------------------------------------ shared pieces */

/** Back, then Settings and whose they are. */
@Composable
private fun Head(p: Page, modifier: Modifier = Modifier) = Row(modifier, verticalAlignment = Alignment.CenterVertically) {
    RoundButton(JbIcons.back, "Back", size = 38.dp, onClick = p.onBack)
    Spacer(Modifier.width(12.dp))
    Column {
        Text("Settings", fontSize = 20.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.4).sp, maxLines = 1)
        Text("${p.who} · kept on this device", fontSize = 12.sp, color = Jb.textFaint, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * Something the mouse, a finger or the remote can pick, with the remote's ring and a hover tint.
 * [onFocus] runs when the remote lands on it; [onStep] gets Left (-1) and Right (+1).
 */
@Composable
private fun Hit(
    onClick: () -> Unit, shape: Shape, modifier: Modifier = Modifier, onFocus: (() -> Unit)? = null, onStep: ((Int) -> Unit)? = null,
    content: @Composable BoxScope.(lit: Boolean) -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    val lit by source.collectIsHighlightedAsState()
    val focused by source.collectIsFocusedAsState()
    val tv = LocalIsTv.current
    LaunchedEffect(focused) { if (focused) onFocus?.invoke() }
    Box(modifier.clip(shape).focusRing(focused && tv, shape)
        .then(if (onStep == null) Modifier else Modifier.onPreviewKeyEvent { e ->
            val by = when (e.key) { Key.DirectionLeft -> -1; Key.DirectionRight -> 1; else -> return@onPreviewKeyEvent false }
            if (e.type == KeyEventType.KeyDown) onStep(by)
            true
        })
        .hoverable(source).clickable(interactionSource = source, indication = null, onClick = onClick)) { content(lit) }
}

/** A two-part switch at the top of most layouts: the settings, or About. */
@Composable
private fun SettingsOrAbout(p: Page, modifier: Modifier = Modifier) {
    val start = rememberStartFocus(p.tv)
    Row(modifier.clip(CircleShape).background(glass).border(1.dp, hairline, CircleShape).padding(4.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        listOf("Settings", "About").forEachIndexed { i, label ->
            val on = (i == 1) == p.about
            PartTab(label, on, Modifier.widthIn(min = 92.dp).then(if (on) Modifier.startFocus(start) else Modifier)) { p.onAbout(i == 1) }
        }
    }
}

/** A part in a segmented control: champagne when it's open. On a TV the remote opens it just by landing on it. */
@Composable
private fun PartTab(label: String, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val lit by source.collectIsHighlightedAsState()
    val focused by source.collectIsFocusedAsState()
    val tv = LocalIsTv.current
    LaunchedEffect(focused) { if (focused && tv && !on) onClick() }
    Box(modifier.height(36.dp).clip(CircleShape).then(if (on) Modifier.background(railGradient) else Modifier.background(if (lit) glassLit else Color.Transparent))
        .focusRing(focused && tv, CircleShape)
        .hoverable(source).clickable(interactionSource = source, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center) {
        Text(label, fontSize = 13.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Medium,
            color = if (on) railBg else if (lit) Jb.text else Jb.textDim, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 12.dp))
    }
}

/** An answer as a pill: champagne when it's the one picked. */
@Composable
private fun Chip(label: String, on: Boolean, onClick: () -> Unit) =
    Hit(onClick, CircleShape, Modifier.background(if (on) Color(0xFFF6E4BD) else Color.White.copy(alpha = 0.07f))) { lit ->
        Text(label, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false,
            color = if (on) Jb.onAccent else if (lit) Jb.text else Jb.textDim, modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp))
    }

/** Every answer of [s] as pills. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Answers(s: Setting, modifier: Modifier = Modifier, center: Boolean = false) =
    FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(6.dp, if (center) Alignment.CenterHorizontally else Alignment.Start),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        s.answers.forEachIndexed { i, a -> Chip(a, i == s.current) { s.set(i) } }
    }

/** How long a new picture or answer takes to fade in (none with Smooth animations off). */
@Composable
private fun fadeMs() = if (LocalPerformance.current) 0 else 240

/**
 * Every setting's picture, stacked. The open one is built first and the rest a moment later, so each
 * one's films have loaded before it's first shown. A newly opened picture fades in over the one before,
 * which stays fully drawn underneath until it's covered (no dip to the dark behind). Hidden ones aren't drawn.
 */
@Composable
private fun PictureStack(p: Page, modifier: Modifier) = Box(modifier) {
    val open = p.shown.coerceIn(0, p.all.lastIndex)
    var all by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { kotlinx.coroutines.delay(350); all = true }
    val ms = fadeMs()
    p.all.forEachIndexed { i, s ->
        val on = i == open
        if (on || all) androidx.compose.runtime.key(s.name) {
            // coming in: fades up over the rest; going out: stays until the new one has covered it
            val a by animateFloatAsState(if (on) 1f else 0f,
                if (on) tween(ms, easing = FastOutSlowInEasing) else androidx.compose.animation.core.snap(delayMillis = ms), label = "picture")
            Box(Modifier.matchParentSize().zIndex(if (on) 1f else 0f)
                .graphicsLayer { alpha = a }.drawWithContent { if (a > 0f) drawContent() }) {
                AnswerPicture(s, ms)
            }
        }
    }
}

/** A setting's picture with its answer; a new answer fades in over the old one the same way. */
@Composable
private fun AnswerPicture(s: Setting, ms: Int) =
    AnimatedContent(s.current, Modifier.fillMaxSize(), label = "answer", transitionSpec = {
        fadeIn(tween(ms, easing = FastOutSlowInEasing)) togetherWith fadeOut(androidx.compose.animation.core.snap(delayMillis = ms))
    }) { answer -> s.picture(answer, Modifier.fillMaxSize()) }

/** About: updates, servers and licences. */
@Composable
private fun AboutBody(p: Page, modifier: Modifier = Modifier) = Column(modifier.widthIn(max = 560.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
    p.aboutBody()
}

/** About's big logo, its beam sweeping slowly inside the tile like a searchlight (still with Smooth animations off). */
@Composable
private fun AboutLogo(size: androidx.compose.ui.unit.Dp, modifier: Modifier = Modifier) =
    if (LocalPerformance.current) LogoMark(size, modifier) else LogoLoader(size, modifier)

/* ------------------------------------------------------------------ the layout: a rail on the left */

/**
 * The settings down the left in their groups, each group under its name; the open one is lit and its
 * picture and answers stand to its right (a phone has [PhoneStrip] instead).
 * The remote coming into the rail always lands on the open setting, so Left from its answers goes back to it.
 */
@Suppress("DEPRECATION")
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
private fun Rail(p: Page, modifier: Modifier = Modifier) {
    val focus = remember(p.all.size) { List(p.all.size) { androidx.compose.ui.focus.FocusRequester() } }
    val open = p.shown.coerceIn(0, p.all.lastIndex)
    val shape = RoundedCornerShape(20.dp)
    Column(modifier.clip(shape).background(Color(0xD8101014)).border(1.dp, hairline2, shape)
        .enterOpen { focus[open] }
        .verticalScroll(rememberScrollState()).padding(8.dp)) {
        var at = 0
        p.groups.forEachIndexed { g, group ->
            Text(group.name.uppercase(), fontSize = 11.sp, color = Jb.textFaint, fontWeight = FontWeight.SemiBold, letterSpacing = 1.3.sp,
                maxLines = 1, modifier = Modifier.padding(start = 10.dp, end = 10.dp, top = if (g == 0) 6.dp else 14.dp, bottom = 5.dp))
            group.settings.forEach { x ->
                val i = at++
                RailItem(p, x, i == open, Modifier.focusRequester(focus[i])) { p.onShow(i) }
            }
        }
    }
}

/** Every focus coming into this group goes to [to]. */
@Suppress("DEPRECATION")
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
private fun Modifier.enterOpen(to: () -> androidx.compose.ui.focus.FocusRequester): Modifier =
    focusProperties { enter = { to() } }.focusGroup()

/** One setting in the rail: its icon, its name and (on wider screens) what it's set to. Picking it only opens it. */
@Composable
private fun RailItem(p: Page, x: Setting, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    // the light moves down: one row's cream fades out as the next one's fades in
    val fill by animateColorAsState(if (on) Color(0xFFF6E4BD) else Color(0x00F6E4BD), tween(200), label = "fill")
    val shape = RoundedCornerShape(12.dp)
    Hit(onClick, shape,
        modifier.fillMaxWidth().height(40.dp)
            .drawBehind { drawRoundRect(fill, cornerRadius = androidx.compose.ui.geometry.CornerRadius(12.dp.toPx())) },
        // the remote opens a setting by landing on it. Not a mouse: its click gives focus first
        onFocus = if (p.tv) onClick else null) { lit ->
        val ink by animateColorAsState(if (on) Jb.onAccent else if (lit) Jb.text else Jb.textDim, tween(200), label = "ink")
        Row(Modifier.fillMaxSize().padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Image(x.icon, x.name, Modifier.size(18.dp), colorFilter = ColorFilter.tint(ink))
            Spacer(Modifier.width(11.dp))
            Text(x.name, fontSize = 13.5.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Medium, color = ink,
                maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            // what it's set to, so the whole rail reads at a glance (Home rows has no one answer)
            if (!p.compact && x.answering == null) {
                Spacer(Modifier.width(8.dp))
                Text(x.answer, fontSize = 12.sp, color = if (on) Jb.onAccent.copy(alpha = 0.7f) else Jb.textFaint,
                    maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 110.dp))
            }
        }
    }
}

/** The open setting's group, name, a short line and its answers, in a card that glides to each one's size. */
@Composable
private fun AnswerCard(p: Page, modifier: Modifier, named: Boolean = true) {
    val ms = fadeMs()
    Box(modifier.widthIn(max = 560.dp).clip(RoundedCornerShape(18.dp)).background(Color(0xF0101014)).border(1.dp, hairline2, RoundedCornerShape(18.dp)),
        contentAlignment = Alignment.Center) {
        AnimatedContent(p.shown.coerceIn(0, p.all.lastIndex), label = "bubble", contentAlignment = Alignment.Center, transitionSpec = {
            (fadeIn(tween(ms, delayMillis = ms / 4)) togetherWith fadeOut(tween(ms / 2)))
                .using(SizeTransform(clip = false) { _, _ -> tween(ms, easing = FastOutSlowInEasing) })
        }) { i ->
            val x = p.all[i]
            Column(Modifier.padding(horizontal = if (p.phone) 12.dp else 16.dp, vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                // a phone has no title over the picture: the card names it (its group, as the rail splits them, then itself)
                if (named) {
                    Text(p.groupOf(x).uppercase(), fontSize = 10.5.sp, color = Jb.textFaint,
                        fontWeight = FontWeight.SemiBold, letterSpacing = 1.3.sp, maxLines = 1)
                    Text(x.name, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    Text(x.help, fontSize = 12.sp, color = Jb.textFaint, textAlign = TextAlign.Center)
                }
                x.answering.let { if (it != null) it() else Answers(x, center = true) }
            }
        }
    }
}

/** The open setting's title over its side: its group, its name large, and the short line about it. */
@Composable
private fun SettingTitle(p: Page, modifier: Modifier = Modifier) {
    val ms = fadeMs()
    AnimatedContent(p.shown.coerceIn(0, p.all.lastIndex), modifier, label = "title", contentAlignment = Alignment.TopStart, transitionSpec = {
        fadeIn(tween(ms, delayMillis = ms / 4)) togetherWith fadeOut(tween(ms / 2))
    }) { i ->
        val x = p.all[i]
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(p.groupOf(x).uppercase(), fontSize = 11.sp, color = Jb.textFaint, fontWeight = FontWeight.SemiBold, letterSpacing = 1.3.sp, maxLines = 1)
            Text(x.name, fontSize = if (p.compact) 22.sp else 26.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.5).sp, maxLines = 1,
                overflow = TextOverflow.Ellipsis)
            Text(x.help, fontSize = 13.sp, color = Jb.textDim, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

/**
 * PC, TV and tablets: Back and Settings at the top left with the rail straight under them, from the top of
 * the page down; on the right the open setting's title, its picture, and its answers under it.
 */
@Composable
private fun WideSettings(p: Page) {
    Row(Modifier.fillMaxSize().padding(horizontal = if (p.compact) 16.dp else 26.dp, vertical = if (p.compact) 16.dp else 20.dp),
        horizontalArrangement = Arrangement.spacedBy(if (p.compact) 16.dp else 24.dp)) {
        Column(Modifier.width(if (p.compact) 220.dp else 300.dp).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Head(p)
            Rail(p, Modifier.fillMaxWidth().weight(1f, fill = false))
        }
        Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                SettingTitle(p, Modifier.weight(1f).padding(top = 2.dp))
                Spacer(Modifier.width(16.dp))
                SettingsOrAbout(p)
            }
            // the setting's picture, framed and smaller than its side, so a change to it shows plainly
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                PictureStack(p, Modifier.widthIn(max = 1100.dp).aspectRatio(16f / 9f, matchHeightConstraintsFirst = true)
                    .clip(RoundedCornerShape(18.dp)).border(1.dp, hairline2, RoundedCornerShape(18.dp)))
            }
            // the answers' room is fixed, so the picture above keeps one size and place for every setting
            Box(Modifier.fillMaxWidth().height(64.dp), contentAlignment = Alignment.BottomCenter) {
                AnswerCard(p, Modifier.wrapContentHeight(Alignment.Bottom, unbounded = true), named = false)
            }
        }
    }
}

/**
 * A phone's settings: a strip across the top that slides sideways, each group's name over its settings, every
 * setting a tile with its icon and name. The open one turns cream with a bar under it, and slides to the middle.
 */
@Composable
private fun PhoneStrip(p: Page) {
    val open = p.shown.coerceIn(0, p.all.lastIndex)
    val scroll = rememberScrollState()
    // the strip's whole length and each tile in it, so the open one can be slid to the middle
    val tiles = remember(p.all.size) { arrayOfNulls<androidx.compose.ui.layout.LayoutCoordinates>(p.all.size) }
    var strip by remember { mutableStateOf<androidx.compose.ui.layout.LayoutCoordinates?>(null) }
    var width by remember { mutableStateOf(0) }
    // how many tiles have been placed: the slide waits for the open one's
    var placed by remember { mutableStateOf(0) }
    val still = LocalPerformance.current
    LaunchedEffect(open, width, strip, placed) {
        val all = strip ?: return@LaunchedEffect
        val t = tiles[open]?.takeIf { it.isAttached && all.isAttached } ?: return@LaunchedEffect
        val x = all.localPositionOf(t, androidx.compose.ui.geometry.Offset.Zero).x
        val to = (x - (width - t.size.width) / 2f).toInt().coerceIn(0, scroll.maxValue)
        if (still) scroll.scrollTo(to) else scroll.animateScrollTo(to)
    }
    Row(Modifier.fillMaxWidth().onSizeChanged { width = it.width }.horizontalScroll(scroll)
        .onGloballyPositioned { strip = it }, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        var at = 0
        p.groups.forEach { group ->
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(group.name.uppercase(), fontSize = 10.5.sp, color = Jb.textFaint, fontWeight = FontWeight.SemiBold, letterSpacing = 1.2.sp,
                    maxLines = 1, softWrap = false, modifier = Modifier.padding(start = 4.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    group.settings.forEach { x ->
                        val i = at++
                        val on = i == open
                        val fill by animateColorAsState(if (on) Color(0xFFF6E4BD) else glass, tween(200), label = "fill")
                        val shape = RoundedCornerShape(14.dp)
                        Column(Modifier.width(84.dp).onGloballyPositioned { if (tiles[i] == null) placed++; tiles[i] = it }, horizontalAlignment = Alignment.CenterHorizontally) {
                            Hit({ p.onShow(i) }, shape, Modifier.fillMaxWidth().height(74.dp)
                                .drawBehind { drawRoundRect(fill, cornerRadius = androidx.compose.ui.geometry.CornerRadius(14.dp.toPx())) }
                                .border(1.dp, if (on) Color.Transparent else hairline, shape)) { lit ->
                                val ink by animateColorAsState(if (on) Jb.onAccent else if (lit) Jb.text else Jb.textDim, tween(200), label = "ink")
                                Column(Modifier.fillMaxSize().padding(horizontal = 6.dp, vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterVertically)) {
                                    Image(x.icon, null, Modifier.size(20.dp), colorFilter = ColorFilter.tint(ink))
                                    Text(x.name, fontSize = 11.5.sp, lineHeight = 13.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Medium, color = ink,
                                        textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                }
                            }
                            // the bar under the open one: this is the setting shown below
                            val bar by animateFloatAsState(if (on) 1f else 0f, tween(220, easing = FastOutSlowInEasing), label = "bar")
                            Box(Modifier.padding(top = 5.dp).width(28.dp).height(3.dp).graphicsLayer { alpha = bar; scaleX = bar }
                                .clip(CircleShape).background(Color(0xFFF6E4BD)))
                        }
                    }
                }
            }
        }
    }
}

/** Settings beside the rail on wide screens; a phone, and About, under the page's own heading. */
@Composable
private fun RailLayout(p: Page) {
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize()) { CalmGlow() }
        // About sits under the night sky
        if (p.about) NightSky(still = LocalPerformance.current)
        if (!p.about && !p.phone) WideSettings(p)
        else Column(Modifier.fillMaxSize().padding(horizontal = if (p.compact) 16.dp else 26.dp, vertical = if (p.compact) 16.dp else 20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            if (p.compact) { Head(p); SettingsOrAbout(p, Modifier.fillMaxWidth()) }
            else Row(verticalAlignment = Alignment.CenterVertically) { Head(p); Spacer(Modifier.weight(1f)); SettingsOrAbout(p) }
            if (p.about && p.compact) Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(top = 8.dp)) {
                AboutBody(p)
                // a phone has no side to spare: the logo stands under the cards, in the open sky
                AboutLogo(150.dp, Modifier.align(Alignment.CenterHorizontally).padding(top = 56.dp, bottom = 40.dp))
            }
            // wider screens: the cards on the left, the logo in the middle of the sky on the right
            else if (p.about) Row(Modifier.weight(1f).fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                // the screen in two halves: the cards in the middle of the left one, the logo in the middle of the right;
                // the cards scroll when taller than the screen
                BoxWithConstraints(Modifier.weight(1f).fillMaxHeight()) {
                    val room = maxHeight
                    Box(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).heightIn(min = room), contentAlignment = Alignment.Center) {
                        AboutBody(p, Modifier.width(if (p.tv) 500.dp else 540.dp).padding(vertical = 12.dp))
                    }
                }
                BoxWithConstraints(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
                    AboutLogo((minOf(maxWidth, maxHeight) * 0.55f).coerceIn(140.dp, 340.dp))
                }
            }
            else if (p.phone) {
                // a phone: every setting by name in a strip across the top, then the open one's picture and its
                // answers the full width below; it all scrolls on a short screen
                Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    PhoneStrip(p)
                    PictureStack(p, Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(16.dp)).border(1.dp, hairline2, RoundedCornerShape(16.dp)))
                    AnswerCard(p, Modifier.fillMaxWidth())
                }
            }
        }
    }
}

/* ------------------------------------------------------------------ About */

/** The day a version was made, read from its name ("2026.10.16-1945" → "16 Oct 2026"). */
private fun releaseDay(versionName: String): String? {
    val m = Regex("""(\d{4})\.(\d{2})\.(\d{2})""").find(versionName) ?: return null
    val (y, mo, d) = m.destructured
    val month = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec").getOrNull(mo.toInt() - 1) ?: return null
    return "${d.toInt()} $month $y"
}

/** Version and updates, the latest changes, then links, servers and licences. */
@Composable
private fun AppInfo(api: Jellyfin, updater: UpdateState, compact: Boolean, onChangeServer: () -> Unit, onCredits: () -> Unit) {
    val platform = LocalPlatform.current
    val tv = LocalIsTv.current
    val scope = rememberCoroutineScope()
    var checking by remember { mutableStateOf(false) }
    // what this version and the one before it brought, from the update service
    var releases by remember { mutableStateOf<List<Updater.Release>?>(null) }
    LaunchedEffect(Unit) { releases = runCatching { Updater.releases(api, platform.updateChannel, platform.versionCode) }.getOrDefault(emptyList()) }
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        GroupCard {
            GroupRow("Version ${platform.versionName}", releaseDay(platform.versionName)?.let { "Updated $it" }) {
                if (platform.canUpdate) {
                    if (checking) Spinner(22.dp)
                    else GlassButton(if (compact) "Check" else "Check for updates", null, {
                        checking = true
                        scope.launch {
                            // shows what's new and waits for Install; already installed: offer the restart again
                            if (!updater.installed) updater.available = Updater.check(api, platform.updateChannel, platform.versionCode)
                            updater.dismissed = false
                            updater.checked = true
                            checking = false
                        }
                    }, small = true)
                }
            }
            if (platform.canUpdate && updater.checked && updater.available == null) {
                RowLine()
                Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    val (dot, line) = if (Updater.unreachable) warn to "Couldn't check for updates right now. Try again in a moment."
                        else good to "You have the newest version."
                    Box(Modifier.size(7.dp).clip(CircleShape).background(dot))
                    Spacer(Modifier.width(10.dp))
                    Text(line, color = Jb.textDim, fontSize = 14.sp)
                }
            }
        }
        if (platform.canUpdate && updater.available != null) UpdateBanner(api, updater, compact = true)
        val latest = releases
        if (latest == null || latest.isNotEmpty()) GroupCard {
            Column(Modifier.padding(horizontal = 18.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text("Latest changes", fontSize = 15.sp, fontWeight = FontWeight.Medium)
                if (latest == null) Spinner(22.dp)
                else latest.forEachIndexed { i, r ->
                    if (i > 0) RowLine()
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(listOfNotNull(r.versionName, releaseDay(r.versionName)).joinToString("  ·  "), fontSize = 12.sp, color = Jb.textFaint)
                        WhatsNew(r.notes, 2000.dp)
                    }
                }
            }
        }
        GroupCard {
            // a TV has no browser to open them in: there they're just the addresses
            GroupRow("Open source on GitHub", GITHUB_URL.removePrefix("https://"), onClick = if (tv) null else ({ platform.openUrl(GITHUB_URL) })) { if (!tv) Chevron() }
            RowLine()
            GroupRow("Website", WEBSITE_URL.removePrefix("https://"), onClick = if (tv) null else ({ platform.openUrl(WEBSITE_URL) })) { if (!tv) Chevron() }
        }
        GroupCard {
            GroupRow("Servers", "Switch, pin, or add your Tailscale address", onClick = onChangeServer) { Chevron() }
            RowLine()
            GroupRow("Open-source licences", "Sykino's own, and the parts it's built with", onClick = onCredits) { Chevron() }
        }
    }
}

/**
 * Home's rows as chips in their order, the left one (or, [vertical] on a phone, the top one) at the top of Home.
 * The mouse or a finger drags a chip to its new place (the others slide aside to make room); on a TV, OK picks
 * one up, Left and Right move it and OK puts it down. Clicking one only lights its row in the picture.
 */
@Composable
private fun RowOrder(labels: List<String>, lit: Int, small: Boolean, vertical: Boolean = false, onLit: (Int) -> Unit, onMove: (from: Int, to: Int) -> Unit) {
    val tv = LocalIsTv.current
    val gap = with(LocalDensity.current) { (if (small) 4.dp else 6.dp).toPx() }
    // each chip's length along the row (its width, or in a column its height), by its place
    val widths = remember(labels.size, vertical) { FloatArray(labels.size) }
    var dragging by remember { mutableStateOf(-1) }
    var dx by remember { mutableFloatStateOf(0f) }
    // TV: the row picked up with OK
    var held by remember { mutableStateOf(-1) }
    // where the dragged chip would go: past a neighbour once it's over half of it
    fun target(): Int {
        if (dragging < 0) return -1
        var t = dragging
        var left = dx
        if (left > 0) while (t + 1 < labels.size && left > (widths[t + 1] + gap) / 2) { left -= widths[t + 1] + gap; t++ }
        else while (t - 1 >= 0 && -left > (widths[t - 1] + gap) / 2) { left += widths[t - 1] + gap; t-- }
        return t
    }
    fun drop() {
        val from = dragging
        val to = target()
        dragging = -1; dx = 0f
        if (from < 0) return
        if (to != from) onMove(from, to) else onLit(from)
    }
    val chips: @Composable () -> Unit = {
        val t = target()
        labels.forEachIndexed { i, label ->
            androidx.compose.runtime.key(label) {
                val place by androidx.compose.runtime.rememberUpdatedState(i)
                // the others make room for the dragged one; when it's put down everything settles at once
                val room = when {
                    dragging < 0 || i == dragging -> 0f
                    i in (dragging + 1)..t -> -(widths[dragging] + gap)
                    i in t until dragging -> widths[dragging] + gap
                    else -> 0f
                }
                val shift by animateFloatAsState(room, if (dragging >= 0) tween(160, easing = FastOutSlowInEasing) else androidx.compose.animation.core.snap(), label = "room")
                val up = i == dragging || i == held
                val on = i == lit
                Hit({ if (held == i) held = -1 else if (tv) { held = i; onLit(i) } else onLit(i) }, CircleShape,
                    Modifier.zIndex(if (up) 1f else 0f)
                        .onSizeChanged { if (i < widths.size) widths[i] = (if (vertical) it.height else it.width).toFloat() }
                        .graphicsLayer {
                            val by = if (i == dragging) dx else shift
                            if (vertical) translationY = by else translationX = by
                            val s = if (up) 1.08f else 1f; scaleX = s; scaleY = s
                        }
                        .pointerInput(label, vertical) {
                            detectDragGestures(
                                onDragStart = { dragging = place; dx = 0f; onLit(place) },
                                onDrag = { change, amount -> change.consume(); dx += if (vertical) amount.y else amount.x },
                                onDragEnd = { drop() }, onDragCancel = { drop() },
                            )
                        }
                        .background(if (on || up) Color(0xFFF6E4BD) else Color.White.copy(alpha = 0.07f)),
                    onStep = if (held == i) ({ by -> val to = (i + by).coerceIn(0, labels.lastIndex); if (to != i) { onMove(i, to); held = to } }) else null,
                ) { hover ->
                    Text(label, fontSize = if (small) 11.5.sp else 12.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false,
                        color = if (on || up) Jb.onAccent else if (hover) Jb.text else Jb.textDim,
                        modifier = Modifier.padding(horizontal = if (small) 9.dp else 12.dp, vertical = 7.dp))
                }
            }
        }
    }
    if (vertical) Column(verticalArrangement = Arrangement.spacedBy(4.dp), horizontalAlignment = Alignment.CenterHorizontally) { chips() }
    else Row(horizontalArrangement = Arrangement.spacedBy(if (small) 4.dp else 6.dp), verticalAlignment = Alignment.CenterVertically) { chips() }
}
