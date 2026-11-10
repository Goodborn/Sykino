// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.desktop

import app.sykino.client.Prefs
import app.sykino.client.data.AutoFolders
import app.sykino.client.data.AutomationSetup
import app.sykino.client.data.Board
import app.sykino.client.data.Jellyfin
import app.sykino.client.data.Service
import app.sykino.client.data.Session
import app.sykino.client.data.SetupProgress
import app.sykino.client.data.SetupStep
import app.sykino.client.data.automationKeys
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Really installs the automation apps with Sykino's own installer and connects them, then removes them again.
 * Only with SY_AUTOMATION_E2E=<a scratch folder> and the test stack's Jellyfin (SY_TEST_JELLYFIN, owner/owner-pass,
 * from tools/automation-test-stack.sh). Kept apart from everything else: containers named sykino-e2e-*, their own
 * label, ports 30000 up, folders in the scratch folder, the firewall left alone.
 */
class AutomationE2ETest {
    private val scratch = System.getenv("SY_AUTOMATION_E2E")?.let(::File)

    private class MemoryPrefs : Prefs {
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

    private class Printed : SetupProgress {
        val steps = mutableListOf<SetupStep>()
        var last = -1
        override fun step(s: SetupStep) { steps += s; println("STEP $s") }
        override fun fraction(f: Float?) { val p = ((f ?: 0f) * 100).toInt(); if (p / 20 != last / 20) { last = p; println("  $p%") } }
        override fun log(line: String) { println("  | $line") }
    }

    /** Keys read from the test stack's own containers (only read), matching the keys it was given. */
    @Test
    fun findsKeysOfRunningServices(): Unit = runBlocking {
        val radarr = System.getenv("SY_TEST_RADARR") ?: return@runBlocking
        val installer = LinuxAutomationInstaller(LinuxServerInstaller(lookAtFirewall = false), lookAtFirewall = false)
        val found = installer.findKeys(listOf(
            app.sykino.client.data.ServiceLink(Service.Radarr, radarr), app.sykino.client.data.ServiceLink(Service.Sonarr, System.getenv("SY_TEST_SONARR")),
            app.sykino.client.data.ServiceLink(Service.Bazarr, System.getenv("SY_TEST_BAZARR")), app.sykino.client.data.ServiceLink(Service.Seerr, System.getenv("SY_TEST_SEERR")),
        )).associate { it.service to it.key }
        assertEquals(System.getenv("SY_TEST_RADARR_KEY"), found[Service.Radarr])
        assertEquals(System.getenv("SY_TEST_SONARR_KEY"), found[Service.Sonarr])
        assertEquals(System.getenv("SY_TEST_BAZARR_KEY"), found[Service.Bazarr])
        assertEquals(System.getenv("SY_TEST_SEERR_KEY"), found[Service.Seerr])
    }

    /** An update that works stays; one whose new version never answers is rolled back to the old one. */
    @Test
    fun updatesAndRollsBack(): Unit = runBlocking {
        val dir = scratch ?: return@runBlocking
        val root = File(dir, "automation-e2e-update").apply { mkdirs() }
        val media = File(dir, "automation-e2e-update-media")
        val folders = AutoFolders("${media.path}/Films", "${media.path}/Shows", "${media.path}/Sykino downloads")
        fun installer(images: Map<Service, String> = app.sykino.client.data.AutomationStack.images, tries: Int = 90) =
            LinuxAutomationInstaller(LinuxServerInstaller(lookAtFirewall = false), root = File(root, "config"), prefix = "sykino-e2e-",
                label = "app.sykino.e2e", portOffset = 30000, lookAtFirewall = false, images = images, waitTries = tries)
        try {
            val (keys, problem) = installer().install(folders, openFirewall = false, Printed())
            assertNull(problem)
            assertEquals(emptyList(), installer().outdated(), "nothing to update right after installing")
            // a "new" Radarr (another name for the same image): updated, and it answers
            val newer = app.sykino.client.data.AutomationStack.images + (Service.Radarr to "lscr.io/linuxserver/radarr:latest")
            assertEquals(listOf(Service.Radarr), installer(newer).outdated())
            assertNull(installer(newer).update(Printed()))
            assertEquals(emptyList(), installer(newer).outdated())
            assertTrue(app.sykino.client.data.ArrClient(keys!![Service.Radarr]!!).status().version.isNotEmpty())
            // a "new" Sonarr that never starts: the old one comes back
            val broken = newer + (Service.Sonarr to "alpine:3.20")
            val said = installer(broken, tries = 5).update(Printed())
            println("BROKEN UPDATE: $said")
            assertNotNull(said)
            assertEquals(listOf(Service.Sonarr), installer(broken).outdated(), "still the old Sonarr")
            assertTrue(app.sykino.client.data.ArrClient(keys[Service.Sonarr]!!).status().version.isNotEmpty(), "the old Sonarr answers again")
        } finally {
            println("REMOVE ${installer().remove(settings = true) ?: "ok"}")
            media.deleteRecursively(); root.deleteRecursively()
        }
    }

