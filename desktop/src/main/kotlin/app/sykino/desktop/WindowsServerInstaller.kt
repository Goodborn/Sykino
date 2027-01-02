// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.desktop

import app.sykino.client.data.Discovery
import app.sykino.client.data.InstallWay
import app.sykino.client.data.JellyfinInstall
import app.sykino.client.data.PcCheck
import app.sykino.client.data.ServerInstaller
import app.sykino.client.data.SetupProgress
import app.sykino.client.data.SetupStep
import com.sun.jna.Native
import com.sun.jna.platform.win32.Kernel32
import com.sun.jna.platform.win32.Ole32
import com.sun.jna.platform.win32.ShellAPI
import com.sun.jna.platform.win32.Shell32
import com.sun.jna.platform.win32.WinDef
import com.sun.jna.platform.win32.WinNT
import com.sun.jna.ptr.IntByReference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import java.io.RandomAccessFile
import java.util.concurrent.TimeUnit

/**
 * Jellyfin on this Windows PC: Jellyfin's own installer, run silently, which makes it a Windows service
 * (started with the computer, before anyone signs in, as Network Service). Everything that needs an
 * administrator (the download and install, the firewall, letting the service read the film folders)
 * is one PowerShell script behind one Yes in Windows' own "Do you want to allow…" window.
 */
