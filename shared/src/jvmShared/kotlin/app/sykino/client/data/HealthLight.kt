// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.data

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
    /** Where Fix goes: the automation's Health page, or the films to free up space with. */
    enum class Fix { Health, FreeUp }
    data class Light(val level: Level, val sentence: String? = null, val fix: Fix? = null)

    /** The light now; null until first known, or for anyone not an admin with automation. */
    var now by mutableStateOf<Light?>(null)
    /** Fix pressed for the drive: the app opens Free up space. */
    var freeUp by mutableStateOf(false)
    /** The dot was tapped: its sentence and Fix show over the whole screen (drawn at the app's root, not in the bar). */
    var asking by mutableStateOf(false)
    /** The films' drive as last looked at, for a fresh look from elsewhere (the Health page, a tap on the dot). */
    var disk: DiskGuard.State? = null
    private var strike: Light? = null

    /**
     * A look in the background: all fine shows at once, but something wrong only once two looks in a row say the same
     * (one slow answer, or a phone just waking up and back on its Wi-Fi, isn't a fault).
     */
    fun looked(l: Light) {
        if (l.level == Level.Green) { now = l; strike = null; return }
        if (strike?.sentence == l.sentence) now = l
        strike = l
    }

    /** A fresh look that already asked twice (the Health page, a tap on the dot): it's what the dot says from now. */
    fun checked(l: Light) { now = l; strike = l.takeIf { it.level != Level.Green } }

    /** The worst thing wrong, said plainly; red stops films coming in, orange is something to look at. */
    fun of(all: List<ServiceHealth>, disk: DiskGuard.State?): Light {
        // what only the server's own computer can see isn't a fault seen from here
        val health = all.filter { !it.onlyOnServer }
        fun down(s: Service) = health.firstOrNull { it.link.service == s && !it.ok }
        val downloader = health.firstOrNull { it.link.service.downloads && it.link.service != Service.Vpn && !it.ok }
        return when {
            down(Service.Vpn) != null -> Light(Level.Red, "Downloads stopped: the VPN isn't connected", Fix.Health)
            downloader != null -> Light(Level.Red, "Downloads stopped: ${downloader.link.service.label} isn't answering", Fix.Health)
            disk?.paused == true -> Light(Level.Red, "Downloads paused: the drive is nearly full (${sizeWords(disk.free)} left)", Fix.FreeUp)
            down(Service.Radarr) != null -> Light(Level.Red, "New films can't come in: Radarr isn't answering", Fix.Health)
            down(Service.Sonarr) != null -> Light(Level.Red, "New episodes can't come in: Sonarr isn't answering", Fix.Health)
            down(Service.Seerr) != null -> Light(Level.Orange, "Requests can't be made: Seerr isn't answering", Fix.Health)
            down(Service.Prowlarr) != null -> Light(Level.Orange, "Downloads can't be found: Prowlarr isn't answering", Fix.Health)
            disk?.low == true -> Light(Level.Orange, "The drive is nearly full: ${sizeWords(disk.free)} left", Fix.FreeUp)
            health.firstOrNull { !it.ok } != null -> health.first { !it.ok }.let { Light(Level.Orange, "${it.link.service.label} isn't answering", Fix.Health) }
            else -> Light(Level.Green)
        }
    }
}
