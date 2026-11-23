// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later
// Copied from Sykino Office (office/src/commonMain) by its tools/sync-to-sykino.sh: change it there, not here.

package app.sykino.office

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.isTertiaryPressed
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.flow.first
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/** How an app is doing, as the Office shows it. */
enum class Mood { Unknown, Idle, Working, Warning, Updating, Down, Away }

/**
 * One member of staff: an app (null: Jellyfin itself). [rows]: what its screen lists (a title, how far along),
 * [say]: what it may say out loud, [busy]: how much it has on (a drop means one finished), [status]: in a few words.
 */
class DeskInfo(
    val key: String, val service: OfficeApp?, val label: String, val mood: Mood, val status: String,
    val rows: List<Pair<String, Float?>> = emptyList(), val say: List<String> = emptyList(), val busy: Int = 0,
    val warn: String? = null,
    /** the host app's own extra about this desk (Sykino keeps where the app answers here) */
    val tag: Any? = null,
)

/** Everything the Office shows at one moment. */
class OfficeData(
    val desks: List<DeskInfo>,
    /** downloads moving right now, and their speed in all (bytes a second) */
    val moving: Int, val speed: Long,
    /** requests waiting for a yes */
    val pending: Int,
    val watching: List<Viewer>,
    val sources: Int?,
    /** the admin looking at the page (always online here), by id and name */
    val me: String? = null, val meName: String = "",
    /** how the admin's own device reaches the server: "home", "tailscale" or "internet" */
    val meVia: String = "home",
    /** each download by itself: its own key, how far along (0..1), a show's or a film's, and its name */
    val downloads: List<Fetch> = emptyList(),
    /** how many films and shows are on the server (the library shelf fills up with them) */
    val library: Int = 0,
)

/** One download as the Office shows it: a box riding the rail from the internet's hatch to the download desk. */
class Fetch(val key: String, val fraction: Float, val tv: Boolean, val title: String)

/** Which door someone comes in by, from the address they reach the server from: home network, Tailscale or the internet. */
fun viaOf(address: String): String {
    val a = address.trim().removePrefix("[").substringBefore(']').lowercase()
    if (a.isEmpty()) return "home"
    if (a.startsWith("fd7a:115c:a1e0")) return "tailscale"
    val p = a.split('.').mapNotNull { it.toIntOrNull() }
    if (p.size == 4) return when {
        p[0] == 100 && p[1] in 64..127 -> "tailscale"
        p[0] == 10 || p[0] == 127 || (p[0] == 192 && p[1] == 168) || (p[0] == 172 && p[1] in 16..31) || (p[0] == 169 && p[1] == 254) -> "home"
        else -> "internet"
    }
    return if (a == "::1" || a.startsWith("fe80") || a.startsWith("fc") || a.startsWith("fd")) "home" else "internet"
}

private fun c(v: Long) = v.toInt()

// the room: x across (-11 left … 11 right), z front to back (-7 far wall … 9.5 front), y up; the aisle runs along z = AISLE
private const val RW = 11f
private const val RB = 7f
private const val RF = 9.5f
private const val RH = 3.0f
private const val AISLE = 1.0f
private const val HALF_PI = (PI / 2).toFloat()
// the round head: its middle's height over the neck, and how wide, tall and deep it is
private const val HC = 0.23f
private const val HX = 0.235f
private const val HY = 0.23f
private const val HZ = 0.22f
private const val PI_F = PI.toFloat()

private val FLOOR = c(0xFF1D1C24); private val WOOD = c(0xFF2C241E); private val WALL = c(0xFF2D2B34); private val WALL_CAP = c(0xFF46424E)
private val SKIRT = c(0xFF16151A); private val RUG_A = c(0xFF3A2C22); private val RUG_B = c(0xFF262433)
private val DESK_TOP = c(0xFFD8C8AA); private val DESK_SIDE = c(0xFF8A775F); private val METAL = c(0xFF2A2A31)
private val CHAIR = c(0xFF2C2C35); private val CHAIR_SEAT = c(0xFF3A3A47); private val BEZEL = c(0xFF0F0F12)
private val COUCH = c(0xFF6A4B33); private val COUCH_SEAT = c(0xFF7B5A3F); private val POT = c(0xFFB4633A)
private val LEAF = c(0xFF3D8C58); private val LEAF2 = c(0xFF2C6E45); private val RACK = c(0xFF131317)
private val TABLE_GREEN = c(0xFF2E6A50); private val WHITE = c(0xFFEDEAE4); private val COUNTER = c(0xFF35303A)
private val COUNTER_TOP = c(0xFFCEC4B4); private val MACHINE = c(0xFF1B1B1F)
private val CARDBOARD = c(0xFFC49A62); private val TAPE = c(0xFFE7D3A8); private val PAPER = c(0xFFF2EFE8)
private val EYE = c(0xFF17161C); private val MUG = c(0xFFE8C27E); private val RED = c(0xFFFF5A64); private val BEAN = c(0xFF4C3F63)
private val BEAN2 = c(0xFF3F5A63); private val DARK = c(0xFF1A1A1F)

/** How someone looks: clothes, hair and one thing of their own. */
internal class StaffLook(val shirt: Int, val pants: Int, val hair: Int, val skin: Int, val hairStyle: Int, val extra: StaffExtra, val accent: Int, val shoe: Int = DARK)

internal enum class StaffExtra { None, Glasses, Headphones, Headset, Cap, Beanie, Bowtie, Vest, Shades, Fedora, Tie }

/** Each app's own person, dressed in the main colour of its logo. */
private fun lookFor(s: OfficeApp?): StaffLook = when (s) {
    null -> StaffLook(c(0xFFAA5CC3), c(0xFF23202C), c(0xFF15131A), c(0xFFE0AC85), 0, StaffExtra.Bowtie, c(0xFF00A4DC))
    OfficeApp.Seerr -> StaffLook(c(0xFF7B6CF6), c(0xFF1F2333), c(0xFF6B3E26), c(0xFFF0C8A0), 1, StaffExtra.Headset, c(0xFF2B2B33))
    OfficeApp.Radarr -> StaffLook(c(0xFFFFC230), c(0xFF24292E), c(0xFF3A2A1E), c(0xFFF1C7A1), 0, StaffExtra.Glasses, c(0xFF24292E))
    OfficeApp.Sonarr -> StaffLook(c(0xFF00CCFF), c(0xFF3A3F51), c(0xFF1C1B22), c(0xFFC68B5E), 2, StaffExtra.Headphones, c(0xFFEEEEEE))
    OfficeApp.Prowlarr -> StaffLook(c(0xFFF6854F), c(0xFF35292A), c(0xFFB5651D), c(0xFFE8B48A), 3, StaffExtra.Cap, c(0xFFFDDD04))
    OfficeApp.Bazarr -> StaffLook(c(0xFFECEAE6), c(0xFF1A1A1E), c(0xFFE6CF9B), c(0xFFF3D0B0), 1, StaffExtra.Beanie, c(0xFF1C1C20))
    OfficeApp.QBittorrent -> StaffLook(c(0xFF356EBF), c(0xFF1E2A3E), c(0xFF2C1B12), c(0xFF8D5A3B), 0, StaffExtra.Headphones, c(0xFF72B4F5))
    OfficeApp.Transmission -> StaffLook(c(0xFFD80000), c(0xFF2E3436), c(0xFF4A3020), c(0xFFF0C090), 3, StaffExtra.None, 0)
    OfficeApp.Deluge -> StaffLook(c(0xFF4C90E8), c(0xFF094491), c(0xFF101014), c(0xFFB57B52), 2, StaffExtra.Glasses, c(0xFF094491))
    OfficeApp.UTorrent -> StaffLook(c(0xFF78B13F), c(0xFF26301F), c(0xFF8A5A2B), c(0xFFF2C8A2), 0, StaffExtra.Cap, c(0xFF3C4A2A))
    OfficeApp.Sabnzbd -> StaffLook(c(0xFFFFB300), c(0xFF22201C), c(0xFF2A1A10), c(0xFFDDA47C), 1, StaffExtra.Headphones, c(0xFF2A2A30))
    OfficeApp.Downarr -> StaffLook(c(0xFF9B59B6), c(0xFF2B2232), c(0xFF151515), c(0xFFC98E66), 3, StaffExtra.Cap, c(0xFF5A2E6E))
    OfficeApp.JDownloader -> StaffLook(c(0xFFD8A800), c(0xFF003030), c(0xFF603818), c(0xFFF0C8A0), 0, StaffExtra.Glasses, c(0xFF003030))
    // the VPN: a sneaky inspector in a grey trench coat, fedora and dark glasses
    OfficeApp.Vpn -> StaffLook(c(0xFF8C8F96), c(0xFF3A3C42), c(0xFF111111), c(0xFFA86B4A), 0, StaffExtra.Fedora, c(0xFF4A4C53))
    // FlareSolverr: an office worker in a charcoal suit and tie
    OfficeApp.FlareSolverr -> StaffLook(c(0xFF3B3E45), c(0xFF26282D), c(0xFF2A1C14), c(0xFFD9A07A), 0, StaffExtra.Tie, c(0xFFE8743A))
}

/** A guest on the sofa, in the colours of the face they have on Who's watching. */
private fun guestLook(name: String, id: String): StaffLook {
    val shirt = OfficeHost.avatarColour(id, name).toArgbInt()
    val h = (id + name).hashCode().mod(997)
    val skins = intArrayOf(c(0xFFF1C7A1), c(0xFFE0AC85), c(0xFFC68B5E), c(0xFF8D5A3B), c(0xFFF3D0B0))
    val hairs = intArrayOf(c(0xFF1C1B22), c(0xFF3A2A1E), c(0xFF6B3E26), c(0xFFE6CF9B), c(0xFF8A5A2B))
    return StaffLook(shirt, c(0xFF24232C), hairs[h % hairs.size], skins[(h / 5) % skins.size], (h / 25) % 4, StaffExtra.None, 0)
}

private fun Color.toArgbInt(): Int = (((alpha * 255).toInt() and 255) shl 24) or (((red * 255).toInt() and 255) shl 16) or
    (((green * 255).toInt() and 255) shl 8) or ((blue * 255).toInt() and 255)

/** A place to be: where, which way, how one is there, and the way in from the aisle (ending on the place itself). */
internal class Spot(val x: Float, val z: Float, val yaw: Float, val pose: StaffPose, approach: List<Pair<Float, Float>>? = null, val shared: Boolean = true,
                    /** a step or two from where one already is: walked to (and back from) straight, not round by the aisle */
                    val direct: Boolean = false) {
    val way: List<FloatArray> = (approach ?: listOf(x to AISLE)).map { floatArrayOf(it.first, it.second) } + floatArrayOf(x, z)
    var taken: Person? = null
}

/** Things carried round the office: a request's box, a finished film (a DVD), a page of subtitles, a film reel. */
internal enum class Item { Box, Dvd, Paper, Reel }

/** Somewhere to go with what one carries: [to], a little while there ([wait] seconds), then [done]. */
internal class Errand(val to: Spot, val wait: Float = 0.7f, val done: () -> Unit = {})

internal enum class StaffPose { Sit, Couch, Low, Stand, Sip, Ping, Guard, Board, Stool, Phone }

/** Where an app sits: a desk along a wall, the front desk, the projection booth or a post by the door. */
internal class Desk(val info: DeskInfo, val kind: Kind, val x: Float, val z: Float, val yaw: Float, val index: Int) {
    enum class Kind { Desk, Reception, Booth, Post }
    val key get() = info.key
    val spot: Spot = run {
        val fx = sin(yaw); val fz = cos(yaw)
        if (kind == Kind.Post) {
            // in round the end of the desk they sit across: along beside it, then in from that side
            val sx = x + cos(yaw) * 1.0f; val sz = z - sin(yaw) * 1.0f
            val wx = sx + fx * 2.6f; val wz = sz + fz * 2.6f
            Spot(x, z, yaw, StaffPose.Guard, listOf(wx to AISLE, wx to wz, sx to sz), shared = false)
        }
        else { val dx = x - fx * 0.9f; val dz = z - fz * 0.9f; Spot(x, z, yaw, StaffPose.Sit, listOf(dx to AISLE, dx to dz), shared = false) }
    }
}

internal class Person(var key: String, var look: StaffLook, var desk: Desk?, val name: String = "", val userId: String = "") {
    /** the door a guest came in by, and leaves by */
    var via: Spot? = null
    /** a profile that's online without a film (the corner with the phones), not one on the sofa */
    var online = false
    /** what they're watching, and whether it's paused */
    var film: String? = null
    var paused = false
    var x = 0f; var z = 0f; var yaw = 0f
    var spot: Spot? = null
    val path = ArrayList<FloatArray>()
    val walking get() = path.isNotEmpty()
    var phase = 0f
    var idleUntil = 0f
    var leaving = false
    var gone = false
    var cheerUntil = 0f
    var lastBusy = -1
    var say: String? = null
    var sayUntil = 0f
    var mood = Mood.Unknown
    /** put where their first known mood says (at the desk, or on a break) without walking there */
    var settled = false
    /** what they're carrying from one place to another, if anything */
    var carry: Item? = null
    /** someone who came in to put a request on Seerr's desk, and goes again */
    var visitor = false
    /** where they've been sent, in order: walk there, wait a moment, do the thing */
    val errands = ArrayDeque<Errand>()
    var errandAt = 0f
    val seed = Random(key.hashCode()).nextFloat() * 100f
    // where they were drawn, for taps and for their name tag
    var sx = 0f; var sy = 0f; var tagY = 0f
    val staff get() = desk != null
}

/** One pose, as angles: hips' lift, the body's lean, the head, and each leg's and arm's joints. */
private class PoseP {
    var lift = 0f; var lean = 0f; var headYaw = 0f; var headPitch = 0f
    var thighL = 0f; var thighR = 0f; var kneeL = 0f; var kneeR = 0f
    var shL = 0f; var shR = 0f; var elL = 0f; var elR = 0f; var outL = 0f; var outR = 0f
    var mug = false; var paddle = false; var blink = false
    var phone = false; var popcorn = false; var paper = false
    /** what's carried in front of them (between both hands, or in one) */
    var held: Item? = null
    var remote = false; var binoculars = false; var scanner = false; var clipboard = false; var pen = false
    /** a newspaper held up (1, lowered by [peek] to look over it) or a crossword on the lap (2) */
    var news = 0; var peek = 0f
    var magnifier = false; var stamp = false
    fun reset() {
        news = 0; peek = 0f; magnifier = false; stamp = false
        held = null; phone = false; popcorn = false; paper = false; remote = false; binoculars = false; scanner = false; clipboard = false; pen = false
        lift = 0f; lean = 0f; headYaw = 0f; headPitch = 0f; thighL = 0f; thighR = 0f; kneeL = 0f; kneeR = 0f
        shL = 0f; shR = 0f; elL = -0.12f; elR = -0.12f; outL = 0.05f; outR = 0.05f; mug = false; paddle = false; blink = false
    }
}

// the panels' pictures
private const val D_RACK = 1
private const val D_BOARD = 4
private const val D_CLOCK = 5
private const val D_CINEMA = 6
private const val D_DOOR = 7
private const val D_SIGN = 8
private const val D_ONLINE = 9
private const val D_CHECK = 70
private const val D_PUZZLE = 71
private const val D_DOOR_HOME = 40
private const val D_DOOR_TS = 41
private const val D_STATION = 50
// the library shelf, its back against the right wall, facing into the room: its front, and its middle along the wall
private const val SHELF_X = RW - 0.5f
private const val SHELF_Z = 1.6f
private const val D_SHELF = 60
private const val D_WINDOW = 10
private const val D_SCREEN = 100

// the break corner, in the bottom corner towards the library shelf, along the front wall: the staff sofa's middle and its front edge
// the cinema sofa's front edge, close to the big screen (the beanbags behind it)
private const val CZ = -3.8f
private const val SOFA_X = 5.0f
private val SOFA_Z = RF - 1.4f
// the coffee counter's middle, beside the sofa
private const val KX = 8.3f
// the water cooler, past the coffee
private const val WX = 9.9f
// the ping-pong table's middle
private const val PX = 6.0f
private val PZ = RF - 3.5f
// the online corner's table
private val OX get() = OfficeLayout.online.first
private val OZ get() = OfficeLayout.online.second

/** Where a desk stands (its middle) and which way it faces (0: towards the front of the room). */
internal class Place(val x: Float, val z: Float, val yaw: Float)

/**
 * Where the first steps of a film's way stand: the front desk (Seerr) with its requests window, Prowlarr, the download
 * program (on the left wall, where the rail from the internet's hatch comes down), FlareSolverr and the VPN, the online
 * corner's table, and how far in front of a desk its numbered floor spot is. Read when a room is laid out.
 */
internal object OfficeLayout {
    var seerr = Place(-10.0f, 8.0f, HALF_PI)
    /** how far in front of the front desk a requests window stands (0: none; the sign is on the desk's front) */
    var window = 0f
    /** how far in front of the front desk the requests waiting for a yes are put down */
    var pile = 2.0f
    /** Radarr and Sonarr by the download desk: they take the request, ask Prowlarr (halfway along) to find it, pick what it
     *  found and send it to download, and take the finished download to the library */
    var radarr = Place(-7.6f, 0.6f, -HALF_PI)
    var sonarr = Place(-7.6f, -2.8f, -HALF_PI)
    var prowlarr = Place(-7.6f, 4.0f, -HALF_PI)
    /** the download program, round the corner on the far wall, where the rail brings the downloads in */
    var download = Place(-6.0f, -4.3f, PI.toFloat())
    /** FlareSolverr across Prowlarr's desk, between it and the wall (it gets Prowlarr past the "are you human?" checks) */
    var flare = Place(-10.15f, 4.0f, HALF_PI)
    /** the VPN across the download program's desk, under the rail, checking each download coming in (it keeps them private) */
    var vpn = Place(-6.0f, -6.4f, 0f)
    var online = -2.0f to 2.6f
    var stationGap = 1.45f
    /** the download desk's numbered spot, nearer its desk */
    var downloadGap = 1.05f
    var whiteboard = false
    /** how the VPN goes about it (0: its scanner; 1: inspects each download and stamps it; 2: holds a shield over the downloads) */
    var vpnStyle = 0
    /** how FlareSolverr goes about it (0: on its phone; 1: ticks "I'm not a robot" and slides a pass to Prowlarr; 2: fits a puzzle piece) */
    var flareStyle = 0
    /** downloads come in by a glass pipe into open boxes by the download desk (else boxes ride a rail) */
    var pipe = false
}
// the internet's hatch on the left wall, over Seerr's requests window
private val HATCH_Z get() = OfficeLayout.seerr.z
private val BACK_SLOTS = floatArrayOf(-6.0f, -1.3f)
private val LEFT_SLOTS = floatArrayOf(-3.4f, -1.1f, 0.9f, 2.7f)

/**
 * The Office: a room where each app is a person at a desk, working when it has work, on a break when it hasn't,
 * asleep with a red light when it isn't answering; parcels ride a rail in from the internet door for each download,
 * the family's films play on the big screen with whoever's watching on the sofa, and the Docker rack in the corner
 * shows a light per app. [step] moves it on, [draw] paints it.
 */
internal class OfficeWorld {
    val r = Renderer()

    private val seats = listOf(
        Spot(5.0f, CZ + 0.4f, PI_F, StaffPose.Couch, listOf(3.4f to AISLE, 3.4f to CZ - 0.5f, 5.0f to CZ - 0.5f)),
        Spot(6.0f, CZ + 0.4f, PI_F, StaffPose.Couch, listOf(3.4f to AISLE, 3.4f to CZ - 0.5f, 6.0f to CZ - 0.5f)),
        Spot(7.0f, CZ + 0.4f, PI_F, StaffPose.Couch, listOf(3.4f to AISLE, 3.4f to CZ - 0.5f, 7.0f to CZ - 0.5f)),
        Spot(4.6f, CZ + 1.9f, PI_F, StaffPose.Low, listOf(3.4f to AISLE, 3.4f to CZ + 2.5f, 4.6f to CZ + 2.5f)),
        Spot(7.4f, CZ + 1.9f, PI_F, StaffPose.Low, listOf(3.4f to AISLE, 3.4f to CZ + 2.5f, 7.4f to CZ + 2.5f)),
    )
    
    /**
     * The two ways in for people, side by side on the far wall: Home (the home network) and Away (Tailscale, or the
     * internet for someone away from home without it). The internet itself is no door: it's the hatch up on the left
     * wall where downloads come in.
     */
    private val homeDoor = Spot(1.47f, -6.5f, PI_F, StaffPose.Stand, listOf(1.47f to AISLE, 1.47f to -5.3f), shared = false)
    private val tailscaleDoor = Spot(2.46f, -6.5f, PI_F, StaffPose.Stand, listOf(2.46f to AISLE, 2.46f to -5.3f), shared = false)
    private fun doorFor(via: String) = when (via) { "tailscale", "internet" -> tailscaleDoor; else -> homeDoor }
    
    private val pingA = Spot(PX - 1.75f, PZ, HALF_PI, StaffPose.Ping)
    private val pingB = Spot(PX + 1.75f, PZ, -HALF_PI, StaffPose.Ping)
    
    /** The break corner, where staff with nothing to do rest: coffee, the water cooler, ping-pong (and watching it), the sofa. */
    private val idle = listOf(
        Spot(KX - 0.3f, RF - 1.25f, 0f, StaffPose.Sip),
        Spot(WX, RF - 1.15f, 0f, StaffPose.Sip),
        Spot(PX, PZ - 1.5f, 0f, StaffPose.Stand),
        pingA, pingB,
        Spot(SOFA_X - 1.2f, SOFA_Z + 0.35f, PI_F, StaffPose.Couch, listOf(SOFA_X - 2.4f to AISLE, SOFA_X - 2.4f to SOFA_Z - 0.4f, SOFA_X - 1.2f to SOFA_Z - 0.4f)),
        Spot(SOFA_X, SOFA_Z + 0.35f, PI_F, StaffPose.Couch, listOf(SOFA_X - 2.4f to AISLE, SOFA_X - 2.4f to SOFA_Z - 0.4f, SOFA_X to SOFA_Z - 0.4f)),
        Spot(SOFA_X + 1.2f, SOFA_Z + 0.35f, PI_F, StaffPose.Couch, listOf(SOFA_X - 2.4f to AISLE, SOFA_X - 2.4f to SOFA_Z - 0.4f, SOFA_X + 1.2f to SOFA_Z - 0.4f)),
    )

    /** The online corner: four stools round a table and two places to stand, for profiles online without a film. */
    private val onlineSpots = listOf(
        Spot(OX + 0.85f, OZ, -HALF_PI, StaffPose.Stool, listOf(OX + 0.85f to AISLE)),
        Spot(OX - 0.85f, OZ, HALF_PI, StaffPose.Stool, listOf(OX - 0.85f to AISLE)),
        Spot(OX, OZ - 0.85f, 0f, StaffPose.Stool, listOf(OX + 1.25f to AISLE, OX + 1.25f to OZ - 0.85f)),
        Spot(OX, OZ + 0.85f, PI_F, StaffPose.Stool, listOf(OX to AISLE)),
        Spot(OX + 1.6f, OZ - 1.1f, -0.7f, StaffPose.Phone, listOf(OX + 1.6f to AISLE)),
        Spot(OX - 1.6f, OZ + 1.0f, 2.3f, StaffPose.Phone, listOf(OX - 1.6f to AISLE)),
    )

    /** The numbered spots on the floor (number, x, z), set when the room is built. */
    private val stations = ArrayList<Triple<Int, Float, Float>>()

