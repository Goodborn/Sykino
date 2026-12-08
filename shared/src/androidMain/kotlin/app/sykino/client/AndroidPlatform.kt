// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import androidx.compose.foundation.layout.isImeVisible
import coil3.request.allowHardware
import android.app.PendingIntent
import android.app.UiModeManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageInstaller
import android.content.res.Configuration
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Build
import android.provider.Settings as AndroidSettings
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.asAndroidBitmap
import app.sykino.client.data.Item
import app.sykino.client.data.Jellyfin
import app.sykino.client.data.Settings
import app.sykino.client.data.Updater
import java.security.KeyStore
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request

class AndroidPlatform(
    private val context: Context,
    override val versionName: String,
    override val versionCode: Long,
    /** False in the Google Play version: Play does the updating. */
    override val canUpdate: Boolean = true,
) : Platform {
    override val deviceName: String = Build.MODEL ?: "Android"
    override val isTv: Boolean =
        (context.getSystemService(Context.UI_MODE_SERVICE) as UiModeManager).currentModeType == Configuration.UI_MODE_TYPE_TELEVISION
    override val updateChannel = "android"
    // Sykino Beta is app.sykino.beta (app/build.gradle.kts)
    override val beta = context.packageName.endsWith(".beta")
    override var onForeground: (() -> Unit)? = null

    init {
        // a film cast to a TV: its controls on the lock screen and in the notifications, until it ends
        if (!isTv) app.sykino.client.cast.Casting.onSession = { if (it != null) CastService.start(context.applicationContext) }
        // Chromecasts: also the phone's own search
        if (!isTv) app.sykino.client.cast.CastFinder.systemSearch = { type, ms -> systemCastSearch(context.applicationContext, type, ms) }
    }
    // phones only: a TV has little storage and is always at home
    override val downloads: app.sykino.client.data.Downloads? by lazy { if (isTv) null else AndroidDownloads(context, prefs("downloads")) }

    // a phone: their year in films saved with the phone's pictures (Pictures/Sykino), no permission needed
    override val canSavePicture: Boolean get() = !isTv
    override suspend fun savePicture(image: androidx.compose.ui.graphics.ImageBitmap, name: String): String? = withContext(Dispatchers.IO) {
        var bmp = image.asAndroidBitmap()
        // a picture drawn on the graphics chip can't be written out as it is
        if (bmp.config == android.graphics.Bitmap.Config.HARDWARE) bmp = bmp.copy(android.graphics.Bitmap.Config.ARGB_8888, false)
        if (Build.VERSION.SDK_INT >= 29) {
            val values = android.content.ContentValues().apply {
                put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, "$name.png")
                put(android.provider.MediaStore.Images.Media.MIME_TYPE, "image/png")
                put(android.provider.MediaStore.Images.Media.RELATIVE_PATH, android.os.Environment.DIRECTORY_PICTURES + "/Sykino")
            }
            val cr = context.contentResolver
            val uri = cr.insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return@withContext null
            cr.openOutputStream(uri)?.use { bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) } ?: return@withContext null
            "Pictures/Sykino"
        } else {
            val dir = java.io.File(context.getExternalFilesDir(android.os.Environment.DIRECTORY_PICTURES), "Sykino").apply { mkdirs() }
            java.io.FileOutputStream(java.io.File(dir, "$name.png")).use { bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
            "Sykino's pictures folder"
        }
    }

    // a phone: the share menu, with the picture (Instagram, Facebook, WhatsApp, Messages… whatever the phone has)
    override val canSharePicture: Boolean get() = !isTv
    override suspend fun sharePicture(image: androidx.compose.ui.graphics.ImageBitmap, name: String, text: String): String? {
        val uri = withContext(Dispatchers.IO) {
            var bmp = image.asAndroidBitmap()
            if (bmp.config == android.graphics.Bitmap.Config.HARDWARE) bmp = bmp.copy(android.graphics.Bitmap.Config.ARGB_8888, false)
            val dir = java.io.File(context.cacheDir, "share").apply { mkdirs() }
            val file = java.io.File(dir, "$name.png")
            java.io.FileOutputStream(file).use { bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
            androidx.core.content.FileProvider.getUriForFile(context, context.packageName + ".updates", file)
        }
        val send = Intent(Intent.ACTION_SEND).setType("image/png").putExtra(Intent.EXTRA_STREAM, uri).putExtra(Intent.EXTRA_TEXT, text)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData = android.content.ClipData.newRawUri(null, uri)
        context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION))
        return "shared"
    }

    // a TV: Continue watching on the TV's own home screen too
    override fun continueWatching(api: Jellyfin, items: List<Item>) {
        if (!isTv) return
        if (items.isEmpty()) WatchNext.clear(context) else WatchNext.sync(context, api, items)
    }

    // a TV: the phone casting to it turns its sound up and down (the TV's own volume, HDMI-CEC sound bars too)
    override val deviceVolume: DeviceVolume? = if (!isTv) null else object : DeviceVolume {
        private val audio = context.getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager
        private val max get() = audio.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        override var level: Int
            get() = audio.getStreamVolume(android.media.AudioManager.STREAM_MUSIC) * 100 / max
            set(v) { runCatching { audio.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, (v.coerceIn(0, 100) * max + 50) / 100, android.media.AudioManager.FLAG_SHOW_UI) } }
        override var muted: Boolean
            get() = audio.isStreamMute(android.media.AudioManager.STREAM_MUSIC)
            set(m) { runCatching { audio.adjustStreamVolume(android.media.AudioManager.STREAM_MUSIC,
                if (m) android.media.AudioManager.ADJUST_MUTE else android.media.AudioManager.ADJUST_UNMUTE, android.media.AudioManager.FLAG_SHOW_UI) } }
    }

    @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
    @androidx.compose.runtime.Composable
    override fun keyboardShown(): Boolean = androidx.compose.foundation.layout.WindowInsets.isImeVisible

    override fun deviceAbilities(): app.sykino.client.data.DeviceAbilities? = runCatching { DeviceCaps.abilities(context) }.getOrNull()

    override fun prefs(name: String): Prefs = AndroidPrefs(context.getSharedPreferences(name, Context.MODE_PRIVATE))
    // this app's own lines from the system log (no permission needed for its own)
    override fun recentLog(): String = runCatching {
        val p = Runtime.getRuntime().exec(arrayOf("logcat", "-d", "-t", "1500", "--pid", android.os.Process.myPid().toString()))
        p.inputStream.bufferedReader().use { it.readText() }
    }.getOrDefault("")

    override fun openUrl(url: String) {
        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    override val unmetered: Boolean get() = runCatching {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
        cm.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_NOT_METERED) == true
    }.getOrDefault(false)

    override fun multicastLock(): AutoCloseable? {
        val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager ?: return null
        val lock = wifi.createMulticastLock("sykino-discovery").apply { setReferenceCounted(false); acquire() }
        return AutoCloseable { if (lock.isHeld) lock.release() }
    }

    override fun readyAlertsChanged(on: Boolean) {
        // Android 13 and later ask once before an app may show notifications: Sykino says why first
        if (on && ReadyAlerts.enabled(context) && notificationsBlocked)
            app.sykino.client.ui.NotifyAsk.ask("When a film you asked for is ready, this phone tells you.")
        ReadyAlerts.sync(context)
    }

    override fun paintable(b: coil3.request.ImageRequest.Builder) = b.allowHardware(false)
    override val notificationsBlocked: Boolean get() = Build.VERSION.SDK_INT >= 33 && !isTv &&
        context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED

    override fun askNotifications() {
        (context as? android.app.Activity)?.requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 71)
    }

    override fun notifyReady(films: List<app.sykino.client.data.FilmRequest>) = ReadyAlerts.notifyNow(context, films)

    // While Sykino is open its own card tells of requests (a phone notification popping up as the app opened only got
    // in the way); this makes sure the phone's look with Sykino closed is set going.
    // (off the thread that draws: it reads the saved sign-in and talks to Android's alarm and job services)
    override suspend fun tellAsks(api: Jellyfin): Boolean = withContext(Dispatchers.Default) {
        RequestAlerts.sync(context)
        false
    }

    override fun announceSignIn(ask: app.sykino.client.data.TvAsk): AutoCloseable? = announceTvSignIn(context.applicationContext, ask)

    override suspend fun listenForTvs(onAsk: (app.sykino.client.data.TvAsk) -> Unit) {
        if (!isTv) listenForTvSignIns(context.applicationContext, onAsk)
    }

    override val canScan: Boolean get() = !isTv && context is androidx.activity.ComponentActivity

    override suspend fun scanQr(): String? = (context as? androidx.activity.ComponentActivity)?.let { scanQrCode(it) }

    override val backgroundLimited: Boolean
        get() = !isTv && Build.VERSION.SDK_INT >= 28 &&
            context.getSystemService(android.app.ActivityManager::class.java)?.isBackgroundRestricted == true

    // Xiaomi keeps Autostart as its own app op (10008), which only its hidden check can read
    override val autostartOff: Boolean
        get() = !isTv && Build.MANUFACTURER.equals("Xiaomi", ignoreCase = true) && runCatching {
            val ops = context.getSystemService(android.app.AppOpsManager::class.java)
            val check = android.app.AppOpsManager::class.java.getMethod("checkOpNoThrow", Int::class.java, Int::class.java, String::class.java)
            check.invoke(ops, 10008, android.os.Process.myUid(), context.packageName) != android.app.AppOpsManager.MODE_ALLOWED
        }.getOrDefault(false)

    override fun openBackgroundSettings() {
        if (autostartOff && runCatching {
            context.startActivity(android.content.Intent().setClassName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity")
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
        }.isSuccess) return
        runCatching {
            context.startActivity(android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                android.net.Uri.fromParts("package", context.packageName, null)).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    /** Android asks once per app before it may install updates ("Install unknown apps"). */
    override fun canInstallUpdates() = context.packageManager.canRequestPackageInstalls()

    override fun requestInstallPermission() {
        context.startActivity(
            Intent(AndroidSettings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    /** Downloads the APK (cached for retries) and waits for Android's installer. Null on success, else a message. */
    // Android closes the app the moment its update is installed (the card says so first)
    override suspend fun installUpdate(api: Jellyfin, update: Updater.Update, onProgress: (Float) -> Unit): String? = withContext(Dispatchers.IO) {
        val dir = java.io.File(context.cacheDir, "updates").apply { mkdirs() }
        val file = java.io.File(dir, "update-${update.versionCode}.apk")
        dir.listFiles { f -> f != file }?.forEach { it.delete() }
        fun sha(f: java.io.File): String {
            val d = MessageDigest.getInstance("SHA-256")
            f.inputStream().use { input -> val buf = ByteArray(64 * 1024); while (true) { val n = input.read(buf); if (n < 0) break; d.update(buf, 0, n) } }
            return d.digest().joinToString("") { "%02x".format(it) }
        }
        try {
            val ready = file.exists() && (update.sha256 == null || sha(file).equals(update.sha256, ignoreCase = true))
            if (!ready) {
                val part = java.io.File(dir, file.name + ".part")
                app.sykino.sys.JvmHttp.client.newCall(Request.Builder().url(update.apkUrl).build()).execute().use { res ->
                    if (!res.isSuccessful) return@withContext "Download failed (${res.code})."
                    val total = res.body.contentLength().coerceAtLeast(1)
                    part.outputStream().use { out ->
                        res.body.byteStream().use { input ->
                            val buf = ByteArray(64 * 1024)
                            var done = 0L
                            while (true) {
                                val n = input.read(buf)
                                if (n < 0) break
                                // (Sykino is well under this: an answer that never ends doesn't fill the phone)
                                if (done + n > 1024L * 1024 * 1024) throw java.io.IOException("update too big")
                                out.write(buf, 0, n)
                                done += n
                                onProgress((done.toFloat() / total).coerceAtMost(0.99f))
                            }
                        }
                    }
                }
                // Android also refuses an APK signed with another key; this catches a damaged download early
                if (update.sha256 != null && !sha(part).equals(update.sha256, ignoreCase = true)) {
                    part.delete()
                    return@withContext "The download was damaged. Try again."
                }
                part.renameTo(file)
            }
            // the start-up profile for this Android, so the new version is compiled as it installs (small; the update
            // goes ahead without it if it can't be had)
            val profile = update.profiles.filter { it.sdk <= Build.VERSION.SDK_INT }.maxByOrNull { it.sdk }?.let { p ->
                runCatching {
                    val f = java.io.File(dir, "update-${update.versionCode}.dm")
                    app.sykino.sys.JvmHttp.client.newCall(Request.Builder().url(p.url).build()).execute().use { res ->
                        if (!res.isSuccessful) return@runCatching null
                        f.outputStream().use { out -> res.body.byteStream().use { it.copyTo(out) } }
                    }
                    f.takeIf { sha(it).equals(p.sha256, ignoreCase = true) }
                }.getOrNull()
            }
            onProgress(1f)

            val installer = context.packageManager.packageInstaller
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                setAppPackageName(context.packageName)
                setSize(file.length())
                if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            }
            val id = installer.createSession(params)
            val answer = kotlinx.coroutines.CompletableDeferred<String?>()
            pendingInstalls[id] = answer
            try {
                installer.openSession(id).use { session ->
                    session.openWrite("Sykino.apk", 0, file.length()).use { out ->
                        file.inputStream().use { it.copyTo(out, 64 * 1024) }
                        session.fsync(out)
                    }
                    // named as the APK is, which is how Android pairs the two
                    if (profile != null) runCatching {
                        session.openWrite("Sykino.dm", 0, profile.length()).use { out ->
                            profile.inputStream().use { it.copyTo(out) }
                            session.fsync(out)
                        }
                    }
                    val intent = Intent(context, InstallResultReceiver::class.java).setPackage(context.packageName)
                    val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                    session.commit(PendingIntent.getBroadcast(context, id, intent, flags).intentSender)
                }
            } catch (e: Exception) {
                pendingInstalls.remove(id)
                runCatching { installer.abandonSession(id) }
                throw e
            }
            // Android's own screens (and Google's check) come up now; on success this app is replaced
            val result = kotlinx.coroutines.withTimeoutOrNull(15 * 60_000L) { answer.await() }
            pendingInstalls.remove(id)
            if (result == STOPPED) {
                // some phones (Google's check) stop this kind of install: hand the file to Android's
                // normal installer instead, the same way as opening it from Files
                withContext(Dispatchers.Main) { openInInstaller(file) }
                null
            } else result
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            // no addresses or ports in front of people: the download failed, it'll be offered again
            "The update couldn't be downloaded. Try again in a moment."
        }
    }

    private fun openInInstaller(apk: java.io.File) {
        val uri = androidx.core.content.FileProvider.getUriForFile(context, "${context.packageName}.updates", apk)
        context.startActivity(
            Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    override fun quit() { (context as? android.app.Activity)?.finishAffinity() }

    @Composable
    override fun BackHandler(enabled: Boolean, onBack: () -> Unit) = androidx.activity.compose.BackHandler(enabled, onBack)

    /** How the screen was turned before [wholeScreen] turned it sideways; put back after. */
    private var turnedFrom: Int? = null
    private val turnBack = android.os.Handler(android.os.Looper.getMainLooper())

    override fun wholeScreen(on: Boolean) {
        val activity = context as? android.app.Activity ?: return
        val window = activity.window ?: return
        // like a video: a phone or tablet turns sideways (either way round, as it's held), and back afterwards
        if (!isTv) {
            // turning back waits a moment: the page built afresh for the new width asks for full screen again
            // straight after, and the phone shouldn't swing upright and sideways again in between
            turnBack.removeCallbacksAndMessages(null)
            if (on && turnedFrom == null) {
                turnedFrom = activity.requestedOrientation
                activity.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            } else if (!on) turnBack.postDelayed({ turnedFrom?.let { activity.requestedOrientation = it; turnedFrom = null } }, 300)
        }
        val c = androidx.core.view.WindowCompat.getInsetsController(window, window.decorView)
        c.systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (on) c.hide(androidx.core.view.WindowInsetsCompat.Type.systemBars()) else c.show(androidx.core.view.WindowInsetsCompat.Type.systemBars())
        if (on) window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) else window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    @Composable
    override fun Player(api: Jellyfin, settings: Settings, item: Item, fromStart: Boolean, sourceId: String?, onClose: () -> Unit) =
        PlayerScreen(api, settings, item, fromStart, sourceId, onClose)
}

/** Answer meaning "the install was stopped": the app then falls back to Android's normal installer. */
internal const val STOPPED = "\u0000stopped"

/** Installs waiting for Android's answer, by session id. */
internal val pendingInstalls = java.util.concurrent.ConcurrentHashMap<Int, kotlinx.coroutines.CompletableDeferred<String?>>()

/** Shows Android's install confirmation when asked, and passes the final answer back to the update card. */
class InstallResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1)
        when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, -999)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                else intent.getParcelableExtra(Intent.EXTRA_INTENT)
                confirm?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)?.let { context.startActivity(it) }
            }
            PackageInstaller.STATUS_SUCCESS -> pendingInstalls.remove(id)?.complete(null)
            else -> {
                val msg = when (status) {
                    PackageInstaller.STATUS_FAILURE_ABORTED -> STOPPED
                    PackageInstaller.STATUS_FAILURE_BLOCKED -> "Android blocked the install. Tap Update again, then allow it."
                    PackageInstaller.STATUS_FAILURE_STORAGE -> "Not enough free space for the update."
                    PackageInstaller.STATUS_FAILURE_CONFLICT, PackageInstaller.STATUS_FAILURE_INCOMPATIBLE ->
                        "This update doesn't fit the installed app (${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: status})."
                    else -> "Update failed (${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: status})."
                }
                pendingInstalls.remove(id)?.complete(msg)
            }
        }
    }
}

