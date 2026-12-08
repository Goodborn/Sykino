// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.sykino.client.ui.Jb
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
import app.sykino.client.data.Jellyfin
import app.sykino.client.data.Session
import app.sykino.client.ui.AdminScreen
import app.sykino.client.ui.FilmsGoingIn
import app.sykino.client.ui.SykinoTheme
import app.sykino.client.ui.LoginScreen
import app.sykino.client.ui.railBackground
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.test.Test

/**
 * The README's first-setup pictures, from a real server just set up by the app: JB_SHOT_SERVER,
 * JB_SHOT_USER and JB_SHOT_PW (its owner), into JB_RENDER_DIR. Nothing runs without them.
 * Cropped into screenshots/src (card-*, banner-*), then tools/readme-images.py lays out the rows.
 */
class ReadmeShotsTest {
    @OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
    private fun paint(dir: File, name: String, seconds: Int, w: Int = 1600, h: Int = 1000, density: Float = 1f, content: @Composable () -> Unit) {
        val scene = ImageComposeScene(w, h, Density(density)) {
            CompositionLocalProvider(LocalPlatform provides ScreensTest.FakePlatform(false)) { SykinoTheme(content) }
        }
        // real time passes too, so the server answers and the posters load
        var t = 0L
        repeat(seconds * 5) { scene.render(t); t += 200_000_000L; Thread.sleep(200) }
        scene.render(t).encodeToData()?.bytes?.let { File(dir, "$name.png").writeBytes(it) }
        scene.close()
    }

    /** The README's banner over the setup pictures (JB_RENDER_DIR and JB_BANNER=1). */
    @Test
    fun paintSetupBanner() {
        val dir = System.getenv("JB_RENDER_DIR")?.let(::File) ?: return
        if (System.getenv("JB_BANNER") != "1") return
        dir.mkdirs()
        paint(dir, "shot_setup_banner", 3, w = 2340, h = 366, density = 2340f / 1600f) {
            SectionBanner("Three answers…", "then Popcorn!", "Under 5 minutes · No terminal · No dashboard · Any Linux",
                above = "No Jellyfin? No Server?") { PosterFan() }
        }
    }

    /** The slimmer banners that start each README section. */
    @Test
    fun paintSectionBanners() {
        val dir = System.getenv("JB_RENDER_DIR")?.let(::File) ?: return
        if (System.getenv("JB_BANNER") != "1") return
        dir.mkdirs()
        paint(dir, "shot_section_pc", 3, w = 2340, h = 366, density = 2340f / 1600f) {
            SectionBanner("On your PC", "and TV", "Remote, mouse or keyboard. The same calm look on every big screen.") { PcAndTv() }
        }
        paint(dir, "shot_section_phone", 3, w = 2340, h = 366, density = 2340f / 1600f) {
            SectionBanner("On your", "phone", "Touch first, and films saved for trips. Progress syncs back.") { Phone() }
        }
        paint(dir, "shot_section_more", 3, w = 2340, h = 366, density = 2340f / 1600f) {
            SectionBanner("More to", "love", "Watch together, Server admin, Stutter rescue and Find a line.") { Tiles() }
        }
    }

