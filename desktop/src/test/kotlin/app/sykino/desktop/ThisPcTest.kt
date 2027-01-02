// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.desktop

import app.sykino.client.data.Monitor
import app.sykino.client.data.PcState
import app.sykino.client.data.Service
import app.sykino.client.data.ServiceLink
import kotlinx.coroutines.runBlocking
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Health's Stop everything: which containers count as the server's, and in what order they stop. */
class ThisPcTest {
    private fun box(name: String, image: String, port: Int? = null, network: String = "bridge", running: Boolean = true, env: String = "", policy: String = "unless-stopped") =
        Box.read("""{"Id":"id-$name","Name":"/$name","State":{"Running":$running},"Config":{"Image":"$image","Env":["$env"],"Labels":null},""" +
            """"HostConfig":{"NetworkMode":"$network","RestartPolicy":{"Name":"$policy"},"PortBindings":${port?.let { """{"80/tcp":[{"HostIp":"","HostPort":"$it"}]}""" } ?: "{}"}},"Mounts":[]}""").single()

    @Test fun theJellyfinOnItsOwnPortNeverAnotherOne() {
        val real = box("media", "sha256:1bb4", 8096, env = "JELLYFIN_DATA_DIR=/config")
        val test = box("jellyfin-test", "linuxserver/jellyfin", 28096)
        val proxy = box("nginx", "nginx", 80)
        assertEquals("media", Box.jellyfin(listOf(test, real, proxy), 8096)?.name)
        assertEquals("jellyfin-test", Box.jellyfin(listOf(test, real, proxy), 28096)?.name)
        assertNull(Box.jellyfin(listOf(test, proxy), 8096), "a test one isn't stopped for one that isn't in Docker")
        assertNull(Box.jellyfin(listOf(real, proxy), 80), "a proxy in front isn't Jellyfin")
        assertEquals("jf", Box.jellyfin(listOf(test, box("jf", "jellyfin/jellyfin", network = "host")), 8096)?.name)
        assertNull(Box.jellyfin(listOf(box("jf", "jellyfin/jellyfin", network = "host"), box("jf2", "jellyfin/jellyfin", network = "host")), 8096), "no guess between two")
    }

    @Test fun theMonitorsByNameOrImage() {
        assertEquals(Monitor.Goodiecat, box("x", "ghcr.io/goodborn/goodiecat:latest").monitor)
        assertEquals(Monitor.Office, box("goodieoffice", "sha256:44").monitor)
        assertNull(box("goodiecat-exporter", "someone/goodiecat-exporter").monitor)
    }

    @Test fun theMonitorsPort() {
        assertEquals(8081, box("goodiecat", "goodiecat", 8081).monitorPort)
        assertEquals(8097, box("goodieoffice", "goodieoffice", network = "host", env = "GOODIEOFFICE_PORT=8097").monitorPort)
        assertNull(box("goodieoffice", "goodieoffice", network = "host").monitorPort)
    }

    @Test fun whatSitsInTheVpnStopsFirst() {
        val vpn = box("gluetun", "qmcgaw/gluetun"); val q = box("qbit", "qbittorrent", network = "container:id-gluetun")
        assertEquals(listOf(listOf("qbit"), listOf("gluetun")), Box.stopOrder(listOf(vpn, q)).map { g -> g.map { it.name } })
        assertEquals(listOf(listOf("gluetun")), Box.stopOrder(listOf(vpn)).map { g -> g.map { it.name } })
    }

    @Test fun windowsSwitchKeepsItOffAndPutsItBack() {
        val off = WindowsInstall.switchScript(false); val on = WindowsInstall.switchScript(true)
        assertTrue("-StartupType Manual" in off && "Stop-Service -Name 'JellyfinServer'" in off, off)
        assertTrue("-StartupType Automatic" in on && "Start-Service -Name 'JellyfinServer'" in on, on)
    }

    // --- for real, on throwaway containers: SY_TEST_PC=1 -----------------------------------------------