class WindowsServerInstaller(
    private val port: Int = 8096,
    /** The window the Yes question belongs to (it comes up over it rather than flashing in the taskbar). */
    private val owner: () -> java.awt.Window? = { null },
) : ServerInstaller {

    override suspend fun check(): PcCheck = withContext(Dispatchers.IO) {
        val firewallOn = output(WindowsInstall.powershell("if (Get-NetFirewallProfile -PolicyStore ActiveStore | Where-Object { \$_.Enabled -eq 'True' }) { 'on' }"))
            ?.trim() == "on"
        val networks = Discovery.homeAddresses().map { it.subnet }.distinct()
        PcCheck(
            ways = listOf(InstallWay.Windows),
            password = setOf(InstallWay.Windows),
            portTaken = !portFree() && !answers(),
            firewall = if (firewallOn) WindowsInstall.firewallCommands(port, Discovery.hasTailscale()) else emptyList(),
            homeNetworks = if (firewallOn) networks else emptyList(),
            asks = "Windows asks about PowerShell: that's Sykino, press Yes",
            asksShort = "Windows asks about PowerShell: that's Sykino, press Yes",
            shell = "In PowerShell, as administrator",
            missing = "This PC can't install Jellyfin by itself.",
        )
    }

    override fun ownerName(): String? {
        // the full name on the account (a Microsoft account's own name), else the sign-in name
        val full = output(WindowsInstall.powershell("try { [Console]::OutputEncoding = [Text.Encoding]::UTF8 } catch {}; ([adsi]\"WinNT://\$env:USERDOMAIN/\$env:USERNAME,user\").FullName"))?.trim()
        val user = System.getProperty("user.name").orEmpty()
        return full?.split(' ')?.firstOrNull { it.isNotBlank() } ?: user.replaceFirstChar { it.uppercase() }.takeIf { it.isNotBlank() }
    }

    override suspend fun install(way: InstallWay, folders: List<String>, openFirewall: Boolean, progress: SetupProgress, extra: app.sykino.client.data.JellyfinInstall.RootJob?): String? = withContext(Dispatchers.IO) {
        if (!portFree() && !answers()) return@withContext "Something else on this PC already uses Jellyfin's port ($port)."
        recent.clear()
        progress.step(SetupStep.Prepare)
        val url = latestInstaller() ?: return@withContext NO_DOWNLOAD
        progress.log("Jellyfin's installer: $url")
        val firewall = if (openFirewall) WindowsInstall.firewallCommands(port, Discovery.hasTailscale()) else emptyList()
        asAdmin(WindowsInstall.setupScript(url, folders, firewall), progress)?.let { return@withContext it }
        waitForJellyfin(progress)
    }

    override suspend fun share(folders: List<String>, force: Boolean): String? = withContext(Dispatchers.IO) {
        if (run(listOf("sc.exe", "query", WindowsInstall.SERVICE), quiet = true) != 0) return@withContext null
        // their own folders they can open up themselves; the rest (a drive's top, another account's) needs the Yes
        val left = folders.distinct().filter { keepsRights(it) && run(WindowsInstall.grant(it), seconds = 900) != 0 }
        if (left.isEmpty()) return@withContext null
        val quiet = object : SetupProgress {
            override fun step(s: SetupStep) {}
            override fun fraction(f: Float?) {}
            override fun log(line: String) { remember(line) }
        }
        asAdmin(WindowsInstall.shareScript(left), quiet)?.let { "Jellyfin couldn't be given that folder." }
    }

    /**
     * Whether [folder]'s drive keeps who may read what at all. A USB drive in the exFAT or FAT32 format doesn't: everyone
     * may read it, so there's nothing to give Jellyfin and nothing to ask Windows' permission for.
     */
    private fun keepsRights(folder: String) = runCatching {
        java.nio.file.Files.getFileStore(File(folder).toPath()).supportsFileAttributeView(java.nio.file.attribute.AclFileAttributeView::class.java)
    }.getOrDefault(true)

    // --- the administrator part ----------------------------------------------------------------------

    /** The lines most recently seen, to say why something stopped. */
    internal val recent = LastLines()
    internal fun remember(line: String) = recent.add(line)
    private var step: SetupStep? = null

    /** A line from the script: "@@ Step" moves the checklist on, "@@% 45" its bar. */
    private fun progressLine(line: String, progress: SetupProgress) {
        if (line.startsWith(WindowsInstall.PERCENT)) {
            line.removePrefix(WindowsInstall.PERCENT).trim().toFloatOrNull()?.let { progress.fraction((it / 100f).coerceIn(0f, 1f)) }
            return
        }
        if (line.startsWith(JellyfinInstall.MARK)) {
            val s = runCatching { SetupStep.valueOf(line.removePrefix(JellyfinInstall.MARK).trim()) }.getOrNull() ?: return
            step = s; progress.step(s); progress.fraction(null)
            return
        }
        remember(line)
        progress.log(line)
    }

    /**
     * Runs [script] as administrator behind Windows' Yes, following its log as it goes. Null once it
     * finished well, else the problem in words.
     */
    internal suspend fun asAdmin(script: String, progress: SetupProgress, otherwise: String = "Getting this PC ready stopped with an error."): String? {
        step = null
        progress.step(SetupStep.Prepare)
        progress.log("Asking Windows for permission…")
        val dir = File(Os.cache, "setup").apply { deleteRecursively(); mkdirs() }
        val log = File(dir, "setup.log").apply { writeText("") }
        val file = File(dir, "setup.ps1")
        // with its byte-order mark, or Windows PowerShell reads it in the old code page (é, ü, ø… in folder names)
        file.writeBytes(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + WindowsInstall.withLog(script, log.path).toByteArray())
        val code = try {
            elevated(file) { follow(log) { progressLine(it, progress) } }
        } finally { follow(log) { progressLine(it, progress) }; dir.deleteRecursively() }
        return when {
            code == 0 -> null
            code == null -> "Nothing was changed: Windows needs your Yes. It asks about PowerShell, and that's Sykino setting things up."
            step == null -> "Windows couldn't start the setup."
            else -> explain(otherwise)
        }
    }

    private var followed = 0L
    private val partial = StringBuilder()

    /** The log's new lines since last time (the script opens and closes it for each line, so it can be read meanwhile). */
    private fun follow(log: File, onLine: (String) -> Unit) = runCatching {
        if (!log.isFile) return@runCatching
        RandomAccessFile(log, "r").use { f ->
            if (f.length() < followed) followed = 0
            f.seek(followed)
            val bytes = ByteArray((f.length() - followed).toInt()).also { f.readFully(it) }
            followed += bytes.size
            partial.append(bytes.decodeToString().removePrefix("\uFEFF"))
        }
        while (true) {
            val nl = partial.indexOf('\n'); if (nl < 0) break
            val line = partial.substring(0, nl).trimEnd('\r'); partial.delete(0, nl + 1)
            if (line.isNotBlank()) onLine(line)
        }
    }

    /**
     * Starts PowerShell on [script] as administrator (ShellExecuteEx "runas", the window that asks Yes or No)
     * and waits for it, calling [meanwhile] about three times a second. Its exit code, or null when they said No.
     */
    private suspend fun elevated(script: File, meanwhile: () -> Unit): Int? {
        followed = 0; partial.clear()
        val parent = owner()?.let { w -> runCatching { WinDef.HWND(Native.getWindowPointer(w)) }.getOrNull() }
        // Shell windows want COM on the thread that asks, so the asking has a thread of its own
        val started = java.util.concurrent.CompletableFuture<Any>()
        Thread({
            Ole32.INSTANCE.CoInitializeEx(null, Ole32.COINIT_APARTMENTTHREADED or Ole32.COINIT_DISABLE_OLE1DDE)
            val info = ShellAPI.SHELLEXECUTEINFO().apply {
                fMask = 0x00000040 or 0x00000100   // SEE_MASK_NOCLOSEPROCESS | SEE_MASK_NOASYNC
                hwnd = parent
                lpVerb = "runas"
                lpFile = "powershell.exe"
                lpParameters = "-NoProfile -NonInteractive -ExecutionPolicy Bypass -WindowStyle Hidden -File \"${script.path}\""
                nShow = 0   // SW_HIDE
            }
            if (Shell32.INSTANCE.ShellExecuteEx(info)) started.complete(info.hProcess)
            else started.complete(Kernel32.INSTANCE.GetLastError())
            Ole32.INSTANCE.CoUninitialize()
        }, "ask-windows").apply { isDaemon = true; start() }
        val result = withContext(Dispatchers.IO) { started.get() }
        if (result is Int) return if (result == 1223) null else -1   // ERROR_CANCELLED: they said No
        val process = result as WinNT.HANDLE
        try {
            while (Kernel32.INSTANCE.WaitForSingleObject(process, 0) == 0x102) { meanwhile(); delay(300) }   // WAIT_TIMEOUT
            val exit = IntByReference()
            return if (Kernel32.INSTANCE.GetExitCodeProcess(process, exit)) exit.value else -1
        } finally { Kernel32.INSTANCE.CloseHandle(process) }
    }

    /** What went wrong, in words, from the last lines seen; [otherwise] when they don't say. */
    private fun explain(otherwise: String): String {
        val text = recent.text()
        return when {
            WindowsInstall.DISK_FULL.lowercase() in text || diskFull(System.getenv("SystemDrive")?.plus("\\"), System.getProperty("user.home")) -> "This PC's disk is full."
            WindowsInstall.NO_DOWNLOAD.lowercase() in text || listOf("remote name could not be resolved", "unable to connect", "could not establish trust",
                "the operation has timed out", "underlying connection was closed").any { it in text } -> NO_DOWNLOAD
            "not enough space" in text || "disk is full" in text -> "This PC's disk is full."
            "installer stopped" in text -> "Jellyfin's installer stopped with an error."
            else -> otherwise
        }
    }

    // --- Jellyfin itself -----------------------------------------------------------------------------

    /** The current Windows installer's address, from Jellyfin's download folder (its name has the version in it). */
    private suspend fun latestInstaller(): String? {
        for (i in 0 until 3) {
            if (i > 0) delay(3000)
            runCatching {
                (java.net.URI(WindowsInstall.DOWNLOADS).toURL().openConnection() as java.net.HttpURLConnection).run {
                    connectTimeout = 10_000; readTimeout = 15_000
                    if (responseCode == 200) inputStream.bufferedReader().readText() else null
                }?.let(WindowsInstall::installerIn)
            }.onFailure { remember("$it") }.getOrNull()?.let { return WindowsInstall.DOWNLOADS + it }
        }
        return null
    }

    /**
     * Waits for Jellyfin to answer, twice in a row: while it starts, a stand-in page answers for a moment
     * and then goes quiet again. The end of its own log goes to the details when it never does.
     */
    private suspend fun waitForJellyfin(progress: SetupProgress): String? {
        progress.step(SetupStep.Start)
        var good = 0
        // (its first start on a slow or busy PC takes minutes)
        repeat(480) {
            if (answers()) { if (++good >= 2) return null } else good = 0
            delay(1000)
        }
        runCatching {
            File(System.getenv("ProgramData") ?: "C:\\ProgramData", "Jellyfin\\Server\\log").listFiles()
                ?.maxByOrNull { it.lastModified() }?.readLines()?.takeLast(40)?.forEach(progress::log)
        }
        return "Jellyfin was installed but didn't start. Restarting the computer usually sorts it out."
    }

    /** The real Jellyfin answering (its starting-up stand-in says "productName", in lower case, and has no Id). */
    private fun answers() = runCatching {
        (java.net.URI("$address/System/Info/Public").toURL().openConnection() as java.net.HttpURLConnection).run {
            connectTimeout = 1500; readTimeout = 1500
            responseCode == 200 && app.sykino.json.JSONObject(inputStream.bufferedReader().readText())
                .let { it.optString("ProductName").contains("Jellyfin") && it.optString("Id").isNotEmpty() }
        }
    }.getOrDefault(false)

    /**
     * Nothing answers on Jellyfin's port. Asked by connecting, not by listening on it: Windows Firewall asks
     * "Allow Sykino on public and private networks?" the moment a program listens.
     */
    private fun portFree() = runCatching {
        java.net.Socket().use { it.connect(java.net.InetSocketAddress("127.0.0.1", port), 500) }
    }.isFailure

    /** What [cmd] prints, or null when it fails. */
    internal fun output(cmd: List<String>, seconds: Long = 10): String? {
        val out = StringBuilder()
        return if (run(cmd, seconds = seconds, quiet = true) { out.appendLine(it) } == 0) out.toString() else null
    }

    /**
     * Runs [cmd], nothing to type into, each output line to [log]. Its exit code; -1 when it couldn't start, ran too long,
     * or [stop] (asked every few seconds) said to end it.
     */
    internal fun run(cmd: List<String>, seconds: Long = 60, quiet: Boolean = false, stop: (() -> Boolean)? = null, log: ((String) -> Unit)? = null): Int = runCatching {
        val p = ProcessBuilder(cmd.map(::windowsArg)).redirectErrorStream(true).redirectInput(ProcessBuilder.Redirect.from(File("NUL"))).start()
        val reader = Thread {
            p.inputStream.bufferedReader().forEachLine { line ->
                if (line.isBlank()) return@forEachLine
                if (!quiet) remember(line)
                log?.invoke(line)
            }
        }.apply { isDaemon = true; start() }
        val until = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds)
        while (true) {
            val left = until - System.nanoTime()
            if (p.waitFor(if (stop == null) left else minOf(left, TimeUnit.SECONDS.toNanos(5)), TimeUnit.NANOSECONDS)) break
            if (System.nanoTime() >= until || stop?.invoke() == true) { p.destroyForcibly(); return -1 }
        }
        reader.join(2000)
        p.exitValue()
    }.getOrDefault(-1)
}

