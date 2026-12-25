// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.ui

import androidx.compose.foundation.hoverable
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.wrapContentWidth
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
import androidx.compose.runtime.key
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.spring
import androidx.compose.ui.draw.blur
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import coil3.compose.LocalPlatformContext
import app.sykino.client.LocalPlatform
import androidx.compose.ui.platform.LocalDensity
import org.jetbrains.compose.resources.painterResource
import app.sykino.client.res.Res
import app.sykino.client.res.logo
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.sykino.client.data.Jellyfin
import app.sykino.client.data.ServerInfo
import app.sykino.client.data.PublicUser
import coil3.compose.AsyncImage
import coil3.compose.asPainter
import androidx.compose.ui.platform.testTag
import kotlinx.coroutines.async
import coil3.request.ImageRequest
import coil3.request.crossfade
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val bgTop = Color(0xFF27272E)
private val bgMid = Color(0xFF0C0C0F)
private val bgEdge = Color(0xFF050506)
private val shade = Color(0xFF070708)
private val nameGrey = Color(0xFFA9A7B0)
private val easeOut = CubicBezierEasing(0.2f, 0.8f, 0.3f, 1f)

/** Which generic face each profile gets (profile id -> slot), so no two look alike. */
private val LocalAvatarSlots = compositionLocalOf { emptyMap<String, Int>() }

