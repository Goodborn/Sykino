// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.ui

import app.sykino.client.keepsFocus
import app.sykino.client.swallowsTaps
import app.sykino.client.tapToClose
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import app.sykino.client.ui.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.sykino.client.LocalPlatform
import app.sykino.client.data.FolderLook
import app.sykino.client.data.FolderSource
import app.sykino.client.data.InstallWay
import app.sykino.client.data.Jellyfin
import app.sykino.client.data.LocalFolders
import app.sykino.client.data.NewLibrary
import app.sykino.client.data.PcCheck
import app.sykino.client.data.ServerFolder
import app.sykino.client.data.ServerInfo
import app.sykino.client.data.ServerSetup
import app.sykino.client.data.SetupProgress
import app.sykino.client.data.SetupStep
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private val ease = CubicBezierEasing(0.2f, 0.8f, 0.2f, 1f)

private enum class Phase { Ask, Firewall, Work, Filling, Done }

/** A folder going in: its library's name, films or shows ("movies" / "tvshows"), and its videos when known. */
internal data class PickedFolder(val path: String, val name: String, val kind: String, val videos: Int? = null)

/** The folders as libraries: same name and kind share one (a Movies on two drives); a name used for both kinds is told apart. */
internal fun librariesOf(folders: List<PickedFolder>): List<NewLibrary> {
    val libs = folders.filter { it.name.isNotBlank() }.groupBy { it.name.trim() to it.kind }
        .map { (k, fs) -> NewLibrary(k.first, k.second, fs.map { it.path }.distinct()) }
    return libs.map { l -> if (libs.count { it.name.equals(l.name, true) } > 1 && l.kind == "tvshows") l.copy(name = l.name + " (TV)") else l }
}

/** A setup as it runs, for its checklist: the steps, the one it's on, how far, the raw lines and what stopped it. */
internal class SetupWork(private val post: (() -> Unit) -> Unit) : SetupProgress {
    var steps by mutableStateOf(emptyList<SetupStep>())
    var current by mutableStateOf<SetupStep?>(null)
    var fraction by mutableStateOf<Float?>(null)
    var problem by mutableStateOf<String?>(null)
    /** What the PC asks for while it's getting ready (its password, or Windows' Yes). */
    var asks by mutableStateOf(PcCheck(emptyList()).asks)
    val log = mutableStateListOf<String>()

    private var moved = false

    fun reset(s: List<SetupStep>) { steps = s; current = s.firstOrNull(); fraction = null; problem = null; log.clear(); moved = false }
    fun fail(p: String) { problem = p }

    override fun step(s: SetupStep) = post {
        // the PC asked for its password after all (something changed since it was looked over)
        if (s !in steps) steps = (steps + s).sortedBy { it.ordinal }
        if (!moved || steps.indexOf(s) >= steps.indexOf(current)) { current = s; fraction = null; moved = true }
    }
    override fun fraction(f: Float?) = post { fraction = f?.let { maxOf(it, fraction ?: 0f) } }
    override fun log(line: String) = post { log += line; if (log.size > 400) log.removeAt(0) }

    /** The whole setup, 0..1: steps behind in full, this one by how far it is ([creep] while it can't tell). */
    fun overall(creep: Float): Float {
        fun weight(s: SetupStep) = when (s) { SetupStep.Download, SetupStep.Automation -> 5f; SetupStep.Start, SetupStep.Connect -> 2f; else -> 1f }
        val i = steps.indexOf(current).takeIf { it >= 0 } ?: return 0f
        val total = steps.sumOf { weight(it).toDouble() }.toFloat()
        return (steps.take(i).sumOf { weight(it).toDouble() }.toFloat() + weight(steps[i]) * (fraction ?: creep)) / total
    }
}

/**
 * Setting Jellyfin up without its dashboard or a terminal. With no [server], on a PC: "Install
 * Jellyfin for you?" (on this PC, or Docker), "What should we call you?", "Where are your films?",
 * then one button does the rest. With a fresh [server] found on the network, the last two only.
 * [onUseServer] gets a Jellyfin that turned out to be on this PC already, set up.
 */