    private val stat = FaceBuf(2048)
    private val dyn = FaceBuf(2048)
    private val sb = Builder(stat)
    private val db = Builder(dyn)
    private var layout: List<String>? = null
    val desks = ArrayList<Desk>()
    val people = ArrayList<Person>()
    private val byKey = HashMap<String, DeskInfo>()
    /** the first moments of a new room: everyone is put where they belong instead of walking there */
    private val settling get() = t < 4f
    var data: OfficeData? = null
    var t = 0f
    private var rnd = Random(7)
    private var nextChat = 3f
    private var railPhase = 0f
    private var hasRail = false
    /** where boxes drop off the rail, beside the download desk (x, z), when there is one */
    /** the rail the downloads ride: from the internet's hatch ([railA]) to where they drop down by the download desk ([railB]) */
    private var railA = 0f to 0f
    private var railB = 0f to 0f
    /** the rail runs along the far wall (else the left wall) */
    private var railBack = false
    /** where a finished download waits on the floor */
    private val basket get() = if (railBack) railB.first to railB.second + 0.26f else railB.first + 0.26f to railB.second
    // the way a film goes, as it happens: boxes Prowlarr is searching for, pages Bazarr is writing, films on the
    // shelf added since the server last said how many it has, boxes in the basket, and films waiting for their reel
    private var searching = 0
    /** boxes on their way to Prowlarr (it goes back to its desk to wait for them) */
    private var expecting = 0
    private val downloading get() = data?.downloads?.any { it.fraction < 0.999f } == true
    private val prowlarrLooking get() = searching > 0 || expecting > 0
    /** where the VPN stands to stamp a finished download, and the downloads it has stamped */
    private val stampSpots = ArrayList<Spot>()
    private val stamped = HashSet<String>()
    private val seenDone = HashSet<String>()
    /** of those, how many were already downloading before they reached Prowlarr */
    private var early = 0
    private var searchSince = 0f
    private var pages = 0
    private var pageUntil = 0f
    private var shelfExtra = 0
    private var lastLibrary = -1
    private var inBasket = 0
    private val reelReady = HashSet<String>()
    private val reelAsked = HashSet<String>()
    private var lastPending = -1
    /** requests still being carried in to Seerr's desk (not on the pile yet) */
    private var incoming = 0
    private var visitors = 0
    private var lastFetch: Set<String>? = null
    private val tvOf = HashMap<String, Boolean>()
    // the camera: turned by a drag, following whoever is picked; it doesn't move by itself
    var userYaw = 0f
    var selected: String? = null
    private var zoom = 1f
    // how far the camera has gone over to following someone (0: the whole room, 1: them in the middle), how close it
    // goes for them, and whether it's still sliding the room back from where a drag had moved it
    private var follow = 0f
    private var followZoom = 1f
    private var lastSel: String? = null
    private var lastTick = 0
    /** goes up with every pick, so picking the same one again still brings them back to the middle */
    var pickTick = 0
    private var recentre = false
    // the viewer's own zoom (wheel, pinch) and how far they've moved the room on the screen
    private var userZoom = 1f
    private var panX = 0f; private var panY = 0f
    private var viewW = 1f; private var viewH = 1f
    /** Zoomed in by hand: a drag then moves the room instead of turning it. */
    var zoomedIn by androidx.compose.runtime.mutableStateOf(false)
        private set

    /** Zooms by [k] keeping the spot under ([fx], [fy]) on the screen where it is. */
    fun zoomAt(k: Float, fx: Float, fy: Float) {
        val nz = (userZoom * k).coerceIn(1f, 4.5f)
        val kk = nz / userZoom
        panX = fx - viewW / 2f - (fx - viewW / 2f - panX) * kk
        panY = fy - viewH / 2f - (fy - viewH / 2f - panY) * kk
        userZoom = nz
        if (userZoom < 1.01f) { userZoom = 1f; panX = 0f; panY = 0f }
        clampPan()
        zoomedIn = userZoom > 1.02f
    }

    fun zoomAtMiddle(k: Float) = zoomAt(k, viewW / 2f, viewH / 2f)

    /** The camera's speed of each part (pan x, pan y, x, z, follow, zoom), for [glide]. */
    private val vel = FloatArray(6)
    /** The camera is still on its way somewhere (a slow device then draws every frame until it's there). */
    var cameraBusy = false
        private set

    /** One step of a spring with no overshoot towards [to] ([time]: about how long it takes), velocity kept in [vel]. */
    private fun glide(from: Float, to: Float, i: Int, time: Float, dt: Float): Float {
        val omega = 2f / time
        val x = omega * dt
        val e = 1f / (1f + x + 0.48f * x * x + 0.235f * x * x * x)
        val change = from - to
        val temp = (vel[i] + omega * change) * dt
        vel[i] = (vel[i] - omega * temp) * e
        return to + (change + temp) * e
    }

    /**
     * Turns the room by [d] about the spot under ([px], [py]) on the screen, as a map turns under two fingers: that spot
     * stays where it is (as near as the last drawing tells).
     */
    fun rotateAt(d: Float, px: Float, py: Float) {
        if (d == 0f) return
        val s = r.scale.coerceAtLeast(1e-3f); val sp = r.squash.coerceAtLeast(0.1f)
        val xr = (px - r.cx) / s; val zr = (py - r.cy) / (s * sp)
        val c = cos(d); val sn = sin(d)
        val xr2 = xr * c - zr * sn; val zr2 = xr * sn + zr * c
        userYaw += d
        panX += (xr - xr2) * s; panY += (zr - zr2) * s * sp
        recentre = false
        clampPan()
    }

    val middleX get() = viewW / 2f
    val middleY get() = viewH / 2f

    fun panBy(dx: Float, dy: Float) { panX += dx; panY += dy; recentre = false; clampPan() }

    fun resetZoom() { userZoom = 1f; panX = 0f; panY = 0f; zoomedIn = false }

    private fun clampPan() {
        val bx = viewW * 0.5f * userZoom; val by = viewH * 0.5f * userZoom
        panX = panX.coerceIn(-bx, bx); panY = panY.coerceIn(-by, by)
    }
    private var fx = 0f; private var fz = 0f
    private var lastDt = 0.016f

    // ---- moving on -------------------------------------------------------------------------------

    fun step(dt: Float) {
        t += dt; lastDt = dt
        val d = data ?: return
        byKey.clear(); d.desks.forEach { byKey[it.key] = it }
        syncLayout(d)
        syncGuests(d)
        flow(d)
        for (p in people) { think(p); move(p, dt) }
        people.removeAll { it.gone }
        chatter()
        if (d.moving > 0) railPhase += dt * (0.045f + 0.03f * kotlin.math.log10((d.speed / 50_000f).coerceAtLeast(1f)).coerceAtMost(3f))
        // the camera glides to whoever is picked: each part eases out and in again (a spring that never overshoots),
        // so a move between two people on a TV starts gently and settles gently instead of jumping
        val sel = people.firstOrNull { it.key == selected }
        // a door picked: the camera goes to a spot just in front of it
        val doorAt = DOORS[selected]?.let { (x, z, nx) -> if (nx != 0f) (x + 1.6f * nx) to z else x to (z + 1.6f) }
        val aimX = sel?.x ?: doorAt?.first; val aimZ = sel?.z ?: doorAt?.second
        // someone newly picked: closer only if the hand-made zoom isn't already that close, and the room slid back so
        // they end up in the middle however it was zoomed or moved before
        if (selected != lastSel || pickTick != lastTick) {
            lastSel = selected; lastTick = pickTick
            followZoom = if (selected != null) (2.1f / userZoom).coerceAtLeast(1f) else 1f
            recentre = selected != null
        }
        val st = 0.55f
        if (recentre) {
            panX = glide(panX, 0f, 0, st, dt); panY = glide(panY, 0f, 1, st, dt)
            if (abs(panX) < 0.5f && abs(panY) < 0.5f && abs(vel[0]) < 5f && abs(vel[1]) < 5f) { panX = 0f; panY = 0f; vel[0] = 0f; vel[1] = 0f; recentre = false }
        }
        fx = glide(fx, aimX ?: 0f, 2, st, dt); fz = glide(fz, aimZ ?: 0f, 3, st, dt)
        follow = glide(follow, if (aimX != null) 1f else 0f, 4, st, dt)
        zoom = glide(zoom, if (aimX != null) followZoom else 1f, 5, st, dt)
        cameraBusy = recentre || vel.any { abs(it) > 0.02f }
    }

    private fun syncLayout(d: OfficeData) {
        val keys = d.desks.map { it.key }
        if (keys == layout) return
        layout = keys
        desks.clear()
        val usedBack = BooleanArray(BACK_SLOTS.size)
        fun backSlot(i: Int): Int? = if (i in BACK_SLOTS.indices && !usedBack[i]) i.also { usedBack[it] = true } else null
        // the way a film goes round the room, in the real order: asked for at the front desk (Seerr), taken on by Radarr or
        // Sonarr next to it, found by Prowlarr further along the left wall, sent round the corner to the download program on
        // the far wall, then Bazarr's subtitles and the screen
        val wantsBack = mapOf(OfficeApp.Bazarr to 1)
        val usedLeft = BooleanArray(LEFT_SLOTS.size)
        fun nextLeft(): Int? = usedLeft.indexOfFirst { !it }.takeIf { it >= 0 }?.also { usedLeft[it] = true }
        val L = OfficeLayout
        val placed = listOf(L.radarr, L.sonarr, L.prowlarr, L.download, L.flare, L.vpn)
        for ((k, z) in LEFT_SLOTS.withIndex()) if (placed.any { it.x < -7f && it.z > -5.5f && abs(it.z - z) < 1.7f }) usedLeft[k] = true
        for ((k, x) in BACK_SLOTS.withIndex()) if (placed.any { it.z < -3.5f && abs(it.x - x) < 1.7f }) usedBack[k] = true
        // the download program first along the left wall (furthest back), then Prowlarr just in front of it
        val firstDl = d.desks.firstOrNull { it.service != null && downloadsDesk(it.service) }?.key
        val later = ArrayList<DeskInfo>()
        for (info in d.desks) {
            val s = info.service
            val i = desks.size
            when {
                s == null -> desks += Desk(info, Desk.Kind.Booth, 10.0f, -3.4f, PI_F, i)
                s == OfficeApp.Seerr -> L.seerr.let { desks += Desk(info, Desk.Kind.Reception, it.x, it.z, it.yaw, i) }
                s == OfficeApp.Vpn || s == OfficeApp.FlareSolverr -> (if (s == OfficeApp.Vpn) L.vpn else L.flare).let {
                    desks += Desk(info, Desk.Kind.Post, it.x, it.z, it.yaw, i)
                }
                s == OfficeApp.Prowlarr -> L.prowlarr.let { desks += Desk(info, Desk.Kind.Desk, it.x, it.z, it.yaw, i) }
                s == OfficeApp.Radarr -> L.radarr.let { desks += Desk(info, Desk.Kind.Desk, it.x, it.z, it.yaw, i) }
                s == OfficeApp.Sonarr -> L.sonarr.let { desks += Desk(info, Desk.Kind.Desk, it.x, it.z, it.yaw, i) }
                info.key == firstDl -> L.download.let { desks += Desk(info, Desk.Kind.Desk, it.x, it.z, it.yaw, i) }
                s in wantsBack -> backSlot(wantsBack.getValue(s))?.let { desks += Desk(info, Desk.Kind.Desk, BACK_SLOTS[it], -5.0f, PI_F, i) } ?: later.add(info)
                else -> nextLeft()?.let { desks += Desk(info, Desk.Kind.Desk, -9.0f, LEFT_SLOTS[it], -HALF_PI, i) } ?: later.add(info)
            }
        }
        for (info in later) {
            val free = usedBack.indexOfFirst { !it }
            if (free >= 0) { usedBack[free] = true; desks += Desk(info, Desk.Kind.Desk, BACK_SLOTS[free], -5.0f, PI_F, desks.size) }
            else nextLeft()?.let { desks += Desk(info, Desk.Kind.Desk, -9.0f, LEFT_SLOTS[it], -HALF_PI, desks.size) }
        }
        val dl = downloadDesk()
        hasRail = dl != null
        if (dl != null) {
            railBack = abs(abs(dl.yaw) - PI_F) < 0.2f
            if (railBack) { railA = dl.x - 2.0f to -RB + 0.45f; railB = dl.x + 1.5f to -RB + 0.45f }
            else { railA = -RW + 0.44f to HATCH_Z; railB = -RW + 0.44f to dl.z + 1.0f }
        }
        // the staff: the same people where they were, new ones at their desks
        val old = people.filter { it.staff }.associateBy { it.key }
        people.removeAll { it.staff }
        idle.forEach { it.taken = null }
        for (dk in desks) {
            val p = old[dk.key] ?: Person(dk.key, lookFor(dk.info.service), dk)
            p.desk = dk
            val s = p.spot
            if (s != null && s in idle && s.taken == null) s.taken = p
            else { p.path.clear(); place(p, dk.spot) }
            people += p
        }
        people.filter { !it.staff }.forEach { g -> g.spot?.takeIf { it in seats }?.taken = g }
        buildStatic()
    }

    /** How an app looks busy: Prowlarr while it searches for a box it was given, Bazarr while it writes its pages. */
    private fun moodOf(dk: Desk, m: Mood): Mood {
        if (m == Mood.Down || m == Mood.Away || m == Mood.Unknown || m == Mood.Updating) return m
        return when (dk.info.service) {
            OfficeApp.Prowlarr -> if (searching > 0 || expecting > 0) Mood.Working else if (m == Mood.Working) Mood.Idle else m
            OfficeApp.Bazarr -> if (pages > 0) Mood.Working else m
            else -> m
        }
    }

    private fun staffOf(s: OfficeApp?) = people.firstOrNull { it.staff && it.desk?.info?.service == s && byKey[it.key]?.mood.let { m -> m != Mood.Down && m != Mood.Away } }
    private val booth get() = people.firstOrNull { it.staff && it.desk?.kind == Desk.Kind.Booth }

    /** Where someone stands to bring something to [dk]: just behind its chair, from the aisle. */
    private val visit = HashMap<String, Spot>()
    private fun visitSpot(dk: Desk): Spot = visit.getOrPut(dk.key + "@" + dk.x + "," + dk.z) {
        val x = dk.x - sin(dk.yaw) * 1.0f; val z = dk.z - cos(dk.yaw) * 1.0f
        Spot(x, z, dk.yaw, StaffPose.Stand, listOf(x to AISLE), shared = false)
    }
    private val shelfSpot = Spot(SHELF_X - 0.65f, SHELF_Z, HALF_PI, StaffPose.Stand, listOf(SHELF_X - 0.65f to AISLE), shared = false)
    private val pipeBasket by lazy { stampSpot(0).let { Spot(it.x, it.z, it.yaw, StaffPose.Stand, if (railBack) listOf(it.x to AISLE) else listOf(-6.6f to AISLE, -6.6f to it.z), shared = false) } }
    private val basketSpot get() = if (OfficeLayout.pipe) pipeBasket else basket.let { (x, z) ->
        if (railBack) Spot(x, z + 0.8f, PI_F, StaffPose.Stand, listOf(x to AISLE), shared = false)
        else Spot(x + 0.75f, z, -HALF_PI, StaffPose.Stand, listOf(-6.6f to AISLE, -6.6f to z), shared = false)
    }
    /** A point [lx] to the desk's right and [lz] in front of it, in the room. */
    private fun at(dk: Desk, lx: Float, lz: Float) = (dk.x + lx * cos(dk.yaw) + lz * sin(dk.yaw)) to (dk.z - lx * sin(dk.yaw) + lz * cos(dk.yaw))
    private fun pileSpot(dk: Desk): Spot {
        // round the desk's end from behind the chair, so the way there doesn't cut through anything by the wall
        val (wx, wz) = at(dk, 1.35f, 0f)
        return at(dk, 1.35f, OfficeLayout.pile).let { (x, z) -> Spot(x, z, dk.yaw - HALF_PI, StaffPose.Stand, listOf(wx to AISLE, wx to wz), shared = false) }
    }

    /** Where download box [i] stands on the floor by the download desk, in a row along the wall. */
    private fun slot(i: Int): Pair<Float, Float> {
        val (bx, bz) = railB
        return if (railBack) (bx + i * 0.58f) to (bz + 0.25f) else (bx + 0.25f) to (bz + i * 0.58f)
    }

    private fun stampSpot(i: Int): Spot {
        while (stampSpots.size <= i) {
            val (x, z) = slot(stampSpots.size)
            stampSpots += if (railBack) Spot(x, z + 0.75f, PI_F, StaffPose.Stand, listOf(x to AISLE), shared = false, direct = true)
                else Spot(x + 0.75f, z, -HALF_PI, StaffPose.Stand, listOf(-6.6f to AISLE, -6.6f to z), shared = false, direct = true)
        }
        return stampSpots[i]
    }

    /**
     * Downloads by pipe: a glass pipe from the internet's hatch along the wall, a spout over each download's open box by
     * the download desk; what comes in flows down the pipe in green and fills its box as far as the download has got, and
     * at 100% the box is shut and taped (and stamped, by the VPN that inspects them). Finished ones wait there for Radarr.
     */
    private fun pipeline(b: Builder, d: OfficeData?) {
        val (ax, az) = railA
        val active = d?.downloads.orEmpty().take(3)
        val f0 = b.flags
        val glass = c(0x553A8FC8); val rim = c(0xFF5A6070)
        val pipeY = 2.62f
        val (lx0, lz0) = slot(0); val (lx2, lz2) = slot(2)
        b.flags = GLOW
        // out of the hatch to the line of boxes, then along it
        if (railBack) {
            b.box(ax - 0.08f, pipeY, -RB + 0.12f, ax + 0.08f, pipeY + 0.16f, lz0 + 0.08f, glass)
            b.box(ax - 0.08f, pipeY, lz0 - 0.08f, lx2 + 0.08f, pipeY + 0.16f, lz0 + 0.08f, glass)
        } else {
            b.box(-RW + 0.12f, pipeY, az - 0.08f, lx0 + 0.08f, pipeY + 0.16f, az + 0.08f, glass)
            b.box(lx0 - 0.08f, pipeY, min(az, lz2) - 0.08f, lx0 + 0.08f, pipeY + 0.16f, max(az, lz2) + 0.08f, glass)
        }
        b.flags = OUTLINE
        for (i in 0 until 3) {
            val (sx, sz) = slot(i)
            b.box(sx - 0.05f, 1.3f, sz - 0.05f, sx + 0.05f, pipeY, sz + 0.05f, rim)
            b.cyl(sx, 1.08f, sz, 0.13f, 0.22f, rim, 10, rTop = 0.05f)
            b.box(sx - 0.1f, pipeY + 0.16f, sz - 0.02f, sx + 0.1f, RH, sz + 0.02f, c(0xFF0E0E10))
        }
        // the boxes: open while they fill, shut at 100%; then the finished ones waiting for Radarr
        val waiting = min(inBasket, 3 - active.size).coerceAtLeast(0)
        for (i in 0 until active.size + waiting) {
            val (sx, sz) = slot(i)
            val f = active.getOrNull(i)
            val k = f?.fraction?.coerceIn(0f, 1f) ?: 1f
            val done = k >= 0.999f
            b.flags = OUTLINE
            if (done) {
                b.box(sx - 0.24f, 0f, sz - 0.24f, sx + 0.24f, 0.46f, sz + 0.24f, CARDBOARD, c(0xFFD4AA72))
                b.box(sx - 0.245f, 0.4f, sz - 0.04f, sx + 0.245f, 0.465f, sz + 0.04f, TAPE)
                if (OfficeLayout.vpnStyle == 1 && (f == null || f.key in stamped)) {
                    b.flags = GLOW; b.box(sx - 0.12f, 0.2f, sz + 0.241f, sx + 0.12f, 0.32f, sz + 0.246f, c(0xFF2FB36A))
                }
            } else {
                b.box(sx - 0.24f, 0f, sz - 0.24f, sx + 0.24f, 0.03f, sz + 0.24f, CARDBOARD)
                b.box(sx - 0.24f, 0f, sz - 0.24f, sx - 0.21f, 0.46f, sz + 0.24f, CARDBOARD, c(0xFFD4AA72))
                b.box(sx + 0.21f, 0f, sz - 0.24f, sx + 0.24f, 0.46f, sz + 0.24f, CARDBOARD, c(0xFFD4AA72))
                b.box(sx - 0.21f, 0f, sz - 0.24f, sx + 0.21f, 0.46f, sz - 0.21f, CARDBOARD, c(0xFFD4AA72))
                b.box(sx - 0.21f, 0f, sz + 0.21f, sx + 0.21f, 0.46f, sz + 0.24f, CARDBOARD, c(0xFFD4AA72))
                b.push(); b.mat.translate(sx - 0.24f, 0.46f, sz).rotZ(0.9f); b.box(-0.2f, 0f, -0.23f, 0f, 0.012f, 0.23f, CARDBOARD); b.pop()
                b.push(); b.mat.translate(sx + 0.24f, 0.46f, sz).rotZ(-0.9f); b.box(0f, 0f, -0.23f, 0.2f, 0.012f, 0.23f, CARDBOARD); b.pop()
                b.flags = GLOW
                b.box(sx - 0.2f, 0.03f, sz - 0.2f, sx + 0.2f, 0.05f + 0.38f * k, sz + 0.2f, c(0xFF2FB36A), c(0xFF4ADE80))
                // what's coming in: down the pipe, out of the spout into the box
                val pts = if (railBack) listOf(Triple(ax, pipeY + 0.08f, -RB + 0.15f), Triple(ax, pipeY + 0.08f, sz), Triple(sx, pipeY + 0.08f, sz), Triple(sx, 1.05f, sz), Triple(sx, 0.08f + 0.38f * k, sz))
                    else listOf(Triple(-RW + 0.15f, pipeY + 0.08f, az), Triple(sx, pipeY + 0.08f, az), Triple(sx, pipeY + 0.08f, sz), Triple(sx, 1.05f, sz), Triple(sx, 0.08f + 0.38f * k, sz))
                val lens = pts.zipWithNext { p0, p1 -> abs(p1.first - p0.first) + abs(p1.second - p0.second) + abs(p1.third - p0.third) }
                val total = lens.sum()
                val moving = (d?.moving ?: 0) > 0
                for (j in 0 until 7) {
                    var u = ((if (moving) t * 0.35f else 0f) + j / 7f + i * 0.13f) % 1f * total
                    var seg = 0
                    while (seg < lens.size - 1 && u > lens[seg]) { u -= lens[seg]; seg++ }
                    val a0 = pts[seg]; val a1 = pts[seg + 1]; val w = (u / lens[seg].coerceAtLeast(1e-3f)).coerceIn(0f, 1f)
                    val px = a0.first + (a1.first - a0.first) * w; val py = a0.second + (a1.second - a0.second) * w; val pz = a0.third + (a1.third - a0.third) * w
                    b.box(px - 0.04f, py - 0.04f, pz - 0.04f, px + 0.04f, py + 0.04f, pz + 0.04f, c(0xFF7CFFB0))
                }
            }
        }
        b.flags = f0
    }

    /** What the helpers show while they work, in the ways being tried out: the VPN's shield, FlareSolverr's check and pass. */
    private fun helperExtras(b: Builder) {
        val f0 = b.flags
        if (OfficeLayout.vpnStyle == 2 && downloading) downloadDesk()?.let { dl ->
            val (s0x, s0z) = slot(0); val cx = (dl.x + s0x) / 2f; val cz = (dl.z + s0z) / 2f - 0.3f
            val a = (0x30 + 0x18 * sin(t * 2.2f)).toInt().coerceIn(0, 255)
            b.flags = GLOW; b.ball(cx, 0f, cz, 1.9f, 1.75f, 1.6f, (a shl 24) or 0x4ADE80, 6, 18, top = 0.5f)
        }
        val fl = people.firstOrNull { it.staff && it.desk?.info?.service == OfficeApp.FlareSolverr && !it.walking && it.spot === it.desk?.spot }
        val pr = desks.firstOrNull { it.info.service == OfficeApp.Prowlarr }
        if (OfficeLayout.flareStyle > 0 && prowlarrLooking && fl != null) {
            val c = (t + fl.seed) % 5f
            val fx = sin(fl.yaw); val fz = cos(fl.yaw)
            if (c < 3f) {
                val cy = r.yaw; val ux = cos(cy); val uz = -sin(cy)
                val w = 1.3f; val h = 0.63f
                val ox = fl.x + fx * 1.25f - ux * w / 2f; val oz = fl.z + fz * 1.25f - uz * w / 2f
                b.flags = GLOW
                b.panel(ox, 1.9f, oz, ux * w, 0f, uz * w, 0f, -h, 0f, c(0xFF1A1820), if (OfficeLayout.flareStyle == 1) D_CHECK else D_PUZZLE, 296f, 144f, GLOW)
            } else if (pr != null) {
                // the pass, slid across the desk to Prowlarr
                val k = ((c - 3f) / 1.6f).coerceIn(0f, 1f)
                val x = fl.x + (pr.x - fl.x) * k; val z = fl.z + (pr.z - fl.z) * k
                b.flags = OUTLINE; b.box(x - 0.09f, 0.8f, z - 0.06f, x + 0.09f, 0.815f, z + 0.06f, c(0xFFF2EFE8))
                b.flags = GLOW; b.box(x - 0.07f, 0.816f, z - 0.03f, x - 0.01f, 0.82f, z + 0.03f, c(0xFF2FB36A))
            }
        }
        b.flags = f0
    }

