// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import app.sykino.client.data.AutomationStack
import app.sykino.client.data.JellyfinInstall
import app.sykino.client.data.AutomationUnfinished
import app.sykino.client.data.Service
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Automation stopped in the middle (the PC switched off, Sykino closed, no internet): nothing lost, and it's found again. */
class AutomationCutShortTest {
    private val dir = Files.createTempDirectory("cut-short").toFile()
    private val boxes = File(dir, "boxes").apply { mkdirs() }

    @AfterTest fun tidy() { dir.deleteRecursively() }

    /** A Docker of files: each container is a file named after it, holding "image state". */
    private fun sh(script: String, pullFails: String = "-", runFails: String = "-"): Pair<Int, String> {
        val bin = File(dir, "bin").apply { mkdirs() }
        File(bin, "sleep").apply { writeText("#!/bin/sh\n"); setExecutable(true) }
        File(bin, "docker").apply {
            writeText("""
                #!/bin/sh
                cd '${boxes.path}'
                case "${'$'}1" in
                  inspect) [ -f "${'$'}2" ] ;;
                  image) false ;;
                  pull) case "${'$'}2" in $pullFails) false ;; esac ;;
                  rename) [ -f "${'$'}2" ] && [ ! -f "${'$'}3" ] && mv "${'$'}2" "${'$'}3" ;;
                  stop) sed -i 's/ .*/ stopped/' "${'$'}2" ;;
                  start) sed -i 's/ .*/ running/' "${'$'}2" ;;
                  rm) rm "${'$'}3" ;;
                  run) case "${'$'}3" in $runFails) false ;; *) [ ! -f "${'$'}3" ] && echo "${'$'}4 running" > "${'$'}3" ;; esac ;;
                esac
            """.trimIndent())
            setExecutable(true)
        }
        val p = ProcessBuilder("/bin/sh", "-c", script).redirectErrorStream(true)
            .apply { environment()["PATH"] = bin.path + ":" + System.getenv("PATH") }.start()
        val out = p.inputStream.bufferedReader().readText()
        assertTrue(p.waitFor(20, TimeUnit.SECONDS))
        return p.exitValue() to out
    }

    private val radarr = AutomationStack.container(Service.Radarr)
    private val sonarr = AutomationStack.container(Service.Sonarr)
    private val runs = listOf(Service.Radarr, Service.Sonarr).associateWith { listOf("docker", "run", "--name", AutomationStack.container(it), "${it.name}:new") }
        // (the stub reads the name third and the image fourth)
        .mapValues { (_, w) -> listOf(w[0], w[1], "-d", w[3], w[4]) }
    private fun have(vararg b: Pair<String, String>) { boxes.listFiles()?.forEach { it.delete() }; b.forEach { (n, s) -> File(boxes, n).writeText("$s\n") } }
    private fun now() = boxes.listFiles().orEmpty().associate { it.name to it.readText().trim() }

    @Test fun anUpdateThatCantDownloadChangesNothing() {
        have(radarr to "old running", sonarr to "old running")
        // the second download fails: the first app isn't swapped either
        assertTrue(sh(AutomationStack.updateScript(runs), pullFails = "Sonarr:*").first != 0)
        assertEquals(mapOf(radarr to "old running", sonarr to "old running"), now())
    }

    @Test fun anUpdateKeepsTheOldOnesAsideUntilTheyreChecked() {
        have(radarr to "old running", sonarr to "old running")
        assertEquals(0, sh(AutomationStack.updateScript(runs)).first)
        assertEquals(mapOf(radarr to "Radarr:new running", "$radarr-old" to "old stopped", sonarr to "Sonarr:new running", "$sonarr-old" to "old stopped"), now())
    }

    @Test fun oneThatWontStartDoesntStopTheOthers() {
        have(radarr to "old running", sonarr to "old running")
        val (code, said) = sh(AutomationStack.updateScript(runs), runFails = radarr)
        assertEquals(0, code)
        assertTrue(AutomationStack.NOT_STARTED + "Radarr" in said && AutomationStack.NOT_STARTED + "Sonarr" !in said, said)
        assertEquals("Sonarr:new running", now()[sonarr])
        sh(AutomationStack.rollBack(Service.Radarr) + AutomationStack.tidy(Service.Sonarr))
        assertEquals(mapOf(radarr to "old running", sonarr to "Sonarr:new running"), now())
    }

    @Test fun anUpdateCutShortIsPutRight() {
        // between setting the old one aside and starting the new one; and with a new one nobody checked
        for (left in listOf(mapOf("$radarr-old" to "old stopped"), mapOf("$radarr-old" to "old stopped", radarr to "broken running"))) {
            have(*left.toList().toTypedArray())
            sh(AutomationStack.mend(Service.Radarr))
            assertEquals(mapOf(radarr to "old running"), now())
        }
        // and the next update goes through from there
        have("$radarr-old" to "old stopped", sonarr to "old running")
        assertEquals(0, sh(AutomationStack.updateScript(runs)).first)
        assertEquals("Radarr:new running", now()[radarr])
        assertEquals("old stopped", now()["$radarr-old"])
        // nothing to put right: nothing touched
        have(radarr to "old stopped")
        sh(AutomationStack.mend(Service.Radarr))
        assertEquals(mapOf(radarr to "old stopped"), now())
    }

