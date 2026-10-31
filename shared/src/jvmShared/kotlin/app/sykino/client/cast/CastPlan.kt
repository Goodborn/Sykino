// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.cast

import app.sykino.client.data.Discovery
import app.sykino.client.data.Item
import app.sykino.client.data.Jellyfin
import app.sykino.client.data.isHomeNetwork
import app.sykino.client.data.isTailscale
import app.sykino.client.data.objects
import app.sykino.client.data.originalAudioStream
import app.sykino.client.data.str
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * How a film is sent to a TV, from the best picture to the surest: each try is a little easier for the TV
 * than the one before, and when a TV can't play one (or never starts), the next is tried on its own.
 *
 * Chromecast: 0 the file itself (MP4/WebM) or the picture copied as it is in HLS, 1 H.264 in HLS (copied when
 * it already is H.264), 2 a fresh 8-bit H.264 in HLS, which every Chromecast ever made plays.
 * DLNA TVs: 0 the file itself, 1 MPEG-TS with H.264 and AAC (copied where it can), 2 the same made afresh.
 */
object CastPlan {
    const val TRIES = 3

    private val textCodecs = setOf("srt", "subrip", "ass", "ssa", "vtt", "webvtt", "mov_text", "text")

    /** Whether Jellyfin can turn this subtitle track into text the TV shows on its own (not a picture-based one). */
    fun isText(codec: String) = codec.lowercase() in textCodecs

    /**
     * The server's address as the TV can reach it: this device may use 127.0.0.1 (the PC with the server) or
     * a Tailscale address, which a TV on the home network can't open, so a home-network address of the same
     * server is picked when there is one.
     */
    suspend fun tvAddress(api: Jellyfin): String = withContext(Dispatchers.IO) {
        System.getenv("JB_CAST_SERVER")?.let { return@withContext it.trimEnd('/') }
        val s = api.session
        val here = s.serverUrl.trimEnd('/')
        fun local(u: String) = runCatching { java.net.URI(u).host }.getOrNull().let { it == "127.0.0.1" || it == "localhost" || it == "::1" || it == "[::1]" }
        if (!local(here) && !isTailscale(here)) return@withContext here
        val same = (s.addresses(s.serverId) + here).map { it.trimEnd('/') }.distinct()
            .filter { !local(it) && !isTailscale(it) }
            .sortedByDescending { isHomeNetwork(it) }
        for (a in same) if (api.status(a)?.id == s.serverId) return@withContext a
        if (local(here)) {
            val port = runCatching { java.net.URI(here).port }.getOrNull()?.takeIf { it > 0 } ?: 8096
            for (h in Discovery.homeAddresses()) {
                val u = "http://${h.ip}:$port"
                if (api.status(u)?.id == s.serverId) return@withContext u
            }
        }
        here
    }

    /** Whether a TV can't open [address] itself (this device's own, or Tailscale's): then it gets the film through a [CastRelay]. */
    fun tvCantOpen(address: String): Boolean {
        val host = runCatching { java.net.URI(address).host }.getOrNull() ?: return true
        val h = host.lowercase().trim('[', ']')
        // names only this device (or its VPN) can look up: one-word names, .local (TVs often can't look those up), home-made endings
        val privateName = !h.matches(Regex("""[0-9.]+|[0-9a-f:]+""")) &&
            ('.' !in h || listOf(".local", ".lan", ".home", ".internal", ".home.arpa", ".localdomain").any { h.endsWith(it) })
        return isTailscale(address) || h == "127.0.0.1" || h == "localhost" || h == "::1" || privateName
    }