    private val p = "sykino-pctest-"
    private fun sh(vararg c: String): String {
        val x = ProcessBuilder(*c).redirectErrorStream(true).start()
        val out = x.inputStream.bufferedReader().readText().trim()
        assertTrue(x.waitFor(90, TimeUnit.SECONDS) && x.exitValue() == 0, "${c.toList()}: $out")
        return out
    }
    private fun up(name: String) = sh("docker", "inspect", "-f", "{{.State.Running}}", name) == "true"
    private fun policy(name: String) = sh("docker", "inspect", "-f", "{{.HostConfig.RestartPolicy.Name}}", name)

    @Test fun stopsStartsAndRemovesOnlyItsOwn() = runBlocking {
        if (System.getenv("SY_TEST_PC") == null) return@runBlocking
        val home = kotlin.io.path.createTempDirectory("sykino-pctest").toFile()
        val label = "app.sykino.pctest"
        val img = "nginx:alpine"
        val made = mutableListOf<String>()
        fun run(name: String, vararg more: String, image: String = img, cmd: List<String> = emptyList()) { made += p + name; sh("docker", "run", "-d", "--name", p + name, *more, image, *cmd.toTypedArray()) }
        // every other container on this PC, before and after: none may change
        fun others() = sh("docker", "ps", "-a", "--no-trunc", "--format", "{{.Names}} {{.State}} {{.ID}}").lines().filter { !it.startsWith(p) }.sorted()
        val before = others()
        try {
            val site = File(home, "site/System/Info").apply { mkdirs() }
            File(site, "Public").writeText("""{"Id":"abc","ProductName":"Jellyfin Server"}""")
            run("jellyfin", "-p", "127.0.0.1:38096:80", "--restart", "always", "-v", "${home.path}/site:/usr/share/nginx/html:ro")
            run("radarr", "-p", "127.0.0.1:37878:80", "--restart", "unless-stopped")
            run("vpn", "--label", "$label=yes")
            run("qbit", "--label", "$label=yes", "--network", "container:${p}vpn", "--stop-signal", "KILL", cmd = listOf("sleep", "600"))
            run("stranger")
            // (an app that was off already stays off when the rest starts again)
            run("asleep", "--label", "$label=yes"); sh("docker", "stop", "-t", "1", p + "asleep")
            // the two monitors, as their installers leave them
            val cat = File(home, "goodiecat").apply { File(this, "config").mkdirs(); File(this, "config/goodiecat.yml").writeText("x"); File(this, "docker-compose.yml").writeText("x"); File(this, "mine.txt").writeText("kept") }
            sh("docker", "tag", img, "sykino-pctest/goodiecat:t"); sh("docker", "tag", img, "sykino-pctest/goodieoffice:t")
            run("cat", "--label", "com.docker.compose.project.working_dir=${cat.path}", image = "sykino-pctest/goodiecat:t")
            run("office", "-v", "${p}office:/data", image = "sykino-pctest/goodieoffice:t")

            val linux = LinuxServerInstaller(home = home, port = 38096, unitDir = File(home, "units"), lookAtFirewall = false)
            val record = File(home, "stopped.json")
            fun pc() = LinuxThisPc(linux, record, label, drivesUnit = "sykino-pctest-none.service", service = "sykino-pctest-none.service", sees = { it.startsWith(p) })
            val server = "http://127.0.0.1:38096"
            val links = listOf(ServiceLink(Service.Radarr, "http://127.0.0.1:37878"))
            assertTrue(pc().isHere(server)); assertFalse(pc().isHere("http://192.0.2.7:8096"))
            assertEquals(PcState(6, 7, setOf(Monitor.Goodiecat, Monitor.Office)), pc().look(server, links))
            val mine = listOf("jellyfin", "radarr", "vpn", "qbit", "cat", "office").map { p + it }

            assertNull(pc().stop(server, links))
            assertTrue(mine.none(::up), "all of the server's stopped"); assertTrue(up(p + "stranger"), "anything else runs on")
            assertEquals("unless-stopped", policy(p + "jellyfin"), "Docker doesn't bring it back with the computer")
            // Sykino opened afresh: it still knows, and pressing Stop again changes nothing
            assertTrue(pc().off); assertEquals(0, pc().look(server, links).running); assertNull(pc().stop(server, links)); assertTrue(pc().off)

            assertNull(pc().start())
            assertTrue(mine.all(::up), "all of them run again"); assertFalse(up(p + "asleep"), "what was off before stays off")
            assertEquals("always", policy(p + "jellyfin")); assertEquals("unless-stopped", policy(p + "radarr")); assertFalse(pc().off)
            assertNull(pc().start(), "nothing stopped: nothing to start")

            // Jellyfin started by something else (a tray icon): it isn't off any more, and starts with the computer as before
            assertNull(pc().stop(server, links)); sh("docker", "start", p + "jellyfin")
            pc().look(server, links); assertFalse(pc().off); assertEquals("always", policy(p + "jellyfin"))
            sh("docker", "start", p + "radarr", p + "vpn", p + "cat", p + "office"); sh("docker", "start", p + "qbit")

            // one that can't start (its port is taken meanwhile) is named, and doesn't keep the rest "off"
            assertNull(pc().stop(server, links)); run("thief", "-p", "127.0.0.1:37878:80")
            val said = pc().start().orEmpty()
            assertTrue("${p}radarr" in said && "${p}jellyfin" !in said, said); assertFalse(pc().off); assertTrue(up(p + "jellyfin"))
            sh("docker", "rm", "-f", p + "thief"); sh("docker", "start", p + "radarr")

            // the monitors: gone, their settings only when asked, and never a file that isn't theirs
            fun exists(n: String) = sh("docker", "ps", "-a", "--format", "{{.Names}}").lines().contains(p + n)
            fun volume() = sh("docker", "volume", "ls", "-q").lines().contains("${p}office")
            assertNull(pc().remove(Monitor.Office, settings = false)); assertFalse(exists("office")); assertTrue(volume(), "its settings stay")
            run("office", "-v", "${p}office:/data", image = "sykino-pctest/goodieoffice:t")
            assertNull(pc().remove(Monitor.Office, settings = true)); assertFalse(exists("office")); assertFalse(volume())
            assertNull(pc().remove(Monitor.Goodiecat, settings = true)); assertFalse(exists("cat"))
            assertFalse(File(cat, "config").exists()); assertEquals("kept", File(cat, "mine.txt").readText())
            assertEquals("Goodiecat couldn't be removed.", pc().remove(Monitor.Goodiecat, settings = false), "not here any more")
            assertTrue(up(p + "stranger")); assertTrue(up(p + "radarr"))
        } finally {
            made.distinct().forEach { runCatching { sh("docker", "rm", "-f", it) } }
            runCatching { sh("docker", "volume", "rm", "${p}office") }
            runCatching { sh("docker", "rmi", "sykino-pctest/goodiecat:t", "sykino-pctest/goodieoffice:t") }
            home.deleteRecursively()
        }
        assertEquals(before, others())
    }

