// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.data

/** The two monitors someone can put next to the server, each with a Remove of its own. */
enum class Monitor(val label: String) { Goodiecat("Goodiecat"), Office("GoodieOffice") }

/** What of the server is on this PC: [running] of its [total] programs run, and the [monitors] that are here. */
data class PcState(val running: Int, val total: Int, val monitors: Set<Monitor>)

/**
 * The server's programs on this computer (the PC app only): Jellyfin, the automation apps and the two monitors, all
 * stopped with one button when the PC is needed for something else, and started again with another. They stay off,
 * after a restart too, until they're started here. Only what's known to be the server's is touched: anything else in
 * Docker is left alone.
 */
interface ThisPc {
    /** They were stopped here on purpose (remembered when Sykino closes). */
    val off: Boolean
    /** What this PC asks before its Jellyfin stops or starts, to be said beforehand; null when it asks nothing. */
    suspend fun asks(): String? = null
    /** Whether [url] is this very computer. */
    suspend fun isHere(url: String): Boolean
    /** What's here, for the Jellyfin at [server] (on this PC, see [isHere]) and the apps connected to it ([links]). */
    suspend fun look(server: String, links: List<ServiceLink>): PcState
    /** Stops all that runs, as [look] sees it. Null when it's off, else the problem in words. */
    suspend fun stop(server: String, links: List<ServiceLink>): String?
    /** Starts what [stop] stopped, and waits for Jellyfin to answer. Null when done, else the problem in words. */
    suspend fun start(): String?
    /** The port each monitor here is reached on, whatever was picked when it was put here. */
    suspend fun ports(): Map<Monitor, Int> = emptyMap()
    /** Takes [monitor] off this PC, with [settings] its settings too. Null when done, else the problem in words. */
    suspend fun remove(monitor: Monitor, settings: Boolean): String?
}
