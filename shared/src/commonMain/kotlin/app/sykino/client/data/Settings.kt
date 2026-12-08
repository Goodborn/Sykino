// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.data

import app.sykino.client.Prefs
import androidx.compose.runtime.mutableStateOf

/** Subtitle size limits, in percent. */
const val SUB_MIN = 50
const val SUB_MAX = 250
const val SUB_STEP = 10
/**
 * Subtitle position: above 0, lifted that many percent of the screen's height; below 0, that share of the way
 * from their usual place down to the bottom edge, for whichever subtitles are showing ([LIFT_MIN] right on it).
 */
const val LIFT_MIN = -10
const val LIFT_MAX = 40
const val LIFT_STEP = 2

/** How far down towards the bottom edge [lift] goes, 0 (the usual place, or higher) to 1 (on the edge). */
fun subDown(lift: Int): Float = if (lift >= 0) 0f else (lift.toFloat() / LIFT_MIN).coerceIn(0f, 1f)

/** The room under subtitles, as a fraction of the screen's height, when their usual room is [usual]. */
fun subRoom(usual: Float, lift: Int): Float = if (lift >= 0) (usual + lift / 100f).coerceAtMost(0.9f) else usual * (1 - subDown(lift))

/** Per-device app settings. */
class Settings(private val prefs: Prefs, private val tv: Boolean = false) {

    // a fresh phone or PC (nothing saved yet: every earlier version saves Home's order on its first start) starts
    // with the chosen look: film names on, upright posters, quality as badges, Top new releases right under
    // Continue watching. Installs already there, and TVs, keep what they have.
    init {
        if (!tv && prefs.getString("homeOrder", null) == null) {
            prefs.putBoolean("showTitles", true)
            prefs.putBoolean("tallPosters", true)
            prefs.putString("filmInfo", FilmDetails.Badges.name)
            prefs.putString("homeOrder", listOf(HomeRowKind.Resume, HomeRowKind.TopNew, HomeRowKind.Recent, HomeRowKind.Genres, HomeRowKind.Shows).joinToString(",") { it.name })
            prefs.putBoolean("recentUpDone", true)
        }
    }

    // the old Small / Normal / Large choice carries over as its nearest percent
    private val _subPercent = mutableStateOf(prefs.getInt("subPercent",
        when (prefs.getString("subSize", null)) { "Small" -> 80; "Large" -> 130; else -> 100 }).coerceIn(SUB_MIN, SUB_MAX))
    private val _subLift = mutableStateOf(prefs.getInt("subLift", 0).coerceIn(LIFT_MIN, LIFT_MAX))
    private val _subBackground = mutableStateOf(prefs.getBoolean("subBackground", false))
    private val _volumeBoost = mutableStateOf(prefs.getBoolean("volumeBoost", false))
    private val _roomShare = mutableStateOf(prefs.getBoolean("roomShare", true))
    // a new key: everyone starts on Tags, whatever the old Card/Badges choice was
    private val _filmDetails = mutableStateOf(runCatching { FilmDetails.valueOf(prefs.getString("filmInfo", null) ?: "") }.getOrDefault(FilmDetails.Tags))
    // a new key: everyone starts on the poster card, whatever the old look was
    private val _passthrough = mutableStateOf(prefs.getBoolean("passthrough", true))
    // animations start off on a TV (most are slow), on elsewhere, until changed in Settings
    // Beautify starts off on a TV, and on a phone truly short of memory (see DeviceClass); anyone can switch it on
    private val _performance = mutableStateOf(prefs.getBoolean("performance", tv || DeviceClass.tight))
    private val _showTitles = mutableStateOf(prefs.getBoolean("showTitles", false))
    private val _layout = mutableStateOf(runCatching { Layout.valueOf(prefs.getString("layout", "Grid")!!) }.getOrDefault(Layout.Grid))

    enum class Layout { Grid, Rows, List }

