// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.data

/**
 * What this phone, TV or computer can play itself, as the "This device" page shows it: the screen, then picture
 * formats, HDR kinds and sound formats, each one plays as it is, plays with help (the server converts it, or the
 * picture is shown in plain colour), or not at all.
 */
data class DeviceAbilities(
    /** "TCL Smart TV Pro · Android 12" */
    val device: String,
    /** "3840 × 2160 · 60 Hz", null when unknown */
    val screen: String?,
    /** the refresh rates the screen can switch to ("24, 50, 60 Hz"), null when only one or unknown */
    val rates: String? = null,
    /** most sound channels the device puts out (2 = stereo, 6 = 5.1, 8 = 7.1), 0 when unknown */
    val channels: Int = 0,
    val groups: List<Group>,
) {
    data class Group(val name: String, val abilities: List<Ability>)

    /** One format: its name, how well it plays, and a short word on how ("Hardware", "Up to 4K", "To your soundbar"). */
    data class Ability(val name: String, val level: Level, val detail: String? = null)

    enum class Level {
        /** plays as it is (a hardware decoder, or the screen shows it) */
        Full,
        /** plays as it is, but the device's processor does the work (it may struggle with big files) */
        Software,
        /** plays, with help: the server converts it, or HDR is shown in plain colour */
        Helped,
        /** the server has to convert it for this device every time */
        No,
    }

    /** The headline: the best picture and sound this device plays as they are ("4K · Dolby Vision · Dolby Atmos"). */
    val headline: List<String> get() {
        fun has(name: String) = groups.flatMap { it.abilities }.any { it.name == name && (it.level == Level.Full || it.level == Level.Software) }
        return buildList {
            screen?.let { s -> when {
                s.startsWith("7680") -> add("8K"); s.startsWith("3840") || s.startsWith("4096") -> add("4K")
                s.startsWith("2560") -> add("1440p"); s.startsWith("1920") -> add("Full HD"); else -> {}
            } }
            when { has("Dolby Vision") -> add("Dolby Vision"); has("HDR10+") -> add("HDR10+"); has("HDR10") -> add("HDR10") }
            if (has("Dolby Atmos")) add("Dolby Atmos")
            when { channels >= 8 -> add("7.1 sound"); channels >= 6 -> add("5.1 sound") }
        }
    }
}
