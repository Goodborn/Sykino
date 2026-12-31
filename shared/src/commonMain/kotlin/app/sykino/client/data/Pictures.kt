// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.data

import app.sykino.sys.Http

/**
 * How posters, backdrops and faces are fetched and kept, the same on every device. The picture library on its
 * own fetched only 5 at a time from a server, so a film page's backdrop waited behind its cast and the rows
 * still loading under it (slowest over Tailscale, where each one takes longer), and the PC kept them in the
 * temp folder, which Linux holds in memory and empties at every restart.
 */
object Pictures {
    private val client by lazy { Http(connectMs = 6_000, readMs = 30_000) }

    /** Makes [loader] the app's picture loader, before anything is drawn. */
    fun install(dir: okio.Path?, memoryBytes: Long? = null) { coil3.SingletonImageLoader.setSafe { loader(it, dir, memoryBytes = memoryBytes) } }

    /**
     * The app's picture loader; [dir] is where pictures are kept between runs (null: the platform's own place, which
     * on a phone or TV is Android's cache, cleared by Android when space runs low). Never more than [maxBytes] there:
     * when full, the pictures looked at longest ago go. 300 MB holds a few thousand films' posters and backdrops.
     */
    fun loader(context: coil3.PlatformContext, dir: okio.Path?, maxBytes: Long = 300L * 1024 * 1024, memoryBytes: Long? = null): coil3.ImageLoader =
        coil3.ImageLoader.Builder(context)
            // (Ktor on every device: OkHttp's 64 at a time, 16 to a server, its connections kept open, on the JVM)
            .components {
                // a film poster that came by way of Seerr's relay is kept under TMDB's own address: with Seerr or the
                // internet out of reach, or Seerr at another address, the copy on the device is still found
                add(coil3.intercept.Interceptor { chain ->
                    val url = chain.request.data as? String
                    val own = url?.let(::tmdbAddress)
                    if (own == null || own == url || chain.request.diskCacheKey != null) chain.proceed()
                    else chain.withRequest(chain.request.newBuilder().diskCacheKey(own).build()).proceed()
                })
                add(coil3.network.ktor3.KtorNetworkFetcherFactory(httpClient = { client.ktor }))
            }
            .apply {
                if (memoryBytes != null) memoryCache { coil3.memory.MemoryCache.Builder().maxSizeBytes(memoryBytes).build() }
                if (dir != null) diskCache {
                    coil3.disk.DiskCache.Builder().directory(dir).maxSizeBytes(maxBytes).build()
                }
            }
            .build()

    /**
     * A picture's width rounded up to one of a few steps, so the same poster is asked for at the same size
     * whatever the window's width: the server makes each size once and keeps it, and so does the device. A
     * low-memory device asks for no wider than [DeviceClass.pictureMaxWidth].
     */
    fun step(width: Int): Int = minOf(width, DeviceClass.pictureMaxWidth).let { w -> STEPS.firstOrNull { it >= w } ?: w }
    private val STEPS = intArrayOf(80, 120, 160, 240, 320, 400, 480, 600, 720, 800, 960, 1120, 1280, 1600, 1920, 2560, 3840)
}