    /** Jellyfin as a service of this person's (the Flatpak's way), and the drives' keeper: off, not back at sign-in, on again. */
    @Test fun aServiceStopsAndComesBackWithItsKeeper() = runBlocking {
        if (System.getenv("SY_TEST_PC") == null) return@runBlocking
        val home = kotlin.io.path.createTempDirectory("sykino-pctest").toFile()
        val units = File(System.getenv("XDG_RUNTIME_DIR"), "systemd/user").apply { mkdirs() }
        val jf = "sykino-pctest-jf.service"; val keeper = "sykino-pctest-drives.service"
        fun ctl(vararg a: String) = ProcessBuilder("systemctl", "--user", *a).redirectErrorStream(true).start().let { p -> p.inputStream.bufferedReader().readText().trim().also { p.waitFor() } }
        try {
            for (u in listOf(jf, keeper)) { File(units, u).writeText("[Service]\nExecStart=/usr/bin/sleep 600\n[Install]\nWantedBy=default.target\n") }
            ctl("daemon-reload"); ctl("enable", "--now", jf, keeper)
            val linux = LinuxServerInstaller(home = home, unitName = jf, unitDir = units, lookAtFirewall = false)
            fun pc() = LinuxThisPc(linux, File(home, "stopped.json"), "app.sykino.pctest", drivesUnit = keeper, service = "sykino-pctest-none.service", sees = { false })
            assertEquals(PcState(1, 1, emptySet()), pc().look("", emptyList()))
            assertNull(pc().stop("", emptyList()))
            for (u in listOf(jf, keeper)) { assertEquals("inactive", ctl("is-active", u)); assertEquals("disabled", ctl("is-enabled", u)) }
            assertTrue(pc().off); assertEquals(0, pc().look("", emptyList()).running)
            assertNull(pc().start())
            for (u in listOf(jf, keeper)) { assertEquals("active", ctl("is-active", u)); assertEquals("enabled", ctl("is-enabled", u)) }
            assertFalse(pc().off)
        } finally {
            ctl("disable", "--now", jf, keeper); File(units, jf).delete(); File(units, keeper).delete(); ctl("daemon-reload")
            home.deleteRecursively()
        }
    }

