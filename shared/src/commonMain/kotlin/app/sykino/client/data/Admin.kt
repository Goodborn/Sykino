// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.data

import app.sykino.sys.time.*
import app.sykino.sys.urlEncode
import kotlinx.coroutines.IO
import kotlinx.datetime.DayOfWeek
import kotlin.time.Instant
import kotlinx.datetime.LocalDateTime
import app.sykino.json.JSONArray
import app.sykino.json.JSONObject

/** Server admin: who's connected, who has an account, which devices are signed in. Admins only. */
class Admin(private val api: Jellyfin) {
    data class Watching(
        val sessionId: String, val user: String, val userId: String, val device: String, val deviceId: String, val app: String,
        val film: String?, val filmId: String?, val progress: Float, val paused: Boolean, val converted: Boolean, val lastSeen: Long,
        /** Where they are and how long it is (ms), for the card's times. */
        val positionMs: Long = 0, val runtimeMs: Long = 0,
        /** "4K Dolby Vision", "1080p": the picture they get (the converted size when converting). */
        val quality: String? = null,
        /** The device says it shows messages (older apps, Sykino before this, don't). */
        val canMessage: Boolean = true,
        /** Why the server converts, in a few words ("for a slow connection"). */
        val why: String? = null,
        /** The playing film or episode, for its picture. */
        val item: Item? = null,
        /** The address the device reaches the server from (its home network, Tailscale or the internet). */
        val remote: String = "",
    )
    data class Person(
        val id: String, val name: String, val admin: Boolean, val paused: Boolean, val lastSeen: Long?, val imageTag: String?,
        val downloads: Boolean = false,
        /** When they may watch (Jellyfin's access schedule, which the server enforces); empty = any time. */
        val hours: Hours = Hours(emptyMap()),
        /** May ask for films that aren't on the server (no "sykino-off:requests" marker). */
        val requests: Boolean = true,
        /** May reach other profiles' devices (Jellyfin's "remote control of other users"), which watch party chat needs. */
        val chat: Boolean = false,
        /** Minutes a day they may watch, on all devices together (see DailyLimit); null: no limit. */
        val dailyLimit: Int? = null,
        /** Minutes given on top for today. */
        val moreToday: Int = 0,
    )
    /** One device; [ids] holds every sign-in it made (the newest first), as the same phone signed in again shows up once. */
    data class Device(val id: String, val name: String, val app: String, val user: String, val lastSeen: Long?, val ids: List<String> = listOf(id))

    // apps and containers on the server that sign in to Jellyfin like a device (Seerr looks up libraries and users),
    // not anyone's phone, TV or computer: the known ones by name, and any whose "device" is just its own app name
    // (a real client names the phone, browser or PC it runs on)
    private fun service(app: String, device: String) =
        Regex("^(jelly|over)?seerr\\b|^jellystat\\b|^(sonarr|radarr|bazarr|prowlarr|lidarr|readarr|tdarr|requestrr|wizarr|ombi)\\b", RegexOption.IGNORE_CASE).containsMatchIn(app.trim())
            || (app.isNotBlank() && app.trim().equals(device.trim(), ignoreCase = true))

