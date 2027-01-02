// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.sykino.client.data.AutomationKeys
import app.sykino.client.data.Board
import app.sykino.client.data.Findable
import app.sykino.client.data.FilmRequest
import app.sykino.client.data.Service
import app.sykino.client.data.ServiceLink
import app.sykino.client.data.Wanted
import app.sykino.client.data.quiet
import app.sykino.client.ui.AskTile
import app.sykino.client.ui.AskedFor
import app.sykino.client.ui.SykinoTheme
import app.sykino.json.JSONObject
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import java.io.File
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes

/** A film said yes to with no good copy anywhere says "Requested", not "On its way", why when a mouse rests on it, and it's really looked for again. */
class RequestedTest {
    private val now = Clock.System.now()
    private fun info(status: Int, minutesAgo: Int, downloads: String? = "[]") =
        JSONObject("""{"status":$status,"updatedAt":"${now - minutesAgo.minutes}"${if (downloads == null) "" else ",\"downloadStatus\":$downloads"}}""")

    @Test fun onlyWhenNothingDownloadsAWhileAfterTheYes() {
        assertTrue(quiet(info(3, 60), now))
        assertFalse(quiet(info(3, 5), now), "just said yes to: it may still be found")
        assertFalse(quiet(info(3, 60, """[{"size":10,"sizeLeft":5}]"""), now), "downloading")
        assertFalse(quiet(info(3, 60, null), now), "a Seerr that doesn't say")
        assertFalse(quiet(info(2, 60), now), "still waits for a yes")
        assertFalse(quiet(info(5, 60), now), "here")
        assertFalse(quiet(null, now))
    }

    @Test fun tilesFollowWhatIsLearned() {
        val f = Findable(515151, false, "Film", null, "", null, null, Wanted.Coming, null, quiet = true)
        fun req(quiet: Boolean) = FilmRequest(1, 2, 515151, false, "Mia", null, Wanted.Coming, emptyList(), quiet = quiet)
        AskedFor.note(f)
        // a copy turned up: on its way after all, also on a list loaded before
        AskedFor.sync(listOf(req(false)))
        assertFalse(AskedFor.latest(f).quiet)
        AskedFor.sync(listOf(req(true)))
        assertTrue(AskedFor.latest(f.copy(quiet = false)).quiet)
    }