    /** What Prowlarr found goes back to Radarr (Sonarr for a show), who picks it and takes it to the download program. */
    private fun sendToDownload(tv: Boolean) {
        val prowlarr = staffOf(OfficeApp.Prowlarr) ?: return
        val dl = downloadDesk() ?: desks.firstOrNull { it.kind == Desk.Kind.Desk && downloadsDesk(it.info.service) } ?: return
        val arr = staffOf(if (tv) OfficeApp.Sonarr else OfficeApp.Radarr) ?: staffOf(if (tv) OfficeApp.Radarr else OfficeApp.Sonarr)
        prowlarr.errands += Errand(prowlarr.desk!!.spot, 0.3f) { prowlarr.carry = Item.Box }
        if (arr != null) prowlarr.errands += Errand(visitSpot(arr.desk!!), 0.8f) {
            prowlarr.carry = null
            arr.errands += Errand(arr.desk!!.spot, 0.3f) { arr.carry = Item.Box }
            arr.errands += Errand(visitSpot(dl), 0.8f) { arr.carry = null }
            arr.errands += Errand(arr.desk!!.spot, 0.1f)
        } else prowlarr.errands += Errand(visitSpot(dl), 0.8f) { prowlarr.carry = null }
        prowlarr.errands += Errand(prowlarr.desk!!.spot, 0.1f)
    }

    /**
     * The way a film goes, from what changed since a moment ago: a request said yes to goes from Seerr's pile to
     * Radarr (or Sonarr), who takes it to Prowlarr to search for, a download that starts takes Prowlarr's box to the download desk, one that finishes lands in the basket
     * and Radarr (a show: Sonarr) carries it to the shelf as a DVD, giving Bazarr a page for its subtitles, and a film
     * that starts playing has the projectionist fetch its reel from the shelf first.
     */
    private fun flow(d: OfficeData) {
        val fresh = settling
        // requests said yes to
        // a new request: whoever asked comes in with it and puts it in front of Seerr's desk
        if (lastPending >= 0 && d.pending > lastPending && !fresh) desks.firstOrNull { it.kind == Desk.Kind.Reception }?.let { dk ->
            val asked = d.desks.firstOrNull { it.service == OfficeApp.Seerr }?.say.orEmpty().filter { ": " in it }.map { it.substringBefore(": ") }
            repeat(min(d.pending - lastPending, 3)) { k ->
                val name = asked.getOrNull(k) ?: OfficeHost.tr("Someone")
                val id = d.watching.firstOrNull { it.user == name }?.userId ?: name
                val v = Person("req:" + visitors++, guestLook(name, id), null, name, id)
                v.visitor = true; v.via = homeDoor; v.carry = Item.Box; place(v, homeDoor); people += v
                val (x, z) = at(dk, -0.5f + k * 0.5f, OfficeLayout.pile + 0.7f)
                val (wx, wz) = at(dk, 0f, OfficeLayout.pile + 1.5f)
                incoming++
                v.errands += Errand(Spot(x, z, dk.yaw + PI_F, StaffPose.Stand, listOf(wx to AISLE, wx to wz), shared = false), 1.0f) {
                    v.carry = null; incoming = (incoming - 1).coerceAtLeast(0)
                }
            }
        }
        if (lastPending >= 0 && d.pending < lastPending && !fresh) repeat(min(lastPending - d.pending, 3)) {
            val seerr = staffOf(OfficeApp.Seerr); val prowlarr = desks.firstOrNull { it.info.service == OfficeApp.Prowlarr }
            val front = desks.firstOrNull { it.kind == Desk.Kind.Reception }
            // Radarr (or Sonarr) decides what to get and asks Prowlarr to search for it
            val arr = staffOf(OfficeApp.Radarr) ?: staffOf(OfficeApp.Sonarr)
            val found = {
                expecting = (expecting - 1).coerceAtLeast(0)
                // already downloading by the time the request got here (searching is quick): straight on with what's found
                if (early > 0) { early--; sendToDownload(false) } else { if (searching == 0) searchSince = t; searching++ }
            }
            if (seerr != null && prowlarr != null && front != null) {
                expecting++
                seerr.errands += Errand(pileSpot(front), 0.6f) { seerr.carry = Item.Box }
                if (arr != null) {
                    seerr.errands += Errand(visitSpot(arr.desk!!), 0.8f) {
                        seerr.carry = null
                        arr.errands += Errand(arr.desk!!.spot, 0.4f) { arr.carry = Item.Box }
                        arr.errands += Errand(visitSpot(prowlarr), 0.8f) { arr.carry = null; found() }
                        arr.errands += Errand(arr.desk!!.spot, 0.1f)
                    }
                } else seerr.errands += Errand(visitSpot(prowlarr), 0.8f) { seerr.carry = null; found() }
                seerr.errands += Errand(seerr.desk!!.spot, 0.1f)
            } else if (prowlarr != null) { if (searching == 0) searchSince = t; searching++ }
        }
        lastPending = d.pending
        // downloads starting and finishing
        val now = d.downloads.associateBy { it.key }
        d.downloads.forEach { tvOf[it.key] = it.tv }
        val before = lastFetch
        if (before != null && !fresh) {
            for (k in now.keys - before) {
                if (searching > 0) { searching--; sendToDownload(now[k]?.tv == true) }
                // the request is still on its way to Prowlarr: it goes on to the download as soon as it gets there
                else if (expecting > early) early++
            }
            for (k in before - now.keys) if (hasRail) {
                inBasket++
                val tv = tvOf.remove(k) == true
                val mover = staffOf(if (tv) OfficeApp.Sonarr else OfficeApp.Radarr) ?: staffOf(if (tv) OfficeApp.Radarr else OfficeApp.Sonarr)
                val bazarr = desks.firstOrNull { it.info.service == OfficeApp.Bazarr }
                if (mover == null) { inBasket--; shelfExtra++; continue }
                mover.errands += Errand(basketSpot, 0.9f) { inBasket = (inBasket - 1).coerceAtLeast(0); mover.carry = Item.Dvd }
                mover.errands += Errand(shelfSpot, 0.9f) { mover.carry = if (bazarr != null) Item.Paper else null; shelfExtra++ }
                if (bazarr != null) mover.errands += Errand(visitSpot(bazarr), 0.8f) { mover.carry = null; if (pages == 0) pageUntil = t + 12f; pages++ }
                mover.errands += Errand(mover.desk!!.spot, 0.1f)
            }
        }
        lastFetch = now.keys
        // a download just finished filling its box: the VPN goes over and stamps it private
        d.downloads.take(3).forEachIndexed { i, f ->
            if (f.fraction >= 0.999f && seenDone.add(f.key) && !fresh && OfficeLayout.vpnStyle == 1 && OfficeLayout.pipe)
                staffOf(OfficeApp.Vpn)?.let { v -> v.errands += Errand(stampSpot(i), 1.6f) { stamped += f.key }; v.errands += Errand(v.desk!!.spot, 0.1f) }
            else if (fresh) { seenDone += f.key; stamped += f.key }
        }
        // a box Prowlarr never found anything for is let go after a while
        if (searching > 0 && t - searchSince > 600f) { searching = 0 }
        // a box on its way to Prowlarr that never got there (someone stopped answering on the way) is let go
        if (expecting > 0 && people.none { p -> p.staff && p.desk?.info?.service.let { it == OfficeApp.Seerr || it == OfficeApp.Radarr || it == OfficeApp.Sonarr } &&
                (p.carry == Item.Box || p.errands.isNotEmpty()) }) { expecting = 0; early = 0 }
        // Bazarr's page written: off to the shelf to put it in with its film
        val bz = staffOf(OfficeApp.Bazarr)
        if (pages > 0 && t > pageUntil && bz != null && bz.errands.isEmpty() && !bz.walking) {
            bz.errands += Errand(bz.desk!!.spot, 0.1f) { bz.carry = Item.Paper }
            bz.errands += Errand(shelfSpot, 1.6f) { bz.carry = null; pages--; pageUntil = t + 12f }
            bz.errands += Errand(bz.desk!!.spot, 0.1f)
        } else if (pages > 0 && bz == null) pages = 0
        // the server's own count caught up with the films just put on the shelf
        if (d.library != lastLibrary) { if (lastLibrary >= 0 && d.library > lastLibrary) shelfExtra = (shelfExtra - (d.library - lastLibrary)).coerceAtLeast(0); lastLibrary = d.library }
        // films starting: their reel first (or straight on, while the room is only opening, or with no projectionist)
        val sessions = d.watching.filter { it.film != null }.map { it.sessionId }.toSet()
        reelReady.retainAll(sessions); reelAsked.retainAll(sessions)
        for (sid in sessions) if (sid !in reelReady && sid !in reelAsked) {
            val pj = booth
            if (fresh || pj == null || byKey[pj.key]?.mood == Mood.Down) { reelReady += sid; continue }
            reelAsked += sid
            pj.errands += Errand(shelfSpot, 1.0f) { pj.carry = Item.Reel }
            pj.errands += Errand(pj.desk!!.spot, 1.0f) { pj.carry = null; reelReady += sid }
        }
    }

    private fun place(p: Person, s: Spot) { p.spot = s; if (s.shared) s.taken = p; p.x = s.x; p.z = s.z; p.yaw = s.yaw }

    private fun go(p: Person, s: Spot) {
        val from = p.spot
        if (from === s) return
        if (from != null && from.shared && from.taken === p) from.taken = null
        if (s.shared) s.taken = p
        val wasWalking = p.walking
        p.path.clear()
        if (s.direct || from?.direct == true) { p.path += floatArrayOf(s.x, s.z); p.spot = s; return }
        if (from != null && !wasWalking) for (i in from.way.size - 2 downTo 0) p.path += from.way[i]
        p.path += s.way
        p.spot = s
    }

    /**
     * The profiles: those watching a film sit on the cinema sofa (one per film), those online without one gather in
     * the online corner with their phones. Someone who starts a film walks over from the corner, and back when it
     * ends; whoever goes offline leaves by the door, and newcomers come in through it.
     */
    private fun syncGuests(d: OfficeData) {
        val films = d.watching.filter { it.film != null }
        val watchingUsers = films.map { it.userId }.toSet()
        val onl = (d.watching.filter { it.film == null && it.userId !in watchingUsers }.map { it.userId to it.user } +
            listOfNotNull(d.me?.takeIf { it !in watchingUsers }?.let { it to d.meName })).distinctBy { it.first }
        val viaUser = d.watching.associate { it.userId to viaOf(it.remote) } + listOfNotNull(d.me?.let { it to d.meVia })
        val want = films.map { it.sessionId }.toSet() + onl.map { "on:" + it.first }
        val guests = people.filter { !it.staff && !it.leaving && !it.visitor }
        // what's on, for those already on the sofa
        for (f in films) guests.firstOrNull { it.key == f.sessionId }?.let { it.film = f.film; it.paused = f.paused }
        for (f in films) {
            if (people.any { it.key == f.sessionId }) continue
            val seat = seats.firstOrNull { it.taken == null } ?: break
            val g = guests.firstOrNull { it.online && it.userId == f.userId && it.key !in want }
                ?: Person(f.sessionId, guestLook(f.user, f.userId), null, f.user, f.userId).also { n ->
                    n.via = doorFor(viaOf(f.remote)); place(n, if (!settling) n.via!! else seat); people += n }
            g.key = f.sessionId; g.online = false; g.film = f.film; g.paused = f.paused
            if (g.spot !== seat) go(g, seat)
        }
        for ((id, name) in onl) {
            val key = "on:$id"
            if (people.any { it.key == key }) continue
            val spot = onlineSpots.firstOrNull { it.taken == null } ?: break
            val g = people.firstOrNull { !it.staff && !it.leaving && !it.visitor && !it.online && it.userId == id && it.key !in want }
                ?: Person(key, guestLook(name, id), null, if (id == d.me) OfficeHost.tr("You") else name, id).also { n ->
                    n.via = doorFor(viaUser[id] ?: "home"); place(n, if (!settling) n.via!! else spot); people += n }
            g.key = key; g.online = true; g.film = null
            if (g.spot !== spot) go(g, spot)
        }
        for (g in people) if (!g.staff && !g.leaving && !g.visitor && g.key !in want) { g.leaving = true; go(g, g.via ?: homeDoor) }
    }

    private fun think(p: Person) {
        if (!p.staff) {
            if (p.visitor && !p.leaving) {
                val e = p.errands.firstOrNull()
                if (e == null) { p.leaving = true; go(p, p.via ?: homeDoor); return }
                if (p.spot !== e.to) { go(p, e.to); p.errandAt = 0f; return }
                if (p.walking) return
                if (p.errandAt == 0f) p.errandAt = t + e.wait
                if (t >= p.errandAt) { p.errands.removeFirst(); p.errandAt = 0f; e.done() }
                return
            }
            if (p.leaving && !p.walking && p.spot === (p.via ?: homeDoor)) p.gone = true
            return
        }
        val dk = p.desk ?: return
        val info = byKey[p.key]
        p.mood = moodOf(dk, info?.mood ?: Mood.Unknown)
        // sent somewhere with something: that comes before the desk or a break
        p.errands.firstOrNull()?.let { e ->
            if (p.spot !== e.to) { go(p, e.to); p.errandAt = 0f; return }
            if (p.walking) return
            if (p.errandAt == 0f) p.errandAt = t + e.wait
            if (t >= p.errandAt) { p.errands.removeFirst(); p.errandAt = 0f; e.done() }
            return
        }
        val busy = info?.busy ?: 0
        if (p.lastBusy >= 0 && busy < p.lastBusy && !p.walking && p.spot === dk.spot) p.cheerUntil = t + 2.4f
        p.lastBusy = busy
        val atDesk = dk.kind == Desk.Kind.Post || p.mood != Mood.Idle
        // the first real news of them: already where it puts them, not walking off while the room opens
        if (!p.settled && info != null && p.mood != Mood.Unknown) {
            p.settled = true
            if (!atDesk && settling) {
                idle.filter { it.taken == null }.takeIf { it.isNotEmpty() }?.let { free ->
                    place(p, free[rnd.nextInt(free.size)]); p.path.clear(); p.idleUntil = t + 10f + rnd.nextFloat() * 30f; return
                }
            }
        }
        if (atDesk) { if (p.spot !== dk.spot) go(p, dk.spot); return }
        if (p.walking || t < p.idleUntil) return
        // nothing to do: rest in the break corner, somewhere free (a ping-pong partner waiting counts double), changing
        // spot now and then; the desk only when the corner is full
        val free = idle.filter { it.taken == null || it.taken === p }
        val partner = (pingA.taken != null && pingA.taken !== p && pingB.taken == null) || (pingB.taken != null && pingB.taken !== p && pingA.taken == null)
        val pick = when {
            partner && rnd.nextFloat() < 0.6f -> if (pingA.taken == null) pingA else pingB
            free.isEmpty() -> dk.spot
            p.spot in idle && rnd.nextFloat() < 0.5f -> p.spot!!
            else -> free[rnd.nextInt(free.size)]
        }
        go(p, pick)
        p.idleUntil = t + 45f + rnd.nextFloat() * 45f
    }

    private fun move(p: Person, dt: Float) {
        val s = p.spot
        if (p.walking) {
            val tgt = p.path[0]
            val dx = tgt[0] - p.x; val dz = tgt[1] - p.z
            val dist = sqrt(dx * dx + dz * dz)
            // a little quicker with something to bring somewhere
            val stepLen = (if (p.errands.isNotEmpty()) 2.4f else 1.75f) * dt
            if (dist <= stepLen) { p.x = tgt[0]; p.z = tgt[1]; p.path.removeAt(0) }
            else { p.x += dx / dist * stepLen; p.z += dz / dist * stepLen }
            if (dist > 0.001f) p.yaw = turn(p.yaw, atan2(dx, dz), dt * 10f)
            p.phase += dt * 9.5f
        } else if (s != null) p.yaw = turn(p.yaw, s.yaw, dt * 6f)
    }

    private fun turn(from: Float, to: Float, k: Float): Float {
        var d = (to - from) % (2 * PI_F)
        if (d > PI_F) d -= 2 * PI_F
        if (d < -PI_F) d += 2 * PI_F
        return from + d * k.coerceAtMost(1f)
    }

    private fun chatter() {
        for (p in people) if (p.say != null && t > p.sayUntil) p.say = null
        if (t < nextChat) return
        nextChat = t + 4.5f + rnd.nextFloat() * 4f
        val can = people.filter { it.staff && it.say == null && !it.walking && it.mood != Mood.Down && it.mood != Mood.Away && linesOf(it).isNotEmpty() }
        if (can.isEmpty()) return
        // Seerr with requests waiting speaks up more often than the rest
        val seerr = can.firstOrNull { it.desk?.kind == Desk.Kind.Reception && it.mood == Mood.Working }
        val p = if (seerr != null && rnd.nextFloat() < 0.4f) seerr else can[rnd.nextInt(can.size)]
        // only real news: what an app is busy with, a warning, an update (no small talk)
        val lines = if (p.staff) linesOf(p) else emptyList()
        if (lines.isEmpty()) return
        p.say = lines[rnd.nextInt(lines.size)]; p.sayUntil = t + 4.6f
    }

    /** What someone may say: the host's news, except Prowlarr's searching and Bazarr's pages, which only the room knows. */
    private fun linesOf(p: Person): List<String> = when (p.desk?.info?.service) {
        OfficeApp.Prowlarr -> if (searching > 0) listOf(data?.sources?.let { OfficeHost.tr("Looking for it in") + " $it " + OfficeHost.tr("sources") } ?: OfficeHost.tr("Looking for it"))
            else byKey[p.key]?.say.orEmpty().filterNot { it.contains("earch") }
        OfficeApp.Bazarr -> if (pages > 0) listOf(OfficeHost.tr("Writing the subtitles")) else byKey[p.key]?.say.orEmpty()
        else -> byKey[p.key]?.say.orEmpty()
    }

    // ---- the room, built once per set of apps ------------------------------------------------------