    private fun time(s: String?) = s?.takeIf { it.isNotEmpty() }?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() }

    /** Everyone connected in the last 15 minutes, playing or not (our own admin session left out). */
    suspend fun connected(): List<Watching> {
        val a = api.getArr("/Sessions?activeWithinSeconds=900")
        return (0 until a.length()).map { a.getJSONObject(it) }
            .filter { it.optString("DeviceId") != api.session.deviceId && it.optString("UserName").isNotEmpty() && !service(it.optString("Client"), it.optString("DeviceName")) }
            .map { s ->
                val item = s.optJSONObject("NowPlayingItem")
                val play = s.optJSONObject("PlayState")
                val total = item?.optLong("RunTimeTicks") ?: 0L
                Watching(
                    sessionId = s.optString("Id"), user = s.optString("UserName"), userId = s.optString("UserId"),
                    device = s.optString("DeviceName"), deviceId = s.optString("DeviceId"), app = s.optString("Client"),
                    film = item?.let { i -> i.optString("SeriesName").ifEmpty { null }?.let { "$it · ${i.optString("Name")}" } ?: i.optString("Name") },
                    filmId = item?.optString("Id"),
                    progress = if (total > 0) ((play?.optLong("PositionTicks") ?: 0L).toFloat() / total).coerceIn(0f, 1f) else 0f,
                    paused = play?.optBoolean("IsPaused") ?: false,
                    converted = play?.optString("PlayMethod") == "Transcode",
                    lastSeen = time(s.optString("LastActivityDate")) ?: 0L,
                    positionMs = (play?.optLong("PositionTicks") ?: 0L) / 10_000, runtimeMs = total / 10_000,
                    quality = quality(item, s.optJSONObject("TranscodingInfo"), play?.optString("PlayMethod") == "Transcode"),
                    why = s.optJSONObject("TranscodingInfo")?.optJSONArray("TranscodeReasons")?.let { r -> (0 until r.length()).map { r.optString(it) } }?.let(::reason),
                    item = item?.let { runCatching { Item.from(it) }.getOrNull() },
                    canMessage = (s.optJSONArray("SupportedCommands") ?: s.optJSONObject("Capabilities")?.optJSONArray("SupportedCommands"))
                        ?.let { c -> (0 until c.length()).any { c.optString(it) == "DisplayMessage" } } ?: false,
                    remote = s.optString("RemoteEndPoint"),
                )
            }
            .sortedWith(compareBy({ it.film == null }, { -it.lastSeen }))
    }

    /** The picture as people know it: "4K Dolby Vision", "1080p HDR"; when converting, the size it's converted to. */
    private fun quality(item: JSONObject?, transcoding: JSONObject?, converted: Boolean): String? {
        val video = item?.optJSONArray("MediaStreams")?.let { a -> (0 until a.length()).map { a.getJSONObject(it) } }?.firstOrNull { it.optString("Type") == "Video" }
        val h = if (converted) transcoding?.optInt("Height")?.takeIf { it > 0 } ?: video?.optInt("Height") else video?.optInt("Height")
        val w = if (converted) transcoding?.optInt("Width")?.takeIf { it > 0 } ?: video?.optInt("Width") else video?.optInt("Width")
        val res = when { (w ?: 0) >= 3200 || (h ?: 0) >= 2000 -> "4K"; (w ?: 0) >= 1800 || (h ?: 0) >= 1000 -> "1080p"; (h ?: 0) >= 700 -> "720p"; (h ?: 0) > 0 -> "${h}p"; else -> null }
        val range = if (converted) null else video?.let { it.optString("VideoRangeType").ifEmpty { it.optString("VideoRange") } }?.let {
            when { it.startsWith("DOVI") -> "Dolby Vision"; it.startsWith("HDR10") || it == "HDR" -> "HDR"; it == "HLG" -> "HLG"; else -> null }
        }
        return listOfNotNull(res, range).joinToString(" ").ifEmpty { null }
    }

    /** Jellyfin's transcode reasons, as a few plain words. */
    private fun reason(r: List<String>): String? = when {
        r.any { "Bitrate" in it } -> "for a slow connection"
        r.any { it.startsWith("Video") || "VideoCodec" in it || "VideoRange" in it || "VideoProfile" in it } -> "the device can't play its picture"
        r.any { it.startsWith("Audio") } -> "for the sound"
        r.any { "Subtitle" in it } -> "for the subtitles"
        r.any { "Container" in it } -> "for the file type"
        else -> null
    }

    suspend fun people(): List<Person> {
        val a = api.getArr("/Users")
        return (0 until a.length()).map { a.getJSONObject(it) }.map { u ->
            val policy = u.optJSONObject("Policy") ?: JSONObject()
            Person(u.optString("Id"), u.optString("Name"), policy.optBoolean("IsAdministrator"), policy.optBoolean("IsDisabled"),
                time(u.optString("LastActivityDate")), u.optString("PrimaryImageTag").ifEmpty { null },
                policy.optBoolean("EnableContentDownloading"), Hours.from(policy.optJSONArray("AccessSchedules")),
                Features.marker(Features.REQUESTS) !in policy.optJSONArray("BlockedTags").strings(),
                policy.optBoolean("EnableRemoteControlOfOtherUsers"),
                DailyLimit.of(policy.optJSONArray("BlockedTags").strings()), DailyLimit.more(policy.optJSONArray("BlockedTags").strings()))
        }.sortedWith(compareBy({ it.paused }, { -(it.lastSeen ?: 0L) }))
    }

    /** What the server itself needs for Skip intro (a markers plugin) and chapter pictures. */
    data class Setup(val introMarkers: Boolean, val chapterPictures: Boolean)

    suspend fun setup(): Setup {
        val plugins = runCatching { api.getArr("/Plugins").let { a -> (0 until a.length()).map { a.getJSONObject(it).optString("Name") } } }.getOrDefault(emptyList())
        val libraries = runCatching { api.getArr("/Library/VirtualFolders").let { a -> (0 until a.length()).map { a.getJSONObject(it) } } }.getOrDefault(emptyList())
            .filter { it.optString("CollectionType") in setOf("movies", "tvshows") }
        return Setup(
            introMarkers = plugins.any { it.contains("intro", true) && it.contains("skip", true) },
            chapterPictures = libraries.isNotEmpty() && libraries.all { it.optJSONObject("LibraryOptions")?.optBoolean("EnableChapterImageExtraction") == true },
        )
    }

    /**
     * Chapter pictures on (every film and show library, made now) or off (the server stops making them).
     * Either way the server stops making seek previews (trickplay): a picture every few seconds of
     * every film is hours of work, one per chapter is minutes.
     */
    suspend fun setChapterPictures(on: Boolean) {
        val libraries = api.getArr("/Library/VirtualFolders").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }
            .filter { it.optString("CollectionType") in setOf("movies", "tvshows") }
        for (lib in libraries) {
            val options = lib.optJSONObject("LibraryOptions") ?: continue
            options.put("EnableChapterImageExtraction", on)
            options.put("ExtractChapterImagesDuringLibraryScan", on)
            options.put("EnableTrickplayImageExtraction", false)
            options.put("ExtractTrickplayImagesDuringLibraryScan", false)
            api.post("/Library/VirtualFolders/LibraryOptions", JSONObject().put("Id", lib.optString("ItemId")).put("LibraryOptions", options))
        }
        if (!on) return
        val tasks = api.getArr("/ScheduledTasks").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }
        tasks.firstOrNull { it.optString("Key") == "RefreshChapterImages" || it.optString("Name").contains("Chapter Images") }
            ?.let { api.post("/ScheduledTasks/Running/${it.optString("Id")}", JSONObject()) }
    }

    /** A library on the server: its name, films or shows ("movies", "tvshows", or something else Jellyfin has) and its folders. */
    data class Library(val name: String, val kind: String, val folders: List<String>)

    suspend fun libraries(): List<Library> = api.getArr("/Library/VirtualFolders").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }
        .map { o -> Library(o.optString("Name"), o.optString("CollectionType"),
            o.optJSONArray("Locations")?.let { l -> (0 until l.length()).map { l.getString(it) } }.orEmpty()) }
        .sortedBy { it.name.lowercase() }

    private fun enc(s: String) = urlEncode(s)

    /**
     * A new library with one folder; the server starts taking its films in straight away. It gets the
     * settings of a library already there (posters and stories from the internet, watching the folder,
     * intro skipping…), else [newLibraryOptions].
     */
    suspend fun addLibrary(name: String, kind: String, folder: String) {
        val others = runCatching { api.getArr("/Library/VirtualFolders").let { a -> (0 until a.length()).map { a.getJSONObject(it) } } }.getOrDefault(emptyList())
            .filter { it.optString("CollectionType") in setOf("movies", "tvshows") }
        val model = others.firstOrNull { it.optString("CollectionType") == kind } ?: others.firstOrNull()
        api.post("/Library/VirtualFolders?name=${enc(name)}&collectionType=$kind&paths=${enc(folder)}&refreshLibrary=true",
            JSONObject().put("LibraryOptions", newLibraryOptions(kind, model?.optJSONObject("LibraryOptions"), model?.optString("CollectionType"))))
    }

    /** One more folder in a library. */
    suspend fun addFolder(library: String, folder: String) {
        api.post("/Library/VirtualFolders/Paths?refreshLibrary=true", JSONObject().put("Name", library).put("PathInfo", JSONObject().put("Path", folder)))
    }

    /** A folder out of a library: its films leave Sykino, the files stay on the disk. */
    suspend fun removeFolder(library: String, folder: String) {
        api.delete("/Library/VirtualFolders/Paths?name=${enc(library)}&path=${enc(folder)}&refreshLibrary=true")
    }

    /** A whole library out of Sykino; the files stay on the disk. */
    suspend fun removeLibrary(library: String) {
        api.delete("/Library/VirtualFolders?name=${enc(library)}&refreshLibrary=true")
    }

    /** Looks through every folder again for films added or removed. */
    suspend fun rescan() { api.post("/Library/Refresh", JSONObject()) }

    /** Downloads for offline viewing: Jellyfin's own "Allow downloads", so the server enforces it. */
    suspend fun setDownloads(userId: String, on: Boolean) {
        api.changePolicy(userId) { it.put("EnableContentDownloading", on) }
    }

    /**
     * A new password for someone; empty means none (one-tap sign-in). Changing your own needs the
     * current one, as Jellyfin asks for it.
     */
    suspend fun setPassword(userId: String, new: String, current: String = "") {
        val path = "/Users/Password?userId=$userId"
        if (new.isEmpty()) api.post(path, JSONObject().put("ResetPassword", true))
        else api.post(path, JSONObject().put("CurrentPw", current).put("NewPw", new))
    }

    /** Removes a profile from the server, with its watch history and favourites (never the films). */
    suspend fun deleteProfile(userId: String) {
        require(userId != api.session.userId) { "An admin can't delete their own profile here" }
        api.delete("/Users/$userId")
    }

    /** Pausing blocks sign-in and streaming for that account until it's allowed again. */
    /** Their daily limit in minutes (0: none), kept with their policy so only an admin can change it. */
    suspend fun setDailyLimit(userId: String, minutes: Int) {
        api.changePolicy(userId) { p -> p.put("BlockedTags", app.sykino.json.JSONArray(DailyLimit.withLimit(p.optJSONArray("BlockedTags").strings(), minutes))) }
    }

    /** [minutes] more for them today, on top of their daily limit. */
    suspend fun giveMoreToday(userId: String, minutes: Int) {
        api.changePolicy(userId) { p -> p.put("BlockedTags", app.sykino.json.JSONArray(DailyLimit.withMore(p.optJSONArray("BlockedTags").strings(), minutes))) }
    }

    /** Minutes they watched today, all devices together; null when it can't be read. */
    suspend fun watchedToday(userId: String): Int? = runCatching { (DailyLimit.watched(api, userId) / 60).toInt() }.getOrNull()

    /** Saves when someone may watch; the server blocks them outside those hours (sign-in, browsing, starting films). */
    suspend fun setHours(userId: String, hours: Hours) {
        api.changePolicy(userId) { it.put("AccessSchedules", hours.toSchedules(userId)) }
    }

    /**
     * The server's offset from UTC right now, in minutes, read from its log (Jellyfin has no other
     * way to tell). Watching hours follow the server's clock, so a server on another time (a Docker
     * container left on UTC) would shift them. Null when it can't be read.
     */
    suspend fun serverUtcOffsetMin(): Int? = runCatching {
        val logs = api.getArr("/System/Logs").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }
        val newest = logs.filter { it.optString("Name").endsWith(".log") }.maxByOrNull { it.optString("DateModified") } ?: return null
        // just the first lines: the file can be large
        val head = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val url = api.session.serverUrl + "/System/Logs/Log?name=" + urlEncode(newest.optString("Name"))
            // only the start of the file is wanted
            api.http.send("GET", url, mapOf("Authorization" to api.authHeader(), "Range" to "bytes=0-2047")).let { r ->
                if (!r.isSuccessful) return@withContext null
                val n = minOf(r.bytes.size, 2048); if (n > 0) r.bytes.decodeToString(0, n) else null
            }
        } ?: return null
        val m = Regex("""\[\d{4}-\d\d-\d\d \d\d:\d\d:\d\d[.\d]* ([+-])(\d\d):(\d\d)\]""").find(head) ?: return null
        (if (m.groupValues[1] == "-") -1 else 1) * (m.groupValues[2].toInt() * 60 + m.groupValues[3].toInt())
    }.getOrNull()

    suspend fun setPaused(userId: String, paused: Boolean) {
        api.changePolicy(userId) { it.put("IsDisabled", paused) }
    }

    suspend fun devices(): List<Device> {
        val items = api.getObj("/Devices").optJSONArray("Items") ?: return emptyList()
        return (0 until items.length()).map { items.getJSONObject(it) }
            .filter { it.optString("Id") != api.session.deviceId && !service(it.optString("AppName"), it.optString("Name")) }
            .map { d -> Device(d.optString("Id"), d.optString("Name"), listOf(d.optString("AppName"), d.optString("AppVersion")).filter { it.isNotEmpty() }.joinToString(" "),
                d.optString("LastUserName"), time(d.optString("DateLastActivity"))) to d.optString("AppName") }
            .sortedByDescending { it.first.lastSeen ?: 0L }
            .groupBy { (d, app) -> Triple(d.name, app, d.user) }
            .map { (_, same) -> same.first().first.copy(ids = same.map { it.first.id }) }
    }

    /** Signs that device out (its sign-in stops working). */
    suspend fun signOut(deviceId: String) { api.delete("/Devices?id=${urlEncode(deviceId)}") }
    suspend fun signOut(d: Device) { d.ids.forEach { signOut(it) } }

    suspend fun stop(sessionId: String) { api.post("/Sessions/$sessionId/Playing/Stop", JSONObject()) }

    suspend fun message(sessionId: String, text: String) {
        api.post("/Sessions/$sessionId/Message", JSONObject().put("Header", "Sykino").put("Text", text).put("TimeoutMs", 8000))
    }
}