    /**
     * The film as try [rung] for a [chromecast] (else a DLNA TV), at [startMs]. [audioIndex] / [subtitleIndex] are
     * Jellyfin stream indexes (subtitles -1 or null = off).
     */
    suspend fun media(
        api: Jellyfin, item: Item, rung: Int, chromecast: Boolean, startMs: Long,
        sourceId: String?, audioIndex: Int?, subtitleIndex: Int?, base: String,
        // a DLNA TV that plays HLS: its name for it (conversions then come as HLS, see [Dlna.hlsType])
        hlsType: String? = null,
        // every format a DLNA TV says it plays ([Dlna.formats]); empty when it didn't say
        tvFormats: Set<String> = emptySet(),
    ): CastMedia {
        val s = api.session
        val key = "ApiKey=${s.token}"
        // what the film has: its sound and subtitle tracks
        val first = JSONObject(api.post("/Items/${item.id}/PlaybackInfo?userId=${s.userId}", request(api, chromecast, 0, null, null, sourceId, 0, false)))
        val src = first.optJSONArray("MediaSources").objects().let { l -> l.firstOrNull { it.optString("Id") == sourceId } ?: l.firstOrNull() }
            ?: throw IOException("No playable file")
        val sourceObj = app.sykino.client.data.Source.from(src)
        val subs = src.optJSONArray("MediaStreams").objects().filter { it.optString("Type") == "Subtitle" }
        val sub = subs.firstOrNull { it.optInt("Index") == subtitleIndex }
        // text subtitles beside the picture on a Chromecast. A DLNA TV gets them drawn into the picture only in HLS: the
        // server stamps a drawn-in one long stream that starts partway with the wrong time for the picture (the sound
        // ends up minutes off). Without HLS a TV gets text subtitles as their own file (most TVs show those), and picture
        // subtitles (PGS) not at all.
        val text = sub != null && isText(sub.optString("Codec"))
        val sideText = chromecast && text
        val canDraw = chromecast || (hlsType != null && rung <= 1)
        val sideFile = !chromecast && text && !canDraw
        val skipped = sub != null && !chromecast && !text && !canDraw
        val burn = sub != null && !sideText && !sideFile && !skipped
        val audio = audioIndex ?: originalAudioStream(sourceObj.audio, item.origin)?.index
        // a picked sound track other than the file's first can't come from the file itself
        val firstAudio = sourceObj.audio.firstOrNull()?.index
        // a DLNA TV that lists its formats and not this file's: straight to a conversion (no waiting for it to fail),
        // and in the TV's own name for the format (strict TVs only take theirs)
        val fileType = if (chromecast || tvFormats.isEmpty()) null else names(src.optString("Container").substringBefore(',')).firstOrNull { it in tvFormats }
        val unlisted = !chromecast && tvFormats.isNotEmpty() && fileType == null
        val forceConvert = burn || unlisted || (audio != null && firstAudio != null && audio != firstAudio && rung == 0)
        // the server may convert even the first try by itself (a forced subtitle track, a person's settings): then it's
        // the proper conversion right away (HLS on a TV that takes it), never that first try's one long stream
        val serverConverts = src.str("TranscodingUrl") != null
        val effective = if ((forceConvert || serverConverts) && rung == 0) 1 else rung
        val o = if (effective == 0) first else JSONObject(api.post("/Items/${item.id}/PlaybackInfo?userId=${s.userId}",
            request(api, chromecast, effective, audio, if (burn) subtitleIndex else null, src.optString("Id"), startMs,
                // DLNA: HLS on the middle try when the TV takes it, one long stream on the last (every TV plays that)
                dlnaHls = !chromecast && hlsType != null && effective == 1)))
        val ms = o.optJSONArray("MediaSources").objects().let { l -> l.firstOrNull { it.optString("Id") == src.optString("Id") } ?: l.firstOrNull() }
            ?: throw IOException("No playable file")
        val msid = ms.optString("Id")
        val session = o.optString("PlaySessionId")
        val container = ms.optString("Container").substringBefore(',').lowercase()
        val transcodeUrl = ms.str("TranscodingUrl")
        val direct = transcodeUrl == null && ms.optBoolean("SupportsDirectPlay", true)
        val url: String
        val type: String
        var offset = 0L
        var seekable = true
        if (transcodeUrl != null) {
            // nothing picked to draw in: the server's own subtitle choice is taken out of the address (it adds a
            // "forced" track by itself, which then showed even with subtitles switched off)
            val transcode = if (burn) transcodeUrl else transcodeUrl.replace(Regex("&?Subtitle(StreamIndex|Method|Codec)=[^&]*", RegexOption.IGNORE_CASE), "")
                .replace("?&", "?")
            val hls = ".m3u8" in transcode
            val lower = transcode.lowercase()
            url = base + transcode + (if ("api_key=" in lower || "apikey=" in lower) "" else "&$key") +
                (if (!hls && startMs > 0 && "starttimeticks=" !in lower) "&StartTimeTicks=${startMs * 10_000}" else "")
            type = when {
                !hls -> ms.optString("TranscodingContainer").ifEmpty { "ts" }.let { c -> names(c).firstOrNull { it in tvFormats } ?: mime(c) }
                chromecast -> "application/x-mpegURL"
                else -> hlsType ?: "application/vnd.apple.mpegurl"
            }
            // a DLNA conversion is one long stream from the start point: jumps load it again (the TV can't seek it)
            if (!hls) { offset = startMs; seekable = false }
        } else if (direct) {
            val ext = container.ifEmpty { "mkv" }
            url = "$base/Videos/${item.id}/stream.$ext?static=true&MediaSourceId=$msid&PlaySessionId=$session&DeviceId=${s.deviceId}&$key"
            type = fileType ?: mime(ext)
        } else throw IOException("The server can't send this film to a TV")
        val srt = if (sideFile) "$base/Videos/${item.id}/$msid/Subtitles/$subtitleIndex/0/Stream.srt?$key" else null
        val tracks = if (!chromecast) emptyList() else subs.filter { isText(it.optString("Codec")) }.map {
            val idx = it.optInt("Index")
            TextTrack(idx, "$base/Videos/${item.id}/$msid/Subtitles/$idx/0/Stream.vtt?$key",
                it.str("DisplayTitle") ?: it.str("Title") ?: "Subtitles", it.str("Language"))
        }
        val image = (item.imageTags["Primary"]?.let { "$base/Items/${item.id}/Images/Primary?maxWidth=600&tag=$it" })
            ?: item.seriesId?.let { "$base/Items/$it/Images/Primary?maxWidth=600" }
        return CastMedia(
            url = url, contentType = type, title = item.title, subtitle = if (item.isEpisode) item.subtitle else item.year?.toString(),
            imageUrl = image, durationMs = item.runTimeTicks / 10_000,
            textTracks = tracks, activeText = if (sideText) subtitleIndex else null,
            offsetMs = offset, seekable = seekable,
            mediaSourceId = msid, playSessionId = session, converted = transcodeUrl != null, burnt = burn, rung = effective,
            subtitleFile = srt, subtitlesLeftOut = skipped,
        )
    }