/** "Who's watching?": poster wall, profile circles, then a PIN step (one tap for profiles without a password). */
@Composable
fun LoginScreen(api: Jellyfin, onSignedIn: () -> Unit, onChangeServer: () -> Unit) {
    val scope = rememberCoroutineScope()
    var users by remember { mutableStateOf<List<PublicUser>?>(null) }
    var chosen by remember { mutableStateOf<PublicUser?>(null) }
    var manual by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    val shake = remember { Animatable(0f) }
    var busy by remember { mutableStateOf(false) }
    var probing by remember { mutableStateOf(false) }
    // the server doesn't answer (off, or this device is somewhere else): said so, and asked again until it does. An
    // empty sign-in box looked as if the family's profiles were gone
    var away by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        while (true) {
            val found = api.publicUsers()
            if (found.isNotEmpty() || api.status(api.session.serverUrl) != null) {
                // (it only just came up: the profiles are asked for once more)
                val list = found.ifEmpty { api.publicUsers() }
                // Kids profile last, like Netflix
                users = list.sortedBy { GenericAvatars.isKids(it.name, it.id) }
                if (list.isEmpty()) manual = true
                away = false
                break
            }
            // another of its addresses may work from here (Tailscale, when away from home)
            if (runCatching { api.pickAddress() }.getOrDefault(false)) continue
            away = true
            delay(4000)
        }
    }

    val slots = remember(users) { GenericAvatars.assign(users.orEmpty().filterNot { GenericAvatars.isKids(it.name, it.id) }.map { it.id }) }
    LaunchedEffect(users) { users?.let { u -> GenericAvatars.learn(u.map { it.id to it.name }) } }

    fun signIn(user: String, pw: String) {
        // Enter on the keyboard while the button already works on it: one try, not two
        // (each wrong one counts towards the server locking the profile)
        if (busy) return
        error = null
        busy = true
        scope.launch {
            val err = api.login(user, pw)
            busy = false
            if (err == null && pw.isEmpty()) api.session.rememberOneTap(user)
            if (err == null && pw.isNotEmpty()) api.session.rememberNeedsPassword(user)
            if (err == null) onSignedIn() else if (api.resting != null) { chosen = null; password = "" } else {
                error = if (err.startsWith("Wrong")) "Wrong password or PIN." else err
                password = ""
                // a short, soft shake of the field
                shake.animateTo(0f, keyframes {
                    durationMillis = 420
                    -14f at 60; 12f at 130; -8f at 200; 6f at 270; -3f at 340; 0f at 420
                })
            }
        }
    }

    fun pick(u: PublicUser) {
        chosen = u
        error = null
        password = ""
        probing = true
        scope.launch {
            // outside its watching hours (or paused): the rest screen, before any password box or
            // keyboard, since signing in couldn't work anyway
            if (api.restsNow(u.name)) { probing = false; chosen = null; return@launch }
            // Jellyfin claims every profile has a password, so try without one first (once per profile):
            // no password means straight in, otherwise the box shows with no error
            if (api.session.needsPassword(u.name)) { probing = false; return@launch }
            val err = api.login(u.name, "")
            probing = false
            when {
                err == null -> { api.session.rememberOneTap(u.name); onSignedIn() }
                err.startsWith("Wrong") -> api.session.rememberNeedsPassword(u.name)
                // shut out after all: the rest screen shows, back on the profiles behind it
                api.resting != null -> chosen = null
                else -> error = err
            }
        }
    }

    BackHandler(enabled = chosen != null || (manual && !users.isNullOrEmpty())) {
        chosen = null
        manual = false
        error = null
    }

    CompositionLocalProvider(LocalAvatarSlots provides slots) {
    BoxWithConstraints(
        Modifier.fillMaxSize().drawBehind {
            drawRect(Brush.radialGradient(
                0f to bgTop, 0.55f to bgMid, 1f to bgEdge,
                center = Offset(size.width / 2, 0f), radius = size.maxDimension * 0.9f,
            ))
        },
    ) {
        val compact = maxWidth < 700.dp
        PosterWall(api.session.wallPosters, compact, blurred = chosen != null || manual)

        Box(Modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
            Brand(compact, Modifier.padding(start = if (compact) 18.dp else 30.dp, top = if (compact) 16.dp else 22.dp))

            val step = when {
                users == null && away -> 3
                users == null -> 0
                chosen == null && !manual -> 1
                else -> 2
            }
            AnimatedContent(
                step,
                // the chosen profile zooms gently into place; no sliding
                transitionSpec = {
                    (fadeIn(tween(420, delayMillis = 60)) + scaleIn(tween(460, easing = easeOut), initialScale = 0.9f)) togetherWith
                        (fadeOut(tween(200)) + scaleOut(tween(200), targetScale = 1.04f))
                },
                label = "step",
                modifier = Modifier.fillMaxSize(),
            ) { s ->
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    when (s) {
                        0 -> Spinner()
                        3 -> Away(api.session.serverName, onChangeServer)
                        1 -> Picker(api, users.orEmpty(), compact, error, onPick = ::pick, onOther = { manual = true })
                        else -> PasswordStep(
                            api, chosen, compact, name, { name = it }, password, { password = it }, error, busy, probing, shake.value,
                            onSubmit = { signIn(chosen?.name ?: name, password) },
                            onCancel = if (users.isNullOrEmpty()) null else ({ chosen = null; manual = false; error = null }),
                            onPhoneSignedIn = { chosen?.name?.let { api.session.rememberNeedsPassword(it) }; onSignedIn() },
                        )
                    }
                }
            }
            // drawn after the page, so its menu opens on top of everything
            SettingsGear(api, onChangeServer, Modifier.align(Alignment.TopEnd).padding(top = 10.dp, end = 12.dp))
        }
    }
}
}