/**
 * Watches the internet while something downloads. Docker says nothing of a line that went away in the middle, and after
 * a long while it hangs for minutes more once it's back. This says so ([say], once it's been gone for two looks) and, back
 * after a longer time, tells to start that download anew (what it had is kept); a short gap Docker gets over by itself.
 * A PC that never reaches [reach] directly (a proxy) is left alone.
 */
internal class LineWatch(private val say: (String) -> Unit, private val reach: () -> Boolean) {
    private var seen = false
    private var missed = 0

    /** One look: true when the line was gone for long and is back. */
    fun back(): Boolean {
        if (reach()) {
            val gone = missed
            seen = true; missed = 0
            if (gone in 2 until LONG) say("Trying the download again…")
            return gone >= LONG
        }
        if (seen && ++missed == 2) say(JellyfinInstall.WAITING)
        return false
    }

    companion object {
        /** Looks missed in a row, about half a minute, after which Docker isn't waited for. */
        const val LONG = 5

        /** Whether the place [image] comes from can be reached at all. */
        fun reaches(image: String): Boolean {
            val host = image.substringBefore('/', "").takeIf { '.' in it } ?: "registry-1.docker.io"
            return runCatching { java.net.Socket().use { it.connect(java.net.InetSocketAddress(host, 443), 4_000) } }.isSuccess
        }
    }
}

