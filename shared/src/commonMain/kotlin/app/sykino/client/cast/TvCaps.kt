// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.cast

import app.sykino.sys.ConcurrentMap
import kotlin.concurrent.Volatile
import app.sykino.client.Prefs
import app.sykino.json.JSONArray
import app.sykino.json.JSONObject

/**
 * What one TV can show, so every film goes to it in the best form it plays: asked of the TV by Sykino's player there
 * ([Chromecast.askCaps]), and learned from what it turned down ([couldnt], the best try it couldn't play). Kept on this
 * device per TV, by the TV's own id (its name and model when it gives none), so each TV is only found out once.
 */
data class TvCaps(
    val video: Set<String> = emptySet(),     // h264, hevc, hevc10, vp9, av1
    val audio: Set<String> = emptySet(),     // aac, ac3, eac3, mp3, opus, flac
    val hdr: Set<String> = emptySet(),       // HDR10, HLG, DOVI
    val maxHeight: Int = 1080,
    val maxFps: Int = 30,
    val channels: Int = 2,
) {
    /** Jellyfin's names for the HDR kinds this TV shows as they are (Dolby Vision with an HDR10/HLG base plays as that). */
    val ranges: String get() = buildList {
        add("SDR")
        if ("HDR10" in hdr) addAll(listOf("HDR10", "HDR10Plus", "DOVIWithHDR10", "DOVIWithHDR10Plus"))
        if ("HLG" in hdr) addAll(listOf("HLG", "DOVIWithHLG"))
        if ("DOVI" in hdr) addAll(listOf("DOVI", "DOVIWithEL", "DOVIWithELHDR10Plus"))
        add("DOVIWithSDR")
    }.distinct().joinToString("|")

    /** The picture formats it decodes, the best first (Jellyfin makes a conversion in the first one). */
    val videoCodecs: String get() = listOf("hevc", "av1", "vp9", "h264").filter { it in video }.ifEmpty { listOf("h264") }.joinToString(",")

    /** The sound formats it plays, surround first when it takes it (Dolby Digital+ goes as it is). */
    val audioCodecs: String get() = listOf("eac3", "ac3", "aac", "mp3", "opus", "flac").filter { it in audio }.ifEmpty { listOf("aac") }.joinToString(",")

    fun toJson(): JSONObject = JSONObject().put("video", JSONArray(video.toList())).put("audio", JSONArray(audio.toList()))
        .put("hdr", JSONArray(hdr.toList())).put("maxHeight", maxHeight).put("maxFps", maxFps).put("channels", channels)

    companion object {
        fun from(o: JSONObject): TvCaps? {
            fun set(k: String) = o.optJSONArray(k)?.let { a -> (0 until a.length()).map { a.optString(it) }.toSet() }.orEmpty()
            var video = set("video")
            if (video.isEmpty()) return null
            var hdr = set("hdr")
            // a screen that shows Dolby Vision shows HDR10 too, and one that shows any HDR decodes 10-bit HEVC: a TV
            // that said no to one spelling of those (or a list kept from before the TV was asked better) never sends
            // an HDR film as SDR, or as 8-bit, for that alone
            if ("DOVI" in hdr) hdr = hdr + "HDR10"
            if (hdr.isNotEmpty()) video = video + "hevc" + "hevc10"
            return TvCaps(video, set("audio"), hdr, o.optInt("maxHeight", 1080), o.optInt("maxFps", 30), o.optInt("channels", 2))
        }
    }
}

/** What each TV can do, kept on this device (see [TvCaps]). */
object TvMemory {
    @Volatile var prefs: Prefs? = null
    private val caps = ConcurrentMap<String, TvCaps>()
    private val couldnt = ConcurrentMap<String, Int>()

    /** A TV's own id: its Chromecast id when it gave one, else its name and model. */
    fun id(target: CastTarget): String =
        target.ways.firstNotNullOfOrNull { (it as? Way.Cast)?.id }?.let { "cast:$it" } ?: "tv:${target.name.lowercase()}|${target.model.orEmpty().lowercase()}"

    fun caps(id: String): TvCaps? = caps[id] ?: prefs?.getString("caps-$id", null)?.let { runCatching { TvCaps.from(JSONObject(it)) }.getOrNull() }?.also { caps[id] = it }

    fun setCaps(id: String, c: TvCaps) {
        caps[id] = c
        prefs?.putString("caps-$id", c.toJson().toString())
        // the TV's own answer replaces what was learned by trying
        couldnt.remove(id); prefs?.putString("couldnt-$id", null)
    }

    /** The best try ([CastPlan]) this TV couldn't play; its films start at the one after. */
    fun couldnt(id: String): Int? = couldnt[id] ?: prefs?.getString("couldnt-$id", null)?.toIntOrNull()?.also { couldnt[id] = it }

    fun setCouldnt(id: String, rung: Int) {
        val now = maxOf(couldnt(id) ?: -1, rung)
        couldnt[id] = now
        prefs?.putString("couldnt-$id", now.toString())
    }
}
