// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Density
import app.sykino.client.data.Item
import app.sykino.client.data.Jellyfin
import app.sykino.client.data.Session
import app.sykino.client.data.Settings
import app.sykino.client.ui.AdminScreen
import app.sykino.client.ui.DetailScreen
import app.sykino.client.ui.HomeScreen
import app.sykino.client.ui.HomeState
import app.sykino.client.ui.LocalApi
import app.sykino.client.ui.LocalIsTv
import app.sykino.client.ui.LocalSettings
import app.sykino.client.ui.LoginScreen
import app.sykino.client.ui.ProfileScreen
import app.sykino.client.ui.SettingsScreen
import app.sykino.client.ui.SykinoTheme
import app.sykino.client.ui.UpdateState
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.test.Test

/**
 * The README's feature pictures, from a test server holding the Blender open films (CC BY):
 * JB_SHOT_SERVER, JB_SHOT_USER, JB_SHOT_PW, into
 * JB_RENDER_DIR/features. Nothing runs without them.
 */
class FeatureShotsTest {
    private fun paint(dir: File, name: String, tv: Boolean, w: Int = 1920, h: Int = 1080, density: Float = 2f, seconds: Int = 5,
                      api: Jellyfin? = null, settings: Settings? = null, content: @Composable () -> Unit) {
        // a TV's pictures for the website can be drawn roomier than a real TV's (JB_SHOT_TV_DENSITY, e.g. 1.5)
        val d = if (tv) System.getenv("JB_SHOT_TV_DENSITY")?.toFloatOrNull() ?: density else density
        val scene = ImageComposeScene(w, h, Density(d)) {
            CompositionLocalProvider(LocalPlatform provides ScreensTest.FakePlatform(tv), LocalIsTv provides tv) {
                SykinoTheme {
                    if (api != null) CompositionLocalProvider(LocalApi provides api, LocalSettings provides (settings ?: Settings(ScreensTestPrefs())), content = content)
                    else content()
                }
            }
        }
        // real time passes too, so the server answers and the pictures load
        var t = 0L
        repeat(seconds * 10) { scene.render(t); t += 100_000_000L; Thread.sleep(100) }
        scene.render(t).encodeToData()?.bytes?.let { File(dir, "$name.png").writeBytes(it) }
        runCatching { scene.close() }
    }