private const val NO_DOWNLOAD = "The download didn't work. Is the internet on?"

/**
 * The PowerShell behind the Windows setup, kept apart from running it so it can be checked. Plain
 * Windows PowerShell 5.1 (on every Windows 10 and 11), single-quoted words only.
 */
object WindowsInstall {
    /** Jellyfin's own folder of current Windows downloads. */
    const val DOWNLOADS = "https://repo.jellyfin.org/files/server/windows/latest-stable/amd64/"
    /** The service Jellyfin's installer makes. */
    const val SERVICE = "JellyfinServer"
    /** Where its installer puts it (the firewall entry is for this program only). */
    val program: String get() = (System.getenv("ProgramFiles") ?: "C:\\Program Files") + "\\Jellyfin\\Server\\jellyfin.exe"
    /** Network Service, which the service runs as: its well-known id, the same in every language. */
    const val NETWORK_SERVICE = "*S-1-5-20"
    /** The firewall group Sykino's entries go in, so a second setup replaces them rather than adding more. */
    const val GROUP = "Jellyfin (Sykino)"
    /** "@@% 45": how far the download is. */
    const val PERCENT = "@@% "
    /** What the script says when a download failed for good, or the disk is full: the same in every language Windows speaks. */
    const val NO_DOWNLOAD = "DOWNLOAD-FAILED"
    const val DISK_FULL = "DISK-FULL"

