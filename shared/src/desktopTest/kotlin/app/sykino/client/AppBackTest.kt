// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import app.sykino.client.data.Jellyfin
import app.sykino.client.data.Session
import app.sykino.client.data.Settings
import app.sykino.client.ui.SykinoTheme
import org.jetbrains.skia.Image
import java.io.File
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * The whole app, as someone uses it: Movies, scroll down, open a film, Back. The list must be where
 * it was, not at the top. Needs a test server (JB_TEST_SERVER, JB_TEST_USER / JB_TEST_USER_PASS).
 */
@OptIn(ExperimentalComposeUiApi::class)
class AppBackTest {
    @Test
    fun backFromAFilmKeepsTheScroll() {
        val server = System.getenv("JB_TEST_SERVER") ?: return
        val dir = System.getenv("JB_RENDER_DIR")?.let(::File)?.also { it.mkdirs() }
        val platform = ScreensTest.FakePlatform(false)
        val api = Jellyfin(Session(ScreensTestPrefs()), "test")
        val run = TestRun(server, System.getenv("JB_TEST_USER") ?: "", System.getenv("JB_TEST_USER_PASS") ?: "", play = false, open = "films")
        val w = 900; val h = 620
        val scene = ImageComposeScene(w, h, Density(1f)) {
            CompositionLocalProvider(LocalPlatform provides platform) {
                SykinoTheme { SykinoApp(api, Settings(ScreensTestPrefs()), run) }
            }
        }
        var t = 0L
        fun settle(seconds: Int) = repeat(seconds * 10) { scene.render(t); t += 100_000_000L; Thread.sleep(100) }
        fun shot(name: String): Image = scene.render(t).also { img -> dir?.let { File(it, "appback_$name.png").writeBytes(img.encodeToData()!!.bytes) } }
        /** How different two frames are, 0..255 on average, over the list area below the top bar. */
        fun diff(a: Image, b: Image): Double {
            val pa = org.jetbrains.skia.Bitmap.makeFromImage(a); val pb = org.jetbrains.skia.Bitmap.makeFromImage(b)
            var sum = 0L; var n = 0
            for (y in 200 until h step 4) for (x in 0 until w step 4) {
                val ca = pa.getColor(x, y); val cb = pb.getColor(x, y)
                sum += abs((ca shr 16 and 255) - (cb shr 16 and 255)) + abs((ca shr 8 and 255) - (cb shr 8 and 255)) + abs((ca and 255) - (cb and 255))
                n += 3
            }
            return sum.toDouble() / n
        }

        settle(12)   // splash, sign-in, Movies, posters
        val top = shot("1_top")
        repeat(12) { scene.sendPointerEvent(PointerEventType.Scroll, Offset(w / 2f, h / 2f), scrollDelta = Offset(0f, 3f)); scene.render(t); t += 16_000_000L }
        settle(3)
        val scrolled = shot("2_scrolled")
        assertTrue(diff(top, scrolled) > 8, "the list scrolled down (${diff(top, scrolled)})")

        // a poster in the middle opens its film
        scene.sendPointerEvent(PointerEventType.Move, Offset(w * 0.38f, h * 0.6f))
        scene.sendPointerEvent(PointerEventType.Press, Offset(w * 0.38f, h * 0.6f)); scene.render(t); t += 50_000_000L
        scene.sendPointerEvent(PointerEventType.Release, Offset(w * 0.38f, h * 0.6f))
        settle(4)
        val film = shot("3_film")
        assertTrue(diff(scrolled, film) > 8, "a film's page opened (${diff(scrolled, film)})")

        platform.pressBack()
        scene.sendPointerEvent(PointerEventType.Move, Offset(w * 0.38f, h * 0.6f))
        settle(4)
        val back = shot("4_back")
        val toScrolled = diff(scrolled, back); val toTop = diff(top, back)
        println("jb-test back: vs scrolled $toScrolled, vs top $toTop")
        assertTrue(toScrolled < toTop / 2, "back where it was scrolled (vs scrolled $toScrolled, vs top $toTop)")
        runCatching { scene.close() }
    }
}