    @Test fun aDownloadWaitsForTheInternetAndCarriesOn() {
        // gone for the first six goes, then back
        val said = File(dir, "goes")
        val script = AutomationStack.updateScript(mapOf(Service.Radarr to runs.getValue(Service.Radarr)))
        fun go(back: Int, error: String): Pair<Int, String> {
            said.writeText("")
            have(radarr to "old running")
            return sh("docker() { if [ \"${'$'}1\" = pull ]; then echo go >> '${said.path}'; [ ${'$'}(wc -l < '${said.path}') -gt $back ] || { echo '$error' >&2; return 1; }; else command docker \"${'$'}@\"; fi; }\n$script")
        }
        val (code, out) = go(6, "dial tcp 1.2.3.4:443: connect: connection refused")
        assertEquals(0, code, out)
        assertEquals(7, said.readLines().size)
        assertEquals(4, out.lines().count { it == app.sykino.client.data.JellyfinInstall.WAITING })
        assertEquals("Radarr:new running", now()[radarr])
        // something else wrong: no waiting
        assertTrue(go(99, "manifest unknown").first != 0)
        assertEquals(3, said.readLines().size)
        assertEquals(mapOf(radarr to "old running"), now())
    }

    @Test fun theSameOutsideAScript() = kotlinx.coroutines.runBlocking<Unit> {
        suspend fun goes(back: Int, error: String): Pair<Boolean, Int> {
            var n = 0
            return app.sykino.client.data.JellyfinInstall.patiently({}, wait = {}) { (++n > back) to error } to n
        }
        assertEquals(true to 7, goes(6, "error: Could not resolve host: dl.flathub.org"))
        assertEquals(false to 3, goes(99, "No space left on device"))
        assertEquals(false to app.sykino.client.data.JellyfinInstall.WAITS, goes(999, "dial tcp: lookup ghcr.io: no such host"))
    }

    private class Kept : Prefs {
        val m = mutableMapOf<String, Any?>()
        override fun getString(key: String, def: String?) = m[key] as String? ?: def
        override fun putString(key: String, value: String?) { if (value == null) m.remove(key) else m[key] = value }
        override fun getBoolean(key: String, def: Boolean) = m[key] as Boolean? ?: def
        override fun putBoolean(key: String, value: Boolean) { m[key] = value }
        override fun getInt(key: String, def: Int) = m[key] as Int? ?: def
        override fun putInt(key: String, value: Int) { m[key] = value }
        override fun getStringSet(key: String) = emptySet<String>()
        override fun putStringSet(key: String, value: Set<String>) {}
    }

    @Test fun oneThatStoppedHalfwayIsComeBackToUntilItsLeft() {
        val kept = Kept()
        assertFalse(AutomationUnfinished(kept).comeBack("s1"))
        AutomationUnfinished(kept).begin("s1", hideUnfinished = false, subtitles = listOf("de", "en"))
        // Sykino opens again: another server's owner isn't sent there, this one's is, each time until they leave it
        val u = AutomationUnfinished(kept)
        assertFalse(u.comeBack("s2")); assertFalse(u.on(""))
        assertTrue(u.comeBack("s1")); assertTrue(AutomationUnfinished(kept).comeBack("s1"))
        u.left(); assertFalse(AutomationUnfinished(kept).comeBack("s1"))
        // still offered, with what was picked
        assertTrue(u.on("s1")); assertEquals(false, u.hideUnfinished); assertEquals(listOf("de", "en"), u.subtitles)
        // another go that stops brings it back once more
        u.begin("s1"); assertTrue(u.comeBack("s1"))
        u.done(); assertFalse(u.on("s1")); assertNull(u.server)
    }

    @Test
    fun roomTakenByItsOwnDownloadsDoesntStopItGoingOn() {
        val room = AutomationStack::roomShort
        assertEquals(null, room(51, 50, 51, false, 0))
        // the apps went in, then the power went: 47 GB are left
        assertEquals("It needs at least 50 GB free on your films' drive (47 GB now).", room(47, 50, 47, false, 0))
        assertEquals(null, room(47, 50, 3, true, 0))
        assertEquals("It needs at least 40 GB free on your films' drive (9 GB now).", room(9, 50, 9, true, 0))
        // films on a big drive of their own, the PC's own one full
        assertEquals("It needs at least 6 GB free on this PC's own drive (2 GB now).", room(900, 50, 2, false, 0))
        assertEquals("It needs at least 14 GB free on this PC's own drive (9 GB now).", room(900, 50, 9, false, 8))
        assertEquals(null, room(null, 50, null, false, 0))
    }

    /** On a full disk there's no room to keep what Docker said in a file: it's told all the same. */
    @Test fun aFullDiskIsSaidEvenWithNowhereToWrite() {
        val bin = File(dir, "bin").apply { mkdirs() }
        File(bin, "sleep").apply { writeText("#!/bin/sh\n"); setExecutable(true) }
        File(bin, "mktemp").apply { writeText("#!/bin/sh\nexit 1\n"); setExecutable(true) }
        File(bin, "docker").apply {
            writeText("#!/bin/sh\n[ \"${'$'}1\" = pull ] || exit 1\necho 'a1: Downloading'\necho 'write /x: no space left on device' >&2\nexit 1\n"); setExecutable(true)
        }
        val p = ProcessBuilder("/bin/sh", "-c", "set -e\n${JellyfinInstall.PULL}\npull a:1\necho went on").redirectErrorStream(true)
            .apply { environment()["PATH"] = bin.path + ":" + System.getenv("PATH") }.start()
        val out = p.inputStream.bufferedReader().readText()
        assertTrue(p.waitFor(20, TimeUnit.SECONDS))
        assertTrue(p.exitValue() != 0 && "went on" !in out, out)
        // the progress still comes through as it goes, and the reason with it
        assertEquals(3, out.lines().count { it == "a1: Downloading" }, out)
        assertEquals(3, out.lines().count { "no space left" in it }, out)
    }
}