    /** The firewall's lines, one that fails only noted: Jellyfin still works on this PC without them. */
    fun firewallLines(commands: List<String>) = commands.map { "try { $it } catch { Say 'The firewall did not take this step.' }" }

    /**
     * A PowerShell function, `Fetch <address> <file>`: the download with its bar, three tries, and whole or not at all
     * (all its bytes there, its signature not broken). A program half downloaded is never started.
     */
    val FETCH = """
        [Net.ServicePointManager]::SecurityProtocol = [Net.ServicePointManager]::SecurityProtocol -bor [Net.SecurityProtocolType]::Tls12
        function Fetch([string]${'$'}url, [string]${'$'}file) {
          for (${'$'}try = 1; ; ${'$'}try++) {
            ${'$'}res = ${'$'}null; ${'$'}in = ${'$'}null; ${'$'}out = ${'$'}null
            try {
              ${'$'}req = [Net.WebRequest]::Create(${'$'}url); ${'$'}req.Timeout = 30000; ${'$'}req.ReadWriteTimeout = 60000
              ${'$'}res = ${'$'}req.GetResponse()
              ${'$'}total = ${'$'}res.ContentLength; ${'$'}in = ${'$'}res.GetResponseStream(); ${'$'}out = [IO.File]::Create(${'$'}file)
              ${'$'}buf = New-Object byte[] 1048576; ${'$'}done = 0; ${'$'}shown = -1
              while ((${'$'}n = ${'$'}in.Read(${'$'}buf, 0, ${'$'}buf.Length)) -gt 0) {
                ${'$'}out.Write(${'$'}buf, 0, ${'$'}n); ${'$'}done += ${'$'}n
                if (${'$'}total -gt 0) { ${'$'}pct = [int](100 * ${'$'}done / ${'$'}total); if (${'$'}pct -ne ${'$'}shown) { ${'$'}shown = ${'$'}pct; Say ('$PERCENT' + ${'$'}pct) } }
              }
              ${'$'}out.Close(); ${'$'}in.Close(); ${'$'}res.Close()
              if (${'$'}total -gt 0 -and ${'$'}done -ne ${'$'}total) { throw 'The download stopped halfway.' }
              ${'$'}sig = Get-AuthenticodeSignature -LiteralPath ${'$'}file
              Say ('Installer signature: ' + ${'$'}sig.Status + ' ' + ${'$'}sig.SignerCertificate.Subject)
              if (${'$'}sig.Status -eq 'HashMismatch') { throw 'The download was damaged.' }
              return
            } catch {
              ${'$'}e = ${'$'}_.Exception; while (${'$'}e.InnerException) { ${'$'}e = ${'$'}e.InnerException }
              foreach (${'$'}c in ${'$'}out, ${'$'}in, ${'$'}res) { if (${'$'}c) { try { ${'$'}c.Close() } catch { } } }
              if (${'$'}e.HResult -eq -2147024784) { Say '$DISK_FULL'; exit 6 }
              if (${'$'}try -ge 3) { Say ('$NO_DOWNLOAD ' + ${'$'}e.Message); exit 5 }
              Say 'Trying the download again…'
              Start-Sleep -Seconds 5
            }
          }
        }
    """.trimIndent()

    /** A PowerShell word: the text in single quotes, its own single quotes doubled. */
    fun quote(s: String) = "'" + s.replace("'", "''") + "'"