@Composable
fun SetupWizard(api: Jellyfin, server: ServerInfo?, onDone: () -> Unit, onHaveOne: () -> Unit, onUseServer: (ServerInfo) -> Unit, onBack: () -> Unit,
                local: LocalFolders = remember { LocalFolders() }) {
    val platform = LocalPlatform.current
    val installer = platform.serverInstaller
    val scope = rememberCoroutineScope()
    val prefs = remember { platform.prefs("server-setup") }
    // a second go at a Jellyfin this app put here: the same way again (so it's given the folders too)
    val again = remember { prefs.getString("way", null)?.let { w -> InstallWay.entries.firstOrNull { it.name == w } } }
    var target by remember { mutableStateOf(server) }
    var ours by remember { mutableStateOf(false) }
    val here = installer != null && (target == null || ours)
    var check by remember { mutableStateOf<PcCheck?>(null) }
    var already by remember { mutableStateOf<ServerInfo?>(null) }
    var way by remember { mutableStateOf(again ?: InstallWay.Flatpak) }
    var name by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    val folders = remember { mutableStateListOf<PickedFolder>() }
    var looking by remember { mutableStateOf(false) }
    var choosing by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<Int?>(null) }
    var phase by remember { mutableStateOf(Phase.Ask) }
    val work = remember { SetupWork { f -> scope.launch { f() } } }
    // where the TV and phones reach the server, shown when it's done
    var reachAt by remember { mutableStateOf<String?>(null) }
    // the server had every film in before Done showed
    var filled by remember { mutableStateOf(false) }
    // a setup that didn't get through (stopped, the app closed, the PC had to restart): its answers come back, all but
    // the password, which is never kept
    var automateKept by remember { mutableStateOf<Boolean?>(null) }
    remember {
        prefs.getString("answers", null)?.let { kept -> runCatching { org.json.JSONObject(kept) }.getOrNull() }?.let { o ->
            name = o.optString("name")
            automateKept = o.optBoolean("automate")
            val list = o.optJSONArray("folders")
            if (list != null) for (i in 0 until list.length()) list.optJSONObject(i)?.let { f ->
                if (java.io.File(f.optString("path")).isDirectory)
                    folders += PickedFolder(f.optString("path"), f.optString("name"), f.optString("kind"), f.optInt("videos", -1).takeIf { it >= 0 })
            }
        }
    }

    LaunchedEffect(Unit) {
        if (installer == null) return@LaunchedEffect
        if (name.isEmpty()) name = withContext(Dispatchers.IO) { installer.ownerName() }.orEmpty()
        val mine = api.probe(installer.address)
        when {
            mine == null -> {}
            mine.setUp -> if (target == null) already = mine
            target == null || target?.id == mine.id -> { target = mine; ours = again != null }
        }
        check = installer.check().also { c -> if (way !in c.ways) c.ways.firstOrNull()?.let { way = it } }
    }
    // films already on this PC, ready to go in
    LaunchedEffect(here) {
        if (!here || folders.isNotEmpty()) return@LaunchedEffect
        looking = true
        fun add(f: File, look: FolderLook?) {
            if (folders.any { it.path == f.path }) return
            val kind = LocalFolders.kindOf(f.name, look)
            folders += PickedFolder(f.path, LocalFolders.libraryName(f, kind, local.home), kind, look?.videos)
        }
        for ((f, look) in local.suggested()) {
            // a folder that only sorts films from shows ("Media" with "Films" and "Shows") goes in as those two, as a
            // folder picked by hand does, so the shows aren't counted as films
            val inside = runCatching { LocalFolders.sortedInside(local.list(f.path)) }.getOrNull()
            if (inside == null) add(f, look)
            else inside.forEach { add(File(it.path), runCatching { local.look(it.path) }.getOrNull()) }
        }
        looking = false
    }
    val source: FolderSource? = remember(here, target) { if (here) local else target?.let { ServerSetup(api, it.address) } }

    // a fresh Jellyfin already here (put on some other way) is set up as it is
    val asksInstall = installer != null && target == null
    val q1 = !asksInstall || check?.let { way in it.ways && !it.portTaken } == true && already == null
    val q2 = name.isNotBlank() && password.isNotEmpty()
    val q3 = folders.isNotEmpty()
    val password4pc = here && check?.let { way in it.password } == true

    // the fourth question, on a PC that can run the automation apps: "Just my films" unless they pick it
    val autoInstaller = platform.automationInstaller
    val asksAuto = here && autoInstaller != null
    // (render tests open it picked with -Dsykino.wizardAutomate=true)
    var automate by remember { mutableStateOf(automateKept ?: (System.getProperty("sykino.wizardAutomate") == "true")) }
    // why automation didn't finish (Jellyfin's setup carries on without it)
    var autoProblem by remember { mutableStateOf<String?>(null) }

    // with automation: whether to watch the apps at work in 3D (not now unless they pick it)
    val appSettings = LocalSettings.current
    var office by remember { mutableStateOf(app.sykino.client.data.Settings.OfficeMode.Off) }
    var openFirewall by remember { mutableStateOf(false) }
    // with automation, under Advanced: qBittorrent keeps unfinished downloads out of Jellyfin (on unless they untick it)
    var hideUnfinished by remember { mutableStateOf(true) }
    // what went in, said on the last page
    var found by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(phase) { if (phase == Phase.Done) found = runCatching { foundWords(api) }.getOrNull() }
    fun start() {
        val steps = buildList {
            if (here) { if (password4pc || openFirewall) add(SetupStep.Prepare); add(SetupStep.Download); add(SetupStep.Start) }
            add(SetupStep.Owner); add(SetupStep.Films)
            if (asksAuto && automate) { add(SetupStep.Automation); add(SetupStep.Connect) }
        }
        work.reset(steps)
        if (asksAuto && automate) appSettings?.office = office
        check?.let { work.asks = it.asks }
        phase = Phase.Work
        prefs.putString("answers", org.json.JSONObject().put("name", name.trim()).put("automate", automate)
            .put("folders", org.json.JSONArray(folders.map { f -> org.json.JSONObject().put("path", f.path).put("name", f.name).put("kind", f.kind)
                .apply { f.videos?.let { put("videos", it) } } })).toString())
        scope.launch {
            val address = if (here) {
                // remembered first, so a setup cut short (the app closed halfway) carries on the same way next time
                prefs.putString("way", way.name)
                // the automation's Docker and firewall too, so the password is asked once for everything
                val extra = if (asksAuto && automate) runCatching { autoInstaller?.rootNeeds(openFirewall) }.getOrNull() else null
                installer.install(way, folders.map { it.path }.distinct(), openFirewall, work, extra)?.let { work.fail(it); return@launch }
                installer.address
            } else target?.address ?: return@launch
            ServerSetup(api, address).finish(null, name.trim(), password, librariesOf(folders), java.util.Locale.getDefault()) { work.step(it) }
                ?.let { work.fail(it); return@launch }
            // the PC's own server goes by its home-network address from now on (127.0.0.1 kept as a spare)
            reachAt = (if (here) api.adoptHomeAddress() else address.takeIf { app.sykino.client.data.isHomeNetwork(it) })?.let(::shortAddress)
            // new films by themselves: the apps next to Jellyfin, connected to it; a problem there doesn't stop the rest
            if (asksAuto && automate && autoInstaller != null) {
                work.step(SetupStep.Automation)
                autoProblem = runCatching {
                    app.sykino.client.data.AutomationSetup(api, autoInstaller, installer).run(name.trim(), password, openFirewall, work, hideUnfinished = hideUnfinished)
                }.getOrElse { it.message ?: "it stopped" }
                autoProblem?.let { work.log("Automation: $it") }
                work.step(SetupStep.Connect)
            }
            work.step(SetupStep.Films); work.fraction(1f)
            // no "drive nearly full" or other warnings greeting a family that has just set it all up
            app.sykino.client.data.DiskGuard.quietAfterSetup(platform.prefs("ready"))
            kotlinx.coroutines.delay(700)
            // then the films going in, poster by poster
            prefs.putString("answers", null)
            phase = Phase.Filling
        }
    }

    BackHandler(enabled = phase != Phase.Work || work.problem != null) {
        when {
            editing != null -> editing = null
            choosing -> choosing = false
            phase == Phase.Work || phase == Phase.Firewall -> phase = Phase.Ask
            phase == Phase.Done || phase == Phase.Filling -> onDone()
            else -> onBack()
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize().railBackground().safeDrawingPadding().imePadding()) {
        val compact = maxWidth < 640.dp
        AnimatedContent(phase, label = "setup", transitionSpec = {
            (fadeIn(tween(420, 120)) + slideInVertically(tween(520, 120, ease)) { it / 14 }) togetherWith fadeOut(tween(200))
        }) { p ->
            when (p) {
                Phase.Ask -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                    Row(Modifier.padding(start = if (compact) 16.dp else 32.dp, top = if (compact) 16.dp else 28.dp)) {
                        RoundButton(JbIcons.back, "Back", size = if (compact) 42.dp else 46.dp, onClick = onBack)
                    }
                    Column(Modifier.align(Alignment.CenterHorizontally).widthIn(max = 640.dp).fillMaxWidth()
                        .padding(horizontal = if (compact) 16.dp else 24.dp).padding(top = 4.dp, bottom = 48.dp)) {
                        val answers = (if (asksInstall) 3 else 2) + (if (asksAuto) 1 else 0)
                        Headline(listOf("Two answers.", "Three answers.", "Four answers.")[answers - 2], compact,
                            if (asksInstall) "No server yet? Sykino sets one up and does the rest."
                            else "Your new Jellyfin needs an owner and your films, once.")
                        if (asksInstall) Promises(Modifier.rise(1).padding(top = 18.dp))
                        Spacer(Modifier.height(if (compact) 26.dp else 36.dp))
                        var n = 0
                        if (asksInstall) Question(++n, "Install Jellyfin for you?", q1, last = false, Modifier.rise(2)) {
                            Install(check, already, way, onWay = { way = it }, onHaveOne = onHaveOne, onUse = { already?.let(onUseServer) })
                        }
                        Question(++n, "What should we call you?", q2, last = false, Modifier.rise(3)) {
                            var show by remember { mutableStateOf(false) }
                            JbField(name, { name = it }, "Your name", Modifier.fillMaxWidth())
                            JbField(password, { password = it }, "And a password for you", Modifier.fillMaxWidth(), password = !show,
                                trailing = {
                                    Box(Modifier.size(42.dp).clip(CircleShape).clickable { show = !show }, contentAlignment = Alignment.Center) {
                                        Image(if (show) JbIcons.eyeOff else JbIcons.eye, if (show) "Hide password" else "Show password", Modifier.size(20.dp),
                                            colorFilter = ColorFilter.tint(Jb.textFaint))
                                    }
                                })
                        }
                        Question(++n, "Where are your films?", q3, last = !asksAuto, Modifier.rise(4)) {
                            Folders(folders, looking, onEdit = { editing = it }, onRemove = { folders.removeAt(it) }, onAdd = { choosing = true })
                        }
                        if (asksAuto) Question(++n, "New films by themselves?", true, last = true, Modifier.rise(5)) {
                            Automate(automate) { automate = it }
                            if (automate) OfficeChoice(office) { office = it }
                            if (automate) AdvancedFold {
                                ToggleRow("Hide films until they've downloaded", hideUnfinished) { hideUnfinished = it }
                                Text(UNFINISHED_ABOUT, fontSize = 13.sp, color = Jb.textDim, lineHeight = 19.sp)
                            }
                        }
                        Column(Modifier.rise(6).padding(start = if (compact) 0.dp else 46.dp, top = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            // a firewall on this PC: what to open for the house is asked first, on its own page
                            GoButton("Set it all up", q1 && q2 && q3) {
                                if (here && check?.firewall?.isNotEmpty() == true) phase = Phase.Firewall else { openFirewall = false; start() }
                            }
                            // whole sentences; Windows asks twice with automation (Jellyfin, then Docker Desktop), a Linux PC once
                            val windows = check?.asksShort?.startsWith("Windows") == true
                            Text(when {
                                asksAuto && automate && windows -> "About 10 minutes · Windows asks you to allow it twice"
                                asksAuto && automate -> "About 10 minutes · this PC asks for its password once"
                                password4pc && windows -> "Under 5 minutes · Windows asks you to allow it once"
                                password4pc -> "Under 5 minutes · this PC asks for its password once"
                                here -> "Under 5 minutes"
                                else -> "Under a minute"
                            },
                                fontSize = 13.sp, color = Jb.textFaint, modifier = Modifier.padding(top = 10.dp))
                        }
                    }
                }
                Phase.Firewall -> FirewallStep(check?.firewall.orEmpty(), check?.homeNetworks.orEmpty(), compact,
                    asks = check?.asks ?: PcCheck(emptyList()).asks, shell = check?.shell ?: PcCheck(emptyList()).shell,
                    onOpen = { openFirewall = true; start() }, onSelf = { openFirewall = false; start() }, onBack = { phase = Phase.Ask })
                Phase.Work -> Working(work, compact, onRetry = ::start, onBack = { phase = Phase.Ask })
                Phase.Filling -> FilmsGoingIn(api, compact, onSkip = { phase = Phase.Done }, onFinished = { filled = true; phase = Phase.Done })
                Phase.Done -> Done(name.trim(), reachAt, compact, filled, found = found, onDone = onDone, note = when {
                    !(asksAuto && automate) -> null
                    autoProblem != null && autoInstaller?.restartPending == true ->
                        "Automation needs one restart of Windows to finish. Restart whenever it suits you: Sykino opens again by itself, straight back at Automation's set-up."
                    autoProblem != null -> "Automation didn't finish: $autoProblem Try again in Server admin → Automation."
                    else -> "New films by themselves is on. Add where downloads come from in Server admin → Automation → Sources."
                })
            }
        }
        if (choosing && source != null) FolderChooser(source, onDismiss = { choosing = false }) { path, look ->
            choosing = false
            fun add(p: String, l: FolderLook?) {
                if (folders.any { it.path == p }) return
                val f = File(p)
                val kind = LocalFolders.kindOf(f.name, l)
                folders += PickedFolder(p, LocalFolders.libraryName(f, kind, local.home), kind, l?.videos)
            }
            scope.launch {
                // a folder holding "Films" and "Shows" goes in as those two, so the shows aren't counted as films
                val inside = runCatching { LocalFolders.sortedInside(source.list(path)) }.getOrNull()
                if (inside == null) add(path, look)
                else inside.forEach { add(it.path, runCatching { source.look(it.path) }.getOrNull()) }
            }
        }
        Leaving(editing?.let { i -> folders.getOrNull(i)?.let { i to it } }) { (i, f) ->
            run {
                FolderSheet(f, onChange = { folders[i] = it }, onRemove = { folders.removeAt(i); editing = null }, onDismiss = { editing = null })
            }
        }
    }
}

