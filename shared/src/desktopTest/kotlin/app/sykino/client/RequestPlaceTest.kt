// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import app.sykino.client.data.FilmRequest
import app.sykino.client.data.Findable
import app.sykino.client.data.Place
import app.sykino.client.data.Wanted
import app.sykino.client.ui.AskedFor
import app.sykino.client.data.defaultPlace
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** A yes always has a folder to go to, and posters move on from "Asked for" once Seerr says yes. */
class RequestPlaceTest {
    private fun req(root: String?, tmdb: Int = 1, wanted: Wanted = Wanted.Asked, state: Int = 1) =
        FilmRequest(1, state, tmdb, false, "TV", null, wanted, emptyList(), rootFolder = root)
    private val films = Place("Films", "/media/films", "/movies", inArr = true, free = null)
    private val more = Place("Films", "/media/more", "/more", inArr = false, free = null)

    @Test fun seerrsFolderFirst() = assertEquals(more, defaultPlace(req("/more/"), listOf(films, more)))
    @Test fun elseOneTheDownloaderHas() = assertEquals(films, defaultPlace(req(null), listOf(more, films)))
    @Test fun noneWhenNoFolders() = assertNull(defaultPlace(req("/movies"), emptyList()))

    @Test fun posterMovesOnAfterAYes() {
        val f = Findable(424242, false, "Film", null, "", null, null, Wanted.None, null)
        AskedFor.note(f.copy(wanted = Wanted.Asked))
        assertEquals(Wanted.Asked, AskedFor.latest(f).wanted)
        // a fresher row already says it's on its way
        assertEquals(Wanted.Coming, AskedFor.latest(f.copy(wanted = Wanted.Coming)).wanted)
        // their own requests, looked at in the background
        AskedFor.sync(listOf(req(null, 424242, Wanted.Coming)))
        assertEquals(Wanted.Coming, AskedFor.latest(f).wanted)
    }

    @Test fun posterCanBeAskedAgainAfterANo() {
        val f = Findable(434343, false, "Film", null, "", null, null, Wanted.None, null)
        AskedFor.note(f.copy(wanted = Wanted.Asked))
        // their newest request was said no to (an older one too)
        AskedFor.sync(listOf(req(null, 434343, Wanted.None, state = 3), req(null, 434343, Wanted.None, state = 3)))
        assertEquals(Wanted.None, AskedFor.latest(f).wanted)
        // asked again, and the list says so
        assertEquals(Wanted.Asked, AskedFor.latest(f.copy(wanted = Wanted.Asked)).wanted)
        // the owner's No on this device clears it at once
        AskedFor.note(f.copy(wanted = Wanted.Asked))
        AskedFor.declined(false, 434343)
        assertEquals(Wanted.None, AskedFor.latest(f).wanted)
    }
}
