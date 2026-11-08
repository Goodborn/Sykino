// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalView
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * How much of the film's own picture is black bars at the top and bottom (a wide film stored in a 16:9 frame), as a
 * fraction of its height at each edge. Measured on small copies of the picture now and then, for films and episodes
 * alike; a full-frame logo, recap or titles, or a dark scene, doesn't throw it off (see [burnedBars]).
 */
@Composable
fun rememberBurnedBars(key: Any?, known: Float? = null, onSettled: (Float) -> Unit = {}): State<Float> {
    // [known]: what this series or film was measured with last time, used from the first frame (see Settings.barsFor)
    val bars = remember(key) { mutableFloatStateOf(known ?: 0f) }
    val root = LocalView.current.rootView
    LaunchedEffect(key) {
        val seen = ArrayDeque<Float>()
        var taken = 0
        // soon after the picture starts, then every second until a few agree
        delay(700)
        while (isActive) {
            val frame = findSurface(root)?.let { copyOf(it) }
            frame?.let(::edgeBars)?.let { b ->
                seen.addLast(b); taken++
                if (seen.size > 15) seen.removeFirst()
                // one snapshot alone isn't trusted (a logo, a dark scene); until a second, what's known stays
                if (seen.size >= 2) bars.floatValue = burnedBars(seen.toList())
                if (taken >= 5) onSettled(bars.floatValue)
            }
            frame?.recycle()
            // often at first, then now and then for the rest of the film (a copy of 96 × 216 dots)
            delay(if (taken < 5) 1_000 else if (taken < 8) 3_000 else 20_000)
        }
    }
    return bars
}

private fun findSurface(v: View): SurfaceView? {
    if (v is SurfaceView) return v
    if (v is ViewGroup) for (i in 0 until v.childCount) findSurface(v.getChildAt(i))?.let { return it }
    return null
}

private suspend fun copyOf(s: SurfaceView): Bitmap? {
    if (!s.holder.surface.isValid) return null
    val bmp = Bitmap.createBitmap(96, 216, Bitmap.Config.ARGB_8888)
    return suspendCancellableCoroutine { c ->
        runCatching {
            PixelCopy.request(s, bmp, { r -> c.resume(if (r == PixelCopy.SUCCESS) bmp else { bmp.recycle(); null }) }, Handler(Looper.getMainLooper()))
        }.onFailure { bmp.recycle(); c.resume(null) }
    }
}

private fun edgeBars(b: Bitmap): Float? {
    val px = IntArray(b.width * b.height)
    b.getPixels(px, 0, b.width, 0, 0, b.width, b.height)
    return edgeBars(px, b.width, b.height)
}
