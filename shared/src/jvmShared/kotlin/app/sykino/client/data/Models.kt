// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.data

import org.json.JSONArray
import org.json.JSONObject

data class ServerInfo(val id: String, val name: String, val address: String, val version: String = "", val lastUsed: Boolean = false,
                      /** False on a fresh Jellyfin whose first-time setup (in a browser) isn't finished. */
                      val setUp: Boolean = true) {
    /** Home, Docker, Virtual machine, Tailscale or Internet: where this address is. */
    val where: String get() = Discovery.whereIs(address)
}

data class Chapter(val name: String, val startMs: Long, val imageTag: String?)

private val genericChapter = Regex("""^\s*((chapter|chapitre|kapitel|capitulo|capítulo|hoofdstuk|kapitola|rozdział|ch\.?)\s*)?\d+\s*$|^\s*\d{1,2}:\d{2}(:\d{2})?(\.\d+)?\s*$""", RegexOption.IGNORE_CASE)

/** Chapters worth showing: at least two, and most of them have real names (not "Chapter 3" or "00:12:00"). */
fun List<Chapter>.meaningful(): List<Chapter> {
    if (size < 2) return emptyList()
    val named = count { it.name.isNotBlank() && !genericChapter.matches(it.name) }
    return if (named * 2 >= size) this else emptyList()
}

/** A film series: a Jellyfin collection, or films TMDB lists in the same series. */
data class Franchise(val key: String, val name: String, val films: List<Item>, val collectionId: String? = null, val posterTag: String? = null) {
    // a franchise's name is the server's, in every app language
    init { app.sykino.client.ui.Words.keep(name) }
}

/** One file of a film (a film can have several versions, e.g. 4K and 1080p). */
/** One sound or subtitle track in a file, as Jellyfin describes it. */
data class Stream(
    val index: Int, val type: String, val title: String, val language: String?, val codec: String,
    val channels: Int = 0, val layout: String? = null, val profile: String? = null, val bitrate: Long = 0,
    val isDefault: Boolean = false, val isForced: Boolean = false, val isExternal: Boolean = false,
) {
    /** "Dolby Atmos", "Dolby TrueHD", "DTS-HD MA", "AAC"… the format as people know it. */
    val format: String get() {
        val p = profile.orEmpty(); val t = title
        return when (codec.lowercase()) {
            "truehd" -> if ("atmos" in t.lowercase() || "atmos" in p.lowercase()) "Dolby Atmos" else "Dolby TrueHD"
            "eac3" -> if ("atmos" in t.lowercase() || "atmos" in p.lowercase()) "Dolby Atmos" else "Dolby Digital+"
            "ac3" -> "Dolby Digital"
            "dts" -> when { "MA" in p || "HD MA" in p -> "DTS-HD MA"; "X" in p -> "DTS:X"; "HRA" in p || "HD" in p -> "DTS-HD"; else -> "DTS" }
            "aac" -> "AAC"; "flac" -> "FLAC"; "opus" -> "Opus"; "mp3" -> "MP3"; "vorbis" -> "Vorbis"
            "subrip", "srt" -> "SRT"; "ass", "ssa" -> "ASS"; "pgssub" -> "PGS"; "dvdsub", "dvd_subtitle" -> "VobSub"; "webvtt", "vtt" -> "WebVTT"
            else -> codec.uppercase()
        }
    }
    /** "5.1", "7.1", "Stereo". */
    val channelLabel: String? get() = when (channels) { 0 -> null; 1 -> "Mono"; 2 -> "Stereo"; 6 -> "5.1"; 8 -> "7.1"; else -> "$channels ch" }
    /** "English", from the language code; null when the track doesn't say. */
    val languageName: String? get() = language?.takeIf { it.isNotBlank() && it != "und" }
        ?.let { runCatching { java.util.Locale.forLanguageTag(it).displayLanguage }.getOrNull()?.ifBlank { null } ?: it }
}

