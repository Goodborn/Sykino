// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import app.sykino.client.data.Features
import app.sykino.client.data.Jellyfin
import app.sykino.client.data.Session
import app.sykino.client.data.loadFeatures
import app.sykino.client.data.markOldFeatureSwitches
import app.sykino.client.data.parseSrt
import app.sykino.client.data.segments
import app.sykino.client.data.setFeature
import app.sykino.client.data.storyMatches
import app.sykino.client.data.subtitleLines
import app.sykino.client.data.meaningful
import kotlinx.coroutines.runBlocking
import okhttp3.Request
import org.json.JSONObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Skip markers, chapter pictures, find a line, story search, feature switches and room visibility, on the test server. */
class ExtrasTest {
    private val server = System.getenv("JB_TEST_SERVER")
    private val adminName = System.getenv("JB_TEST_ADMIN") ?: ""
    private val adminPass = System.getenv("JB_TEST_ADMIN_PASS") ?: ""
    private val user = System.getenv("JB_TEST_USER") ?: ""
    private val userPass = System.getenv("JB_TEST_USER_PASS") ?: ""

    private fun api(): Jellyfin = Jellyfin(Session(MemoryPrefs()).apply { setServer(server!!, "test") }, "test")

    /** These need jb-v2-test (tools/test-server.sh: Test Film (2020), Up, Kids, Mia): on another server they're skipped, not failed. */
    @org.junit.Before
    fun needsItsServer() {
        if (server == null) return
        val here = runCatching { kotlinx.coroutines.runBlocking {
            val a = api(); a.login(adminName, adminPass)
            a.library("Movie", 0, term = "Test Film", limit = 5).first.any { it.name == "Test Film (2020)" }
        } }.getOrDefault(false)
        org.junit.Assume.assumeTrue("needs jb-v2-test's Test Film", here)
    }

    private suspend fun Jellyfin.film(name: String) = library("Movie", 0, term = name, limit = 5).first.first { it.name == name }

    @Test
    fun readsSubtitleFiles() {
        val lines = parseSrt("1\n00:00:01,500 --> 00:00:03,000\n<i>Hello</i> there\n\n2\n00:01:02,000 --> 00:01:04,000\n{\\an8}Run, Forrest,\nrun!\n")
        assertEquals(listOf(1500L, 62000L), lines.map { it.startMs })
        assertEquals("Hello there", lines[0].text)
        assertEquals("Run, Forrest, run!", lines[1].text)
    }

    @Test
    fun chapterPicturesLoadWithSignIn() = runBlocking {
        if (server == null) return@runBlocking
        val api = api()
        assertEquals(null, api.login(user, userPass))
        val chapters = api.item(api.film("Test Film (2020)").id)!!.chapters.meaningful()
        assertEquals(listOf("Opening", "The Journey", "Showdown", "End Credits"), chapters.map { it.name })
        // the pictures come once the server has taken them (Server admin → Features → Chapter pictures)
        chapters.withIndex().firstOrNull { it.value.imageTag != null }?.let { (i, c) ->
            val url = assertNotNull(api.chapterImage(api.film("Test Film (2020)").id, i, c, 320))
            api.http.newCall(Request.Builder().url(url).header("Authorization", api.authHeader()).build()).execute().use {
                assertEquals(200, it.code)
                assertTrue(it.header("Content-Type").orEmpty().startsWith("image/"))
            }
        }
        api.logout()
    }

    @Test
    fun findsLinesAndStories() = runBlocking {
        if (server == null) return@runBlocking
        val api = api()
        assertEquals(null, api.login(user, userPass))
        val test = api.film("Test Film (2020)")
        val lines = api.subtitleLines(test.id, null, "eng")
        assertTrue(lines.isNotEmpty(), "Test Film's subtitles read")
        assertEquals(lines.map { it.startMs }, lines.map { it.startMs }.sorted())
        // no markers on this server: no Skip button, and no error
        assertEquals(emptyList(), api.segments(test.id))
        // story and cast: a word from Up's story, and one of its actors
        val up = api.film("Up")
        val word = up.overview!!.split(" ").first { it.length > 6 }.trim(',', '.')
        assertTrue(api.storyMatches(word, "Movie,Series").any { it.id == up.id }, "found by \"$word\"")
        assertTrue(api.storyMatches("Asner", "Movie,Series").any { it.id == up.id }, "found by an actor")
        api.logout()
    }

