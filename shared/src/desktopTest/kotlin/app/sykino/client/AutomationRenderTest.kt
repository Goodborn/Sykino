// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import androidx.compose.foundation.layout.fillMaxSize
import app.sykino.client.data.Jellyfin
import app.sykino.client.data.Requests
import app.sykino.client.data.Session
import app.sykino.client.data.Settings
import app.sykino.client.data.saveAutomationKeys
import app.sykino.client.ui.AdminScreen
import app.sykino.client.ui.BrowseMemory
import app.sykino.client.ui.BrowseScreen
import app.sykino.client.data.Filter
import app.sykino.client.ui.LocalApi
import app.sykino.client.ui.LocalIsTv
import app.sykino.client.ui.LocalRequests
import app.sykino.client.ui.LocalSettings
import app.sykino.client.ui.Section
import app.sykino.client.ui.SykinoTheme
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.test.Test
import kotlin.test.assertNull

/**
 * Paints Server admin's Automation page (each tab, PC, TV and phone) and a search with "Not on your server yet",
 * against the throwaway automation stack (see AutomationStackTest): JB_RENDER_DIR plus the SY_TEST_* variables.
 */
class AutomationRenderTest {
    /** Looks like a PC with Docker and a firewall, where Radarr already runs; installs nothing. */
    private val pretend = object : app.sykino.client.data.AutomationInstaller {
        override suspend fun check(folders: app.sykino.client.data.AutoFolders, resuming: Boolean) = app.sykino.client.data.AutoCheck(
            docker = true, password = true, freeGb = 812, firewall = listOf("sudo ufw allow from 192.168.1.0/24 to any app Sykino-Automation comment Sykino"))
        override suspend fun install(folders: app.sykino.client.data.AutoFolders, openFirewall: Boolean, progress: app.sykino.client.data.SetupProgress) =
            null to "not in a render"
        override suspend fun remove(settings: Boolean): String? = null
        override fun installed() = true
        override suspend fun outdated() = listOf(app.sykino.client.data.Service.Radarr)
    }

    private fun paint(dir: File, name: String, tv: Boolean, w: Int, h: Int, density: Float, api: Jellyfin, seconds: Int = 6, pc: app.sykino.client.data.ThisPc? = null, press: Pair<Float, Float>? = null, content: @Composable () -> Unit) {
        val requests = Requests(api)
        val scene = ImageComposeScene(w, h, Density(density)) {
            CompositionLocalProvider(LocalPlatform provides ScreensTest.FakePlatform(tv, automationInstaller = pretend, thisPc = pc), LocalIsTv provides tv) {
                SykinoTheme {
                    CompositionLocalProvider(LocalApi provides api, LocalSettings provides Settings(ScreensTestPrefs()), LocalRequests provides requests,
                        content = content)
                }
            }
        }
        var t = 0L
        repeat(seconds * 10) { scene.render(t); t += 100_000_000L; Thread.sleep(100) }
        press?.let { (x, y) ->
            val at = androidx.compose.ui.geometry.Offset(x * density, y * density)
            scene.sendPointerEvent(androidx.compose.ui.input.pointer.PointerEventType.Press, at); scene.render(t)
            scene.sendPointerEvent(androidx.compose.ui.input.pointer.PointerEventType.Release, at)
            repeat(20) { scene.render(t); t += 100_000_000L; Thread.sleep(100) }
        }
        scene.render(t).encodeToData()?.bytes?.let { File(dir, "$name.png").writeBytes(it) }
        runCatching { scene.close() }
    }

    private fun signedIn(name: String, password: String) = runBlocking {
        Jellyfin(Session(MemoryPrefs()).apply { setServer(System.getenv("SY_TEST_JELLYFIN"), "Test") }, "Test").also { assertNull(it.login(name, password)) }
    }

    /** The server's own PC, all of it running or all of it stopped; stops nothing. */
    private class PretendPc(override val off: Boolean) : app.sykino.client.data.ThisPc {
        override suspend fun isHere(url: String) = true
        override suspend fun look(server: String, links: List<app.sykino.client.data.ServiceLink>) =
            app.sykino.client.data.PcState(if (off) 0 else 9, 9, app.sykino.client.data.Monitor.entries.toSet())
        override suspend fun stop(server: String, links: List<app.sykino.client.data.ServiceLink>): String? = null
        override suspend fun start(): String? = null
        override suspend fun remove(monitor: app.sykino.client.data.Monitor, settings: Boolean): String? = null
    }