data class Source(val id: String, val name: String, val video: String?, val width: Int, val height: Int,
                  val range: String?, val fps: Double, val bitrate: Long, val size: Long = 0, val container: String = "",
                  val audio: List<Stream> = emptyList(), val subtitles: List<Stream> = emptyList(),
                  /** Jellyfin's pick for this person (their language settings); subtitles -1 = off. */
                  val defaultAudio: Int = -1, val defaultSubtitle: Int = -1,
                  /** The film's likely original languages (two-letter codes, see [originLanguages]); empty = unknown. */
                  val origin: List<String> = emptyList()) {
    val label: String
        get() {
            val res = when { width >= 3200 || height >= 1800 -> "4K"; height >= 1000 -> "1080p"; height >= 700 -> "720p"; height > 0 -> "${height}p"; else -> null }
            val hdr = range?.takeIf { it != "SDR" && it != "Unknown" }?.let { if (it.startsWith("DOVI")) "Dolby Vision" else it }
            return listOfNotNull(res, hdr, video?.uppercase()).joinToString(" · ").ifEmpty { name }
        }

    companion object {
        fun from(o: JSONObject): Source {
            val v = o.optJSONArray("MediaStreams").objects().firstOrNull { it.optString("Type") == "Video" }
            return Source(o.optString("Id"), o.optString("Name"), v?.str("Codec"), v?.optInt("Width") ?: 0, v?.optInt("Height") ?: 0,
                v?.let { it.str("VideoRangeType") ?: it.str("VideoRange") }, v?.optDouble("RealFrameRate", 0.0) ?: 0.0, o.optLong("Bitrate"),
                o.optLong("Size"), o.optString("Container").substringBefore(','),
                audio = streams(o, "Audio"), subtitles = streams(o, "Subtitle"),
                defaultAudio = o.optInt("DefaultAudioStreamIndex", -1), defaultSubtitle = o.optInt("DefaultSubtitleStreamIndex", -1))
        }

        private fun streams(o: JSONObject, type: String) = o.optJSONArray("MediaStreams").objects().filter { it.optString("Type") == type }.map {
            Stream(it.optInt("Index"), type, it.str("DisplayTitle") ?: it.str("Title") ?: "", it.str("Language"), it.optString("Codec"),
                it.optInt("Channels"), it.str("ChannelLayout"), it.str("Profile"), it.optLong("BitRate"),
                it.optBoolean("IsDefault"), it.optBoolean("IsForced"), it.optBoolean("IsExternal"))
        }
    }
}

/** Someone in the cast or crew. */
data class Person(val id: String, val name: String, val role: String?, val type: String, val imageTag: String?)

data class PublicUser(val id: String, val name: String, val hasPassword: Boolean, val imageTag: String?)