    private fun buildStatic() {
        stat.clear(); sb.reset()
        val b = sb
        b.ground(-RW, -RB, 3f, RF, FLOOR)
        b.ground(3f, -RB, RW, RF, WOOD)
        b.ground(3.9f, CZ - 0.7f, 8.1f, CZ + 2.5f, RUG_A, 0.004f)
        // the break corner's rug, under the sofa, the coffee, the water and the ping-pong table
        b.ground(SOFA_X - 2.1f, PZ - 1.4f, RW - 0.05f, RF - 0.05f, RUG_B, 0.004f)
        b.ground(OX - 2.0f, OZ - 1.7f, OX + 2.0f, OZ + 1.6f, c(0xFF22303A), 0.004f)
        // the requests window, where requests come in, with the front desk behind it
        desks.firstOrNull { it.kind == Desk.Kind.Reception }?.let { dk -> if (OfficeLayout.window > 0f) b.at(dk.x, 0f, dk.z, dk.yaw) {
            val wz = OfficeLayout.window
            for (side in floatArrayOf(-0.95f, 0.88f)) b.box(side, 0f, wz, side + 0.07f, 1.95f, wz + 0.08f, c(0xFF2F2C38), c(0xFF4A4558))
            b.box(-0.95f, 1.88f, wz, 0.95f, 1.95f, wz + 0.08f, c(0xFF2F2C38), c(0xFF4A4558))
            b.panel(-0.7f, 1.82f, wz + 0.085f, 1.4f, 0f, 0f, 0f, -0.6f, 0f, c(0xFF2F2C38), D_SIGN, 280f, 120f, GLOW)
            b.panel(0.7f, 1.82f, wz - 0.005f, -1.4f, 0f, 0f, 0f, -0.6f, 0f, c(0xFF2F2C38), D_SIGN, 280f, 120f, GLOW)
        } }
        // the whiteboard (on the left wall, past the internet's hatch) and the clock (over the two doors)
        if (OfficeLayout.whiteboard) b.panel(-RW + 0.02f, 2.15f, 6.9f, 0f, 0f, -1.1f, 0f, -0.85f, 0f, WHITE, D_BOARD, 360f, 278f, 0)
        b.panel(1.78f, 3.08f, -RB + 0.02f, 0.36f, 0f, 0f, 0f, -0.36f, 0f, WHITE, D_CLOCK, 100f, 100f, 0)
        // the two ways in for people: Home (the home network) and Away (Tailscale), lit, each with a mat in its colour
        for ((x0, id, col) in listOf(Triple(1.02f, D_DOOR_HOME, c(0xFFE8C27E)), Triple(2.01f, D_DOOR_TS, c(0xFF8EA6FF)))) {
            b.flags = OUTLINE or GLOW
            b.box(x0 - 0.06f, 0f, -RB, x0, 2.62f, -RB + 0.06f, col)
            b.box(x0 + 0.9f, 0f, -RB, x0 + 0.96f, 2.62f, -RB + 0.06f, col)
            b.box(x0 - 0.06f, 2.56f, -RB, x0 + 0.96f, 2.62f, -RB + 0.06f, col)
            b.panel(x0, 2.56f, -RB + 0.03f, 0.9f, 0f, 0f, 0f, -2.56f, 0f, c(0xFF2E2B33), id, 140f, 398f, GLOW)
            b.flags = OUTLINE
            b.ground(x0 - 0.05f, -RB + 0.08f, x0 + 0.95f, -RB + 0.95f, (col and 0x00FFFFFF) or 0x66000000, 0.005f)
        }
        // the numbered spots on the floor, in the order a film goes through them
        stations.clear()
        fun station(n: Int, x: Float, z: Float) { stations += Triple(n, x, z); b.ground(x - 1.05f, z - 0.31f, x + 1.05f, z + 0.31f, 0, 0.006f, D_STATION + n, 420f, 124f) }
        val sv = desks.mapNotNull { it.info.service }.toSet()
        // (behind the front desk's chair, where it isn't hidden behind it)
        val gap = OfficeLayout.stationGap
        fun front(dk: Desk, g: Float) = (dk.x - sin(dk.yaw) * g) to (dk.z - cos(dk.yaw) * g)
        desks.firstOrNull { it.kind == Desk.Kind.Reception }?.let { dk ->
            (if (OfficeLayout.window <= 0f) at(dk, 0f, OfficeLayout.pile + 1.15f) else front(dk, gap - 0.2f)).let { (x, z) -> station(1, x, z) } }
        desks.firstOrNull { it.info.service == OfficeApp.Prowlarr }?.let { front(it, gap).let { (x, z) -> station(2, x, z) } }
        downloadDesk()?.let { front(it, OfficeLayout.downloadGap).let { (x, z) -> station(3, x, z) } }
        station(4, 6.0f, -0.75f)
        if (sv.isEmpty()) stations.removeAll { it.first != 4 }
        // the big screen, its cabinet and speakers
        b.box(3.3f, 0.78f, -RB, 8.9f, 2.82f, -RB + 0.1f, BEZEL)
        b.panel(3.4f, 2.74f, -RB + 0.105f, 5.3f, 0f, 0f, 0f, -1.88f, 0f, c(0xFF050507), D_CINEMA, 530f, 188f, GLOW)
        b.box(4.0f, 0f, -RB, 8.2f, 0.42f, -RB + 0.5f, c(0xFF1E1C22), c(0xFF2A2730))
        b.box(2.95f, 0f, -RB + 0.05f, 3.25f, 1.25f, -RB + 0.35f, DARK)
        b.box(8.95f, 0f, -RB + 0.05f, 9.25f, 1.25f, -RB + 0.35f, DARK)
        // the cinema sofa (three seats, so the ones on it stand in the right order) near the screen, and beanbags behind it
        for (i in 0 until 3) {
            val x0 = 4.5f + i * 1.0f
            b.box(x0, 0f, CZ, x0 + 1.0f, 0.2f, CZ + 0.95f, c(0xFF3A2A1E))
            b.box(x0, 0.2f, CZ, x0 + 1.0f, 0.44f, CZ + 0.7f, COUCH, COUCH_SEAT)
            b.box(x0, 0.2f, CZ + 0.7f, x0 + 1.0f, 0.98f, CZ + 0.95f, COUCH)
        }
        b.box(4.3f, 0f, CZ, 4.5f, 0.66f, CZ + 0.95f, COUCH); b.box(7.5f, 0f, CZ, 7.7f, 0.66f, CZ + 0.95f, COUCH)
        b.cyl(4.6f, 0f, CZ + 1.9f, 0.42f, 0.24f, BEAN, 10, rTop = 0.36f); b.cyl(7.4f, 0f, CZ + 1.9f, 0.42f, 0.24f, BEAN2, 10, rTop = 0.36f)
        // the staff sofa, facing the room
        for (i in 0 until 3) {
            val x0 = SOFA_X - 1.8f + i * 1.2f
            b.box(x0, 0f, SOFA_Z, x0 + 1.2f, 0.2f, SOFA_Z + 1.0f, c(0xFF22202A))
            b.box(x0, 0.2f, SOFA_Z, x0 + 1.2f, 0.44f, SOFA_Z + 0.75f, c(0xFF3D4A5E), c(0xFF4A5970))
            b.box(x0, 0.2f, SOFA_Z + 0.75f, x0 + 1.2f, 0.96f, SOFA_Z + 1.0f, c(0xFF3D4A5E))
        }
        b.box(SOFA_X - 2.0f, 0f, SOFA_Z, SOFA_X - 1.8f, 0.64f, SOFA_Z + 1.0f, c(0xFF3D4A5E)); b.box(SOFA_X + 1.8f, 0f, SOFA_Z, SOFA_X + 2.0f, 0.64f, SOFA_Z + 1.0f, c(0xFF3D4A5E))
        // the online corner: a rug, a round table with four stools, and its sign
        b.cyl(OX, 0f, OZ, 0.28f, 0.04f, METAL, 10); b.cyl(OX, 0.04f, OZ, 0.05f, 0.7f, METAL, 6)
        b.cyl(OX, 0.74f, OZ, 0.5f, 0.05f, c(0xFF2C4A5A), 12, topColor = c(0xFF3D6275))
        for (s in onlineSpots) if (s.pose == StaffPose.Stool) {
            b.cyl(s.x, 0f, s.z, 0.17f, 0.03f, METAL, 8); b.cyl(s.x, 0.03f, s.z, 0.035f, 0.55f, METAL, 6)
            b.cyl(s.x, 0.58f, s.z, 0.2f, 0.06f, c(0xFF7A3E4A), 10, topColor = c(0xFF8E4A58))
        }
        b.box(OX - 1.68f, 0f, OZ + 1.35f, OX - 1.63f, 1.15f, OZ + 1.4f, METAL)
        b.panel(OX - 2.0f, 1.45f, OZ + 1.42f, 0.7f, 0f, 0f, 0f, -0.5f, 0f, c(0xFF1A1820), D_ONLINE, 140f, 100f, OUTLINE)
        // the kitchen corner, on the left by the front wall: counter with the coffee machine; the water cooler by the ping-pong table
        b.box(KX - 0.9f, 0f, RF - 0.7f, KX + 0.9f, 0.94f, RF, COUNTER, COUNTER_TOP)
        b.box(KX - 0.25f, 0.94f, RF - 0.5f, KX + 0.25f, 1.42f, RF - 0.05f, MACHINE)
        b.flags = OUTLINE or GLOW; b.box(KX - 0.1f, 1.22f, RF - 0.54f, KX, 1.3f, RF - 0.5f, c(0xFF7FCFA6)); b.flags = OUTLINE
        b.cyl(KX + 0.5f, 0.94f, RF - 0.4f, 0.06f, 0.12f, MUG); b.cyl(KX + 0.68f, 0.94f, RF - 0.25f, 0.06f, 0.12f, c(0xFF5A8FD8))
        b.box(WX - 0.22f, 0f, RF - 0.6f, WX + 0.23f, 0.95f, RF - 0.15f, c(0xFFDADDE2))
        b.cyl(WX, 0.95f, RF - 0.38f, 0.17f, 0.42f, c(0xFF7DB9E6), 8, rTop = 0.12f)
        // the ping-pong table, in two halves either side of the net
        b.box(PX - 1.3f, 0.7f, PZ - 0.75f, PX, 0.76f, PZ + 0.75f, TABLE_GREEN); b.box(PX, 0.7f, PZ - 0.75f, PX + 1.3f, 0.76f, PZ + 0.75f, TABLE_GREEN)
        b.box(PX - 0.02f, 0.76f, PZ - 0.8f, PX + 0.02f, 0.92f, PZ + 0.8f, c(0xFFE8E8E8))
        for ((lx, lz) in listOf(-1.15f to -0.6f, 1.15f to -0.6f, -1.15f to 0.6f, 1.15f to 0.6f)) b.box(PX + lx - 0.04f, 0f, PZ + lz - 0.04f, PX + lx + 0.04f, 0.7f, PZ + lz + 0.04f, METAL)
        // plants
        for ((px, pz) in listOf(10.4f to -6.4f, 10.6f to RF - 0.45f)) plant(b, px, pz)
        // the Docker rack in the far corner
        b.box(-10.8f, 0f, -6.8f, -9.6f, 2.25f, -5.7f, RACK, c(0xFF1E1E24))
        b.panel(-10.72f, 2.16f, -5.69f, 1.04f, 0f, 0f, 0f, -2.06f, 0f, c(0xFF0A0A0D), D_RACK, 104f, 206f, GLOW)
        // the internet: no door for people, a hatch up on the left wall where downloads come in onto the rail
        b.box(-RW, 2.28f, HATCH_Z - 0.58f, -RW + 0.12f, 3.12f, HATCH_Z + 0.58f, c(0xFF24222A))
        b.panel(-RW + 0.125f, 3.06f, HATCH_Z + 0.52f, 0f, 0f, -1.04f, 0f, -0.72f, 0f, c(0xFF15141A), D_DOOR, 208f, 144f, GLOW)
        // lamps over the desks
        for (dk in desks) if (dk.kind == Desk.Kind.Desk || dk.kind == Desk.Kind.Booth) {
            val lx = dk.x + sin(dk.yaw) * 0.9f; val lz = dk.z + cos(dk.yaw) * 0.9f
            b.box(lx - 0.01f, 2.68f, lz - 0.01f, lx + 0.01f, 3.6f, lz + 0.01f, c(0xFF0E0E10))
            b.cyl(lx, 2.42f, lz, 0.3f, 0.26f, c(0xFF1E1E22), 8, rTop = 0.08f)
        }
        // the rail downloads ride on: in at the internet door, past the download desks, round the corner and along the
        // far wall to Bazarr, where they drop into a basket for their subtitles (step 4 to step 5)
        if (hasRail) {
            val (ax, az) = railA; val (bx, bz) = railB
            if (!OfficeLayout.pipe) {
            if (railBack) b.box(min(ax, bx), 2.86f, az - 0.06f, max(ax, bx), 2.93f, az + 0.06f, METAL)
            else b.box(ax - 0.06f, 2.86f, min(az, bz), ax + 0.06f, 2.93f, max(az, bz), METAL)
            for (k in floatArrayOf(0.08f, 0.5f)) { val hx = ax + (bx - ax) * k; val hz = az + (bz - az) * k; b.box(hx - 0.03f, 2.93f, hz - 0.02f, hx + 0.03f, RH, hz + 0.02f, c(0xFF0E0E10)) }
            // the drop down to the download desk, where a finished download lands
            b.box(bx - 0.06f, 0.62f, bz - 0.05f, bx + 0.06f, 2.86f, bz + 0.05f, METAL)
            }
            // where the rail comes in on the far wall: a hatch of its own
            if (railBack) {
                b.box(ax - 0.58f, 2.28f, -RB, ax + 0.58f, 3.12f, -RB + 0.12f, c(0xFF24222A))
                b.panel(ax - 0.52f, 3.06f, -RB + 0.125f, 1.04f, 0f, 0f, 0f, -0.72f, 0f, c(0xFF15141A), D_DOOR, 208f, 144f, GLOW)
            }
        }
        // the library shelf, its back against the right wall and facing into the room: where finished films and shows go,
        // and where the projectionist fetches a reel. No back board (the wall is open on this side), so its films show
        // from the room's open side too; the Library sign is on a board along its top, on both faces.
        for (side in floatArrayOf(-1.05f, 1.0f)) b.box(SHELF_X, 0f, SHELF_Z + side, RW, 1.95f, SHELF_Z + side + 0.05f, c(0xFF5A4630), c(0xFF6E5A42))
        for (i in 0 until 4) { val y = 0.08f + i * 0.52f; b.box(SHELF_X, y, SHELF_Z - 1.0f, RW, y + 0.05f, SHELF_Z + 1.0f, c(0xFF6E5A42), c(0xFF8A7458)) }
        b.box(RW - 0.08f, 1.9f, SHELF_Z - 1.05f, RW - 0.02f, 2.3f, SHELF_Z + 1.05f, c(0xFF3A2C22))
        b.panel(RW - 0.085f, 2.27f, SHELF_Z - 0.6f, 0f, 0f, 1.2f, 0f, -0.34f, 0f, c(0xFF1A1820), D_SHELF, 240f, 68f, GLOW)
        b.panel(RW - 0.015f, 2.27f, SHELF_Z + 0.6f, 0f, 0f, -1.2f, 0f, -0.34f, 0f, c(0xFF1A1820), D_SHELF, 240f, 68f, GLOW)
        for (dk in desks) furniture(b, dk)
    }

    /** The download program's desk by the left wall, where the rail brings the downloads down (the layout's one first). */
    private fun downloadDesk() = desks.filter { it.kind == Desk.Kind.Desk && downloadsDesk(it.info.service) }
        .minByOrNull { abs(it.x - OfficeLayout.download.x) + abs(it.z - OfficeLayout.download.z) }
        ?.takeIf { abs(it.x - OfficeLayout.download.x) + abs(it.z - OfficeLayout.download.z) < 0.5f }

    private fun downloadsDesk(s: OfficeApp?) = s != null && (s.downloads || s == OfficeApp.Downarr || s == OfficeApp.JDownloader)

    private fun plant(b: Builder, x: Float, z: Float) {
        b.cyl(x, 0f, z, 0.22f, 0.42f, POT, 8, rTop = 0.26f)
        b.at(x, 0.42f, z, 0.4f) {
            b.box(-0.2f, 0f, -0.2f, 0.2f, 0.35f, 0.2f, LEAF2)
            b.box(-0.15f, 0.3f, -0.15f, 0.15f, 0.62f, 0.15f, LEAF)
            b.push(); b.mat.rotY(0.8f); b.box(-0.08f, 0.55f, -0.08f, 0.08f, 0.82f, 0.08f, LEAF); b.pop()
        }
    }

    private fun furniture(b: Builder, dk: Desk) = b.at(dk.x, 0f, dk.z, dk.yaw) {
        when (dk.kind) {
            Desk.Kind.Post -> {
                // a helper beside the app it helps: just a stool to sit on
                b.cyl(0f, 0f, 0f, 0.17f, 0.03f, METAL, 8); b.cyl(0f, 0.03f, 0f, 0.035f, 0.55f, METAL, 6)
                b.cyl(0f, 0.58f, 0f, 0.2f, 0.06f, c(0xFF34323C), 10, topColor = c(0xFF44414C))
            }
            else -> {
                val wide = if (dk.kind == Desk.Kind.Reception) 1.05f else 0.8f
                b.box(-wide, 0.72f, 0.5f, wide, 0.78f, 1.3f, DESK_SIDE, DESK_TOP)
                if (dk.kind == Desk.Kind.Reception) {
                    // the front desk's tall front
                    b.box(-wide - 0.05f, 0f, 1.25f, wide + 0.05f, 1.05f, 1.36f, c(0xFF2F2C38), c(0xFF4A4558))
                    if (OfficeLayout.window <= 0f) b.panel(-0.7f, 0.95f, 1.365f, 1.4f, 0f, 0f, 0f, -0.6f, 0f, c(0xFF2F2C38), D_SIGN, 280f, 120f, GLOW)
                    b.box(0.32f, 0.78f, 0.7f, 0.72f, 0.82f, 1.0f, c(0xFF3A3640))
                } else {
                    for ((lx, lz) in listOf(-wide + 0.05f to 0.55f, wide - 0.05f to 0.55f, -wide + 0.05f to 1.25f, wide - 0.05f to 1.25f))
                        b.box(lx - 0.03f, 0f, lz - 0.03f, lx + 0.03f, 0.72f, lz + 0.03f, METAL)
                    b.box(-wide + 0.05f, 0.3f, 1.22f, wide - 0.05f, 0.72f, 1.26f, c(0xFF6E5E4A))
                }
                // the screen, facing whoever sits here
                b.box(-0.12f, 0.78f, 1.0f, 0.12f, 0.8f, 1.16f, METAL)
                b.box(-0.025f, 0.8f, 1.1f, 0.025f, 0.95f, 1.14f, METAL)
                b.box(-0.44f, 0.9f, 1.12f, 0.44f, 1.4f, 1.17f, BEZEL)
                b.panel(0.4f, 1.37f, 1.115f, -0.8f, 0f, 0f, 0f, -0.44f, 0f, c(0xFF050507), D_SCREEN + dk.index, 260f, 143f, GLOW)
                val sv = dk.info.service
                run {
                    b.box(-0.26f, 0.78f, 0.62f, 0.26f, 0.8f, 0.8f, c(0xFF3A3A44), c(0xFF4A4A56))
                    b.box(0.35f, 0.78f, 0.64f, 0.45f, 0.8f, 0.78f, c(0xFF3A3A44))
                }
                if (dk.kind != Desk.Kind.Booth && sv != OfficeApp.Radarr && !downloadsDesk(sv)) b.cyl(0.62f, 0.78f, 0.72f, 0.05f, 0.1f, MUG)
                // the chair
                b.box(-0.25f, 0.42f, -0.24f, 0.25f, 0.5f, 0.24f, CHAIR, CHAIR_SEAT)
                b.box(-0.24f, 0.5f, -0.32f, 0.24f, 1.1f, -0.25f, CHAIR)
                b.box(-0.025f, 0.08f, -0.025f, 0.025f, 0.42f, 0.025f, METAL)
                b.box(-0.27f, 0.03f, -0.04f, 0.27f, 0.08f, 0.04f, METAL); b.box(-0.04f, 0.03f, -0.27f, 0.04f, 0.08f, 0.27f, METAL)
            }
        }
    }

    // ---- what moves, built every frame -------------------------------------------------------------

    private val q = PoseP()
    private var plainNow = false

    private fun buildDynamic() {
        dyn.clear(); db.reset()
        val b = db
        // the walls on the far sides, open on the near ones so nothing hides
        wall(b, -RW, -RB, RW, -RB, 0f, 0f, 1f)
        wall(b, -RW, RF, -RW, -RB, 1f, 0f, 0f)
        wall(b, RW, -RB, RW, RF, -1f, 0f, 0f)
        wall(b, RW, RF, -RW, RF, 0f, 0f, -1f)
        val d = data
        // the requests waiting, as paper on the front desk
        desks.firstOrNull { it.kind == Desk.Kind.Reception }?.let { dk ->
            val n = min(d?.pending ?: 0, 10)
            b.at(dk.x, 0f, dk.z, dk.yaw) {
                for (i in 0 until n) {
                    val y = 0.82f + i * 0.022f
                    val wob = if (i == n - 1) sin(t * 3f) * 0.01f else 0f
                    b.box(0.37f + wob, y, 0.74f, 0.67f + wob, y + 0.016f, 0.96f, PAPER)
                }
            }
        }
        // boxes waiting for a yes, stacked between the front desk and the requests window, each with a yellow note
        desks.firstOrNull { it.kind == Desk.Kind.Reception }?.let { dk ->
            val n = min((d?.pending ?: 0) - incoming, 6)
            for (i in 0 until n) {
                val row = if (i < 3) 0 else if (i < 5) 1 else 2
                val col = if (row == 0) i else if (row == 1) i - 3 else 0
                val (bx, bz) = at(dk, -0.44f + col * 0.44f + row * 0.22f, OfficeLayout.pile)
                val by = row * 0.4f
                b.at(bx, by, bz, dk.yaw + ((i * 37) % 7 - 3) * 0.04f) {
                    b.box(-0.2f, 0f, -0.2f, 0.2f, 0.4f, 0.2f, CARDBOARD, c(0xFFD4AA72))
                    b.box(-0.205f, 0.32f, -0.03f, 0.205f, 0.4f, 0.03f, TAPE)
                    b.box(-0.09f, 0.1f, 0.2f, 0.09f, 0.26f, 0.21f, c(0xFFFFD84A))
                }
            }
        }
        for (dk in desks) deskProps(b, dk)
        if (OfficeLayout.pipe && hasRail) pipeline(b, d)
        helperExtras(b)
        // a red light on the desk of each app that isn't answering
        for (dk in desks) if (byKey[dk.key]?.mood == Mood.Down) b.at(dk.x, 0f, dk.z, dk.yaw) {
            b.flags = OUTLINE or GLOW
            if (dk.kind == Desk.Kind.Post) b.cyl(0.4f, 0f, 0.1f, 0.07f, 0.14f, if ((t * 2f).toInt() % 2 == 0) RED else c(0xFF8A2A30))
            else b.cyl(-0.62f, 0.78f, 0.95f, 0.07f, 0.14f, if ((t * 2f).toInt() % 2 == 0) RED else c(0xFF8A2A30))
            b.flags = OUTLINE
        }
        // one box per download on the rail, as far along from the internet's hatch to the download desk as the download
        // is: open while it fills, shut at 100%, then down into the basket for the download program to pick up
        if (hasRail && !OfficeLayout.pipe) d?.downloads?.take(8)?.forEachIndexed { i, f ->
            val k = f.fraction.coerceIn(0f, 1f)
            val x = railA.first + (railB.first - railA.first) * k; val z = railA.second + (railB.second - railA.second) * k
            val done = k >= 0.999f
            b.at(x, 2.86f, z, (if (railBack) HALF_PI else 0f) + sin(t * 1.5f + i) * 0.05f) {
                b.box(-0.01f, -0.06f, -0.01f, 0.01f, 0f, 0.01f, METAL)
                b.box(-0.16f, -0.38f, -0.16f, 0.16f, -0.08f, 0.16f, CARDBOARD, c(0xFFD4AA72))
                if (done) b.box(-0.165f, -0.1f, -0.03f, 0.165f, -0.06f, 0.03f, TAPE)
                else {
                    // its flaps open, and how full it is showing at its side
                    b.push(); b.mat.translate(0f, -0.08f, 0.16f).rotX(-0.9f); b.box(-0.16f, 0f, 0f, 0.16f, 0.008f, 0.14f, CARDBOARD); b.pop()
                    b.push(); b.mat.translate(0f, -0.08f, -0.16f).rotX(0.9f); b.box(-0.16f, 0f, -0.14f, 0.16f, 0.008f, 0f, CARDBOARD); b.pop()
                    val f0 = b.flags; b.flags = GLOW
                    b.box(0.162f, -0.36f, -0.12f, 0.168f, -0.36f + 0.26f * k, -0.08f, c(0xFF4ADE80))
                    b.flags = f0
                }
            }
        }
        // finished ones waiting in the basket (there only while one is in it)
        val (kx, kz) = basket
        if (hasRail && !OfficeLayout.pipe && inBasket > 0) b.box(kx - 0.27f, 0f, kz - 0.27f, kx + 0.27f, 0.5f, kz + 0.27f, c(0xFF5A4630), c(0xFF2A2016))
        if (hasRail && !OfficeLayout.pipe) for (i in 0 until min(inBasket, 2)) b.at(kx, 0.5f + i * 0.3f, kz, 0.2f * i) {
            b.box(-0.15f, 0f, -0.15f, 0.15f, 0.3f, 0.15f, CARDBOARD, c(0xFFD4AA72)); b.box(-0.155f, 0.24f, -0.03f, 0.155f, 0.3f, 0.03f, TAPE)
        }
        // the library shelf's films and shows, a spine each (and the new ones just put there)
        run {
            val n = min((d?.library ?: 0).coerceAtLeast(10) + shelfExtra, 150)
            val per = 30
            for (i in 0 until n) {
                val row = i / per; val col = i % per
                if (row > 2) break
                val z = SHELF_Z - 0.96f + col * 0.064f
                val y = 0.13f + row * 0.52f
                val hgt = 0.34f + ((i * 37) % 5) * 0.012f
                val col2 = SPINES[(i * 7 + row) % SPINES.size]
                b.box(SHELF_X + 0.08f, y, z, SHELF_X + 0.42f, y + hgt, z + 0.052f, shadeInt(col2, 0.7f), col2)
            }
        }
        // the ping-pong ball, when two are playing
        if (pingA.taken != null && pingB.taken != null && pingA.taken?.walking == false && pingB.taken?.walking == false) {
            val ph = (t * 0.9f) % 2f
            val u = if (ph < 1f) ph else 2f - ph
            val hop = sin(((u * 2f) % 1f) * PI_F)
            val bx = PX - 1.45f + u * 2.9f
            b.flags = GLOW; b.box(bx - 0.04f, 0.8f + hop * 0.32f, PZ - 0.04f, bx + 0.04f, 0.88f + hop * 0.32f, PZ + 0.04f, c(0xFFFFF4E0)); b.flags = OUTLINE
        }
        for (p in people) if (plainNow) person(b, p) else roundPerson(b, p)
    }

    /**
     * Someone drawn round: tubes for arms and legs, an oval body, a ball for a head with eyes and a mouth, hair and
     * their own thing (glasses, headphones, a cap…) shaped to fit. A slow device gets the blocky [person] instead.
     */
    private fun roundPerson(b: Builder, p: Person) {
        pose(p, q)
        val L = p.look
        b.flags = SMOOTH
        b.at(p.x, q.lift, p.z, p.yaw) {
            // legs: round at the hip, the knee and the shoe, so nothing ends in a flat cut
            for (side in 0..1) {
                val sx = if (side == 0) 0.11f else -0.11f
                b.push(); b.mat.translate(sx, 0.76f, 0f)
                b.ball(0f, 0f, 0f, 0.1f, 0.1f, 0.1f, L.pants, 3, 8)
                b.mat.rotX(if (side == 0) q.thighL else q.thighR)
                b.limb(0f, 0.37f, 0.098f, L.pants, 8, 0.09f)
                b.mat.translate(0f, -0.37f, 0f)
                b.ball(0f, 0f, 0f, 0.09f, 0.09f, 0.09f, L.pants, 3, 8)
                b.mat.rotX(if (side == 0) q.kneeL else q.kneeR)
                b.limb(0f, 0.33f, 0.086f, L.pants, 8, 0.076f)
                b.ball(0f, -0.355f, 0.045f, 0.095f, 0.065f, 0.15f, L.shoe, 3, 8)
                b.pop()
            }
            lapProps(b)
            b.push(); b.mat.translate(0f, 0.76f, 0f).rotX(q.lean)
            // a soft bean of a body
            b.ball(0f, 0.27f, 0f, 0.235f, 0.32f, 0.175f, L.shirt, 6, 12)
            if (L.extra == StaffExtra.Vest) {
                b.ball(0f, 0.27f, 0f, 0.242f, 0.325f, 0.182f, L.accent, 6, 12)
                b.cyl(0f, 0.2f, 0f, 0.243f, 0.06f, c(0xFFE8E2C0), 12, rz = 0.183f)
            }
            if (L.extra == StaffExtra.Bowtie) { b.ball(-0.045f, 0.55f, 0.13f, 0.045f, 0.03f, 0.022f, L.accent, 2, 6); b.ball(0.045f, 0.55f, 0.13f, 0.045f, 0.03f, 0.022f, L.accent, 2, 6) }
            if (L.extra == StaffExtra.Fedora) {
                b.cyl(0f, 0.12f, 0f, 0.24f, 0.05f, L.accent, 12, rz = 0.18f)
                b.ball(0f, 0.53f, 0f, 0.19f, 0.07f, 0.15f, shadeInt(L.shirt, 0.82f), 3, 10)
            }
            if (L.extra == StaffExtra.Tie) {
                b.box(-0.06f, 0.5f, 0.14f, 0.06f, 0.56f, 0.168f, c(0xFFE8E4DA))
                b.box(-0.022f, 0.24f, 0.16f, 0.022f, 0.52f, 0.182f, L.accent)
            }
            for (side in 0..1) {
                val left = side == 0
                b.push(); b.mat.translate(if (left) 0.215f else -0.215f, 0.45f, 0f)
                b.ball(0f, 0f, 0f, 0.078f, 0.078f, 0.078f, L.shirt, 3, 8)
                b.mat.rotZ(if (left) q.outL else -q.outR).rotX(if (left) q.shL else q.shR)
                b.limb(0f, 0.28f, 0.066f, L.shirt, 8, 0.06f)
                b.mat.translate(0f, -0.28f, 0f)
                b.ball(0f, 0f, 0f, 0.06f, 0.06f, 0.06f, L.shirt, 3, 6)
                b.mat.rotX(if (left) q.elL else q.elR)
                b.limb(0f, 0.24f, 0.057f, L.shirt, 8, 0.052f)
                b.ball(0f, -0.275f, 0f, 0.068f, 0.072f, 0.068f, L.skin, 3, 8)
                if (!left && q.mug) b.cyl(0f, -0.34f, 0.09f, 0.055f, 0.12f, MUG, 8)
                if (!left && q.paddle) { b.box(-0.012f, -0.5f, -0.02f, 0.012f, -0.3f, 0.02f, c(0xFF6A4A2A)); b.cyl(0f, -0.62f, 0f, 0.1f, 0.025f, c(0xFFC23A2E), 10) }
                handProps(b, left)
                b.pop()
            }
            heldItem(b)
            b.push(); b.mat.translate(0f, 0.52f, 0f)
            b.cyl(0f, 0f, 0f, 0.07f, 0.09f, L.skin, 8)
            b.mat.translate(0f, 0.06f, 0f).rotY(q.headYaw).rotX(q.headPitch)
            roundHead(b, L, q.blink)
            b.pop()
            b.pop()
        }
        b.flags = OUTLINE
    }

