// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import app.sykino.client.data.LocalFolders
import app.sykino.client.data.SetupStep
import app.sykino.client.ui.PickedFolder
import app.sykino.client.ui.SetupWork
import app.sykino.client.ui.librariesOf
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LocalFoldersTest {
    private fun tree(): Pair<File, File> {
        val root = Files.createTempDirectory("jb-folders").toFile()
        val home = File(root, "home/mia")
        fun film(path: String) = File(home, path).apply { parentFile.mkdirs(); writeText("x") }
        film("Videos/Movies/Up (2009)/Up (2009).mkv")
        film("Videos/Movies/Coco (2017).mp4")
        film("Videos/Movies/Coco (2017).srt")
        film("Videos/Cartoons/Bluey/Season 1/Bluey - The Magic Xylophone.mkv")
        film("Videos/Cartoons/Bluey/Season 1/Bluey - Hospital.mkv")
        film("Videos/Holiday/notes.txt")
        film("Videos/.hidden/Secret.mkv")
        // a USB disk
        val usb = File(root, "run/media/mia/BACKUP")
        File(usb, "Media/Films/Dune (2021).mkv").apply { parentFile.mkdirs(); writeText("x") }
        File(usb, "Media/Series/Dark/S01E01.mkv").apply { parentFile.mkdirs(); writeText("x") }
        File(usb, "Photos/a.jpg").apply { parentFile.mkdirs(); writeText("x") }
        return root to home
    }

    @Test
    fun findsTheFilmsAndShowsAlreadyHere(): Unit = runBlocking {
        val (root, home) = tree()
        val folders = LocalFolders(home, "mia", listOf(File(root, "run/media/mia")))
        val found = folders.suggested().associate { (f, look) -> f.path.removePrefix(root.path) to look }
        // the precise folders, not ~/Videos around them; nothing without videos; hidden folders skipped
        assertEquals(setOf("/home/mia/Videos/Movies", "/home/mia/Videos/Cartoons", "/run/media/mia/BACKUP/Media/Films", "/run/media/mia/BACKUP/Media/Series"),
            found.keys)
        assertEquals(2, found["/home/mia/Videos/Movies"]!!.videos)
        assertFalse(found["/home/mia/Videos/Movies"]!!.shows)
        assertTrue(found["/home/mia/Videos/Cartoons"]!!.shows, "episodes in a Season folder")
        assertTrue(found["/run/media/mia/BACKUP/Media/Series"]!!.shows, "S01E01")
        // places: home first, then the drive by its name
        val places = folders.places()
        assertEquals("Home", places.first().name)
        assertTrue(places.any { it.drive && it.name == "BACKUP" })
        assertEquals(listOf("Cartoons", "Holiday", "Movies"), folders.list(File(home, "Videos").path).map { it.name })
        root.deleteRecursively()
    }

    /** A French PC: Videos is "Vidéos" (from user-dirs.dirs), and films in "Films" and shows in "Séries" are found. */
    @Test
    fun theVideosFolderInThePcsLanguage(): Unit = runBlocking {
        val root = kotlin.io.path.createTempDirectory("sykino-fr").toFile()
        val home = File(root, "home/zoe")
        File(home, ".config").mkdirs()
        File(home, ".config/user-dirs.dirs").writeText("XDG_DESKTOP_DIR=\"\$HOME/Bureau\"\nXDG_VIDEOS_DIR=\"\$HOME/Vidéos\"\n")
        File(home, "Vidéos/Films/Amélie (2001).mkv").apply { parentFile.mkdirs(); writeText("x") }
        File(home, "Séries/Lupin/S01E01.mkv").apply { parentFile.mkdirs(); writeText("x") }
        val folders = LocalFolders(home, "zoe", emptyList())
        assertEquals(File(home, "Vidéos").path, folders.places().first { it.name == "Videos" }.path)
        val found = folders.suggested().map { it.first.path.removePrefix(home.path) }.toSet()
        assertTrue("/Vidéos/Films" in found, "$found")
        assertTrue(LocalFolders.mediaName("Séries") && LocalFolders.mediaName("Películas") && LocalFolders.mediaName("Фильмы"))
        root.deleteRecursively()
    }

    @Test
    fun namesAndKinds() {
        val home = File("/home/mia")
        assertEquals("tvshows", LocalFolders.kindOf("TV Shows", null))
        assertEquals("tvshows", LocalFolders.kindOf("Cartoons", app.sykino.client.data.FolderLook(4, shows = true)))
        assertEquals("movies", LocalFolders.kindOf("Films", app.sykino.client.data.FolderLook(4, shows = false)))
        assertEquals("Movies", LocalFolders.libraryName(File("/home/mia/Videos"), "movies", home), "a vague folder gets a plain name")
        assertEquals("TV Shows", LocalFolders.libraryName(File("/run/media/mia/BACKUP"), "tvshows", home))
        assertEquals("Kids' films", LocalFolders.libraryName(File("/home/mia/Videos/Kids' films"), "movies", home))
    }

    @Test
    fun foldersBecomeLibraries() {
        val libs = librariesOf(listOf(
            PickedFolder("/home/mia/Videos/Movies", "Movies", "movies"),
            PickedFolder("/mnt/usb/Movies", "Movies", "movies"),
            PickedFolder("/mnt/usb/Kids", "Kids", "movies"),
            PickedFolder("/mnt/usb/Kids TV", "Kids", "tvshows"),
            PickedFolder("/mnt/usb/blank", " ", "movies"),
        ))
        // one Movies with both folders; the shows called Kids too are told apart; a nameless one is left out
        assertEquals(listOf("/home/mia/Videos/Movies", "/mnt/usb/Movies"), libs.first { it.name == "Movies" }.paths)
        assertEquals(setOf("Movies", "Kids", "Kids (TV)"), libs.map { it.name }.toSet())
    }

    @Test
    fun theRingCountsTheDownloadMost() {
        val w = SetupWork { it() }
        w.reset(listOf(SetupStep.Prepare, SetupStep.Download, SetupStep.Start, SetupStep.Owner, SetupStep.Films))
        assertEquals(0f, w.overall(0f))
        w.step(SetupStep.Download); w.fraction(0.5f)
        assertEquals(0.35f, w.overall(0f), 0.0001f)
        // never backwards within a step
        w.fraction(0.2f)
        assertEquals(0.5f, w.fraction)
        // a step it didn't expect (the PC asked for its password after all) joins the list in its place
        val v = SetupWork { it() }
        v.reset(listOf(SetupStep.Download, SetupStep.Start))
        v.step(SetupStep.Prepare)
        assertEquals(listOf(SetupStep.Prepare, SetupStep.Download, SetupStep.Start), v.steps)
        assertEquals(SetupStep.Prepare, v.current)
    }
}