    @Test
    fun installConnectRemove(): Unit = runBlocking {
        val dir = scratch ?: return@runBlocking
        val jellyfin = System.getenv("SY_TEST_JELLYFIN") ?: return@runBlocking
        val root = File(dir, "automation-e2e").apply { mkdirs() }
        val media = File(dir, "automation-e2e-media")
        val installer = LinuxAutomationInstaller(LinuxServerInstaller(lookAtFirewall = false), root = File(root, "config"),
            prefix = "sykino-e2e-", label = "app.sykino.e2e", portOffset = 30000, lookAtFirewall = false, jellyfin = jellyfin)
        val folders = AutoFolders("${media.path}/Films", "${media.path}/Shows", "${media.path}/Sykino downloads")
        val api = Jellyfin(Session(MemoryPrefs()).apply { setServer(jellyfin, "Test") }, "e2e")
        assertNull(api.login("owner", "owner-pass"))
        try {
            val check = installer.check(folders)
            println("CHECK $check")
            assertNull(check.missing)
            assertEquals(listOf(media.path), installer.mounts(folders), "one shared parent, so moves are hard links")
            val t0 = System.currentTimeMillis()
            val progress = Printed()
            val problem = AutomationSetup(api, installer, null).run("owner", "owner-pass", openFirewall = false, progress, where = folders)
            println("DONE in ${(System.currentTimeMillis() - t0) / 1000}s: ${problem ?: "all connected"}")
            assertNull(problem)
            assertTrue(SetupStep.Automation in progress.steps && SetupStep.Connect in progress.steps)
            val keys = assertNotNull(api.automationKeys())
            // the six apps and FlareSolverr
            assertEquals(7, keys.links.size)
            val health = Board(keys).health()
            health.forEach { println("HEALTH ${it.link.service.label} ${it.version ?: it.problem} ${it.notes.map { n -> n.message }}") }
            assertTrue(health.all { it.ok })
            // a second go changes nothing and still works
            assertNull(AutomationSetup(api, installer, null).run("owner", "owner-pass", openFirewall = false, Printed(), where = folders))
            assertEquals(keys.links.map { it.key }, api.automationKeys()!!.links.map { it.key }, "same keys the second time")
            val q = keys[Service.QBittorrent]!!
            assertTrue(q.password.isNotEmpty())
            // Usenet next to it (a made-up provider: only SABnzbd and the links are checked)
            val usenet = AutomationSetup(api, installer, null).addUsenet(
                app.sykino.client.data.UsenetProvider("news.example.invalid", user = "u", password = "p"), Printed())
            println("USENET ${usenet ?: "added"}")
            assertNull(usenet)
            val after = api.automationKeys()!!
            assertNotNull(after[Service.Sabnzbd])
            assertTrue(Board(after).health().first { it.link.service == Service.Sabnzbd }.ok)
            for (s in listOf(Service.Radarr, Service.Sonarr)) {
                val a = app.sykino.client.data.ArrClient(after[s]!!)
                val programs = a.arr("${a.api}/downloadclient").let { arr -> (0 until arr.length()).map { arr.getJSONObject(it).optString("implementation") } }
                println("${s.label} download programs: $programs")
                assertTrue("Sabnzbd" in programs)
            }
            // qBittorrent behind a VPN that can't connect (a made-up key): its page still answers, it can't reach the internet
            val fakeKey = java.util.Base64.getEncoder().encodeToString(ByteArray(32).also { java.security.SecureRandom().nextBytes(it) })
            assertNull(AutomationSetup(api, installer, null).setVpn(app.sykino.client.data.VpnSettings("mullvad", true, fakeKey, "10.64.222.21/32"), Printed()))
            val withVpn = api.automationKeys()!!
            assertNotNull(withVpn[Service.Vpn])
            val vpnHealth = Board(withVpn).health().first { it.link.service == Service.Vpn }
            println("VPN HEALTH ${vpnHealth.problem ?: vpnHealth.version}")
            assertTrue(app.sykino.client.data.QBittorrent(withVpn[Service.QBittorrent]!!).version().isNotEmpty(), "qBittorrent answers through the VPN's container")
            val out = ProcessBuilder("docker", "exec", "sykino-e2e-qbittorrent", "sh", "-c", "wget -q -T 8 -O- https://api.ipify.org >/dev/null 2>&1 && echo OUT || echo blocked")
                .start().inputStream.bufferedReader().readText().trim()
            println("QBITTORRENT INTERNET WITH THE VPN DOWN: $out")
            assertEquals("blocked", out)
            // and back on the PC's own connection
            assertNull(AutomationSetup(api, installer, null).setVpn(null, Printed()))
            assertNull(api.automationKeys()!![Service.Vpn])
            assertTrue(app.sykino.client.data.QBittorrent(withVpn[Service.QBittorrent]!!).version().isNotEmpty())
            // direct downloads (made-up accounts: Downarr starts and says what's wrong; nothing is downloaded)
            assertNull(AutomationSetup(api, installer, null).setDownarr(
                app.sykino.client.data.DownarrSettings("alldebrid", "not-a-real-key", "nobody@example.invalid", "x"), Printed()))
            val withDownarr = api.automationKeys()!!
            val downarr = Board(withDownarr).health().first { it.link.service == Service.Downarr }
            println("DOWNARR HEALTH ${downarr.version} / ${downarr.problem}")
            assertNotNull(downarr.version)
            fun running(name: String) = ProcessBuilder("docker", "ps", "-q", "--filter", "name=^$name$").start().inputStream.bufferedReader().readText().isNotBlank()
            assertTrue(running("sykino-e2e-jdownloader"), "JDownloader runs")
            assertNull(AutomationSetup(api, installer, null).setDownarr(null, Printed()))
            assertNull(api.automationKeys()!![Service.Downarr])
            assertTrue(!running("sykino-e2e-jdownloader") && !running("sykino-e2e-downarr"), "both gone")
        } finally {
            println("REMOVE ${installer.remove(settings = true) ?: "ok"}")
            val left = ProcessBuilder("docker", "ps", "-aq", "--filter", "label=app.sykino.e2e=yes").start().inputStream.bufferedReader().readText().trim()
            assertEquals("", left, "no e2e containers left")
            media.deleteRecursively(); root.deleteRecursively()
        }
    }
}
