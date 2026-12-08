// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.desktop

import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import app.sykino.client.Platform
import app.sykino.client.Prefs
import app.sykino.client.data.Item
import app.sykino.client.data.Jellyfin
import app.sykino.client.data.answerRequest
import app.sykino.client.data.automationKeys
import app.sykino.client.data.Settings
import app.sykino.client.data.Updater
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermissions
import java.security.MessageDigest
import java.util.Properties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import app.sykino.json.JSONArray

class DesktopPlatform(override val versionName: String, override val versionCode: Long) : Platform {
    init {
        // Linux: the system's own search too, as a firewall may keep TVs' answers from Sykino's
        if (System.getProperty("os.name").startsWith("Linux"))
            app.sykino.client.cast.CastFinder.systemSearch = { type, ms -> withContext(Dispatchers.IO) { app.sykino.client.cast.CastFinder.avahiSearch(type, ms) } }
    }

    override val deviceName: String = Os.computerName
    override val isTv = false
    /** Films kept on this computer for watching offline. */
    override val downloads: app.sykino.client.data.Downloads by lazy { DesktopDownloads(prefs("downloads")) }
    override val hasOwnVolume = true
    // the Arch package, or the portable folder for any other Linux (each has its own release)
    override val updateChannel = if (Os.windows) "windows" else if (Os.portableRoot != null) "linux-portable" else "linux"
    override val beta = Os.beta
    override val serverInstaller: app.sykino.client.data.ServerInstaller = if (Os.windows) WindowsServerInstaller(owner = { window }) else LinuxServerInstaller()
    override val automationInstaller: app.sykino.client.data.AutomationInstaller? =
        when (val server = serverInstaller) {
            is LinuxServerInstaller -> LinuxAutomationInstaller(server)
            is WindowsServerInstaller -> WindowsAutomationInstaller(server)
            else -> null
        }
    override var onForeground: (() -> Unit)? = null

    /** ~/.config/sykino (%APPDATA%\Sykino): only this user can read it (the sign-in token lives there). */
    private val dir = Os.config
        .apply { mkdirs(); runCatching { Files.setPosixFilePermissions(toPath(), PosixFilePermissions.fromString("rwx------")) } }

    // one copy per file: two copies each wrote their own snapshot over the other's, so things already said came back
    // the player (mpv) decodes every common format itself, on the graphics card where it can, and maps HDR to the screen
    override fun deviceAbilities(): app.sykino.client.data.DeviceAbilities? = runCatching {
        val mode = runCatching { java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().defaultScreenDevice.displayMode }.getOrNull()
        val screen = mode?.takeIf { it.width > 0 }?.let { m ->
            m.width.toString() + " × " + m.height + (if (m.refreshRate > 0) " · " + m.refreshRate + " Hz" else "")
        }
        val os = (if (Os.windows) "Windows" else "Linux") + (System.getProperty("os.version")?.takeIf { Os.windows }?.let { " $it" } ?: "")
        fun all(names: List<String>, level: app.sykino.client.data.DeviceAbilities.Level, detail: String) = names.map { app.sykino.client.data.DeviceAbilities.Ability(it, level, detail) }
        app.sykino.client.data.DeviceAbilities(listOf(deviceName, os).filter { it.isNotBlank() }.joinToString(" · "), screen, groups = listOf(
            app.sykino.client.data.DeviceAbilities.Group("Picture", all(listOf("H.264", "HEVC", "HEVC 10-bit", "AV1", "VP9", "MPEG-2", "VC-1"), app.sykino.client.data.DeviceAbilities.Level.Full, "Graphics card where it can")),
            app.sykino.client.data.DeviceAbilities.Group("HDR", all(listOf("HDR10", "HDR10+", "Dolby Vision", "HLG"), app.sykino.client.data.DeviceAbilities.Level.Helped, "Colours fitted to your screen")),
            app.sykino.client.data.DeviceAbilities.Group("Sound", all(listOf("AAC", "Dolby Digital", "Dolby Digital+"), app.sykino.client.data.DeviceAbilities.Level.Full, "This computer plays it") +
                // Atmos's height channels need a receiver; the computer plays the surround sound under them
                app.sykino.client.data.DeviceAbilities.Ability("Dolby Atmos", app.sykino.client.data.DeviceAbilities.Level.Helped, "Its surround sound, without the height") +
                all(listOf("Dolby TrueHD", "DTS", "DTS-HD", "FLAC", "Opus", "MP3"), app.sykino.client.data.DeviceAbilities.Level.Full, "This computer plays it")),
        ))
    }.getOrNull()

