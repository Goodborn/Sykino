// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.desktop

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The PowerShell the Windows setup runs: the right installer, only Jellyfin let in, names with quotes kept whole. */
class WindowsInstallTest {
    @Test fun findsTheInstallerInJellyfinsDownloadFolder() {
        val page = """<a href="../">..</a> <a href="jellyfin_12.2-amd64.zip">zip</a> <a href="jellyfin_12.2_windows-x64.exe">exe</a>"""
        assertEquals("jellyfin_12.2_windows-x64.exe", WindowsInstall.installerIn(page))
        assertEquals(null, WindowsInstall.installerIn("<html>nothing here</html>"))
    }

    @Test fun firewallLetsOnlyJellyfinInFromHome() {
        val lines = WindowsInstall.firewallCommands(8096, tailscale = true)
        assertTrue(lines.first().startsWith("Remove-NetFirewallRule -Group 'Jellyfin (Sykino)'"))
        val rules = lines.drop(1)
        assertEquals(2, rules.size)
        for (r in rules) {
            assertTrue("-Program '" in r && "jellyfin.exe'" in r, r)
            assertTrue("-RemoteAddress LocalSubnet,100.64.0.0/10" in r, r)
            assertTrue("-Direction Inbound -Action Allow" in r, r)
        }
        assertTrue("-Protocol TCP -LocalPort 8096" in rules[0])
        assertTrue("-Protocol UDP -LocalPort 7359" in rules[1])
        assertTrue(WindowsInstall.firewallCommands(8096, tailscale = false).none { "100.64" in it })
    }

    @Test fun folderNamesWithQuotesStayOneWord() {
        assertEquals("'C:\\Users\\Mia O''Brien\\Videos'", WindowsInstall.quote("C:\\Users\\Mia O'Brien\\Videos"))
        val script = WindowsInstall.setupScript("https://repo.jellyfin.org/x.exe", listOf("D:\\Films", "D:\\Films", "E:\\Kids' TV"), emptyList())
        assertEquals(1, Regex("icacls.exe 'D:\\\\Films'").findAll(script).count())
        assertTrue("icacls.exe 'E:\\Kids'' TV' /grant '*S-1-5-20:(OI)(CI)RX'" in script, script)
        // the checklist's steps, in order
        val marks = Regex("Say '@@ (\\w+)'").findAll(script).map { it.groupValues[1] }.toList()
        assertEquals(listOf("Prepare", "Download", "Start"), marks)
        assertTrue("-ArgumentList '/S'" in script)
    }

    @Test fun anErrorEndsTheScriptWithItsReasonInTheLog() {
        val s = WindowsInstall.withLog("Say 'hi'", "C:\\Users\\x\\AppData\\Local\\Sykino\\setup\\setup.log")
        assertTrue(s.startsWith("\$ErrorActionPreference = 'Stop'"))
        assertTrue("[IO.File]::Open('C:\\Users\\x\\AppData\\Local\\Sykino\\setup\\setup.log', 'Append', 'Write', 'ReadWrite')" in s, s)
        assertTrue("} catch {" in s && "exit 1" in s)
    }
}