    /** The names TVs use for a container's format, the usual one first. */
    private fun names(container: String): List<String> = when (container.lowercase()) {
        "mkv", "matroska", "webm" -> if (container.equals("webm", true)) listOf("video/webm") else listOf("video/x-matroska", "video/x-mkv", "video/mkv")
        "mp4", "m4v" -> listOf("video/mp4", "video/mpeg4", "video/x-m4v")
        "ts", "mpegts", "m2ts" -> listOf("video/mp2t", "video/vnd.dlna.mpeg-tts", "video/mpeg", "video/mpeg2")
        "avi" -> listOf("video/x-msvideo", "video/avi", "video/divx")
        "mov" -> listOf("video/quicktime")
        "wmv", "asf" -> listOf("video/x-ms-wmv", "video/x-ms-asf")
        "mpg", "mpeg" -> listOf("video/mpeg")
        else -> listOf(mime(container))
    }

    private fun mime(ext: String) = when (ext.lowercase()) {
        "mp4", "m4v" -> "video/mp4"
        "mkv", "matroska" -> "video/x-matroska"
        "webm" -> "video/webm"
        "ts", "mpegts", "m2ts" -> "video/mp2t"
        "avi" -> "video/x-msvideo"
        "mov" -> "video/quicktime"
        "wmv", "asf" -> "video/x-ms-wmv"
        "mpg", "mpeg" -> "video/mpeg"
        else -> "video/$ext"
    }

    private fun bitrate(chromecast: Boolean, rung: Int) = when {
        rung == 0 -> 200_000_000
        rung >= 2 -> 10_000_000
        chromecast -> 25_000_000
        else -> 40_000_000
    }