    @Test
    fun adminSwitchesReachEveryone() = runBlocking {
        if (server == null) return@runBlocking
        val admin = api()
        assertEquals(null, admin.login(adminName, adminPass))
        val person = app.sykino.client.data.Admin(admin).people().first { it.name == user }
        admin.setFeature(person.id, Features.REQUESTS, false)
        val them = api()
        assertEquals(null, them.login(user, userPass))
        val f = Features()
        them.loadFeatures(f)
        assertFalse(f.requests, "switched off for them")
        assertTrue(f.storySearch, "the other switch untouched")
        admin.setFeature(person.id, Features.REQUESTS, true)
        them.loadFeatures(f)
        assertTrue(f.requests)
        them.logout(); admin.logout()
    }

    @Test
    fun aPersonCantSwitchAFeatureBackOn() = runBlocking {
        if (server == null) return@runBlocking
        val admin = api()
        assertEquals(null, admin.login(adminName, adminPass))
        val person = app.sykino.client.data.Admin(admin).people().first { it.name == user }
        admin.setFeature(person.id, Features.REQUESTS, false)
        try {
            val them = api()
            assertEquals(null, them.login(user, userPass))
            // every way they could try: the switch itself (their policy: the server refuses them)…
            assertTrue(runCatching { them.setFeature(person.id, Features.REQUESTS, true) }.isFailure, "the server refuses them")
            // …and the old place, their own display preferences, which they can still write
            val path = "/DisplayPreferences/sykino?userId=${person.id}&client=sykino"
            val prefs = them.getObj(path)
            prefs.put("CustomPrefs", (prefs.optJSONObject("CustomPrefs") ?: JSONObject()).put(Features.REQUESTS, "true"))
            them.post(path, prefs.put("Id", "sykino").put("Client", "sykino"))
            val f = Features()
            them.loadFeatures(f)
            assertFalse(f.requests, "still off")
            assertTrue(f.storySearch, "the others untouched")
            them.logout()
        } finally {
            admin.setFeature(person.id, Features.REQUESTS, true)
            admin.logout()
        }
    }

    @Test
    fun switchesFromBeforeTheMarkersGetThem() = runBlocking {
        if (server == null) return@runBlocking
        val admin = api()
        assertEquals(null, admin.login(adminName, adminPass))
        val person = app.sykino.client.data.Admin(admin).people().first { it.name == user }
        // switched off the old way: only in their display preferences
        val path = "/DisplayPreferences/sykino?userId=${person.id}&client=sykino"
        val prefs = admin.getObj(path)
        prefs.put("CustomPrefs", (prefs.optJSONObject("CustomPrefs") ?: JSONObject()).put(Features.REQUESTS, "false"))
        admin.post(path, prefs.put("Id", "sykino").put("Client", "sykino"))
        try {
            assertTrue(admin.markOldFeatureSwitches())
            val tags = admin.getObj("/Users/${person.id}").getJSONObject("Policy").getJSONArray("BlockedTags")
            assertTrue((0 until tags.length()).any { tags.getString(it) == "sykino-off:requests" }, "marked in their policy")
            // the marker hides nothing: they still see every film
            val them = api()
            assertEquals(null, them.login(user, userPass))
            assertTrue(them.library("Movie,Series", 0).second > 0)
            them.logout()
        } finally {
            admin.setFeature(person.id, Features.REQUESTS, true)
            admin.logout()
        }
    }

    @Test
    fun adminChangesAPassword() = runBlocking {
        if (server == null) return@runBlocking
        val admin = api()
        assertEquals(null, admin.login(adminName, adminPass))
        val a = app.sykino.client.data.Admin(admin)
        // a throwaway profile, removed at the end
        assertEquals(null, admin.addProfile("Pwtest", "", false))
        val p = a.people().first { it.name == "Pwtest" }
        try {
            a.setPassword(p.id, "4321")
            val them = api()
            assertEquals(null, them.login("Pwtest", "4321"), "signs in with the new password")
            them.logout()
            a.setPassword(p.id, "")
            val again = api()
            assertEquals(null, again.login("Pwtest", ""), "no password after clearing it")
            again.logout()
        } finally {
            a.deleteProfile(p.id)
            admin.logout()
        }
    }