    /** Server admin's 3D Office: not now, shown here in Sykino, or in the separate Sykino Office app (the grid of apps stays either way). */
    enum class OfficeMode { Off, Inside, App }
    private val _office = mutableStateOf(runCatching { OfficeMode.valueOf(prefs.getString("officeMode", "Off")!!) }.getOrDefault(OfficeMode.Off))
    var office: OfficeMode
        get() = _office.value
        set(v) { _office.value = v; prefs.putString("officeMode", v.name) }
    /** The Office page as plain boxes (true) or the 3D room; null: the room when it's shown here, boxes when it's in Sykino Office. */
    private val _officeBoxes = mutableStateOf(prefs.getString("officeView", null)?.let { it == "boxes" })
    var officeBoxes: Boolean?
        get() = _officeBoxes.value
        set(v) { _officeBoxes.value = v; prefs.putString("officeView", if (v == true) "boxes" else "room") }
    /** How a film's page shows its picture/sound quality and the sound and subtitle pickers. */
    enum class FilmDetails(val label: String) {
        Tags("Format tags"), Lines("Lines"), Glass("Tinted glass"), Badges("Badges on the picture")
    }

    /** Where the play / skip buttons sit in the player. */
    enum class ControlsAt(val label: String, val short: String) {
        Middle("Middle of the screen", "Middle"), Left("Bottom left", "Left"), Center("Bottom middle", "Centre"), Right("Bottom right", "Right")
    }

    /** The first start's "looking for your server" was shown (it plays once, then the plain list is the way in). */
    var firstFindShown: Boolean
        get() = prefs.getBoolean("firstFindShown", false)
        set(v) = prefs.putBoolean("firstFindShown", v)

    /** Home's rows, in the order picked under Settings → Home rows. */
    enum class HomeRowKind(val label: String) {
        Resume("Continue watching"), TopNew("Top new releases"), Recent("Recently added"), Genres("Genres"), Shows("New episodes")
    }

    private val _tallPosters = mutableStateOf(prefs.getBoolean("tallPosters", false))

    /** Home's rows show upright posters instead of wide pictures. */
    var tallPosters: Boolean
        get() = _tallPosters.value
        set(v) { _tallPosters.value = v; prefs.putBoolean("tallPosters", v) }

    private val _homeOrder = mutableStateOf(readHomeOrder(prefs.getString("homeOrder", null)).let { saved ->
        // once: Recently added moves up to just under Continue watching, for orders saved before that was the way
        // (a fresh install has nothing saved to move: it starts on the default order)
        if (prefs.getBoolean("recentUpDone", false) || prefs.getString("homeOrder", null) == null) saved else {
            prefs.putBoolean("recentUpDone", true)
            val up = saved.toMutableList().apply { remove(HomeRowKind.Recent); add(indexOf(HomeRowKind.Resume) + 1, HomeRowKind.Recent) }
            prefs.putString("homeOrder", up.joinToString(",") { it.name })
            up
        }
    }.let { saved ->
        // once: Continue watching then Top new releases at the top on every device, the rest as they were
        // (changing the order under Settings → Home rows afterwards sticks)
        if (prefs.getBoolean("topTwoDone", false)) saved else {
            prefs.putBoolean("topTwoDone", true)
            val top = listOf(HomeRowKind.Resume, HomeRowKind.TopNew)
            val up = top + saved.filterNot { it in top }
            prefs.putString("homeOrder", up.joinToString(",") { it.name })
            up
        }
    })

    /** Home's rows from the top; every kind is in it once. */
    var homeOrder: List<HomeRowKind>
        get() = _homeOrder.value
        set(v) { _homeOrder.value = readHomeOrder(v.joinToString(",") { it.name }); prefs.putString("homeOrder", _homeOrder.value.joinToString(",") { it.name }) }

    private val _controlsAt = mutableStateOf(runCatching { ControlsAt.valueOf(prefs.getString("controlsAt", "Middle")!!) }.getOrDefault(ControlsAt.Middle))

    private val _viewMode = mutableStateOf(prefs.getString("viewMode", "Fill")!!)

    /** Player picture mode (Fit / Fill); Stretch and Original, gone since 2026-11, read as Fit. */
    var viewMode: String
        get() = _viewMode.value.takeIf { it == "Fit" || it == "Fill" } ?: "Fit"
        set(v) { _viewMode.value = v; prefs.putString("viewMode", v) }

    /**
     * The picture mode each kind of screen starts with: Fit on TVs and PCs (the whole picture, no
     * cropping), Fill on phones. Set once for everyone, new and existing; later changes are kept.
     */
    fun defaultViewModeOnce(tvOrPc: Boolean) {
        if (prefs.getBoolean("viewModeDefaulted", false)) return
        viewMode = if (tvOrPc) "Fit" else "Fill"
        prefs.putBoolean("viewModeDefaulted", true)
    }

    private val _skipSeconds = mutableStateOf(prefs.getInt("skipSeconds", 10))

