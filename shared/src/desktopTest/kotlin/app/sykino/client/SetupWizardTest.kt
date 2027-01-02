// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.printToString
import androidx.compose.ui.test.runComposeUiTest
import app.sykino.client.data.FolderLook
import app.sykino.client.data.InstallWay
import app.sykino.client.data.Jellyfin
import app.sykino.client.data.LocalFolders
import app.sykino.client.data.PcCheck
import app.sykino.client.data.ServerInfo
import app.sykino.client.data.ServerInstaller
import app.sykino.client.data.Session
import app.sykino.client.data.SetupProgress
import app.sykino.client.data.SetupStep
import app.sykino.client.ui.Done
import app.sykino.client.ui.FilmsGoingIn
import app.sykino.client.ui.FolderChooser
import app.sykino.client.ui.SykinoTheme
import app.sykino.client.ui.SetupWizard
import app.sykino.client.ui.SetupWork
import app.sykino.client.ui.Working
import app.sykino.client.ui.railBackground
import androidx.compose.foundation.layout.fillMaxSize
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.delay
import app.sykino.json.JSONObject
import java.io.File
import java.net.InetSocketAddress
import java.net.URLDecoder
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The setup wizard on a PC with no Jellyfin: answered, "Set it all up", and the pretend server ends
 * up with its owner and libraries; and (with JB_RENDER_DIR) pictures of each part.
 */
class SetupWizardTest {
    /** A PC with two films folders and a cartoons one, as the wizard would find them. */
    private fun home(): File {
        val home = Files.createTempDirectory("jb-wizard").toFile()
        fun film(p: String) = File(home, p).apply { parentFile.mkdirs(); writeText("x") }
        film("Videos/Movies/Up (2009).mkv"); film("Videos/Movies/Coco (2017).mkv"); film("Videos/Movies/Moana (2016).mkv")
        film("Videos/Cartoons/Bluey/Season 1/Bluey - Hospital.mkv"); film("Videos/Cartoons/Bluey/Season 1/Bluey - Keepy Uppy.mkv")
        File(home, "Downloads").mkdirs()
        return home
    }

    /** A pretend fresh Jellyfin: the setup calls, sign-in, and the libraries asked for. */
    private class FakeJellyfin {
        var setUp = false
        val calls = mutableListOf<String>()
        val libraries = mutableListOf<String>()
        // on every address, so it also answers at this PC's home-network address, as a real one does
        val server: HttpServer = HttpServer.create(InetSocketAddress(0), 0).apply {
            createContext("/") { ex ->
                val path = ex.requestURI.path
                val body = ex.requestBody.readBytes().decodeToString()
                synchronized(calls) { calls += "${ex.requestMethod} $path" }
                val out = when {
                    path == "/System/Info/Public" -> """{"Id":"fresh1","ServerName":"","ProductName":"Jellyfin Server","Version":"10.11.11","StartupWizardCompleted":$setUp}"""
                    path == "/Startup/User" && ex.requestMethod == "POST" -> { owner = JSONObject(body); "" }
                    path == "/Startup/Complete" -> { setUp = true; "" }
                    path == "/Users/AuthenticateByName" -> """{"AccessToken":"t0k","User":{"Id":"u1","Name":"${owner?.optString("Name")}","Policy":{"IsAdministrator":true}}}"""
                    path == "/Users/Public" -> """[{"Id":"u1","Name":"Jordan"}]"""
                    path == "/Library/VirtualFolders" && ex.requestMethod == "GET" -> "[]"
                    path == "/Library/VirtualFolders" -> { synchronized(libraries) { libraries += URLDecoder.decode(ex.requestURI.rawQuery, "UTF-8") }; "" }
                    else -> ""
                }.toByteArray()
                ex.responseHeaders.add("Content-Type", "application/json")
                ex.sendResponseHeaders(200, if (out.isEmpty()) -1 else out.size.toLong())
                if (out.isNotEmpty()) ex.responseBody.use { it.write(out) } else ex.close()
            }
            start()
        }
        var owner: JSONObject? = null
        val address = "http://127.0.0.1:${server.address.port}"
    }