/** The server doesn't answer: which one, what to look at, and another one to pick. It goes on by itself once it does. */
@Composable
private fun Away(server: String, onChangeServer: () -> Unit) {
    Column(Modifier.widthIn(max = 440.dp).padding(horizontal = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text("Can't reach ${server.ifBlank { "your server" }}", color = Jb.text, fontSize = 24.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
        Text("Is it on, and is this device on the same Wi-Fi? Sykino carries on by itself as soon as it answers.",
            color = Jb.textDim, fontSize = 15.sp, lineHeight = 21.sp, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 10.dp, bottom = 22.dp))
        Spinner()
        JbButton("Another server", onChangeServer, modifier = Modifier.padding(top = 24.dp).startFocus(rememberStartFocus()))
    }
}

// --- poster wall ---------------------------------------------------------------

/**
 * Tilted rows of posters drifting left and right, darkened behind the profiles; made-up ones before there are any films.
 * The wall appears whole, not row by row, and a film only comes back once the others have had their turn.
 */
@Composable
private fun PosterWall(posters: List<String>, compact: Boolean, blurred: Boolean) {
    val perf = LocalPerformance.current
    val blur by animateFloatAsState(if (blurred && !perf) 14f else 0f, tween(600), label = "blur")
    val shuffled = remember(posters) { posters.distinct().shuffled() }
    val appear = remember { Animatable(0f) }
    // the rows' drift, in ms: one row set crosses in 2 minutes, every other row in 2:20. Read only while
    // drawing, so the wall is just moved on each frame (it used to be built again, poster by poster, every
    // frame); and held still behind the password box, where the moving blur had to be painted whole each frame
    val drift = remember { androidx.compose.runtime.mutableLongStateOf(30_000L) }
    // (nor under another page, the list of servers say: a wall nobody sees doesn't keep the app drawing)
    val covered = !LocalPageOnTop.current
    LaunchedEffect(perf, blurred, covered) {
        if (perf || blurred || covered) return@LaunchedEffect
        var last = androidx.compose.runtime.withFrameMillis { it }
        while (true) androidx.compose.runtime.withFrameMillis { now -> drift.longValue += now - last; last = now }
    }
    val context = LocalPlatformContext.current
    val density = LocalDensity.current

    BoxWithConstraints(Modifier.fillMaxSize().graphicsLayer { alpha = appear.value }.blur(blur.dp), contentAlignment = Alignment.Center) {
        // The wall is tilted and a touch enlarged; it's just big enough to reach the screen's corners
        val zoom = 1.1f
        val tilt = app.sykino.sys.toRadians(8.0)
        val cos = kotlin.math.cos(tilt).toFloat()
        val sin = kotlin.math.sin(tilt).toFloat()
        val gap = 14.dp
        val wallW = (maxWidth * cos + maxHeight * sin) / zoom + gap
        val wallH = (maxWidth * sin + maxHeight * cos) / zoom + gap
        // posters per row (one set): long enough that a row never shows the same poster twice as it slides
        val pw = if (compact) 96.dp else 150.dp
        val ph = if (compact) 144.dp else 225.dp
        val per = kotlin.math.ceil((wallW + pw) / (pw + gap)).toInt()
        val rows = kotlin.math.ceil((wallH + gap) / (ph + gap)).toInt()
        val slots = per * rows

        // every poster fetched first, at the size it's shown, and drawn from what came back, so the wall
        // fades in whole. One that fails (a slow phone connection, a film gone from the server) makes way
        // for the next film; a slow server gets eight seconds, then the wall shows what it has
        val tileW = with(density) { pw.roundToPx() }
        val tileH = with(density) { ph.roundToPx() }
        var wall by remember(shuffled, tileW) { mutableStateOf<List<Pair<String, androidx.compose.ui.graphics.painter.Painter>>?>(null) }
        LaunchedEffect(shuffled, tileW, slots) {
            val got = mutableListOf<Pair<String, androidx.compose.ui.graphics.painter.Painter>>()
            if (shuffled.isNotEmpty()) {
                val loader = coil3.SingletonImageLoader.get(context)
                kotlinx.coroutines.withTimeoutOrNull(8000) {
                    var next = 0
                    while (got.size < slots && next < shuffled.size) {
                        val batch = shuffled.subList(next, minOf(shuffled.size, next + slots - got.size))
                        next += batch.size
                        got += kotlinx.coroutines.coroutineScope {
                            batch.map { u ->
                                async {
                                    val req = ImageRequest.Builder(context).data(u).size(tileW, tileH).build()
                                    (runCatching { loader.execute(req) }.getOrNull() as? coil3.request.SuccessResult)?.image?.let { u to it.asPainter(context) }
                                }
                            }.mapNotNull { it.await() }
                        }
                    }
                }
            }
            wall = got.take(slots)
            if (perf) appear.snapTo(1f) else appear.animateTo(1f, tween(1200))
        }
        val shown = wall ?: return@BoxWithConstraints

        val rowWidth = (pw + gap) * per
        val rowPx = with(density) { rowWidth.toPx() }
        Column(
            Modifier
                .requiredSize(wallW, wallH)
                .graphicsLayer { rotationZ = -8f; scaleX = zoom; scaleY = zoom },
            verticalArrangement = Arrangement.spacedBy(gap),
        ) {
            val dim = remember { ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0.85f); timesAssign(ColorMatrix(floatArrayOf(
                0.8f, 0f, 0f, 0f, 0f, 0f, 0.8f, 0f, 0f, 0f, 0f, 0f, 0.8f, 0f, 0f, 0f, 0f, 0f, 1f, 0f))) }) }
            for (r in 0 until rows) {
                Row(
                    // from the wall's left edge: a row wider than the wall would otherwise be centred, and
                    // its slide would then leave half the screen bare every other row
                    Modifier.graphicsLayer {
                        // each row holds its posters twice, so sliding by one set loops seamlessly
                        val ms = drift.longValue
                        translationX = if (r % 2 == 0) -(ms % 120_000L) / 120_000f * rowPx else (((ms + 5_000L) % 140_000L) / 140_000f - 1f) * rowPx
                    }.wrapContentWidth(Alignment.Start, unbounded = true).requiredWidth(rowWidth * 2),
                    horizontalArrangement = Arrangement.spacedBy(gap),
                ) {
                    for (i in 0 until per * 2) {
                        // each row its own run of films, so with fewer films than places a film
                        // comes back as far away as it can; made-up posters only without any films
                        val n = r * per + i % per
                        val poster = if (shown.isEmpty()) null else shown[n % shown.size]
                        if (poster == null) MadeUpPoster(n * 7 + r, Modifier.size(pw, ph).clip(RoundedCornerShape(8.dp)).graphicsLayer { alpha = 0.8f })
                        else androidx.compose.foundation.Image(poster.second, null,
                            Modifier.size(pw, ph).clip(RoundedCornerShape(8.dp)).testTag("wall:" + poster.first),
                            contentScale = ContentScale.Crop, colorFilter = dim)
                    }
                }
            }
        }
    }
    // Shade: dark oval behind the profiles, darker towards the bottom.
    Box(Modifier.fillMaxSize().drawBehind {
        // CSS "radial-gradient(ellipse 55% 45% at 50% 38%)": an oval, wide and short
        val c = Offset(size.width / 2, size.height * 0.38f)
        withTransform({ scale(1f, (size.height * 0.45f) / (size.width * 0.55f), c) }) {
            drawCircle(
                Brush.radialGradient(0f to shade.copy(alpha = 0.9f), 1f to shade.copy(alpha = 0.55f), center = c, radius = size.width * 0.55f),
                radius = size.maxDimension * 2, center = c,
            )
        }
        drawRect(Brush.verticalGradient(
            0f to shade.copy(alpha = 0.35f), 0.4f to shade.copy(alpha = 0.2f), 1f to shade.copy(alpha = 0.85f),
        ))
    })
}