/** The fields of a Jellyfin BaseItemDto the app uses. */
data class Item(
    val id: String,
    val name: String,
    val type: String,
    val seriesId: String?,
    val seriesName: String?,
    val overview: String?,
    val year: Int?,
    val officialRating: String?,
    val runTimeTicks: Long,
    val positionTicks: Long,
    val played: Boolean,
    val indexNumber: Int?,
    val parentIndexNumber: Int?,
    val childCount: Int?,
    val imageTags: Map<String, String>,
    val backdropTags: List<String>,
    val parentBackdropItemId: String?,
    val parentBackdropTags: List<String>,
    val parentThumbItemId: String?,
    val parentThumbTag: String?,
    val parentLogoItemId: String?,
    val parentLogoTag: String?,
    val genres: List<String> = emptyList(),
    val communityRating: Double? = null,
    val seasonId: String? = null,
    val people: List<Person> = emptyList(),
    val studios: List<String> = emptyList(),
    val premiereDate: String? = null,
    val criticRating: Int? = null,
    val favorite: Boolean = false,
    /** Liked (true) or "Not interested" (false) by this profile; null when neither. Steers "Because you…" on Home. */
    val liked: Boolean? = null,
    val productionLocations: List<String> = emptyList(),
    val chapters: List<Chapter> = emptyList(),
    val sources: List<Source> = emptyList(),
    val tmdbCollection: String? = null,
    val originalTitle: String? = null,
    /** The film's or show's TMDB id, what Seerr and Radarr know it by. */
    val tmdbId: Int? = null,
    /** When it was last played (epoch ms, 0 = never). */
    val lastPlayed: Long = 0,
    /** When it came onto the server (epoch ms, 0 = not asked for). */
    val added: Long = 0,
    /** In Continue watching as the next episode of a show they're watching (not one half watched). */
    val upNext: Boolean = false,
    /** [upNext], and it came onto the server after they last watched the show: "New episode". */
    val newEpisode: Boolean = false,
    /** Where [upNext] sits in Continue watching (epoch ms): when they last watched the show, or when this episode came. */
    val upNextAt: Long = 0,
    /** The backdrop's (or, without one, the poster's) colours in a few bytes, as the server keeps them (BlurHash). */
    val backdropHash: String? = null,
    /** The poster's own colours (BlurHash), for where the poster stands in for the backdrop (an upright phone's banner). */
    val posterHash: String? = null,
) {
    val isEpisode get() = type == "Episode"
    /** Anime: tagged Anime by the server (TheTVDB / Sonarr do),
     *  or animation made in Japan (servers like TMDb only say "Animation"). */
    val isAnime: Boolean get() = genres.any { it.equals("Anime", ignoreCase = true) } ||
        (genres.any { it.equals("Animation", ignoreCase = true) } && origin.contains("ja"))
    val isFolderLike get() = type == "Series" || type == "Season" || type == "BoxSet"

    val title get() = if (isEpisode) seriesName ?: name else name

    val subtitle: String
        get() {
            if (isEpisode) {
                val se = buildString {
                    parentIndexNumber?.let { append("S$it") }
                    indexNumber?.let { append(":E$it") }
                }
                return if (se.isEmpty()) name else "$se · $name"
            }
            return listOfNotNull(
                year?.toString(),
                officialRating,
                runTimeTicks.takeIf { it > 0 }?.let { formatRuntime(it / 10_000_000) },
                childCount?.takeIf { type == "Series" && it > 0 }?.let { if (it == 1) "1 season" else "$it seasons" },
            ).joinToString("  ·  ")
        }

    val progress: Float
        get() = if (runTimeTicks > 0 && positionTicks > 0) (positionTicks.toFloat() / runTimeTicks).coerceIn(0f, 1f) else 0f

    val startSeconds get() = positionTicks / 10_000_000.0

    /** Far enough in to show "Resume". Below that, Play starts at 0:00, not at a stray saved spot. */
    val resumable get() = progress > 0.01f && !played

    /** "18 May 2001" */
    val releaseDate: String?
        get() = premiereDate?.let { formatDate(it) }

    /** The languages it was most likely made in (an episode's series knows; its own fields are empty). */
    val origin: List<String> get() = originLanguages(productionLocations, originalTitle, name)

    companion object {
        fun from(o: JSONObject): Item {
            // a film called "Up" stays "Up" in German (seasons' "Season 1" is Jellyfin's own word, so it isn't kept)
            if (o.optString("Type") != "Season") app.sykino.client.ui.Words.keep(o.optString("Name"), o.optString("SeriesName"), o.optString("Overview"))
            val ud = o.optJSONObject("UserData")
            val tags = o.optJSONObject("ImageTags")
            return Item(
                id = o.getString("Id"),
                name = o.optString("Name"),
                type = o.optString("Type"),
                seriesId = o.str("SeriesId"),
                seriesName = o.str("SeriesName"),
                overview = o.str("Overview"),
                year = o.int("ProductionYear"),
                officialRating = o.str("OfficialRating"),
                runTimeTicks = o.optLong("RunTimeTicks"),
                positionTicks = ud?.optLong("PlaybackPositionTicks") ?: 0,
                played = ud?.optBoolean("Played") ?: false,
                indexNumber = o.int("IndexNumber"),
                parentIndexNumber = o.int("ParentIndexNumber"),
                childCount = o.int("ChildCount"),
                imageTags = tags?.keys()?.asSequence()?.associateWith { tags.getString(it) } ?: emptyMap(),
                backdropTags = o.optJSONArray("BackdropImageTags").strings(),
                parentBackdropItemId = o.str("ParentBackdropItemId"),
                parentBackdropTags = o.optJSONArray("ParentBackdropImageTags").strings(),
                parentThumbItemId = o.str("ParentThumbItemId"),
                parentThumbTag = o.str("ParentThumbImageTag"),
                parentLogoItemId = o.str("ParentLogoItemId"),
                parentLogoTag = o.str("ParentLogoImageTag"),
                genres = o.optJSONArray("Genres").strings(),
                communityRating = if (o.has("CommunityRating") && !o.isNull("CommunityRating")) o.optDouble("CommunityRating") else null,
                seasonId = o.str("SeasonId"),
                people = o.optJSONArray("People").objects().map {
                    Person(it.optString("Id"), it.optString("Name"), it.str("Role"), it.optString("Type"), it.str("PrimaryImageTag"))
                },
                studios = o.optJSONArray("Studios").objects().map { it.optString("Name") },
                premiereDate = o.str("PremiereDate"),
                criticRating = o.int("CriticRating"),
                favorite = ud?.optBoolean("IsFavorite") ?: false,
                liked = ud?.takeIf { it.has("Likes") && !it.isNull("Likes") }?.optBoolean("Likes"),
                productionLocations = o.optJSONArray("ProductionLocations").strings(),
                // episodes have none in Sykino (the user's choice): their own Episodes button is enough
                chapters = if (o.optString("Type") == "Episode") emptyList() else o.optJSONArray("Chapters").objects().map {
                    Chapter(it.optString("Name"), it.optLong("StartPositionTicks") / 10_000, it.str("ImageTag"))
                },
                tmdbCollection = o.optJSONObject("ProviderIds")?.str("TmdbCollection"),
                tmdbId = o.optJSONObject("ProviderIds")?.str("Tmdb")?.toIntOrNull(),
                backdropHash = o.optJSONObject("ImageBlurHashes")?.let { h ->
                    fun first(kind: String) = h.optJSONObject(kind)?.let { k -> k.keys().asSequence().firstOrNull()?.let { k.optString(it) } }?.ifBlank { null }
                    first("Backdrop") ?: first("Primary")
                },
                posterHash = o.optJSONObject("ImageBlurHashes")?.optJSONObject("Primary")?.let { k ->
                    k.keys().asSequence().firstOrNull()?.let { k.optString(it) } }?.ifBlank { null },
                originalTitle = o.str("OriginalTitle"),
                sources = o.optJSONArray("MediaSources").objects().map(Source::from),
                lastPlayed = ud?.str("LastPlayedDate")?.let { runCatching { java.time.Instant.parse(it).toEpochMilli() }.getOrNull() } ?: 0,
                added = o.str("DateCreated")?.let { runCatching { java.time.Instant.parse(it).toEpochMilli() }.getOrNull() } ?: 0,
            ).let { it.copy(sources = it.sources.map { s -> s.copy(origin = it.origin) }) }
        }
    }
}

