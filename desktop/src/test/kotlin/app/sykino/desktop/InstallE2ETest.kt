// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.desktop

import app.sykino.client.Prefs
import app.sykino.client.data.InstallWay
import app.sykino.client.data.Jellyfin
import app.sykino.client.data.JellyfinInstall
import app.sykino.client.data.NewLibrary
import app.sykino.client.data.ServerSetup
import app.sykino.client.data.Session
import app.sykino.client.data.SetupProgress
import app.sykino.client.data.SetupStep
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Really puts Jellyfin on this PC, both ways, then sets it up and checks it can see the films (and only
 * those). Only with JB_INSTALL_E2E=<a scratch folder>, which must hold media/My Films and media/Kids TV.
 * Kept apart from the real thing: its own Flatpak install and home, its own service and container
 * names, other ports, and the firewall left alone (so no password is asked).
 */
class InstallE2ETest {
    private val scratch = System.getenv("JB_INSTALL_E2E")?.let(::File)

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

    /** Prints what the checklist would show, and keeps the steps seen. */
    private class Printed : SetupProgress {
        val steps = mutableListOf<SetupStep>()
        var last = -1
        override fun step(s: SetupStep) { steps += s; println("STEP $s") }
        override fun fraction(f: Float?) { val p = ((f ?: 0f) * 100).toInt(); if (p / 20 != last / 20) { last = p; println("  $p%") } }
        override fun log(line: String) { println("  | $line") }
    }

    /** Jellyfin listens on [port] from its first start, so it never meets the real one on 8096. */
    private fun network(dir: File, port: Int) {
        dir.mkdirs()
        File(dir, "network.xml").writeText("""<?xml version="1.0" encoding="utf-8"?>
            <NetworkConfiguration xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance" xmlns:xsd="http://www.w3.org/2001/XMLSchema">
              <InternalHttpPort>$port</InternalHttpPort><PublicHttpPort>$port</PublicHttpPort><AutoDiscovery>false</AutoDiscovery>
            </NetworkConfiguration>""".trimIndent())
    }

    private suspend fun setUpAndWatch(installer: LinuxServerInstaller, way: InstallWay, media: File) {
        val films = File(media, "My Films").path
        val kids = File(media, "Kids TV").path
        val check = installer.check()
        println("CHECK $check")
        assertTrue(way in check.ways, "$way can be done here")
        assertTrue(way !in check.password, "nothing here needs the computer's password")
        val progress = Printed()
        val t0 = System.currentTimeMillis()
        assertNull(installer.install(way, listOf(films, kids), openFirewall = false, progress), "installed")
        println("INSTALLED in ${(System.currentTimeMillis() - t0) / 1000}s")
        assertTrue(SetupStep.Download in progress.steps && SetupStep.Start in progress.steps)

        val api = Jellyfin(Session(MemoryPrefs()), "e2e")
        val setup = ServerSetup(api, installer.address)
        // the films' folder above them shows only what was given, nothing else beside it
        assertEquals(setOf("Kids TV", "My Films"), setup.folders(media.path).map { it.name }.toSet())
        assertNull(setup.finish("Sykino e2e", "jordan", "e2e-popcorn",
            listOf(NewLibrary("Movies", "movies", listOf(films)), NewLibrary("Kids TV", "tvshows", listOf(kids))), java.util.Locale.UK.toLanguageTag()) { println("STEP $it") })
        assertTrue(api.session.signedIn && api.session.isAdmin)
        // the scan finds the films and episodes in the folders it was given
        var found = 0
        for (i in 1..60) {
            found = runCatching {
                val c = java.net.URI(installer.address + "/Items?Recursive=true&IncludeItemTypes=Movie,Episode&Limit=0").toURL().openConnection()
                c.setRequestProperty("Authorization", api.authHeader())
                app.sykino.json.JSONObject(c.getInputStream().bufferedReader().readText()).optInt("TotalRecordCount")
            }.getOrDefault(0)
            if (found >= 5) break
            delay(2000)
        }
        println("FOUND $found films and episodes")
        assertTrue(found >= 5, "2 films and 3 episodes, found $found")
    }

    /** What the setup would offer on this PC, as it is (only looks, changes nothing). */
    @Test
    fun lookAtThisPc(): Unit = runBlocking {
        scratch ?: return@runBlocking
        val check = LinuxServerInstaller().check()
        println("THIS PC ways=${check.ways} password=${check.password} portTaken=${check.portTaken} homeNetworks=${check.homeNetworks}")
        check.firewall.forEach { println("FIREWALL sudo $it") }
        println("OWNER ${LinuxServerInstaller().ownerName()}")
    }

    @Test
    fun flatpak(): Unit = runBlocking {
        val dir = scratch ?: return@runBlocking
        val home = File(dir, "e2e-flatpak-home").apply { deleteRecursively(); mkdirs() }
        val installs = File(dir, "e2e-flatpak").apply { deleteRecursively(); mkdirs() }
        network(File(home, ".var/app/${JellyfinInstall.FLATPAK_ID}/config/jellyfin"), 18098)
        val unit = "sykino-e2e-jellyfin.service"
        val installer = LinuxServerInstaller(home = home, port = 18098, flatpakEnv = mapOf("FLATPAK_USER_DIR" to installs.path, "HOME" to home.path),
            unitName = unit, unitDir = File(System.getProperty("user.home"), ".config/systemd/user"), dockerDir = File(dir, "e2e-unused"),
            containerNames = listOf("jb-e2e-unused"), lookAtFirewall = false)
        try {
            setUpAndWatch(installer, InstallWay.Flatpak, File(dir, "media"))
            // it comes back after a restart, without the app
            assertEquals(0, ProcessBuilder("systemctl", "--user", "restart", unit).inheritIO().start().waitFor())
            var back = false
            for (i in 1..60) { if (Jellyfin(Session(MemoryPrefs()), "e2e").probe(installer.address)?.setUp == true) { back = true; break }; delay(1000) }
            assertTrue(back, "answers again after the service restarts")
        } finally {
            ProcessBuilder("systemctl", "--user", "disable", "--now", unit).inheritIO().start().waitFor()
            File(System.getProperty("user.home"), ".config/systemd/user/$unit").delete()
            ProcessBuilder("systemctl", "--user", "daemon-reload").start().waitFor()
        }
    }

    @Test
    fun docker(): Unit = runBlocking {
        val dir = scratch ?: return@runBlocking
        if (System.getenv("JB_INSTALL_E2E_DOCKER") == null) return@runBlocking
        val docker = File(dir, "e2e-docker").apply { deleteRecursively(); mkdirs() }
        network(File(docker, "config"), 18099)
        val installer = LinuxServerInstaller(home = File(dir, "e2e-docker-home"), port = 18099, dockerDir = docker,
            containerNames = listOf("jb-e2e-jellyfin"), lookAtFirewall = false)
        try {
            setUpAndWatch(installer, InstallWay.OwnDocker, File(dir, "media"))
        } finally {
            ProcessBuilder("docker", "rm", "-f", "jb-e2e-jellyfin").inheritIO().start().waitFor()
        }
    }
}