// --- the questions --------------------------------------------------------------------------------

/** Fades and floats in, a little after the one before it ([order]). */
@Composable
private fun Modifier.rise(order: Int): Modifier {
    val perf = LocalPerformance.current
    val a = remember { Animatable(if (perf) 1f else 0f) }
    LaunchedEffect(Unit) { a.animateTo(1f, tween(620, delayMillis = 70 + order * 90, easing = ease)) }
    return graphicsLayer { alpha = a.value; translationY = (1 - a.value) * 22.dp.toPx() }
}

@Composable
private fun Headline(first: String, compact: Boolean, line: String) {
    Column(Modifier.rise(0)) {
        Text(
            androidx.compose.ui.text.buildAnnotatedString {
                append("$first\n")
                withStyle(androidx.compose.ui.text.SpanStyle(brush = railGradient)) { append("Then popcorn.") }
            },
            fontSize = if (compact) 30.sp else 44.sp, fontWeight = FontWeight.Bold, letterSpacing = (-1.2).sp, lineHeight = if (compact) 36.sp else 50.sp,
        )
        Text(line, fontSize = if (compact) 15.sp else 17.sp, color = Jb.textDim, lineHeight = 24.sp, modifier = Modifier.padding(top = 10.dp))
    }
}

/** The website's promises, as small pills. */
@Composable
private fun Promises(modifier: Modifier) {
    Row(modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (p in listOf("Under 5 minutes", "No terminal", "No dashboard")) {
            Row(Modifier.clip(RoundedCornerShape(50)).border(1.dp, hairline2, RoundedCornerShape(50)).padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Image(JbIcons.check, null, Modifier.size(14.dp), colorFilter = ColorFilter.tint(good))
                Spacer(Modifier.width(6.dp))
                Text(p, fontSize = 13.sp, color = Jb.textDim, maxLines = 1)
            }
        }
    }
}