    /** How far the skip buttons, double-tap and the remote's arrows jump. */
    var skipSeconds: Int
        get() = _skipSeconds.value
        set(v) { _skipSeconds.value = v; prefs.putInt("skipSeconds", v) }

    var controlsAt: ControlsAt
        get() = _controlsAt.value
        set(v) { _controlsAt.value = v; prefs.putString("controlsAt", v.name) }

    /** How the Movies / Shows / Search pages lay things out. */
    var browseLayout: Layout
        get() = _layout.value
        set(v) { _layout.value = v; prefs.putString("layout", v.name) }

    /** Subtitle size, in percent of the usual ([SUB_MIN] to [SUB_MAX], steps of [SUB_STEP]). */
    var subPercent: Int
        get() = _subPercent.value
        set(v) { val p = v.coerceIn(SUB_MIN, SUB_MAX); _subPercent.value = p; prefs.putInt("subPercent", p) }

    /**
     * Where subtitles sit: 0 their usual place (in the black bars when there are some), above it lifted, below it
     * lowered towards the bottom edge (see [LIFT_MIN]).
     */
    var subLift: Int
        get() = _subLift.value
        set(v) { val p = v.coerceIn(LIFT_MIN, LIFT_MAX); _subLift.value = p; prefs.putInt("subLift", p) }

    /** How much bigger than a player's own default subtitles are drawn (100 % is a touch over it, as before). */
    val subScale: Float get() = 1.1f * subPercent / 100f
    var subBackground: Boolean
        get() = _subBackground.value
        set(v) { _subBackground.value = v; prefs.putBoolean("subBackground", v) }
    /** PC player: let the volume go past 100% (up to 150%). */
    var volumeBoost: Boolean
        get() = _volumeBoost.value
        set(v) { _volumeBoost.value = v; prefs.putBoolean("volumeBoost", v) }
    val maxVolume get() = if (volumeBoost) 150 else 100
    /** Where open watch parties show on the home screen. */
    var filmDetails: FilmDetails
        get() = _filmDetails.value
        set(v) { _filmDetails.value = v; prefs.putString("filmInfo", v.name) }


    /** A message (a notification on phones) when a film this person asked for is ready to watch. */
    /** New episodes of shows they're caught up on, and new films in series they watch: told, or not. */
    /** A phone with Sykino closed looks for new episodes every this many hours (1 or 2). */

    private val _episodeAlerts = mutableStateOf(prefs.getBoolean("episodeAlerts", true))
    var episodeAlerts: Boolean
        get() = _episodeAlerts.value
        set(v) { _episodeAlerts.value = v; prefs.putBoolean("episodeAlerts", v) }

    private val _readyAlerts = mutableStateOf(prefs.getBoolean("readyAlerts", true))
    var readyAlerts: Boolean
        get() = _readyAlerts.value
        set(v) { _readyAlerts.value = v; prefs.putBoolean("readyAlerts", v) }

    /** Hide spoilers: a show's episodes not watched yet keep their picture blurred and their story hidden. */
    private val _hideSpoilers = mutableStateOf(prefs.getBoolean("hideSpoilers", true))
    var hideSpoilers: Boolean
        get() = _hideSpoilers.value
        set(v) { _hideSpoilers.value = v; prefs.putBoolean("hideSpoilers", v) }

    /** Phones: downloaded shows keep their next episodes on the phone, and watched ones go (off unless switched on). */
    private val _keepShows = mutableStateOf(prefs.getBoolean("keepShows", false))
    var keepShows: Boolean
        get() = _keepShows.value
        set(v) { _keepShows.value = v; prefs.putBoolean("keepShows", v) }

    /** How many episodes ahead [keepShows] keeps on the phone. */
    private val _keepCount = mutableStateOf(prefs.getInt("keepCount", 3).coerceIn(1, 10))
    var keepCount: Int
        get() = _keepCount.value
        set(v) { _keepCount.value = v.coerceIn(1, 10); prefs.putInt("keepCount", _keepCount.value) }

    /** [keepShows] downloads only on Wi-Fi (or another connection that isn't metered). */
    private val _keepWifiOnly = mutableStateOf(prefs.getBoolean("keepWifiOnly", true))
    var keepWifiOnly: Boolean
        get() = _keepWifiOnly.value
        set(v) { _keepWifiOnly.value = v; prefs.putBoolean("keepWifiOnly", v) }

