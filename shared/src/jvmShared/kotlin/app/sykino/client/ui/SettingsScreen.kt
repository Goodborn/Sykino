// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.ui

import app.sykino.client.data.setCustomPref
import app.sykino.client.data.customPref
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
import app.sykino.client.ui.Text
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
    val groups: List<Group>, val shown: Int, val onShow: (Int) -> Unit,
    val who: String, val onBack: () -> Unit, val compact: Boolean, val tv: Boolean, val phone: Boolean,
    /** Every setting back to how a fresh install has it. */
    val onReset: () -> Unit,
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
 * About (version, latest changes, servers, licences) is its own page, from the profile menu.
 * [startSetting]: the setting open first (in rail order).
 */
@Composable
fun SettingsScreen(api: Jellyfin, settings: Settings, onBack: () -> Unit, startSetting: Int = 0) {
    val platform = app.sykino.client.LocalPlatform.current
    var shown by remember { mutableStateOf(startSetting) }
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
    // the phone's layout is for phones: a PC or TV keeps its own, however narrow its window is
    val phoneLayout = !platform.isPc && !platform.isTv
    // Trakt: offered once the owner's Sykino has Jellyfin's Trakt plugin running; linking goes through it
    // (data.Trakt.serve), so this only asks and shows the code it got
    var traktOn by remember { mutableStateOf(false) }
    var trakt by remember { mutableStateOf("") }
    var traktRound by remember { mutableStateOf(0) }
    LaunchedEffect(traktRound) {
        traktOn = runCatching { api.customPref(app.sykino.client.data.TRAKT_ON) == "1" }.getOrDefault(false)
        if (!traktOn) return@LaunchedEffect
        while (true) {
            trakt = runCatching { api.customPref(app.sykino.client.data.TRAKT_LINK) }.getOrDefault(trakt)
            if (trakt != "want" && !trakt.startsWith("code:") && trakt != "unlink") break
            kotlinx.coroutines.delay(4_000)
        }
    }
    val traktScope = androidx.compose.runtime.rememberCoroutineScope()
    fun traktAsk(value: String) {
        trakt = value
        traktScope.launch { api.setCustomPref(app.sykino.client.data.TRAKT_LINK, value); traktRound++ }
    }
    val traktCode = trakt.takeIf { it.startsWith("code:") }?.split(":")?.getOrNull(1)
    BoxWithConstraints(Modifier.fillMaxSize().background(railBg)) {
        BackHandler(onBack = onBack)
        fun pic(look: Look): @Composable (Int, Modifier) -> Unit = { i, m -> SettingPicture(look, i, scene, m, corner = 0.dp) }
        fun yes(on: Boolean) = if (on) 1 else 0
        fun chatPic(show: Int, corner: Int, size: Int): @Composable (Int, Modifier) -> Unit = { i, m -> ChatPicture(i == 1, show, corner, size, scene, m) }
        // grouped by where each one shows: everywhere, watch parties, Home's row order, and the rest under More
        val wide = listOf(
            Group("Everywhere", JbIcons.spark, listOfNotNull(
                Setting("Language", "The language of Sykino's buttons, menus and messages. Film names and stories stay as the server has them", JbIcons.message,
                    AppLanguage.entries.map { it.native }, settings.language.ordinal, { _, m -> LanguagePicture(m) }) { settings.language = AppLanguage.entries[it] },
                Setting("Beautify", "Starry skies, glows, films behind pages, fades and a new banner every 15 s. Off: plainer and lighter, for older TVs and phones", JbIcons.spark,
                    listOf("Off", "On"), yes(!settings.performance), pic(Look.Motion), switch = true) { settings.performance = it == 0 },
                Setting("New episode alerts", "Get told when a show you're caught up on has a new episode, or a film series you watch has a new film",
                    JbIcons.bell, listOf("Off", "On"), yes(settings.episodeAlerts), pic(Look.ReadyAlerts), switch = true) { settings.episodeAlerts = it == 1; platform.readyAlertsChanged(it == 1 || settings.readyAlerts) },
                // a phone looks while Sykino is closed: every 2 hours, or every hour for a little more battery
                if (phoneLayout && settings.episodeAlerts) Setting("Look while closed", "How often this phone checks for new episodes while Sykino is closed. Every hour uses a little more battery",
                    JbIcons.bell, listOf("Every hour", "Every 2 hours"), settings.checkHours - 1, pic(Look.ReadyAlerts)) {
                    settings.checkHours = it + 1; platform.readyAlertsChanged(true)
                } else null,
                if (traktOn) Setting("Trakt", when {
                    trakt == "linked" -> "What you watch goes to your Trakt account, and what you watched elsewhere shows as watched here (every few hours)"
                    trakt == "want" || trakt == "unlink" -> "One moment: the server's owner's Sykino does this, so it has to be open somewhere (a minute or so)"
                    traktCode != null -> "On any phone or computer, open trakt.tv/activate, sign in to Trakt and type $traktCode"
                    trakt == "expired" -> "The code ran out before it was typed. Get a new one"
                    else -> "Send what you watch to your Trakt account, and bring in what you watched elsewhere"
                }, JbIcons.spark, emptyList(), 0, { _, m -> Box(m.background(Jb.surface)) }, answering = {
                    when {
                        trakt == "linked" -> GlassButton("Unlink Trakt", JbIcons.close, { traktAsk("unlink") })
                        traktCode != null -> GlassButton(traktCode, JbIcons.spark, {})
                        trakt == "want" || trakt == "unlink" -> GlassButton("Waiting…", JbIcons.spark, {})
                        else -> GlassButton("Link Trakt", JbIcons.spark, { traktAsk("want") })
                    }
                }) {} else null,
                // the phone holds Sykino back while it's closed: its notifications come late or not at all
                if (platform.backgroundLimited || platform.autostartOff) Setting("Notifications may come late",
                    if (platform.autostartOff) "Your phone stops Sykino for good when it's swiped away from recent apps. In its settings, turn on Autostart for Sykino"
                    else "Your phone is holding Sykino back while it's closed. In its settings, open Battery and pick No restrictions (or Unrestricted)",
                    JbIcons.bell, emptyList(), 0, { _, m -> Box(m.background(Jb.surface)) },
                    answering = { GlassButton("Open phone settings", JbIcons.gear, { platform.openBackgroundSettings() }) }) {} else null,
            )),
            Group("Watch party", JbIcons.peopleLine, listOfNotNull(
                Setting("Party chat", "Chat with everyone in a watch party, from the chat button by the party's. Off: no chat at all", JbIcons.message,
                    listOf("Off", "On"), yes(settings.partyChat), chatPic(settings.chatShow.ordinal, settings.chatCorner.ordinal, settings.chatSize.ordinal),
                    switch = true) { settings.partyChat = it == 1 },
                if (settings.partyChat) Setting("Chat over the film", "New lines show over the film for a few seconds, then fade. Off keeps them in the chat panel", JbIcons.eye,
                    Settings.ChatShow.entries.map { it.label }, settings.chatShow.ordinal,
                    { i, m -> ChatPicture(true, i, settings.chatCorner.ordinal, settings.chatSize.ordinal, scene, m) }) { settings.chatShow = Settings.ChatShow.entries[it] } else null,
                if (settings.partyChat) Setting("Chat corner", "Where on the film the lines show", JbIcons.aspect,
                    Settings.ChatCorner.entries.map { it.label }, settings.chatCorner.ordinal,
                    { i, m -> ChatPicture(true, settings.chatShow.ordinal.coerceAtLeast(2), i, settings.chatSize.ordinal, scene, m) }) { settings.chatCorner = Settings.ChatCorner.entries[it] } else null,
                if (settings.partyChat) Setting("Chat size", "How big the lines over the film are", JbIcons.stack,
                    Settings.ChatSize.entries.map { it.label }, settings.chatSize.ordinal,
                    { i, m -> ChatPicture(true, settings.chatShow.ordinal.coerceAtLeast(2), settings.chatCorner.ordinal, i, scene, m) }) { settings.chatSize = Settings.ChatSize.entries[it] } else null,
            )),
            // the order of Home's rows, last of all (set once and left alone)
            Group("Home layout", JbIcons.rows, listOf(
                settings.homeOrder.let { order ->
                    fun move(from: Int, to: Int) {
                        settings.homeOrder = order.toMutableList().apply { add(to, removeAt(from)) }
                        homeLit = to
                    }
                    // short names on a phone, where the rows stand in a column next to the settings
                    val short = phoneLayout && maxWidth < 600.dp
                    val labels = order.map { if (!short) it.label else when (it) {
                        Settings.HomeRowKind.Resume -> "Continue"; Settings.HomeRowKind.Recent -> "Recent"; Settings.HomeRowKind.Shows -> "Episodes"; else -> it.label } }
                    Setting("Home rows",
                        if (LocalIsTv.current) "Home's rows, top first. OK picks one up, Left and Right move it, OK puts it down"
                        else "Home's rows, top first. Drag one to where it should go", JbIcons.rows,
                        labels, homeLit.coerceIn(0, order.lastIndex), { i, m -> HomeRowsPicture(order, i, scene, m) },
                        answering = { RowOrder(labels, homeLit.coerceIn(0, order.lastIndex), small = short, vertical = short, onLit = { homeLit = it }, onMove = ::move) }) { homeLit = it }
                },
            )),
            // the rest, set once if ever: under More, out of the way
            Group("More", JbIcons.gear, listOf(
                Setting("Film names", "Names under posters. Off keeps Home, Movies and Shows clean", JbIcons.list,
                    listOf("Off", "On"), yes(settings.showTitles), pic(Look.Names), switch = true) { settings.showTitles = it == 1 },
                Setting("Home posters", "Rows on Home, Continue watching too, show wide pictures or upright posters", JbIcons.grid,
                    listOf("Wide", "Upright"), yes(settings.tallPosters), pic(Look.HomePosters)) { settings.tallPosters = it == 1 },
                Setting("Quality labels", "How a film's page shows its picture and sound (4K, Dolby…)", JbIcons.stack,
                    listOf("Labels", "List", "Glass", "Badges"), settings.filmDetails.ordinal, pic(Look.FilmInfo)) { settings.filmDetails = Settings.FilmDetails.entries[it] },
                Setting("Hide spoilers", "On a show's page, episodes you haven't watched yet keep their picture blurred and their story hidden", JbIcons.eyeOff,
                    listOf("Off", "On"), yes(settings.hideSpoilers), pic(Look.Spoilers), switch = true) { settings.hideSpoilers = it == 1 },
                Setting("Play buttons", "Where play, pause and skip sit in the player", JbIcons.playLine,
                    Settings.ControlsAt.entries.map { it.short }, settings.controlsAt.ordinal, pic(Look.Controls)) { settings.controlsAt = Settings.ControlsAt.entries[it] },
            )),
        )
        // a phone shows every setting at once, so there they're sorted by what they change (any not named here last)
        val groups = if (!(phoneLayout && maxWidth < 600.dp)) wide else wide.flatMap { it.settings }.associateBy { it.name }.let { by ->
            fun pick(vararg names: String) = names.mapNotNull { by[it] }
            val sorted = listOf(
                Group("Home & browsing", JbIcons.rows, pick("Home posters", "Film names", "Home rows")),
                Group("Film pages", JbIcons.film, pick("Quality labels")),
                Group("Player", JbIcons.playLine, pick("Play buttons")),
                Group("Watch party", JbIcons.peopleLine, pick("Party chat", "Chat over the film", "Chat corner", "Chat size")),
                Group("App & alerts", JbIcons.spark, pick("Language", "Beautify", "New episode alerts", "Look while closed", "Notifications may come late", "Trakt")),
            )
            val rest = by.values.filter { x -> sorted.none { x in it.settings } }
            (sorted + Group("More", JbIcons.gear, rest)).filter { it.settings.isNotEmpty() }
        }
        if (app.sykino.client.TourProbe.on) androidx.compose.runtime.DisposableEffect(Unit) {
            app.sykino.client.TourProbe.showSetting = { shown = it }
            onDispose { app.sykino.client.TourProbe.showSetting = null }
        }
        val page = Page(groups, shown, { shown = it },
            api.session.userName.ifEmpty { "You" }, onBack,
            compact = maxWidth < 900.dp, tv = LocalIsTv.current, phone = phoneLayout && maxWidth < 600.dp,
            onReset = { settings.resetToDefaults(); platform.readyAlertsChanged(true); homeLit = 0 })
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
    HomeNextToBack()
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
internal fun Hit(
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
private fun Answers(s: Setting, modifier: Modifier = Modifier, center: Boolean = false, onPick: () -> Unit = {}) =
    FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(6.dp, if (center) Alignment.CenterHorizontally else Alignment.Start),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        s.answers.forEachIndexed { i, a -> Chip(a, i == s.current) { s.set(i); onPick() } }
    }

/** How long a new picture or answer takes to fade in (none with Beautify off). */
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

/* ------------------------------------------------------------------ the layout: a rail on the left */

/**
 * The settings down the left in their groups, each group under its name; the open one is lit and its
 * picture and answers stand to its right (a phone has [PhoneSettings] instead).
 * The remote coming into the rail always lands on the open setting, so Left from its answers goes back to it.
 */
@Suppress("DEPRECATION")
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
private fun Rail(p: Page, modifier: Modifier = Modifier) {
    val focus = remember(p.all.size) { List(p.all.size) { androidx.compose.ui.focus.FocusRequester() } }
    val open = p.shown.coerceIn(0, p.all.lastIndex)
    // a TV's remote starts on the open setting
    val start = rememberStartFocus(p.tv)
    val shape = RoundedCornerShape(20.dp)
    Column(modifier.clip(shape).background(Color(0xD8101014)).border(1.dp, hairline2, shape)
        .enterOpen { focus[open] }
        .verticalScroll(rememberScrollState()).padding(8.dp)) {
        // each topic is one row; only the open one shows its settings, inside it
        val first = p.groups.runningFold(0) { n, gr -> n + gr.settings.size }
        val groupOfOpen = first.indexOfLast { it <= open }.coerceIn(0, p.groups.lastIndex)
        var expanded by remember { mutableStateOf(groupOfOpen) }
        LaunchedEffect(groupOfOpen) { expanded = groupOfOpen }
        p.groups.forEachIndexed { g, group ->
            val isOpen = g == expanded
            RailGroup(group, isOpen, Modifier.padding(top = if (g == 0) 0.dp else 4.dp)) {
                if (!isOpen) { expanded = g; p.onShow(first[g]) }
            }
            if (isOpen) Column(Modifier.padding(start = 14.dp, top = 2.dp, bottom = 6.dp)) {
                group.settings.forEachIndexed { k, x ->
                    val i = first[g] + k
                    RailItem(p, x, i == open, Modifier.then(if (i == open) Modifier.startFocus(start) else Modifier).focusRequester(focus[i])) { p.onShow(i) }
                }
            }
        }
    }
}

/** A topic in the rail: its icon, its name and an arrow that turns when it's open (its settings then show under it). */
@Composable
private fun RailGroup(group: Group, open: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val turn by animateFloatAsState(if (open) 90f else 0f, tween(220), label = "turn")
    Hit(onClick, RoundedCornerShape(12.dp), modifier.fillMaxWidth().height(44.dp)) { lit ->
        Row(Modifier.fillMaxSize().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconTile(group.icon, if (open || lit) Jb.text else Jb.textDim, 30.dp)
            Spacer(Modifier.width(10.dp))
            Text(group.name, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = if (open || lit) Jb.text else Jb.textDim,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Image(JbIcons.chevron, null, Modifier.size(14.dp).graphicsLayer { rotationZ = turn }, colorFilter = ColorFilter.tint(Jb.textFaint))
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

/** The open setting's answers, in a card that glides to each one's size. */
@Composable
private fun AnswerCard(p: Page, modifier: Modifier) {
    val ms = fadeMs()
    Box(modifier.widthIn(max = 560.dp).clip(RoundedCornerShape(18.dp)).background(Color(0xF0101014)).border(1.dp, hairline2, RoundedCornerShape(18.dp)),
        contentAlignment = Alignment.Center) {
        AnimatedContent(p.shown.coerceIn(0, p.all.lastIndex), label = "bubble", contentAlignment = Alignment.Center, transitionSpec = {
            (fadeIn(tween(ms, delayMillis = ms / 4)) togetherWith fadeOut(tween(ms / 2)))
                .using(SizeTransform(clip = false) { _, _ -> tween(ms, easing = FastOutSlowInEasing) })
        }) { i ->
            val x = p.all[i]
            Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
            Text(Words.tr(p.groupOf(x)).uppercase(), fontSize = 11.sp, color = Jb.textFaint, fontWeight = FontWeight.SemiBold, letterSpacing = 1.3.sp, maxLines = 1)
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
            ResetButton(p)
        }
        Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            SettingTitle(p, Modifier.fillMaxWidth().padding(top = 2.dp))
            // the setting's picture, framed and smaller than its side, so a change to it shows plainly
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                PictureStack(p, Modifier.widthIn(max = 1100.dp).aspectRatio(16f / 9f, matchHeightConstraintsFirst = true)
                    .clip(RoundedCornerShape(18.dp)).border(1.dp, hairline2, RoundedCornerShape(18.dp)))
            }
            // the answers' room is fixed, so the picture above keeps one size and place for every setting
            Box(Modifier.fillMaxWidth().height(64.dp), contentAlignment = Alignment.BottomCenter) {
                AnswerCard(p, Modifier.wrapContentHeight(Alignment.Bottom, unbounded = true))
            }
        }
    }
}

/**
 * A phone's settings, the way a phone's own Settings app is: a short list of topics, each with what's in it.
 * Picking one opens its own page (its picture at the top, its few settings under it); Back returns to the list.
 */
@Composable
private fun PhoneSettings(p: Page) {
    var topic by remember { mutableStateOf(-1) }
    BackHandler(enabled = topic >= 0) { topic = -1 }
    val start = p.groups.runningFold(0) { n, g -> n + g.settings.size }
    val ms = fadeMs()
    AnimatedContent(topic, Modifier.fillMaxSize(), label = "topic", transitionSpec = {
        fadeIn(tween(ms)) togetherWith fadeOut(tween(ms / 2))
    }) { t ->
        if (t < 0 || t > p.groups.lastIndex) Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Head(p)
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())) {
                val card = RoundedCornerShape(18.dp)
                Column(Modifier.fillMaxWidth().clip(card).background(Color(0xD8101014)).border(1.dp, hairline2, card)) {
                    p.groups.forEachIndexed { g, group ->
                        if (g > 0) Box(Modifier.padding(start = 66.dp).fillMaxWidth().height(1.dp).background(hairline))
                        Hit({ p.onShow(start[g]); topic = g }, RoundedCornerShape(0.dp), Modifier.fillMaxWidth()) {
                            Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                                IconTile(group.icon, size = 38.dp)
                                Spacer(Modifier.width(14.dp))
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(group.name, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                                    Text(group.settings.joinToString(", ") { it.name }, fontSize = 12.sp, color = Jb.textFaint,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                Chevron()
                            }
                        }
                    }
                }
                Spacer(Modifier.height(22.dp))
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { ResetButton(p) }
                Spacer(Modifier.height(8.dp))
            }
        } else {
            val group = p.groups[t]
            Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RoundButton(JbIcons.back, "Back", size = 38.dp) { topic = -1 }
                    Spacer(Modifier.width(12.dp))
                    Text(group.name, fontSize = 20.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.4).sp, maxLines = 1)
                }
                // what the setting last touched looks like, kept in view while its answers are picked below
                PictureStack(p, Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(16.dp)).border(1.dp, hairline2, RoundedCornerShape(16.dp)))
                Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    val open = p.shown.coerceIn(0, p.all.lastIndex)
                    group.settings.forEachIndexed { k, x ->
                        val i = start[t] + k
                        val card = RoundedCornerShape(16.dp)
                        Box(Modifier.fillMaxWidth().clip(card).background(Color(0xD8101014)).border(1.dp, if (i == open) Color(0x55F6E4BD) else hairline2, card)) {
                            PhoneRow(x, i == open) { p.onShow(i) }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                }
            }
        }
    }
}

