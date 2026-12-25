// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.desktop

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Without libmpv the player says how to get it on that kind of Linux. */
class MpvHintTest {
    @Test fun byPackageTool() {
        assertEquals("sudo apt install libmpv2 || sudo apt install libmpv1", mpvInstallHint { it == "apt-get" })
        assertEquals("sudo dnf install mpv-libs", mpvInstallHint { it == "dnf" })
        assertEquals("sudo zypper install libmpv2", mpvInstallHint { it == "zypper" })
        assertEquals("sudo pacman -S mpv", mpvInstallHint { it == "pacman" })
        assertNull(mpvInstallHint { false })
    }
}