/**
 * When someone may watch: at most one stretch a day, in minutes from midnight. A stretch whose end
 * is at or before its start runs past midnight into the next morning (7pm to 1am); end 0 means
 * midnight. No days at all means any time; a day left out means not that day.
 */
data class Hours(val days: Map<DayOfWeek, Pair<Int, Int>>) {
    val anyTime get() = days.isEmpty()

    /** Jellyfin's AccessSchedules: one entry a day, a stretch past midnight split in two. */
    fun toSchedules(userId: String): JSONArray {
        val out = JSONArray()
        fun add(d: DayOfWeek, from: Int, to: Int) = out.put(JSONObject().put("DayOfWeek", d.jf()).put("StartHour", from / 60.0).put("EndHour", to / 60.0).put("UserId", userId))
        for ((d, w) in days.entries.sortedBy { it.key.ordinal }) {
            val (from, to) = w
            when {
                to == 0 || to == from && from == 0 -> add(d, from, 24 * 60)
                to > from -> add(d, from, to)
                else -> { add(d, from, 24 * 60); add(d.plus(1), 0, to) }
            }
        }
        return out
    }

    /** May they watch at this moment (in the server's time)? */
    fun allowsAt(t: LocalDateTime): Boolean {
        if (anyTime) return true
        val m = t.hour * 60 + t.minute
        val today = days[t.dayOfWeek]
        if (today != null) {
            val (from, to) = today
            if (m >= from && (to == 0 || to <= from || m < to)) return true
        }
        // last night's stretch running into this morning
        val y = days[t.dayOfWeek.minus(1)]
        return y != null && y.second in 1..y.first && m < y.second
    }