/**
 * One setting on a phone's topic page, all of it in view: its name, what it does, and its switch or answers.
 * Touching any of it puts its picture at the top.
 */
@Composable
private fun PhoneRow(x: Setting, on: Boolean, onOpen: () -> Unit) {
    val tint by animateColorAsState(if (on) Color(0xFFF6E4BD) else Jb.textDim, tween(200), label = "tint")
    Hit(onOpen, RoundedCornerShape(0.dp), Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Image(x.icon, null, Modifier.size(18.dp), colorFilter = ColorFilter.tint(tint))
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(x.name, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = if (on) Jb.text else Jb.textDim,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(x.help, fontSize = 11.5.sp, lineHeight = 15.sp, color = Jb.textFaint)
                }
                if (x.switch) {
                    Spacer(Modifier.width(10.dp))
                    Hit({ x.set(1 - x.current); onOpen() }, CircleShape, Modifier.padding(2.dp)) { RailSwitch(x.current == 1) }
                }
            }
            if (!x.switch) Box(Modifier.fillMaxWidth().padding(start = 30.dp)) {
                if (x.answering != null) x.answering.invoke() else Answers(x, onPick = onOpen)
            }
        }
    }
}

/** Every setting back to its default. It asks once more first, so a stray tap changes nothing. */
@Composable
private fun ResetButton(p: Page) {
    var asking by remember { mutableStateOf(false) }
    LaunchedEffect(asking) { if (asking) { kotlinx.coroutines.delay(4000); asking = false } }
    GlassButton(if (asking) "Press again to reset everything" else "Reset to defaults", JbIcons.refresh,
        { if (asking) { asking = false; p.onReset() } else asking = true }, small = true,
        tint = if (asking) Color(0xFFF6E4BD) else Jb.textDim)
}

/** Settings beside the rail on wide screens; on a phone, under the page's own heading. */
@Composable
private fun RailLayout(p: Page) {
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize()) { CalmGlow() }
        if (!p.phone) WideSettings(p)
        // a phone: a list of topics, each opening its own short page
        else Box(Modifier.fillMaxSize().padding(16.dp)) { PhoneSettings(p) }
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

