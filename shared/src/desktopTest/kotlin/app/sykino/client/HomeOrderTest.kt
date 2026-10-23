// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import app.sykino.client.data.HomeRow
import app.sykino.client.data.Settings.HomeRowKind
import app.sykino.client.data.readHomeOrder
import app.sykino.client.ui.arrange
import kotlin.test.Test
import kotlin.test.assertEquals

class HomeOrderTest {
    private fun film(id: String) = app.sykino.client.data.Item(id, id, "Movie", null, null, null, null, null, 0, 0, false, null, null, null,
        emptyMap(), emptyList(), null, emptyList(), null, null, null, null)
    private fun row(key: String) = HomeRow(key, key, listOf(film(key)))

    @Test
    fun savedOrderKeepsEveryKindOnce() {
        assertEquals(HomeRowKind.entries, readHomeOrder(null))
        assertEquals(listOf(HomeRowKind.Recent, HomeRowKind.Resume, HomeRowKind.TopNew, HomeRowKind.TopRated, HomeRowKind.NextUp, HomeRowKind.Genres, HomeRowKind.Shows),
            readHomeOrder("Recent,Resume,Recent,Nonsense"))
    }

    @Test
    fun rowsFollowTheOrder() {
        val rows = listOf(row("resume"), row("nextup"), row("recent-a"), row("latest-b"))
        val genres = listOf(row("genre-Comedy"), row("genre-Drama"))
        val order = listOf(HomeRowKind.Genres, HomeRowKind.Recent, HomeRowKind.Shows, HomeRowKind.NextUp, HomeRowKind.Resume)
        assertEquals(listOf("genre-Comedy", "genre-Drama", "recent-a", "latest-b", "nextup", "resume"), arrange(rows, genres, order).map { it.key })
    }

    @Test
    fun continueWatchingKeepsFilmsJellyfinLeftOut() {
        // a film in a collection, missing from Jellyfin's own list, still comes first when it was watched last
        val merged = app.sykino.client.data.mergeResume(listOf(film("bond"), film("sintel")), listOf(film("sintel"), film("episode")))
        assertEquals(listOf("bond", "sintel", "episode"), merged.map { it.id })
    }
}
