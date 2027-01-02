// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import app.sykino.client.data.Item
import app.sykino.client.data.Jellyfin

import app.sykino.client.data.Session
import app.sykino.client.data.Settings
import app.sykino.client.data.Updater
import app.sykino.client.ui.SykinoTheme
import app.sykino.client.ui.SettingsScreen
import app.sykino.client.ui.UpdateState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import java.io.File
import kotlin.test.Test

/** Paints whole screens at PC, TV and phone sizes for a look over; only when JB_RENDER_DIR is set. */
class ScreensTest {
    class MemoryPrefs : Prefs {
        val m = mutableMapOf<String, Any?>()
        override fun getString(key: String, def: String?) = m[key] as String? ?: def
        override fun putString(key: String, value: String?) { m[key] = value }
        override fun getBoolean(key: String, def: Boolean) = m[key] as Boolean? ?: def
        override fun putBoolean(key: String, value: Boolean) { m[key] = value }
        override fun getInt(key: String, def: Int) = m[key] as Int? ?: def
        override fun putInt(key: String, value: Int) { m[key] = value }
        @Suppress("UNCHECKED_CAST") override fun getStringSet(key: String) = m[key] as Set<String>? ?: emptySet()
        override fun putStringSet(key: String, value: Set<String>) { m[key] = value }
    }

    class FakePlatform(override val isTv: Boolean, override val serverInstaller: app.sykino.client.data.ServerInstaller? = null,
                       override val versionName: String = "2026.09.27", override val versionCode: Long = 1L,
                       override val automationInstaller: app.sykino.client.data.AutomationInstaller? = null,
                       override val thisPc: app.sykino.client.data.ThisPc? = null) : Platform {
        override val deviceName = "Test"
        override val hasOwnVolume = true
        override val updateChannel = "linux"
        override var onForeground: (() -> Unit)? = null
        override fun prefs(name: String): Prefs = MemoryPrefs()
        override fun openUrl(url: String) {}
        override fun multicastLock(): AutoCloseable? = null
        override fun canInstallUpdates() = false
        override fun requestInstallPermission() {}
        override suspend fun installUpdate(api: Jellyfin, update: Updater.Update, onProgress: (Float) -> Unit): String? = null
        /** The screens' Back handlers, newest last, so a test can press Back as a device would. */
        val backs = mutableListOf<() -> Unit>()
        @Composable override fun BackHandler(enabled: Boolean, onBack: () -> Unit) {
            val latest = androidx.compose.runtime.rememberUpdatedState(onBack)
            if (enabled) androidx.compose.runtime.DisposableEffect(Unit) {
                val h: () -> Unit = { latest.value() }
                backs += h
                onDispose { backs.remove(h) }
            }
        }
        fun pressBack() = backs.lastOrNull()?.invoke()
        @Composable override fun Player(api: Jellyfin, settings: Settings, item: Item, fromStart: Boolean, sourceId: String?, onClose: () -> Unit) {}
    }

    companion object {
        /** Paints [content] after [millis] of animation. */
        fun paintScene(dir: File, name: String, w: Int, h: Int, density: Float, tv: Boolean, millis: Long = 2_000, content: @Composable () -> Unit) {
            val scene = ImageComposeScene(w, h, Density(density)) {
                CompositionLocalProvider(LocalPlatform provides FakePlatform(tv), app.sykino.client.ui.LocalIsTv provides tv) { SykinoTheme(content) }
            }
            var t = 0L
            while (t < millis * 1_000_000) { scene.render(t); t += 100_000_000L; Thread.sleep(20) }
            scene.render(t).encodeToData()?.bytes?.let { File(dir, "$name.png").writeBytes(it) }
            runCatching { scene.close() }
        }
    }

    @OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
    private fun paint(dir: File, name: String, w: Int, h: Int, density: Float, tv: Boolean, tap: androidx.compose.ui.geometry.Offset? = null, content: @Composable () -> Unit) {
        val scene = ImageComposeScene(w, h, Density(density)) {
            CompositionLocalProvider(LocalPlatform provides FakePlatform(tv)) { SykinoTheme(content) }
        }
        scene.render(0L); scene.render(500_000_000L)
        tap?.let {
            scene.sendPointerEvent(androidx.compose.ui.input.pointer.PointerEventType.Press, it)
            scene.sendPointerEvent(androidx.compose.ui.input.pointer.PointerEventType.Release, it)
            scene.render(700_000_000L); scene.render(1_200_000_000L); scene.render(1_600_000_000L)
        }
        scene.render(2_000_000_000L).encodeToData()?.bytes?.let { File(dir, "$name.png").writeBytes(it) }
        scene.close()
    }

