// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.data

import app.sykino.sys.urlEncode
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import app.sykino.sys.AtomicCount
import kotlinx.coroutines.sync.withPermit
import app.sykino.json.JSONObject

/**
 * Blurry backdrops (admins): the big picture behind a film or show, when the server only has a small one. [find] looks
 * at every film and show; [fix] swaps in the sharpest backdrop TMDB (and Fanart.tv, when that plugin is on) offers, and
 * deletes the old ones, so every app on the server shows the sharp one. All through Jellyfin's own image calls, the
 * same ones its Edit images page uses.
 */
class Backdrops(private val api: Jellyfin) {
    /** One film or show whose sharpest backdrop is [width] wide (0: it has none). */
    data class Blurry(val id: String, val name: String, val year: Int?, val tv: Boolean, val width: Int, val count: Int) {
        init { app.sykino.client.ui.Words.keep(name) }
    }

    enum class Outcome {
        /** A sharper one was downloaded and the old ones deleted. */
        Fixed,
        /** It already had a sharp one further back: the blurry ones in front of it were deleted. */
        Tidied,
        /** Nothing sharper anywhere: left as it is. */
        NoBetter,
        /** The server refused or didn't answer: left as it is. */
        Failed,
    }

    private data class Picture(val index: Int, val width: Int)

    /** The backdrops the server has for [id], in order (the first is the one apps show). Null when it couldn't say. */
    private suspend fun pictures(id: String): List<Picture>? = runCatching {
        api.getArr("/Items/$id/Images").objects().filter { it.optString("ImageType") == "Backdrop" }
            .map { Picture(it.optInt("ImageIndex", 0), it.optInt("Width", 0)) }.sortedBy { it.index }
    }.getOrNull()

    /**
     * Every film and show whose shown backdrop is under [SHARP] wide, or that has none, blurriest first. [progress]
     * gets (looked at, of how many). A picture whose size the server never measured (0) is left alone: it may be fine.
     */
    suspend fun find(progress: (Int, Int) -> Unit = { _, _ -> }): List<Blurry> = coroutineScope {
        val items = api.getObj("/Items?userId=${api.session.userId}&Recursive=true&IncludeItemTypes=Movie,Series" +
            "&Fields=ProductionYear&EnableImages=false&SortBy=SortName").optJSONArray("Items").objects()
        val gate = Semaphore(6)
        val done = AtomicCount()
        progress(0, items.size)
        items.map { o ->
            async {
                gate.withPermit {
                    val pics = pictures(o.optString("Id"))
                    progress(done.incrementAndGet(), items.size)
                    val first = pics?.firstOrNull()
                    when {
                        pics == null -> null
                        first == null -> Blurry(o.optString("Id"), o.optString("Name"), o.optInt("ProductionYear").takeIf { it > 0 }, o.optString("Type") == "Series", 0, 0)
                        first.width in 1 until SHARP -> Blurry(o.optString("Id"), o.optString("Name"), o.optInt("ProductionYear").takeIf { it > 0 },
                            o.optString("Type") == "Series", pics.maxOf { it.width }, pics.size)
                        else -> null
                    }
                }
            }
        }.awaitAll().filterNotNull().sortedBy { it.width }
    }

    /**
     * Makes [b]'s backdrop sharp: when it already has a sharp one further back, the blurry ones in front of it go;
     * else the widest one TMDB or Fanart.tv offers (one without words on it first), when it's wider than what's there,
     * is downloaded and every old one is deleted, so the new one is first.
     */
    suspend fun fix(b: Blurry): Outcome {
        val before = pictures(b.id) ?: return Outcome.Failed
        val blurry = before.filter { it.width in 1 until SHARP }
        if (before.any { it.width >= SHARP }) {
            // highest first: deleting one moves the ones after it up a place
            for (p in blurry.sortedByDescending { it.index }) runCatching { api.delete("/Items/${b.id}/Images/Backdrop/${p.index}") }.getOrElse { return Outcome.Failed }
            return Outcome.Tidied
        }
        val best = before.maxOfOrNull { it.width } ?: 0
        val offered = runCatching {
            api.getObj("/Items/${b.id}/RemoteImages?type=Backdrop&includeAllLanguages=true").optJSONArray("Images").objects()
        }.getOrElse { return Outcome.Failed }
        val pick = offered.filter { it.optInt("Width") > best && it.optString("Url").startsWith("http") }
            .sortedWith(compareByDescending<JSONObject> { it.optInt("Width") >= SHARP }
                // words on a backdrop sit under the film's own title on its page: one without any first
                .thenBy { it.optString("Language").let { l -> l.isNotBlank() && l != "null" } }
                .thenByDescending { it.optInt("Width") }
                .thenByDescending { it.optDouble("CommunityRating").takeIf { r -> !r.isNaN() } ?: 0.0 })
            .firstOrNull() ?: return Outcome.NoBetter
        val url = urlEncode(pick.optString("Url"))
        runCatching { api.post("/Items/${b.id}/RemoteImages/Download?type=Backdrop&imageUrl=$url", JSONObject()) }.getOrElse { return Outcome.Failed }
        // the new one is added after the old ones; it's there before any old one goes
        val after = pictures(b.id) ?: return Outcome.Failed
        if (after.size <= before.size) return Outcome.Failed
        // every old one goes; one that won't would stay in front of the new one, so that's said as not done
        val gone = before.sortedByDescending { it.index }.all { p -> runCatching { api.delete("/Items/${b.id}/Images/Backdrop/${p.index}") }.isSuccess }
        return if (gone) Outcome.Fixed else Outcome.Failed
    }

    companion object {
        /** A backdrop at least this wide is sharp on a TV or a PC's full screen (Full HD). */
        const val SHARP = 1920
    }
}