/** SharedPreferences, with the sign-in token encrypted by a key that never leaves the phone's keystore. */
private class AndroidPrefs(private val p: SharedPreferences) : Prefs {
    override fun getString(key: String, def: String?): String? {
        val raw = p.getString(key, null) ?: return def
        if (key !in SECRET) return raw
        if (!raw.startsWith(TAG)) {
            // stored before encryption existed: encrypt it now
            putString(key, raw)
            return raw
        }
        return Vault.open(raw.removePrefix(TAG)) ?: def
    }

    override fun putString(key: String, value: String?) {
        val stored = if (key in SECRET && !value.isNullOrEmpty()) Vault.seal(value)?.let { TAG + it } else value
        p.edit().putString(key, stored).apply()
    }

    override fun getBoolean(key: String, def: Boolean) = p.getBoolean(key, def)
    override fun putBoolean(key: String, value: Boolean) = p.edit().putBoolean(key, value).apply()
    override fun getInt(key: String, def: Int) = p.getInt(key, def)
    override fun putInt(key: String, value: Int) = p.edit().putInt(key, value).apply()
    override fun getStringSet(key: String): Set<String> = p.getStringSet(key, emptySet())!!.toSet()
    override fun putStringSet(key: String, value: Set<String>) = p.edit().putStringSet(key, value).apply()

