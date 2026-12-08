// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.data

import app.sykino.sys.fmt
import kotlin.concurrent.Volatile

/**
 * How much this phone, TV or computer has to work with (its memory and processor), learnt once at the start from the
 * device itself, so Sykino sizes what it keeps to the device it's on: a 1 GB TV stick keeps fewer pages built, smaller
 * pictures and a shorter stretch of the film ahead in memory; a strong PC keeps more of the film ahead, to ride out a
 * slow network. Nothing is tied to a make or model, a PC, phone or TV alike: only what this device reports. (How fast
 * it draws is learnt separately, from its own frames: [app.sykino.client.ui.DrawSpeed].)
 */
object DeviceClass {
    enum class Tier { Low, Mid, High }

    /** Mid until the device says otherwise (background work that runs without the app's screen keeps that). */
    @Volatile var tier = Tier.Mid
        private set
    /** the device's memory, in MB (0: unknown) */
    @Volatile var ramMb = 0L
        private set
    /** the most memory this app may use for itself, in MB (Android's per-app limit, Java's largest heap on a PC) */
    @Volatile var heapMb = 0L
        private set
    @Volatile var cores = Runtime.getRuntime().availableProcessors()
        private set

    val low get() = tier == Tier.Low
    val high get() = tier == Tier.High

    /**
     * Truly short of memory: Android's own low-memory devices, 1–1.5 GB TV sticks, an app limit of 128 MB or less, a
     * PC under 4 GB. Only these give up picture sharpness; a 2 GB TV box (the usual Google TV) keeps full pictures.
     */
    @Volatile var tight = false
        private set

    /**
     * What the device reports: [ramBytes] its memory, [heapBytes] what this app may use, [lowRam] Android's own word that
     * it's a low-memory device. [pc]: a computer, which runs the desktop and other apps beside Sykino, so it needs more
     * memory to count as roomy than a phone or TV does.
     */
    fun learn(ramBytes: Long, heapBytes: Long, cores: Int, lowRam: Boolean = false, pc: Boolean = false) {
        ramMb = ramBytes.coerceAtLeast(0) / (1L shl 20)
        heapMb = heapBytes.coerceAtLeast(0) / (1L shl 20)
        this.cores = cores.coerceAtLeast(1)
        val gb = ramMb / 1024.0
        tight = lowRam || (ramMb in 1 until (if (pc) 3900L else 1600L)) || (!pc && heapMb in 1..128)
        tier = when {
            lowRam || this.cores <= 2 -> Tier.Low
            ramMb == 0L -> Tier.Mid
            pc && gb < 5.5 -> Tier.Low
            !pc && (gb < 2.2 || (heapMb in 1 until 150)) -> Tier.Low
            pc && gb >= 15 && this.cores >= 8 -> Tier.High
            !pc && gb >= 5.5 && this.cores >= 6 && heapMb >= 256 -> Tier.High
            else -> Tier.Mid
        }
    }

    /** How many pages under the top one stay built (besides the first), for an instant Back; each holds its rows. */
    val pagesKeptUnder: Int get() = when { tight -> 1; low -> 2; else -> 3 }

    /**
     * The widest picture asked of the server. A device truly short of memory ([tight]) decodes a full-width backdrop at
     * 1280 at most (3.7 MB in memory, not 8 at 1920, nor 33 at 4K): shown dimmed behind a page, the difference can't be
     * seen from a sofa, and it no longer pushes the posters out of memory.
     */
    val pictureMaxWidth: Int get() = if (tight) 1280 else Int.MAX_VALUE

    /** How many films Home's genre rows are picked from: a random sample, read and sorted each time Home loads. */
    val genreSample: Int get() = if (low) 600 else 1500

    /**
     * How much of the film is fetched ahead into memory by the phone or TV player, in bytes: about a third of what the
     * app may use, between 32 and 160 MB (Media3's own fixed 130 MB for video left a 1 GB TV stick's 128 MB app limit
     * with nothing for the screen, and a 4K film there could run it out of memory).
     */
    val playerBufferBytes: Int get() =
        (if (heapMb > 0) (heapMb * 0.35).toLong() shl 20 else 96L shl 20).coerceIn(32L shl 20, 160L shl 20).toInt()

    /** How far ahead the phone or TV player fetches, in ms (the byte cap above still holds for big 4K files). */
    val playerAheadMs: Int get() = if (low) 50_000 else 120_000

    /** The PC player's memory for the film ahead and behind (mpv's cache), as mpv takes it: by how much memory the PC has. */
    val mpvAhead: String get() = when { low -> "150MiB"; high -> "600MiB"; else -> "300MiB" }
    val mpvBehind: String get() = when { low -> "40MiB"; high -> "150MiB"; else -> "100MiB" }

    /** For the log and a problem report. */
    override fun toString() = "$tier${if (tight) ", tight" else ""} (${if (ramMb > 0) "%.1f GB".fmt(ramMb / 1024.0) else "? GB"} memory, " +
        "${if (heapMb > 0) "$heapMb MB" else "?"} for the app, $cores cores)"
}