    /** When they may watch again (for "Can watch from 7pm"); null if never in the next week. */
    fun nextStart(t: LocalDateTime): LocalDateTime? = (0..7).firstNotNullOfOrNull { i ->
        val day = t.toLocalDate().plusDays(i.toLong())
        days[day.dayOfWeek]?.let { (from, _) -> day.atTime(from / 60, from % 60) }?.takeIf { it.isAfter(t) }
    }

    companion object {
        private fun DayOfWeek.jf() = getDisplayName(app.sykino.sys.NameStyle.Full, "en")

        /** Reads Jellyfin's schedule, joining a stretch split at midnight back into one. */
        fun from(a: JSONArray?): Hours {
            if (a == null || a.length() == 0) return Hours(emptyMap())
            val parts = mutableMapOf<DayOfWeek, MutableList<Pair<Int, Int>>>()
            for (i in 0 until a.length()) {
                val o = a.getJSONObject(i)
                val from = kotlin.math.round(o.optDouble("StartHour", 0.0) * 60).toInt()
                val to = kotlin.math.round(o.optDouble("EndHour", 24.0) * 60).toInt()
                val which = when (val d = o.optString("DayOfWeek")) {
                    "Everyday" -> DayOfWeek.entries
                    "Weekday" -> DayOfWeek.entries.take(5)
                    "Weekend" -> listOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY)
                    else -> runCatching { listOf(DayOfWeek.valueOf(d.uppercase())) }.getOrDefault(emptyList())
                }
                which.forEach { parts.getOrPut(it) { mutableListOf() }.add(from to to) }
            }
            // a morning piece (from midnight) that continues last night's stretch (to midnight)
            fun spill(d: DayOfWeek) = parts[d]?.firstOrNull { it.first == 0 && it.second < 24 * 60 }
                ?.takeIf { parts[d.minus(1)]?.any { p -> p.second == 24 * 60 && p.first > 0 } == true }
            val days = mutableMapOf<DayOfWeek, Pair<Int, Int>>()
            for ((d, list) in parts) {
                val own = list.filter { it != spill(d) }
                if (own.isEmpty()) continue
                val from = own.minOf { it.first }
                var to = own.maxOf { it.second }
                if (to == 24 * 60) to = spill(d.plus(1))?.second ?: 0
                days[d] = from to to
            }
            return Hours(days)
        }
    }
}

/**
 * Settings for a new library. Sent empty, Jellyfin switches everything off (no posters or stories,
 * the folder not watched), so: a library already there as the model (without its folders, and its
 * per-type rules only when it's the same kind), else posters and stories from the internet and new
 * files noticed by themselves.
 */
fun newLibraryOptions(kind: String, like: JSONObject? = null, likeKind: String? = null): JSONObject {
    val o = like?.let { JSONObject(it.toString()) } ?: JSONObject()
        .put("Enabled", true).put("EnablePhotos", true)
        .put("EnableRealtimeMonitor", true).put("EnableInternetProviders", true)
        .put("SaveLocalMetadata", false).put("AutomaticRefreshIntervalDays", 0)
        .put("SkipSubtitlesIfAudioTrackMatches", true).put("SaveSubtitlesWithMedia", true)
    o.remove("PathInfos")
    if (likeKind != kind) o.remove("TypeOptions")
    o.put("EnableAutomaticSeriesGrouping", kind == "tvshows")
    return o
}