// --- brand + settings ------------------------------------------------------------

@Composable
private fun Brand(compact: Boolean, modifier: Modifier) {
    val platform = LocalPlatform.current
    val isTv = LocalIsTv.current
    val appear = remember { Animatable(0f) }
    val fade = motion(tween<Float>(900))
    LaunchedEffect(Unit) { delay(100); appear.animateTo(1f, fade) }
    val mark = if (compact) 42.dp else 52.dp
    Row(
        modifier
            .graphicsLayer { alpha = appear.value }
            .then(if (isTv) Modifier else Modifier.clickable(indication = null, interactionSource = remember { MutableInteractionSource() }) {
                platform.openUrl(GITHUB_URL)
            }),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LogoMark(mark, halo = true)
        Spacer(Modifier.width(if (compact) 11.dp else 14.dp))
        Text(sykinoName(), fontSize = if (compact) 23.sp else 30.sp, fontWeight = FontWeight.ExtraBold,
            letterSpacing = (-0.5).sp, lineHeight = if (compact) 24.sp else 31.sp)
    }
}

@Composable
private fun SettingsGear(api: Jellyfin, onChangeServer: () -> Unit, modifier: Modifier) {
    var open by remember { mutableStateOf(false) }
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsHighlightedAsState()
    val turn by animateFloatAsState(if (focused || open) 60f else 0f, tween(300), label = "gear")
    Column(modifier, horizontalAlignment = Alignment.End) {
        Box(
            Modifier.size(48.dp).clip(CircleShape)
                .hoverable(source).clickable(interactionSource = source, indication = null) { open = !open },
            contentAlignment = Alignment.Center,
        ) {
            Image(JbIcons.gear, "Settings", Modifier.size(28.dp).graphicsLayer { rotationZ = turn },
                colorFilter = ColorFilter.tint(if (focused || open) Color.White else nameGrey))
        }
        androidx.compose.animation.AnimatedVisibility(open,
            enter = fadeIn(tween(260)) + androidx.compose.animation.slideInVertically(tween(300, easing = easeOut)) { -it / 6 },
            exit = fadeOut(tween(160)) + androidx.compose.animation.slideOutVertically(tween(180)) { -it / 8 }) {
          Column(
            // as wide as its longest line, not the whole screen
            Modifier.padding(top = 4.dp).width(IntrinsicSize.Max).clip(RoundedCornerShape(18.dp))
                .background(Brush.verticalGradient(listOf(Color(0xF21C1C21), Color(0xF2141417))))
                .border(1.dp, Jb.cardBorder, RoundedCornerShape(18.dp)).padding(vertical = 8.dp),
        ) {
            Text("Connected to", color = Jb.textFaint, fontSize = 11.sp, modifier = Modifier.padding(start = 18.dp, end = 18.dp, top = 6.dp))
            Text(serverName(ServerInfo(api.session.serverId, api.session.serverName, api.session.serverUrl), api.session.recentServers), color = Jb.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(start = 18.dp, end = 18.dp, bottom = 8.dp))
            Box(Modifier.fillMaxWidth().height(1.dp).background(Jb.line))
            MenuItem("Manage servers", onChangeServer)
          }
        }
    }
}