    @Test
    fun kidsDontSeeOlderFilms() = runBlocking {
        if (server == null) return@runBlocking
        val kids = api()
        assertEquals(null, kids.login("Kids", System.getenv("JB_TEST_KIDS_PASS") ?: ""))
        // the room card's check: an R-rated film isn't in the Kids library, a PG one is
        assertFalse(kids.library("Movie,Series", 0, term = "The Pope's Exorcist", limit = 3).first.any { it.name == "The Pope's Exorcist" })
        assertTrue(kids.library("Movie,Series", 0, term = "Up", limit = 5).first.any { it.name == "Up" })
        kids.logout()
    }

    @Test
    fun serverSetupIsCheckedAndFixed() = runBlocking {
        if (server == null) return@runBlocking
        val admin = api()
        assertEquals(null, admin.login(adminName, adminPass))
        val a = app.sykino.client.data.Admin(admin)
        val before = a.setup()
        assertFalse(before.introMarkers, "no Intro Skipper on the test server")
        a.setChapterPictures(false)
        assertFalse(a.setup().chapterPictures, "off after Turn off")
        a.setChapterPictures(true)
        assertTrue(a.setup().chapterPictures, "on for every library after Turn on")
        admin.logout()
    }

    @Test
    fun smootherPlaybackAsksTheServerToConvert() = runBlocking {
        if (server == null) return@runBlocking
        val api = api()
        assertEquals(null, api.login(user, userPass))
        val up = api.film("Up")
        assertFalse(api.playbackInfo(up, canDecode = { _, _, _, _ -> true }).converted, "plays the original normally")
        val smooth = api.playbackInfo(up, canDecode = { _, _, _, _ -> false }, allowConvert = true, reencode = true)
        assertTrue(smooth.converted, "converted when asked")
        // a real re-encode to H.264, not the same picture copied into a new stream
        assertTrue(smooth.url.contains("VideoCodec=h264", true) && smooth.url.contains("allowVideoStreamCopy=false", true), smooth.url)
        assertTrue(smooth.url.contains("h264-profile=high", true), "full quality H.264: ${smooth.url}")
        api.logout()
    }

    @Test
    fun soundTheDeviceCantPlayIsConvertedAlone() = runBlocking {
        if (server == null) return@runBlocking
        val api = api()
        assertEquals(null, api.login(user, userPass))
        val up = api.film("Up")
        val info = api.playbackInfo(up, canPlayAudio = { false })
        assertTrue(info.converted, "the sound needs converting")
        val picture = info.source?.video?.lowercase() ?: ""
        // the picture's own format is allowed, so the server copies it and converts only the sound
        assertTrue(info.url.contains("VideoCodec=$picture", true) && !info.url.contains("allowVideoStreamCopy=false", true), info.url)
        assertTrue(info.soundOnly && info.why.orEmpty().contains("sound"), info.why)
        api.logout()
    }

    @Test
    fun dolbyVisionSurvivesASoundConversion() = runBlocking {
        if (server == null) return@runBlocking
        val api = api()
        assertEquals(null, api.login(user, userPass))
        // a short Dolby Vision 8.1 clip with TrueHD sound
        val dv = runCatching { api.film("DV Test (2024)") }.getOrNull() ?: return@runBlocking api.logout()
        val noTrueHd: (String) -> Boolean = { it != "truehd" }
        val shows = api.playbackInfo(dv, canPlayAudio = noTrueHd, pictureRanges = listOf("SDR", "HDR10", "DOVIWithHDR10"))
        assertTrue(shows.converted && shows.url.contains("SegmentContainer=mp4", true), shows.url)
        assertTrue(shows.url.contains("DOVIWithHDR10", true), "kept for a device that shows it: ${shows.url}")
        val plain = api.playbackInfo(dv, canPlayAudio = noTrueHd, pictureRanges = listOf("SDR", "HDR10"))
        assertFalse(plain.url.contains("DOVI", true), "HDR10 only for a device without it: ${plain.url}")
        api.logout()
    }

    @Test
    fun filmsListTheirTracksAndPicksReachTheServer() = runBlocking {
        if (server == null) return@runBlocking
        val api = api()
        assertEquals(null, api.login(user, userPass))
        val up = api.item(api.film("Up").id)!!
        val source = up.sources.first()
        assertTrue(source.audio.isNotEmpty(), "sound tracks listed")
        assertTrue(source.subtitles.any { it.isExternal }, "the separate subtitle file listed")
        val a = source.audio.first()
        val info = api.playbackInfo(up, sourceId = source.id, canDecode = { _, _, _, _ -> false }, audioIndex = a.index, subtitleIndex = -1)
        assertTrue(info.url.contains("AudioStreamIndex=${a.index}", true), info.url)
        api.logout()
    }
}