    override fun prefs(name: String): Prefs = synchronized(openPrefs) { openPrefs.getOrPut(File(dir, "$name.properties").absolutePath) { FilePrefs(File(dir, "$name.properties")) } }

    override fun openUrl(url: String) = Os.open(url)

    /** The desktop's own notifications with buttons (notify-send on Linux); Windows shows the app's card instead. */
    private val notifySend: String? by lazy {
        if (Os.windows) null else listOf("/usr/bin/notify-send", "/bin/notify-send", "/usr/local/bin/notify-send").firstOrNull { File(it).canExecute() }
    }

    /** Linux: the sign-in screen's ask said on the Wi-Fi with avahi (when it's there); Windows has the QR code and the code. */
    override fun announceSignIn(ask: app.sykino.client.data.TvAsk): AutoCloseable? {
        if (Os.windows) return null
        val tool = listOf("/usr/bin/avahi-publish", "/bin/avahi-publish").firstOrNull { File(it).canExecute() } ?: return null
        val p = runCatching {
            ProcessBuilder(listOf(tool, "-s", "Sykino sign-in ${ask.code}", app.sykino.client.data.TvAsk.SERVICE, "9") + ask.txt.map { (k, v) -> "$k=${v.take(200)}" })
                .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
        }.getOrNull() ?: return null
        return AutoCloseable { p.destroy() }
    }

    // Linux with a notification service (notify-send), and Windows' tray notifications
    override val notifiesWhenAway: Boolean get() = notifySend != null || (Os.windows && java.awt.SystemTray.isSupported())

    override fun notifyAway(title: String, text: String, open: String?) {
        fun bringBack(what: String? = open) = javax.swing.SwingUtilities.invokeLater {
            what?.let { app.sykino.client.ui.Arrivals.open = it }
            window?.let { w -> (w as? java.awt.Frame)?.let { f -> if (f.state == java.awt.Frame.ICONIFIED) f.state = java.awt.Frame.NORMAL }; w.toFront(); w.requestFocus() }
        }
        val send = notifySend
        if (send != null) {
            Thread {
                // notify-send waits for the button (or the notification closing) and says which it was
                val picked = runCatching {
                    ProcessBuilder(listOf(send, "-a", Os.appName, "-A", "open=${app.sykino.client.ui.Words.tr("Open")}", title, text))
                        .redirectErrorStream(false).start().let { p -> p.inputStream.bufferedReader().readText().trim().also { p.waitFor() } }
                }.getOrNull()
                if (picked == "open") bringBack()
            }.apply { isDaemon = true }.start()
            return
        }
        if (!java.awt.SystemTray.isSupported()) return
        javax.swing.SwingUtilities.invokeLater {
            runCatching {
                val tray = java.awt.SystemTray.getSystemTray()
                // one small icon in the tray while there's something to say; a click on it (or its message) brings Sykino back
                val icon = trayIcon ?: java.awt.TrayIcon(appIcon(), Os.appName).apply {
                    isImageAutoSize = true
                    // (the newest message's page: each one sets it)
                    addActionListener { bringBack(pendingOpen); tray.remove(this); trayIcon = null }
                }.also { tray.add(it); trayIcon = it }
                pendingOpen = open
                icon.displayMessage(title, text, java.awt.TrayIcon.MessageType.NONE)
            }
        }
    }

    private var trayIcon: java.awt.TrayIcon? = null
    private var pendingOpen: String? = null

    /** Sykino's icon for the tray: the window's own; a plain gold square if it has none. */
    private fun appIcon(): java.awt.Image = (window as? java.awt.Frame)?.iconImage
        ?: java.awt.image.BufferedImage(16, 16, java.awt.image.BufferedImage.TYPE_INT_ARGB).apply {
            createGraphics().apply { color = java.awt.Color(0xE8, 0xC2, 0x7E); fillRect(0, 0, 16, 16); dispose() }
        }