    /** A short PowerShell command as a program and its words. */
    fun powershell(command: String) = listOf("powershell.exe", "-NoProfile", "-NonInteractive", "-Command", command)

    /** The installer's file name in Jellyfin's download folder ("jellyfin_12.2_windows-x64.exe"), or null. */
    fun installerIn(page: String): String? =
        Regex("href=\"(jellyfin_[0-9A-Za-z.~-]+_windows-x64\\.exe)\"").findAll(page).map { it.groupValues[1] }.lastOrNull()

    /**
     * Lets Jellyfin, and only Jellyfin (its program), in from the home network (and the person's Tailscale
     * devices when [tailscale]): watching on [port], and being found on the discovery port. As typed in an
     * administrator's PowerShell; the same lines the setup runs.
     */
    fun firewallCommands(port: Int, tailscale: Boolean): List<String> {
        val from = "LocalSubnet" + if (tailscale) "," + JellyfinInstall.TAILSCALE else ""
        fun rule(name: String, protocol: String, p: Int) =
            "New-NetFirewallRule -DisplayName ${quote(name)} -Group ${quote(GROUP)} -Direction Inbound -Action Allow " +
                "-Program ${quote(program)} -Protocol $protocol -LocalPort $p -RemoteAddress $from -Profile Any | Out-Null"
        return listOf(
            "Remove-NetFirewallRule -Group ${quote(GROUP)} -ErrorAction SilentlyContinue",
            rule("Jellyfin", "TCP", port),
            rule("Jellyfin (being found)", "UDP", JellyfinInstall.DISCOVERY),
        )
    }

    /** Lets the service read [folder] and everything in it (read only), as icacls words. */
    fun grant(folder: String) = listOf("icacls.exe", folder, "/grant", "$NETWORK_SERVICE:(OI)(CI)RX", "/Q")

    private fun grantLines(folders: List<String>) = folders.distinct().map { f ->
        "& icacls.exe ${quote(f)} /grant ${quote("$NETWORK_SERVICE:(OI)(CI)RX")} /Q | Out-Null; " +
            "if (\$LASTEXITCODE -ne 0) { Say ${quote("Jellyfin couldn't be given $f")} }"
    }

    /**
     * Waits for Jellyfin's installer (\$p), answering what it asks. Silent or not, it asks "Could not start the Jellyfin
     * Server service: Abort, Retry, Ignore?" when the service takes more than some seconds, as on a slow or busy PC,
     * and waits for ever. The service is there and starting, so that's Ignore (5), the last thing it does; any other
     * question is closed. After ten minutes it's stopped, which ends in words and Try again.
     */
    private val ANSWERS = listOf(
        "\$null = \$p.Handle",
        "try { Add-Type -Namespace Sykino -Name Win -MemberDefinition '[DllImport(\"user32.dll\")] public static extern bool PostMessage(System.IntPtr w, uint m, System.IntPtr a, System.IntPtr b);' } catch {}",
        "\$asked = 0; \$until = (Get-Date).AddMinutes(10)",
        "while (-not \$p.WaitForExit(2000)) {",
        "  if ((Get-Date) -gt \$until) { try { \$p.Kill() } catch {}; Say 'The Jellyfin installer took too long.'; exit 4 }",
        "  \$p.Refresh(); \$w = \$p.MainWindowHandle",
        "  if (\$w -ne [IntPtr]::Zero) { \$asked++; try { if (\$asked -le 5) { [void][Sykino.Win]::PostMessage(\$w, 0x111, [IntPtr]5, [IntPtr]::Zero) } else { [void][Sykino.Win]::PostMessage(\$w, 0x10, [IntPtr]::Zero, [IntPtr]::Zero) } } catch {} }",
        "}",
    )

