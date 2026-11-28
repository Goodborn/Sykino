// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import app.sykino.client.data.Jellyfin
import app.sykino.client.data.Session
import app.sykino.client.data.Settings
import app.sykino.client.ui.arrange
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * "Because you watched …" on the automation test stack's Jellyfin (SY_TEST_JELLYFIN): after a film is watched, a row of
 * films like it, none of them seen, right under Top new releases; "Not interested" takes a film out of it. Everything
 * is put back afterwards. Skipped without it.
 */
class BecauseRowTest {
    @Test
    fun becauseYouWatched() = runBlocking {
        val server = System.getenv("SY_TEST_JELLYFIN") ?: return@runBlocking
        val api = Jellyfin(Session(MemoryPrefs()).apply { setServer(server, "test") }, "test")
        assertNull(api.login("owner", "owner-pass"))
        val films = api.library("Movie", 0).first
        val watched = films.first { it.name == "Toy Story" }
        val wasPlayed = watched.played
        var dropped: app.sykino.client.data.Item? = null
        try {
            api.setPlayed(watched, true)
            val rows = api.homeRowsOrNull().orEmpty()
            val because = rows.firstOrNull { it.key.startsWith("because-") }
            assertNotNull(because, "a Because row; rows were ${rows.map { it.title }}")
            assertTrue(because.title.startsWith("Because you"), because.title)
            assertTrue(because.items.none { it.played }, "nothing already seen")
            println("because: ${because.title} -> ${because.items.map { it.name }}")
            // under Top new releases, whatever the order
            val order = arrange(rows, null, Settings.HomeRowKind.entries.toList()).map { it.key }
            if ("top-new" in order) assertEquals(order.indexOf("top-new") + 1, order.indexOf(because.key))

            // Not interested gets a replacement: one more like the row's film, none already shown
            val shown = rows.filter { it.key.startsWith("because-") }.flatMap { it.items }.map { it.id }.toSet()
            val more = api.oneMoreLike(because.key.removePrefix("because-"), shown)
            println("because: one more -> ${more?.name}")
            if (more != null) assertFalse(more.id in shown || more.played)

            // a like: "Because you liked [it]" at once, and first of those rows on the next load
            val liked = because.items.last()
            assertTrue(api.setLiked(liked, true))
            api.session.rememberLiked(liked.id)
            val likedRow = api.becauseLiked(liked.copy(liked = true))
            assertNotNull(likedRow, "a Because you liked row")
            assertEquals("Because you liked ${liked.name}", likedRow.title)
            assertTrue(likedRow.items.none { it.played || it.id == liked.id })
            val reloaded = api.homeRowsOrNull().orEmpty().filter { it.key.startsWith("because-") }
            assertEquals("because-liked-${liked.id}", reloaded.first().key)
            println("because: liked -> ${reloaded.map { it.title }}")
            api.setLiked(liked, null); api.session.rememberLiked(null)

            dropped = because.items.first()
            assertTrue(api.setLiked(dropped, false))
            assertEquals(false, api.item(dropped.id)?.liked)
            val again = api.homeRowsOrNull().orEmpty().filter { it.key.startsWith("because-") }.flatMap { it.items }
            assertFalse(again.any { it.id == dropped.id }, "not interested: gone from Because")
            assertTrue(api.setLiked(dropped, null))
            assertNull(api.item(dropped.id)?.liked)
        } finally {
            dropped?.let { api.setLiked(it, null) }
            api.setPlayed(watched, wasPlayed)
        }
    }
}