    override suspend fun tellAsks(api: Jellyfin): Boolean {
        val send = notifySend ?: return false
        val session = api.session
        val check = app.sykino.client.data.AskCheck(prefs("ready"), session.serverId, session.userId, "pc")
        val fresh = check.fresh(api) ?: return false
        check.told(fresh)
        // two or more at once: one notification for them all, opening the Requests page (each gets its own yes there)
        if (fresh.size >= 2) {
            Thread {
                fun t(en: String) = app.sykino.client.ui.Words.tr(en)
                val names = app.sykino.client.ui.namesInWords(fresh.map { it.title.ifBlank { t(if (it.tv) "a show" else "a film") } })
                val who = app.sykino.client.ui.namesInWords(fresh.map { it.who.ifBlank { t("Someone") } })
                val picked = runCatching {
                    ProcessBuilder(listOf(send, "-a", Os.appName, "-A", "open=${t("See them")}", t("${fresh.size} new requests"), "$who: $names"))
                        .redirectErrorStream(false).start().let { p -> p.inputStream.bufferedReader().readText().trim().also { p.waitFor() } }
                }.getOrNull()
                if (picked == "open") javax.swing.SwingUtilities.invokeLater {
                    app.sykino.client.ui.Arrivals.open = app.sykino.client.ui.Arrivals.REQUESTS
                    window?.let { w -> (w as? java.awt.Frame)?.let { f -> if (f.state == java.awt.Frame.ICONIFIED) f.state = java.awt.Frame.NORMAL }; w.toFront(); w.requestFocus() }
                }
            }.apply { isDaemon = true }.start()
            // (the app's own card for them all too, as below)
            return false
        }
        for (r in fresh.take(5)) Thread {
            fun t(en: String) = app.sykino.client.ui.Words.tr(en)
            val title = r.title.ifBlank { t(if (r.tv) "a show" else "a film") }
            fun note(vararg args: String) = runCatching {
                ProcessBuilder(listOf(send, "-a", Os.appName) + args).redirectErrorStream(false).start()
                    .let { p -> p.inputStream.bufferedReader().readText().trim().also { p.waitFor() } }
            }.getOrNull()
            // notify-send waits for a button (or the notification closing) and says which it was
            val picked = note("-A", "yes=${t("Yes")}", "-A", "no=${t("No")}", t("${r.who.ifBlank { t("Someone") }} asked for $title"),
                t(if (r.tv) "A show · Yes downloads it" else "A film · Yes downloads it"))
            if (picked != "yes" && picked != "no") return@Thread
            val problem = kotlinx.coroutines.runBlocking { api.answerRequest(r.id, picked == "yes") }
            note("-t", "6000", title.replaceFirstChar { it.uppercase() },
                problem?.let { t("Couldn't: $it. Answer it in Server admin → Automation.") } ?: t(if (picked == "yes") "Yes · on its way" else "Said no"))
        }.apply { isDaemon = true }.start()
        // the app's own card too: a desktop without a notification service (or an old notify-send without buttons)
        // shows nothing, and the request would wait unseen
        return false
    }

    override val canPickPicture = true
    override suspend fun pickPicture(): Pair<ByteArray, String>? = withContext(Dispatchers.IO) {
        var chosen: File? = null
        javax.swing.SwingUtilities.invokeAndWait {
            val dialog = java.awt.FileDialog(null as java.awt.Frame?, "Choose a picture", java.awt.FileDialog.LOAD)
            dialog.setFilenameFilter { _, name -> name.lowercase().let { it.endsWith(".jpg") || it.endsWith(".jpeg") || it.endsWith(".png") || it.endsWith(".webp") } }
            dialog.isVisible = true
            chosen = dialog.file?.let { File(dialog.directory, it) }
        }
        chosen?.takeIf { it.length() in 1..20_000_000 }?.let { f ->
            f.readBytes() to when (f.extension.lowercase()) { "png" -> "image/png"; "webp" -> "image/webp"; else -> "image/jpeg" }
        }
    }

    override fun multicastLock(): AutoCloseable? = null

    override fun canInstallUpdates() = true
    override fun requestInstallPermission() {}

    /** The package's root helper (and its polkit rule) installs signed updates without a password. */
    private val helper = File("/usr/lib/${Os.id}/update")
    private val silentUpdates get() = helper.canExecute()