    /** Watch party: show others which film it's on (in the party's name). */
    var roomShare: Boolean
        get() = _roomShare.value
        set(v) { _roomShare.value = v; prefs.putBoolean("roomShare", v) }

    /** Send Dolby/DTS untouched to a soundbar or receiver when the device supports it (TVs). */
    var passthrough: Boolean
        get() = _passthrough.value
        set(v) { _passthrough.value = v; prefs.putBoolean("passthrough", v) }

    /** Beautify off: nothing moves on its own and pages change at once, for slower TVs and phones. */
    var performance: Boolean
        get() = _performance.value
        set(v) { _performance.value = v; prefs.putBoolean("performance", v) }

    /**
     * Clarity: how sharp a picture the server sends. Full is the film as it is; the others are the
     * most it sends (lines tall, and the bit rate that size needs), converted when the film is bigger.
     */
    enum class Clarity(val label: String, val lines: Int, val bitrate: Int) {
        Full("Full", 0, 0), Q4K("4K", 2160, 40_000_000), Q1080("1080p", 1080, 12_000_000),
        Q720("720p", 720, 5_000_000), Q480("480p", 480, 2_500_000)
    }
    /**
     * HDR on a phone or TV: Auto plays every kind the device can; No Dolby Vision plays the HDR10 (or SDR) picture under
     * Dolby Vision, for screens that show it too dark or green; SDR only has the server convert HDR films to plain
     * pictures, for screens that wash HDR out.
     */
    enum class Picture(val label: String) { Auto("Auto"), NoDolbyVision("No Dolby Vision"), SdrOnly("SDR only") }
    private val _picture = mutableStateOf(runCatching { Picture.valueOf(prefs.getString("picture", "Auto")!!) }.getOrDefault(Picture.Auto))
    var picture: Picture
        get() = _picture.value
        set(v) { _picture.value = v; prefs.putString("picture", v.name) }

    private val _clarity = mutableStateOf(runCatching { Clarity.valueOf(prefs.getString("clarity", "Full")!!) }.getOrDefault(Clarity.Full))
    var clarity: Clarity
        get() = _clarity.value
        set(v) { _clarity.value = v; prefs.putString("clarity", v.name) }

    private val _filmPace = mutableStateOf(prefs.getBoolean("filmPace", true))
    /** Film Pace: the screen switches to the film's own frame rate (24, 25, 30, 60…), so pans glide. */
    var filmPace: Boolean
        get() = _filmPace.value
        set(v) { _filmPace.value = v; prefs.putBoolean("filmPace", v) }

    private val _hush = mutableStateOf(prefs.getBoolean("hush", false))
    /** Hush: loud scenes softened and voices lifted, for late nights and sleeping children. */
    var hush: Boolean
        get() = _hush.value
        set(v) { _hush.value = v; prefs.putBoolean("hush", v) }

    private val _language = mutableStateOf(app.sykino.client.ui.AppLanguage.of(prefs.getString("language", null) ?: app.sykino.client.ui.AppLanguage.ofDevice().code))
    /** The language of Sykino's own words (Settings → Language), the device's own one until picked. */
    var language: app.sykino.client.ui.AppLanguage
        get() = _language.value
        set(v) { _language.value = v; prefs.putString("language", v.code) }

    /** The language was picked (on the very first screen, or kept as it was by those who had Sykino before). */
    var languageChosen: Boolean
        get() = prefs.getBoolean("languageChosen", false)
        set(v) = prefs.putBoolean("languageChosen", v)

    private val _autoplay = mutableStateOf(prefs.getBoolean("autoplay", true))
    /** Autoplay: the next episode (or the next film of a collection) starts by itself when one ends. */
    var autoplay: Boolean
        get() = _autoplay.value
        set(v) { _autoplay.value = v; prefs.putBoolean("autoplay", v) }

    /** How clearly party chat shows over the film: [alpha] is how see-through its lines are (Off: only in the chat panel). */
    enum class ChatShow(val label: String, val alpha: Float) { Off("Off", 0f), Faint("Faint", 0.45f), Soft("Soft", 0.7f), Clear("Clear", 0.95f) }
    /** Which corner of the film party chat sits in. */
    enum class ChatCorner(val label: String, val top: Boolean, val left: Boolean) {
        TopLeft("Top left", true, true), TopRight("Top right", true, false), BottomLeft("Bottom left", false, true), BottomRight("Bottom right", false, false)
    }
    /** How big party chat is over the film: its width and its words, in dp and sp (a TV adds its own bit). */
    enum class ChatSize(val label: String, val width: Int, val text: Float) { Small("Small", 240, 12.5f), Medium("Medium", 320, 14.5f), Large("Large", 420, 17f) }

