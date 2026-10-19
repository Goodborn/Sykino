// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.runComposeUiTest
import app.sykino.client.data.Franchise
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
 * A film in a collection shows "Included in" beside its cast (a TV); the remote goes down to the cast and right
 * to it, and OK opens the collection. Makes a collection of two films for the test and removes it after. Only with JB_TEST_SERVER,
 * JB_TEST_ADMIN and JB_TEST_ADMIN_PASS (an admin on a server with Big Buck Bunny and Sintel, like sykino-shots);
 * JB_RENDER_DIR keeps a picture of the page with the row.
 */
@OptIn(ExperimentalTestApi::class)
class IncludedInTest {
    @Test
    fun filmPageShowsItsCollections() {
        val server = System.getenv("JB_TEST_SERVER") ?: return
        val api = Jellyfin(Session(ScreensTestPrefs()).apply { setServer(server, "test") }, "test")
        val (film, collection) = runBlocking {
            api.login(System.getenv("JB_TEST_ADMIN"), System.getenv("JB_TEST_ADMIN_PASS"))
            val films = api.itemsOf("/Items?userId=${api.session.userId}&Recursive=true&IncludeItemTypes=Movie&Fields=${Jellyfin.FIELDS}")
            val pair = listOf("Big Buck Bunny", "Sintel").map { n -> films.first { it.name == n } }
            val made = api.post("/Collections?Name=Blender%20test%20set&Ids=${pair.joinToString(",") { it.id }}", org.json.JSONObject())
            pair[0] to org.json.JSONObject(made).getString("Id")
        }
        // the row sits below the first screen, so it's only drawn once the remote goes down to it: check the data here
        val sets = runBlocking { api.franchisesWith(film) }
        println("included in: ${sets.map { it.name }}")
        check(sets.any { it.collectionId == collection }) { "the new collection isn't among ${sets.map { it.name }}" }
        try {
            runComposeUiTest {
                var opened: Franchise? = null
                val settings = Settings(ScreensTestPrefs())
                setContent {
                    CompositionLocalProvider(LocalPlatform provides ScreensTest.FakePlatform(true), LocalIsTv provides true) {
                        SykinoTheme {
                            CompositionLocalProvider(LocalApi provides api, LocalSettings provides settings) {
                                DetailScreen(api, film, { _, _, _ -> }, {}, {}, {}, onFranchise = { opened = it })
                            }
                        }
                    }
                }
                fun focused(): SemanticsNode? = onAllNodes(isFocused()).fetchSemanticsNodes().firstOrNull()
                fun words(): String = focused()?.let { n ->
                    (n.config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text }
                        ?: n.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString()).orEmpty()
                } ?: "nothing"
                fun press(k: Key) { onRoot().performKeyInput { pressKey(k) }; mainClock.advanceTimeBy(600); Thread.sleep(120) }
                waitUntil("the page and its Sound row", 20_000) { onAllNodes(hasText("Sound")).fetchSemanticsNodes().isNotEmpty() }
                waitUntil("the remote on Play", 5_000) { words().contains("Play") }
                // down past the sound card to the cast, then right along it to the collection's tile beside it
                var steps = 0
                while (!words().contains("Blender test set") && !words().contains("Director") && steps++ < 8) { press(Key.DirectionDown); println("Down -> ${words()}") }
                while (!words().contains("Blender test set") && steps++ < 16) { press(Key.DirectionRight); println("Right -> ${words()}") }
                check(words().contains("Blender test set")) { "Down never reached the collection, ended on '${words()}'" }
                System.getenv("JB_RENDER_DIR")?.let { dir ->
                    val img = Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap())
                    File(dir, "included-in.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes)
                }
                // and left again to the cast's last person, then back
                press(Key.DirectionLeft); println("Left -> ${words()}")
                check(words().contains("Producer")) { "Left from the collection went to '${words()}'" }
                press(Key.DirectionRight)
                check(words().contains("Blender test set")) { "Right went to '${words()}'" }
                press(Key.DirectionCenter)
                check(opened?.collectionId == collection) { "OK opened ${opened?.name}" }
            }
        } finally {
            runBlocking { api.delete("/Items/$collection") }
        }
    }
}