    @Test fun paintStopEverything() {
        val root = System.getenv("JB_RENDER_DIR") ?: return
        if (System.getenv("SY_TEST_JELLYFIN") == null) return
        val dir = File(root, "stop-everything").apply { mkdirs() }
        val owner = signedIn("owner", "owner-pass")
        runBlocking { owner.saveAutomationKeys(AutomationStackTest().stackKeys()) }
        System.setProperty("sykino.automationTab", "Health")
        val on = PretendPc(false); val off = PretendPc(true)
        paint(dir, "pc-on", false, 1600, 1000, 1.25f, owner, 5, on) { AdminScreen(owner, onBack = {}, startTab = 5) }
        paint(dir, "pc-asks", false, 1600, 1000, 1.25f, owner, 5, on, press = 450f to 330f) { AdminScreen(owner, onBack = {}, startTab = 5) }
        paint(dir, "pc-removes", false, 1600, 1000, 1.25f, owner, 5, on, press = 1183f to 404f) { AdminScreen(owner, onBack = {}, startTab = 5) }
        paint(dir, "pc-off", false, 1600, 1000, 1.25f, owner, 5, off) { AdminScreen(owner, onBack = {}, startTab = 5) }
        paint(dir, "narrow-on", false, 860, 1600, 2f, owner, 5, on) { AdminScreen(owner, onBack = {}, startTab = 5) }
        // (the test server is on this PC, so what's found is whatever really runs here)
        paint(dir, "advanced", false, 1600, 1300, 1.25f, owner, 6, on) { AdminScreen(owner, onBack = {}, startTab = 8) }
        paint(dir, "advanced-narrow", false, 760, 2400, 2f, owner, 6, on) { AdminScreen(owner, onBack = {}, startTab = 8) }
        paint(dir, "sign", false, 800, 160, 2f, owner, 1, off) {
            androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.fillMaxSize(), contentAlignment = androidx.compose.ui.Alignment.Center) { app.sykino.client.ui.OfflineSign(off = off) }
        }
    }

    @Test fun paintAutomation() {
        val root = System.getenv("JB_RENDER_DIR") ?: return
        if (System.getenv("SY_TEST_JELLYFIN") == null) return
        val dir = File(root, "automation").apply { mkdirs() }
        val owner = signedIn("owner", "owner-pass")
        // the test stack's services (another test may have left others)
        runBlocking { owner.saveAutomationKeys(AutomationStackTest().stackKeys()) }
        for (tab in listOf("Requests", "Downloads", "Coming", "Missing", "Sources", "Health")) {
            System.setProperty("sykino.automationTab", tab)
            paint(dir, "pc-$tab", false, 1600, 1000, 1.25f, owner) { AdminScreen(owner, onBack = {}, startTab = 5) }
        }
        System.setProperty("sykino.automationTab", "Requests")
        System.setProperty("sykino.qualityOpen", "true")
        paint(dir, "pc-Requests-quality", false, 1600, 1000, 1.25f, owner) { AdminScreen(owner, onBack = {}, startTab = 5) }
        paint(dir, "phone-Requests-quality", false, 1080, 2340, 2.75f, owner) { AdminScreen(owner, onBack = {}, startTab = 5) }
        System.clearProperty("sykino.qualityOpen")
        System.setProperty("sykino.automationTab", "Health")
        paint(dir, "pc-Health-tall", false, 1600, 1900, 1.25f, owner) { AdminScreen(owner, onBack = {}, startTab = 5) }
        System.setProperty("sykino.automationTab", "Requests")
        paint(dir, "tv-Requests", true, 1920, 1080, 2f, owner) { AdminScreen(owner, onBack = {}, startTab = 5) }
        paint(dir, "phone-Requests", false, 1080, 2340, 2.75f, owner) { AdminScreen(owner, onBack = {}, startTab = 5) }
        // over the whole of Server admin, as "Use the ones I have" and "Change connections" open it
        paint(dir, "pc-connect", false, 1600, 1000, 1.25f, owner) {
            androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.fillMaxSize()) {
                AdminScreen(owner, onBack = {}, startTab = 5)
                app.sykino.client.ui.AutomationConnect(owner, { _, _ -> }) {}
            }
        }
        paint(dir, "pc-home-requests", false, 1600, 1000, 1.25f, owner, seconds = 8) {
            app.sykino.client.ui.HomeScreen(owner, app.sykino.client.ui.HomeState(), app.sykino.client.ui.UpdateState(), {}, {}, {}, {}, {}, {}, {})
        }
        paint(dir, "pc-add-source", false, 1600, 1000, 1.25f, owner, seconds = 6) {
            androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.fillMaxSize()) {
                AdminScreen(owner, onBack = {}, startTab = 5)
                app.sykino.client.ui.AddSource(owner, { _, _ -> }) {}
            }
        }
        paint(dir, "pc-setup", false, 1600, 1000, 1.25f, owner) { app.sykino.client.ui.AutomationSetUp(owner, {}, {}, {}) }
        paint(dir, "phone-setup", false, 1080, 2340, 2.75f, owner) { app.sykino.client.ui.AutomationSetUp(owner, {}, {}, {}) }
        // Mia searches for something the server doesn't have
        val mia = signedIn("mia", "mia-pass")
        // her Seerr session is made in the background right after signing in
        Thread.sleep(2500)
        val memory = BrowseMemory(Filter()).apply { query = "Tears of Steel" }
        paint(dir, "pc-search", false, 1600, 1000, 1.25f, mia, seconds = 8) {
            BrowseScreen(mia, Settings(ScreensTestPrefs()), Section.Search, null, {}, {}, {}, {}, {}, memory)
        }
        paint(dir, "phone-search", false, 1080, 2340, 2.75f, mia, seconds = 8) {
            BrowseScreen(mia, Settings(ScreensTestPrefs()), Section.Search, null, {}, {}, {}, {}, {}, BrowseMemory(Filter()).apply { query = "Tears of Steel" })
        }
    }
}
