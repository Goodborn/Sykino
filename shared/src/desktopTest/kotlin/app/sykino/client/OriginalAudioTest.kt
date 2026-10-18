// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import app.sykino.client.data.Stream
import app.sykino.client.data.languageCode
import app.sykino.client.data.originLanguages
import app.sykino.client.data.originalAudioStream
import kotlin.test.Test
import kotlin.test.assertEquals

class OriginalAudioTest {
    private fun a(i: Int, lang: String?, title: String = "", default: Boolean = false) = Stream(i, "Audio", title, lang, "ac3", isDefault = default)

    @Test
    fun languageCodesAgree() {
        assertEquals("en", languageCode("eng"))
        assertEquals("de", languageCode("ger"))
        assertEquals("de", languageCode("deu"))
        assertEquals("fr", languageCode("fre"))
        assertEquals("ja", languageCode("jpn"))
        assertEquals("pt", languageCode("pt-BR"))
        assertEquals("no", languageCode("nob"))
        assertEquals("he", languageCode("heb"))
        assertEquals(null, languageCode("und"))
        assertEquals(null, languageCode(null))
    }

    @Test
    fun originFromCountriesAndTitle() {
        assertEquals(listOf("en"), originLanguages(listOf("United States of America"), "Toy Story", "Toy Story"))
        assertEquals(listOf("ja"), originLanguages(listOf("Japan"), "千と千尋の神隠し", "Spirited Away"))
        assertEquals(listOf("ko"), originLanguages(emptyList(), "기생충", "Parasite"))
        assertEquals(listOf("fr", "nl"), originLanguages(listOf("Belgium"), null, "x"))
        assertEquals(emptyList(), originLanguages(emptyList(), null, "x"))
    }

    @Test
    fun startsInTheOriginalLanguageNotTheFirstTrack() {
        // a German release: the dub comes first and is marked default
        val tracks = listOf(a(1, "ger", "Deutsch", default = true), a(2, "eng", "English"))
        assertEquals(2, originalAudioStream(tracks, listOf("en"))?.index)
        // anime with an English dub first
        assertEquals(3, originalAudioStream(listOf(a(2, "eng"), a(3, "jpn")), listOf("ja"))?.index)
    }

    @Test
    fun skipsCommentaryAndDubs() {
        val tracks = listOf(a(1, "eng", "Commentary with the director"), a(2, "eng", "English"), a(3, "fre", "VFF"))
        assertEquals(2, originalAudioStream(tracks, listOf("en"))?.index)
        assertEquals(2, originalAudioStream(tracks, emptyList())?.index)
    }

    @Test
    fun trustsTracksMarkedOriginal() {
        val tracks = listOf(a(1, "ger", "Deutsch", default = true), a(2, "eng", "Englisch (Original)"))
        assertEquals(2, originalAudioStream(tracks, emptyList())?.index)
    }

    @Test
    fun fallsBackToTheFilesDefault() {
        // made in the Netherlands, but only English and Spanish sound: the file's own pick
        val tracks = listOf(a(1, "spa"), a(2, "eng", default = true))
        assertEquals(2, originalAudioStream(tracks, listOf("nl"))?.index)
        assertEquals(1, originalAudioStream(listOf(a(1, null), a(2, null)), emptyList())?.index)
    }
}
