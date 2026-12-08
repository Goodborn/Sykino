// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later
// Copied from Sykino Office (office/src/commonMain) by its tools/sync-to-sykino.sh: change it there, not here.

package app.sykino.office

import app.sykino.sys.time.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily

/** The apps the office knows, each with its name and what it does in a word. */
enum class OfficeApp(val label: String, val what: String, val downloads: Boolean = false) {
    Seerr("Seerr", "Requests"),
    Radarr("Radarr", "Films"),
    Sonarr("Sonarr", "Shows"),
    Prowlarr("Prowlarr", "Sources"),
    Bazarr("Bazarr", "Subtitles"),
    QBittorrent("qBittorrent", "Downloads", true),
    Transmission("Transmission", "Downloads", true),
    Deluge("Deluge", "Downloads", true),
    UTorrent("µTorrent", "Downloads", true),
    Sabnzbd("SABnzbd", "Usenet downloads", true),
    Downarr("Downarr", "Direct downloads"),
    JDownloader("JDownloader", "Direct downloads"),
    Vpn("VPN", "Private downloads"),
    FlareSolverr("FlareSolverr", "Site checks");

    companion object {
        fun named(name: String) = entries.firstOrNull { it.name.equals(name, ignoreCase = true) }
    }
}

/** Someone connected to the server: watching [film] (null: online without one), from the address [remote]. */
data class Viewer(
    val sessionId: String, val user: String, val userId: String, val device: String,
    val film: String?, val progress: Float = 0f, val paused: Boolean = false, val remote: String = "",
)

/** The office's colours and font; a host (Sykino) can set its own. */
object OfficeStyle {
    var accent = Color(0xFFE8C27E)
    var onAccent = Color(0xFF15110A)
    var text = Color(0xFFF4F1EA)
    var textDim = Color(0xFFB0AEB6)
    var textFaint = Color(0xFF706E78)
    var good = Color(0xFF7FCFA6)
    var warn = Color(0xFFE2B77A)
    var bad = Color(0xFFE58A95)
    var font: FontFamily? = null
}

/** What the office asks of the app it lives in: its words in the person's language, and each profile's colour. */
object OfficeHost {
    var tr: (String) -> String = { it }
    /** The Sykino mark, drawn [side] across from the top-left corner (Sykino gives its own; without it a plain one is drawn). */
    var logo: (androidx.compose.ui.graphics.drawscope.DrawScope.(side: Float) -> Unit)? = null
    var avatarColour: (id: String, name: String) -> Color = { id, name -> FACE_COLOURS[(id + name).hashCode().mod(FACE_COLOURS.size)] }
    private val FACE_COLOURS = listOf(Color(0xFF2D7BF0), Color(0xFF12A86E), Color(0xFF8B5CF6), Color(0xFFEF4A2B),
        Color(0xFFE23C8C), Color(0xFF0E9FA0), Color(0xFFD99A06), Color(0xFF5B5BD6))
}

/** The time of day here, for the windows' sky and the clock. */
class TimeOfDay(val hour: Int, val minute: Int, val second: Int, val nano: Int)

fun localTime(): TimeOfDay = kotlinx.datetime.LocalTime.now().let { TimeOfDay(it.hour, it.minute, it.second, it.nanosecond) }