    /**
     * Downloads the package (and its signature), checks it, and installs it with the password-free
     * helper (or pacman via pkexec, which asks for the password, on older installs without it). The
     * running app carries on; the new version starts when they restart it. Windows can't replace a running
     * program's files, so there the checked package waits and goes in as Sykino closes (see [WindowsUpdate]).
     */
    override suspend fun installUpdate(api: Jellyfin, update: Updater.Update, onProgress: (Float) -> Unit): String? = withContext(Dispatchers.IO) {
        val cache = Os.cache.apply { mkdirs() }
        // the name comes from whatever answered as the update service: only a plain file name is taken (no folders,
        // no "..", on Windows no "\" either), so nothing can be written outside the cache folder
        val name = update.apkUrl.substringBefore('?').substringAfterLast('/').substringAfterLast('\\')
        if (!Regex("[A-Za-z0-9][A-Za-z0-9._+:~-]{0,120}").matches(name) || ".." in name || (Os.windows && ':' in name))
            return@withContext "The download didn't check out. Try again."
        // never an older Sykino than this one: the signature covers the file's name, which says its version, so an
        // old (rightly signed) package can't be passed off as the newest by whatever answers as the update service
        if (olderThanThis(name)) return@withContext "The download didn't check out. Try again."
        val file = File(cache, name)
        val sig = File(cache, file.name + ".sig")
        try {
            val sum = app.sykino.sys.JvmHttp.client.newCall(Request.Builder().url(update.apkUrl).build()).execute().use { res ->
                if (!res.isSuccessful) return@withContext "The update couldn't be downloaded. Try again in a moment."
                val total = res.body.contentLength().coerceAtLeast(1)
                val digest = MessageDigest.getInstance("SHA-256")
                file.outputStream().use { out ->
                    res.body.byteStream().use { input ->
                        val buf = ByteArray(64 * 1024); var done = 0L
                        while (true) {
                            val n = input.read(buf); if (n < 0) break
                            // (Sykino is a few hundred MB at most: an answer that never ends doesn't fill the disk)
                            if (done + n > MAX_UPDATE_BYTES) throw java.io.IOException("update too big")
                            out.write(buf, 0, n); digest.update(buf, 0, n); done += n
                            onProgress((done.toFloat() / total).coerceAtMost(0.99f))
                        }
                    }
                }
                digest.digest().joinToString("") { "%02x".format(it) }
            }
            // no checksum, no install: this runs as root
            if (update.sha256 == null || !sum.equals(update.sha256, ignoreCase = true)) {
                file.delete()
                return@withContext "The download didn't check out. Try again."
            }
            // signed with Sykino's release key, checked here before anything runs as root: the update service
            // is plain http on the home network, so whatever answers there could hand over any package. Without
            // a good signature nothing is installed (never the password-asking pacman instead)
            val signature = update.sigData ?: update.sigUrl?.let { url ->
                runCatching { app.sykino.sys.JvmHttp.client.newCall(Request.Builder().url(url).build()).execute().use { if (it.isSuccessful) it.body.bytes() else null } }.getOrNull()
            }
            if (signature == null || !signedBySykino(file.name, sum, signature)) {
                file.delete()
                return@withContext "The download didn't check out. Try again."
            }
            sig.writeBytes(signature)
            onProgress(1f)
            if (Os.windows) return@withContext WindowsUpdate.stage(file).also { sig.delete() }
            Os.portableRoot?.let { root -> return@withContext installPortable(root, file).also { file.delete(); sig.delete() } }
            val cmd = if (silentUpdates) listOf("pkexec", helper.path, file.absolutePath, sig.absolutePath)
                else listOf("pkexec", "pacman", "-U", "--noconfirm", file.absolutePath)
            // the PC can be busy installing its own updates (pacman takes one at a time): wait for it to
            // finish and go then, instead of failing; up to half an hour
            var code: Int
            var log: String
            var tries = 0
            while (true) {
                waitForPacman()
                val p = ProcessBuilder(cmd).redirectErrorStream(true).start()
                log = p.inputStream.bufferedReader().readText()
                code = p.waitFor()
                if (code == 0 || !pacmanBusy(log) || ++tries >= 60) break
                kotlinx.coroutines.delay(30_000)
            }
            file.delete(); sig.delete()
            when {
                code == 0 -> null
                code == 126 || code == 127 -> "The update needs your password to install."
                pacmanBusy(log) -> "Your PC is busy installing other updates. Tap Install again once they're done."
                else -> {
                    System.err.println("update failed ($code): $log")
                    "The update couldn't be installed. It'll try again later."
                }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            // no addresses or ports in front of people: the download failed, it'll be offered again
            runCatching { file.delete(); sig.delete() }
            "The update couldn't be downloaded. Try again in a moment."
        }
    }

    /**
     * A portable install updates itself, no password: the checked archive is unpacked and its install.sh puts the
     * new version beside the running one and points "current" at it. It starts next time Sykino opens.
     */
    private fun installPortable(root: File, archive: File): String? {
        val work = File(Os.cache, "unpack").apply { deleteRecursively(); mkdirs() }
        try {
            if (ProcessBuilder("tar", "-xzf", archive.absolutePath, "-C", work.path).redirectErrorStream(true).start().waitFor() != 0)
                return "The update couldn't be unpacked. It'll try again later."
            val script = work.listFiles()?.firstOrNull { it.isDirectory }?.let { File(it, "install.sh") }?.takeIf { it.isFile }
                ?: return "The update couldn't be unpacked. It'll try again later."
            val p = Os.ownEnvironment(ProcessBuilder("/bin/sh", script.path)).redirectErrorStream(true)
                .apply { environment()["XDG_DATA_HOME"] = root.parentFile.path }.start()
            val log = p.inputStream.bufferedReader().readText()
            return if (p.waitFor() == 0) null else { System.err.println("update failed: $log"); "The update couldn't be installed. It'll try again later." }
        } finally { work.deleteRecursively() }
    }

    /**
     * Whether [signature] is the release key's over "<file name> <sha256>" (what tools/publish.sh signs and
     * the root helper checks again). The public half of packaging/linux/update-key.pub.
     */
    private fun signedBySykino(name: String, sha256: String, signature: ByteArray): Boolean = runCatching {
        val key = java.security.KeyFactory.getInstance("Ed25519").generatePublic(
            java.security.spec.X509EncodedKeySpec(java.util.Base64.getDecoder().decode(UPDATE_KEY)))
        java.security.Signature.getInstance("Ed25519").run {
            initVerify(key)
            update("$name $sha256\n".toByteArray())
            verify(signature)
        }
    }.getOrDefault(false)

    /**
     * Whether the package [name] ("sykino-0.122-linux-x86_64.tar.gz", "Sykino-0.122.msi", "sykino-1:0.122-1-x86_64.pkg.tar.zst")
     * is an older version than the one running. Only said when both are plain numbers ("0.122"): a name or a build
     * that says it another way is let through, as before.
     */
    internal fun olderThanThis(name: String, running: String = versionName): Boolean {
        fun parts(v: String): Pair<Int, Int>? {
            val (a, b) = Regex("""^(\d+)\.(\d+)$""").find(v)?.destructured ?: return null
            return (a.toIntOrNull() ?: return null) to (b.toIntOrNull() ?: return null)
        }
        val mine = parts(running) ?: return false
        val its = Regex("""-(?:\d+:)?(\d+\.\d+)(?=-|\.msi$)""").find(name)?.groupValues?.get(1)?.let(::parts) ?: return false
        return compareValuesBy(its, mine, { it.first }, { it.second }) < 0
    }

    /** Pacman's lock: there while the PC installs or updates something. */
    private val pacmanLock = File("/var/lib/pacman/db.lck")

    /** Pacman refused because it's busy with something else. */
    private fun pacmanBusy(log: String) = "unable to lock database" in log || "could not lock database" in log

    /** Waits (up to half an hour) while the PC's own package manager is busy. */
    private suspend fun waitForPacman() {
        repeat(360) { if (!pacmanLock.exists()) return; kotlinx.coroutines.delay(5_000) }
    }

    /**
     * Starts the new version after this one quits. It needs its own systemd scope: the desktop's
     * unit for this app ends when we quit, taking anything we started with it.
     */
    override fun restart() {
        if (Os.windows) WindowsUpdate.restart() else relaunch()
        kotlin.system.exitProcess(0)
    }

    private fun relaunch() {
        // this edition's own launcher: a portable install's (~/.local/bin is often not on the desktop's PATH), else
        // the package's; libmpv needs C number formatting, as the launcher scripts set
        val launcher = Os.portableRoot?.let { File(it, "current/bin/${Os.id}").path }
            ?: File("/usr/bin/${Os.id}").takeIf { it.canExecute() }?.path ?: Os.id
        val start = "sleep 1; LC_NUMERIC=C exec ${app.sykino.client.data.JellyfinInstall.quote(launcher)}"
        val systemd = runCatching {
            Os.ownEnvironment(ProcessBuilder("systemd-run", "--user", "--scope", "--collect", "--quiet", "--unit=sykino-${System.currentTimeMillis()}", "sh", "-c", start))
                .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
        }.getOrNull()
        Thread.sleep(400)
        if (systemd == null || (!systemd.isAlive && systemd.exitValue() != 0))
            runCatching { Os.ownEnvironment(ProcessBuilder("setsid", "-f", "sh", "-c", start)).start() }
    }

    // Esc goes back, like the phone's back gesture: the newest enabled handler wins
    private class Back(var enabled: Boolean, var onBack: () -> Unit)
    private val backs = mutableListOf<Back>()

    fun back(): Boolean {
        val b = backs.lastOrNull { it.enabled } ?: return false
        b.onBack(); return true
    }

    @Composable
    override fun BackHandler(enabled: Boolean, onBack: () -> Unit) {
        val latest = rememberUpdatedState(onBack)
        val entry = androidx.compose.runtime.remember { Back(enabled) { latest.value() } }
        entry.enabled = enabled
        DisposableEffect(entry) {
            backs += entry
            onDispose { backs -= entry }
        }
    }

    private val player = prefs("player")

    /** Player volume, kept between films (0–100, or up to 150 with the boost setting). */
    var volume: Int
        get() = player.getInt("volume", 100)
        set(v) = player.putInt("volume", v)

    /** The main window (the player puts mpv's video and its controls layer on it). */
    var window: java.awt.Window? = null

    /** Closes a playing film at once (its windows sit above the main one), e.g. when quitting. */
    var closePlayer: (() -> Unit)? = null

    /** Set by the window: quits the app like its close button. */
    var onQuit: (() -> Unit)? = null
    override fun quit() { onQuit?.invoke() }

    /** The player's keyboard shortcuts while a film is open (handled at window level). */
    var playerKeys: ((androidx.compose.ui.input.key.Key) -> Boolean)? = null
    /** A key let go while a film is open (the player's lock is opened by holding one). */
    var playerKeyUp: ((androidx.compose.ui.input.key.Key) -> Unit)? = null

    /** Full screen while a film plays (and F11 anywhere). */
    val fullscreen = mutableStateOf(false)
    /** The film in a small window in a corner, over everything else (Main.kt shrinks the window, the player its controls). */
    val smallWindow = mutableStateOf(false)
    override fun wholeScreen(on: Boolean) { fullscreen.value = on }
    // a PC: the picture onto the clipboard, to paste into Instagram, Facebook or a chat in the browser
    override val canSharePicture: Boolean get() = true
    override suspend fun sharePicture(image: androidx.compose.ui.graphics.ImageBitmap, name: String, text: String): String? = runCatching {
        val awt = image.toAwtImage()
        val picture = object : java.awt.datatransfer.Transferable {
            override fun getTransferDataFlavors() = arrayOf(java.awt.datatransfer.DataFlavor.imageFlavor)
            override fun isDataFlavorSupported(f: java.awt.datatransfer.DataFlavor) = f == java.awt.datatransfer.DataFlavor.imageFlavor
            override fun getTransferData(f: java.awt.datatransfer.DataFlavor): Any = awt
        }
        java.awt.Toolkit.getDefaultToolkit().systemClipboard.setContents(picture, null)
        "copied"
    }.getOrNull()
    // their year in films, saved in the Pictures folder (Pictures/Sykino)
    override val canSavePicture: Boolean get() = true
    override suspend fun savePicture(image: androidx.compose.ui.graphics.ImageBitmap, name: String): String? = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val png = org.jetbrains.skia.Image.makeFromBitmap(image.asSkiaBitmap())
            .encodeToData(org.jetbrains.skia.EncodedImageFormat.PNG)?.bytes ?: return@withContext null
        val pictures = java.io.File(System.getProperty("user.home"), "Pictures").takeIf { it.isDirectory } ?: java.io.File(System.getProperty("user.home"))
        val dir = java.io.File(pictures, "Sykino").apply { mkdirs() }
        java.io.File(dir, "$name.png").writeBytes(png)
        dir.absolutePath.replace(System.getProperty("user.home"), "~")
    }
    private val docker by lazy { DockerApp.find() }
    override val dockerApp: String? get() = docker?.name
    override fun openDocker(): Boolean = docker?.open() ?: false

