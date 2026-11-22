// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.padding
import app.sykino.client.data.Admin
import app.sykino.client.data.Service
import app.sykino.client.ui.DeskInfo
import app.sykino.client.ui.Mood
import app.sykino.client.ui.OfficeData
import app.sykino.client.ui.OfficeView
import app.sykino.client.ui.SykinoTheme
import java.io.File
import kotlin.test.Test

/** Paints Server admin's Office with made-up apps (JB_RENDER_DIR): the whole room, and one picked app followed close up. */
class OfficeRenderTest {
    private fun data() = OfficeData(
        desks = listOf(
            DeskInfo("jellyfin", null, "Jellyfin", Mood.Working, "Mia · Sintel", listOf("Sintel" to 0.42f), busy = 1),
            DeskInfo("Seerr", Service.Seerr, "Seerr", Mood.Working, "2 waiting for a yes", listOf("Dune" to null, "Arrival" to null), listOf("Mia: Dune"), 2),
            DeskInfo("Prowlarr", Service.Prowlarr, "Prowlarr", Mood.Working, "Searching", busy = 1),
            DeskInfo("Radarr", Service.Radarr, "Radarr", Mood.Working, "Getting Big Buck Bunny", listOf("Big Buck Bunny" to 0.63f), listOf("Getting Big Buck Bunny, 63%"), 1),
            DeskInfo("Sonarr", Service.Sonarr, "Sonarr", Mood.Idle, "All quiet"),
            DeskInfo("QBittorrent", Service.QBittorrent, "qBittorrent", Mood.Working, "2 downloading · 12.4 MB/s", listOf("Big Buck Bunny" to 0.63f, "Tears of Steel" to 0.2f), busy = 2),
            DeskInfo("Bazarr", Service.Bazarr, "Bazarr", Mood.Down, "Not answering"),
            DeskInfo("FlareSolverr", Service.FlareSolverr, "FlareSolverr", Mood.Working, "On the door", busy = 1),
            DeskInfo("Vpn", Service.Vpn, "VPN", Mood.Working, "Keeping downloads private", busy = 1),
        ),
        moving = 2, speed = 12_400_000, pending = 2,
        watching = listOf(
            Admin.Watching("s1", "Mia", "u1", "Living room TV", "d1", "Sykino", "Sintel", "f1", 0.42f, false, false, 0),
            Admin.Watching("s2", "Alex", "u2", "Phone", "d2", "Sykino", "Tears of Steel", "f2", 0.1f, false, true, 0, remote = "100.101.2.3"),
            Admin.Watching("s3", "Sam", "u3", "Laptop", "d3", "Sykino", null, null, 0f, false, false, 0),
            Admin.Watching("s4", "Grandma", "u4", "Tablet", "d4", "Sykino", null, null, 0f, false, false, 0),
        ),
        sources = 6, me = "u9", meName = "Jordan",
    )

    private fun paint(dir: File, name: String, w: Int, h: Int, density: Float, selected: String?, seconds: Int, wheel: Float = 0f) {
        val d = data()
        val scene = ImageComposeScene(w, h, Density(density)) {
            androidx.compose.runtime.CompositionLocalProvider(LocalPlatform provides ScreensTest.FakePlatform(false)) {
                SykinoTheme { OfficeView(d, selected, 1, {}, Modifier.fillMaxSize()) }
            }
        }
        var t = 0L
        repeat(seconds * 20) { i ->
            // the mouse wheel over the left desks, a notch at a time
            if (wheel != 0f && i in 20..25) scene.sendPointerEvent(androidx.compose.ui.input.pointer.PointerEventType.Scroll,
                androidx.compose.ui.geometry.Offset(w * 0.3f, h * 0.3f), scrollDelta = androidx.compose.ui.geometry.Offset(0f, wheel))
            scene.render(t); t += 50_000_000L
        }
        scene.render(t).encodeToData()?.bytes?.let { File(dir, "$name.png").writeBytes(it) }
        runCatching { scene.close() }
    }

    @Test fun paintGrid() {
        val root = System.getenv("JB_RENDER_DIR") ?: return
        val dir = File(root, "office").apply { mkdirs() }
        val d = data()
        val desks = d.desks.map { x -> x.service?.let { s ->
            DeskInfo(x.key, s, x.label, x.mood, x.status, x.rows, x.say, x.busy, if (s == Service.Radarr) "The drive is nearly full" else null,
                app.sykino.client.data.ServiceLink(s, "http://192.168.1.18:${s.port}"))
        } ?: x }
        for ((name, w) in listOf("grid-pc" to 1300, "grid-phone" to 420)) {
            val scene = ImageComposeScene(w, 1500, Density(1f)) {
                androidx.compose.runtime.CompositionLocalProvider(LocalPlatform provides ScreensTest.FakePlatform(false)) {
                    SykinoTheme { androidx.compose.foundation.layout.Box(Modifier.fillMaxSize().padding(16.dp)) {
                        app.sykino.client.ui.StaffGrid(desks, "Radarr", null, null, "192.168.1.18:8096") { _, _ -> }
                    } }
                }
            }
            scene.render(0L); scene.render(500_000_000L)
            scene.render(1_000_000_000L).encodeToData()?.bytes?.let { File(dir, "$name.png").writeBytes(it) }
            runCatching { scene.close() }
        }
    }

