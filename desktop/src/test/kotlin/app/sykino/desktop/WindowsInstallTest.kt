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
        // the installer only runs once all of it is there
        assertTrue(script.indexOf("Fetch 'https://repo.jellyfin.org/x.exe' \$exe") in 0 until script.indexOf("-ArgumentList '/S'"))
        assertTrue("-ne \$total" in script)
    }

    @Test fun anErrorEndsTheScriptWithItsReasonInTheLog() {
        val s = WindowsInstall.withLog("Say 'hi'", "C:\\Users\\x\\AppData\\Local\\Sykino\\setup\\setup.log")
        assertTrue(s.startsWith("\$ErrorActionPreference = 'Stop'"))
        assertTrue("[IO.File]::Open('C:\\Users\\x\\AppData\\Local\\Sykino\\setup\\setup.log', 'Append', 'Write', 'ReadWrite')" in s, s)
        assertTrue("} catch {" in s && "exit 1" in s)
    }
}

class WindowsAutomationTest {
    private fun f(films: String, shows: String, dl: String) = app.sykino.client.data.AutoFolders(films, shows, dl)

    @Test
    fun foldersWithAParentShareOneData() {
        val (shares, seen) = WindowsDocker.layout(f("C:\\Users\\Mia\\Videos\\Films", "C:\\Users\\Mia\\Videos\\Shows", "C:\\Users\\Mia\\Videos\\Sykino downloads"))
        kotlin.test.assertEquals(listOf("C:\\Users\\Mia\\Videos" to "/data"), shares)
        kotlin.test.assertEquals(f("/data/Films", "/data/Shows", "/data/Sykino downloads"), seen)
    }

    @Test
    fun foldersOnDifferentDrivesAreSharedApart() {
        val (shares, seen) = WindowsDocker.layout(f("D:\\Films", "E:\\Series", "D:\\Sykino downloads"))
        kotlin.test.assertEquals(3, shares.size)
        kotlin.test.assertEquals("E:\\Series" to "/data/shows", shares[1])
        kotlin.test.assertEquals(f("/data/films", "/data/shows", "/data/downloads"), seen)
    }

    @Test
    fun aDrivesTopIsNeverSharedWhole() {
        val (shares, _) = WindowsDocker.layout(f("D:\\Films", "D:\\Shows", "D:\\Sykino downloads"))
        kotlin.test.assertTrue(shares.none { it.first.trimEnd('\\').length <= 2 })
    }

    @Test
    fun containersRunOnTheSykinoNetworkWithAPublishedPort() {
        val run = app.sykino.client.data.AutomationStack.dockerRun(app.sykino.client.data.Service.Radarr, "", emptyList(), 1000, 1000, "Europe/Amsterdam", 7878,
            desktop = app.sykino.client.data.DesktopDocker(listOf("C:\\My Films" to "/data")))
        val text = run.joinToString(" ")
        kotlin.test.assertTrue("--network sykino" in text && "-p 7878:7878" in text && "-v sykino-radarr:/config" in text && "-v C:\\My Films:/data" in text, text)
        kotlin.test.assertTrue("host" !in run.zipWithNext().filter { it.first == "--network" }.map { it.second })
    }

    @Test
    fun theScriptInstallsDockerDesktopAndAllowsTheUser() {
        val script = WindowsDocker.setupScript(true, "PC\\mia", WindowsDocker.jellyfinEntry())
        kotlin.test.assertTrue("VirtualMachinePlatform" in script && "docker-users" in script && "install','--quiet','--accept-license" in script)
        kotlin.test.assertTrue("-Program" in script && "172.16.0.0/12" in script)
    }

    @Test
    fun virtualizationOffIsSaidInWords() {
        kotlin.test.assertTrue(WindowsDocker.canRunLinux("hypervisor=True\nfirmware=False\nbuild=26100"))
        kotlin.test.assertTrue(!WindowsDocker.canRunLinux("hypervisor=False\nfirmware=False\nbuild=26100"))
        kotlin.test.assertTrue(!WindowsDocker.canRunLinux("hypervisor=True\nfirmware=True\nbuild=18363"))
    }
}