/**
 * A question on the line down the left: its dot (a tick once it's answered) and the line below it,
 * which fills in lavender to rose as it's answered.
 */
@Composable
private fun Question(number: Int, title: String, answered: Boolean, last: Boolean, modifier: Modifier, content: @Composable () -> Unit) {
    val fill by animateFloatAsState(if (answered) 1f else 0f, tween(650, easing = ease), label = "line")
    val tick by animateFloatAsState(if (answered) 1f else 0f, spring(dampingRatio = 0.5f, stiffness = Spring.StiffnessMediumLow), label = "tick")
    Row(modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
        Box(Modifier.width(30.dp).fillMaxHeight().drawBehind {
            if (last) return@drawBehind
            val x = size.width / 2
            val top = 34.dp.toPx()
            val bottom = size.height
            drawLine(hairline2, Offset(x, top), Offset(x, bottom), strokeWidth = 2.dp.toPx(), cap = StrokeCap.Round)
            if (fill > 0f) drawLine(Brush.verticalGradient(listOf(lavender, rose), top, bottom), Offset(x, top),
                Offset(x, top + (bottom - top) * fill), strokeWidth = 2.dp.toPx(), cap = StrokeCap.Round)
        }) {
            Box(Modifier.padding(top = 18.dp).size(30.dp).clip(CircleShape).background(panelFill).border(1.5.dp, if (answered) lavender else hairline2, CircleShape),
                contentAlignment = Alignment.Center) {
                Box(Modifier.size(30.dp).graphicsLayer { scaleX = tick; scaleY = tick; alpha = tick }.clip(CircleShape).background(railGradient))
                if (tick > 0.5f) Image(JbIcons.check, null, Modifier.size(16.dp).graphicsLayer { scaleX = tick; scaleY = tick }, colorFilter = ColorFilter.tint(railBg))
                else Text("$number", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Jb.textDim)
            }
        }
        Spacer(Modifier.width(16.dp))
        Column(
            Modifier.weight(1f).padding(bottom = 16.dp).clip(RoundedCornerShape(20.dp)).background(panelFill)
                .border(1.dp, if (answered) lavender.copy(alpha = 0.28f) else hairline, RoundedCornerShape(20.dp))
                .animateContentSize(tween(320, easing = ease)).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(title, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.2).sp)
            content()
        }
    }
}

/** "Yes please" / "I have one", and how Jellyfin should run (on this PC unless Docker's chosen). */
@Composable
private fun Install(check: PcCheck?, already: ServerInfo?, way: InstallWay, onWay: (InstallWay) -> Unit, onHaveOne: () -> Unit, onUse: () -> Unit) {
    if (already != null) {
        Text("Jellyfin is already on this PC.", fontSize = 15.sp, color = Jb.textDim)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Pill("Use it", true, onUse) }
        return
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Pill("Yes please", true) {}
        Pill("I have one", false, onHaveOne)
    }
    when {
        check == null -> Row(verticalAlignment = Alignment.CenterVertically) {
            Spinner(16.dp); Spacer(Modifier.width(10.dp)); Text("Looking at this PC…", fontSize = 13.sp, color = Jb.textFaint)
        }
        check.ways.isEmpty() -> Text(check.missing,
            fontSize = 14.sp, color = bad, lineHeight = 20.sp)
        check.portTaken -> Text("Something else on this PC already uses Jellyfin's port (8096).", fontSize = 14.sp, color = bad, lineHeight = 20.sp)
        check.ways.size > 1 -> Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            for (w in check.ways) {
                val (icon, title, line) = when (w) {
                    InstallWay.Flatpak, InstallWay.Windows -> Triple(JbIcons.tv, "On this PC", "Simplest. No Docker.")
                    InstallWay.NewDocker -> Triple(JbIcons.box, "In Docker", "Docker first, then Jellyfin in it")
                    InstallWay.OwnDocker -> Triple(JbIcons.box, "In your Docker", "Added as a container")
                }
                WayTile(icon, title, line, recommended = w == InstallWay.Flatpak || w == InstallWay.Windows, on = w == way, Modifier.weight(1f).fillMaxHeight()) { onWay(w) }
            }
        }
    }
}

/**
 * "Just my films" (the default: Sykino plays what's in the folders, nothing more is installed) or complete
 * automation, with its short summary under "What's this?" (open while it's picked).
 */
@Composable
private fun Automate(on: Boolean, onPick: (Boolean) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Pill("Just my films", !on) { onPick(false) }
        Pill("Complete automation", on) { onPick(true) }
    }
    if (!on) Text("Sykino plays what's in your folders. Nothing else is installed.", fontSize = 14.sp, color = Jb.textDim, lineHeight = 20.sp)
    if (!on) Text(if (open) "Less" else "What's this?", fontSize = 13.sp, color = lavender, fontWeight = FontWeight.SemiBold,
        modifier = Modifier.clip(RoundedCornerShape(50)).clickable { open = !open }.padding(vertical = 4.dp))
    AnimatedVisibility(on || open, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) { Summary() }
}

/** With automation: the apps at work as a little 3D office, here in Sykino, in its own app, or not now. */
@Composable
private fun OfficeChoice(now: app.sykino.client.data.Settings.OfficeMode, onPick: (app.sykino.client.data.Settings.OfficeMode) -> Unit) {
    Text("Watch the apps at work in a little 3D office?", fontSize = 14.sp, color = Jb.text, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 10.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Pill("Not now", now == app.sykino.client.data.Settings.OfficeMode.Off) { onPick(app.sykino.client.data.Settings.OfficeMode.Off) }
        Pill("In Sykino", now == app.sykino.client.data.Settings.OfficeMode.Inside) { onPick(app.sykino.client.data.Settings.OfficeMode.Inside) }
        Pill("Its own app", now == app.sykino.client.data.Settings.OfficeMode.App) { onPick(app.sykino.client.data.Settings.OfficeMode.App) }
    }
    Text(when (now) {
        app.sykino.client.data.Settings.OfficeMode.Off -> "You can add it any time in Server admin → Office."
        app.sykino.client.data.Settings.OfficeMode.Inside -> "Server admin → Office shows each app as a person at work."
        app.sykino.client.data.Settings.OfficeMode.App -> "Sykino Office, for a phone, a PC or any browser, shows it instead. Server admin → Office says how to connect it."
    }, fontSize = 13.sp, color = Jb.textDim, lineHeight = 19.sp)
}