@Composable
private fun MenuItem(label: String, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsHighlightedAsState()
    Text(
        label, color = if (focused) Color.White else Jb.text, fontSize = 15.sp, textAlign = TextAlign.Start,
        modifier = Modifier.fillMaxWidth().background(if (focused) Jb.line else Color.Transparent)
            .hoverable(source).clickable(interactionSource = source, indication = null, onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 13.dp),
    )
}

// --- profile picker ---------------------------------------------------------------

@Composable
private fun Picker(api: Jellyfin, users: List<PublicUser>, compact: Boolean, error: String?, onPick: (PublicUser) -> Unit, onOther: () -> Unit) {
    val first = rememberStartFocus(LocalIsTv.current, users)
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        FadeUp(150) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Who's watching?", fontSize = if (compact) 34.sp else 52.sp, fontWeight = FontWeight.ExtraBold,
                    letterSpacing = (-1).sp, color = Color.White)
            }
        }
        Spacer(Modifier.height(if (compact) 36.dp else 50.dp))
        // on a TV or PC the whole family stays on one row: the circles get a little smaller rather than
        // a fifth or sixth profile dropping below the screen's edge
        androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth()) {
            val gap = if (compact) 14.dp else 30.dp
            val n = users.size.coerceAtLeast(1)
            val size = if (compact) 104.dp else ((maxWidth - 96.dp - gap * (n - 1)) / n - 24.dp).coerceIn(112.dp, 150.dp)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(gap, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(22.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                users.forEachIndexed { i, u ->
                    FadeUp(350 + 150 * i.coerceAtMost(4)) {
                        ProfileCircle(api, u, size, if (i == 0) Modifier.startFocus(first) else Modifier) { onPick(u) }
                    }
                }
            }
        }
        if (error != null) Text(error, color = Jb.danger, fontSize = 14.sp, modifier = Modifier.padding(top = 20.dp))
        FadeUp(1100) {
            Text("Sign in with another name", color = Jb.textFaint, fontSize = 13.sp,
                modifier = Modifier.padding(top = 30.dp).clickable(onClick = onOther).padding(8.dp))
        }
    }
}

/** Fades in and rises 16dp after a delay (the web theme's jfFadeUp). */
@Composable
private fun FadeUp(delayMs: Int, content: @Composable () -> Unit) {
    val p = remember { Animatable(0f) }
    LaunchedEffect(Unit) { delay(delayMs.toLong()); p.animateTo(1f, tween(800, easing = easeOut)) }
    val density = LocalDensity.current
    Box(Modifier.graphicsLayer { alpha = p.value; translationY = (1f - p.value) * with(density) { 16.dp.toPx() } }) { content() }
}

