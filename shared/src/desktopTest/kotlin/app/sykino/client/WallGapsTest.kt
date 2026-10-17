// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import app.sykino.client.data.Jellyfin
import app.sykino.client.data.Session
import app.sykino.client.ui.SykinoTheme
import app.sykino.client.ui.LoginScreen
import com.sun.net.httpserver.HttpServer
import java.io.ByteArrayOutputStream
import java.net.InetSocketAddress
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The poster wall behind "Who's watching?": no dark holes (also when posters don't load or there are
 * only a few films), it appears whole instead of row by row, and with enough films none is on screen
 * twice. No server needed.
 */
@OptIn(ExperimentalTestApi::class)
class WallGapsTest {
    /** A pretend server: /Items/ok… is a plain orange poster, /Items/gone… isn't there. */
    private fun <T> withServer(block: (url: String) -> T): T {
        val png = ByteArrayOutputStream().also { out ->
            val img = java.awt.image.BufferedImage(200, 300, java.awt.image.BufferedImage.TYPE_INT_RGB)
            img.createGraphics().apply { color = java.awt.Color(255, 140, 0); fillRect(0, 0, 200, 300); dispose() }
            javax.imageio.ImageIO.write(img, "png", out)
        }.toByteArray()
        val http = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { ex ->
                val path = ex.requestURI.path
                val (code, type, body) = when {
                    path.startsWith("/Items/ok") -> Triple(200, "image/png", png)
                    path.startsWith("/Items/gone") -> Triple(404, "text/plain", "gone".toByteArray())
                    else -> Triple(200, "application/json", "[]".toByteArray())
                }
                ex.responseHeaders.add("Content-Type", type)
                ex.sendResponseHeaders(code, body.size.toLong())
                ex.responseBody.use { it.write(body) }
            }
            start()
        }
        return try { block("http://127.0.0.1:${http.address.port}") } finally { http.stop(0) }
    }

    private fun api(url: String, posters: List<String>) = Jellyfin(Session(ScreensTest.MemoryPrefs()).apply {
        setServer(url, "test"); saveWallPosters(posters)
    }, "test")

    @Test
    fun noHolesWhenPostersFail() = noHoles { url -> (0 until 80).map { "$url/Items/${if (it % 2 == 0) "ok" else "gone"}$it/Images/Primary?maxWidth=200" } }

    /** Only a handful of films: they come back around, but no made-up posters in between. */
    @Test
    fun fewFilmsNoMadeUpPosters() = noHoles { url -> (0 until 8).map { "$url/Items/ok$it/Images/Primary?maxWidth=200" } }

    /** Every patch of a phone screen (but the middle, where the profiles sit) shows one of the orange posters. */
    private fun noHoles(posters: (url: String) -> List<String>): Unit = withServer { url ->
        val api = api(url, posters(url))
        // a phone: 1080 × 2340 at 2.75
        val w = 1080; val h = 2340
        val scene = ImageComposeScene(w, h, Density(2.75f)) {
            CompositionLocalProvider(LocalPlatform provides ScreensTest.FakePlatform(false)) { SykinoTheme { LoginScreen(api, {}, {}) } }
        }
        // real time passes too, so the pretend server answers and the wall fades in
        var t = 0L
        repeat(40) { scene.render(t); t += 100_000_000L; Thread.sleep(100) }
        // at the start of the wall's slow slide, half way and near its end: every patch of the
        // screen (but the middle, where the profiles sit) shows some poster
        for (at in listOf(0L, 60_000L, 110_000L)) {
            val shot = scene.render(t + at * 1_000_000L)
            System.getenv("JB_RENDER_DIR")?.let { d -> java.io.File(d).mkdirs(); java.io.File(d, "wall_gaps_$at.png").writeBytes(shot.encodeToData()!!.bytes) }
            val bmp = org.jetbrains.skia.Bitmap.makeFromImage(shot)
            val bare = mutableListOf<String>()
            val cell = 180
            for (cy in 0 until h / cell) for (cx in 0 until w / cell) {
                val midY = cy * cell + cell / 2; val midX = cx * cell + cell / 2
                if (midY in (h * 0.25).toInt()..(h * 0.7).toInt() && midX in (w * 0.15).toInt()..(w * 0.85).toInt()) continue
                if (midY > h * 0.9) continue   // the foot is shaded nearly black on purpose
                var poster = 0; var all = 0
                for (y in cy * cell until (cy + 1) * cell step 6) for (x in cx * cell until (cx + 1) * cell step 6) {
                    val c = bmp.getColor(x, y)
                    if ((c shr 16 and 255) > (c and 255) + 12) poster++
                    all++
                }
                if (poster < all / 5) bare += "($cx,$cy)"
            }
            println("jb-test wall of ${api.session.wallPosters.size} at ${at / 1000}s, bare: $bare")
            assertTrue(bare.isEmpty(), "no holes in the wall at ${at / 1000}s: $bare")
        }
        runCatching { scene.close() }
    }

    /** Shows the wall at [w] × [h] dp with [films] films; checks it appears whole and never shows a film twice. */
    private fun onceEach(w: Int, h: Int, films: Int): Unit = withServer { url ->
        runDesktopComposeUiTest(w, h) {
            val api = api(url, (0 until films).map { "$url/Items/ok$it/Images/Primary?maxWidth=200" })
            // the wall drifts forever, so the clock is moved by hand
            mainClock.autoAdvance = false
            setContent {
                CompositionLocalProvider(LocalPlatform provides ScreensTest.FakePlatform(false)) { SykinoTheme { LoginScreen(api, {}, {}) } }
            }
            val poster = SemanticsMatcher("a wall poster") { it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("wall:") == true }
            // real time passes too, so the pretend server answers
            var waited = 0
            while (onAllNodes(poster).fetchSemanticsNodes().isEmpty() && waited < 100) { mainClock.advanceTimeBy(100); Thread.sleep(50); waited++ }
            val first = onAllNodes(poster).fetchSemanticsNodes().size
            assertTrue(first > 0, "the wall shows posters")
            repeat(15) { mainClock.advanceTimeBy(100); Thread.sleep(50) }
            assertEquals(first, onAllNodes(poster).fetchSemanticsNodes().size, "the wall appears whole: no posters filled in afterwards")
            // the screen at the start of the slow slide, then along it
            val screen = onRoot().fetchSemanticsNode().boundsInRoot
            for (at in 0 until 2) {
                val onScreen = onAllNodes(poster).fetchSemanticsNodes().filter { n -> n.boundsInRoot.overlaps(screen) }
                val twice = onScreen.groupBy { it.config[SemanticsProperties.TestTag] }.filter { it.value.size > 1 }.keys
                println("jb-test wall ${w}x$h, $films films, at ${at * 5}s: ${onScreen.size} on screen, twice: $twice")
                assertTrue(twice.isEmpty(), "${w}x$h with $films films, at ${at * 5}s: shown twice: $twice")
                mainClock.advanceTimeBy(5_000)
            }
        }
    }

    @Test
    fun phoneShowsEachFilmOnce() = onceEach(393, 851, 100)

    @Test
    fun tvShowsEachFilmOnce() = onceEach(960, 540, 100)
}