    /** What's carried in front of the body (in the body's own frame, at the hands). */
    private fun heldItem(b: Builder) {
        val f = b.flags
        b.flags = OUTLINE
        when (q.held) {
            Item.Box -> { b.box(-0.18f, 0.12f, 0.24f, 0.18f, 0.44f, 0.56f, CARDBOARD, c(0xFFD4AA72)); b.box(-0.185f, 0.38f, 0.37f, 0.185f, 0.445f, 0.43f, TAPE) }
            Item.Dvd -> { b.box(-0.24f, 0.1f, 0.3f, -0.05f, 0.37f, 0.335f, c(0xFF1C2A55)); b.box(-0.225f, 0.12f, 0.336f, -0.065f, 0.35f, 0.34f, c(0xFF5E9BE0))
                b.flags = GLOW; b.box(-0.2f, 0.3f, 0.341f, -0.09f, 0.33f, 0.343f, c(0xFFE8C27E)) }
            Item.Paper -> { b.box(0.06f, 0.16f, 0.3f, 0.26f, 0.44f, 0.31f, PAPER)
                for (i in 0 until 4) b.box(0.08f, 0.2f + i * 0.055f, 0.311f, 0.24f - (i % 2) * 0.05f, 0.215f + i * 0.055f, 0.313f, c(0xFF4CB27A)) }
            Item.Reel -> { b.push(); b.mat.translate(0f, 0.3f, 0.42f).rotX(HALF_PI)
                b.cyl(0f, -0.03f, 0f, 0.17f, 0.06f, c(0xFF2A2A30), 12); b.cyl(0f, -0.032f, 0f, 0.13f, 0.064f, c(0xFF5A4A3A), 12); b.cyl(0f, -0.035f, 0f, 0.035f, 0.07f, METAL, 8); b.pop() }
            null -> {}
        }
        if (q.news > 0) {
            b.flags = OUTLINE
            val y0 = if (q.news == 1) 0.4f - q.peek else 0.2f; val y1 = y0 + 0.44f; val z = if (q.news == 1) 0.34f else 0.3f
            b.box(-0.27f, y0, z, 0.27f, y1, z + 0.01f, c(0xFFE9E4D6))
            b.box(-0.23f, y1 - 0.08f, z + 0.011f, 0.2f, y1 - 0.045f, z + 0.013f, c(0xFF2A2A30))
            for (i in 0 until 5) b.box(-0.23f, y0 + 0.05f + i * 0.055f, z + 0.011f, -0.03f, y0 + 0.067f + i * 0.055f, z + 0.013f, c(0xFF8A8678))
            if (q.news == 2) for (gx in 0 until 4) for (gy in 0 until 4) {
                val x0 = 0.02f + gx * 0.05f; val yy = y0 + 0.06f + gy * 0.05f
                b.box(x0, yy, z + 0.011f, x0 + 0.042f, yy + 0.042f, z + 0.013f, if ((gx + gy * 3) % 5 == 0) c(0xFF2A2A30) else c(0xFFFFFFFF))
            } else b.box(0.02f, y0 + 0.06f, z + 0.011f, 0.23f, y0 + 0.28f, z + 0.013f, c(0xFF7D8DA8))
        }
        b.flags = f
    }

    /** What a hand holds: a phone (right), a request on paper (left). */
    private fun handProps(b: Builder, left: Boolean) {
        val f = b.flags
        if (!left && q.phone) {
            b.flags = OUTLINE; b.box(-0.042f, -0.42f, -0.009f, 0.042f, -0.25f, 0.009f, c(0xFF15151A))
            b.flags = GLOW; b.box(-0.035f, -0.41f, 0.009f, 0.035f, -0.26f, 0.013f, c(0xFF8EC5FF))
        }
        if (!left && q.remote) { b.flags = OUTLINE; b.box(-0.025f, -0.4f, -0.015f, 0.025f, -0.26f, 0.015f, c(0xFF1C1C20))
            b.flags = GLOW; b.box(-0.008f, -0.41f, -0.006f, 0.008f, -0.4f, 0.006f, c(0xFFFF4A4A)) }
        if (left && q.binoculars) { b.flags = OUTLINE; b.box(-0.17f, -0.36f, -0.05f, 0.03f, -0.24f, 0.05f, c(0xFF1E1E24))
            b.box(-0.165f, -0.37f, -0.04f, -0.08f, -0.36f, 0.04f, c(0xFF7FB8FF)); b.box(-0.06f, -0.37f, -0.04f, 0.025f, -0.36f, 0.04f, c(0xFF7FB8FF)) }
        if (!left && q.scanner) { b.flags = OUTLINE; b.box(-0.03f, -0.42f, -0.045f, 0.03f, -0.26f, 0.045f, c(0xFFF2C230))
            val beep = (data?.moving ?: 0) > 0 && (t * 1.3f) % 1f < 0.25f
            b.flags = GLOW; b.box(-0.022f, -0.44f, -0.03f, 0.022f, -0.42f, 0.03f, if (beep) c(0xFF4ADE80) else c(0xFFE04A4A)) }
        if (left && q.clipboard) { b.flags = OUTLINE; b.box(-0.11f, -0.32f, -0.02f, 0.11f, -0.3f, 0.27f, c(0xFF8A6A42))
            b.box(-0.09f, -0.33f, 0.0f, 0.09f, -0.32f, 0.24f, PAPER); b.box(-0.03f, -0.31f, 0.23f, 0.03f, -0.29f, 0.28f, METAL) }
        if (!left && q.magnifier) {
            b.flags = OUTLINE; b.box(-0.016f, -0.52f, -0.016f, 0.016f, -0.38f, 0.016f, c(0xFF3A2A1E))
            b.push(); b.mat.translate(0f, -0.6f, 0f).rotX(HALF_PI)
            b.cyl(0f, -0.012f, 0f, 0.085f, 0.024f, METAL, 12); b.flags = GLOW; b.cyl(0f, -0.014f, 0f, 0.07f, 0.028f, c(0xFFBFE6FF), 12)
            b.pop()
        }
        if (!left && q.stamp) {
            b.flags = OUTLINE; b.cyl(0f, -0.5f, 0f, 0.03f, 0.1f, c(0xFF6A4A2A), 8)
            b.box(-0.06f, -0.56f, -0.045f, 0.06f, -0.5f, 0.045f, c(0xFF2A2A30)); b.flags = GLOW; b.box(-0.055f, -0.575f, -0.04f, 0.055f, -0.56f, 0.04f, c(0xFF4ADE80))
        }
        if (!left && q.pen) { b.flags = OUTLINE; b.box(-0.007f, -0.43f, -0.007f, 0.007f, -0.27f, 0.007f, c(0xFF2A5BD8)) }
        if (left && q.paper) {
            b.flags = OUTLINE; b.box(-0.1f, -0.32f, -0.03f, 0.1f, -0.305f, 0.25f, PAPER)
            b.box(-0.07f, -0.33f, 0.16f, 0.06f, -0.322f, 0.18f, c(0xFF7B6CF6)); b.box(-0.07f, -0.33f, 0.09f, 0.02f, -0.322f, 0.105f, c(0xFFB8B4C8))
        }
        b.flags = f
    }

    /** A bucket of popcorn on the lap. */
    private fun lapProps(b: Builder) {
        if (!q.popcorn) return
        val f = b.flags
        b.flags = OUTLINE
        b.cyl(0f, 0.8f, 0.26f, 0.075f, 0.16f, c(0xFFD8343A), 8, rTop = 0.095f)
        b.flags = f
        b.ball(0f, 0.96f, 0.26f, 0.095f, 0.05f, 0.095f, c(0xFFFFF0C8), 2, 8, top = 0.5f)
    }

    /** A headband over the top of the head, from ear to ear. */
    private fun band(b: Builder) {
        for (k in 0..6) {
            val a = PI_F * k / 6f
            b.push(); b.mat.translate(HX * 1.07f * cos(a), HC + HY * 1.07f * sin(a), 0f).rotZ(a)
            b.box(-0.016f, -0.042f, -0.022f, 0.016f, 0.042f, 0.022f, c(0xFF1E1E24))
            b.pop()
        }
    }

    /** A big round head (a cartoon's proportions): eyes with a glint, rosy cheeks, a smile, hair and their own thing. */
    private fun roundHead(b: Builder, L: StaffLook, blink: Boolean) {
        b.ball(0f, HC, 0f, HX, HY, HZ, L.skin, 6, 12)
        val ex = 0.085f; val ey = HC - 0.01f; val ez = 0.206f
        when (L.extra) {
            StaffExtra.Glasses -> { b.disc(-ex, ey, ez + 0.003f, 0.066f, 0.054f, c(0xFF2B2E3A), 10, 0.03f); b.disc(ex, ey, ez + 0.003f, 0.066f, 0.054f, c(0xFF2B2E3A), 10, 0.03f)
                b.disc(-ex, ey, ez + 0.005f, 0.052f, 0.042f, c(0xFFC9D6E8), 10, 0.035f); b.disc(ex, ey, ez + 0.005f, 0.052f, 0.042f, c(0xFFC9D6E8), 10, 0.035f) }
            StaffExtra.Shades, StaffExtra.Fedora -> { b.disc(-ex, ey, ez + 0.003f, 0.07f, 0.05f, c(0xFF09090B), 10, 0.03f); b.disc(ex, ey, ez + 0.003f, 0.07f, 0.05f, c(0xFF09090B), 10, 0.03f)
                b.box(-0.02f, ey, ez - 0.01f, 0.02f, ey + 0.016f, ez + 0.006f, c(0xFF09090B)) }
            else -> {}
        }
        if (L.extra != StaffExtra.Shades && L.extra != StaffExtra.Fedora) {
            val eh = if (blink) 0.007f else 0.043f
            b.disc(-ex, ey, ez + 0.008f, 0.03f, eh, EYE, 10, 0.045f); b.disc(ex, ey, ez + 0.008f, 0.03f, eh, EYE, 10, 0.045f)
            if (!blink) { b.disc(-ex + 0.01f, ey + 0.016f, ez + 0.01f, 0.01f, 0.01f, c(0xFFFFFFFF), 6, 0.05f); b.disc(ex + 0.01f, ey + 0.016f, ez + 0.01f, 0.01f, 0.01f, c(0xFFFFFFFF), 6, 0.05f) }
        }
        b.disc(-0.13f, HC - 0.07f, 0.172f, 0.035f, 0.022f, c(0x55FF8A8A), 8, 0.03f); b.disc(0.13f, HC - 0.07f, 0.172f, 0.035f, 0.022f, c(0x55FF8A8A), 8, 0.03f)
        b.disc(0f, HC - 0.1f, 0.2f, 0.045f, 0.014f, shadeInt(L.skin, 0.6f), 8, 0.03f)
        val h = L.hair
        val hat = L.extra == StaffExtra.Cap || L.extra == StaffExtra.Beanie || L.extra == StaffExtra.Fedora
        // hair (and hats) as shells just outside the head, facet over facet, so they never cut through it
        if (L.hairStyle != 4 && !hat) b.ball(0f, HC, 0f, HX + 0.013f, HY + 0.013f, HZ + 0.013f, h, 3, 12, top = 0.5f)
        when (L.hairStyle) {
            1 -> b.ball(0f, HC - 0.12f, -0.16f, 0.19f, 0.27f, 0.09f, h, 4, 10)
            2 -> b.ball(0f, HC + 0.25f, -0.1f, 0.09f, 0.085f, 0.09f, h, 3, 8)
            3 -> if (!hat) for ((sx, sz) in listOf(-0.09f to -0.06f, 0.07f to -0.02f, -0.01f to 0.07f, 0.1f to -0.11f)) b.cyl(sx, HC + 0.18f, sz, 0.06f, 0.13f, h, 6, rTop = 0.005f)
            else -> {}
        }
        when (L.extra) {
            StaffExtra.Headphones -> {
                band(b)
                b.ball(-HX - 0.01f, HC, 0f, 0.05f, 0.09f, 0.085f, L.accent, 3, 8); b.ball(HX + 0.01f, HC, 0f, 0.05f, 0.09f, 0.085f, L.accent, 3, 8)
            }
            StaffExtra.Headset -> {
                band(b)
                b.ball(HX + 0.01f, HC, 0f, 0.045f, 0.075f, 0.07f, L.accent, 3, 8); b.box(HX - 0.02f, HC - 0.12f, 0.03f, HX, HC - 0.1f, 0.22f, L.accent)
            }
            StaffExtra.Cap -> { b.ball(0f, HC, 0f, HX + 0.016f, HY + 0.016f, HZ + 0.016f, L.accent, 3, 12, top = 0.5f); b.box(-0.16f, HC, 0.15f, 0.16f, HC + 0.026f, 0.39f, L.accent) }
            StaffExtra.Fedora -> {
                b.ball(0f, HC, 0f, HX + 0.013f, HY + 0.013f, HZ + 0.013f, L.hair, 3, 12, top = 0.5f)
                b.cyl(0f, HC + 0.13f, 0f, 0.36f, 0.025f, L.accent, 14, rz = 0.33f)
                b.cyl(0f, HC + 0.15f, 0f, 0.235f, 0.2f, L.accent, 12, rTop = 0.2f, rz = 0.215f)
                b.cyl(0f, HC + 0.155f, 0f, 0.24f, 0.05f, c(0xFF1C1D21), 12, rz = 0.22f)
            }
            StaffExtra.Beanie -> {
                b.ball(0f, HC, 0f, HX + 0.017f, HY + 0.06f, HZ + 0.017f, L.accent, 3, 12, top = 0.5f)
                b.ball(0f, HC + 0.3f, 0f, 0.05f, 0.05f, 0.05f, shadeInt(L.accent, 0.8f), 3, 6)
            }
            else -> {}
        }
    }

    /**
     * Each app's own things on its desk, moving while it works: Radarr's film reels and clapperboard, Sonarr's little
     * TV flicking through channels, Prowlarr's radar dish, Bazarr's typewriter with subtitles coming out, the download
     * programs' parcels being unpacked, and Jellyfin's projector throwing light at the big screen.
     */
    private fun deskProps(b: Builder, dk: Desk) {
        val info = byKey[dk.key] ?: return
        val s = info.service
        val working = info.mood == Mood.Working && people.any { it.desk === dk && it.spot === dk.spot && !it.walking }
        val tt = t + dk.index * 1.7f
        b.at(dk.x, 0f, dk.z, dk.yaw) {
            when {
                s == OfficeApp.Radarr -> {
                    for (i in 0 until 3) { b.cyl(-0.6f, 0.78f + i * 0.038f, 1.1f, 0.14f, 0.034f, c(0xFF2A2A30), 12, topColor = c(0xFF3C3C46)) }
                    b.cyl(-0.6f, 0.894f, 1.1f, 0.04f, 0.012f, c(0xFFB8BCC6), 8)
                    b.push(); b.mat.translate(-0.5f, 0.78f, 0.7f).rotY(0.5f)
                    b.box(-0.12f, 0f, -0.012f, 0.12f, 0.16f, 0.012f, c(0xFF1C1C1F))
                    b.box(-0.1f, 0.05f, 0.012f, 0.1f, 0.058f, 0.016f, c(0xFFEDEDED))
                    // the clapper: raised while it reaches, snapped down
                    val ph = tt % 3.4f
                    val open = if (!working) 0f else if (ph < 0.8f) 0.6f * (ph / 0.8f) else if (ph < 0.9f) 0.6f * (1f - (ph - 0.8f) / 0.1f) else 0f
                    b.mat.translate(-0.12f, 0.165f, 0f).rotZ(open)
                    b.box(0f, 0f, -0.012f, 0.24f, 0.04f, 0.012f, c(0xFFEDEDED))
                    b.box(0.04f, 0f, -0.014f, 0.08f, 0.04f, 0.014f, c(0xFF1C1C1F)); b.box(0.14f, 0f, -0.014f, 0.18f, 0.04f, 0.014f, c(0xFF1C1C1F))
                    b.pop()
                }
                s == OfficeApp.Sonarr -> {
                    b.push(); b.mat.translate(-0.55f, 0.78f, 1.0f).rotY(-0.5f)
                    b.box(-0.17f, 0f, -0.11f, 0.17f, 0.25f, 0.11f, c(0xFF3A2E22), c(0xFF4A3B2C))
                    val ch = (tt / 1.4f).toInt()
                    val tv = if (!working) c(0xFF0E1218) else TV_CHANNELS[ch % TV_CHANNELS.size]
                    val f = b.flags; b.flags = GLOW
                    b.box(-0.13f, 0.045f, -0.116f, 0.13f, 0.215f, -0.11f, tv)
                    if (working && (tt * 7f).toInt() % 5 == 0) b.box(-0.13f, 0.12f, -0.118f, 0.13f, 0.13f, -0.116f, c(0xFFFFFFFF))
                    b.flags = f
                    b.push(); b.mat.translate(-0.04f, 0.25f, 0f).rotZ(0.45f); b.box(-0.006f, 0f, -0.006f, 0.006f, 0.16f, 0.006f, METAL); b.pop()
                    b.push(); b.mat.translate(0.04f, 0.25f, 0f).rotZ(-0.45f); b.box(-0.006f, 0f, -0.006f, 0.006f, 0.16f, 0.006f, METAL); b.pop()
                    b.pop()
                }
                s == OfficeApp.Prowlarr -> {
                    b.cyl(-0.6f, 0.78f, 1.0f, 0.08f, 0.03f, METAL, 8)
                    b.box(-0.615f, 0.81f, 0.985f, -0.585f, 1.0f, 1.015f, METAL)
                    b.push(); b.mat.translate(-0.6f, 1.0f, 1.0f).rotY(if (working) t * 1.6f else 0.6f).rotX(-0.8f)
                    b.cyl(0f, 0f, 0f, 0.025f, 0.08f, c(0xFFD8DCE2), 10, rTop = 0.17f)
                    b.box(-0.008f, 0.02f, -0.008f, 0.008f, 0.16f, 0.008f, METAL)
                    b.pop()
                }
                s == OfficeApp.Bazarr -> if (working) {
                    // a subtitle it just found, floating up off the screen
                    val k = (tt % 2.6f) / 2.6f
                    val a = ((1f - k) * 230).toInt().coerceIn(0, 255)
                    val f = b.flags; b.flags = GLOW
                    b.box(-0.1f, 1.46f + k * 0.6f, 1.12f, 0.1f, 1.52f + k * 0.6f, 1.13f, (a shl 24) or 0xF6F1E6)
                    b.box(-0.07f, 1.48f + k * 0.6f, 1.111f, 0.05f, 1.49f + k * 0.6f, 1.113f, (a shl 24) or 0x4CB27A)
                    b.flags = f
                }
                downloadsDesk(s) -> {
                    // (with the rail, each download is its own box riding in; without it, boxes on the desk being unpacked)
                    val n = if (working && !hasRail) info.busy.coerceIn(1, 3) else 0
                    for (i in 0 until n) {
                        val top = i == n - 1
                        b.push(); b.mat.translate(0.48f, 0.78f + i * 0.2f, 0.86f).rotY(i * 0.25f - 0.2f)
                        b.box(-0.12f, 0f, -0.12f, 0.12f, 0.2f, 0.12f, CARDBOARD, if (top) c(0xFF8A6A42) else c(0xFFD4AA72))
                        if (top) {
                            // its flaps, opening and closing as it's unpacked
                            val open = 0.5f + 0.9f * abs(sin(tt * 1.7f))
                            b.push(); b.mat.translate(0f, 0.2f, 0.12f).rotX(open); b.box(-0.12f, 0f, -0.12f, 0.12f, 0.008f, 0f, CARDBOARD); b.pop()
                            b.push(); b.mat.translate(0f, 0.2f, -0.12f).rotX(-open); b.box(-0.12f, 0f, 0f, 0.12f, 0.008f, 0.12f, CARDBOARD); b.pop()
                        } else b.box(-0.125f, 0.16f, -0.03f, 0.125f, 0.2f, 0.03f, TAPE)
                        b.pop()
                    }
                }
                s == null && dk.kind == Desk.Kind.Booth -> {
                    // the projector, turned to the big screen, its reels turning while a film plays
                    b.push(); b.mat.translate(-0.6f, 0.78f, 1.0f).rotY(1.07f)
                    b.box(-0.11f, 0f, -0.16f, 0.11f, 0.18f, 0.16f, c(0xFF2A2A30), c(0xFF383840))
                    b.push(); b.mat.translate(0f, 0.09f, 0.16f).rotX(HALF_PI); b.cyl(0f, 0f, 0f, 0.05f, 0.08f, c(0xFF141416), 8); b.pop()
                    val reeled = reelReady.isNotEmpty()
                    val spin = if (working && reeled) t * 4f else 0f
                    if (reeled) for (rz in floatArrayOf(-0.1f, 0.1f)) {
                        b.push(); b.mat.translate(0f, 0.3f, rz).rotX(spin)
                        b.push(); b.mat.rotZ(HALF_PI); b.cyl(0f, -0.012f, 0f, 0.11f, 0.024f, c(0xFF55555F), 12, topColor = c(0xFF6A6A75)); b.pop()
                        b.box(-0.016f, -0.1f, -0.012f, 0.016f, 0.1f, 0.012f, c(0xFF2A2A30)); b.box(-0.016f, -0.012f, -0.1f, 0.016f, 0.012f, 0.1f, c(0xFF2A2A30))
                        b.pop()
                    }
                    b.box(-0.01f, 0.18f, -0.1f, 0.01f, 0.3f, -0.09f, METAL); b.box(-0.01f, 0.18f, 0.09f, 0.01f, 0.3f, 0.1f, METAL)
                    b.pop()
                }
            }
        }
        // the projector's light across the room to the screen
        if (s == null && dk.kind == Desk.Kind.Booth && working && reelReady.isNotEmpty()) {
            val f = b.flags
            val a = (0x1A + (sin(t * 23f) * 4f).toInt()).coerceIn(0, 255)
            val col = (a shl 24) or 0xFFF0CC
            val lx = dk.x + 0.46f; val ly = 0.87f; val lz = dk.z - 1.077f
            val x0 = 3.6f; val x1 = 8.5f; val y0 = 1.55f; val y1 = 2.6f; val z = -RB + 0.12f
            b.flags = GLOW or NOCULL
            b.tri(lx, ly, lz, x0, y1, z, x1, y1, z, col); b.tri(lx, ly, lz, x0, y0, z, x1, y0, z, col)
            b.tri(lx, ly, lz, x0, y0, z, x0, y1, z, col); b.tri(lx, ly, lz, x1, y0, z, x1, y1, z, col)
            b.flags = f
        }
    }

    private fun wall(b: Builder, x0: Float, z0: Float, x1: Float, z1: Float, nx: Float, ny: Float, nz: Float) {
        if (!r.facing(nx, ny, nz)) return
        // the inside face (from x0,z0 to x1,z1 seen from inside), its skirting, and its top
        b.panel(x0, RH, z0, x1 - x0, 0f, z1 - z0, 0f, -RH, 0f, WALL, f = GROUND)
        b.panel(x0, 0.12f, z0, x1 - x0, 0f, z1 - z0, 0f, -0.12f, 0f, SKIRT, f = GROUND)
        val tx = -nx * 0.2f; val tz = -nz * 0.2f
        b.panel(x0 + tx, RH, z0 + tz, x1 - x0, 0f, z1 - z0, -tx, 0f, -tz, WALL_CAP, f = GROUND)
    }

