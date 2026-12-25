// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.desktop

import app.sykino.client.Prefs
import app.sykino.client.data.AutoFolders
import app.sykino.client.data.AutomationSetup
import app.sykino.client.data.Board
import app.sykino.client.data.InstallWay
import app.sykino.client.data.Jellyfin
import app.sykino.client.data.NewLibrary
import app.sykino.client.data.ServerSetup
import app.sykino.client.data.Service
import app.sykino.client.data.Session
import app.sykino.client.data.SetupProgress
import app.sykino.client.data.SetupStep
import app.sykino.client.data.automationKeys
import kotlinx.coroutines.runBlocking
import java.io.File

/**
 * Run INSIDE the Windows test VM (java -cp lib\*;test-classes app.sykino.desktop.WindowsAutomationHarness <stage>), not by
 * gradle: puts Jellyfin on that Windows with Sykino's own installer, makes its owner, then sets automation up with
 * [WindowsAutomationInstaller] the way the app does. Stages: check | jellyfin | auto | extras | update | remove.
 */
object WindowsAutomationHarness {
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
        override fun step(s: SetupStep) { println("STEP $s") }
        override fun fraction(f: Float?) { f?.let { val p = (it * 100).toInt(); if (p % 10 == 0) println("  $p%") } }
        override fun log(line: String) { println("  | $line") }
    }

    private val base = File("C:\\SykinoTest")
    private val folders = AutoFolders("${base.path}\\Media\\Films", "${base.path}\\Media\\Shows", "${base.path}\\Media\\Sykino downloads")

    @JvmStatic
    fun main(args: Array<String>) = runBlocking {
        System.setOut(java.io.PrintStream(java.io.FileOutputStream(java.io.FileDescriptor.out), true, "UTF-8"))
        val server = WindowsServerInstaller()
        val installer = WindowsAutomationInstaller(server, minFreeGb = 15)
        val jellyfin = "http://127.0.0.1:8096"
        suspend fun api() = Jellyfin(Session(MemoryPrefs()).apply { setServer(jellyfin, "Test") }, "e2e").also { check(it.login("jordan", "e2e-popcorn") == null) { "login" } }
        when (args.getOrNull(0)) {
            "check" -> println("CHECK ${installer.check(folders)}\nSERVER ${server.check()}")
            "jellyfin" -> {
                File(folders.films).mkdirs(); File(folders.shows).mkdirs()
                println("INSTALL ${server.install(InstallWay.Windows, listOf(folders.films, folders.shows), true, Printed())}")
                val a = Jellyfin(Session(MemoryPrefs()), "e2e")
                println("SETUP " + ServerSetup(a, jellyfin).finish("Sykino e2e", "jordan", "e2e-popcorn",
                    listOf(NewLibrary("Movies", "movies", listOf(folders.films)), NewLibrary("Shows", "tvshows", listOf(folders.shows))), java.util.Locale.UK.toLanguageTag()) { println("STEP $it") })
            }
            "auto" -> {
                val a = api()
                val t0 = System.currentTimeMillis()
                val problem = AutomationSetup(a, installer, server).run("jordan", "e2e-popcorn", openFirewall = false, Printed(), where = folders)
                println("DONE in ${(System.currentTimeMillis() - t0) / 1000}s: ${problem ?: "all connected"}")
                val keys = a.automationKeys()
                println("KEYS ${keys?.links?.map { it.service.label }}")
                keys?.let { Board(it).health().forEach { h -> println("HEALTH ${h.link.service.label} ${h.version ?: h.problem} ${h.notes.map { n -> n.message }}") } }
            }
            "extras" -> {
                val a = api()
                println("USENET " + AutomationSetup(a, installer, server).addUsenet(app.sykino.client.data.UsenetProvider("news.example.invalid", user = "u", password = "p"), Printed()))
                println("VPN " + AutomationSetup(a, installer, server).setVpn(app.sykino.client.data.VpnSettings("mullvad", true, privateKey = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=", addresses = "10.64.0.2/32"), Printed()))
                Thread.sleep(8000)
                println("VPN OFF " + AutomationSetup(a, installer, server).setVpn(null, Printed()))
                a.automationKeys()?.let { Board(it).health().forEach { h -> println("HEALTH ${h.link.service.label} ${h.version ?: h.problem}") } }
            }
            "update" -> {
                val newer = app.sykino.client.data.AutomationStack.images + (Service.Radarr to "lscr.io/linuxserver/radarr:latest") + (Service.Sonarr to "alpine:3.20")
                val u = WindowsAutomationInstaller(server, images = newer, waitTries = 8, minFreeGb = 15)
                println("OUTDATED ${u.outdated()}")
                println("UPDATE ${u.update(Printed())}")
                println("OUTDATED AFTER ${u.outdated()}")
                api().automationKeys()?.let { Board(it).health().forEach { h -> println("HEALTH ${h.link.service.label} ${h.version ?: h.problem}") } }
            }
            "remove" -> println("REMOVE ${installer.remove(settings = true)}")
        }
        println("@@HARNESS-END")
    }
}
