// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import app.sykino.client.data.Findable
import app.sykino.client.data.Item
import app.sykino.client.data.Jellyfin
import app.sykino.client.data.Person
import app.sykino.client.data.Settings
import app.sykino.client.data.Star
import app.sykino.client.data.Wanted
import app.sykino.client.data.Work
import app.sykino.client.ui.LocalIsTv
import app.sykino.client.ui.LocalSettings
import app.sykino.client.ui.PersonPage
import app.sykino.client.ui.SykinoTheme
import java.io.File
import kotlin.test.Test

/** Paints an actor's page from made-up data on PC, TV, a tablet and a phone: JB_RENDER_DIR (art from the sykino-shots server's files). */
class PersonRenderTest {
    @Test fun paintPerson() {
        val root = System.getenv("JB_RENDER_DIR") ?: return
        val dir = File(root, "person").apply { mkdirs() }
        val meta = File(System.getProperty("user.home") + "/Android/sykino-shots-server/config/data/metadata")
        val art = File(meta, "library").walk().filter { it.name == "backdrop.jpg" }.map { it.parentFile }.sortedBy { it.name }.toList()
        val photo = File(meta, "People/D/Derek de Lint/folder.jpg").takeIf { it.exists() }?.path
            ?: File(meta, "People").walk().firstOrNull { it.name == "folder.jpg" }?.path
        val titles = listOf("Glass Harbour", "The Long Light", "Northbound", "Paper Kings", "Saltwater", "A Quiet Year", "Ember", "The Cartographer",
            "Low Tide", "Night Train", "Orchard", "Silver Line", "Wildfire", "The Last Reel")
        fun find(i: Int, year: Int, date: String, wanted: Wanted = Wanted.None, tv: Boolean = false) = Findable(1000 + i, tv, titles[i % titles.size], year.toString(), "",
            File(art[i % art.size], "poster.jpg").path, File(art[i % art.size], "backdrop.jpg").path, wanted, null, date, rating = 6.2 + (i % 5) * 0.5)
        fun item(i: Int, year: Int, played: Boolean) = Item(id = "i$i", name = titles[i % titles.size], type = "Movie", seriesId = null, seriesName = null,
            overview = null, year = year, officialRating = null, runTimeTicks = 0, positionTicks = 0, played = played, indexNumber = null,
            parentIndexNumber = null, childCount = null, imageTags = emptyMap(), backdropTags = emptyList(), parentBackdropItemId = null,
            parentBackdropTags = emptyList(), parentThumbItemId = null, parentThumbTag = null, parentLogoItemId = null, parentLogoTag = null,
            communityRating = 6.8 + (i % 4) * 0.4, premiereDate = "$year-05-0${1 + i % 8}T00:00:00.0000000Z", tmdbId = 1000 + i)
        val today = java.time.LocalDate.of(2026, 11, 21)
        val films = (0 until 8).map { item(it, 2024 - it * 2, it % 3 == 0) }
        val works = (0 until 8).map { Work(find(it, 2024 - it * 2, "${2024 - it * 2}-05-01", Wanted.Here), "Role $it", emptyList(), 0, true) } +
            (8 until 22).map { Work(find(it, 2025 - (it - 8), "${2025 - (it - 8)}-09-12", if (it == 9) Wanted.Asked else Wanted.None, tv = it % 5 == 0), "Part $it", emptyList(), 6, true) } +
            Work(find(23, 2027, "2027-03-12"), "Lead", emptyList(), 0, true)
        val star = Star(1, "Derek de Lint", "Derek de Lint is a Dutch actor known for his work in film and television across Europe. " +
            "He began on the stage in Amsterdam before moving to the screen, where he has played everything from period drama to science fiction, " +
            "and has worked with many of the continent's best known directors over a career of more than four decades.",
            "1950-07-15", null, "The Hague, South Holland, Netherlands", "Acting", null, works)
        val facts = Jellyfin.PersonFacts(null, null, null, null, 1, false)
        val api = Jellyfin(app.sykino.client.data.Session(MemoryPrefs()).apply { setServer("http://127.0.0.1:9", "Test") }, "Test")
        data class Dev(val name: String, val w: Int, val h: Int, val d: Float, val tv: Boolean = false)
        for (dev in listOf(Dev("pc", 1600, 1000, 1.25f), Dev("tv", 1920, 1080, 2f, true), Dev("tablet", 1600, 1000, 2f), Dev("phone", 1080, 2340, 2.75f))) {
            val scene = ImageComposeScene(dev.w, dev.h, Density(dev.d)) {
                CompositionLocalProvider(LocalPlatform provides ScreensTest.FakePlatform(dev.tv)) {
                    SykinoTheme {
                        CompositionLocalProvider(LocalSettings provides Settings(ScreensTestPrefs()), LocalIsTv provides dev.tv) {
                            PersonPage(api, Person("p1", "Derek de Lint", null, "Actor", null), photo, facts, films, star,
                                following = dev.name == "phone", favourite = false, said = null, onFollow = {}, onFavourite = {},
                                onOpen = {}, onWanted = {}, onBack = {}, today = today)
                        }
                    }
                }
            }
            var t = 0L
            repeat(25) { scene.render(t); t += 100_000_000L; Thread.sleep(100) }
            scene.render(t).encodeToData()?.bytes?.let { File(dir, "${dev.name}.png").writeBytes(it) }
            runCatching { scene.close() }
        }
    }
}