    private fun person(b: Builder, p: Person) {
        pose(p, q)
        val L = p.look
        b.at(p.x, q.lift, p.z, p.yaw) {
            for (side in 0..1) {
                val sx = if (side == 0) 0.12f else -0.12f
                b.push(); b.mat.translate(sx, 0.76f, 0f).rotX(if (side == 0) q.thighL else q.thighR)
                b.box(-0.09f, -0.37f, -0.1f, 0.09f, 0f, 0.1f, L.pants)
                b.mat.translate(0f, -0.37f, 0f).rotX(if (side == 0) q.kneeL else q.kneeR)
                b.box(-0.085f, -0.33f, -0.09f, 0.085f, 0f, 0.09f, L.pants)
                b.box(-0.095f, -0.39f, -0.11f, 0.095f, -0.33f, 0.16f, L.shoe)
                b.pop()
            }
            lapProps(b)
            b.push(); b.mat.translate(0f, 0.76f, 0f).rotX(q.lean)
            b.box(-0.23f, 0f, -0.13f, 0.23f, 0.56f, 0.13f, L.shirt)
            if (L.extra == StaffExtra.Vest) { b.box(-0.235f, 0.04f, -0.135f, 0.235f, 0.5f, 0.135f, L.accent); b.box(-0.24f, 0.2f, -0.14f, 0.24f, 0.27f, 0.14f, c(0xFFE8E2C0)) }
            if (L.extra == StaffExtra.Bowtie) { b.box(-0.09f, 0.48f, 0.13f, -0.01f, 0.55f, 0.16f, L.accent); b.box(0.01f, 0.48f, 0.13f, 0.09f, 0.55f, 0.16f, L.accent) }
            if (L.extra == StaffExtra.Fedora) { b.box(-0.235f, 0.1f, -0.135f, 0.235f, 0.16f, 0.135f, L.accent); b.box(-0.2f, 0.5f, -0.14f, 0.2f, 0.58f, 0.14f, shadeInt(L.shirt, 0.82f)) }
            if (L.extra == StaffExtra.Tie) { b.box(-0.02f, 0.2f, 0.13f, 0.02f, 0.54f, 0.15f, L.accent) }
            for (side in 0..1) {
                val left = side == 0
                b.push(); b.mat.translate(if (left) 0.295f else -0.295f, 0.53f, 0f)
                    .rotZ(if (left) q.outL else -q.outR).rotX(if (left) q.shL else q.shR)
                b.box(-0.06f, -0.29f, -0.065f, 0.06f, 0.03f, 0.065f, L.shirt)
                b.mat.translate(0f, -0.28f, 0f).rotX(if (left) q.elL else q.elR)
                b.box(-0.055f, -0.25f, -0.06f, 0.055f, 0f, 0.06f, L.shirt)
                b.box(-0.05f, -0.33f, -0.055f, 0.05f, -0.25f, 0.055f, L.skin)
                if (!left && q.mug) b.cyl(0f, -0.37f, 0.09f, 0.06f, 0.13f, MUG)
                handProps(b, left)
                if (!left && q.paddle) { b.box(-0.012f, -0.5f, -0.02f, 0.012f, -0.3f, 0.02f, c(0xFF6A4A2A)); b.box(-0.014f, -0.7f, -0.1f, 0.014f, -0.48f, 0.1f, c(0xFFC23A2E)) }
                b.pop()
            }
            b.push(); b.mat.translate(0f, 0.56f, 0f)
            b.box(-0.07f, 0f, -0.07f, 0.07f, 0.06f, 0.07f, L.skin)
            b.mat.translate(0f, 0.05f, 0f).rotY(q.headYaw).rotX(q.headPitch)
            head(b, L, q.blink)
            b.pop()
            b.pop()
        }
    }

    private fun head(b: Builder, L: StaffLook, blink: Boolean) {
        b.box(-0.18f, 0f, -0.17f, 0.18f, 0.36f, 0.17f, L.skin)
        val ey = 0.16f; val eh = if (blink) 0.012f else 0.05f
        val front = if (L.extra == StaffExtra.Glasses) 0.19f else 0.17f
        when (L.extra) {
            StaffExtra.Glasses -> b.box(-0.16f, 0.14f, 0.17f, 0.16f, 0.23f, 0.188f, c(0xFF33384A))
            StaffExtra.Shades, StaffExtra.Fedora -> b.box(-0.17f, 0.14f, 0.17f, 0.17f, 0.23f, 0.19f, c(0xFF09090B))
            else -> {}
        }
        if (L.extra != StaffExtra.Shades && L.extra != StaffExtra.Fedora) {
            b.box(-0.12f, ey, front, -0.055f, ey + eh, front + 0.015f, EYE)
            b.box(0.055f, ey, front, 0.12f, ey + eh, front + 0.015f, EYE)
        }
        b.box(-0.05f, 0.075f, 0.17f, 0.05f, 0.092f, 0.18f, shadeInt(L.skin, 0.62f))
        val h = L.hair
        if (L.hairStyle != 4 && L.extra != StaffExtra.Beanie && L.extra != StaffExtra.Cap) b.box(-0.19f, 0.3f, -0.18f, 0.19f, 0.42f, 0.18f, h)
        if (L.hairStyle != 4) b.box(-0.19f, 0.12f, -0.18f, 0.19f, 0.31f, -0.11f, h)
        when (L.hairStyle) {
            1 -> { b.box(-0.2f, -0.12f, -0.19f, 0.2f, 0.32f, -0.09f, h); b.box(-0.2f, 0.12f, -0.12f, -0.17f, 0.34f, 0.1f, h); b.box(0.17f, 0.12f, -0.12f, 0.2f, 0.34f, 0.1f, h) }
            2 -> b.box(-0.08f, 0.4f, -0.17f, 0.08f, 0.53f, -0.03f, h)
            3 -> if (L.extra != StaffExtra.Cap) { b.box(-0.14f, 0.41f, -0.1f, -0.04f, 0.5f, 0f, h); b.box(0.02f, 0.41f, -0.04f, 0.12f, 0.52f, 0.06f, h); b.box(-0.05f, 0.41f, 0.05f, 0.05f, 0.48f, 0.15f, h) }
            else -> {}
        }
        when (L.extra) {
            StaffExtra.Headphones -> {
                b.box(-0.2f, 0.4f, -0.04f, 0.2f, 0.45f, 0.04f, c(0xFF1E1E24))
                b.box(-0.24f, 0.1f, -0.08f, -0.18f, 0.3f, 0.08f, L.accent); b.box(0.18f, 0.1f, -0.08f, 0.24f, 0.3f, 0.08f, L.accent)
            }
            StaffExtra.Headset -> {
                b.box(-0.2f, 0.4f, -0.03f, 0.2f, 0.44f, 0.03f, c(0xFF1E1E24))
                b.box(0.18f, 0.12f, -0.06f, 0.23f, 0.28f, 0.06f, L.accent); b.box(0.19f, 0.07f, 0.04f, 0.21f, 0.1f, 0.2f, L.accent)
            }
            StaffExtra.Cap -> { b.box(-0.2f, 0.32f, -0.19f, 0.2f, 0.45f, 0.19f, L.accent); b.box(-0.16f, 0.32f, 0.19f, 0.16f, 0.35f, 0.33f, L.accent) }
            StaffExtra.Fedora -> { b.box(-0.3f, 0.4f, -0.29f, 0.3f, 0.43f, 0.29f, L.accent); b.box(-0.19f, 0.43f, -0.18f, 0.19f, 0.6f, 0.18f, L.accent); b.box(-0.195f, 0.43f, -0.185f, 0.195f, 0.48f, 0.185f, c(0xFF1C1D21)) }
            StaffExtra.Beanie -> { b.box(-0.2f, 0.27f, -0.19f, 0.2f, 0.5f, 0.19f, L.accent); b.box(-0.21f, 0.27f, -0.2f, 0.21f, 0.32f, 0.2f, shadeInt(L.accent, 0.75f)) }
            else -> {}
        }
    }

    private fun pose(p: Person, q: PoseP) {
        q.reset()
        val tt = t + p.seed
        q.blink = tt % 4.3f < 0.13f
        if (p.walking) {
            val s = sin(p.phase)
            q.thighL = s * 0.55f; q.thighR = -s * 0.55f
            q.kneeL = max(0f, -s) * 0.7f + 0.05f; q.kneeR = max(0f, s) * 0.7f + 0.05f
            q.shL = -s * 0.45f; q.shR = s * 0.45f; q.elL = -0.3f; q.elR = -0.3f
            q.lift = abs(cos(p.phase)) * 0.035f
            if (p.leaving || !p.staff) q.headYaw = 0f
            carrying(p, q)
            return
        }
        if (p.errands.isNotEmpty()) {
            q.shL = -0.2f; q.shR = -0.2f; carrying(p, q)
            // the VPN stamping a finished download "private"
            if (p.desk?.info?.service == OfficeApp.Vpn && p.spot in stampSpots) {
                q.stamp = true; q.shR = -0.75f - 0.45f * abs(sin(tt * 5f)); q.elR = -0.55f; q.headPitch = 0.45f; q.lean = 0.12f
            }
            return
        }
        val s = p.spot ?: return
        val cheer = t < p.cheerUntil
        when (s.pose) {
            StaffPose.Sit -> {
                q.lift = -0.26f; q.thighL = -1.5708f; q.thighR = -1.5708f; q.kneeL = 1.5708f; q.kneeR = 1.5708f
                when (p.mood) {
                    Mood.Working -> {
                        q.shL = -0.8f; q.shR = -0.8f; q.elL = -0.72f + sin(tt * 19f) * 0.09f; q.elR = -0.72f + sin(tt * 17f + 1f) * 0.09f
                        q.headPitch = 0.12f + sin(tt * 1.3f) * 0.03f; q.lean = 0.08f; q.headYaw = sin(tt * 0.35f) * 0.12f
                        if (p.spot === p.desk?.spot) atWork(p, q, tt)
                    }
                    Mood.Warning -> {
                        q.shR = -2.65f; q.elR = -1.3f + sin(tt * 9f) * 0.25f; q.shL = -0.35f; q.elL = -0.9f
                        q.headYaw = sin(tt * 0.8f) * 0.25f; q.headPitch = -0.08f
                    }
                    Mood.Down -> {
                        q.lean = 0.72f; q.headPitch = 0.5f; q.shL = -1.35f; q.shR = -1.35f; q.elL = -0.95f; q.elR = -0.95f
                        q.lift = -0.26f + sin(tt * 1.3f) * 0.006f
                    }
                    else -> sipping(q, tt, lean = -0.1f)
                }
                if (cheer) { q.shL = -2.95f; q.shR = -2.95f; q.elL = -0.25f + sin(tt * 14f) * 0.15f; q.elR = -0.25f - sin(tt * 14f) * 0.15f; q.headPitch = -0.2f; q.lean = -0.05f }
                // Seerr with requests waiting: up on its feet behind the front desk, waving to get an answer, a request in its other hand
                else if (p.desk?.kind == Desk.Kind.Reception && p.mood == Mood.Working) {
                    q.lift = 0f; q.thighL = 0f; q.thighR = 0f; q.kneeL = 0.05f; q.kneeR = 0.05f; q.lean = -0.04f
                    val w = sin(tt * 7.5f)
                    q.shR = -2.75f; q.outR = 0.35f + w * 0.35f; q.elR = -0.35f + w * 0.25f
                    q.shL = -0.95f; q.elL = -0.85f; q.outL = -0.1f; q.paper = true
                    q.headPitch = -0.12f; q.headYaw = sin(tt * 0.9f) * 0.25f; q.lift = abs(sin(tt * 3.75f)) * 0.025f
                }
            }
            StaffPose.Stool, StaffPose.Phone -> {
                if (s.pose == StaffPose.Stool) { q.lift = -0.14f; q.thighL = -1.35f; q.thighR = -1.3f; q.kneeL = 1.7f; q.kneeR = 1.6f }
                else { q.lean = 0.04f; q.thighR = 0.08f; q.kneeR = 0.12f }
                // on their phone, thumb scrolling; now and then they look up and laugh
                q.phone = true; q.shR = -0.55f; q.elR = -1.3f + sin(tt * 6f) * 0.04f; q.shL = -0.5f; q.elL = -1.35f; q.outL = -0.3f; q.outR = -0.05f
                q.headPitch = 0.4f
                if (tt % 11f < 1.8f) { q.headPitch = -0.05f; q.headYaw = 0.5f * sin(p.seed); q.lift += abs(sin(tt * 9f)) * 0.02f; q.lean -= 0.06f }
            }
            StaffPose.Couch -> if (!p.staff) watching(p, q, tt, -0.34f, 1.45f) else {
                q.lift = -0.34f; q.thighL = -1.45f; q.thighR = -1.45f; q.kneeL = 1.45f; q.kneeR = 1.45f; q.lean = -0.14f
                q.shL = -0.3f; q.shR = -0.3f; q.elL = -0.9f; q.elR = -0.9f; q.headYaw = sin(tt * 0.3f) * 0.15f
                if (p.staff && sin(tt * 0.5f) > 0.6f) { q.shR = -0.5f; q.elR = -1.9f; q.mug = true }
            }
            StaffPose.Low -> if (!p.staff) watching(p, q, tt, -0.5f, 1.2f) else {
                q.lift = -0.5f; q.thighL = -1.25f; q.thighR = -1.2f; q.kneeL = 0.95f; q.kneeR = 0.9f; q.lean = -0.42f
                q.shL = -0.2f; q.shR = -0.2f; q.elL = -0.6f; q.elR = -0.6f; q.headPitch = -0.2f; q.headYaw = sin(tt * 0.25f) * 0.2f
            }
            StaffPose.Stand -> { q.lean = sin(tt * 1.4f) * 0.015f; q.headYaw = sin(tt * 0.5f) * 0.35f; q.shR = sin(tt * 1.1f) * 0.25f - 0.2f; q.elR = -0.6f }
            StaffPose.Sip -> sipping(q, tt, lean = 0f)
            StaffPose.Ping -> {
                q.thighL = -0.3f; q.thighR = -0.3f; q.kneeL = 0.5f; q.kneeR = 0.5f; q.lift = -0.05f; q.lean = 0.12f
                q.paddle = true; q.shR = -0.9f + sin(t * 2.83f + if (s === pingA) 0f else PI_F) * 0.5f; q.elR = -0.7f; q.outR = 0.25f
                q.shL = -0.4f; q.elL = -0.8f
            }
            StaffPose.Guard -> {
                q.lift = -0.14f; q.thighL = -1.35f; q.thighR = -1.3f; q.kneeL = 1.7f; q.kneeR = 1.6f
                if (p.mood == Mood.Down) { q.headPitch = 0.55f; q.lean = 0.18f; q.shL = -0.1f; q.shR = -0.1f }
                else when (p.desk?.info?.service) {
                    // the VPN checks every parcel coming in with a scanner, its light green as each one passes
                    OfficeApp.Vpn -> when {
                        // inspecting what comes in with a magnifying glass; hidden behind a newspaper otherwise, peeking now and then
                        OfficeLayout.vpnStyle == 1 && downloading -> { q.magnifier = true; q.shR = -1.35f; q.elR = -0.35f; q.outR = 0.25f
                            q.shL = -0.3f; q.elL = -0.6f; q.headYaw = 0.55f + sin(tt * 0.7f) * 0.15f; q.headPitch = 0.1f; q.lean = 0.08f }
                        OfficeLayout.vpnStyle == 1 -> { q.news = 1; q.peek = if (tt % 6f < 1.3f) 0.17f else 0f
                            q.shL = -1.3f; q.shR = -1.3f; q.elL = -0.55f; q.elR = -0.55f; q.outL = -0.25f; q.outR = -0.25f
                            q.headYaw = if (tt % 6f < 1.3f) sin(tt * 2f) * 0.5f else 0f }
                        // both hands up, holding the shield over the downloads; arms folded, watching, otherwise
                        OfficeLayout.vpnStyle == 2 && downloading -> { q.shL = -2.4f; q.shR = -2.4f; q.elL = -0.25f; q.elR = -0.25f; q.outL = 0.35f; q.outR = 0.35f
                            q.headPitch = -0.15f; q.lift += sin(tt * 2f) * 0.01f }
                        OfficeLayout.vpnStyle == 2 -> { q.shL = -1.0f; q.shR = -1.0f; q.elL = -1.9f; q.elR = -1.9f; q.outL = -0.45f; q.outR = -0.45f
                            q.headYaw = sin(tt * 0.5f) * 0.6f }
                        else -> { q.shR = -1.3f; q.elR = -0.25f; q.outR = -0.1f; q.scanner = true; q.shL = -0.3f; q.elL = -0.6f
                            q.headYaw = -0.6f + sin(tt * 0.9f) * 0.35f; q.headPitch = 0.05f }
                    }
                    // FlareSolverr: the bouncer at the velvet ropes, ticking names off on a clipboard
                    // FlareSolverr: ticks "I'm human" and slides the puzzle piece home on its screen ([flareScreen])
                    // FlareSolverr: on its phone, ticking "I'm human" and sliding the puzzle piece home for Prowlarr
                    // with Prowlarr looking: the robot check (or the puzzle) over its phone; a crossword otherwise
                    OfficeApp.FlareSolverr -> if (OfficeLayout.flareStyle > 0 && !prowlarrLooking) {
                        q.news = 2; q.shL = -0.85f; q.shR = -0.85f; q.elL = -0.9f; q.elR = -0.9f; q.outL = -0.3f; q.outR = -0.3f; q.headPitch = 0.45f
                    } else { val c = tt % FLARE_CYCLE
                        q.phone = true; q.shR = -0.55f; q.elR = -1.3f; q.shL = -0.5f; q.elL = -1.35f; q.outL = -0.3f; q.outR = -0.05f; q.headPitch = 0.4f
                        if (c in 1.5f..1.8f || c in 4.3f..5.0f) q.elR = -1.18f }
                    else -> { q.shL = -1.15f; q.shR = -1.15f; q.elL = -1.55f; q.elR = -1.55f; q.outL = -0.4f; q.outR = -0.4f; q.headYaw = sin(tt * 0.45f) * 0.6f }
                }
            }
            StaffPose.Board -> { q.shR = -2.1f + sin(tt * 3f) * 0.12f; q.elR = -0.25f; q.headPitch = -0.15f; q.headYaw = sin(tt * 0.6f) * 0.08f }
        }
    }

    /** Arms out in front for a box, a DVD or a reel; a page held up in one hand. */
    private fun carrying(p: Person, q: PoseP) {
        q.held = p.carry
        when (p.carry) {
            Item.Box, Item.Reel -> { q.shL = -1.2f; q.shR = -1.2f; q.elL = -0.55f; q.elR = -0.55f; q.outL = -0.22f; q.outR = -0.22f }
            Item.Dvd -> { q.shR = -1.05f; q.elR = -0.75f; q.outR = -0.15f }
            Item.Paper -> { q.shL = -1.0f; q.elL = -0.8f; q.outL = -0.1f }
            null -> {}
        }
    }

    /** How each app goes about its work at its desk (typing is the default it starts from). */
    private fun atWork(p: Person, q: PoseP, tt: Float) {
        val dk = p.desk ?: return
        val s = dk.info.service
        val ph = (t + dk.index * 1.7f) % 3.4f
        when {
            // Radarr: reaches over and snaps the clapperboard for each film
            s == OfficeApp.Radarr -> if (ph < 1.0f) { q.shR = -1.05f; q.elR = -0.45f - if (ph > 0.8f) 0.25f else 0f; q.outR = 0.3f; q.headYaw = -0.4f; q.headPitch = 0.2f }
            // Sonarr: flicks through the episodes on its little TV with the remote
            s == OfficeApp.Sonarr -> { q.shR = -1.25f; q.elR = -0.25f + if ((tt / 1.4f) % 1f < 0.12f) -0.12f else 0f; q.outR = 0.18f; q.remote = true
                q.headYaw = -0.5f; q.headPitch = 0.05f; q.elL = -0.72f + sin(tt * 8f) * 0.05f }
            // Prowlarr: now and then scans the horizon for sources through binoculars
            s == OfficeApp.Prowlarr -> if (tt % 7f < 2.6f) { q.shL = -2.05f; q.shR = -2.05f; q.elL = -1.75f; q.elR = -1.75f; q.outL = -0.3f; q.outR = -0.3f
                q.binoculars = true; q.headPitch = -0.08f; q.headYaw = sin(tt * 1.8f) * 0.5f; q.lean = -0.05f }
            // Bazarr: types the subtitles out on its typewriter, a carriage return now and then
            s == OfficeApp.Bazarr -> { q.shR = -0.95f; q.elR = -0.42f + sin(tt * 7f) * 0.03f; q.outR = 0.42f; q.headPitch = 0.08f
                q.headYaw = sin(tt * 0.7f) * 0.08f
                if (tt % 4f < 1.1f) q.elL = -0.72f + sin(tt * 26f) * 0.11f }
            // the download programs: unpack the parcels that come in
            downloadsDesk(s) -> { q.lean = 0.18f; q.headPitch = 0.35f; q.headYaw = 0.3f
                q.shL = -1.05f + sin(tt * 3f) * 0.15f; q.elL = -0.35f; q.outL = 0.25f; q.shR = -1.0f + sin(tt * 3f + 1.5f) * 0.12f; q.elR = -0.5f; q.outR = -0.32f }
            // Jellyfin: the projectionist, a hand on the projector, an eye on the screen
            s == null && dk.kind == Desk.Kind.Booth -> { q.shR = -0.95f; q.elR = -0.5f; q.outR = 0.28f; q.headYaw = 0.55f; q.headPitch = -0.05f
                if (tt % 6f < 1.2f) { q.elR = -0.8f; q.headYaw = -0.35f; q.headPitch = 0.2f } }
        }
    }

    /**
     * Watching the big screen from the sofa ([lift]: how low the seat is): popcorn or a drink, a hand to the mouth now
     * and then, a jump at the exciting bits, and a stretch while the film is paused.
     */
    private fun watching(p: Person, q: PoseP, tt: Float, lift: Float, bend: Float) {
        q.lift = lift; q.thighL = -bend; q.thighR = -bend; q.kneeL = bend; q.kneeR = bend * 0.95f; q.lean = -0.16f
        q.headPitch = -0.08f; q.headYaw = sin(tt * 0.21f) * 0.06f
        q.shL = -0.35f; q.elL = -0.85f
        val snack = (p.seed * 10f).toInt() % 2 == 0
        if (snack) q.popcorn = true else q.mug = true
        val bite = tt % 3.6f < 0.8f
        if (snack) { if (bite) { q.shR = -0.75f; q.elR = -2.1f } else { q.shR = -0.5f; q.elR = -0.7f } }
        else if (tt % 7f < 1.3f) { q.shR = -0.62f; q.elR = -2.05f; q.headPitch = -0.2f } else { q.shR = -0.35f; q.elR = -1.25f }
        when {
            p.paused -> { q.shL = -2.9f; q.shR = -2.9f; q.elL = -0.3f; q.elR = -0.3f; q.popcorn = false; q.mug = false; q.headPitch = -0.3f; q.lean = -0.25f }
            tt % 23f < 1.3f -> { q.lean = 0.2f; q.shL = -2.4f; q.elL = -0.4f; q.headPitch = -0.15f; q.lift += abs(sin(tt * 10f)) * 0.04f }
        }
    }

    private fun sipping(q: PoseP, tt: Float, lean: Float) {
        q.lean = lean; q.mug = true; q.shL = -0.15f; q.elL = -0.5f
        if (tt % 6f < 1.4f) { q.shR = -0.62f; q.elR = -2.05f; q.headPitch = -0.18f } else { q.shR = -0.35f; q.elR = -1.3f; q.headYaw = sin(tt * 0.4f) * 0.25f }
    }

    // ---- drawing -----------------------------------------------------------------------------------

    private var measurer: TextMeasurer? = null
    private var font: FontFamily = FontFamily.Default
    private var dpx = 1f
    private val texts = HashMap<String, TextLayoutResult>()

    private fun layout(s: String, px: Float, bold: Boolean, maxW: Int): TextLayoutResult {
        val key = "$px|$bold|$maxW|$s"
        texts[key]?.let { return it }
        if (texts.size > 400) texts.clear()
        val m = measurer!!
        val res = m.measure(s, TextStyle(fontFamily = font, fontSize = (px / dpx).sp, fontWeight = if (bold) FontWeight.Bold else FontWeight.Medium),
            overflow = TextOverflow.Ellipsis, softWrap = false, maxLines = 1, constraints = Constraints(maxWidth = maxW.coerceAtLeast(1)))
        texts[key] = res
        return res
    }

    private fun DrawScope.text(s: String, x: Float, y: Float, px: Float, color: Color, bold: Boolean = false, maxW: Float = 2000f, align: Float = 0f) {
        if (s.isEmpty()) return
        val l = layout(s, px, bold, maxW.toInt())
        drawText(l, color, Offset(x - l.size.width * align, y))
    }

    fun draw(scope: DrawScope, m: TextMeasurer, f: FontFamily, dens: Float, plain: Boolean): Unit = with(scope) {
        measurer = m; font = f; dpx = dens; plainNow = plain
        if (size.width < 10f || size.height < 10f) return
        val d = data
        // the camera: the usual view from the front right, turned by a drag
        r.yaw = 0.52f + userYaw
        r.pitch = 0.6f
        r.tx = 0f; r.ty = 0.9f; r.tz = 0f; r.scale = 1f; r.cx = 0f; r.cy = 0f
        r.setup()
        var x0 = Float.MAX_VALUE; var x1 = -Float.MAX_VALUE; var y0 = Float.MAX_VALUE; var y1 = -Float.MAX_VALUE
        for (cx in floatArrayOf(-RW, RW)) for (cz in floatArrayOf(-RB, RF)) for (cy in floatArrayOf(0f, RH)) {
            val sx = r.sx(cx, cz); val sy = r.sy(cx, cy, cz)
            x0 = min(x0, sx); x1 = max(x1, sx); y0 = min(y0, sy); y1 = max(y1, sy)
        }
        val fit = min(size.width / (x1 - x0), size.height / (y1 - y0)) * 0.97f
        viewW = size.width; viewH = size.height
        r.scale = fit * zoom * userZoom
        r.tx = fx; r.tz = fz
        // the room as a whole in the middle when nobody's picked, the picked one in the middle when they are
        val whole = 1f - follow
        r.cx = size.width / 2f - (x0 + x1) / 2f * r.scale * whole
        r.cy = size.height / 2f - (y0 + y1) / 2f * r.scale * whole + panY
        r.cx += panX
        r.begin()
        buildDynamic()
        r.collect(stat)
        r.collect(dyn)
        r.draw(this, painter, plain) { ground(d) }
        overlays(d)
    }

