// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import app.sykino.client.data.JellyfinInstall
import app.sykino.client.data.ServerFolder
import app.sykino.client.ui.crumbs
import app.sykino.client.ui.sizeWords
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Jellyfin let into films folders and drives: what it's given, what counts as let in, and the drives keeper. */
class FolderAccessTest {

    @Test fun aDriveIsGivenByTheDrivesPlace() {
        assertEquals(listOf("/run/media", "/home/mia/Videos", "/media"),
            JellyfinInstall.shareRoots(listOf("/run/media/mia/BACKUP/Films", "/run/media/mia/X/TV", "/home/mia/Videos", "/home/mia/Videos/Kids", "/media/mia/USB/a")))
        assertEquals("/mnt/data/Films", JellyfinInstall.shareRoot("/mnt/data/Films/"))
        assertTrue(JellyfinInstall.onDrive("/run/media/mia/B/x"))
        assertFalse(JellyfinInstall.onDrive("/run/mediaX/b"))
    }

    @Test fun flatpakPermissions() {
        val xdg = { _: String -> "/home/mia/Videos" }
        assertTrue(JellyfinInstall.flatpakCovers(listOf("xdg-videos:ro", "/run/media:ro"), "/run/media/mia/B/Films", "/home/mia", xdg))
        assertTrue(JellyfinInstall.flatpakCovers(listOf("xdg-videos:ro"), "/home/mia/Videos/Films", "/home/mia", xdg))
        assertFalse(JellyfinInstall.flatpakCovers(listOf("xdg-videos:ro"), "/home/mia/Films", "/home/mia", xdg))
        assertTrue(JellyfinInstall.flatpakCovers(listOf("~/Films:ro"), "/home/mia/Films/A", "/home/mia", xdg))
        assertTrue(JellyfinInstall.flatpakCovers(listOf("/mnt/a\\:b:ro"), "/mnt/a:b/x", "/home/mia", xdg))
        assertFalse(JellyfinInstall.flatpakCovers(listOf("!home", "/mnt/films"), "/mnt/filmsX", "/home/mia", xdg))
        assertTrue(JellyfinInstall.flatpakCovers(listOf("host"), "/srv/x", "/home/mia", xdg))
    }

    @Test fun dockerGivesTheDrivesPlaceSoLaterDrivesShowUp() {
        val run = JellyfinInstall.dockerRun(JellyfinInstall.DockerJob(listOf("/run/media/mia/B/Films", "/home/mia/Films"), "/c", 1000, 1000, "UTC"))
        assertTrue("'/run/media:/run/media:ro,rslave'" in run, run.toString())
        assertTrue(run.any { "source=/home/mia/Films" in it && "bind-propagation" !in it }, run.toString())
        // rootless Docker can't make the place, so it's mounted as it is
        val rootless = JellyfinInstall.dockerRun(JellyfinInstall.DockerJob(listOf("/run/media/mia/B/Films"), "/c", 1000, 1000, "UTC", rootless = true))
        assertTrue(rootless.any { "source=/run/media" in it && "bind-propagation=rslave" in it }, rootless.toString())
    }

    @Test fun composeFileGetsTheFolder() {
        val compose = """
            |services:
            |  jellyfin:
            |    image: jellyfin/jellyfin
            |    volumes:
            |      - ./config:/config
            |      - /data/films:/films:ro
            |    restart: unless-stopped
            |  other:
            |    image: x
            |    volumes:
            |      - /x:/x
            |""".trimMargin()
        val line = JellyfinInstall.composeVolume("/run/media", "/run/media")
        val out = JellyfinInstall.composeWithVolume(compose, "jellyfin", line)!!
        assertEquals("      - \"/run/media:/run/media:ro\"", out.lines()[6])
        assertEquals("    restart: unless-stopped", out.lines()[7])
        assertEquals(compose.lines().size + 1, out.lines().size)
        // no volumes list, or no such service: left to the person
        assertNull(JellyfinInstall.composeWithVolume("services:\n  jellyfin:\n    image: j\n", "jellyfin", line))
        assertNull(JellyfinInstall.composeWithVolume(compose, "nope", line))
    }

    @Test fun pathSteps() {
        val places = listOf(ServerFolder("Home", "/home/mia"), ServerFolder("BACKUP", "/run/media/mia/BACKUP", true))
        assertEquals(listOf("BACKUP" to "/run/media/mia/BACKUP", "Films" to "/run/media/mia/BACKUP/Films", "Pixar" to "/run/media/mia/BACKUP/Films/Pixar"),
            crumbs("/run/media/mia/BACKUP/Films/Pixar", places))
        assertEquals(listOf("Computer" to "/", "srv" to "/srv"), crumbs("/srv", places))
        assertEquals(listOf("D:" to "D:\\", "Films" to "D:\\Films"), crumbs("D:\\Films", listOf(ServerFolder("D:", "D:\\", true))))
        assertEquals("1.8 TB", sizeWords(1_800_000_000_000L))
        assertEquals("500 GB", sizeWords(500_107_862_016L))
    }

    /** The keeper, really run: a films folder that goes away and comes back makes it act, once. */
    @Test fun drivesKeeperActsWhenAFolderComesBack() {
        val dir = Files.createTempDirectory("keeper").toFile()
        try {
            val films = File(dir, "BACKUP/Films").apply { mkdirs() }
            val log = File(dir, "log")
            val list = File(dir, "list").apply { writeText("not-a-real-uuid\t${films.path}\n") }
            val script = File(dir, "k.sh").apply { writeText(JellyfinInstall.drivesScript(list.path, "echo \"back \$f\" >> ${JellyfinInstall.quote(log.path)}").replace("sleep 10", "sleep 0.3")) }
            assertEquals(0, ProcessBuilder("sh", "-n", script.path).start().waitFor())
            val p = ProcessBuilder("sh", script.path).redirectErrorStream(true).start()
            try {
                Thread.sleep(800)
                assertFalse(log.exists(), "nothing at the start")
                films.parentFile.renameTo(File(dir, "gone"))
                Thread.sleep(800)
                File(dir, "gone").renameTo(films.parentFile)
                Thread.sleep(1000)
                assertEquals(listOf("back ${films.path}"), log.readLines())
            } finally { p.destroy(); p.waitFor(2, TimeUnit.SECONDS) }
        } finally { dir.deleteRecursively() }
    }
}

class ProfileNameTest {
    /** What Jellyfin 12 itself takes and refuses (tried on a real one). */
    @kotlin.test.Test
    fun namesJellyfinTakes() {
        for (n in listOf("Mia", "O'Brien", "Jürgen Ñ", "山田", "x@y.nl", "a+b_c-d.e", "Ali\u0301")) kotlin.test.assertNull(app.sykino.client.data.nameProblem(n), n)
        for (n in listOf("Mia/Tom", "Mia \uD83D\uDE42", "Mia (home)", "M:ia", "a&b", "a,b", "a!b")) kotlin.test.assertNotNull(app.sykino.client.data.nameProblem(n), n)
    }
}