    /** What a TV plays, as a Jellyfin device profile for try [rung]. */
    private fun request(api: Jellyfin, chromecast: Boolean, rung: Int, audio: Int?, burnSub: Int?, sourceId: String?, startMs: Long,
                        dlnaHls: Boolean): JSONObject {
        val direct = JSONArray()
        if (rung == 0) {
            if (chromecast) direct.put(JSONObject().put("Type", "Video").put("Container", "mp4,m4v,mov,webm")
                .put("VideoCodec", "h264,hevc,vp8,vp9,av1").put("AudioCodec", "aac,mp3,opus,vorbis,flac"))
            // a DLNA TV says no in its own way if it can't, and the next try converts it
            else direct.put(JSONObject().put("Type", "Video"))
        }
        val transcode = JSONObject().put("Type", "Video").put("Context", "Streaming")
            .put("AudioCodec", if (chromecast) "aac" else "aac,ac3")// Cast players decode stereo AAC everywhere; 5.1 AAC fails on many of them
            .put("MaxAudioChannels", if (rung >= 2 || chromecast) "2" else "6")
            // pieces only at whole pictures: cutting between them is a known cause of the sound drifting from the picture
            .put("BreakOnNonKeyFrames", false)
        if (chromecast) transcode.put("Protocol", "hls").put("Container", if (rung == 0) "mp4" else "ts")
            .put("VideoCodec", if (rung == 0) "h264,hevc" else "h264").put("MinSegments", 1)
        else if (dlnaHls) transcode.put("Protocol", "hls").put("Container", "ts").put("VideoCodec", "h264").put("MinSegments", 1)
        // one long stream: its clock starts at 0 where it starts, as TVs expect (copied clocks are a known cause of sound
        // drifting after a jump)
        else transcode.put("Protocol", "http").put("Container", "ts").put("VideoCodec", "h264").put("CopyTimestamps", false)
        // subtitles are drawn into the picture only when picked for that ([burnSub]); otherwise none are (the server
        // can add a "forced" track by itself, which made it convert, and drawn-in ones break the timing of a long stream)
        val subs = JSONArray()
        for (f in listOf("srt", "subrip", "ass", "ssa", "vtt", "webvtt", "mov_text"))
            subs.put(JSONObject().put("Format", f).put("Method", if (burnSub == null) "External" else "Encode"))
        for (f in listOf("pgssub", "dvdsub", "dvbsub", "pgs", "vobsub")) subs.put(JSONObject().put("Format", f).put("Method", if (burnSub == null) "Drop" else "Encode"))
        val profile = JSONObject().put("Name", if (chromecast) "Sykino Cast" else "Sykino DLNA")
            // the file itself goes as it is; a conversion is made at a rate TVs take (a Chromecast's picture, a Wi-Fi TV)
            .put("MaxStreamingBitrate", bitrate(chromecast, rung))
            .put("DirectPlayProfiles", direct)
            .put("TranscodingProfiles", JSONArray().put(transcode))
            .put("SubtitleProfiles", subs)
            // conversions in full-quality 8-bit H.264 (not the soft "constrained baseline"); the file itself is taken as it is
            .put("CodecProfiles", if (rung == 0) JSONArray() else JSONArray().put(JSONObject().put("Type", "Video").put("Codec", "h264").put("Conditions", JSONArray()
                .put(JSONObject().put("Condition", "LessThanEqual").put("Property", "VideoBitDepth").put("Value", "8"))
                .put(JSONObject().put("Condition", "EqualsAny").put("Property", "VideoProfile").put("Value", "high|main"))
                // a conversion is at most 1080p: TVs that show 4K got the file itself on the first try
                .put(JSONObject().put("Condition", "LessThanEqual").put("Property", "Height").put("Value", "1080"))
                .apply {
                    // the last try plays on the very first Chromecasts too: 30 pictures a second, H.264 level 4.1
                    if (rung >= 2) {
                        put(JSONObject().put("Condition", "LessThanEqual").put("Property", "VideoFramerate").put("Value", "30"))
                        put(JSONObject().put("Condition", "LessThanEqual").put("Property", "VideoLevel").put("Value", "41"))
                    }
                })))
        return JSONObject()
            .put("UserId", api.session.userId)
            .put("DeviceProfile", profile)
            .put("EnableDirectPlay", rung == 0)
            .put("EnableDirectStream", rung == 0)
            .put("EnableTranscoding", true)
            .put("AllowVideoStreamCopy", rung < 2)
            .put("AllowAudioStreamCopy", rung < 2)
            .put("AutoOpenLiveStream", true)
            .put("MaxStreamingBitrate", bitrate(chromecast, rung))
            .apply { if (rung >= 1) { put("MaxHeight", 1080); put("MaxWidth", 1920) } }
            .apply { audio?.let { put("AudioStreamIndex", it) } }
            .put("SubtitleStreamIndex", burnSub ?: -1)
            .apply { sourceId?.let { put("MediaSourceId", it) } }
            // a DLNA conversion starts where the film is
            .apply { if (!chromecast && !dlnaHls && startMs > 0) put("StartTimeTicks", startMs * 10_000) }
    }
}