    /** Soft light from the lamps and the big screen on the floor, a shadow under each person, a ring round the picked one. */
    private fun DrawScope.ground(d: OfficeData?) {
        // all of it kept to the floor, so no light spills past the room's edge
        floorPath.reset()
        r.at(-RW, 0f, -RB).let { floorPath.moveTo(it.x, it.y) }
        for ((fx0, fz0) in listOf(RW to -RB, RW to RF, -RW to RF)) r.at(fx0, 0f, fz0).let { floorPath.lineTo(it.x, it.y) }
        floorPath.close()
        clipPath(floorPath) {
            val sq = r.squash
            fun pool(x: Float, z: Float, rad: Float, color: Color) {
                val c0 = r.at(x, 0f, z)
                val rr = rad * r.scale
                scale(1f, sq, c0) { drawCircle(Brush.radialGradient(listOf(color, color.copy(alpha = 0f)), c0, rr), rr, c0) }
            }
            flowPath()
            // the carpet's tiles, faintly
            val line = Color.White.copy(alpha = 0.025f)
            var gx = -RW + 2f
            while (gx < 3f) { drawLine(line, r.at(gx, 0f, -RB), r.at(gx, 0f, RF), 1f); gx += 2f }
            var gz = -RB + 2f
            while (gz < RF) { drawLine(line, r.at(-RW, 0f, gz), r.at(3f, 0f, gz), 1f); gz += 2f }
            val warm = Color(0xFFFFD9A0).copy(alpha = 0.13f)
            for (dk in desks) if (dk.kind == Desk.Kind.Desk || dk.kind == Desk.Kind.Booth) pool(dk.x + sin(dk.yaw) * 0.9f, dk.z + cos(dk.yaw) * 0.9f, 1.7f, warm)
            val playing = d?.watching?.any { it.film != null } == true
            pool(6.1f, -5.0f, 3.2f, (if (playing) Color(0xFF7FA8FF) else Color(0xFF9A8CFF)).copy(alpha = if (playing) 0.16f else 0.06f))
            for (dk in desks) if (byKey[dk.key]?.mood == Mood.Down && (t * 2f).toInt() % 2 == 0) pool(dk.x + sin(dk.yaw) * 0.9f, dk.z + cos(dk.yaw) * 0.9f, 1.2f, Color(0x40FF4A5A))
            for (p in people) {
                val c0 = r.at(p.x, 0f, p.z)
                val rr = 0.34f * r.scale
                scale(1f, sq, c0) { drawCircle(Color.Black.copy(alpha = 0.32f), rr, c0) }
                if (p.key == selected) scale(1f, sq, c0) {
                    drawCircle(OfficeStyle.accent.copy(alpha = 0.55f + 0.25f * sin(t * 4f)), rr * 1.6f, c0, style = Stroke(2.2f * density))
                }
            }
        }
    }

    private val floorPath = Path()
    private val flow = Path()

    /**
     * The way a film goes, as a dotted line on the floor from one numbered spot to the next, its dots running along it:
     * Search, Find, Download and Watch, round the room in that order.
     */
    private fun DrawScope.flowPath() {
        val at = stations.associate { it.first to (it.second to it.third) }
        fun seg(a: Int, b: Int, vararg via: Pair<Float, Float>) {
            val p = at[a] ?: return; val q = at[b] ?: return
            val pts = listOf(p) + via + q
            flow.reset()
            pts.forEachIndexed { i, (x, z) -> val o = r.at(x, 0.01f, z); if (i == 0) flow.moveTo(o.x, o.y) else flow.lineTo(o.x, o.y) }
            val dash = 9f * density
            // still dashes: the way doesn't need to crawl along to be read
            val phase = 0f
            drawPath(flow, OfficeStyle.accent.copy(alpha = 0.55f), style = Stroke(3.2f * density, cap = StrokeCap.Round,
                pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(dash, dash), phase)))
            // an arrow head where it arrives (stopping short of the spot's label)
            val (lx, lz) = pts[pts.size - 2]
            val dx = q.first - lx; val dz = q.second - lz
            val len = sqrt(dx * dx + dz * dz).coerceAtLeast(1e-3f)
            val back = 0.55f
            val tip = r.at(q.first - dx / len * back, 0.01f, q.second - dz / len * back)
            val tail = r.at(q.first - dx / len * (back + 0.35f), 0.01f, q.second - dz / len * (back + 0.35f))
            val ax = tip.x - tail.x; val ay = tip.y - tail.y
            val al = sqrt(ax * ax + ay * ay).coerceAtLeast(1e-3f)
            val nx = -ay / al * 7f * density; val ny = ax / al * 7f * density
            val head = Path().apply { moveTo(tip.x, tip.y); lineTo(tail.x + nx, tail.y + ny); lineTo(tail.x - nx, tail.y - ny); close() }
            drawPath(head, OfficeStyle.accent.copy(alpha = 0.8f))
        }
        seg(1, 2); seg(2, 3)
        // without a Prowlarr: straight from the front desk to downloading
        val x3 = at[3]?.first ?: -7.55f
        if (2 !in at) seg(1, 3, x3 to 3.6f)
        // downloaded, then along the far wall (past Radarr, Sonarr and Bazarr's subtitles) round to the screen
        val z3 = at[3]?.second
        val back = if (z3 != null && z3 < -1.5f) arrayOf(2.6f to z3, 2.6f to -0.75f) else arrayOf(x3 to -3.9f, 2.6f to -3.9f, 2.6f to -0.75f)
        if (3 in at) seg(3, 4, *back) else if (2 in at) seg(2, 4, *back) else seg(1, 4, -1.2f to 2.2f, 2.6f to -0.75f)
    }

    private val placed = ArrayList<androidx.compose.ui.geometry.Rect>()

    /** Name tags, what people say, and the z's of whoever's asleep. */
    private fun DrawScope.overlays(d: OfficeData?) {
        val px = 11.5f * density
        val pad = 6f * density
        // tags already placed this frame, so one doesn't land on another (people side by side on the sofa)
        placed.clear()
        for (p in people) {
            val sitting = !p.walking && p.spot?.pose.let { it == StaffPose.Sit || it == StaffPose.Couch || it == StaffPose.Low }
            val top = if (sitting) 1.55f else 1.85f
            val head = r.at(p.x, top, p.z)
            p.sx = r.sx(p.x, p.z); p.sy = r.sy(p.x, top - 0.8f, p.z); p.tagY = head.y
            if (head.x < -100f || head.x > size.width + 100f || head.y < -40f || head.y > size.height + 60f) continue
            val info = byKey[p.key]
            val picked = p.key == selected
            // everyone's name over their head (viewers with what they watch); bubbles only carry real news
            // an app's name with what it does ("Radarr · Films"), a viewer's with what they watch
            val label = if (p.staff) (info?.label ?: p.key) + " · " + OfficeHost.tr(info?.service?.what ?: "Plays your films")
                else p.film?.let { "${p.name} · $it" } ?: p.name
            val dot = when (info?.mood) {
                Mood.Working, Mood.Idle -> OfficeStyle.good; Mood.Warning, Mood.Updating -> OfficeStyle.warn; Mood.Down -> OfficeStyle.bad; else -> OfficeStyle.textFaint
            }
            val l = layout(label, if (p.staff) px else px * 0.9f, p.staff, (160 * density).toInt())
            val dotR = if (p.staff) 3.5f * density else 0f
            val w = l.size.width + pad * 2 + if (p.staff) dotR * 2 + 5f * density else 0f
            val h = l.size.height + pad * 0.9f
            var y = head.y - h - 6f * density
            run {
                val gap = 3f * density
                var moved = true
                var tries = 0
                while (moved && tries++ < 6) {
                    moved = false
                    for (o in placed) if (head.x - w / 2f < o.right + gap && head.x + w / 2f > o.left - gap && y < o.bottom + gap && y + h > o.top - gap) {
                        y = o.top - gap - h; moved = true
                    }
                }
                placed += androidx.compose.ui.geometry.Rect(head.x - w / 2f, y, head.x + w / 2f, y + h)
            }
            val x = head.x - w / 2f
            drawRoundRect(if (picked) OfficeStyle.accent else Color(0xE6101014), Offset(x, y), Size(w, h), CornerRadius(h / 2))
            if (!picked) drawRoundRect(Color.White.copy(alpha = 0.10f), Offset(x, y), Size(w, h), CornerRadius(h / 2), style = Stroke(1f))
            var tx = x + pad
            if (p.staff) { drawCircle(dot, dotR, Offset(tx + dotR, y + h / 2)); tx += dotR * 2 + 5f * density }
            drawText(l, if (picked) OfficeStyle.onAccent else if (p.staff) OfficeStyle.text else OfficeStyle.textDim, Offset(tx, y + pad * 0.45f))
            if (info?.warn != null && info.mood != Mood.Down) {
                val bx = x + w + 4f * density; val br = h * 0.42f
                drawCircle(OfficeStyle.warn, br, Offset(bx + br, y + h / 2))
                text("!", bx + br, y + h / 2 - 7f * density, 12f * density, OfficeStyle.onAccent, bold = true, align = 0.5f)
            }
            if (p.mood == Mood.Down && p.staff) for (i in 0 until 3) {
                val ph = ((t * 0.5f + i / 3f) % 1f)
                text("z", head.x + (14f + ph * 18f + i * 2f) * density, y - ph * 26f * density, (10f + ph * 8f) * density,
                    Color(0xFFB8C6FF).copy(alpha = (1f - ph) * 0.9f), bold = true)
            }
            p.say?.let { bubble(it, p, head, y) }
        }
    }

    /** What someone says, in a bubble over [top] with its tail pointing at their head. */
    private fun DrawScope.bubble(s: String, p: Person, head: Offset, top: Float) {
        val bl = layout(s, 12.5f * density, false, (210 * density).toInt())
        val bw = bl.size.width + 20f * density; val bh = bl.size.height + 12f * density
        val bx = (head.x - bw / 2f).coerceIn(4f, size.width - bw - 4f)
        val by = top - bh - 9f * density
        val fade = ((p.sayUntil - t) / 0.4f).coerceIn(0f, 1f) * ((4.6f - (p.sayUntil - t)) / 0.25f).coerceIn(0f, 1f)
        val fill = Color(0xFFF6F1E6).copy(alpha = 0.96f * fade)
        drawRoundRect(fill, Offset(bx, by), Size(bw, bh), CornerRadius(12f * density))
        val tail = Path().apply {
            moveTo(head.x - 6f * density, by + bh - 1f); lineTo(head.x + 6f * density, by + bh - 1f); lineTo(head.x, by + bh + 7f * density); close()
        }
        drawPath(tail, fill)
        drawText(bl, Color(0xFF17151C).copy(alpha = fade), Offset(bx + 10f * density, by + 6f * density))
    }

    /** Whoever is drawn nearest a tap on the screen, among the staff, else a door ("door:home"…), the hatch or the rack ("rack:docker"); null when the tap hit nothing. */
    fun pick(at: Offset): String? {
        val reach = 0.75f * r.scale
        people.filter { it.staff }.minByOrNull { (it.sx - at.x) * (it.sx - at.x) + (it.sy - at.y) * (it.sy - at.y) }
            ?.takeIf { abs(it.sx - at.x) < reach && abs(it.sy - at.y) < reach * 1.4f }?.let { return it.key }
        for ((key, pos) in DOORS) {
            val (x, z, nx) = pos
            if (!r.facing(nx, 0f, if (nx == 0f) 1f else 0f)) continue
            val y = HEIGHT[key] ?: 1.3f
            val c0 = r.at(x, y, z)
            if (abs(c0.x - at.x) < 0.6f * r.scale && abs(c0.y - at.y) < (if (key == "door:internet") 0.5f else 1.25f) * r.scale) return key
        }
        return null
    }

    // ---- the panels' pictures ----------------------------------------------------------------------

    private val painter = DecalPainter { id, w, h -> paintDecal(id, w, h) }

    private fun DrawScope.paintDecal(id: Int, w: Float, h: Float) {
        when {
            id >= D_SCREEN -> desks.getOrNull(id - D_SCREEN)?.let { screen(it, w, h) }
            id == D_RACK -> rack(w, h)
            id == D_BOARD -> board(w, h)
            id == D_CLOCK -> clock(w, h)
            id == D_CINEMA -> cinema(w, h)
            id == D_DOOR -> hatchPic(w, h)
            id == D_CHECK || id == D_PUZZLE -> {
                val fl = people.firstOrNull { it.desk?.info?.service == OfficeApp.FlareSolverr }
                val c = (t + (fl?.seed ?: 0f)) % 5f
                val ok = c > 2.1f
                drawRoundRect(Color(0xFFF4F2EE), cornerRadius = CornerRadius(14f))
                drawRoundRect(if (ok) Color(0xFF2FB36A) else Color(0xFFB8B4C8), cornerRadius = CornerRadius(14f), style = Stroke(4f))
                if (id == D_CHECK) {
                    drawRoundRect(if (ok) Color(0xFF2FB36A) else Color.White, Offset(22f, h / 2 - 24f), Size(48f, 48f), CornerRadius(6f))
                    drawRoundRect(Color(0xFF8A86A0), Offset(22f, h / 2 - 24f), Size(48f, 48f), CornerRadius(6f), style = Stroke(3f))
                    if (ok) drawPath(Path().apply { moveTo(32f, h / 2); lineTo(43f, h / 2 + 11f); lineTo(61f, h / 2 - 12f) }, Color.White, style = Stroke(7f))
                    else if (c > 1.5f) drawCircle(Color(0xFF6E62E8).copy(alpha = 0.5f), 10f, Offset(46f, h / 2))
                    text(OfficeHost.tr("I'm not a robot"), 86f, h / 2 - 17f, 26f, Color(0xFF2A2833), bold = true)
                } else {
                    // a picture with a piece missing, the piece sliding home, then a tick
                    val px = 24f; val pw = w - 48f; val ph = h - 40f
                    drawRoundRect(Brush.linearGradient(listOf(Color(0xFF5E9BE0), Color(0xFF7FCFA6))), Offset(px, 20f), Size(pw, ph), CornerRadius(8f))
                    val hx = px + pw * 0.58f; val hy = 20f + ph * 0.25f; val hs = ph * 0.5f
                    drawRoundRect(Color(0xFF2A2833), Offset(hx, hy), Size(hs, hs), CornerRadius(6f))
                    val k = (c / 2.1f).coerceIn(0f, 1f)
                    val gx = px + pw * 0.05f + (hx - px - pw * 0.05f) * k
                    drawRoundRect(Brush.linearGradient(listOf(Color(0xFF6AA8E4), Color(0xFF7FCFA6))), Offset(gx, hy), Size(hs, hs), CornerRadius(6f))
                    drawRoundRect(Color.White, Offset(gx, hy), Size(hs, hs), CornerRadius(6f), style = Stroke(3f))
                    if (ok) { drawCircle(Color(0xFF2FB36A), 22f, Offset(w - 38f, 38f)); drawPath(Path().apply { moveTo(w - 48f, 38f); lineTo(w - 40f, 46f); lineTo(w - 27f, 30f) }, Color.White, style = Stroke(5f)) }
                }
            }
            id == D_SHELF -> {
                drawRoundRect(Color(0xFF1A1820), cornerRadius = CornerRadius(10f))
                drawRoundRect(Color(0xFFE8C27E).copy(alpha = 0.8f), cornerRadius = CornerRadius(10f), style = Stroke(3f))
                text(OfficeHost.tr("Library"), 16f, 12f, 30f, Color(0xFFE8C27E), bold = true)
                text("${data?.library ?: 0}", w - 16f, 14f, 26f, Color(0xFFD9D4E8), align = 1f)
            }
            id == D_DOOR_HOME -> doorPic(w, h, OfficeHost.tr("Home"), OfficeHost.tr("home network"), Color(0xFFE8C27E))
            id == D_DOOR_TS -> doorPic(w, h, OfficeHost.tr("Away"), "Tailscale", Color(0xFF8EA6FF))
            id in D_STATION..D_STATION + 6 -> stationPic(id - D_STATION, w, h)
            id == D_SIGN -> sign(w, h)
            id == D_ONLINE -> onlineSign(w, h)
        }
    }

    private fun serviceColour(s: OfficeApp?) = Color(lookFor(s).shirt)

    private fun DrawScope.screen(dk: Desk, w: Float, h: Float) {
        val info = byKey[dk.key] ?: dk.info
        val mood = moodOf(dk, info.mood)
        if (mood == Mood.Down || mood == Mood.Unknown) {
            drawRect(Color(0xFF040405))
            drawLine(Color.White.copy(alpha = 0.05f), Offset(w * 0.1f, h), Offset(w * 0.5f, 0f), w * 0.18f)
            if (mood == Mood.Down && (t * 2f).toInt() % 2 == 0) text(OfficeHost.tr("No answer"), w / 2, h / 2 - 14f, 26f, Color(0xFFFF6B7D), bold = true, align = 0.5f)
            return
        }
        val accent = serviceColour(info.service)
        drawRect(Brush.verticalGradient(listOf(Color(0xFF111A2E), Color(0xFF0A0F1C))))
        drawRect(accent, Offset.Zero, Size(w, 28f))
        text(info.label, 10f, 3f, 20f, Color(0xFF101014), bold = true, maxW = w - 20f)
        when {
            mood == Mood.Away -> text(OfficeHost.tr("Checked on the server"), 12f, 54f, 18f, Color(0xFF8A90A6), maxW = w - 24f)
            mood == Mood.Updating -> {
                text(OfficeHost.tr("Updating…"), 12f, 46f, 22f, Color(0xFFE2E6F0), bold = true)
                val f = (t * 0.25f) % 1f
                drawRoundRect(Color.White.copy(alpha = 0.1f), Offset(12f, 90f), Size(w - 24f, 14f), CornerRadius(7f))
                drawRoundRect(OfficeStyle.warn, Offset(12f, 90f), Size((w - 24f) * f, 14f), CornerRadius(7f))
            }
            info.service == OfficeApp.FlareSolverr && mood != Mood.Down -> flareScreen(w, h)
            info.service == OfficeApp.Bazarr && mood != Mood.Down -> bazarrScreen(info, mood, w, h)
            info.service == OfficeApp.Prowlarr -> {
                // a radar, sweeping while there's searching to do
                val cx = w * 0.27f; val cy = h * 0.6f; val rad = h * 0.34f
                drawCircle(Color(0xFF15301F), rad, Offset(cx, cy))
                drawCircle(Color(0xFF3DDC84).copy(alpha = 0.4f), rad, Offset(cx, cy), style = Stroke(2f))
                drawCircle(Color(0xFF3DDC84).copy(alpha = 0.25f), rad * 0.55f, Offset(cx, cy), style = Stroke(1.5f))
                val a = if (mood == Mood.Working) t * 3f else t * 0.6f
                drawLine(Color(0xFF3DDC84), Offset(cx, cy), Offset(cx + cos(a) * rad, cy + sin(a) * rad), 3f)
                for (i in 0 until 4) { val ba = i * 1.7f + 0.5f; drawCircle(Color(0xFF9CF7C1).copy(alpha = (0.5f + 0.5f * sin(t * 2f + i))), 3.5f, Offset(cx + cos(ba) * rad * 0.7f, cy + sin(ba) * rad * 0.6f)) }
                val n = data?.sources
                text(n?.let { "$it" } ?: "–", w * 0.56f, 40f, 46f, Color(0xFFE2E6F0), bold = true)
                text(OfficeHost.tr("sources"), w * 0.56f, 98f, 18f, Color(0xFF8A90A6))
            }
            info.rows.isNotEmpty() -> info.rows.take(3).forEachIndexed { i, (title, f) ->
                val y = 38f + i * 34f
                text(title, 12f, y, 17f, Color(0xFFE2E6F0), maxW = w - 24f)
                if (f != null) {
                    drawRoundRect(Color.White.copy(alpha = 0.1f), Offset(12f, y + 22f), Size(w - 24f, 7f), CornerRadius(3.5f))
                    drawRoundRect(accent, Offset(12f, y + 22f), Size((w - 24f) * f.coerceIn(0.02f, 1f), 7f), CornerRadius(3.5f))
                }
            }
            mood == Mood.Working -> for (i in 0 until 5) {
                // lines of work scrolling by
                val y = 40f + ((i * 20f + t * 30f) % 100f)
                drawRoundRect(Color.White.copy(alpha = 0.14f), Offset(12f + (i % 2) * 18f, y), Size(w * (0.35f + 0.1f * ((i * 7) % 4)), 7f), CornerRadius(3.5f))
            }
            else -> {
                text("✓", w / 2, 40f, 50f, OfficeStyle.good.copy(alpha = 0.8f), bold = true, align = 0.5f)
                text(OfficeHost.tr("All quiet"), w / 2, 102f, 18f, Color(0xFF8A90A6), align = 0.5f)
            }
        }
    }

    /**
     * FlareSolverr's screen, over and over: a pointer goes to "Verify you are human", ticks it (a moment's spin, then a
     * green tick), then a slider puzzle whose piece is dragged into its gap.
     */
    private fun DrawScope.flareScreen(w: Float, h: Float) {
        val c = t % FLARE_CYCLE
        val top = 34f
        val card = Color(0xFFF4F4F6); val ink = Color(0xFF2A2C33); val green = Color(0xFF2E9E5B)
        if (c < 3.5f) {
            // the "are you human?" box
            drawRoundRect(card, Offset(12f, top + 8f), Size(w - 24f, h - top - 22f), CornerRadius(6f))
            val bx = 26f; val by = top + (h - top) / 2 - 16f
            drawRoundRect(Color.White, Offset(bx, by), Size(30f, 30f), CornerRadius(4f))
            drawRoundRect(Color(0xFF9AA0AE), Offset(bx, by), Size(30f, 30f), CornerRadius(4f), style = Stroke(2f))
            when {
                c > 1.6f && c < 2.3f -> rotate((c - 1.6f) * 720f, Offset(bx + 15f, by + 15f)) {
                    drawArc(green, 0f, 270f, false, Offset(bx + 5f, by + 5f), Size(20f, 20f), style = Stroke(3f, cap = StrokeCap.Round)) }
                c >= 2.3f -> { val tick = Path().apply { moveTo(bx + 6f, by + 16f); lineTo(bx + 13f, by + 23f); lineTo(bx + 25f, by + 7f) }
                    drawPath(tick, green, style = Stroke(4f, cap = StrokeCap.Round)) }
            }
            text(OfficeHost.tr(if (c >= 2.3f) "Success!" else "Verify you are human"), bx + 42f, by + 5f, 17f, if (c >= 2.3f) green else ink, bold = true, maxW = w - bx - 54f)
            // the pointer gliding in to the box
            val k = (c / 1.5f).coerceAtMost(1f)
            val px = w * 0.8f + (bx + 15f - w * 0.8f) * k; val py = h - 10f + (by + 18f - (h - 10f)) * k
            pointer(px, py, c in 1.5f..1.75f)
        } else {
            // the slider puzzle: a picture with a gap, the piece dragged along under it into place
            val px0 = 14f; val pw = w - 28f; val ph = h - top - 48f
            drawRect(Brush.linearGradient(listOf(Color(0xFF5E9BE0), Color(0xFF8E6AD8), Color(0xFFE0A060)), Offset(px0, top + 6f), Offset(px0 + pw, top + 6f + ph)), Offset(px0, top + 6f), Size(pw, ph))
            drawCircle(Color(0xFFFFF1C4).copy(alpha = 0.8f), 12f, Offset(px0 + pw * 0.25f, top + 6f + ph * 0.35f))
            val gap = 34f; val gx = px0 + pw * 0.66f; val gy = top + 6f + ph / 2 - gap / 2
            val k = ((c - 4.3f) / 1.3f).coerceIn(0f, 1f)
            val pieceX = px0 + 6f + (gx - px0 - 6f) * k
            val done = c > 5.7f
            if (!done) drawRoundRect(Color.Black.copy(alpha = 0.45f), Offset(gx, gy), Size(gap, gap), CornerRadius(5f))
            drawRoundRect(Color(0xFFF4F4F6).copy(alpha = if (done) 0.35f else 0.95f), Offset(pieceX, gy), Size(gap, gap), CornerRadius(5f))
            drawRoundRect(if (done) green else Color(0xFF2A2C33), Offset(pieceX, gy), Size(gap, gap), CornerRadius(5f), style = Stroke(2.5f))
            // the slider
            val sy = h - 30f
            drawRoundRect(Color(0xFFDADCE2), Offset(px0, sy), Size(pw, 18f), CornerRadius(9f))
            drawRoundRect(if (done) green else Color(0xFF5E9BE0), Offset(px0, sy), Size((pieceX - px0) + gap, 18f), CornerRadius(9f))
            drawCircle(Color.White, 12f, Offset(pieceX + gap / 2, sy + 9f))
            if (done) text("✓", w - 30f, top + 8f, 26f, green, bold = true, align = 0.5f)
            else pointer(pieceX + gap / 2 + 2f, sy + 12f, c >= 4.3f)
        }
    }

    /** A mouse pointer, a little smaller while it's pressed. */
    private fun DrawScope.pointer(x: Float, y: Float, down: Boolean) {
        val s = if (down) 0.85f else 1f
        val p = Path().apply { moveTo(x, y); lineTo(x, y + 22f * s); lineTo(x + 6f * s, y + 17f * s); lineTo(x + 11f * s, y + 26f * s)
            lineTo(x + 15f * s, y + 24f * s); lineTo(x + 10f * s, y + 15f * s); lineTo(x + 17f * s, y + 15f * s); close() }
        drawPath(p, Color.White); drawPath(p, Color(0xFF1A1A1F), style = Stroke(2f))
    }

    /**
     * Bazarr's screen: a list of subtitles scrolling past (time, language, the line), one picked out and ticked now and
     * then; slower while it has nothing to look for.
     */
    private fun DrawScope.bazarrScreen(info: DeskInfo, mood: Mood, w: Float, h: Float) {
        val top = 34f
        val rowH = 24f
        val speed = if (mood == Mood.Working) 34f else 9f
        val off = (t * speed) % rowH
        val first = (t * speed / rowH).toInt()
        val langs = listOf("EN", "SQ", "DE", "FR", "ES", "IT", "NL", "PT")
        clipRect(0f, top, w, h) {
            var i = -1
            while (top + i * rowH - off < h) {
                val y = top + 4f + i * rowH - off
                val n = first + i
                val picked = mood == Mood.Working && n % 6 == 3
                if (picked) drawRoundRect(Color(0xFF4CB27A).copy(alpha = 0.25f), Offset(6f, y - 2f), Size(w - 26f, rowH - 2f), CornerRadius(4f))
                val sec = (n * 7) % 3600
                text("${(sec / 60).toString().padStart(2, '0')}:${(sec % 60).toString().padStart(2, '0')}", 10f, y + 2f, 13f, Color(0xFF8A90A6))
                drawRoundRect(Color(0xFF2E3A58), Offset(58f, y + 2f), Size(26f, 16f), CornerRadius(4f))
                text(langs[((n % langs.size) + langs.size) % langs.size], 71f, y + 2f, 11f, Color(0xFFB8C4E8), bold = true, align = 0.5f)
                drawRoundRect(Color.White.copy(alpha = 0.18f), Offset(92f, y + 6f), Size((w - 130f) * (0.45f + 0.5f * (((n * 37) % 10) / 10f)), 7f), CornerRadius(3.5f))
                if (picked) text("✓", w - 34f, y, 17f, Color(0xFF4CB27A), bold = true, align = 0.5f)
                i++
            }
        }
        // the scroll bar, moving down the list
        val barH = 28f
        val by = top + 4f + ((t * speed * 0.6f) % (h - top - barH - 8f))
        drawRoundRect(Color.White.copy(alpha = 0.08f), Offset(w - 12f, top + 4f), Size(6f, h - top - 8f), CornerRadius(3f))
        drawRoundRect(Color.White.copy(alpha = 0.4f), Offset(w - 12f, by), Size(6f, barH), CornerRadius(3f))
        info.rows.firstOrNull()?.first?.let { text(it, w - 18f, 6f, 13f, Color(0xFF101014).copy(alpha = 0.7f), align = 1f, maxW = w * 0.45f) }
    }

    private fun lerp(a: Color, b: Color, f: Float) = Color(a.red + (b.red - a.red) * f, a.green + (b.green - a.green) * f, a.blue + (b.blue - a.blue) * f, 1f)

    private fun DrawScope.rack(w: Float, h: Float) {
        drawRect(Color(0xFF0B0B0E))
        text("DOCKER", w / 2, 6f, 13f, Color(0xFF6A88B8), bold = true, align = 0.5f)
        val rows = desks.size.coerceAtLeast(1)
        val rowH = ((h - 30f) / max(rows, 8)).coerceAtMost(22f)
        desks.forEachIndexed { i, dk ->
            val y = 26f + i * rowH
            drawRoundRect(Color(0xFF17171C), Offset(6f, y), Size(w - 12f, rowH - 3f), CornerRadius(2f))
            val mood = byKey[dk.key]?.mood
            val on = when (mood) {
                Mood.Down -> if ((t * 3f).toInt() % 2 == 0) Color(0xFFFF4A5A) else Color(0xFF4A1A1E)
                Mood.Warning, Mood.Updating -> OfficeStyle.warn
                Mood.Away, Mood.Unknown, null -> Color(0xFF555560)
                else -> Color(0xFF4ADE80)
            }
            drawCircle(on, 3.4f, Offset(14f, y + rowH / 2 - 1.5f))
            // activity: a little flicker while it works
            val busy = mood == Mood.Working && sin(t * 13f + i * 2.3f) > 0.2f
            drawCircle(if (busy) Color(0xFF7FB8FF) else Color(0xFF22303F), 2.4f, Offset(24f, y + rowH / 2 - 1.5f))
            text(dk.info.label, 32f, y + 1f, (rowH - 7f).coerceIn(7f, 12f), Color(0xFF9AA0B0), maxW = w - 38f)
        }
    }

    private fun DrawScope.board(w: Float, h: Float) {
        val d = data
        drawRect(Color(0xFFEDEAE4))
        drawRect(Color(0xFFBFB9AE), style = Stroke(6f))
        val ink = Color(0xFF2A3A8A)
        text(OfficeHost.tr("Today"), 18f, 12f, 30f, ink, bold = true)
        val down = d?.desks?.count { it.mood == Mood.Down } ?: 0
        val lines = listOf(
            (d?.pending ?: 0).let { if (it == 1) "1 request waiting" else "$it requests waiting" } to ink,
            (d?.moving ?: 0).let { "$it downloading" } to ink,
            (d?.watching?.count { it.film != null } ?: 0).let { "$it watching" } to ink,
            (if (down == 0) "Every app answering" else if (down == 1) "1 app not answering" else "$down apps not answering") to if (down == 0) Color(0xFF2E7D4F) else Color(0xFFC0392B),
        )
        lines.forEachIndexed { i, (s, col) ->
            drawLine(col.copy(alpha = 0.7f), Offset(22f, 70f + i * 36f), Offset(32f, 70f + i * 36f), 4f, StrokeCap.Round)
            text(OfficeHost.tr(s), 42f, 56f + i * 36f, 22f, col)
        }
    }

    private fun DrawScope.clock(w: Float, h: Float) {
        val now = localTime()
        val c0 = Offset(w / 2, h / 2)
        drawCircle(Color(0xFF2A2830), w / 2, c0)
        drawCircle(Color(0xFFF2EEE6), w / 2 - 6f, c0)
        for (i in 0 until 12) rotate(i * 30f, c0) { drawLine(Color(0xFF55525C), Offset(w / 2, 10f), Offset(w / 2, 17f), 3f) }
        val sec = now.second + now.nano / 1e9f
        val min = now.minute + sec / 60f
        val hr = now.hour % 12 + min / 60f
        rotate(hr * 30f, c0) { drawLine(Color(0xFF1C1B22), c0, Offset(w / 2, h * 0.27f), 5f, StrokeCap.Round) }
        rotate(min * 6f, c0) { drawLine(Color(0xFF1C1B22), c0, Offset(w / 2, h * 0.14f), 3.5f, StrokeCap.Round) }
        rotate(sec * 6f, c0) { drawLine(Color(0xFFE0505A), c0, Offset(w / 2, h * 0.12f), 1.6f) }
        drawCircle(Color(0xFF1C1B22), 3.5f, c0)
    }

    private fun DrawScope.cinema(w: Float, h: Float) {
        val films = data?.watching?.filter { it.film != null && it.sessionId in reelReady }.orEmpty()
        if (films.isEmpty()) {
            drawRect(Brush.radialGradient(listOf(Color(0xFF141A38), Color(0xFF050507)), Offset(w / 2, h / 2), w * 0.6f))
            val side = h * 0.56f
            val x0 = w / 2 - side / 2 - side * 0.9f
            sykinoLogo(x0, h / 2 - side / 2, side)
            text("Sykino", x0 + side * 1.18f, h / 2 - side * 0.34f, side * 0.5f, Color(0xFFF2EEE6), bold = true)
            return
        }
        val s = films[((t / 8f).toInt()) % films.size]
        // a slow wash of colour standing in for the film
        val a = t * 0.15f
        drawRect(Brush.linearGradient(listOf(Color(0xFF1E2A5A), Color(0xFF4A1E5A), Color(0xFF5A3A1E)),
            Offset(w * (0.5f + 0.5f * cos(a)), 0f), Offset(w * (0.5f - 0.5f * cos(a)), h)))
        drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.75f)), startY = h * 0.3f))
        text(OfficeHost.tr("Now playing"), 22f, 18f, 15f, Color(0xFFE8C27E), bold = true)
        text(s.film.orEmpty(), 22f, h - 98f, 38f, Color.White, bold = true, maxW = w - 44f)
        text("${s.user} · ${s.device}" + if (films.size > 1) "  ·  +${films.size - 1}" else "", 22f, h - 50f, 17f, Color(0xFFD0CCD8), maxW = w - 44f)
        drawRoundRect(Color.White.copy(alpha = 0.2f), Offset(22f, h - 22f), Size(w - 44f, 6f), CornerRadius(3f))
        drawRoundRect(Color(0xFFE8C27E), Offset(22f, h - 22f), Size((w - 44f) * s.progress.coerceIn(0f, 1f), 6f), CornerRadius(3f))
        if (s.paused) text("❚❚", w - 30f, 16f, 22f, Color.White, bold = true, align = 1f)
        sykinoLogo(w - 52f, 12f, 34f)
    }

    /** The Sykino mark at ([x], [y]), [side] across: the host's own drawing when it gives one, else a plain lens and beam. */
    private fun DrawScope.sykinoLogo(x: Float, y: Float, side: Float) {
        val own = OfficeHost.logo
        if (own != null) { translate(x, y) { own(side) }; return }
        drawRoundRect(Brush.linearGradient(listOf(Color(0xFF070B22), Color(0xFF22306E)), Offset(x, y + side), Offset(x + side, y)), Offset(x, y), Size(side, side), CornerRadius(side * 0.23f))
        val beam = Path().apply { moveTo(x + side * 0.32f, y + side * 0.66f); lineTo(x + side, y + side * 0.05f); lineTo(x + side, y + side * 0.62f); close() }
        drawPath(beam, Brush.linearGradient(listOf(Color(0xFFFFF4D6), Color(0xFFFFB547).copy(alpha = 0.2f)), Offset(x + side * 0.32f, y + side * 0.66f), Offset(x + side, y + side * 0.3f)))
        drawCircle(Color(0xFF3D5BD9), side * 0.17f, Offset(x + side * 0.32f, y + side * 0.66f))
        drawCircle(Color(0xFFFFF1C7), side * 0.17f, Offset(x + side * 0.32f, y + side * 0.66f), style = Stroke(side * 0.035f))
    }

    private fun DrawScope.doorPic(w: Float, h: Float, label: String, under: String, colour: Color) {
        // a lit sign over the door in its colour, then the door, with light from beyond through its glass
        drawRect(Color(0xFF14131A))
        val glow = 0.85f + 0.15f * sin(t * 1.6f)
        drawRoundRect(colour.copy(alpha = 0.22f * glow), Offset(4f, 4f), Size(w - 8f, 70f), CornerRadius(10f))
        drawRoundRect(colour.copy(alpha = glow), Offset(4f, 4f), Size(w - 8f, 70f), CornerRadius(10f), style = Stroke(3f))
        text(label, w / 2, 10f, 30f, colour, bold = true, align = 0.5f, maxW = w - 16f)
        text(under, w / 2, 46f, 17f, colour.copy(alpha = 0.8f), align = 0.5f, maxW = w - 16f)
        val top = 84f
        drawRect(Color(0xFF3B3644), Offset(6f, top), Size(w - 12f, h - top))
        drawRect(Color(0xFF4A4454), Offset(18f, top + 12f), Size(w - 36f, h - top - 12f))
        drawRect(colour.copy(alpha = 0.4f), Offset(30f, top + 26f), Size(w - 60f, 70f))
        drawRect(colour.copy(alpha = 0.18f), Offset(18f, h - 30f), Size(w - 36f, 30f))
        drawCircle(Color(0xFFE8C27E), 6f, Offset(w - 32f, top + (h - top) * 0.55f))
    }

    /** The internet's hatch: where downloads come in onto the rail (people come in by the doors). */
    private fun DrawScope.hatchPic(w: Float, h: Float) {
        val col = Color(0xFF7FCFA6)
        drawRect(Color(0xFF15141A))
        drawRoundRect(col.copy(alpha = 0.8f), Offset(3f, 3f), Size(w - 6f, h - 6f), CornerRadius(8f), style = Stroke(3f))
        // a globe
        val gc = Offset(30f, 36f); val gr = 18f
        drawCircle(col, gr, gc, style = Stroke(2.5f))
        drawOval(col, Offset(gc.x - gr * 0.45f, gc.y - gr), Size(gr * 0.9f, gr * 2f), style = Stroke(2f))
        drawLine(col, Offset(gc.x - gr, gc.y), Offset(gc.x + gr, gc.y), 2f)
        text(OfficeHost.tr("Internet"), 58f, 14f, 24f, col, bold = true, maxW = w - 64f)
        text(OfficeHost.tr("downloads come in"), 58f, 42f, 15f, col.copy(alpha = 0.75f), maxW = w - 64f)
        // the flap, swinging a little when something is coming in
        val moving = (data?.moving ?: 0) > 0
        val sw = if (moving) (sin(t * 5f) * 0.5f + 0.5f) * 10f else 0f
        drawRoundRect(Color(0xFF2A2833), Offset(14f, 72f + sw * 0.3f), Size(w - 28f, h - 86f), CornerRadius(4f))
        for (i in 0 until 4) drawLine(Color(0xFF3A3844), Offset(20f, 82f + i * 12f + sw * 0.3f), Offset(w - 20f, 82f + i * 12f + sw * 0.3f), 3f)
        if (moving) text("→", w - 30f, 74f, 28f, col, bold = true, align = 0.5f)
    }

    /** A numbered spot on the floor: its number in a gold ring, and the step in a word. */
    private fun DrawScope.stationPic(n: Int, w: Float, h: Float) {
        drawRoundRect(Color(0xCC0E0D12), cornerRadius = CornerRadius(h / 2))
        drawRoundRect(OfficeStyle.accent.copy(alpha = 0.75f), cornerRadius = CornerRadius(h / 2), style = Stroke(5f))
        drawCircle(OfficeStyle.accent, h * 0.36f, Offset(h / 2, h / 2))
        text("$n", h / 2, h / 2 - 34f, 58f, OfficeStyle.onAccent, bold = true, align = 0.5f)
        text(OfficeHost.tr(STEP_WORDS[n]), h + 8f, h / 2 - 27f, 44f, Color(0xFFF2EEE6), bold = true, maxW = w - h - 20f)
    }

    private fun DrawScope.onlineSign(w: Float, h: Float) {
        val n = people.count { it.online && !it.leaving }
        drawRoundRect(Color(0xFF1A1820), cornerRadius = CornerRadius(10f))
        drawCircle(OfficeStyle.good, 9f, Offset(22f, 30f))
        text(OfficeHost.tr("Online"), 40f, 14f, 26f, Color(0xFFE8E4F0), bold = true)
        text(if (n == 1) OfficeHost.tr("1 person") else "$n " + OfficeHost.tr("people"), 16f, 56f, 20f, Color(0xFF8A86A0))
    }

    private fun DrawScope.sign(w: Float, h: Float) {
        val n = data?.pending ?: 0
        text(OfficeHost.tr("Requests"), 16f, 18f, 24f, Color(0xFFD9D4E8), bold = true)
        text(if (n == 0) OfficeHost.tr("none waiting") else if (n == 1) OfficeHost.tr("1 waiting") else "$n " + OfficeHost.tr("waiting"), 16f, 56f, 20f,
            if (n > 0) Color(0xFFE8C27E) else Color(0xFF8A86A0))
        drawCircle(Color(0xFF6E62E8), 30f, Offset(w - 46f, h / 2))
        text("$n", w - 46f, h / 2 - 18f, 30f, Color.White, bold = true, align = 0.5f)
    }

    private companion object {
        /**
         * What can be tapped besides people: the two doors, the internet's hatch and the Docker rack; where each is
         * (x, z), which way its wall faces (1: the left wall, 0: the far wall) and how high its middle is.
         */
        val DOORS get() = mapOf(
            "door:internet" to Triple(-RW, HATCH_Z, 1f),
            "door:home" to Triple(1.47f, -RB, 0f),
            "door:tailscale" to Triple(2.46f, -RB, 0f),
            "rack:docker" to Triple(-10.2f, -5.7f, 0f),
            "shelf:library" to Triple(SHELF_X + 0.25f, SHELF_Z, -1f),
        )
        val HEIGHT = mapOf("door:internet" to 2.7f, "rack:docker" to 1.15f, "shelf:library" to 0.95f)
        /** How long FlareSolverr's round on its screen takes: the human check, then the puzzle. */
        const val FLARE_CYCLE = 7f
        val STEP_WORDS = listOf("", "Search", "Find", "Download", "Watch")
        /** The colours of the films' spines on the library shelf. */
        val SPINES = intArrayOf(c(0xFF3D5BD9), c(0xFFB23A48), c(0xFF2E7D5B), c(0xFFE0A33D), c(0xFF6A4FB3), c(0xFF2F8FAE), c(0xFFD06A3A), c(0xFF8A8F99), c(0xFF1F2A44))
        val IDLE_LINES = listOf("All quiet.", "Coffee, anyone?", "Nothing to do. Lovely.", "Back in a minute.", "Has anyone seen my mug?", "Ping-pong later?")
        val PING_LINES = listOf("Your serve!", "That was in!", "Best of five?")
        val GUEST_LINES = listOf("Pass the popcorn.", "No spoilers!", "This bit's OfficeStyle.good.")
        val TV_CHANNELS = intArrayOf(c(0xFF3D8BE0), c(0xFFE0A33D), c(0xFF4CB27A), c(0xFFD9534F), c(0xFF9B59B6), c(0xFF35BDEB))
        val ONLINE_LINES = listOf("What should we watch?", "Ooh, that one looks OfficeStyle.good.", "Adding it to my list.", "Just looking around.")
    }
}