    @Composable
    private fun SectionBanner(first: String, accent: String, line: String, above: String? = null, art: @Composable () -> Unit) {
        Box(Modifier.fillMaxSize().background(app.sykino.client.ui.railBg)) {
            app.sykino.client.ui.CalmGlow()
            Row(Modifier.fillMaxSize().padding(horizontal = 70.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    if (above != null) Text(above, fontSize = 24.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.8).sp, color = Jb.text,
                        modifier = Modifier.padding(bottom = 2.dp))
                    Text(buildAnnotatedString {
                        append("$first ")
                        withStyle(SpanStyle(brush = app.sykino.client.ui.railGradient)) { append(accent) }
                    }, fontSize = 50.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-1.5).sp, color = Jb.text)
                    Text(line, fontSize = 18.sp, color = Jb.textDim, modifier = Modifier.padding(top = 8.dp))
                }
                Box(Modifier.size(420.dp, 260.dp).graphicsLayer { scaleX = 0.8f; scaleY = 0.8f }, contentAlignment = Alignment.Center) { art() }
            }
        }
    }

    /** A made-up poster scene in a rounded screen with a thin bezel. */
    @Composable
    private fun Screen(w: androidx.compose.ui.unit.Dp, h: androidx.compose.ui.unit.Dp, seed: Int, corner: androidx.compose.ui.unit.Dp, modifier: Modifier = Modifier) {
        Box(modifier.size(w, h).graphicsLayer { shadowElevation = 22.dp.toPx(); shape = RoundedCornerShape(corner); clip = true }
            .background(androidx.compose.ui.graphics.Color(0xFF05060A)).padding(5.dp).clip(RoundedCornerShape(corner - 4.dp))) {
            app.sykino.client.ui.MadeUpPoster(seed, Modifier.fillMaxSize())
        }
    }

    @Composable
    private fun PcAndTv() {
        Box(Modifier.size(420.dp, 260.dp)) {
            // the TV behind, the laptop in front of it
            Screen(300.dp, 172.dp, 24, 12.dp, Modifier.align(Alignment.TopEnd).padding(top = 6.dp))
            Box(Modifier.align(Alignment.TopEnd).padding(top = 180.dp, end = 120.dp).size(60.dp, 6.dp).clip(RoundedCornerShape(50))
                .background(androidx.compose.ui.graphics.Color.White.copy(alpha = 0.12f)))
            Column(Modifier.align(Alignment.BottomStart).padding(bottom = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Screen(210.dp, 132.dp, 3, 10.dp)
                Box(Modifier.size(250.dp, 10.dp).clip(RoundedCornerShape(bottomStart = 8.dp, bottomEnd = 8.dp, topStart = 2.dp, topEnd = 2.dp))
                    .background(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(androidx.compose.ui.graphics.Color(0xFF3A3B48), androidx.compose.ui.graphics.Color(0xFF1C1D26)))))
            }
        }
    }

    @Composable
    private fun Phone() {
        Box(Modifier.size(420.dp, 260.dp), contentAlignment = Alignment.Center) {
            Screen(118.dp, 240.dp, 52, 22.dp, Modifier.graphicsLayer { rotationZ = -8f; translationX = -70.dp.toPx(); alpha = 0.55f; scaleX = 0.88f; scaleY = 0.88f })
            Screen(118.dp, 240.dp, 37, 22.dp, Modifier.graphicsLayer { rotationZ = 8f; translationX = 70.dp.toPx(); alpha = 0.55f; scaleX = 0.88f; scaleY = 0.88f })
            Screen(124.dp, 252.dp, 8, 24.dp)
        }
    }

    @Composable
    private fun Tiles() {
        val icons = listOf(app.sykino.client.ui.JbIcons.heart, app.sykino.client.ui.JbIcons.peopleLine, app.sykino.client.ui.JbIcons.spark,
            app.sykino.client.ui.JbIcons.search, app.sykino.client.ui.JbIcons.playLine, app.sykino.client.ui.JbIcons.folder)
        val tints = listOf(app.sykino.client.ui.rose, app.sykino.client.ui.good, app.sykino.client.ui.warn,
            androidx.compose.ui.graphics.Color(0xFF8FB5E6), app.sykino.client.ui.lavender, app.sykino.client.ui.rose)
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            for (r in 0..1) Row(Modifier.padding(start = if (r == 1) 50.dp else 0.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                for (c in 0..2) {
                    val i = r * 3 + c
                    Box(Modifier.size(96.dp).graphicsLayer { rotationZ = (i - 2.5f) * 2.5f; shadowElevation = 16.dp.toPx(); shape = RoundedCornerShape(24.dp); clip = true }
                        .background(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(tints[i].copy(alpha = 0.22f), androidx.compose.ui.graphics.Color(0xFF11121A))))
                        .border(1.dp, app.sykino.client.ui.hairline2, RoundedCornerShape(24.dp)), contentAlignment = Alignment.Center) {
                        androidx.compose.foundation.Image(icons[i], null, Modifier.size(40.dp), colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(tints[i]))
                    }
                }
            }
        }
    }

    /** A fan of made-up posters, the newest in front. */
    @Composable
    private fun PosterFan() {
        Box(Modifier.size(420.dp, 260.dp), contentAlignment = Alignment.Center) {
            for ((i, place) in listOf(-2, 2, -1, 1, 0).withIndex()) {
                val depth = kotlin.math.abs(place)
                Box(Modifier.size(140.dp, 210.dp).graphicsLayer {
                    translationX = place * 62.dp.toPx(); translationY = depth * 12.dp.toPx()
                    rotationZ = place * 7f; scaleX = 1f - depth * 0.12f; scaleY = scaleX
                    alpha = 1f - depth * 0.25f
                    shadowElevation = 22.dp.toPx(); shape = RoundedCornerShape(12.dp); clip = true
                }) { app.sykino.client.ui.MadeUpPoster(listOf(3, 24, 52, 8, 37)[i], Modifier.fillMaxSize()) }
            }
        }
    }

    @Test
    fun paintFirstSetup(): Unit = runBlocking {
        val dir = System.getenv("JB_RENDER_DIR")?.let(::File) ?: return@runBlocking
        val url = System.getenv("JB_SHOT_SERVER") ?: return@runBlocking
        dir.mkdirs()
        fun api() = Jellyfin(Session(ScreensTest.MemoryPrefs()), "Test").apply { session.setServer(url, "Living room") }

        // signed out, no films on the wall yet: made-up posters behind the owner and Kids
        paint(dir, "shot_login", 6) { LoginScreen(api(), onSignedIn = {}, onChangeServer = {}) }

        val admin = api()
        admin.login(System.getenv("JB_SHOT_USER"), System.getenv("JB_SHOT_PW"))?.let { error(it) }
        // a scan running, as right after setup
        admin.post("/Library/Refresh", app.sykino.json.JSONObject())
        paint(dir, "shot_films_going_in", 8) {
            Box(Modifier.fillMaxSize().railBackground()) { FilmsGoingIn(admin, false, {}, {}) }
        }
        paint(dir, "shot_admin", 4) { AdminScreen(admin, onBack = {}, startTab = 0) }
        paint(dir, "shot_admin_films", 4) { AdminScreen(admin, onBack = {}, startTab = 4) }
    }
}