/** An answer as a pill: lavender to rose when it's the one. */
@Composable
private fun Pill(label: String, on: Boolean, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val lit by source.collectIsHighlightedAsState()
    val shape = RoundedCornerShape(50)
    Text(label, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = if (on) railBg else if (lit) Jb.text else Jb.textDim, maxLines = 1,
        modifier = Modifier.clip(shape).then(if (on) Modifier.background(railGradient) else Modifier.background(if (lit) glassLit else glass))
            .border(1.dp, if (on) Color.Transparent else if (lit) hairlineLit else hairline, shape).tvRing(lit, shape)
            .hoverable(source).clickable(interactionSource = source, indication = null, onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 9.dp))
}

@Composable
private fun WayTile(icon: ImageVector, title: String, line: String, recommended: Boolean, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val lit by source.collectIsHighlightedAsState()
    val shape = RoundedCornerShape(16.dp)
    val border by animateColorAsState(if (on) lavender else if (lit) hairlineLit else hairline, tween(200), label = "way")
    Column(
        modifier.clip(shape).background(if (on) lavender.copy(alpha = 0.10f) else if (lit) glass else Color.Transparent)
            .border(if (on) 1.5.dp else 1.dp, border, shape).tvRing(lit, shape)
            .hoverable(source).clickable(interactionSource = source, indication = null, onClick = onClick).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Image(icon, null, Modifier.size(20.dp), colorFilter = ColorFilter.tint(if (on) lavender else Jb.textDim))
            Spacer(Modifier.weight(1f))
            if (recommended) Text("Recommended", fontSize = 11.sp, color = good, fontWeight = FontWeight.SemiBold)
        }
        Text(title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 6.dp))
        Text(line, fontSize = 12.5.sp, color = Jb.textFaint, lineHeight = 17.sp)
    }
}

/** The folders going in, as chips (click one to rename it or say it's shows), and "Add a folder". */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Folders(folders: List<PickedFolder>, looking: Boolean, onEdit: (Int) -> Unit, onRemove: (Int) -> Unit, onAdd: () -> Unit) {
    FlowRow(Modifier.fillMaxWidth().animateContentSize(tween(300, easing = ease)), horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        folders.forEachIndexed { i, f -> FolderChip(f, { onEdit(i) }, { onRemove(i) }) }
        if (looking) Row(Modifier.height(40.dp).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Spinner(16.dp); Spacer(Modifier.width(10.dp)); Text("Looking for your films…", fontSize = 13.sp, color = Jb.textFaint)
        }
        Chip(JbIcons.plus, "Add a folder", strong = folders.isEmpty() && !looking, onClick = onAdd)
    }
    if (folders.isNotEmpty()) Text("Click one to rename it, or to say it holds TV shows.", fontSize = 12.5.sp, color = Jb.textFaint)
}

@Composable
private fun FolderChip(f: PickedFolder, onClick: () -> Unit, onRemove: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val lit by source.collectIsHighlightedAsState()
    val shape = RoundedCornerShape(50)
    val a = remember { Animatable(0f) }
    LaunchedEffect(Unit) { a.animateTo(1f, spring(dampingRatio = 0.6f, stiffness = Spring.StiffnessMediumLow)) }
    Row(
        Modifier.height(40.dp).graphicsLayer { scaleX = 0.85f + 0.15f * a.value; scaleY = scaleX; alpha = a.value.coerceIn(0f, 1f) }
            .clip(shape).background(Brush.horizontalGradient(listOf(lavender.copy(alpha = if (lit) 0.34f else 0.24f), rose.copy(alpha = if (lit) 0.26f else 0.16f))))
            .border(1.dp, lavender.copy(alpha = 0.35f), shape).tvRing(lit, shape)
            .hoverable(source).clickable(interactionSource = source, indication = null, onClick = onClick).padding(start = 14.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Image(if (f.kind == "tvshows") JbIcons.tv else JbIcons.film, null, Modifier.size(16.dp), colorFilter = ColorFilter.tint(Jb.text))
        Spacer(Modifier.width(8.dp))
        Text(f.name, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 220.dp))
        f.videos?.let { Text("  $it", fontSize = 12.sp, color = Jb.textDim) }
        Box(Modifier.size(32.dp).clip(CircleShape).clickable(onClick = onRemove), contentAlignment = Alignment.Center) {
            Image(JbIcons.close, "Don't add", Modifier.size(13.dp), colorFilter = ColorFilter.tint(Jb.textDim))
        }
    }
}

@Composable
private fun Chip(icon: ImageVector, label: String, strong: Boolean, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val lit by source.collectIsHighlightedAsState()
    val shape = RoundedCornerShape(50)
    Row(
        Modifier.height(40.dp).clip(shape).background(if (strong) lavender.copy(alpha = 0.16f) else if (lit) glassLit else glass)
            .border(1.dp, if (strong) lavender else if (lit) hairlineLit else hairline, shape).tvRing(lit, shape)
            .hoverable(source).clickable(interactionSource = source, indication = null, onClick = onClick).padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Image(icon, null, Modifier.size(15.dp), colorFilter = ColorFilter.tint(if (strong) lavender else Jb.textDim))
        Spacer(Modifier.width(7.dp))
        Text(label, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = if (strong) Jb.text else Jb.textDim)
    }
}

/** The big lavender-to-rose button. */
@Composable
internal fun GoButton(label: String, enabled: Boolean, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val lit by source.collectIsHighlightedAsState()
    val shape = RoundedCornerShape(50)
    val glow by animateFloatAsState(if (enabled) 1f else 0f, tween(400), label = "go")
    Box(
        Modifier.fillMaxWidth().height(58.dp).graphicsLayer { scaleX = if (lit && enabled) 1.015f else 1f; scaleY = scaleX }
            .clip(shape).background(glass).background(railGradient, alpha = 0.25f + 0.75f * glow).tvRing(lit, shape)
            .hoverable(source).clickable(interactionSource = source, indication = null, enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, fontSize = 17.sp, fontWeight = FontWeight.Bold, color = if (enabled) railBg else Jb.textFaint)
    }
}

// --- folders --------------------------------------------------------------------------------------

/** One folder: its name, films or TV shows, or leave it out. */
@Composable
private fun FolderSheet(f: PickedFolder, onChange: (PickedFolder) -> Unit, onRemove: () -> Unit, onDismiss: () -> Unit) {
    Overlay(onDismiss, maxWidth = 460.dp) {
        Text("This folder", fontSize = 20.sp, fontWeight = FontWeight.Bold)
        Text(f.path, fontSize = 12.5.sp, color = Jb.textFaint, maxLines = 2, overflow = TextOverflow.Ellipsis)
        JbField(f.name, { onChange(f.copy(name = it)) }, "Its name in Sykino", Modifier.fillMaxWidth(), onDone = onDismiss)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Pill("Films", f.kind == "movies") { onChange(f.copy(kind = "movies")) }
            Pill("TV shows", f.kind == "tvshows") { onChange(f.copy(kind = "tvshows")) }
        }
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            GlassButton("Don't add it", JbIcons.trash, onRemove, Modifier.weight(1f))
            Box(Modifier.weight(1f)) { GoButtonSmall("Done", f.name.isNotBlank(), onDismiss) }
        }
    }
}