    @Test
    fun paintFeatures(): Unit = runBlocking {
        val root = System.getenv("JB_RENDER_DIR") ?: return@runBlocking
        val url = System.getenv("JB_SHOT_SERVER") ?: return@runBlocking
        val dir = File(root, "features").apply { mkdirs() }
        fun fresh() = Jellyfin(Session(ScreensTestPrefs()).apply { setServer(url, "Living room") }, "Test")
        val api = fresh().apply { login(System.getenv("JB_SHOT_USER"), System.getenv("JB_SHOT_PW")) }
        val settings = Settings(ScreensTestPrefs())
        val films = api.itemsOf("/Items?userId=${api.session.userId}&Recursive=true&IncludeItemTypes=Movie&Fields=${Jellyfin.FIELDS}")
        val bunny = films.first { it.name == "Big Buck Bunny" }.let { api.item(it.id) ?: it }

        paint(dir, "whos-watching", true) { LoginScreen(fresh(), onSignedIn = {}, onChangeServer = {}) }
        paint(dir, "home", true, api = api, settings = settings, seconds = 6) { HomeScreen(api, HomeState(), UpdateState(), {}, {}, {}, {}, {}, {}, {}) }
        paint(dir, "home-phone", false, 1080, 2340, 2.75f, api = api, settings = settings, seconds = 6) {
            HomeScreen(api, HomeState(), UpdateState(), {}, {}, {}, {}, {}, {}, {})
        }
        // a film's page on a PC window the size of a small laptop's (JB_SHOT_FILM_PC)
        if (System.getenv("JB_SHOT_FILM_PC") != null) {
            paint(dir, "film-pc", false, 1280, 800, 1f, api = api, settings = settings, seconds = 6) { DetailScreen(api, bunny, { _, _, _ -> }, {}, {}, {}, onWatchTogether = { _, _ -> }) }
            paint(dir, "film-phone", false, 1080, 2340, 2.75f, api = api, settings = settings, seconds = 6) { DetailScreen(api, bunny, { _, _, _ -> }, {}, {}, {}, onWatchTogether = { _, _ -> }) }
            return@runBlocking
        }
        // Home scrolled down a little: the banner's foot, Continue watching and Top new releases (JB_TEST_TOP) together
        if (System.getenv("JB_SHOT_ROWS") != null) {
            paint(dir, "home-rows", true, api = api, settings = settings, seconds = 9) { ScrolledHome(api, 436f, films.firstOrNull { it.name == "Wing It!" }) }
            paint(dir, "home-phone-rows", false, 1080, 2340, 2.75f, api = api, settings = settings, seconds = 7) { ScrolledHome(api, 190f, films.firstOrNull { it.name == "Spring" }) }
            return@runBlocking
        }
        // the film with the most buttons: one with subtitles (and a choice of sound) when the server has one
        val full = films.mapNotNull { runCatching { api.item(it.id) }.getOrNull() }
            .maxByOrNull { f -> f.sources.firstOrNull()?.let { s -> (if (s.subtitles.isNotEmpty()) 2 else 0) + (if (s.audio.size > 1) 1 else 0) } ?: -1 } ?: bunny
        paint(dir, "film", true, api = api, settings = settings, seconds = 6) { DetailScreen(api, full, { _, _, _ -> }, {}, {}, {}, onWatchTogether = { _, _ -> }) }
        paint(dir, "profile", true, api = api, settings = settings, seconds = 6) { ProfileScreen(api, {}, {}, {}) }
        paint(dir, "settings", true, api = api, settings = settings) { SettingsScreen(api, settings, {}) }
        paint(dir, "admin", true, api = api, settings = settings) { AdminScreen(api, onBack = {}, startTab = 0) }

        // the player over a still of the film itself
        val still = app.sykino.sys.JvmHttp.client.newCall(okhttp3.Request.Builder().url("$url/Items/${bunny.id}/Images/Backdrop?maxWidth=1920&quality=92").build())
            .execute().use { it.body!!.bytes() }.let { org.jetbrains.skia.Image.makeFromEncoded(it).toComposeImageBitmap() }
        paint(dir, "player", true) { Player(bunny, still) }
        // on a PC: a TV's remote lands on the first tab and opens it, the Picture tab is the one to show here
        paint(dir, "player-clarity", false, 1920, 1080, 2f) {
            Player(bunny, still)
            PlayerSettingsPanel(settings, volumeBoost = false, surround = true, onDismiss = {}, anchor = MenuAnchors[SETTINGS_MENU],
                filmPace = true, startTab = 1)
        }
    }

    @Composable
    private fun ScrolledHome(api: Jellyfin, px: Float, banner: Item? = null) {
        // the banner on one film (a random one changing mid-picture left two films blended)
        val state = remember { HomeState().apply { featured = banner } }
        HomeScreen(api, state, UpdateState(), {}, {}, {}, {}, {}, {}, {})
        androidx.compose.runtime.LaunchedEffect(Unit) {
            kotlinx.coroutines.delay(5500)
            state.listState.animateScrollBy(px, androidx.compose.animation.core.tween(600))
        }
    }

    @Composable
    private fun Player(film: Item, still: ImageBitmap) = Box(Modifier.fillMaxSize()) {
        Image(still, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        Controls(film, isPlaying = true, position = 4 * 60_000L + 12_000, duration = 9 * 60_000L + 56_000, skipMs = 10_000,
            playFocus = remember { FocusRequester() }, onBack = {}, onPlayPause = {}, onSeekBy = {}, onSeekTo = {}, onMenu = {},
            hasSubs = true, hasAudioChoice = true, sleepLabel = null, viewLabel = "Fit", chapters = emptyList(),
            chapterImage = { _, _ -> null }, showChapters = false, onChapters = {}, at = Settings.ControlsAt.Middle,
            showStats = false, onStats = {}, onPoke = {}, onFindLine = {}, onLock = {})
    }
}