private fun shadeInt(argb: Int, k: Float): Int {
    val r = ((argb shr 16 and 255) * k).toInt(); val g = ((argb shr 8 and 255) * k).toInt(); val b = ((argb and 255) * k).toInt()
    return (argb and c(0xFF000000)) or (r shl 16) or (g shl 8) or b
}

/** The room as it was last shown, so opening it again finds everyone where they were. */
internal var keptWorld: OfficeWorld? = null

/**
 * The Office drawn and moving: [data] as it is now, [selected] the app picked (the camera follows it), [onPick]
 * a tap on someone (null: on nobody). A drag turns the room. A slow device draws it plainer and less often.
 */
@Composable
fun OfficeView(data: OfficeData, selected: String?, pickTick: Int, onPick: (String?) -> Unit, modifier: Modifier = Modifier,
               remoteZoom: Pair<Int, Float> = 0 to 1f, slow: Boolean = false, active: Boolean = true) {
    // the same room every time it's opened while the app runs: everyone stays where they were
    val world = remember { keptWorld ?: OfficeWorld().also { keptWorld = it } }
    // the TV remote's zoom (up and down in the room), about the middle of the room's view; 0 goes back to the whole room
    LaunchedEffect(remoteZoom.first) {
        if (remoteZoom.first == 0) return@LaunchedEffect
        if (remoteZoom.second == 0f) world.resetZoom() else world.zoomAtMiddle(remoteZoom.second)
    }
    SideEffect { world.data = data; world.selected = selected; world.pickTick = pickTick }
    val measurer = rememberTextMeasurer(64)
    val font = OfficeStyle.font ?: FontFamily.Default
    val density = LocalDensity.current.density
    val tick = remember { mutableLongStateOf(0L) }
    val pick by rememberUpdatedState(onPick)
    // moving only while it can be seen (the host says when it can't: another page on top, the app in the background)
    val shown by rememberUpdatedState(active)
    LaunchedEffect(slow) {
        var last = 0L
        while (true) {
            if (!shown) androidx.compose.runtime.snapshotFlow { shown }.first { it }
            androidx.compose.runtime.withFrameNanos { now ->
                if (last == 0L || now - last > 500_000_000L) last = now - 16_000_000L
                val dt = (now - last) / 1e9f
                // a slow device moves it on about 22 times a second, the rest every frame
                // (but every frame while the camera is on its way somewhere, so moves stay smooth there too)
                if (dt >= (if (slow && !world.cameraBusy) 0.045f else 0f)) { last = now; world.step(dt.coerceAtMost(0.1f)); tick.longValue = now }
            }
        }
    }
    Canvas(modifier
        .pointerInput(Unit) { detectTapGestures(onDoubleTap = { world.resetZoom(); pick(null) }) { pick(world.pick(it)) } }
        // one finger or the left button slides the room around
        .pointerInput(Unit) { detectDragGestures { change, d -> change.consume(); world.panBy(d.x, d.y) } }
        // two fingers turn the room (sliding sideways) and zoom (pinching), the right or middle button turns it, the
        // mouse wheel zooms towards the pointer
        .pointerInput(Unit) {
            // two fingers: 0 not decided yet, 1 zooming, 2 turning; and how much of each has built up while deciding
            var twoMode = 0; var twoScale = 0f; var twoAngle = 0f
            awaitPointerEventScope {
                while (true) {
                    val e = awaitPointerEvent()
                    if (e.type == androidx.compose.ui.input.pointer.PointerEventType.Scroll) {
                        val ch = e.changes.firstOrNull() ?: continue
                        val dy = ch.scrollDelta.y
                        // wheeling out with nothing zoomed scrolls the page as usual
                        if (dy != 0f && !(dy > 0f && !world.zoomedIn)) { world.zoomAt(exp(-dy * 0.18f), ch.position.x, ch.position.y); e.changes.forEach { it.consume() } }
                        continue
                    }
                    if (e.type == androidx.compose.ui.input.pointer.PointerEventType.Move && (e.buttons.isSecondaryPressed || e.buttons.isTertiaryPressed)) {
                        e.changes.firstOrNull()?.let { ch -> world.rotateAt((ch.position.x - ch.previousPosition.x) * 0.006f, world.middleX, world.middleY) }
                        e.changes.forEach { it.consume() }
                        continue
                    }
                    // two fingers, as on a map: a pinch zooms (and moves along with the fingers), a twist turns; whichever
                    // clearly starts first is the one that happens until the fingers lift, so they never fight
                    val down = e.changes.filter { it.pressed && it.previousPressed }
                    if (down.size < 2) { twoMode = 0; twoScale = 0f; twoAngle = 0f }
                    else {
                        val a = down[0]; val b = down[1]
                        val va = a.position - b.position; val vb = a.previousPosition - b.previousPosition
                        val now = va.getDistance(); val before = vb.getDistance()
                        val mid = (a.position + b.position) / 2f
                        val midBefore = (a.previousPosition + b.previousPosition) / 2f
                        if (before > 1f && now > 1f) {
                            val ls = kotlin.math.ln(now / before)
                            var da = atan2(va.y, va.x) - atan2(vb.y, vb.x)
                            if (da > PI_F) da -= 2 * PI_F
                            if (da < -PI_F) da += 2 * PI_F
                            if (twoMode == 0) {
                                twoScale += ls; twoAngle += da
                                if (abs(twoScale) > 0.09f) { twoMode = 1; world.zoomAt(exp(twoScale), mid.x, mid.y) }
                                else if (abs(twoAngle) > 0.2f) { twoMode = 2; world.rotateAt(twoAngle, mid.x, mid.y) }
                            } else if (twoMode == 1) { world.zoomAt(now / before, mid.x, mid.y); world.panBy(mid.x - midBefore.x, mid.y - midBefore.y) }
                            else world.rotateAt(da, mid.x, mid.y)
                        }
                        e.changes.forEach { it.consume() }
                    }
                }
            }
        }) {
        tick.longValue
        world.draw(this, measurer, font, density, slow)
    }
}
