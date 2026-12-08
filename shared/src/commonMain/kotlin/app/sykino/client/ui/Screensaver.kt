// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.ui

import app.sykino.sys.nowMs
import kotlin.concurrent.Volatile
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.sykino.client.AppVisibility
import app.sykino.client.LocalPlatform
import app.sykino.client.data.DeviceClass
import app.sykino.client.data.Item
import app.sykino.client.data.Jellyfin
import kotlinx.coroutines.delay

/**
 * A TV left alone for a few minutes (nothing playing): the films of its own library, one after another, slowly
 * drifting, with the time in a corner. Any press on the remote brings back the screen it covered, and that press does
 * nothing else. It keeps nothing awake: the TV still sleeps when its own settings say so.
 */
object Screensaver {
    var showing by mutableStateOf(false)
    @Volatile var lastPress = nowMs()
    @Volatile private var swallowUp = false
    /** Left alone this long, it starts. */
    const val AFTER_MS = 3 * 60_000L

    /**
     * Every key on the remote, before the app sees it (MainActivity). True when it was the screensaver's: the press
     * that ends it, and that key's letting go, reach nothing under it.
     */
    fun key(down: Boolean): Boolean {
        lastPress = nowMs()
        if (showing) { if (down) { showing = false; swallowUp = true }; return true }
        if (!down && swallowUp) { swallowUp = false; return true }
        return false
    }
}

/** Starts the screensaver when the TV has been left alone ([allowed]: nothing playing, signed in), and draws it over everything. */
@Composable
fun ScreensaverHost(api: Jellyfin, on: Boolean, allowed: Boolean) {
    // back from the TV's home screen: that counts as a press
    LaunchedEffect(AppVisibility.visible) { Screensaver.lastPress = nowMs() }
    LaunchedEffect(on, allowed) {
        if (!on || !allowed) { Screensaver.showing = false; return@LaunchedEffect }
        while (true) {
            delay(10_000)
            AppVisibility.awaitVisible()
            if (!AppVisibility.playing && nowMs() - Screensaver.lastPress >= Screensaver.AFTER_MS) Screensaver.showing = true
        }
    }
    AnimatedVisibility(Screensaver.showing && on && allowed, enter = fadeIn(tween(1500)), exit = fadeOut(tween(350))) {
        ScreensaverPictures(api)
    }
}

private class Shot(val picture: String, val logo: String?, val item: Item, val n: Int)

@Composable
private fun ScreensaverPictures(api: Jellyfin) {
    val ctx = coil3.compose.LocalPlatformContext.current
    val platform = LocalPlatform.current
    var shot by remember { mutableStateOf<Shot?>(null) }
    LaunchedEffect(Unit) {
        val films = runCatching { api.screensaverFilms() }.getOrDefault(emptyList())
        if (films.isEmpty()) return@LaunchedEffect
        val loader = coil3.SingletonImageLoader.get(ctx)
        // a TV short of memory gets pictures a little smaller (still sharp at its 1080p)
        val width = if (DeviceClass.tight) 1280 else 1920
        var i = 0
        var misses = 0
        while (misses < films.size) {
            val f = films[i % films.size]
            i++
            val url = api.backdrop(f, width)
            if (url == null) { misses++; continue }
            // the next picture is fetched while the one before stays, so it never fades in half loaded
            val done = loader.execute(platform.paintable(coil3.request.ImageRequest.Builder(ctx).data(url)).build())
            if (done !is coil3.request.SuccessResult) { misses++; continue }
            misses = 0
            shot = Shot(url, api.logo(f, 640), f, i)
            delay(SHOW_MS)
        }
    }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        Crossfade(shot, animationSpec = tween(1800), label = "screensaver") { s ->
            if (s != null) Box(Modifier.fillMaxSize()) {
                // a slow drift, so nothing sits still on the screen (not on a TV that draws slowly)
                val drift = remember { Animatable(1f) }
                LaunchedEffect(Unit) { if (!DrawSpeed.slow) drift.animateTo(1.08f, tween((SHOW_MS + 2000).toInt(), easing = LinearEasing)) }
                coil3.compose.AsyncImage(platform.paintable(coil3.request.ImageRequest.Builder(ctx).data(s.picture)).build(), null,
                    Modifier.fillMaxSize().graphicsLayer { scaleX = drift.value; scaleY = drift.value }, contentScale = ContentScale.Crop)
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.5f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.7f))))
                // its name, in the bottom corners in turn (nothing stays in one place for long)
                val left = s.n % 2 == 0
                Column(Modifier.align(if (left) Alignment.BottomStart else Alignment.BottomEnd).padding(horizontal = 56.dp, vertical = 44.dp),
                    horizontalAlignment = if (left) Alignment.Start else Alignment.End) {
                    if (s.logo != null) coil3.compose.AsyncImage(s.logo, s.item.title, Modifier.height(64.dp).widthIn(max = 320.dp),
                        contentScale = ContentScale.Fit, alignment = if (left) Alignment.CenterStart else Alignment.CenterEnd)
                    // the server's names, as they are (never taken for Sykino's own words)
                    else androidx.compose.material3.Text(s.item.title, fontSize = 28.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                    listOfNotNull(s.item.year?.toString(), s.item.genres.firstOrNull()).joinToString(" · ").takeIf { it.isNotEmpty() }?.let {
                        androidx.compose.material3.Text(it, fontSize = 14.sp, color = Color.White.copy(alpha = 0.7f), modifier = Modifier.padding(top = 8.dp))
                    }
                }
            }
        }
        // the time, top corners in turn with the pictures
        val n = shot?.n ?: 0
        var now by remember { mutableStateOf(clock()) }
        LaunchedEffect(Unit) { while (true) { now = clock(); delay(15_000) } }
        Text(now, fontSize = 34.sp, fontWeight = FontWeight.Light, color = Color.White.copy(alpha = 0.85f),
            modifier = Modifier.align(if (n % 2 == 0) Alignment.TopEnd else Alignment.TopStart).padding(horizontal = 56.dp, vertical = 40.dp))
    }
}

private const val SHOW_MS = 12_000L

private fun clock(): String =
    app.sykino.sys.localNow().let { app.sykino.sys.shortTime(it.hour, it.minute, app.sykino.sys.deviceLanguage()) }
