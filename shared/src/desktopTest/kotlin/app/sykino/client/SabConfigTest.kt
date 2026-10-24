// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import app.sykino.client.data.AutomationStack
import app.sykino.client.data.UsenetProvider
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** SABnzbd's settings keep a typed password whole, whatever is in it. */
class SabConfigTest {
    @Test
    fun typedValuesStayWhole() {
        assertEquals("plain", AutomationStack.sabValue("plain"))
        assertEquals("\"\"\"a,b\"\"\"", AutomationStack.sabValue("a,b"))
        assertEquals("\"\"\"x#y\"\"\"", AutomationStack.sabValue("x#y"))
        assertEquals("'''q\"'''", AutomationStack.sabValue("q\""))
        assertEquals("onetwo", AutomationStack.sabValue("one\ntwo"))
        val ini = AutomationStack.sabConfig(8080, "k", "n", "/downloads",
            UsenetProvider(host = "news.example.com\n[misc]", user = "me", password = "p#ss,word"))
        assertTrue("[[news.example.commisc]]" in ini, ini)
        assertTrue("password = \"\"\"p#ss,word\"\"\"" in ini, ini)
        assertEquals(1, ini.lines().count { it.trim() == "[misc]" })
    }
}
