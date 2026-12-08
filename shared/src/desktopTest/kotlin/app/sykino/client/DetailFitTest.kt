// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import app.sykino.client.data.Jellyfin
import app.sykino.client.data.Session
import app.sykino.client.data.Settings
import app.sykino.client.ui.DetailScreen
import app.sykino.client.ui.LocalApi
import app.sykino.client.ui.LocalIsTv
import app.sykino.client.ui.LocalSettings
import app.sykino.client.ui.SykinoTheme
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import java.io.File
import kotlin.test.Test

/**
 * A film's page, its cast too, fits on one screen on every kind of device (Included in may be a scroll away): TVs, phones,
 * tablets and PC windows. Makes a collection of two films for the test and removes it after. Only with
 * JB_TEST_SERVER, JB_TEST_ADMIN and JB_TEST_ADMIN_PASS (an admin on a server with Big Buck Bunny and Sintel,
 * like sykino-shots); JB_RENDER_DIR keeps a picture of each.
 */
@OptIn(ExperimentalTestApi::class)
class DetailFitTest {
    /** A screen: its size in dp, how many pixels a dp is, and whether it's a TV. */
    private class Screen(val name: String, val w: Int, val h: Int, val density: Float, val tv: Boolean)

    private val screens = listOf(
        Screen("tv", 960, 540, 2f, true),
        Screen("phone", 412, 915, 2.625f, false),
        Screen("small-phone", 360, 740, 2f, false),
        Screen("phone-landscape", 915, 412, 2.625f, false),
        Screen("tablet", 800, 1280, 2f, false),
        Screen("tablet-landscape", 1280, 800, 2f, false),
        Screen("pc-1080p", 1920, 1080, 1f, false),
        Screen("pc-768", 1366, 768, 1f, false),
        Screen("pc-window", 1100, 650, 1f, false),
    )

    @Test
    fun filmPageFitsOnOneScreen() {
        val server = System.getenv("JB_TEST_SERVER") ?: return
        val api = Jellyfin(Session(ScreensTestPrefs()).apply { setServer(server, "test") }, "test")
        val (film, collection) = runBlocking {
            api.login(System.getenv("JB_TEST_ADMIN"), System.getenv("JB_TEST_ADMIN_PASS"))
            val films = api.itemsOf("/Items?userId=${api.session.userId}&Recursive=true&IncludeItemTypes=Movie&Fields=${Jellyfin.FIELDS}")
            val pair = listOf("Big Buck Bunny", "Sintel").map { n -> films.first { it.name == n } }
            val made = api.post("/Collections?Name=Blender%20test%20set&Ids=${pair.joinToString(",") { it.id }}", app.sykino.json.JSONObject())
            pair[0] to app.sykino.json.JSONObject(made).getString("Id")
        }
        val misfits = mutableListOf<String>()
        try {
            for (s in screens) runDesktopComposeUiTest((s.w * s.density).toInt(), (s.h * s.density).toInt()) {
                val settings = Settings(ScreensTestPrefs())
                setContent {
                    CompositionLocalProvider(LocalPlatform provides ScreensTest.FakePlatform(s.tv), LocalIsTv provides s.tv,
                        androidx.compose.ui.platform.LocalDensity provides Density(s.density)) {
                        SykinoTheme {
                            CompositionLocalProvider(LocalApi provides api, LocalSettings provides settings) {
                                DetailScreen(api, film, { _, _, _ -> }, {}, {}, {}, onFranchise = {})
                            }
                        }
                    }
                }
                waitUntil("the page", 20_000) { onAllNodes(hasText("Cast & Crew")).fetchSemanticsNodes().isNotEmpty() }
                // the row comes in a moment later; when it's off the screen it isn't drawn at all
                runCatching { waitUntil("Included in", 15_000) { onAllNodes(hasText("Blender test set", substring = true)).fetchSemanticsNodes().isNotEmpty() } }
                mainClock.advanceTimeBy(1500); Thread.sleep(1500); mainClock.advanceTimeBy(500)
                val rootH = onRoot().fetchSemanticsNode().boundsInRoot.bottom
                // the series' tile and the cast's last line (a part under a name): placed, and above the screen's foot
                fun bottomOf(text: String) = onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes()
                    .map { it.boundsInRoot }.firstOrNull { it.height > 0f }?.bottom
                val tile = bottomOf("Blender test set"); val crew = bottomOf("Producer")
                println("${s.name}: tile ends ${tile?.let { it / s.density }}, cast ends ${crew?.let { it / s.density }}, screen ${rootH / s.density} dp")
                // Included in may sit just below the first screen (it's a scroll away since the cast row came in)
                if (crew == null || crew > rootH + 1) misfits += s.name
                System.getenv("JB_RENDER_DIR")?.let { dir ->
                    val img = Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap())
                    File(dir, "fit-${s.name}.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes)
                }
            }
        } finally {
            runBlocking { api.delete("/Items/$collection") }
        }
        check(misfits.isEmpty()) { "The cast isn't on the first screen on: $misfits" }
    }
}