    /** A stand-in Radarr: [commands] are what it was told to do; [broken] makes it fail. */
    private class FakeRadarr(films: String, sources: Boolean = true) {
        val commands = CopyOnWriteArrayList<String>()
        @Volatile var broken = false
        private val s = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            executor = java.util.concurrent.Executors.newCachedThreadPool { Thread(it).apply { isDaemon = true } }
            createContext("/") { x ->
                val body = x.requestBody.readBytes().decodeToString()
                val path = x.requestURI.path
                val out = when {
                    path.endsWith("/command") -> { commands += body; """{"id":1}""" }
                    path.endsWith("/queue") -> """{"page":1,"totalRecords":1,"records":[{"id":9,"movieId":3}]}"""
                    path.endsWith("/movie") -> films
                    path.endsWith("/indexer") -> if (sources) """[{"id":1,"enableAutomaticSearch":true}]""" else "[]"
                    else -> "[]"
                }.toByteArray()
                x.responseHeaders.add("Content-Type", "application/json")
                x.sendResponseHeaders(if (broken) 500 else 200, out.size.toLong()); x.responseBody.use { it.write(out) }
            }
            start()
        }
        val board = Board(AutomationKeys(listOf(ServiceLink(Service.Radarr, "http://127.0.0.1:${s.address.port}", "k"))))
        fun stop() = s.stop(0)
    }
    private fun film(id: Int, lastSearch: kotlin.time.Instant?, added: kotlin.time.Instant, file: Boolean = false) =
        """{"id":$id,"tmdbId":${id * 100},"title":"F$id","monitored":true,"isAvailable":true,"hasFile":$file,"added":"$added"${lastSearch?.let { ",\"lastSearchTime\":\"$it\"" } ?: ""}}"""

    @Test fun radarrSaysWhichHaveNoCopy() = runBlocking {
        val r = FakeRadarr("[" + listOf(
            film(1, now - 60.minutes, now - 2.days), film(2, now - 60.minutes, now - 2.days, file = true), film(3, now - 60.minutes, now - 2.days),
            film(4, now, now - 1.minutes)).joinToString(",") + "]")
        try { assertEquals(mapOf(100 to true, 200 to false, 300 to false), r.board.copyStates(), "the one being looked for right now isn't said of yet") }
        finally { r.stop() }
    }

    /** Nothing can be on its way of a film still in cinemas, or of any without a source: said at once, not after a while. */
    @Test fun notOutYetAndNoSourceCountAtOnce() = runBlocking {
        val cinema = film(5, now, now - 1.minutes).replace("\"isAvailable\":true", "\"isAvailable\":false")
        val films = "[" + listOf(film(1, now - 60.minutes, now - 2.days), film(4, now, now - 1.minutes), cinema).joinToString(",") + "]"
        val r = FakeRadarr(films)
        try {
            val c = r.board.copyReport()!!
            assertEquals(mapOf(100 to true, 500 to true), c.waits)
            assertEquals(setOf(100), c.looked, "only what was looked for in vain gets Look again and Choose a copy")
        } finally { r.stop() }
        val bare = FakeRadarr(films, sources = false)
        try { bare.board.copyReport()!!.let { assertTrue(it.nowhere); assertEquals(mapOf(100 to true, 400 to true, 500 to true), it.waits) } }
        finally { bare.stop() }
    }

    @Test fun whatHadNoCopyIsLookedForAgainEveryDay() = runBlocking {
        val r = FakeRadarr("[" + listOf(film(1, now - 2.days, now - 10.days), film(2, now - 60.minutes, now - 10.days), film(3, now - 2.days, now - 10.days)).joinToString(",") + "]")
        val prefs = MemoryPrefs()
        try {
            // Radarr not up yet: nothing looked for, and not put off until tomorrow either
            r.broken = true
            r.board.keepLooking(prefs, "s", true)
            assertEquals(0, r.commands.size)
            r.broken = false
            r.board.keepLooking(prefs, "s", true)
            assertEquals(1, r.commands.size)
            val asked = JSONObject(r.commands[0])
            assertEquals("MoviesSearch", asked.optString("name"))
            assertEquals("[1]", asked.optJSONArray("movieIds").toString(), "not the one looked for an hour ago, nor the one downloading")
            // once a day is enough
            r.board.keepLooking(prefs, "s", true)
            assertEquals(1, r.commands.size)
        } finally { r.stop() }
    }

    @OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
    @Test fun theTileSaysRequestedAndWhy() {
        fun tile(id: Int, quiet: Boolean) = Findable(id, false, "Film $id", "2024", "", null, null, Wanted.Coming, null, quiet = quiet)
        val scene = ImageComposeScene(560, 420, Density(1f)) {
            CompositionLocalProvider(app.sykino.client.LocalPlatform provides ScreensTest.FakePlatform(false)) {
                SykinoTheme {
                    Box(Modifier.fillMaxSize().background(Color(0xFF0A0A0C)).padding(20.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) { AskTile(tile(1, true), 150.dp) {}; AskTile(tile(2, false), 150.dp) {} }
                    }
                }
            }
        }
        fun under(n: androidx.compose.ui.semantics.SemanticsNode): List<String> =
            n.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } + n.children.flatMap(::under)
        fun texts() = scene.semanticsOwners.flatMap { under(it.unmergedRootSemanticsNode) }
        var t = 0L
        fun run(n: Int) = repeat(n) { scene.render(t); t += 50_000_000L; Thread.sleep(20) }
        try {
            run(5)
            assertEquals(1, texts().count { it == "Requested" }); assertEquals(1, texts().count { it == "On its way" })
            assertFalse(texts().any { it.startsWith("Approved, but") })
            // the mouse rests on the chip, at the foot of the first poster
            scene.sendPointerEvent(PointerEventType.Enter, Offset(60f, 230f)); scene.sendPointerEvent(PointerEventType.Move, Offset(61f, 231f))
            run(40)
            System.getenv("JB_RENDER_DIR")?.let { d -> scene.render(t).encodeToData()?.bytes?.let { File(d, "requested.png").writeBytes(it) } }
            assertTrue(texts().any { it.startsWith("Approved, but no good copy is available yet.") }, "hovered: ${texts()}")
        } finally { scene.close() }
    }
}