    @Composable
    override fun Player(api: Jellyfin, settings: Settings, item: Item, fromStart: Boolean, sourceId: String?, onClose: () -> Unit) =
        MpvPlayerScreen(api, settings, item, fromStart, sourceId, this, onClose)
}

private const val MAX_UPDATE_BYTES = 1024L * 1024 * 1024

/** Sykino's release key for PC updates (Ed25519, X.509 DER in base64), the same as packaging/linux/update-key.pub. */
private const val UPDATE_KEY = "MCowBQYDK2VwAyEAgE8ywvNbnKMCS3FXoWVSFLQ0kC1Mkv53RAohKljQB8U="

private val openPrefs = HashMap<String, Prefs>()

/** Writes the settings files, one at a time, off the screen's thread. */
private val prefsWriter = java.util.concurrent.Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "prefs").apply { isDaemon = true } }.also {
    // whatever is still waiting to be written goes out as the app closes (a restart after an update too)
    Runtime.getRuntime().addShutdownHook(Thread({
        synchronized(openPrefs) { openPrefs.values.toList() }.forEach { (it as? FilePrefs)?.flush() }
        // (Linux: and that's the end, see LibC.leaveQuietly)
        LibC.leaveQuietly()
    }, "prefs-flush"))
}

/**
 * A small properties file, written whole (atomically) a moment after a change, on a thread of its own: written at
 * once on the thread that changed it, every step of the volume and every setting tapped waited for the disk, which on
 * a busy or slow drive (a film downloading, a hard disk waking) held up the screen. A burst of changes is one write.
 * A file that can't be read (damaged) or written (a full disk) never stops the app: it carries on with what it has.
 */
