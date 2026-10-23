// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import app.sykino.client.data.Place
import app.sykino.client.data.RootFolder
import app.sykino.client.data.matchRoot
import app.sykino.client.ui.placeLabel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Jellyfin's folders matched to Radarr's own, whatever each container calls them. */
class PlacesTest {
    private val gb = 1_000_000_000L
    private val roots = listOf(RootFolder(1, "/movies/", 227 * gb, true), RootFolder(2, "/data/films", 900 * gb, true))

    @Test fun samePath() = assertEquals(1, matchRoot("/movies", roots, emptyList(), null)?.id)

    @Test fun throughTheJellyfinMapping() =
        assertEquals(2, matchRoot("/home/sam/Videos/Films", roots, listOf("/data/films" to "/home/sam/Videos/Films"), null)?.id)

    @Test fun sameNameOnTheSameDrive() {
        assertEquals(1, matchRoot("/media/Movies", roots, emptyList(), 227 * gb + 300_000_000)?.id)
        // same name, another drive
        assertNull(matchRoot("/media/Movies", roots, emptyList(), 40 * gb))
        assertNull(matchRoot("/media/Movies", roots, emptyList(), null))
    }

    @Test fun labels() {
        val hdd = Place("Movies", "/movies", "/movies", true, 227 * gb)
        val ssd = Place("Movies", "/moviesssd", "/moviesssd", true, null)
        assertEquals("/movies · 227.0 GB free", placeLabel(hdd, listOf(hdd, ssd)))
        assertEquals("/moviesssd", placeLabel(ssd, listOf(hdd, ssd)))
        val kids = Place("Kids films", "/kids", "/kids", false, null)
        assertEquals("/kids (Kids films)", placeLabel(kids, listOf(hdd, kids)))
    }
}