@Composable
private fun Avatar(api: Jellyfin, u: PublicUser?, size: Dp, modifier: Modifier = Modifier) {
    Box(
        modifier.size(size).clip(CircleShape).background(bgTop),
        contentAlignment = Alignment.Center,
    ) {
        if (u == null) Text("?", fontSize = (size.value * 0.4f).sp, color = Color.White)
        else GenericAvatars.Face(LocalAvatarSlots.current[u.id] ?: 0, GenericAvatars.isKids(u.name, u.id), Modifier.fillMaxSize())
        u?.let { api.userImage(it, 400) }?.let {
            AsyncImage(ImageRequest.Builder(LocalPlatformContext.current).data(it).crossfade(250).build(), null,
                Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        }
    }
}

@Composable
private fun ProfileCircle(api: Jellyfin, u: PublicUser, size: Dp, modifier: Modifier, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsHighlightedAsState()
    val scale by animateFloatAsState(if (focused) 1.08f else 1f, tween(220, easing = easeOut), label = "scale")
    val ring by animateFloatAsState(if (focused) 1f else 0f, tween(250), label = "ring")
    Column(
        modifier.width(size + 24.dp).hoverable(source).clickable(interactionSource = source, indication = null, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.padding(8.dp).scale(scale).drawBehind {
                // soft drop shadow + gradient ring on focus
                drawCircle(Color.Black.copy(alpha = 0.45f), radius = this.size.minDimension / 2 + 6.dp.toPx(),
                    center = center.copy(y = center.y + 10.dp.toPx()))
                if (ring > 0f) drawCircle(
                    Brush.linearGradient(listOf(Jb.gold, Jb.lens), start = Offset.Zero, end = Offset(this.size.width, this.size.height)),
                    radius = this.size.minDimension / 2 + 4.5f.dp.toPx(), alpha = ring, style = Stroke(4.dp.toPx()),
                )
            },
        ) { Avatar(api, u, size) }
        Text(u.name, color = if (focused) Color.White else nameGrey, fontSize = if (size < 120.dp) 16.sp else 19.sp,
            modifier = Modifier.padding(top = 10.dp))
    }
}

// --- password step --------------------------------------------------------------------

@Composable
private fun PasswordStep(
    api: Jellyfin,
    user: PublicUser?,
    compact: Boolean,
    name: String,
    onName: (String) -> Unit,
    password: String,
    onPassword: (String) -> Unit,
    error: String?,
    busy: Boolean,
    probing: Boolean,
    shakeDx: Float,
    onSubmit: () -> Unit,
    onCancel: (() -> Unit)?,
    onPhoneSignedIn: () -> Unit = {},
) {
    val pwFocus = remember { FocusRequester() }
    val nameFocus = remember { FocusRequester() }
    // keyboard only after the zoom has settled, so the page doesn't jump while it's still appearing
    // (and only once the profile's checked: while it is, no box to type in)
    LaunchedEffect(user, probing) { if (probing) return@LaunchedEffect; delay(480); runCatching { if (user == null) nameFocus.requestFocus() else pwFocus.requestFocus() } }
    Column(
        Modifier.widthIn(max = 340.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (user != null) {
            val avatar = if (compact) 120.dp else 160.dp
            Box(Modifier.drawBehind {
                drawCircle(Color.White.copy(alpha = 0.1f), radius = size.minDimension / 2 + 18.dp.toPx())
                drawCircle(Color.White.copy(alpha = 0.06f), radius = size.minDimension / 2 + 30.dp.toPx())
            }) { Avatar(api, user, avatar) }
            Text(user.name, fontSize = 26.sp, color = Color.White, modifier = Modifier.padding(top = 6.dp, bottom = 12.dp))
        } else {
            Text("Sign in", fontSize = 28.sp, fontWeight = FontWeight.SemiBold, color = Color.White,
                modifier = Modifier.padding(bottom = 10.dp))
        }
        if (user != null && probing) {
            Spinner()
            return@Column
        }
        if (user == null) PillField(name, onName, "Name", false, Modifier.focusRequester(nameFocus)) { runCatching { pwFocus.requestFocus() } }
        PillField(password, onPassword, "Password or PIN", true,
            Modifier.focusRequester(pwFocus).graphicsLayer { translationX = shakeDx * density }, onSubmit)
        if (error != null) Text(error, color = Jb.danger, fontSize = 14.sp, textAlign = TextAlign.Center)
        WhitePill(if (busy) null else "Sign in", onSubmit, Modifier.fillMaxWidth().padding(top = 4.dp), busy)
        // a TV or PC: or with the profile's phone (Quick Connect)
        val platform = app.sykino.client.LocalPlatform.current
        if (user != null && (platform.isTv || platform.isPc)) PhoneSignIn(api, user, onPhoneSignedIn)
        if (onCancel != null) {
            val source = remember { MutableInteractionSource() }
            val focused by source.collectIsHighlightedAsState()
            Text("Cancel", color = if (focused) Color.White else nameGrey, fontSize = 15.sp,
                modifier = Modifier.clip(RoundedCornerShape(50)).hoverable(source).clickable(interactionSource = source, indication = null, onClick = onCancel)
                    .padding(horizontal = 18.dp, vertical = 10.dp))
        }
    }
}

/** Frosted pill field. PINs show as popping dots over transparent text, so editing still works. */
@Composable
private fun PillField(value: String, onChange: (String) -> Unit, hint: String, password: Boolean, modifier: Modifier, onDone: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsHighlightedAsState()
    val perf = LocalPerformance.current
    val edge by animateFloatAsState(if (focused) 1f else 0f, tween(220), label = "edge")
    androidx.compose.foundation.text.BasicTextField(
        value, onChange,
        singleLine = true,
        interactionSource = source,
        textStyle = androidx.compose.ui.text.TextStyle(fontFamily = Jb.font, color = if (password) Color.Transparent else Color.White,
            fontSize = 19.sp, textAlign = TextAlign.Center),
        cursorBrush = androidx.compose.ui.graphics.SolidColor(if (password) Color.Transparent else Color.White),
        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
            keyboardType = if (password) androidx.compose.ui.text.input.KeyboardType.Password else androidx.compose.ui.text.input.KeyboardType.Text,
            imeAction = androidx.compose.ui.text.input.ImeAction.Done,
            autoCorrectEnabled = false,
            showKeyboardOnFocus = !LocalIsTv.current,
        ),
        keyboardActions = androidx.compose.foundation.text.KeyboardActions(onAny = { onDone() }),
        modifier = modifier.fillMaxWidth(),
        decorationBox = { inner ->
            Box(
                Modifier.fillMaxWidth().height(58.dp).clip(RoundedCornerShape(50))
                    // frosted glass: light veil over the blurred wall, brighter at the top
                    .background(Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.16f), Color.White.copy(alpha = 0.07f))))
                    .border(
                        1.dp + 0.5.dp * edge,
                        Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.45f + 0.5f * edge), Color.White.copy(alpha = 0.12f + 0.4f * edge))),
                        RoundedCornerShape(50),
                    )
                    .padding(horizontal = 20.dp),
                contentAlignment = Alignment.Center,
            ) {
                if (value.isEmpty()) Text(hint, color = nameGrey, fontSize = 17.sp)
                if (password) Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    value.forEachIndexed { i, _ -> key(i) { PinDot(animate = !perf) } }
                }
                inner()
            }
        },
    )
}

@Composable
private fun PinDot(animate: Boolean) {
    val p = remember { Animatable(if (animate) 0f else 1f) }
    LaunchedEffect(Unit) { p.animateTo(1f, spring(dampingRatio = 0.45f, stiffness = 500f)) }
    Box(Modifier.size(11.dp).graphicsLayer { scaleX = p.value; scaleY = p.value; alpha = p.value.coerceIn(0f, 1f) }
        .clip(CircleShape).background(Color.White))
}

@Composable
private fun WhitePill(text: String?, onClick: () -> Unit, modifier: Modifier, busy: Boolean) {
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsHighlightedAsState()
    val scale by animateFloatAsState(if (focused) 1.04f else 1f, tween(200), label = "s")
    Box(
        modifier.scale(scale).height(54.dp).clip(RoundedCornerShape(50))
            .background(if (focused) Color.White else Color(0xFFE8EAF0))
            .focusRing(focused, RoundedCornerShape(50), 3.dp, Jb.accent)
            .hoverable(source).clickable(interactionSource = source, indication = null, enabled = !busy, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        if (busy) Spinner(22.dp)
        else if (text != null) Text(text, color = bgMid, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
    }
}
