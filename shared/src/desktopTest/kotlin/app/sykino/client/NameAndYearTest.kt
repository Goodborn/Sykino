// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later
package app.sykino.client

import app.sykino.client.data.nameAndYear
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class NameAndYearTest {
    @Test fun aYearAfterTheNameIsSeen() {
        assertEquals("nosferatu" to 1922, nameAndYear("nosferatu 1922"))
        assertEquals("Nosferatu" to 1922, nameAndYear(" Nosferatu (1922) "))
        assertEquals("Dune, Part Two" to 2024, nameAndYear("Dune, Part Two, 2024"))
        // names that are, or only hold, a number
        for (q in listOf("1917", "2012", "nosferatu", "1984 film", "Apollo 13", "x1922", "Room 2500")) assertNull(nameAndYear(q), q)
    }
}