    /** What it would stop on the PC this runs on; only looks. */
    @Test fun saysWhatIsHere() = runBlocking {
        if (System.getenv("SY_TEST_PC_LOOK") == null) return@runBlocking
        val links = listOf(Service.Seerr, Service.Radarr, Service.Sonarr, Service.Prowlarr, Service.Bazarr, Service.QBittorrent).map { ServiceLink(it, "http://127.0.0.1:${it.port}") }
        val pc = LinuxThisPc(LinuxServerInstaller())
        println("HERE ${pc.look("http://127.0.0.1:8096", links)}")
        val own = app.sykino.client.data.Discovery.homeAddresses().map { it.ip }
        println("OPEN ${pc.ports()} ${app.sykino.client.data.findMonitors(app.sykino.client.data.monitorHosts("http://localhost:8096", emptyList(), own), pc.ports())}")
        println("PHONE ${app.sykino.client.data.findMonitors(own)}")
    }

    /** Goodiecat removed from a copy of a setup someone changed (SY_TEST_GOODIECAT: its folder): its own files go, theirs stay. */
    @Test fun removesGoodiecatFromAChangedSetup() = runBlocking {
        val from = System.getenv("SY_TEST_GOODIECAT")?.let(::File) ?: return@runBlocking
        val home = kotlin.io.path.createTempDirectory("sykino-pctest").toFile()
        val cat = File(home, "goodiecat")
        val name = p + "changed"
        try {
            sh("cp", "-a", "--no-preserve=ownership", from.path, cat.path)
            val own = setOf("config", "assets", ".env", "docker-compose.yml")
            val theirs = cat.list()!!.toSet() - own
            sh("docker", "tag", "nginx:alpine", "sykino-pctest2/goodiecat:t")
            sh("docker", "run", "-d", "--name", name, "--label", "com.docker.compose.project.working_dir=${cat.path}", "-v", "${cat.path}/config:/app/config", "sykino-pctest2/goodiecat:t")
            // (it writes its state as root, into a folder of the person's)
            sh("docker", "exec", name, "sh", "-c", "rm -f /app/config/.goodiecat-state.json; echo x > /app/config/.goodiecat-state.json")
            fun pc() = LinuxThisPc(LinuxServerInstaller(home = home, unitDir = File(home, "units"), lookAtFirewall = false), File(home, "stopped.json"),
                "app.sykino.pctest", drivesUnit = "sykino-pctest-none.service", service = "sykino-pctest-none.service", sees = { it == name })
            assertNull(pc().remove(Monitor.Goodiecat, settings = true))
            assertEquals(theirs, cat.list().orEmpty().toSet())
            assertTrue(File(from, "config/goodiecat.yml").isFile, "the real one isn't touched")
        } finally {
            runCatching { sh("docker", "rm", "-f", name) }
            runCatching { sh("docker", "rmi", "sykino-pctest2/goodiecat:t") }
            home.deleteRecursively()
        }
    }
}