private class FilePrefs(private val file: File) : Prefs {
    private val p = Properties().apply {
        if (file.exists()) runCatching { file.inputStream().use { load(it) } }
            .onFailure { System.err.println("settings: ${file.name} couldn't be read ($it), starting it afresh") }
    }
    private val waiting = java.util.concurrent.atomic.AtomicBoolean(false)

    private fun save() {
        if (waiting.compareAndSet(false, true)) runCatching { prefsWriter.schedule({ flush() }, 40, java.util.concurrent.TimeUnit.MILLISECONDS) }
            // the writer is gone (the app is closing): written here
            .onFailure { flush() }
    }

    /** Writes what's waiting, if anything is. */
    fun flush() { if (waiting.getAndSet(false)) write() }

    @Synchronized private fun write() {
        runCatching {
            val tmp = File(file.parentFile, file.name + ".tmp")
            // only this person can read it from the moment it's there (the sign-in is in one of these): made first,
            // empty and private, then filled; Windows keeps a profile's folder private by itself
            runCatching {
                tmp.delete()
                Files.createFile(tmp.toPath(), PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")))
            }
            tmp.outputStream().use { p.store(it, null) }
            runCatching { Files.setPosixFilePermissions(tmp.toPath(), PosixFilePermissions.fromString("rw-------")) }
            runCatching { Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE) }
                // a folder that can't swap a file in one step (some network shares): the plain way
                .recoverCatching { Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING) }.getOrThrow()
        }.onFailure { System.err.println("settings: ${file.name} couldn't be saved ($it)") }
    }

    override fun getString(key: String, def: String?): String? = p.getProperty(key) ?: def
    override fun putString(key: String, value: String?) { if (value == null) p.remove(key) else p.setProperty(key, value); save() }
    override fun getBoolean(key: String, def: Boolean) = p.getProperty(key)?.toBooleanStrictOrNull() ?: def
    override fun putBoolean(key: String, value: Boolean) { p.setProperty(key, value.toString()); save() }
    override fun getInt(key: String, def: Int) = p.getProperty(key)?.toIntOrNull() ?: def
    override fun putInt(key: String, value: Int) { p.setProperty(key, value.toString()); save() }
    override fun getStringSet(key: String): Set<String> =
        p.getProperty(key)?.let { runCatching { JSONArray(it).let { a -> (0 until a.length()).map(a::getString).toSet() } }.getOrNull() } ?: emptySet()
    override fun putStringSet(key: String, value: Set<String>) { p.setProperty(key, JSONArray(value.toList()).toString()); save() }
}
