// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import androidx.compose.ui.graphics.asSkiaBitmap
import platform.Foundation.NSData
import platform.Foundation.create
import platform.UIKit.UIApplication
import platform.UIKit.UIInterfaceOrientationMaskAllButUpsideDown
import platform.UIKit.UIInterfaceOrientationMaskLandscape
import platform.UIKit.UIViewController
import platform.UIKit.UIWindowScene
import platform.UIKit.UIWindowSceneGeometryPreferencesIOS
import platform.UIKit.setNeedsUpdateOfSupportedInterfaceOrientations

/** The app's one screen on the iPhone: the view controller everything is shown from, bars, turning and staying awake. */
internal object IosScreen {
    /** Sykino's own view controller (set as it's made). */
    var root: UIViewController? = null

    /** The status bar is hidden (a film, the office's full view). */
    var barsHidden = false
        private set

    /** Only sideways (a film, the office), else any way up but upside down. */
    var landscapeOnly = false
        private set

    /** Whatever is on top now, to show the share sheet or a picker from. */
    fun top(): UIViewController? {
        var vc = root ?: return null
        while (true) vc = vc.presentedViewController ?: return vc
    }

    fun hideBars(on: Boolean) {
        barsHidden = on
        root?.setNeedsStatusBarAppearanceUpdate()
    }

    /** Turns the screen sideways (either way round) for a film, and back to how it's held after. */
    fun landscape(on: Boolean) {
        landscapeOnly = on
        val vc = root ?: return
        vc.setNeedsUpdateOfSupportedInterfaceOrientations()
        val scene = vc.view.window?.windowScene as? UIWindowScene ?: return
        val prefs = UIWindowSceneGeometryPreferencesIOS(if (on) UIInterfaceOrientationMaskLandscape else UIInterfaceOrientationMaskAllButUpsideDown)
        scene.requestGeometryUpdateWithPreferences(prefs, errorHandler = null)
    }

    /** The screen stays on while a film plays. */
    fun keepAwake(on: Boolean) { UIApplication.sharedApplication.idleTimerDisabled = on }
}

@OptIn(ExperimentalForeignApi::class)
internal fun ByteArray.toNSData(): NSData = if (isEmpty()) NSData() else usePinned { NSData.create(bytes = it.addressOf(0), length = size.toULong()) }

@OptIn(ExperimentalForeignApi::class)
internal fun NSData.toBytes(): ByteArray {
    val n = length.toInt()
    if (n == 0) return ByteArray(0)
    return ByteArray(n).also { b -> b.usePinned { platform.posix.memcpy(it.addressOf(0), bytes, length) } }
}

/** A picture drawn by the app as PNG bytes. */
internal fun androidx.compose.ui.graphics.ImageBitmap.pngBytes(): ByteArray? = runCatching {
    org.jetbrains.skia.Image.makeFromBitmap(this.asSkiaBitmap())
        .encodeToData(org.jetbrains.skia.EncodedImageFormat.PNG)?.bytes
}.getOrNull()
