// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp

/** Line icons on a 24-unit grid (same set as the desktop app). */
object JbIcons {
    private fun icon(name: String, vararg paths: Pair<String, Boolean>): ImageVector {
        val b = ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f)
        for ((d, filled) in paths) {
            val nodes = PathParser().parsePathString(d).toNodes()
            if (filled) b.addPath(nodes, fill = SolidColor(Color.White))
            else b.addPath(
                nodes,
                stroke = SolidColor(Color.White),
                strokeLineWidth = 2f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            )
        }
        return b.build()
    }

    val play = icon("play", "M7 4.5v15a1 1 0 0 0 1.5.86l12-7.5a1 1 0 0 0 0-1.72l-12-7.5A1 1 0 0 0 7 4.5z" to true)
    val pause = icon("pause", "M7 4.5h3a1 1 0 0 1 1 1v13a1 1 0 0 1-1 1H7a1 1 0 0 1-1-1v-13a1 1 0 0 1 1-1z" to true,
        "M14 4.5h3a1 1 0 0 1 1 1v13a1 1 0 0 1-1 1h-3a1 1 0 0 1-1-1v-13a1 1 0 0 1 1-1z" to true)
    val back = icon("back", "M15 5l-7 7 7 7" to false)
    val replay = icon("replay", "M3.5 12a8.5 8.5 0 1 0 2.5-6" to false, "M3 3.5V8h4.5" to false)
    val forward = icon("forward", "M20.5 12a8.5 8.5 0 1 1-2.5-6" to false, "M21 3.5V8h-4.5" to false)
    val audio = icon("audio", "M4 9.5v5h3.5L12 19V5L7.5 9.5H4z" to true, "M15.5 8.5a5 5 0 0 1 0 7M18.5 5.5a9 9 0 0 1 0 13" to false)
    val subtitles = icon("subtitles", "M5 5h14a2.5 2.5 0 0 1 2.5 2.5v9A2.5 2.5 0 0 1 19 19H5a2.5 2.5 0 0 1-2.5-2.5v-9A2.5 2.5 0 0 1 5 5z" to false,
        "M6.5 13h4M13 13h4.5M6.5 16h7M15.5 16h2" to false)
    val logout = icon("logout", "M15 4h3a2 2 0 0 1 2 2v12a2 2 0 0 1-2 2h-3" to false, "M10 8l-4 4 4 4M6 12h10" to false)
    val server = icon("server", "M5 4h14a2 2 0 0 1 2 2v3a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V6a2 2 0 0 1 2-2z" to false,
        "M5 13h14a2 2 0 0 1 2 2v3a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-3a2 2 0 0 1 2-2z" to false, "M7 7.5h.01M7 16.5h.01" to false)
    val user = icon("user", "M12 12.5a4 4 0 1 0 0-8 4 4 0 0 0 0 8z" to false, "M4 20c1.5-4 4.5-6 8-6s6.5 2 8 6" to false)
    val moon = icon("moon", "M20 14.5A8 8 0 0 1 9.5 4a8 8 0 1 0 10.5 10.5z" to false)
    val heart = icon("heart", "M12 20.5s-7.5-4.6-9.2-9.3C1.7 8.1 3.6 4.5 7.1 4.5c2 0 3.5 1.1 4.9 2.9 1.4-1.8 2.9-2.9 4.9-2.9 3.5 0 5.4 3.6 4.3 6.7-1.7 4.7-9.2 9.3-9.2 9.3z" to false)
    val heartFilled = icon("heartFilled", "M12 20.5s-7.5-4.6-9.2-9.3C1.7 8.1 3.6 4.5 7.1 4.5c2 0 3.5 1.1 4.9 2.9 1.4-1.8 2.9-2.9 4.9-2.9 3.5 0 5.4 3.6 4.3 6.7-1.7 4.7-9.2 9.3-9.2 9.3z" to true)
    val grid = icon("grid", "M4 4h6v6H4zM14 4h6v6h-6zM4 14h6v6H4zM14 14h6v6h-6z" to false)
    val rows = icon("rows", "M3 5h18M3 12h18M3 19h18" to false)
    /** A calendar page: rings on top, a line under the month. */
    val calendar = icon("calendar", "M5 5h14a1 1 0 0 1 1 1v13a1 1 0 0 1-1 1H5a1 1 0 0 1-1-1V6a1 1 0 0 1 1-1z" to false, "M4 10h16M8 3v4M16 3v4" to false)
    /** Watch history: a clock with its hand turning back. */
    val history = icon("history", "M3.5 12a8.5 8.5 0 1 0 2.5-6L3.5 8.5" to false, "M3.5 4v4.5H8" to false, "M12 7.5V12l3 2" to false)
    val list = icon("list", "M8 6h13M8 12h13M8 18h13M3.5 6h.01M3.5 12h.01M3.5 18h.01" to false)
    val home = icon("home", "M3.5 11L12 4l8.5 7M6 9.5V20h12V9.5" to false, "M10 20v-5h4v5" to false)
    val film = icon("film", "M5 4h14a1 1 0 0 1 1 1v14a1 1 0 0 1-1 1H5a1 1 0 0 1-1-1V5a1 1 0 0 1 1-1z" to false,
        "M8 4v16M16 4v16M4 8h4M4 12h4M4 16h4M16 8h4M16 12h4M16 16h4" to false)
    /** Cast to a TV: a screen with waves coming from its corner. */
    val cast = icon("cast", "M3 8V6a2 2 0 0 1 2-2h14a2 2 0 0 1 2 2v12a2 2 0 0 1-2 2h-5" to false,
        "M3 12a8 8 0 0 1 8 8M3 16a4 4 0 0 1 4 4" to false, "M3.6 21.5a1.1 1.1 0 1 0 0-2.2 1.1 1.1 0 0 0 0 2.2z" to true)
    val tv = icon("tv", "M4 6h16a1 1 0 0 1 1 1v10a1 1 0 0 1-1 1H4a1 1 0 0 1-1-1V7a1 1 0 0 1 1-1z" to false, "M8 21h8M12 18v3" to false)
    val search = icon("search", "M11 18a7 7 0 1 0 0-14 7 7 0 0 0 0 14z" to false, "M20 20l-4-4" to false)
    val stack = icon("stack", "M9 3h10a1 1 0 0 1 1 1v12a1 1 0 0 1-1 1H9a1 1 0 0 1-1-1V4a1 1 0 0 1 1-1z" to false,
        "M5 7v12a1 1 0 0 0 1 1h10" to false)
    val aspect = icon("aspect", "M4 6h16a1 1 0 0 1 1 1v10a1 1 0 0 1-1 1H4a1 1 0 0 1-1-1V7a1 1 0 0 1 1-1z" to false,
        "M7 11V9h3M17 13v2h-3" to false)
    val sun = icon("sun", "M12 16a4 4 0 1 0 0-8 4 4 0 0 0 0 8z" to false,
        "M12 2.5v2M12 19.5v2M4.6 4.6l1.4 1.4M18 18l1.4 1.4M2.5 12h2M19.5 12h2M4.6 19.4L6 18M18 6l1.4-1.4" to false)
    val chapters = icon("chapters", "M4 5h4v4H4zM4 15h4v4H4z" to false, "M11 7h9M11 17h9" to false)
    val info = icon("info", "M12 21a9 9 0 1 0 0-18 9 9 0 0 0 0 18z" to false, "M12 11v5M12 7.5h.01" to false)
    val people = icon("people", "M9 11.5a3.5 3.5 0 1 0 0-7 3.5 3.5 0 0 0 0 7z" to false, "M2.5 20c1.2-3.4 3.6-5 6.5-5s5.3 1.6 6.5 5" to false,
        "M16 4.8a3.3 3.3 0 0 1 0 6.4M18 15.3c1.7.6 2.9 2.1 3.5 4.2" to false)
    val check = icon("check", "M5 12.5l4.5 4.5L19 7.5" to false)
    val gear = icon("gear",
        "M12 15.5a3.5 3.5 0 1 0 0-7 3.5 3.5 0 0 0 0 7z" to false,
        "M19.4 15a1.65 1.65 0 0 0 .33 1.82l.06.06a2 2 0 1 1-2.83 2.83l-.06-.06a1.65 1.65 0 0 0-1.82-.33 1.65 1.65 0 0 0-1 1.51V21a2 2 0 1 1-4 0v-.09A1.65 1.65 0 0 0 9 19.4a1.65 1.65 0 0 0-1.82.33l-.06.06a2 2 0 1 1-2.83-2.83l.06-.06A1.65 1.65 0 0 0 4.68 15a1.65 1.65 0 0 0-1.51-1H3a2 2 0 1 1 0-4h.09A1.65 1.65 0 0 0 4.6 9a1.65 1.65 0 0 0-.33-1.82l-.06-.06a2 2 0 1 1 2.83-2.83l.06.06A1.65 1.65 0 0 0 9 4.68a1.65 1.65 0 0 0 1-1.51V3a2 2 0 1 1 4 0v.09a1.65 1.65 0 0 0 1 1.51 1.65 1.65 0 0 0 1.82-.33l.06-.06a2 2 0 1 1 2.83 2.83l-.06.06A1.65 1.65 0 0 0 19.4 9a1.65 1.65 0 0 0 1.51 1H21a2 2 0 1 1 0 4h-.09a1.65 1.65 0 0 0-1.51 1z" to false)
    val download = icon("download", "M12 4v11M7 10.5l5 5 5-5" to false, "M5 19.5h14" to false)
    val lock = icon("lock", "M6 11h12a1 1 0 0 1 1 1v7a1 1 0 0 1-1 1H6a1 1 0 0 1-1-1v-7a1 1 0 0 1 1-1z" to false, "M8 11V8a4 4 0 0 1 8 0v3" to false)
    val trash = icon("trash", "M4.5 7h15M9.5 7V5a1 1 0 0 1 1-1h3a1 1 0 0 1 1 1v2" to false, "M6.5 7l1 12a1.5 1.5 0 0 0 1.5 1.4h6a1.5 1.5 0 0 0 1.5-1.4l1-12" to false)
    val fullscreen = icon("fullscreen", "M4 9V4h5M15 4h5v5M20 15v5h-5M9 20H4v-5" to false)
    val exitFullscreen = icon("exitFullscreen", "M9 4v5H4M20 9h-5V4M15 20v-5h5M4 15h5v5" to false)
    // PC: the film in a small window in a corner of the screen
    val smallWindow = icon("smallWindow", "M4 5h16a1 1 0 0 1 1 1v12a1 1 0 0 1-1 1H4a1 1 0 0 1-1-1V6a1 1 0 0 1 1-1z" to false,
        "M13 12h5v4h-5z" to false)
    val share = icon("share", "M12 4v11" to false, "M8 8l4-4 4 4" to false, "M5 12v6.5a1.5 1.5 0 0 0 1.5 1.5h11a1.5 1.5 0 0 0 1.5-1.5V12" to false)
    val copy = icon("copy", "M9 9h10a1 1 0 0 1 1 1v10a1 1 0 0 1-1 1H9a1 1 0 0 1-1-1V10a1 1 0 0 1 1-1z" to false, "M5 15H4a1 1 0 0 1-1-1V4a1 1 0 0 1 1-1h10a1 1 0 0 1 1 1v1" to false)
    val refresh = icon("refresh", "M20 11a8 8 0 1 0-2.3 5.7" to false, "M20 4v7h-7" to false)

    // outline icons for side rails (settings, admin), the same as the website's
    val palette = icon("palette",
        "M12 3a9 9 0 1 0 0 18c1.2 0 2-.8 2-2 0-.6-.2-1-.5-1.4-.3-.4-.5-.8-.5-1.3 0-1 .8-1.8 1.8-1.8H17a4 4 0 0 0 4-4c0-4.1-4-7.5-9-7.5z" to false,
        "M7.5 11h.01M10.5 7.5h.01M15 7.5h.01" to false)
    val playLine = icon("playLine", "M7 4.5v15l12-7.5z" to false)
    val subtitlesLine = icon("subtitlesLine", "M5 5h14a2 2 0 0 1 2 2v10a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V7a2 2 0 0 1 2-2z" to false, "M7 15h4M13 15h4M7 11h10" to false)
    val soundLine = icon("soundLine", "M4 10v4h4l5 4V6L8 10z" to false, "M16.5 8.5a5 5 0 0 1 0 7M19 6a8.5 8.5 0 0 1 0 12" to false)
    val peopleLine = icon("peopleLine", "M9 11.2a3.2 3.2 0 1 0 0-6.4 3.2 3.2 0 0 0 0 6.4zM17 11.6a2.6 2.6 0 1 0 0-5.2 2.6 2.6 0 0 0 0 5.2z" to false,
        "M3 20c0-3.3 2.7-6 6-6s6 2.7 6 6M15 14.5c3 0 6 1.8 6 5.5" to false)
    val devices = icon("devices", "M4 4h11a2 2 0 0 1 2 2v6a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2V6a2 2 0 0 1 2-2z" to false, "M6 18h7" to false,
        "M19.2 8h2.1a1.2 1.2 0 0 1 1.2 1.2v8.6a1.2 1.2 0 0 1-1.2 1.2h-2.1a1.2 1.2 0 0 1-1.2-1.2V9.2A1.2 1.2 0 0 1 19.2 8z" to false)
    val spark = icon("spark", "M12 3v4M12 17v4M3 12h4M17 12h4M6 6l2.5 2.5M15.5 15.5L18 18M6 18l2.5-2.5M15.5 8.5L18 6" to false)
    val bell = icon("bell", "M6 16v-5a6 6 0 0 1 12 0v5l1.5 2h-15z" to false, "M10 21h4" to false)
    // a show's new episode alerts: on (filled) and off (crossed out)
    val bellFilled = icon("bellFilled", "M6 16v-5a6 6 0 0 1 12 0v5l1.5 2h-15z" to true, "M10 21h4" to false)
    val bellOff = icon("bellOff", "M6 16v-5a6 6 0 0 1 12 0v5l1.5 2h-15z" to false, "M10 21h4" to false, "M4 4l16 16" to false)
    val message = icon("message", "M4 5h16v11H9l-5 4z" to false)
    val stop = icon("stop", "M8 6h8a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2H8a2 2 0 0 1-2-2V8a2 2 0 0 1 2-2z" to false)
    val close = icon("close", "M6 6l12 12M18 6L6 18" to false)
    val pin = icon("pin", "M9 4h6l-1 5.5 3 3V14H7v-1.5l3-3z" to false, "M12 14v6" to false)
    val pinFilled = icon("pinFilled", "M9 4h6l-1 5.5 3 3V14H7v-1.5l3-3z" to true, "M12 14v6" to false)
    val chevron = icon("chevron", "M9 5l7 7-7 7" to false)
    val plus = icon("plus", "M12 5v14M5 12h14" to false)
    val filter = icon("filter", "M4 7h16M7 12h10M10 17h4" to false)
    val minus = icon("minus", "M5 12h14" to false)
    val pauseLine = icon("pauseLine", "M9 5v14M15 5v14" to false)
    val folder = icon("folder", "M3 7.5A2.5 2.5 0 0 1 5.5 5H10l2 2.5h6.5A2.5 2.5 0 0 1 21 10v7.5a2.5 2.5 0 0 1-2.5 2.5h-13A2.5 2.5 0 0 1 3 17.5z" to false)
    val drive = icon("drive", "M4 14h16v4a1 1 0 0 1-1 1H5a1 1 0 0 1-1-1zM4 14l2.5-8h11l2.5 8" to false, "M16.5 16.5h.01" to false)
    val shield = icon("shield", "M12 3l7 3v5c0 4.5-3 8.3-7 10-4-1.7-7-5.5-7-10V6z" to false, "M9 12l2 2 4-4" to false)
    val box = icon("box", "M12 3l8 4.5v9L12 21l-8-4.5v-9z" to false, "M4 7.5l8 4.5 8-4.5M12 12v9" to false)
    val eye = icon("eye", "M2.5 12s3.5-6.5 9.5-6.5 9.5 6.5 9.5 6.5-3.5 6.5-9.5 6.5S2.5 12 2.5 12z" to false, "M12 14.5a2.5 2.5 0 1 0 0-5 2.5 2.5 0 0 0 0 5z" to false)
    val eyeOff = icon("eyeOff", "M2.5 12s3.5-6.5 9.5-6.5 9.5 6.5 9.5 6.5-3.5 6.5-9.5 6.5S2.5 12 2.5 12z" to false, "M4 4l16 16" to false)
    val edit = icon("edit", "M4 20h4L19.5 8.5a2.1 2.1 0 0 0-3-3L5 17v3z" to false, "M14.5 7.5l3 3" to false)
}
