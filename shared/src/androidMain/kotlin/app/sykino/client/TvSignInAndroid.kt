// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import app.sykino.client.data.TvAsk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/** A TV's sign-in screen says on the Wi-Fi which profile it wants and its code (Android's own mDNS). */
internal fun announceTvSignIn(context: Context, ask: TvAsk): AutoCloseable? {
    val nsd = context.getSystemService(NsdManager::class.java) ?: return null
    val info = NsdServiceInfo().apply {
        serviceName = "Sykino sign-in ${ask.code}"
        serviceType = TvAsk.SERVICE
        // nothing listens on it: the announcement is all there is
        port = 9
        ask.txt.forEach { (k, v) -> setAttribute(k, v.take(200)) }
    }
    val listener = object : NsdManager.RegistrationListener {
        override fun onServiceRegistered(s: NsdServiceInfo) {}
        override fun onRegistrationFailed(s: NsdServiceInfo, code: Int) {}
        override fun onServiceUnregistered(s: NsdServiceInfo) {}
        override fun onUnregistrationFailed(s: NsdServiceInfo, code: Int) {}
    }
    if (runCatching { nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener) }.isFailure) return null
    return AutoCloseable { runCatching { nsd.unregisterService(listener) } }
}

/** A phone listens for TVs asking to be signed in until cancelled, each one resolved for its words. */
internal suspend fun listenForTvSignIns(context: Context, onAsk: (TvAsk) -> Unit) = coroutineScope {
    val nsd = context.getSystemService(NsdManager::class.java) ?: return@coroutineScope
    val found = Channel<NsdServiceInfo>(Channel.UNLIMITED)
    val listener = object : NsdManager.DiscoveryListener {
        override fun onServiceFound(s: NsdServiceInfo) { found.trySend(s) }
        override fun onServiceLost(s: NsdServiceInfo) {}
        override fun onDiscoveryStarted(t: String) {}
        override fun onDiscoveryStopped(t: String) {}
        override fun onStartDiscoveryFailed(t: String, code: Int) {}
        override fun onStopDiscoveryFailed(t: String, code: Int) {}
    }
    val started = withContext(Dispatchers.Main) { runCatching { nsd.discoverServices(TvAsk.SERVICE, NsdManager.PROTOCOL_DNS_SD, listener) }.isSuccess }
    if (!started) return@coroutineScope
    try {
        launch {
            // one at a time: older Androids resolve a single service at once
            for (s in found) {
                val r = withTimeoutOrNull(3000) { resolveOne(nsd, s) } ?: continue
                val txt = r.attributes.mapValues { (_, v) -> v?.toString(Charsets.UTF_8) }
                TvAsk.of(txt)?.let { withContext(Dispatchers.Main) { onAsk(it) } }
            }
        }
        awaitCancellation()
    } finally {
        runCatching { nsd.stopServiceDiscovery(listener) }
        found.close()
    }
}

@Suppress("DEPRECATION")
private suspend fun resolveOne(nsd: NsdManager, info: NsdServiceInfo): NsdServiceInfo? = suspendCancellableCoroutine { cont ->
    runCatching {
        nsd.resolveService(info, object : NsdManager.ResolveListener {
            override fun onServiceResolved(s: NsdServiceInfo) { if (cont.isActive) cont.resume(s) }
            override fun onResolveFailed(s: NsdServiceInfo, code: Int) { if (cont.isActive) cont.resume(null) }
        })
    }.onFailure { if (cont.isActive) cont.resume(null) }
}

/** Sykino's own QR scanner (ZXing, no Google services): the text it read, or null when closed. */
internal suspend fun scanQrCode(activity: androidx.activity.ComponentActivity): String? = suspendCancellableCoroutine { cont ->
    var launcher: androidx.activity.result.ActivityResultLauncher<com.journeyapps.barcodescanner.ScanOptions>? = null
    launcher = activity.activityResultRegistry.register("sykino-scan-${System.nanoTime()}", com.journeyapps.barcodescanner.ScanContract()) { result ->
        launcher?.unregister()
        if (cont.isActive) cont.resume(result.contents)
    }
    cont.invokeOnCancellation { launcher.unregister() }
    launcher.launch(com.journeyapps.barcodescanner.ScanOptions()
        .setDesiredBarcodeFormats(com.journeyapps.barcodescanner.ScanOptions.QR_CODE)
        .setPrompt("Point at the QR code on the TV")
        .setBeepEnabled(false)
        .setOrientationLocked(false))
}