    /** Everyone at work (and a few other states), each followed close up, as frames for a moving contact sheet (JB_OFFICE_ANIM=1). */
    @Test fun paintAnimations() {
        val root = System.getenv("JB_RENDER_DIR") ?: return
        if (System.getenv("JB_OFFICE_ANIM") == null) return
        val dir = File(root, "office-anim").apply { mkdirs() }
        fun desk(s: Service?, mood: Mood, status: String, rows: List<Pair<String, Float?>> = emptyList(), warn: String? = null) =
            DeskInfo(s?.name ?: "jellyfin", s, s?.label ?: "Jellyfin", mood, status, rows, listOf(status), if (mood == Mood.Working) 2 else 0, warn)
        val working = listOf(
            desk(null, Mood.Working, "Mia · Sintel", listOf("Sintel" to 0.42f, "Tears of Steel" to 0.1f)),
            desk(Service.Seerr, Mood.Working, "3 waiting for a yes", listOf("Dune" to null, "Arrival" to null, "Heat" to null)),
            desk(Service.Prowlarr, Mood.Working, "Searching 6 sources"),
            desk(Service.Radarr, Mood.Working, "Getting Big Buck Bunny", listOf("Big Buck Bunny" to 0.63f)),
            desk(Service.Sonarr, Mood.Working, "Getting 2 episodes", listOf("Severance S2E3" to 0.3f, "Andor S1E4" to 0.8f)),
            desk(Service.Bazarr, Mood.Working, "Adding subtitles"),
            desk(Service.QBittorrent, Mood.Working, "2 downloading · 12.4 MB/s", listOf("Big Buck Bunny" to 0.63f, "Andor S1E4" to 0.8f)),
            desk(Service.Sabnzbd, Mood.Working, "1 downloading · 40 MB/s", listOf("Severance S2E3" to 0.3f)),
            desk(Service.JDownloader, Mood.Working, "1 downloading", listOf("Cosmos Laundromat" to 0.5f)),
            desk(Service.FlareSolverr, Mood.Working, "On the door"),
            desk(Service.Vpn, Mood.Working, "Keeping downloads private"),
        )
        val other = listOf(
            desk(null, Mood.Idle, "Nobody's watching"),
            desk(Service.Radarr, Mood.Warning, "The drive is nearly full", warn = "The drive is nearly full"),
            desk(Service.Sonarr, Mood.Updating, "Updating"),
            desk(Service.Prowlarr, Mood.Idle, "All quiet"),
            desk(Service.Bazarr, Mood.Down, "Not answering"),
        )
        val people = listOf(
            Admin.Watching("s1", "Mia", "u1", "Living room TV", "d1", "Sykino", "Sintel", "f1", 0.42f, false, false, 0),
            Admin.Watching("s2", "Alex", "u2", "Phone", "d2", "Sykino", "Tears of Steel", "f2", 0.1f, true, true, 0),
            Admin.Watching("s3", "Sam", "u3", "Laptop", "d3", "Sykino", null, null, 0f, false, false, 0),
            Admin.Watching("s4", "Grandma", "u4", "Tablet", "d4", "Sykino", null, null, 0f, false, false, 0),
        )
        fun scene(desks: List<DeskInfo>) = OfficeData(desks, 3, 52_000_000, 3, people, 6, "u9", "Jordan")
        val shots = working.map { Triple(it.label + " · working", it.key, scene(working)) } +
            listOf(Triple("On the sofa · watching", "s1", scene(working)), Triple("Online corner", "on:u3", scene(working))) +
            listOf(Triple("Radarr · warning", "Radarr", scene(other)), Triple("Sonarr · updating", "Sonarr", scene(other)),
                Triple("Bazarr · not answering", "Bazarr", scene(other)), Triple("Prowlarr · on a break", "Prowlarr", scene(other)))
        shots.forEachIndexed { n, (label, key, d) ->
            val tile = File(dir, "%02d".format(n)).apply { mkdirs() }
            File(tile, "label.txt").writeText(label)
            val scene = ImageComposeScene(640, 440, Density(1.25f)) {
                androidx.compose.runtime.CompositionLocalProvider(LocalPlatform provides ScreensTest.FakePlatform(false)) {
                    SykinoTheme { OfficeView(d, key, 1, {}, Modifier.fillMaxSize()) }
                }
            }
            var t = 0L
            repeat(140) { i ->
                if (i in 100..103) scene.sendPointerEvent(androidx.compose.ui.input.pointer.PointerEventType.Scroll,
                    androidx.compose.ui.geometry.Offset(320f, 220f), scrollDelta = androidx.compose.ui.geometry.Offset(0f, -1f))
                scene.render(t); t += 50_000_000L
            }
            repeat(30) { f ->
                scene.render(t).encodeToData()?.bytes?.let { File(tile, "f%02d.png".format(f)).writeBytes(it) }
                t += 100_000_000L
            }
            runCatching { scene.close() }
        }
    }

    @Test fun paintOffice() {
        val root = System.getenv("JB_RENDER_DIR") ?: return
        val dir = File(root, "office").apply { mkdirs() }
        paint(dir, "pc", 1400, 860, 1.25f, null, 8)
        paint(dir, "pc-follow", 1400, 860, 1.25f, "Seerr", 8)
        paint(dir, "pc-online", 1400, 860, 1.25f, "Sonarr", 1)
        paint(dir, "pc-wheel", 1400, 860, 1.25f, null, 4, wheel = -1f)
        paint(dir, "pc-wheel-pick", 1400, 860, 1.25f, "Seerr", 6, wheel = -1f)
        paint(dir, "phone", 1000, 850, 2.6f, null, 8)
    }
}