    companion object {
        val SECRET = setOf("token")
        const val TAG = "k1:"
    }
}

/** AES-GCM with a key kept in the Android Keystore. If the key is ever lost, the user just signs in again. */
private object Vault {
    private const val ALIAS = "sykino-session"

    // The key and what it last opened, kept while the app runs. Every look for requests (once a minute for an admin,
    // and each time the app comes or goes) reads the sign-in afresh, and each read asked the phone's keystore to find
    // the key and open the token again: several trips to another process, on the thread that draws the screen.
    @Volatile private var kept: SecretKey? = null
    private val opened = java.util.concurrent.ConcurrentHashMap<String, String>()

    private fun key(): SecretKey {
        kept?.let { return it }
        return findKey().also { kept = it }
    }

    private fun findKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return gen.generateKey()
    }

    fun seal(plain: String): String? = runCatching {
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        Base64.encodeToString(c.iv + c.doFinal(plain.toByteArray()), Base64.NO_WRAP)
    }.onFailure { kept = null }.getOrNull()?.also { remember(it, plain) }

    fun open(sealed: String): String? = opened[sealed] ?: runCatching {
        val bytes = Base64.decode(sealed, Base64.NO_WRAP)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, 12))
        String(c.doFinal(bytes, 12, bytes.size - 12))
    // (a key that stopped working is looked up again next time, not kept)
    }.onFailure { kept = null }.getOrNull()?.also { remember(sealed, it) }

    /** Only the sign-in in use: an older one (signed out, another profile) isn't kept in memory. */
    private fun remember(sealed: String, plain: String) { opened.clear(); opened[sealed] = plain }
}
