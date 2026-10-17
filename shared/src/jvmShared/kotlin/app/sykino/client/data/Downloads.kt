// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.data

/** A film or episode kept on this device for offline viewing. */
data class Download(
    val item: Item,
    /** 0..1 while downloading; 1 when done. */
    val progress: Float,
    val done: Boolean,
    val failed: Boolean,
    val bytes: Long,
    /** The poster, saved next to the file. */
    val poster: String?,
)

/** Downloads on this device (phones); the admin allows them per person on the server. */
interface Downloads {
    /** Everything downloaded or downloading, newest first. */
    fun all(): List<Download>
    fun get(itemId: String): Download? = all().firstOrNull { it.item.id == itemId }
    /** Starts downloading the original file; null when it started, else a message. */
    suspend fun start(api: Jellyfin, item: Item): String?
    /** Stops a download or deletes the file. */
    fun remove(itemId: String)
    /** A finished download's file, for the player. */
    fun file(itemId: String): String?

    /** Where the film was left while offline; sent to the server by [sync]. */
    fun rememberPosition(itemId: String, positionMs: Long, played: Boolean)
    fun position(itemId: String): Long?
    /** Sends offline watch progress to the server once it can be reached. */
    suspend fun sync(api: Jellyfin)
}