@Composable
private fun GoButtonSmall(label: String, enabled: Boolean, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val lit by source.collectIsHighlightedAsState()
    val shape = RoundedCornerShape(50)
    Box(Modifier.fillMaxWidth().height(40.dp).clip(shape).background(if (enabled) railGradient else Brush.linearGradient(listOf(glass, glass)))
        .tvRing(lit, shape).hoverable(source).clickable(interactionSource = source, indication = null, enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center) {
        Text(label, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = if (enabled) railBg else Jb.textFaint)
    }
}

/** A card over the page; a click outside closes it. */
@Composable
private fun Overlay(onDismiss: () -> Unit, maxWidth: Dp, height: Dp? = null, content: @Composable ColumnScope.() -> Unit) {
    val a = remember { Animatable(0f) }
    LaunchedEffect(Unit) { a.animateTo(1f, tween(280, easing = ease)) }
    Box(Modifier.fillMaxSize().graphicsLayer { alpha = a.value }.background(Color.Black.copy(alpha = 0.6f)).tapToClose(onDismiss),
        contentAlignment = Alignment.Center) {
        Column(
            Modifier.padding(20.dp).widthIn(max = maxWidth).fillMaxWidth().then(if (height != null) Modifier.heightIn(max = height) else Modifier)
                .graphicsLayer { scaleX = 0.95f + 0.05f * a.value; scaleY = scaleX }
                .clip(RoundedCornerShape(24.dp)).background(sheetFill).border(1.dp, hairline2, RoundedCornerShape(24.dp))
                .swallowsTaps().keepsFocus().padding(22.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) { content() }
    }
}

/**
 * Picks a folder: places to start from (home, Videos, drives), the folders inside, Up, and what's in
 * the one you're in ("143 videos") before "Use this folder".
 */
@Composable
internal fun FolderChooser(source: FolderSource, onDismiss: () -> Unit, onPick: (String, FolderLook?) -> Unit) {
    var places by remember { mutableStateOf(emptyList<ServerFolder>()) }
    var at by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) {
        places = runCatching { source.places() }.getOrDefault(emptyList())
        if (at == null) at = (places.firstOrNull { it.name == "Videos" } ?: places.firstOrNull())?.path
    }
    val list by produceState<List<ServerFolder>?>(null, at) { value = null; value = at?.let { runCatching { source.list(it) }.getOrDefault(emptyList()) } ?: emptyList() }
    val look by produceState<FolderLook?>(null, at) { value = null; value = at?.let { runCatching { source.look(it) }.getOrNull() } }
    Overlay(onDismiss, maxWidth = 680.dp, height = 620.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Choose a folder", fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            RoundButton(JbIcons.close, "Close", onClick = onDismiss)
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (p in places) {
                val icon = when { p.drive -> JbIcons.drive; p.name == "Home" -> JbIcons.home; p.name == "Downloads" -> JbIcons.download; else -> JbIcons.folder }
                RailPill(p.name, selected = at == p.path || at?.startsWith(p.path + "/") == true && places.none { it.path.length > p.path.length && at?.startsWith(it.path) == true },
                    icon = icon) { at = p.path }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            RoundButton(JbIcons.back, "Up", onClick = { scope.launch { at?.let { a -> source.parent(a)?.let { at = it } } } })
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(at?.let { File(it).name.ifEmpty { it } } ?: "", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(at ?: "", fontSize = 12.sp, color = Jb.textFaint, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Column(Modifier.weight(1f, fill = false).heightIn(min = 160.dp).clip(RoundedCornerShape(14.dp)).background(Color.White.copy(alpha = 0.025f))
            .verticalScroll(rememberScrollState()).padding(6.dp)) {
            val l = list
            when {
                l == null -> Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { Spinner(24.dp) }
                l.isEmpty() -> Text("No folders in here.", fontSize = 14.sp, color = Jb.textFaint, modifier = Modifier.padding(14.dp))
                else -> l.forEach { f -> FolderRow(f.name) { at = f.path } }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                when {
                    at == null -> ""
                    look == null && source is LocalFolders -> "Counting…"
                    look == null -> ""
                    look!!.videos == 0 -> "No videos in here"
                    else -> {
                        // whole sentences, so each language says them its own way
                        val n = look!!.videos.toString() + if (look!!.complete) "" else "+"
                        val one = look!!.videos == 1 && look!!.complete
                        when {
                            look!!.shows && one -> "1 video · looks like TV shows"
                            look!!.shows -> "$n videos · looks like TV shows"
                            one -> "1 video"
                            else -> "$n videos"
                        }
                    }
                },
                fontSize = 13.5.sp, color = if (look?.videos == 0) Jb.textFaint else good, modifier = Modifier.weight(1f),
            )
            Box(Modifier.width(200.dp)) { GoButtonSmall("Use this folder", at != null) { at?.let { onPick(it, look) } } }
        }
    }
}

@Composable
private fun FolderRow(name: String, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val lit by source.collectIsHighlightedAsState()
    val focused by source.collectIsFocusedAsState()
    val shape = RoundedCornerShape(10.dp)
    Row(Modifier.fillMaxWidth().clip(shape).background(if (lit) glassLit else Color.Transparent).tvRing(focused, shape)
        .hoverable(source).clickable(interactionSource = source, indication = null, onClick = onClick).padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Image(JbIcons.folder, null, Modifier.size(18.dp), colorFilter = ColorFilter.tint(warn))
        Spacer(Modifier.width(12.dp))
        Text(name, fontSize = 15.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Image(JbIcons.chevron, null, Modifier.size(14.dp), colorFilter = ColorFilter.tint(Jb.textFaint))
    }
}

// --- the firewall -----------------------------------------------------------------------------------

/**
 * "Let your family in": this PC's firewall would keep the TVs and phones out, so the commands that open
 * Jellyfin's two ports to the home network (only) are shown, to be run by the app (one password) or
 * pasted into a terminal by the person themselves. Or not at all, and only this PC watches.
 */
@Composable
internal fun FirewallStep(commands: List<String>, networks: List<String>, compact: Boolean, onOpen: () -> Unit, onSelf: () -> Unit, onBack: () -> Unit,
                          asks: String = PcCheck(emptyList()).asks, shell: String = PcCheck(emptyList()).shell,
                          /** What gets through: "only Jellyfin", or the requests app. */
                          what: String = "Jellyfin", notNow: String = "Not now: only this PC will watch") {
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    var copied by remember { mutableStateOf(false) }
    // the commands are for those who want them; everyone else just presses the button
    var showing by remember { mutableStateOf(false) }
    LaunchedEffect(copied) { if (copied) { kotlinx.coroutines.delay(1600); copied = false } }
    Box(Modifier.fillMaxSize()) {
        Middle(compact) {
            Box(Modifier.rise(0).size(if (compact) 64.dp else 76.dp).clip(CircleShape).background(lavender.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
                Image(JbIcons.shield, null, Modifier.size(if (compact) 30.dp else 36.dp), colorFilter = ColorFilter.tint(lavender))
            }
            Text("Let your family in", fontSize = if (compact) 28.sp else 36.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.9).sp,
                textAlign = TextAlign.Center, modifier = Modifier.rise(1).padding(top = 22.dp))
            // whole sentences, so each language says it its own way
            Text(networks.firstOrNull()?.let { "This PC's firewall would keep the TVs and phones at home from finding $what. These let only $what through, and only from your home network ($it)." }
                ?: "This PC's firewall would keep the TVs and phones at home from finding $what. These let only $what through, and only from your home network.",
                fontSize = 16.sp, color = Jb.textDim, lineHeight = 23.sp, textAlign = TextAlign.Center,
                modifier = Modifier.rise(2).padding(top = 10.dp).widthIn(max = 540.dp))
            AnimatedVisibility(showing, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
            Column(Modifier.padding(top = 26.dp).widthIn(max = 720.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp))
                .background(Color.Black.copy(alpha = 0.35f)).border(1.dp, hairline, RoundedCornerShape(16.dp)).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(shell, fontSize = 12.5.sp, color = Jb.textFaint, modifier = Modifier.weight(1f))
                    GlassButton(if (copied) "Copied" else "Copy", null, {
                        clipboard.setText(androidx.compose.ui.text.AnnotatedString(commands.joinToString("\n"))); copied = true
                    }, small = true)
                }
                commands.forEach { Text(it, fontSize = 12.5.sp, fontFamily = FontFamily.Monospace, color = Jb.text, lineHeight = 18.sp) }
            }
            }
            Column(Modifier.rise(4).padding(top = 28.dp).widthIn(max = 380.dp).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                GoButton("Open them for me", true, onOpen)
                Text("$asks once", fontSize = 13.sp, color = Jb.textFaint, modifier = Modifier.padding(top = 8.dp))
                if (showing) GlassButton("I've run them myself", null, onSelf, Modifier.padding(top = 18.dp))
                else Text("Show the commands", fontSize = 13.sp, color = lavender,
                    modifier = Modifier.padding(top = 14.dp).clip(RoundedCornerShape(50)).clickable { showing = true }.padding(horizontal = 12.dp, vertical = 6.dp))
                Text(notNow, fontSize = 13.sp, color = Jb.textFaint,
                    modifier = Modifier.padding(top = 14.dp).clip(RoundedCornerShape(50)).clickable(onClick = onSelf).padding(horizontal = 12.dp, vertical = 6.dp))
            }
        }
        RoundButton(JbIcons.back, "Back", size = if (compact) 42.dp else 46.dp,
            modifier = Modifier.padding(start = if (compact) 16.dp else 32.dp, top = if (compact) 16.dp else 28.dp), onClick = onBack)
    }
}

// --- while it works, and done -----------------------------------------------------------------------

private fun SetupStep.label() = when (this) {
    SetupStep.Prepare -> "Getting your PC ready"
    SetupStep.Download -> "Downloading Jellyfin"
    SetupStep.Start -> "Starting Jellyfin"
    SetupStep.Owner -> "Making you the owner"
    SetupStep.Films -> "Adding your films"
    SetupStep.Automation -> "Getting Seerr and the rest"
    SetupStep.Connect -> "Connecting them together"
}

/** A ring that fills as it goes, the step it's on, and the short list; the raw lines behind "Show details". */
@Composable
internal fun Working(work: SetupWork, compact: Boolean, onRetry: () -> Unit, onBack: () -> Unit) {
    // a step that can't say how far it is still creeps on, so the ring never looks stuck
    val creep = remember { Animatable(0f) }
    LaunchedEffect(work.current, work.problem) {
        creep.snapTo(0f)
        if (work.problem == null) creep.animateTo(0.92f, tween(50_000, easing = CubicBezierEasing(0.1f, 0.6f, 0.3f, 1f)))
    }
    val target = work.overall(creep.value)
    val shown by animateFloatAsState(target, tween(700, easing = ease), label = "overall")
    var details by remember { mutableStateOf(false) }
    val failed = work.problem != null
    Middle(compact) {
        Ring(shown, failed, if (compact) 170.dp else 210.dp)
        Spacer(Modifier.height(30.dp))
        AnimatedContent(work.problem ?: work.current?.label().orEmpty(), label = "now",
            transitionSpec = { (fadeIn(tween(300)) + slideInVertically(tween(400, easing = ease)) { it / 3 }) togetherWith fadeOut(tween(150)) }) { t ->
            Text(t, fontSize = if (compact) 22.sp else 26.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.4).sp, textAlign = TextAlign.Center,
                modifier = Modifier.widthIn(max = 520.dp))
        }
        if (!failed && work.current == SetupStep.Prepare)
            Text(work.asks, fontSize = 15.sp, color = Jb.textDim, modifier = Modifier.padding(top = 8.dp))
        Spacer(Modifier.height(28.dp))
        Column(Modifier.widthIn(max = 320.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            val at = work.steps.indexOf(work.current)
            work.steps.forEachIndexed { i, s -> StepRow(s.label(), done = i < at || (i == at && work.fraction == 1f && !failed), now = i == at, failed = failed && i == at) }
        }
        if (failed) Row(Modifier.padding(top = 30.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            GlassButton("Change answers", null, onBack)
            Box(Modifier.width(160.dp)) { GoButtonSmall("Try again", true, onRetry) }
        }
        Text(if (details) "Hide details" else "Show details", fontSize = 13.sp, color = Jb.textFaint,
            modifier = Modifier.padding(top = 26.dp).clip(RoundedCornerShape(50)).clickable { details = !details }.padding(horizontal = 12.dp, vertical = 6.dp))
        AnimatedVisibility(details, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
            Column(Modifier.padding(top = 8.dp).widthIn(max = 720.dp).fillMaxWidth().height(240.dp).clip(RoundedCornerShape(12.dp))
                .background(Color.Black.copy(alpha = 0.4f)).verticalScroll(rememberScrollState(Int.MAX_VALUE)).padding(12.dp)) {
                work.log.forEach { Text(it, fontSize = 12.sp, fontFamily = FontFamily.Monospace, color = Jb.textDim) }
            }
        }
    }
}

/** A page's few things in the middle of the screen, scrolling when they don't fit (a phone on its side, Show details). */
@Composable
private fun Middle(compact: Boolean, content: @Composable ColumnScope.() -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).heightIn(min = maxHeight)
            .padding(horizontal = 24.dp, vertical = if (compact) 32.dp else 48.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center, content = content)
    }
}

@Composable
private fun StepRow(label: String, done: Boolean, now: Boolean, failed: Boolean) {
    val tick by animateFloatAsState(if (done) 1f else 0f, spring(dampingRatio = 0.5f, stiffness = Spring.StiffnessMedium), label = "step")
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(22.dp), contentAlignment = Alignment.Center) {
            when {
                failed -> Image(JbIcons.close, null, Modifier.size(14.dp), colorFilter = ColorFilter.tint(bad))
                done -> Box(Modifier.size(22.dp).graphicsLayer { scaleX = tick; scaleY = tick }.clip(CircleShape).background(railGradient), contentAlignment = Alignment.Center) {
                    Image(JbIcons.check, null, Modifier.size(13.dp), colorFilter = ColorFilter.tint(railBg))
                }
                now -> Spinner(18.dp)
                else -> Box(Modifier.size(7.dp).clip(CircleShape).background(hairline2))
            }
        }
        Spacer(Modifier.width(14.dp))
        Text(label, fontSize = 15.sp, color = when { failed -> bad; now -> Jb.text; done -> Jb.textDim; else -> Jb.textFaint },
            fontWeight = if (now) FontWeight.SemiBold else FontWeight.Normal)
    }
}

