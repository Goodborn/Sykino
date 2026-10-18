// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import app.sykino.client.data.Jellyfin
import app.sykino.client.data.Session
import app.sykino.client.data.Settings
import app.sykino.client.ui.AdminScreen
import app.sykino.client.ui.SykinoTheme
import app.sykino.client.ui.SettingsScreen
import app.sykino.client.ui.UpdateState
import com.sun.net.httpserver.HttpServer
import java.awt.Color
import java.awt.GradientPaint
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetSocketAddress
import java.time.Instant
import javax.imageio.ImageIO
import kotlin.test.Test

/**
 * Paints User settings and every Server admin tab at PC, TV and phone sizes, against a small
 * pretend Jellyfin with people watching films; only when JB_RENDER_DIR is set.
 */
class PanelsRenderTest {
    private fun ago(min: Long) = Instant.now().minusSeconds(min * 60).toString()

    private fun picture(seed: Int, w: Int = 1280, h: Int = 720): ByteArray {
        val palettes = listOf(
            Color(0x1B2A4A) to Color(0xC77B4A), Color(0x0E3B2E) to Color(0x9AC7A0), Color(0x3A1740) to Color(0xE08AA0),
            Color(0x10202E) to Color(0x5FA8D3), Color(0x2B1B0E) to Color(0xE2B77A), Color(0x1A1030) to Color(0x8F84DE),
        )
        val (a, b) = palettes[seed % palettes.size]
        val img = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB)
        val g = img.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g.paint = GradientPaint(0f, 0f, a, w.toFloat(), h.toFloat(), b); g.fillRect(0, 0, w, h)
        // a horizon and a sun, so it reads as a scene
        g.color = Color(255, 255, 255, 40); g.fillOval(w * 6 / 10, h / 6, h / 3, h / 3)
        g.color = Color(0, 0, 0, 110); g.fillPolygon(intArrayOf(0, w / 3, w * 2 / 3, w, w, 0), intArrayOf(h * 3 / 4, h * 55 / 100, h * 7 / 10, h * 6 / 10, h, h), 6)
        g.dispose()
        return ByteArrayOutputStream().also { ImageIO.write(img, "png", it) }.toByteArray()
    }

    private val people = listOf("jbadmin" to true, "Mia" to false, "Alex" to false, "Sam" to false, "Noor" to false, "Kids" to false, "Grandma" to false)

    private fun film(id: String, name: String, minutes: Int, w: Int, h: Int, range: String, series: String? = null) = """
        {"Id":"$id","Name":"$name",${series?.let { "\"SeriesName\":\"$it\",\"Type\":\"Episode\"," } ?: "\"Type\":\"Movie\","}
         "RunTimeTicks":${minutes * 60L * 10_000_000L},"BackdropImageTags":["b$id"],
         "MediaStreams":[{"Type":"Video","Width":$w,"Height":$h,"VideoRangeType":"$range"}]}"""

    private fun sessions(me: String) = """[
        {"Id":"s1","UserName":"Mia","UserId":"u1","DeviceName":"Living room TV","DeviceId":"d1","Client":"Sykino","LastActivityDate":"${ago(0)}",
         "NowPlayingItem":${film("f1", "Dune: Part Two", 166, 3840, 2160, "DOVI")},
         "PlayState":{"PositionTicks":${62L * 60 * 10_000_000},"IsPaused":false,"PlayMethod":"DirectPlay"}},
        {"Id":"s2","UserName":"Alex","UserId":"u2","DeviceName":"Pixel 9","DeviceId":"d2","Client":"Sykino","LastActivityDate":"${ago(1)}",
         "NowPlayingItem":${film("f2", "The Grand Budapest Hotel", 99, 1920, 1080, "SDR")},
         "PlayState":{"PositionTicks":${81L * 60 * 10_000_000},"IsPaused":true,"PlayMethod":"DirectPlay"}},
        {"Id":"s3","UserName":"Sam","UserId":"u3","DeviceName":"Office laptop","DeviceId":"d3","Client":"Jellyfin Web","LastActivityDate":"${ago(2)}",
         "NowPlayingItem":${film("f3", "The Long Night", 52, 3840, 2160, "HDR10", series = "Northern Lights")},
         "PlayState":{"PositionTicks":${12L * 60 * 10_000_000},"IsPaused":false,"PlayMethod":"Transcode"},
         "TranscodingInfo":{"Width":1920,"Height":1080,"TranscodeReasons":["ContainerBitrateExceedsLimit"]}},
        {"Id":"s4","UserName":"Noor","UserId":"u4","DeviceName":"iPad","DeviceId":"d4","Client":"Swiftfin","LastActivityDate":"${ago(4)}"},
        {"Id":"s0","UserName":"jbadmin","UserId":"u0","DeviceName":"This PC","DeviceId":"$me","Client":"Sykino","LastActivityDate":"${ago(0)}"}
    ]"""

    private fun users() = people.mapIndexed { i, (n, admin) ->
        """{"Id":"u$i","Name":"$n","LastActivityDate":"${ago(listOf(0L, 0, 1, 2, 4, 3000, 20000)[i])}",
            "Policy":{"IsAdministrator":$admin,"IsDisabled":${n == "Grandma"},"EnableContentDownloading":${i % 2 == 0}}}"""
    }.joinToString(",", "[", "]")

    private fun devices() = listOf(
        Triple("Living room TV", "Mia", 0), Triple("Pixel 9", "Alex", 1), Triple("Office laptop", "Sam", 2), Triple("iPad", "Noor", 4),
        Triple("Bedroom Fire TV", "Kids", 3000), Triple("Old Galaxy S9", "Grandma", 40000),
        Triple("Pixel 9", "Alex", 9000), Triple("Pixel 9", "Alex", 70000), Triple("Spare laptop", "Sam", 90000),
    ).mapIndexed { i, (n, u, m) ->
        """{"Id":"d${i + 1}","Name":"$n","AppName":"${if (i == 2) "Jellyfin Web" else "Sykino"}","AppVersion":"2.0","LastUserName":"$u","DateLastActivity":"${ago(m.toLong())}"}"""
    }.joinToString(",", "{\"Items\":[", "]}")

    private fun server(me: String): HttpServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/") { ex ->
            val path = ex.requestURI.path
            val (type, body) = when {
                path.contains("/Images/") -> "image/png" to picture(path.hashCode() and 0xff)
                path.startsWith("/Sessions") -> "application/json" to sessions(me).toByteArray()
                path == "/Users" -> "application/json" to users().toByteArray()
                path.startsWith("/Devices") -> "application/json" to devices().toByteArray()
                path.startsWith("/Plugins") -> "application/json" to """[{"Name":"Intro Skipper"}]""".toByteArray()
                path.startsWith("/Library/VirtualFolders") -> "application/json" to
                    ("""[{"Name":"Movies","CollectionType":"movies","Locations":["/home/jordan/Videos/Movies","/mnt/films"],"LibraryOptions":{"EnableChapterImageExtraction":false}},""" +
                    """{"Name":"Cartoons","CollectionType":"tvshows","Locations":["/home/jordan/Videos/Cartoons"],"LibraryOptions":{}}]""").toByteArray()
                path.startsWith("/ScheduledTasks") -> "application/json" to """[{"Key":"RefreshLibrary","State":"Running","CurrentProgressPercentage":42.5}]""".toByteArray()
                path.startsWith("/Items") -> "application/json" to """{"Items":[{"Id":"f1","Name":"Dune: Part Two","Type":"Movie","BackdropImageTags":["x"]}]}""".toByteArray()
                else -> "application/json" to "{}".toByteArray()
            }
            ex.responseHeaders.add("Content-Type", type)
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        start()
    }

    @OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
    private fun paint(dir: File, name: String, w: Int, h: Int, density: Float, tv: Boolean, content: @Composable () -> Unit) {
        val scene = ImageComposeScene(w, h, Density(density)) {
            CompositionLocalProvider(LocalPlatform provides ScreensTest.FakePlatform(tv)) { SykinoTheme(content) }
        }
        // real time passes too, so the pretend server answers and the pictures load
        var t = 0L
        repeat(12) { scene.render(t); t += 250_000_000L; Thread.sleep(150) }
        scene.render(t).encodeToData()?.bytes?.let { File(dir, "$name.png").writeBytes(it) }
        scene.close()
    }

    private fun api(url: String): Jellyfin {
        val prefs = ScreensTest.MemoryPrefs().apply {
            putString("serverUrl", url); putString("serverName", "Lindi's server"); putString("token", "t")
            putString("userId", "u0"); putString("userName", "jbadmin"); putString("deviceId", "me")
        }
        return Jellyfin(Session(prefs), "Test")
    }

    @Test
    fun paintPanels() {
        val dir = System.getenv("JB_RENDER_DIR")?.let(::File) ?: return
        dir.mkdirs()
        val http = server("me")
        try {
            val url = "http://127.0.0.1:${http.address.port}"
            val sizes = listOf(Triple("pc", 1600 to 900, 1f), Triple("pcbig", 1920 to 1080, 1f), Triple("tv", 1920 to 1080, 2f), Triple("phone", 1080 to 2340, 2.75f))
            for ((label, wh, d) in sizes) {
                val tv = label == "tv"
                for (tab in 0..4) paint(dir, "admin${tab}_$label", wh.first, wh.second, d, tv) { AdminScreen(api(url), startTab = tab, onBack = {}) }
                for (topic in 0..1) paint(dir, "settings${topic}_$label", wh.first, wh.second, d, tv) {
                    SettingsScreen(api(url), Settings(ScreensTest.MemoryPrefs()), {}, startTopic = topic)
                }
                paint(dir, "about_$label", wh.first, wh.second, d, tv) { app.sykino.client.ui.AboutScreen(api(url), UpdateState(), {}, {}) }
            }
        } finally { http.stop(0) }
    }
}
