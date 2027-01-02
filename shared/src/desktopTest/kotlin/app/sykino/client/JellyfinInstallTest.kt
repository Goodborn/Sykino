// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import app.sykino.client.data.JellyfinInstall
import app.sykino.client.data.JellyfinInstall.Firewall
import app.sykino.client.data.JellyfinInstall.Packages
import app.sykino.client.data.JellyfinInstall.RootJob
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class JellyfinInstallTest {
    private fun sh(script: String, path: String? = null): Pair<Int, String> {
        val p = ProcessBuilder("/bin/sh", "-c", script).redirectErrorStream(true)
            .apply { if (path != null) environment()["PATH"] = path + ":" + System.getenv("PATH") }.start()
        val out = p.inputStream.bufferedReader().readText()
        return p.waitFor() to out
    }

    @Test
    fun quotingSurvivesAShell() {
        val tricky = "/tmp/a b/it's \$HOME `x`"
        val out = ProcessBuilder("sh", "-c", "printf %s " + JellyfinInstall.quote(tricky)).start().inputStream.bufferedReader().readText()
        assertEquals(tricky, out)
    }

    @Test
    fun rootPartIsOnePosixScript() {
        val firewall = JellyfinInstall.firewallCommands(Firewall.Ufw, 8096, listOf("192.168.1.0/24"), tailscale = false)
        val script = JellyfinInstall.rootScript(RootJob(Packages.Pacman, listOf("flatpak"), firewall = firewall, linger = "mia"))
        assertEquals(
            listOf(
                "set -e",
                "PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin",
                "export PATH",
                "LC_ALL=C.UTF-8",
                "export LC_ALL",
                // the first line out says the password was given
                "echo '@@ Prepare'",
                // another install is waited for, a lock nobody holds taken away
                "lock=/var/lib/pacman/db.lck",
                "held() { [ -e \"${'$'}lock\" ] && ls -l /proc/[0-9]*/fd 2>/dev/null | grep -q \"${'$'}lock\"; }",
                "i=0; while held && [ \"${'$'}i\" -lt 150 ]; do [ \"${'$'}i\" -gt 0 ] || echo 'Waiting for another update to finish…'; i=${'$'}((i+1)); sleep 2; done",
                "held || rm -f \"${'$'}lock\"",
                "pacman -S --needed --noconfirm 'flatpak' || { echo 'Updating this PC first…'; pacman -Sy --needed --noconfirm archlinux-keyring; pacman -Su --noconfirm && pacman -S --needed --noconfirm 'flatpak'; }",
                "[ -d \"/usr/lib/modules/$(uname -r)\" ] || [ ! -d /usr/lib/modules ] || { echo 'This PC needs a restart to finish its updates'; exit 75; }",
                "{ printf '[Jellyfin-Sykino]\\ntitle=Jellyfin\\ndescription=Jellyfin, set up by Sykino\\nports=8096/tcp|7359/udp\\n' | tee /etc/ufw/applications.d/sykino >/dev/null; } || echo 'The firewall did not take this step.'",
                "{ ufw allow from 192.168.1.0/24 to any app Jellyfin-Sykino comment Jellyfin; } || echo 'The firewall did not take this step.'",
                "loginctl enable-linger 'mia' || true",
            ),
            script.trim().lines(),
        )
        // checked by sh itself, not by the person's own shell
        assertEquals(0, sh("sh -n <<'EOF'\n$script\nEOF").first)
        val docker = JellyfinInstall.rootScript(RootJob(Packages.Apt, listOf("docker.io"), startDocker = true,
            firewall = JellyfinInstall.firewallCommands(Firewall.Firewalld, 8096, listOf("10.0.0.0/24"), tailscale = true)))
        assertTrue("DEBIAN_FRONTEND=noninteractive apt-get -o DPkg::Lock::Timeout=300 install -y 'docker.io'" in docker)
        assertTrue("systemctl enable --now docker.service" in docker)
        assertTrue("firewall-cmd --reload" in docker)
        assertEquals(0, sh("sh -n <<'EOF'\n$docker\nEOF").first)
        assertTrue(RootJob(Packages.Pacman).empty)
        // a restart is only asked for when something needs the kernel's drivers
        assertTrue("/usr/lib/modules" !in JellyfinInstall.rootScript(RootJob(Packages.Pacman, listOf("flatpak"), linger = "mia")))
        // a firewall that fails doesn't stop what comes after it
        val (code, out) = sh("set -e\n" + JellyfinInstall.rootScript(RootJob(firewall = listOf("false")), then = "echo after").lines().filter { "modules" !in it }.joinToString("\n"))
        assertEquals(0, code); assertTrue(out.trim().endsWith("after"))
    }

    /** Only Jellyfin's own entry in the firewall (its two ports), only from home and Tailscale: no loose ports, nobody else. */
    @Test
    fun firewallLetsOnlyJellyfinInFromHome() {
        val ufw = JellyfinInstall.firewallCommands(Firewall.Ufw, 8096, listOf("192.168.1.0/24", "10.0.0.0/24"), tailscale = true, sudo = true)
        assertTrue(ufw.first().endsWith("| sudo tee /etc/ufw/applications.d/sykino >/dev/null"), "Jellyfin's entry, its two ports only")
        assertTrue("ports=8096/tcp|7359/udp" in ufw.first())
        assertEquals(listOf("sudo ufw allow from 192.168.1.0/24 to any app Jellyfin-Sykino comment Jellyfin",
            "sudo ufw allow from 10.0.0.0/24 to any app Jellyfin-Sykino comment Jellyfin",
            "sudo ufw allow from 100.64.0.0/10 to any app Jellyfin-Sykino comment Jellyfin"), ufw.drop(1))
        val fwd = JellyfinInstall.firewallCommands(Firewall.Firewalld, 8096, listOf("192.168.1.0/24"), tailscale = false)
        assertTrue("<port protocol=\"tcp\" port=\"8096\"/><port protocol=\"udp\" port=\"7359\"/>" in fwd.first())
        assertEquals(listOf("firewall-cmd --reload",
            "firewall-cmd --permanent --add-rich-rule='rule family=\"ipv4\" source address=\"192.168.1.0/24\" service name=\"sykino-jellyfin\" accept'",
            "firewall-cmd --reload"), fwd.drop(1))
        // nothing anywhere opens a port by number on its own, or for everyone
        assertTrue((ufw + fwd).none { " port " in it.substringBefore("'") && "printf" !in it })
        assertEquals("192.168.1.0/24", app.sykino.client.data.Discovery.subnetOf("192.168.1.37", 24))
        assertEquals("172.20.0.0/20", app.sykino.client.data.Discovery.subnetOf("172.20.5.9", 20))
        assertEquals("10.0.0.0/8", app.sykino.client.data.Discovery.subnetOf("10.1.2.3", 8))
    }

    /** What the person pastes: sh, bash, zsh and fish read each command as the very same words, and write the very same entry. */
    @Test
    fun firewallCommandsAreTheSameInEveryShell() {
        val shells = listOf("sh", "bash", "zsh", "fish").filter { s -> System.getenv("PATH").orEmpty().split(':').any { File(it, s).canExecute() } }
        val dir = Files.createTempDirectory("jb-shells").toFile()
        val commands = JellyfinInstall.firewallCommands(Firewall.Ufw, 8096, listOf("192.168.1.0/24"), true, sudo = true) +
            JellyfinInstall.firewallCommands(Firewall.Firewalld, 8096, listOf("192.168.1.0/24"), true, sudo = true)
        for ((i, c) in commands.withIndex()) {
            val outputs = shells.map { shell ->
                // the entry is written to a file of our own instead of /etc, by tee as the person would
                val run = if (" | sudo tee " in c) c.replace(Regex("\\| sudo tee \\S+"), "| tee ${dir.path}/$i-$shell") else "printf '[%s]\\n' " + c.removePrefix("sudo ")
                val p = ProcessBuilder(shell, "-c", run).redirectErrorStream(true).start()
                val out = p.inputStream.bufferedReader().readText().also { p.waitFor() }
                shell to (out + File(dir, "$i-$shell").takeIf { it.exists() }?.readText().orEmpty())
            }
            assertEquals(1, outputs.map { it.second }.distinct().size, "$c\n$outputs")
        }
        assertEquals("[Jellyfin-Sykino]\ntitle=Jellyfin\ndescription=Jellyfin, set up by Sykino\nports=8096/tcp|7359/udp\n",
            File(dir, "0-sh").readText(), "a ufw app profile, line by line")
        val rule = commands.first { "--add-rich-rule" in it }.removePrefix("sudo ")
        assertEquals("[firewall-cmd]\n[--permanent]\n[--add-rich-rule=rule family=\"ipv4\" source address=\"192.168.1.0/24\" service name=\"sykino-jellyfin\" accept]\n",
            sh("printf '[%s]\\n' $rule").second)
        println("checked in: $shells")
        dir.deleteRecursively()
    }

    @Test
    fun flatpakForThisPersonOnly() {
        val steps = JellyfinInstall.flatpakGet() + JellyfinInstall.flatpakFolders(listOf("/home/mia/Films", "/home/mia/Films", "/mnt/a:b"))
        assertTrue(steps.all { "--user" in it }, "nothing system-wide, no password")
        assertEquals(listOf("flatpak", "install", "--user", "-y", "--or-update", "flathub", JellyfinInstall.FLATPAK_ID), steps[1])
        assertTrue(listOf("flatpak", "override", "--user", "--filesystem=/home/mia/Films:ro", JellyfinInstall.FLATPAK_ID) in steps)
        assertEquals(4, steps.size, "each folder once")
        // flatpak reads after the last ':' as the mode, so one in a name is escaped
        assertTrue(listOf("flatpak", "override", "--user", "--filesystem=/mnt/a\\:b:ro", JellyfinInstall.FLATPAK_ID) in steps)
    }

    @Test
    fun theServiceNeverOpensABrowser() {
        val unit = JellyfinInstall.flatpakUnit(env = mapOf("HOME" to "/tmp/a \"b\" 100%"))
        // --service: without it, Jellyfin's launcher opens its web page; --command skips that launcher altogether
        assertTrue("ExecStart=/usr/bin/flatpak run --user --command=jellyfin org.jellyfin.JellyfinServer --service" in unit)
        assertTrue("Environment=\"HOME=/tmp/a \\\"b\\\" 100%%\"" in unit)
        assertTrue("WantedBy=default.target" in unit)
        assertTrue("--service" in JellyfinInstall.flatpakAutostart())
    }

    @Test
    fun flatpakSaysHowFarItIs() {
        assertEquals(0.45f, JellyfinInstall.flatpakProgress("Installing… █████████▏  45%  31.4 MB/s"))
        assertEquals(0.75f, JellyfinInstall.flatpakProgress("Installing 2/2… ████  50%  5 MB/s  00:00"))
        assertEquals(1f, JellyfinInstall.flatpakProgress("Installing… ████████████████████ 100%  37.5 MB/s  00:00"))
        assertNull(JellyfinInstall.flatpakProgress("Looking for matches…"))
    }

    @Test
    fun dockerPullSaysHowFarItIs() {
        val p = JellyfinInstall.PullProgress()
        assertNull(p.line("latest: Pulling from linuxserver/jellyfin"))
        p.line("aaaaaaaaaaaa: Pulling fs layer"); p.line("bbbbbbbbbbbb: Already exists")
        p.line("cccccccccccc: Waiting")
        assertEquals(2f / 3, p.line("aaaaaaaaaaaa: Pull complete"))
        // downloaded, not unpacked yet: half of it
        assertEquals(2.5f / 3, p.line("cccccccccccc: Download complete"))
        // the third of four downloads: two are in
        val third = JellyfinInstall.PullProgress.part(JellyfinInstall.PART + "3/4")!!
        assertEquals(0.5f, third.start)
        assertEquals(0.75f, third.line("aaaaaaaaaaaa: Pull complete"))
        assertNull(JellyfinInstall.PullProgress.part("aaaaaaaaaaaa: Pull complete"))
        assertNull(JellyfinInstall.PullProgress.part(JellyfinInstall.PART + "x"))
    }

    @Test
    fun mountsSurviveCommasAndQuotes() {
        assertEquals("type=bind,source=/a b,target=/a b,readonly", JellyfinInstall.mount("/a b", "/a b", true))
        assertEquals("type=bind,\"source=/x,y\",\"target=/x,y\"", JellyfinInstall.mount("/x,y", "/x,y", false))
        assertEquals("type=bind,\"source=/q\"\"t\",target=/c", JellyfinInstall.mount("/q\"t", "/c", false))
    }

    /** The Docker part, run by sh against a pretend docker that keeps its arguments: names, and each folder as one word. */
    @Test
    fun dockerScriptPicksItsNameAndKeepsFoldersWhole() {
        val dir = Files.createTempDirectory("jb-docker").toFile()
        val calls = File(dir, "calls")
        // the pretend docker: "inspect" knows the containers in $JB_EXISTING ("name=label" each), "run" prints its words one per line
        File(dir, "docker").apply {
            writeText("""
                #!/bin/sh
                echo "${'$'}*" >> '${calls.path}'
                case "${'$'}1" in
                  inspect)
                    if [ "${'$'}2" = -f ]; then n=${'$'}4; else n=${'$'}2; fi
                    for c in ${'$'}JB_EXISTING; do
                      if [ "${'$'}{c%%=*}" = "${'$'}n" ]; then [ "${'$'}2" = -f ] && echo "${'$'}{c#*=}"; exit 0; fi
                    done
                    exit 1 ;;
                  run) shift; for a in "${'$'}@"; do echo "ARG:${'$'}a"; done; [ -z "${'$'}JB_RUN_FAILS" ] ;;
                  pull) [ -z "${'$'}JB_PULL_FAILS" ] ;;
                esac
            """.trimIndent() + "\n")
            setExecutable(true)
        }
        val job = JellyfinInstall.DockerJob(listOf("/home/mia/Kids' films", "/mnt/a,b:c", "/mnt/away", "/mnt/away:2"), "/home/mia/jellyfin/config", 1000, 1000, "Europe/Amsterdam", gpu = true,
            missing = setOf("/mnt/away", "/mnt/away:2"))
        val script = JellyfinInstall.dockerScript(job)
        // JB_SCRIPT_DIR: the scripts written out too, for a look with another sh (busybox, dash)
        System.getenv("JB_SCRIPT_DIR")?.let { out ->
            File(out).apply { mkdirs() }.resolve("docker.sh").writeText(script)
            File(out).resolve("docker").writeText(File(dir, "docker").readText())
            File(out).resolve("ufw.sh").writeText(JellyfinInstall.firewallCommands(Firewall.Ufw, 8096, listOf("192.168.1.0/24"), true).joinToString("\n"))
            File(out).resolve("firewalld.sh").writeText(JellyfinInstall.firewallCommands(Firewall.Firewalld, 8096, listOf("192.168.1.0/24"), true).joinToString("\n"))
            File(out).resolve("root.sh").writeText(JellyfinInstall.rootScript(RootJob(Packages.Apt, listOf("flatpak"), startDocker = true,
                firewall = JellyfinInstall.firewallCommands(Firewall.Firewalld, 8096, listOf("192.168.1.0/24"), true), linger = "mia"), then = script))
        }
        fun go(existing: String, more: String = ""): Pair<Int, List<String>> {
            calls.delete()
            val (code, out) = sh("export JB_EXISTING='$existing' $more\n" + script.replace("sleep 5", "sleep 0"), path = dir.path)
            return code to out.lines()
        }
        // nothing called jellyfin yet: that name
        val (ok, args) = go("")
        assertEquals(0, ok)
        assertTrue("@@ Download" in args && "@@ Start" in args)
        assertEquals("ARG:jellyfin", args[args.indexOf("ARG:--name") + 1])
        assertTrue("ARG:--network" in args && "ARG:host" in args && "ARG:/dev/dri:/dev/dri" in args)
        assertTrue("ARG:type=bind,source=/home/mia/Kids' films,target=/home/mia/Kids' films,readonly" in args)
        assertTrue("ARG:type=bind,\"source=/mnt/a,b:c\",\"target=/mnt/a,b:c\",readonly" in args)
        // a folder whose drive is unplugged doesn't stop the rest
        assertTrue("ARG:/mnt/away:/mnt/away:ro,rslave" in args && args.none { "away:2" in it })
        assertTrue("ARG:label=disable" in args)
        assertTrue("ARG:TZ=Europe/Amsterdam" in args && "ARG:PUID=1000" in args)
        assertEquals(JellyfinInstall.IMAGE, args.last { it.startsWith("ARG:") }.removePrefix("ARG:"))
        // someone else's jellyfin is left alone
        val (_, other) = go("jellyfin=")
        assertEquals("ARG:jellyfin-sykino", other[other.indexOf("ARG:--name") + 1])
        assertTrue(calls.readLines().none { it.startsWith("rm") })
        // our own is replaced
        val (_, mine) = go("jellyfin=yes")
        assertEquals("ARG:jellyfin", mine[mine.indexOf("ARG:--name") + 1])
        // set aside, and only gone once the new one runs
        assertTrue("rename jellyfin jellyfin-before" in calls.readLines() && "stop jellyfin-before" in calls.readLines())
        assertTrue(calls.readLines().none { it == "start jellyfin" })
        // a new one that won't start gives way to the old one
        val (failed, _) = go("jellyfin=yes", "JB_RUN_FAILS=1")
        assertEquals(1, failed)
        assertEquals(listOf("rm -f jellyfin", "rename jellyfin-before jellyfin", "start jellyfin"), calls.readLines().filter { !it.startsWith("inspect") }.takeLast(3))
        // no download: three tries, then the image that's here already will do
        assertEquals(0, go("", "JB_PULL_FAILS=1").first)
        assertEquals(3, calls.readLines().count { it.startsWith("pull ") })
        // both names someone else's: stops, says so
        val (stuck, said) = go("jellyfin= jellyfin-sykino=")
        assertEquals(3, stuck)
        assertTrue(said.any { "already have the names" in it })
        dir.deleteRecursively()
    }
}