    /** A set-up cut off halfway (a power cut), then tried again with one folder more, one of them gone. */
    @Test
    fun aSecondTryCarriesOn() = kotlinx.coroutines.runBlocking {
        val calls = mutableListOf<String>()
        var setUp = false
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { ex ->
                val path = ex.requestURI.path
                val body = ex.requestBody.readBytes().decodeToString()
                val query = ex.requestURI.rawQuery?.let { URLDecoder.decode(it, "UTF-8") }.orEmpty()
                synchronized(calls) { calls += "${ex.requestMethod} $path $query $body".trim() }
                var code = 200
                val out = when {
                    path == "/System/Info/Public" -> """{"Id":"f1","ServerName":"","ProductName":"Jellyfin Server","Version":"12.4.0","StartupWizardCompleted":$setUp}"""
                    // Jellyfin takes the owner's password only once
                    path == "/Startup/User" && ex.requestMethod == "POST" -> { code = 403; "" }
                    path == "/Startup/Complete" -> { setUp = true; "" }
                    path == "/Users/AuthenticateByName" -> if (JSONObject(body).optString("Pw") == "popcorn") """{"AccessToken":"t","User":{"Id":"u1","Name":"Mia","Policy":{"IsAdministrator":true}}}"""
                        else { code = 401; "" }
                    path == "/Users/Public" -> """[{"Id":"u1","Name":"Mia"},{"Id":"u2","Name":"Kids"}]"""
                    path == "/Library/VirtualFolders" && ex.requestMethod == "GET" -> """[{"Name":"Movies","Locations":["/a"]}]"""
                    path == "/Library/VirtualFolders/Paths" && "/gone" in body -> { code = 404; "" }
                    else -> ""
                }.toByteArray()
                ex.sendResponseHeaders(code, if (out.isEmpty()) -1 else out.size.toLong())
                if (out.isNotEmpty()) ex.responseBody.use { it.write(out) } else ex.close()
            }
            start()
        }
        val url = "http://127.0.0.1:${server.address.port}"
        fun setup() = app.sykino.client.data.ServerSetup(Jellyfin(Session(ScreensTest.MemoryPrefs()), "Test"), url)
        val libs = listOf(app.sykino.client.data.NewLibrary("Movies", "movies", listOf("/a", "/gone", "/b")))
        val said = setup().finish(null, "Mia", "popcorn", libs, "en-US")
        assertTrue(said != null && "/gone" in said, said)
        val posts = synchronized(calls) { calls.filter { it.startsWith("POST /Library") } }
        assertEquals(3, posts.size, posts.toString())   // /gone, /b, then the scan; /a was there and Movies isn't made twice
        assertTrue("\"/b\"" in posts[1].replace("\\/", "/") && posts[2].startsWith("POST /Library/Refresh"), posts.toString())
        // with another password than the first time: said so, rather than only "wrong password"
        assertTrue("already has an owner" in setup().finish(null, "Mia", "other", libs, "en-US").orEmpty())
        server.stop(0)
    }

    /** Installs nothing: walks the steps a real install says, then the pretend server answers. */
    private class FakeInstaller(private val live: String, private val ways: List<InstallWay> = listOf(InstallWay.Flatpak, InstallWay.OwnDocker),
                                private val firewall: List<String> = app.sykino.client.data.JellyfinInstall.firewallCommands(
                                    app.sykino.client.data.JellyfinInstall.Firewall.Ufw, 8096, listOf("192.168.1.0/24"), false, sudo = true)) : ServerInstaller {
        var installed: Pair<InstallWay, List<String>>? = null
        var openedFirewall: Boolean? = null
        // nothing answers on this PC until it's "installed"
        override val address get() = if (installed != null) live else "http://127.0.0.1:1"
        override suspend fun check() = PcCheck(ways, password = setOf(InstallWay.OwnDocker), firewall = firewall, homeNetworks = listOf("192.168.1.0/24"))
        override fun ownerName() = "Jordan"
        override suspend fun install(way: InstallWay, folders: List<String>, openFirewall: Boolean, progress: SetupProgress, extra: app.sykino.client.data.JellyfinInstall.RootJob?): String? {
            openedFirewall = openFirewall
            progress.step(SetupStep.Download)
            for (i in 1..4) { progress.fraction(i / 4f); progress.log("Installing… ${i * 25}%"); delay(20) }
            progress.step(SetupStep.Start)
            installed = way to folders
            return null
        }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun answeredThenSetUp() = runComposeUiTest {
        val home = home()
        val jf = FakeJellyfin()
        val installer = FakeInstaller(jf.address)
        val api = Jellyfin(Session(ScreensTest.MemoryPrefs()), "Test")
        var done = false
        setContent {
            CompositionLocalProvider(LocalPlatform provides ScreensTest.FakePlatform(false, installer)) {
                SykinoTheme {
                    SetupWizard(api, null, onDone = { done = true }, onHaveOne = {}, onUseServer = {}, onBack = {},
                        local = LocalFolders(home, "jordan", emptyList()))
                }
            }
        }
        // the films already on the PC are in, named and sorted into films and shows
        waitUntil(timeoutMillis = 5000) { onAllNodesWithText("Movies").fetchSemanticsNodes().isNotEmpty() && onAllNodesWithText("Cartoons").fetchSemanticsNodes().isNotEmpty() }
        // the name comes from the account; nothing goes until there's a password
        waitUntil(timeoutMillis = 3000) { onAllNodes(hasSetTextAction() and hasText("Jordan")).fetchSemanticsNodes().isNotEmpty() }
        onNodeWithText("Set it all up").assertIsNotEnabled()
        onAllNodes(hasSetTextAction())[1].performTextInput("popcorn")
        // on this PC unless Docker's picked
        onNodeWithText("On this PC").assertExists()
        onNodeWithText("Set it all up").assertIsEnabled().performScrollTo().performClick()
        // a firewall here: the commands for the house, then "Open them for me"
        waitUntil(timeoutMillis = 3000) { onAllNodesWithText("Let your family in").fetchSemanticsNodes().isNotEmpty() }
        // the commands themselves are behind "Show the commands"
        onNodeWithText("Show the commands").performScrollTo().performClick()
        onNodeWithText("sudo ufw allow from 192.168.1.0/24 to any app Jellyfin-Sykino comment Jellyfin").assertExists()
        onNodeWithText("Open them for me").performScrollTo().performClick()
        // then the films going in; the family needn't wait for every one
        waitUntil(timeoutMillis = 10_000) { onAllNodesWithText("Carry on, it finishes by itself").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithText("Carry on, it finishes by itself").performScrollTo().performClick()
        try { waitUntil(timeoutMillis = 10_000) { onAllNodesWithText("Start watching").fetchSemanticsNodes().isNotEmpty() } }
        catch (e: Throwable) { println(onRoot().printToString()); throw e }
        onNodeWithText("All set, Jordan!").assertExists()
        // from now on it goes by the PC's home-network address, shown to tell the family; 127.0.0.1 kept as a spare
        app.sykino.client.data.Discovery.homeAddresses().firstOrNull()?.let { home ->
            val lan = "${home.ip}:${jf.server.address.port}"
            onNodeWithText(lan).assertExists()
            assertEquals("http://$lan", api.session.serverUrl)
            assertTrue(jf.address in api.session.addresses("fresh1"))
        }
        onNodeWithText("Start watching").performScrollTo().performClick()
        assertTrue(done)
        assertEquals(true, installer.openedFirewall)

        assertEquals(InstallWay.Flatpak, installer.installed?.first)
        assertEquals(setOf("${home.path}/Videos/Movies", "${home.path}/Videos/Cartoons"), installer.installed?.second?.toSet())
        assertEquals("Jordan", jf.owner?.optString("Name"))
        assertEquals("popcorn", jf.owner?.optString("Password"))
        assertTrue(api.session.signedIn && api.session.isAdmin)
        val libs = synchronized(jf.libraries) { jf.libraries.toList() }
        assertTrue(libs.any { "name=Movies" in it && "collectionType=movies" in it && "paths=${home.path}/Videos/Movies" in it }, libs.toString())
        assertTrue(libs.any { "name=Cartoons" in it && "collectionType=tvshows" in it }, libs.toString())
        // the scan starts once, after the last one
        assertEquals(1, synchronized(jf.calls) { jf.calls.count { it == "POST /Library/Refresh" } })
        jf.server.stop(0); home.deleteRecursively()
    }

    @Test
    fun paintSetup() {
        val dir = System.getenv("JB_RENDER_DIR")?.let(::File) ?: return
        dir.mkdirs()
        val home = home()
        val local = LocalFolders(home, "jordan", emptyList())
        val api = Jellyfin(Session(ScreensTest.MemoryPrefs()), "Test")
        // a PC that can run the automation apps (installs nothing)
        val automation = object : app.sykino.client.data.AutomationInstaller {
            override suspend fun check(folders: app.sykino.client.data.AutoFolders, resuming: Boolean) = app.sykino.client.data.AutoCheck(docker = true, password = true)
            override suspend fun install(folders: app.sykino.client.data.AutoFolders, openFirewall: Boolean, progress: app.sykino.client.data.SetupProgress) =
                null to "not in a picture"
            override suspend fun remove(settings: Boolean): String? = null
            override fun installed() = false
        }
        fun paint(name: String, w: Int, h: Int, d: Float, installer: ServerInstaller?, millis: Long = 3000, auto: Boolean = false,
                  content: @androidx.compose.runtime.Composable () -> Unit) {
            val scene = androidx.compose.ui.ImageComposeScene(w, h, androidx.compose.ui.unit.Density(d)) {
                CompositionLocalProvider(LocalPlatform provides ScreensTest.FakePlatform(false, installer, automationInstaller = if (auto) automation else null)) { SykinoTheme(content) }
            }
            var t = 0L
            while (t < millis * 1_000_000) { scene.render(t); t += 100_000_000L; Thread.sleep(25) }
            scene.render(t).encodeToData()?.bytes?.let { File(dir, "$name.png").writeBytes(it) }
            runCatching { scene.close() }
        }
        val pc = FakeInstaller("http://127.0.0.1:1")
        paint("wizard_pc", 1600, 1100, 1f, pc) { SetupWizard(api, null, {}, {}, {}, {}, local) }
        paint("wizard_pc_automation", 1600, 1700, 1f, pc, auto = true) { SetupWizard(api, null, {}, {}, {}, {}, local) }
        System.setProperty("sykino.wizardAutomate", "true")
        paint("wizard_pc_automation_on", 1600, 1900, 1f, pc, auto = true) { SetupWizard(api, null, {}, {}, {}, {}, local) }
        paint("wizard_phone_automation_on", 1080, 4200, 2.75f, pc, auto = true) { SetupWizard(api, null, {}, {}, {}, {}, local) }
        System.clearProperty("sykino.wizardAutomate")
        val autoWork = SetupWork { it() }.apply {
            reset(listOf(SetupStep.Download, SetupStep.Start, SetupStep.Owner, SetupStep.Films, SetupStep.Automation, SetupStep.Connect))
            step(SetupStep.Automation); fraction(0.6f)
        }
        paint("wizard_working_automation_pc", 1600, 1000, 1f, pc) {
            androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.fillMaxSize().railBackground()) { Working(autoWork, false, {}, {}) }
        }
        paint("wizard_done_automation_pc", 1600, 1000, 1f, pc) {
            androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.fillMaxSize().railBackground()) {
                Done("Jordan", "192.168.1.20:8096", false, onDone = {}, note = "New films by themselves is on. Add where downloads come from in Server admin → Automation → Sources.")
            }
        }
        paint("wizard_pc_no_docker", 1600, 1100, 1f, FakeInstaller("http://127.0.0.1:1", listOf(InstallWay.Flatpak, InstallWay.NewDocker))) {
            SetupWizard(api, null, {}, {}, {}, {}, local)
        }
        paint("wizard_phone_fresh_server", 1080, 2340, 2.75f, null) {
            SetupWizard(api, ServerInfo("x", "", "http://127.0.0.1:1", setUp = false), {}, {}, {}, {}, local)
        }
        paint("wizard_chooser_pc", 1600, 1000, 1f, pc) { FolderChooser(local, {}) { _: String, _: FolderLook? -> } }
        val work = SetupWork { it() }.apply {
            reset(listOf(SetupStep.Prepare, SetupStep.Download, SetupStep.Start, SetupStep.Owner, SetupStep.Films))
            step(SetupStep.Download); fraction(0.45f)
            log("Installing… █████████▏  45%  31.4 MB/s")
        }
        val page: @androidx.compose.runtime.Composable (@androidx.compose.runtime.Composable () -> Unit) -> Unit = { c ->
            androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.fillMaxSize().railBackground()) { c() }
        }
        paint("wizard_working_pc", 1600, 1000, 1f, pc) { page { Working(work, false, {}, {}) } }
        val failed = SetupWork { it() }.apply {
            reset(listOf(SetupStep.Download, SetupStep.Start, SetupStep.Owner, SetupStep.Films))
            step(SetupStep.Download); fraction(0.3f); fail("Jellyfin couldn't be downloaded. Is the internet on?")
        }
        paint("wizard_failed_pc", 1600, 1000, 1f, pc) { page { Working(failed, false, {}, {}) } }
        paint("wizard_filling_pc", 1600, 1000, 1f, pc) { page { FilmsGoingIn(api, false, {}, {}) } }
        paint("wizard_done_pc", 1600, 1000, 1f, pc) { page { Done("Jordan", "192.168.1.20:8096", false) {} } }
        paint("wizard_firewall_pc", 1600, 1000, 1f, pc) {
            page { app.sykino.client.ui.FirewallStep(app.sykino.client.data.JellyfinInstall.firewallCommands(
                app.sykino.client.data.JellyfinInstall.Firewall.Ufw, 8096, listOf("192.168.1.0/24"), true, sudo = true), listOf("192.168.1.0/24"), false, {}, {}, {}) }
        }
        paint("wizard_firewall_phone", 1080, 2340, 2.75f, pc) {
            page { app.sykino.client.ui.FirewallStep(app.sykino.client.data.JellyfinInstall.firewallCommands(
                app.sykino.client.data.JellyfinInstall.Firewall.Firewalld, 8096, listOf("192.168.1.0/24"), false, sudo = true), listOf("192.168.1.0/24"), true, {}, {}, {}) }
        }
        paint("get_jellyfin_phone", 1080, 2340, 2.75f, null) { app.sykino.client.ui.GetJellyfinScreen {} }
        home.deleteRecursively()
    }
}
