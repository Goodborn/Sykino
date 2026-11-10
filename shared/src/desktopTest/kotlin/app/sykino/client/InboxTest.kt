// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import app.sykino.client.data.Inbox
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The bell's kept notifications: kept once, read, cleared for good, and separate per server and profile. */
class InboxTest {
    private val owner = Inbox.owner("srv", "mia")

    @Test fun keptOnesShowNewestFirstAndOnce() {
        val prefs = MemoryPrefs()
        Inbox.keep(prefs, owner, Inbox.Kind.Episodes, "ep:1", "MobLand · S2:E3", "1")
        Thread.sleep(2)
        Inbox.keep(prefs, owner, Inbox.Kind.Ready, "ready:5", "Dune is ready to watch", "5")
        // the phone said it, then the app says it again: still one
        Inbox.keep(prefs, owner, Inbox.Kind.Episodes, "ep:1", "MobLand · S2:E3", "1")
        val notes = Inbox.notes(prefs, owner, 0, null)
        assertEquals(2, notes.size)
        assertEquals(setOf("ep:1", "ready:5"), notes.map { it.stamp }.toSet())
        assertTrue(notes.all { it.unread })
        // someone else's bell is their own
        assertTrue(Inbox.notes(prefs, Inbox.owner("srv", "leo"), 0, null).isEmpty())
    }

    @Test fun readStaysAndClearedNeverComesBack() {
        val prefs = MemoryPrefs()
        Inbox.keep(prefs, owner, Inbox.Kind.Episodes, "ep:1", "MobLand · S2:E3", "1")
        Inbox.readKept(prefs, owner, "ep:1")
        assertFalse(Inbox.notes(prefs, owner, 0, null).single().unread)
        Inbox.clear(prefs, owner, Inbox.notes(prefs, owner, 0, null).single())
        assertTrue(Inbox.notes(prefs, owner, 0, null).isEmpty())
        Inbox.keep(prefs, owner, Inbox.Kind.Episodes, "ep:1", "MobLand · S2:E3", "1")
        assertTrue(Inbox.notes(prefs, owner, 0, null).isEmpty(), "a cleared one isn't kept again")
    }

    @Test fun adminOnesComeFirst() {
        val prefs = MemoryPrefs()
        Inbox.keep(prefs, owner, Inbox.Kind.Approved, "yes:3", "Alien was approved · downloading")
        val notes = Inbox.notes(prefs, owner, 2, null)
        assertEquals(listOf(Inbox.Kind.Requests, Inbox.Kind.Approved), notes.map { it.kind })
    }

    @Test fun findsByNameWhenTheIdIsntKnown() {
        assertEquals(Inbox.Find.Target(true, "Lupin · Season 1", null), Inbox.Find.parse(Inbox.Find.of(true, "Lupin · Season 1")))
        // the server id travels with the name, so a stale id still finds it by name
        val t = Inbox.Find.parse(Inbox.Find.of(true, "Lupin · Seasons 1, 2", "abc123"))!!
        assertEquals("abc123", t.id); assertEquals("Lupin", t.name)
        assertEquals("MobLand", Inbox.Find.titleIn("MobLand · Seasons 1, 2 · episodes are in, more as they air"))
        assertEquals("Dune", Inbox.Find.titleIn("Dune is ready to watch"))
        assertEquals(null, Inbox.Find.parse("a1b2c3"))
    }
}
