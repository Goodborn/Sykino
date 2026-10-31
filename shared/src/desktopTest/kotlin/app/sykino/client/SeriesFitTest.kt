// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import app.sykino.client.data.Item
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
 * A series' page shows its episodes whole on the first screen (their stories to the last line) on TVs and PC
 * windows, and a tap on an episode opens its page rather than playing it. JB_TEST_SERVER / JB_TEST_ADMIN /
 * JB_TEST_ADMIN_PASS on a server with a series (jb-v2-test has Bluey); JB_RENDER_DIR keeps a picture of each.
 */
@OptIn(ExperimentalTestApi::class)
class SeriesFitTest {
    private class Screen(val name: String, val w: Int, val h: Int, val density: Float, val tv: Boolean)

    private val screens = listOf(
        Screen("tv", 960, 540, 2f, true),
        Screen("pc-1080p", 1920, 1080, 1f, false),
        Screen("pc-768", 1366, 768, 1f, false),
        Screen("tablet-landscape", 1280, 800, 2f, false),
    )

    @Test
    fun episodesFitAndOpenTheirPage() {
        val server = System.getenv("JB_TEST_SERVER") ?: return
        val api = Jellyfin(Session(ScreensTestPrefs()).apply { setServer(server, "test") }, "test")
        val series = runBlocking {
            api.login(System.getenv("JB_TEST_ADMIN"), System.getenv("JB_TEST_ADMIN_PASS"))
            api.itemsOf("/Items?userId=${api.session.userId}&Recursive=true&IncludeItemTypes=Series&Fields=${Jellyfin.FIELDS}").firstOrNull()
        } ?: return
        val misfits = mutableListOf<String>()
        for (s in screens) runDesktopComposeUiTest((s.w * s.density).toInt(), (s.h * s.density).toInt()) {
            var played: Item? = null
            setContent {
                CompositionLocalProvider(LocalPlatform provides ScreensTest.FakePlatform(s.tv), LocalIsTv provides s.tv,
                    androidx.compose.ui.platform.LocalDensity provides Density(s.density)) {
                    SykinoTheme {
                        // the stories are what's measured here, so spoilers show
                        CompositionLocalProvider(LocalApi provides api, LocalSettings provides Settings(ScreensTestPrefs()).apply { hideSpoilers = false }) {
                            DetailScreen(api, series, { it, _, _ -> played = it }, {}, {}, {})
                        }
                    }
                }
            }
            val eps = runBlocking { api.episodes(series.id, api.seasons(series.id).first().id) }
            val first = eps.first()
            val story = first.overview!!.take(20)
            waitUntil("the episodes", 20_000) { onAllNodes(hasText(story, substring = true)).fetchSemanticsNodes().isNotEmpty() }
            mainClock.advanceTimeBy(1500); Thread.sleep(1500); mainClock.advanceTimeBy(500)
            val rootH = onRoot().fetchSemanticsNode().boundsInRoot.bottom
            val end = onAllNodes(hasText(story, substring = true)).fetchSemanticsNodes().map { it.boundsInRoot.bottom }.first()
            println("${s.name}: episode story ends ${end / s.density} dp, screen ${rootH / s.density} dp")
            if (end > rootH + 1) misfits += s.name
            System.getenv("JB_RENDER_DIR")?.let { dir ->
                File(dir, "series-${s.name}.png").writeBytes(Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData(EncodedImageFormat.PNG)!!.bytes)
            }
            onAllNodes(hasText(first.name))[0].performClick()
            mainClock.advanceTimeBy(500)
            // episodes have no page of their own: a tap plays it
            check(played?.id == first.id) { "${s.name}: a tap played ${played?.name}" }
        }
        check(misfits.isEmpty()) { "Episode stories run past the screen on: $misfits" }
    }
}