/** Browse/search filters. */
data class Filter(
    val genre: String? = null,
    val decade: Int? = null,          // 1990 = the 1990s; 0 = older than 1970
    val quality: Quality = Quality.Any,
    val rating: Rating = Rating.Any,
    val favorites: Boolean = false,
    val watched: Watched = Watched.Any,
    /** more genres picked besides [genre]: a film must have all of them */
    val also: List<String> = emptyList(),
    /** Anime page only: films, shows or both */
    val kind: Kind = Kind.Any,
) {
    enum class Kind(val label: String, val types: String) { Any("Movies & shows", "Movie,Series"), Movies("Movies", "Movie"), Series("Shows", "Series") }
    enum class Watched(val label: String) { Any("Watched or not"), Unwatched("Unwatched"), Watched("Watched") }
    enum class Quality(val label: String) { Any("Any quality"), UHD("4K") }
    enum class Rating(val label: String) { Any("Any age"), Kids("Kids (G–PG)"), Teens("Teens (up to PG-13)"), Adults("Adults") }
    val active get() = genre != null || decade != null || quality != Quality.Any || rating != Rating.Any || watched != Watched.Any || kind != Kind.Any
}

/** One film in Top new releases: from Seerr, and the library's own copy when the server has it. */
data class TopEntry(val find: Findable, val item: Item?)

/** [waiting]: the row is on its way (Top new releases from Seerr); its space is kept so the rows below don't jump when it comes. */
data class HomeRow(val key: String, val title: String, val items: List<Item>, val top: List<TopEntry> = emptyList(), val waiting: Boolean = false)

data class ExternalSubtitle(val url: String, val codec: String, val language: String?, val title: String)

/** What the player needs for one item: the original file, or (only if this device can't decode it) a server-converted stream. */
data class PlayInfo(
    val url: String,
    val mediaSourceId: String,
    val playSessionId: String,
    val startSeconds: Double,
    val subtitles: List<ExternalSubtitle>,
    val source: Source? = null,
    val converted: Boolean = false,
    val why: String? = null,        // why the server converts it, in a sentence or two
    val soundOnly: Boolean = false, // only the sound is converted; the picture is the original
)

fun formatRuntime(seconds: Long): String {
    val m = (seconds + 30) / 60
    // (a clip under half a minute said "0m")
    return if (m >= 60) "${m / 60}h ${m % 60}m" else if (m == 0L && seconds > 0) "<1m" else "${m}m"
}

fun formatClock(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    val h = s / 3600
    val m = (s / 60) % 60
    val sec = s % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
}

internal fun JSONObject.str(key: String): String? = if (has(key) && !isNull(key)) optString(key).ifEmpty { null } else null
internal fun JSONObject.int(key: String): Int? = if (has(key) && !isNull(key)) optInt(key) else null
internal fun JSONArray?.strings(): List<String> = if (this == null) emptyList() else (0 until length()).map { getString(it) }
internal fun JSONArray?.objects(): List<JSONObject> = if (this == null) emptyList() else (0 until length()).map { getJSONObject(it) }

/** "2001-05-18T00:00:00.0000000Z" -> "18 May 2001" */
fun formatDate(iso: String): String? = runCatching { java.time.LocalDate.parse(iso.take(10)).format(DAY_MONTH_YEAR) }.getOrNull()
private val DAY_MONTH_YEAR = java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy", java.util.Locale.ENGLISH)