/** The whole setup as a ring, its percentage inside, slowly glowing round while it works. */
@Composable
private fun Ring(progress: Float, failed: Boolean, size: Dp) {
    val turn by endless(0f, 360f, infiniteRepeatable(tween(4000, easing = LinearEasing)), label = "ring")
    Box(Modifier.size(size), contentAlignment = Alignment.Center) {
        // a soft light going round behind the ring while it works
        if (!failed && !LocalPerformance.current) Box(Modifier.fillMaxSize().graphicsLayer { rotationZ = turn }.drawBehind {
            drawCircle(Brush.sweepGradient(listOf(Color.Transparent, lavender.copy(alpha = 0.16f), Color.Transparent), center))
        })
        Canvas(Modifier.fillMaxSize()) {
            val w = 9.dp.toPx()
            val box = Size(this.size.width - w, this.size.height - w)
            val tl = Offset(w / 2, w / 2)
            drawArc(hairline2, 0f, 360f, false, tl, box, style = Stroke(w))
            drawArc(if (failed) Brush.linearGradient(listOf(bad, bad)) else Brush.sweepGradient(listOf(lavender, rose, lavender), center),
                -90f, 360f * progress.coerceIn(0.005f, 1f), false, tl, box, style = Stroke(w, cap = StrokeCap.Round))
        }
        Text("${(progress * 100).toInt().coerceIn(0, 100)}%", fontSize = (size.value * 0.2f).sp, fontWeight = FontWeight.Bold,
            letterSpacing = (-1).sp, color = if (failed) bad else Jb.text)
    }
}