    private val _partyChat = mutableStateOf(prefs.getBoolean("partyChat", true))
    /** Watch party chat: the chat button in the player and lines from the others. Off: no chat at all. */
    var partyChat: Boolean
        get() = _partyChat.value
        set(v) { _partyChat.value = v; prefs.putBoolean("partyChat", v) }

    private val _chatShow = mutableStateOf(runCatching { ChatShow.valueOf(prefs.getString("chatShow", null) ?: "") }.getOrDefault(ChatShow.Soft))
    var chatShow: ChatShow
        get() = _chatShow.value
        set(v) { _chatShow.value = v; prefs.putString("chatShow", v.name) }

    private val _chatCorner = mutableStateOf(runCatching { ChatCorner.valueOf(prefs.getString("chatCorner", null) ?: "") }.getOrDefault(ChatCorner.BottomLeft))
    var chatCorner: ChatCorner
        get() = _chatCorner.value
        set(v) { _chatCorner.value = v; prefs.putString("chatCorner", v.name) }

    private val _chatSize = mutableStateOf(runCatching { ChatSize.valueOf(prefs.getString("chatSize", null) ?: "") }.getOrDefault(ChatSize.Medium))
    var chatSize: ChatSize
        get() = _chatSize.value
        set(v) { _chatSize.value = v; prefs.putString("chatSize", v.name) }

    /** Names under the posters; off = pictures only. */
    var showTitles: Boolean
        get() = _showTitles.value
        set(v) { _showTitles.value = v; prefs.putBoolean("showTitles", v) }

    private val _screensaver = mutableStateOf(prefs.getBoolean("screensaver", true))
    /** A TV: the library's films over the screen when it's been left alone for a few minutes (see Screensaver). */
    var screensaver: Boolean
        get() = _screensaver.value
        set(v) { _screensaver.value = v; prefs.putBoolean("screensaver", v) }

    private val _tvScale = mutableStateOf(prefs.getInt("tvScale", 100))
    /** A TV: everything bigger or smaller, in percent ([TV_SCALES]); 100 is the size Sykino is laid out for. */
    var tvScale: Int
        get() = _tvScale.value
        set(v) { _tvScale.value = v; prefs.putInt("tvScale", v) }

    /**
     * Every setting on the Settings page back as a fresh install has it (a TV its own way). The language stays:
     * it was picked on purpose, and a page suddenly in another language would leave someone lost.
     */
    fun resetToDefaults() {
        tvScale = 100
        hideSpoilers = true
        performance = tv || DeviceClass.tight
        readyAlerts = true
        episodeAlerts = true
        partyChat = true
        chatShow = ChatShow.Soft
        chatCorner = ChatCorner.BottomLeft
        chatSize = ChatSize.Medium
        showTitles = !tv
        tallPosters = !tv
        filmDetails = if (tv) FilmDetails.Tags else FilmDetails.Badges
        controlsAt = ControlsAt.Middle
        homeOrder = if (tv) listOf(HomeRowKind.Resume, HomeRowKind.TopNew).let { top -> top + readHomeOrder(null).filterNot { it in top } }
            else listOf(HomeRowKind.Resume, HomeRowKind.TopNew, HomeRowKind.Recent, HomeRowKind.Genres, HomeRowKind.Shows)
    }
}

/** A saved row order: the kinds it names (known ones, once each), then any it leaves out in their usual place. */
internal fun readHomeOrder(saved: String?): List<Settings.HomeRowKind> {
    val named = saved.orEmpty().split(",").mapNotNull { n -> Settings.HomeRowKind.entries.firstOrNull { it.name == n.trim() } }.distinct()
    val missing = Settings.HomeRowKind.entries.filterNot { it in named }
    // rows added later (Top rated…) come in right under Continue watching, not at the very bottom
    val at = if (named.isEmpty()) 0 else named.indexOf(Settings.HomeRowKind.Resume) + 1
    return named.take(at) + missing + named.drop(at)
}

/** Interface size on a TV: Smaller, Standard, Bigger, Biggest. */
val TV_SCALES = listOf(85, 100, 115, 130)
