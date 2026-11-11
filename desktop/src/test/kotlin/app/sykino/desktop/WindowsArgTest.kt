// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.desktop

import kotlin.test.Test
import kotlin.test.assertEquals

/** Words passed to Windows programs keep their quotes (Gluetun's settings are JSON). */
class WindowsArgTest {
    @Test fun quotesSurvive() {
        assertEquals("plain", windowsArg("plain"))
        assertEquals("C:\\Program Files\\x", windowsArg("C:\\Program Files\\x"))
        assertEquals("""ROLE={\"auth\":\"apikey\"}""", windowsArg("""ROLE={"auth":"apikey"}"""))
        // a backslash just before a quote is doubled, then the quote escaped
        assertEquals("""a\\\"b""", windowsArg("""a\"b"""))
    }
}
