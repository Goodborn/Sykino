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

    /** Docker says nothing of a line that went away, and hangs on after a long gap: said once, and the download started anew once. */
    @Test
    fun aLostLineIsSaidAndPickedUpAgain() {
        fun looks(vararg there: Boolean): Pair<List<Boolean>, Int> {
            val said = mutableListOf<String>()
            val left = there.toMutableList()
            val watch = LineWatch({ said += it }) { left.removeAt(0) }
            return there.map { watch.back() } to said.size
        }
        kotlin.test.assertEquals(listOf(false, false, false, false, false, false, true, false) to 1, looks(true, false, false, false, false, false, true, true))
        // a short gap: said, and said that it goes on, but Docker gets over it by itself
        kotlin.test.assertEquals(listOf(false, false, false, false) to 2, looks(true, false, false, true))
        // one miss is nothing; one that never answers (everything through a proxy) says nothing and stops nothing
        kotlin.test.assertEquals(listOf(false, false, false) to 0, looks(true, false, true))
        kotlin.test.assertEquals(listOf(false, false, false, false) to 0, looks(false, false, false, true))
    }

    /** A set-up that stopped halfway has let the house in already: neither the page nor Windows asks for it again. */
    @Test
    fun theFirewallIsNotAskedAboutTwice() {
        val ports = listOf(5055, 7878, 8989)
        kotlin.test.assertTrue(WindowsDocker.opens("5055,7878,8989,9696|LocalSubnet\r\n", ports, tailscale = false))
        // none there, a port that moved since, other devices that should get in too: asked
        kotlin.test.assertFalse(WindowsDocker.opens(null, ports, false))
        kotlin.test.assertFalse(WindowsDocker.opens("", ports, false))
        kotlin.test.assertFalse(WindowsDocker.opens("5055,7878|LocalSubnet", ports, false))
        kotlin.test.assertFalse(WindowsDocker.opens("5055,7878,8989|LocalSubnet", ports, tailscale = true))
        kotlin.test.assertTrue(WindowsDocker.opens("5055,7878,8989|LocalSubnet,100.64.0.0/255.192.0.0", ports, tailscale = true))
        // Windows' own block on Docker wins from the entry: it counts as not let in, and letting in takes it away first
        kotlin.test.assertTrue("Action=Block" in WindowsDocker.HOME_ENTRY)
        val lines = WindowsDocker.firewallCommands(ports, tailscale = false)
        kotlin.test.assertTrue("com.docker.backend.exe" in lines.first() && "Remove-NetFirewallRule -Name" in lines.first(), lines.first())
        kotlin.test.assertTrue("\$_.Enabled" in WindowsDocker.HOME_ENTRY && "(home)'" in WindowsDocker.HOME_ENTRY, WindowsDocker.HOME_ENTRY)
    }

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
