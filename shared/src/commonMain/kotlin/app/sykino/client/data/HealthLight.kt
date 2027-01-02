// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.data

import app.sykino.sys.nowMs
import app.sykino.sys.synced
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * The one dot on an admin's Home: green when everything is fine; orange or red with one plain sentence ("Downloads
 * stopped: the VPN isn't connected") and a Fix button that opens where it's put right. Worked out once a minute by
 * the open app from the automation's health and the films' drive.
 */
object HealthLight {
    enum class Level { Green, Orange, Red }
    /** Where Fix goes: the automation's Health page, the films to free up space with, or the Sources page. */
    enum class Fix { Health, FreeUp, Sources }
    data class Light(val level: Level, val sentence: String? = null, val fix: Fix? = null)

    /** The light now; null until first known, or for anyone not an admin with automation. */
    var now by mutableStateOf<Light?>(null)
    /** Fix pressed for the drive: the app opens Free up space. */
    var freeUp by mutableStateOf(false)
    /** The dot was tapped: its sentence and Fix show over the whole screen (drawn at the app's root, not in the bar). */
    var asking by mutableStateOf(false)
    /** The films' drive as last looked at, for a fresh look from elsewhere (the Health page, a tap on the dot). */
    var disk: DiskGuard.State? = null
    /** Background looks in a row that found something wrong, and when the first of them was. */
    private var strikes = 0
    private var firstStrike = 0L
    private var lastStrike = 0L

    /**
     * A look in the background: all fine shows at once, but something wrong only once three looks in a row over at
     * least [PATIENCE] found it (a slow answer, a restart, or a phone just waking up and back on its Wi-Fi isn't a fault).
     */
    fun looked(l: Light) {
        if (l.level == Level.Green) { now = l; strikes = 0; return }
        val t = nowMs()
        // a long gap (the app was put away) starts the count again: looks from before it say nothing about now
        if (strikes == 0 || t - lastStrike > 10 * 60_000L) { strikes = 0; firstStrike = t }
        strikes++
        lastStrike = t
        if (strikes >= 3 && t - firstStrike >= PATIENCE) now = l
    }

    /** A fresh look the owner asked for (the Health page, a tap on the dot): it's what the dot says from now. */
    fun checked(l: Light) {
        now = l
        if (l.level == Level.Green) strikes = 0
    }

    private const val PATIENCE = 3 * 60_000L
    /** How long an update is given: Sykino just started (perhaps just updated), or a service updating itself. */
    private const val SETTLE = 5 * 60_000L
    /** When this run of Sykino started (tests move it back, past the first minutes' wait). */
    internal var started = nowMs()
    /** Per service: the version last seen answering, and until when it's left alone (it updated, or is updating). */
    private val versions = HashMap<String, String>()
    private val settling = HashMap<String, Long>()

    /**
     * Services given time after an update: while one says it's updating and for [SETTLE] after, and when it
     * answers with a new version (it just updated; its first minutes can still be rocky). Sykino itself, just
     * started or updated, waits [SETTLE] before calling anything down: the network and the services catch up.
     */
    private fun settled(all: List<ServiceHealth>): List<ServiceHealth> = synced(versions) {
        val t = nowMs()
        if (t - started < SETTLE) return all.filter { it.ok }
        for (h in all) {
            val key = "${h.link.service}|${h.link.base}"
            if (h.updating) settling[key] = t + SETTLE
            val v = h.version?.takeIf { h.ok && it.isNotBlank() } ?: continue
            if (versions.put(key, v).let { it != null && it != v }) settling[key] = t + SETTLE
        }
        all.filter { it.ok || (settling["${it.link.service}|${it.link.base}"] ?: 0L) <= t }
    }

    /** The worst thing wrong, said plainly; red stops films coming in, orange is something to look at. */
    fun of(all: List<ServiceHealth>, disk: DiskGuard.State?, sources: Boolean? = null): Light {
        // what only the server's own computer can see isn't a fault seen from here, nor a service given time to update or to start
        val health = settled(all).filter { !it.onlyOnServer && !it.starting }
        fun down(s: Service) = health.firstOrNull { it.link.service == s && !it.ok }
        val downloader = health.firstOrNull { it.link.service.downloads && it.link.service != Service.Vpn && !it.ok }
        return when {
            down(Service.Vpn) != null -> Light(Level.Red, "Downloads paused by the kill switch: the VPN isn't connected", Fix.Health)
            downloader != null -> Light(Level.Red, "Downloads stopped: ${downloader.link.service.label} isn't answering", Fix.Health)
            disk?.paused == true -> Light(Level.Red, "Downloads paused: the drive is nearly full (${sizeWords(disk.free)} left)", Fix.FreeUp)
            down(Service.Radarr) != null -> Light(Level.Red, "New films can't come in: Radarr isn't answering", Fix.Health)
            down(Service.Sonarr) != null -> Light(Level.Red, "New episodes can't come in: Sonarr isn't answering", Fix.Health)
            down(Service.Seerr) != null -> Light(Level.Orange, "Requests can't be made: Seerr isn't answering", Fix.Health)
            down(Service.Prowlarr) != null -> Light(Level.Orange, "Downloads can't be found: Prowlarr isn't answering", Fix.Health)
            // a new setup has none (Sykino comes with none): requests are kept, but nothing can be found for them yet
            sources == false -> Light(Level.Orange, "Requests can't be fetched yet: add a place to find films", Fix.Sources)
            disk?.low == true -> Light(Level.Orange, "The drive is nearly full: ${sizeWords(disk.free)} left", Fix.FreeUp)
            health.firstOrNull { !it.ok } != null -> health.first { !it.ok }.let { Light(Level.Orange, "${it.link.service.label} isn't answering", Fix.Health) }
            else -> Light(Level.Green)
        }
    }
}