    @Test
    fun paintSettings() {
        val dir = System.getenv("JB_RENDER_DIR")?.let(::File) ?: return
        dir.mkdirs()
        val api = Jellyfin(Session(MemoryPrefs()), "Test")
        // How it looks and Party cards, then About (its own page)
        for (topic in 0..2) {
            val screen: @Composable () -> Unit = if (topic == 2) ({ app.sykino.client.ui.AboutScreen(api, UpdateState(), {}, {}) })
                else ({ SettingsScreen(api, Settings(MemoryPrefs()), {}, startSetting = topic) })
            paint(dir, "settings${topic}_pc", 1600, 900, 1f, false, content = screen)
            paint(dir, "settings${topic}_tv", 1920, 1080, 2f, true, content = screen)
            paint(dir, "settings${topic}_phone", 1080, 2340, 2.75f, false, content = screen)
        }
        val screen: @Composable () -> Unit = { SettingsScreen(api, Settings(MemoryPrefs()), {}) }
        paint(dir, "settings_phone_list", 1080, 2340, 2.75f, false, content = screen)
        paint(dir, "settings_phone_open", 1080, 2340, 2.75f, false, androidx.compose.ui.geometry.Offset(300f, 545f), screen)
        // Party cards and Beautify, each open
        for ((name, at) in listOf("party" to 0, "beautify" to 6, "homerows" to 7))
            paint(dir, "settings_${name}_pc", 1600, 900, 1f, false) { SettingsScreen(api, Settings(MemoryPrefs()), {}, startSetting = at) }
    }
}

/** The player's sleep timer last minute (and its last seconds, nearly black) and the buffering logo, over a stand-in scene. */
class PlayerOverlaysRenderTest {
    @Test
    fun paintOverlays() {
        val dir = System.getenv("JB_RENDER_DIR")?.let(::File) ?: return
        dir.mkdirs()
        val scene: @Composable (@Composable () -> Unit) -> Unit = { over ->
            androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.fillMaxSize().background(
                androidx.compose.ui.graphics.Brush.linearGradient(listOf(androidx.compose.ui.graphics.Color(0xFF3A6EA5), androidx.compose.ui.graphics.Color(0xFFE2B77A))))) { over() }
        }
        for ((name, tv) in listOf("pc" to false, "tv" to true)) {
            val w = if (tv) 1920 else 1600; val h = if (tv) 1080 else 900; val d = if (tv) 2f else 1f
            ScreensTest.paintScene(dir, "sleep_warning_$name", w, h, d, tv) { scene { SleepCountdown(42_000, {}) } }
            ScreensTest.paintScene(dir, "sleep_last_seconds_$name", w, h, d, tv) { scene { SleepCountdown(5_000, {}) } }
            ScreensTest.paintScene(dir, "player_settings_$name", w, h, d, tv) {
                scene { PlayerSettingsPanel(Settings(ScreensTestPrefs()), volumeBoost = true, surround = false, onDismiss = {}, subDelayMs = 750, onSubDelay = {}) }
            }
            ScreensTest.paintScene(dir, "locked_$name", w, h, d, tv) { scene { LockLayer(PlayerLock().apply { lock() }) } }
            ScreensTest.paintScene(dir, "subtitles_menu_$name", w, h, d, tv) {
                scene { TrackMenu("Subtitles", listOf(TrackChoice("English", true, 1), TrackChoice("Dutch", false, 2)), allowOff = true,
                    offSelected = false, onPick = {}, onDismiss = {}, timingMs = -500, onTiming = {}) }
            }
            ScreensTest.paintScene(dir, "buffering_$name", w, h, d, tv, millis = 6_000) {
                scene { androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.fillMaxSize(), contentAlignment = androidx.compose.ui.Alignment.Center) { BufferingIndicator(true) } }
            }
        }
    }
}

internal fun ScreensTestPrefs(): Prefs = ScreensTest.MemoryPrefs()
internal fun ScreensTestPlatform(): Platform = ScreensTest.FakePlatform(false)