    /**
     * Everything that needs an administrator, in order: the firewall, the film folders, then Jellyfin's
     * installer downloaded (into a fresh folder only administrators can change) and run silently.
     */
    fun setupScript(url: String, folders: List<String>, firewall: List<String>): String = buildString {
        appendLine("Say ${quote(JellyfinInstall.MARK + "Prepare")}")
        firewallLines(firewall).forEach(::appendLine)
        grantLines(folders).forEach(::appendLine)
        appendLine("Say ${quote(JellyfinInstall.MARK + "Download")}")
        appendLine("\$dir = Join-Path \$env:ProgramData ('Sykino-setup-' + [guid]::NewGuid())")
        appendLine("New-Item -ItemType Directory -Path \$dir | Out-Null")
        appendLine("\$exe = Join-Path \$dir 'jellyfin-setup.exe'")
        appendLine(FETCH)
        appendLine("Fetch ${quote(url)} \$exe")
        appendLine("Say ${quote(JellyfinInstall.MARK + "Start")}")
        // its own answers when silent: a service, started now and with the computer, as Network Service
        appendLine("\$p = Start-Process -FilePath \$exe -ArgumentList '/S' -PassThru")
        ANSWERS.forEach(::appendLine)
        appendLine("Remove-Item -LiteralPath \$dir -Recurse -Force -ErrorAction SilentlyContinue")
        appendLine("if (\$p.ExitCode -ne 0) { Say ('The Jellyfin installer stopped (' + \$p.ExitCode + ').'); exit 4 }")
        appendLine("Start-Service -Name ${quote(SERVICE)} -ErrorAction SilentlyContinue")
    }

    /**
     * Jellyfin's service stopped and kept from starting with the computer, or both put back. (Its installer makes it
     * start by itself, so that's how it goes back.)
     */
    fun switchScript(on: Boolean): String = buildString {
        appendLine("Say ${quote(JellyfinInstall.MARK + "Prepare")}")
        appendLine("Set-Service -Name ${quote(SERVICE)} -StartupType ${if (on) "Automatic" else "Manual"}")
        appendLine(if (on) "Start-Service -Name ${quote(SERVICE)}" else "Stop-Service -Name ${quote(SERVICE)} -Force")
    }

    /** Only the film folders (a library added later, on folders they couldn't open up themselves). */
    fun shareScript(folders: List<String>): String = buildString {
        appendLine("Say ${quote(JellyfinInstall.MARK + "Prepare")}")
        grantLines(folders).forEach(::appendLine)
    }

    /** [script] with its log: each Say adds a line to [log], and any error ends it with the reason there. */
    fun withLog(script: String, log: String): String = buildString {
        appendLine("\$ErrorActionPreference = 'Stop'")
        appendLine("\$ProgressPreference = 'SilentlyContinue'")
        // Windows' own messages in English whatever its language, so what went wrong can be read from them
        appendLine("try { [Threading.Thread]::CurrentThread.CurrentUICulture = 'en-US' } catch { }")
        // shared with Sykino, which reads it meanwhile; tried again for a moment when it's busy (an antivirus scan…)
        appendLine("function Say([string]\$line) {")
        appendLine("  \$bytes = [Text.Encoding]::UTF8.GetBytes(\$line + [Environment]::NewLine)")
        appendLine("  for (\$i = 0; \$i -lt 100; \$i++) {")
        appendLine("    try { \$f = [IO.File]::Open(${quote(log)}, 'Append', 'Write', 'ReadWrite'); \$f.Write(\$bytes, 0, \$bytes.Length); \$f.Close(); return }")
        appendLine("    catch { Start-Sleep -Milliseconds 30 }")
        appendLine("  }")
        appendLine("}")
        appendLine("try {")
        script.lines().filter { it.isNotBlank() }.forEach { appendLine("  $it") }
        appendLine("  Say 'done'")
        appendLine("  exit 0")
        appendLine("} catch {")
        appendLine("  Say (\$_ | Out-String)")
        appendLine("  exit 1")
        appendLine("}")
    }
}

/**
 * [arg] as a Windows program reads it back: Java leaves a " inside a word as it is, and Windows then drops it, so
 * {"auth":"apikey"} reached Docker as {auth:apikey} (the VPN wouldn't start). Each " is escaped, with the
 * backslashes just before it doubled, as Windows' own rules for program words ask.
 */
internal fun windowsArg(arg: String): String {
    if ('"' !in arg) return arg
    val out = StringBuilder()
    var slashes = 0
    for (c in arg) {
        when (c) {
            '\\' -> slashes++
            '"' -> { out.append("\\".repeat(slashes * 2 + 1)).append('"'); slashes = 0 }
            else -> { out.append("\\".repeat(slashes)).append(c); slashes = 0 }
        }
    }
    out.append("\\".repeat(slashes))
    return out.toString()
}
