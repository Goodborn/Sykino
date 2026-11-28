// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import app.sykino.client.data.AutoMatch
import app.sykino.client.data.FilmName
import app.sykino.client.data.FilmName.Guess
import app.sykino.client.data.FilmPick
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Film names read from release-style file and folder names, and the right film picked from what the databases say. */
class FilmNameTest {
    private fun first(raw: String) = FilmName.clean(raw)

    @Test
    fun releaseFolderAndFileNames() {
        val lotr = "The Lord of the Rings"
        assertEquals(Guess("$lotr The Fellowship of the Ring", 2001),
            first("The Lord of the Rings The Fellowship of the Ring Extended 2001 UHD BluRay 2160p DV HEVC TrueHD Atmos 7.1 x265-E"))
        assertEquals(Guess("$lotr: The Fellowship of the Ring", 2001), first("The Lord of the Rings- The Fellowship of the Ring Extended 4K 2001.mkv"))
        assertEquals(Guess("$lotr: The Two Towers", 2002), first("The Lord of the Rings- The Two Towers Extended 4K 2002.mkv"))
        assertEquals(Guess("$lotr The Return of the King", 2003),
            first("The Lord of the Rings The Return of the King Extended 4K 2003 UHD BluRay 2160p DV HEVC TrueHD Atmos 7.1 x265-E"))
        assertEquals(Guess("The Hobbit: An Unexpected Journey", 2012), first("The Hobbit- An Unexpected Journey (2012) Extended Cut DV.mkv"))
        assertEquals(Guess("The Hobbit: The Desolation of Smaug", 2013),
            first("The Hobbit- The Desolation of Smaug 2013 Extended Cut UHD BluRay 2160p DV HEVC TrueHD Atmos 7.1 x265-E"))
        assertEquals(Guess("The Matrix", 1999), first("The.Matrix.1999.REMASTERED.2160p.UHD.BluRay.x265-TERMINAL.mkv"))
        assertEquals(Guess("2001 A Space Odyssey", 1968), first("2001.A.Space.Odyssey.1968.1080p.BluRay.x264-GRP"))
        assertEquals(Guess("Spider-Man No Way Home", 2021), first("Spider-Man No Way Home (2021) [1080p] [YTS.MX].mp4"))
        assertEquals(Guess("Uncut Gems", 2019), first("Uncut.Gems.2019.1080p.WEB-DL.DDP5.1.H264"))
        assertEquals(Guess("1917", null), first("1917.mkv"))
        assertEquals(Guess("1917", 2019), first("1917 (2019).mkv"))
        assertEquals(Guess("Alien: Covenant", 2017), first("Alien - Covenant (2017)"))
        assertEquals(Guess("Mr. Smith Goes to Washington", 1939), first("Mr. Smith Goes to Washington (1939)"))
    }

    @Test
    fun yearThatIsPartOfTheTitle() {
        val g = FilmName.guesses("Blade Runner 2049.mkv")
        assertTrue(Guess("Blade Runner", 2049) in g)
        assertTrue(Guess("Blade Runner 2049", null) in g)
        assertEquals(Guess("Blade Runner 2049", 2017), first("Blade Runner 2049 (2017) 2160p"))
    }

    @Test
    fun messyOrNot() {
        assertTrue(FilmName.messy("The Lord of the Rings The Return of the King Extended 4K 2003 UHD BluRay 2160p DV HEVC TrueHD Atmos 7.1 x265-E"))
        assertTrue(FilmName.messy("The.Matrix.1999"))
        assertFalse(FilmName.messy("The Hobbit: An Unexpected Journey"))
        assertFalse(FilmName.messy("Mr. Smith Goes to Washington"))
        assertFalse(FilmName.messy("2001: A Space Odyssey"))
    }

    @Test
    fun pathGivesFileAndFolder() {
        val g = AutoMatch.guessesFor("/movies/Pack (6 Movies)/The Lord of the Rings The Two Towers Extended 4K 2002 UHD BluRay 2160p DV HEVC TrueHD Atmos 7.1 x265-E/" +
            "The Lord of the Rings- The Two Towers Extended 4K 2002.mkv", "whatever", series = false)
        assertEquals(Guess("The Lord of the Rings: The Two Towers", 2002), g.first())
        assertTrue(Guess("The Lord of the Rings The Two Towers", 2002) in g)
    }

    private data class R(val name: String, val year: Int?, val tmdb: Boolean)
    private fun best(g: Guess, vararg r: R) = FilmPick.best(g, r.toList(), { it.name }, { it.year }, { it.tmdb })?.first

    @Test
    fun picksTheFilmNotItsExtras() {
        // what TMDb and OMDb answered for these names (through Jellyfin's RemoteSearch, 2026-11-28)
        val tt = Guess("The Lord of the Rings: The Two Towers", 2002)
        assertEquals("The Lord of the Rings: The Two Towers", best(tt,
            R("The Lord of the Rings: The Two Towers", 2002, true),
            R("The Lord of the Rings: The Two Towers", 2002, false),
            R("On the Set: The Lord of the Rings: The Two Towers", 2002, false),
            R("The Lord of the Rings: The Two Towers - Special Extended Edition Scenes", 2003, false))?.name)
        // the extras alone are never put on the film
        assertNull(best(tt, R("The Lord of the Rings: The Two Towers - Special Extended Edition Scenes", 2003, false), R("The Making of The Two Towers", 2006, true)))
        val fotr = Guess("The Lord of the Rings The Fellowship of the Ring", 2001)
        assertEquals(true, best(fotr, R("Beyond the Movie: The Fellowship of the Ring", 2001, true),
            R("The Lord of the Rings: The Fellowship of the Ring", 2001, true))?.name?.startsWith("The Lord"))
        // a same-name film from another year loses to the title with the number in it
        val br = FilmName.guesses("Blade Runner 2049.mkv")
        val answers = listOf(R("Blade Runner", 1982, true), R("Blade Runner 2049", 2017, true))
        val pick = br.mapNotNull { g -> FilmPick.best(g, answers, { it.name }, { it.year }, { it.tmdb }) }.maxBy { it.second }.first
        assertEquals("Blade Runner 2049", pick.name)
        // nothing close: left alone
        assertNull(best(Guess("Our holiday 2019", null), R("Holiday", 2006, true)))
    }
}