/** "5 films and 1 show are in" from the server's own counts; null when there's nothing yet. */
internal suspend fun foundWords(api: Jellyfin): String? {
    val c = api.getObj("/Items/Counts")
    val films = c.optInt("MovieCount"); val shows = c.optInt("SeriesCount")
    fun n(k: Int, one: String, many: String) = if (k == 1) "1 $one" else "$k $many"
    return when {
        films > 0 && shows > 0 -> "${n(films, "film", "films")} and ${n(shows, "show", "shows")} are in"
        films > 0 -> if (films == 1) "1 film is in" else "$films films are in"
        shows > 0 -> if (shows == 1) "1 show is in" else "$shows shows are in"
        else -> null
    }
}

/** All set: a tick drawn in a gradient ring, where the house reaches the server, and Start watching. */
@Composable
internal fun Done(name: String, address: String?, compact: Boolean, filled: Boolean = false, note: String? = null,
                  /** What went in, in words ("5 films and 1 show"), so the person can see it guessed right. */
                  found: String? = null, onDone: () -> Unit) {
    val ring = remember { Animatable(0f) }
    val tick = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        ring.animateTo(1f, spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessLow))
    }
    LaunchedEffect(Unit) { tick.animateTo(1f, tween(520, delayMillis = 260, easing = ease)) }
    Middle(compact) {
        Canvas(Modifier.size(if (compact) 120.dp else 150.dp).graphicsLayer { scaleX = 0.6f + 0.4f * ring.value; scaleY = scaleX; alpha = ring.value.coerceIn(0f, 1f) }) {
            drawCircle(Brush.linearGradient(listOf(lavender, rose), Offset.Zero, Offset(size.width, size.height)))
            val p = Path().apply {
                moveTo(size.width * 0.29f, size.height * 0.52f); lineTo(size.width * 0.44f, size.height * 0.66f); lineTo(size.width * 0.72f, size.height * 0.37f)
            }
            val out = Path()
            PathMeasure().apply { setPath(p, false); getSegment(0f, length * tick.value, out, true) }
            drawPath(out, railBg, style = Stroke(size.width * 0.075f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
        Spacer(Modifier.height(34.dp))
        Text(if (name.isNotEmpty()) "All set, $name!" else "All set!", fontSize = if (compact) 30.sp else 40.sp, fontWeight = FontWeight.Bold,
            letterSpacing = (-1).sp, textAlign = TextAlign.Center, modifier = Modifier.rise(1))
        Text(if (filled && found != null) "$found, ready to watch." else if (filled) "Your films are in and ready to watch." else "Your films keep going in while you watch; a small bar at the top shows how far.", fontSize = 16.sp, color = Jb.textDim,
            textAlign = TextAlign.Center, lineHeight = 23.sp, modifier = Modifier.rise(2).padding(top = 12.dp).widthIn(max = 460.dp))
        if (address != null) Address(address, Modifier.rise(3).padding(top = 26.dp))
        Text(if (address != null) "Phones and TVs at home find it by themselves. If one doesn't, type this address."
            else "Phones and TVs at home find it by themselves.", fontSize = 14.sp, color = Jb.textFaint, textAlign = TextAlign.Center,
            lineHeight = 20.sp, modifier = Modifier.rise(3).padding(top = 12.dp).widthIn(max = 420.dp))
        note?.let { Text(it, fontSize = 14.sp, color = Jb.textDim, textAlign = TextAlign.Center, lineHeight = 20.sp,
            modifier = Modifier.rise(4).padding(top = 18.dp).widthIn(max = 460.dp)) }
        Box(Modifier.rise(4).padding(top = 36.dp).widthIn(max = 360.dp)) { GoButton("Start watching", true, onDone) }
    }
}

/** The server's address in a pill, with Copy. */
@Composable
private fun Address(address: String, modifier: Modifier) {
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copied) { if (copied) { kotlinx.coroutines.delay(1600); copied = false } }
    Row(modifier.clip(RoundedCornerShape(50)).background(glass).border(1.dp, hairline2, RoundedCornerShape(50)).padding(start = 18.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Image(JbIcons.server, null, Modifier.size(16.dp), colorFilter = ColorFilter.tint(lavender))
        Spacer(Modifier.width(10.dp))
        Text(address, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.2.sp)
        Spacer(Modifier.width(12.dp))
        GlassButton(if (copied) "Copied" else "Copy", null, { clipboard.setText(androidx.compose.ui.text.AnnotatedString(address)); copied = true }, small = true)
    }
}
