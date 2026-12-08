// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import app.sykino.sys.nowMs
import kotlinx.coroutines.launch
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import app.sykino.client.ui.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.sykino.client.data.Features
import app.sykino.client.data.formatClock
import app.sykino.client.data.Item
import app.sykino.client.data.Jellyfin
import app.sykino.client.data.Line
import app.sykino.client.data.Segment
import app.sykino.client.data.segments
import app.sykino.client.data.subtitleLines
import app.sykino.client.ui.Jb
import app.sykino.client.ui.JbIcons
import app.sykino.client.ui.JbField
import app.sykino.client.ui.LocalIsTv

const val FIND_MENU = 1003

/** The admin's feature switches for this person (Server admin → Features). */
val LocalFeatures = androidx.compose.runtime.compositionLocalOf { Features() }

/** What's known about the playing file beyond the picture: its skippable parts. */
class PlayerExtras {
    var segments by mutableStateOf<List<Segment>>(emptyList())
}

@Composable
fun rememberPlayerExtras(api: Jellyfin, item: Item, sourceId: String?): PlayerExtras {
    val extras = remember(item.id) { PlayerExtras() }
    LaunchedEffect(item.id, sourceId) {
        extras.segments = api.segments(item.id)
    }
    return extras
}

/**
 * "Skip intro" / "Skip recap" / "Skip credits" while one plays; it never skips by itself. [position] is read
 * here only, and only a change of part redraws anything: the player itself isn't built again every time the
 * film's clock ticks.
 */
@Composable
fun SkipButton(segments: List<Segment>, position: () -> Long, onSkip: (Long) -> Unit, modifier: Modifier = Modifier,
               onShown: (Long?) -> Unit = {}) {
    val at = androidx.compose.runtime.rememberUpdatedState(position)
    val now by remember(segments) {
        androidx.compose.runtime.derivedStateOf { val p = at.value(); segments.firstOrNull { p >= it.startMs && p < it.endMs - 1000 } }
    }
    // tells the player where OK on a TV remote should skip to while the button shows
    LaunchedEffect(now) { onShown(now?.endMs) }
    // keeps its words while fading out
    var shown by remember { mutableStateOf<Segment?>(null) }
    if (now != null) shown = now
    val focus = remember { FocusRequester() }
    val isTv = LocalIsTv.current
    Box(modifier) {
        AnimatedVisibility(now != null, enter = fadeIn() + slideInHorizontally { it / 4 }, exit = fadeOut()) {
            // on a TV the button takes focus, so OK skips
            LaunchedEffect(Unit) { if (isTv) runCatching { focus.requestFocus() } }
            PlayerWhiteButton("Skip ${shown?.let(::label)?.lowercase() ?: "intro"}",
                { now?.let { onSkip(it.endMs) } }, Modifier.focusRequester(focus), icon = JbIcons.forward)
        }
    }
}

/**
 * A small card on the right while an episode's credits roll (from the moment "Skip credits" shows; without credits
 * marked, the last 90 s): the next episode, and that Autoplay starts it by itself. Only with Autoplay on ([on]);
 * off, nothing shows. [onPlay] null: no "Play now" (a watch party's host moves everyone on). Closed, it stays away
 * for this episode.
 */
@Composable
fun AutoplayNote(api: Jellyfin, playing: Item, segments: List<Segment>, position: () -> Long, duration: Long, on: Boolean,
                 onPlay: ((Item) -> Unit)?, modifier: Modifier = Modifier) {
    var next by remember(playing.id) { mutableStateOf<Item?>(null) }
    var closed by remember(playing.id) { mutableStateOf(false) }
    // looked up once the episode is under way, so it never gets in the way of it starting
    LaunchedEffect(playing.id, on) {
        if (!on || !playing.isEpisode || next != null) return@LaunchedEffect
        kotlinx.coroutines.delay(10_000)
        next = runCatching { api.nextEpisode(playing) }.getOrNull()
    }
    val at = androidx.compose.runtime.rememberUpdatedState(position)
    val end = androidx.compose.runtime.rememberUpdatedState(duration)
    val credits by remember(segments) {
        androidx.compose.runtime.derivedStateOf {
            val from = segments.firstOrNull { it.type == "Outro" }?.startMs ?: (end.value - 90_000)
            end.value > 0 && at.value() >= from
        }
    }
    val n = next
    Box(modifier) {
        AnimatedVisibility(on && n != null && credits && !closed, enter = fadeIn() + slideInHorizontally { it / 3 }, exit = fadeOut()) {
            if (n != null) Row(
                Modifier.width(340.dp).clip(RoundedCornerShape(16.dp)).background(Color(0xEB0E1015))
                    .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(16.dp)).padding(10.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
            ) {
                api.wideImage(n, 360)?.let {
                    coil3.compose.AsyncImage(it, null, Modifier.width(112.dp).aspectRatio(16f / 9f).clip(RoundedCornerShape(8.dp)),
                        contentScale = androidx.compose.ui.layout.ContentScale.Crop)
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text("UP NEXT \u00b7 AUTOPLAY IS ON", fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.sp, color = Jb.accent)
                    Text(listOfNotNull(n.parentIndexNumber?.let { "S$it" }, n.indexNumber?.let { "E$it" }).joinToString(" \u00b7 ")
                        .let { if (it.isEmpty()) n.name else "$it \u00b7 ${n.name}" },
                        fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text("Starts by itself when this one ends.", fontSize = 12.sp, color = Jb.textDim)
                    Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (onPlay != null) PlayerWhiteButton("Play now", { onPlay(n) }, icon = JbIcons.play)
                        PlayerButton(JbIcons.close, "Hide", { closed = true }, size = 36.dp, iconSize = 13.dp)
                    }
                }
            }
        }
    }
}

private fun label(s: Segment) = when (s.type) { "Outro" -> "Credits"; "Recap" -> "Recap"; else -> "Intro" }

/** Type a few words of a line, pick it, and the film jumps there (from its subtitles). */
@Composable
fun FindLineDialog(api: Jellyfin, item: Item, sourceId: String?, onPick: (Long) -> Unit, onDismiss: () -> Unit, startWith: String = "") {
    var lines by remember(item.id) { mutableStateOf<List<Line>?>(null) }
    var query by remember { mutableStateOf(startWith) }
    LaunchedEffect(item.id) {
        lines = api.subtitleLines(item.id, sourceId, runCatching { java.util.Locale.getDefault().isO3Language }.getOrNull())
    }
    val words = query.lowercase().split(Regex("[^\\p{L}\\p{N}']+")).filter { it.isNotBlank() }
    val found = if (words.isEmpty()) emptyList() else lines.orEmpty().filter { l -> l.text.lowercase().let { t -> words.all { it in t } } }.take(60)
    val field = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { field.requestFocus() } }
    // fades in and drops softly into place
    val appear by app.sykino.client.ui.rememberAppear()
    Box(Modifier.fillMaxSize().graphicsLayer { alpha = appear }.background(Color.Black.copy(alpha = 0.55f)).tapToClose(onDismiss),
        contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier.padding(top = 60.dp, start = 16.dp, end = 16.dp).widthIn(max = tvDp(560.dp)).fillMaxWidth()
                .graphicsLayer { translationY = (1f - appear) * -16.dp.toPx() }.keepsFocus()
                .clip(RoundedCornerShape(18.dp)).background(playerGlass)
                .border(1.dp, playerEdge, RoundedCornerShape(18.dp))
                .swallowsTaps().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("Find a line", fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
            JbField(query, { query = it }, placeholder = "A few words someone says", modifier = Modifier.fillMaxWidth().focusRequester(field))
            when {
                // the subtitles come from the server first: say so plainly, typing can start meanwhile
                lines == null -> Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Color.White.copy(alpha = 0.06f))
                    .padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    app.sykino.client.ui.Spinner(20.dp)
                    androidx.compose.foundation.layout.Spacer(Modifier.width(12.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("Loading the subtitles…", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        Text(if (words.isEmpty()) "This takes a few seconds. You can start typing, the lines show up once they're in."
                            else "Almost there. Your lines show up in a moment.", color = Jb.textDim, fontSize = 13.sp)
                    }
                }
                words.isEmpty() && lines!!.isNotEmpty() -> Text("Subtitles ready ✓  Type a few words someone says.", color = Jb.textDim, fontSize = 14.sp)
                lines!!.isEmpty() -> Text("This film has no text subtitles to search.", color = Jb.textDim, fontSize = 14.sp)
                words.isNotEmpty() && found.isEmpty() -> Text("No line with those words.", color = Jb.textDim, fontSize = 14.sp)
            }
            if (found.isNotEmpty()) LazyColumn(Modifier.heightIn(max = 360.dp)) {
                items(found) { l ->
                    // the line the remote (or mouse) is on: lit up light champagne, plain to see from the sofa
                    val source = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
                    val focused by source.collectIsFocusedAsState()
                    val hovered by source.collectIsHoveredAsState()
                    val lit = focused || hovered
                    val bg by androidx.compose.animation.animateColorAsState(if (lit) Jb.focus else Color.Transparent,
                        androidx.compose.animation.core.tween(140), label = "row")
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(bg)
                            .clickable(interactionSource = source, indication = null) { onPick(l.startMs) }
                            .padding(horizontal = 10.dp, vertical = 9.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(formatClock(l.startMs), color = if (lit) Color(0xFF555555) else Jb.textDim, fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold, modifier = Modifier.width(64.dp))
                        Text(l.text, color = if (lit) Color(0xFF0D0D0D) else Jb.text, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
                            fontWeight = if (lit) FontWeight.Medium else null)
                    }
                }
            }
        }
    }
}

/**
 * Dropped frames per second, the last five: a film "keeps stuttering" when frames dropped in every
 * one of them (15+ in all). A device that can't keep up drops frames steadily, second after second;
 * one hiccup, or a pause to buffer on a weak network, never counts. The players also want 10+
 * seconds downloaded ahead, so a slow connection can never be mistaken for it.
 */
fun keepsStuttering(perSecond: List<Int>) = perSecond.size >= 5 && perSecond.takeLast(5).let { w -> w.all { it > 0 } && w.sum() >= 15 }

/**
 * Paused this long, the TV may have gone to its screensaver and the server dropped the idle
 * connection: playing again starts from a fresh read of the same moment.
 */
const val LONG_PAUSE_MS = 5 * 60_000L

/**
 * Pictures shown per second while the film plays, the last four: none in any of them means the
 * picture froze while the sound runs on (a decoder or screen that didn't come back from a pause).
 */
fun pictureFrozen(perSecond: List<Int>) = perSecond.size >= 4 && perSecond.takeLast(4).all { it == 0 }

/**
 * A film that fails mid-way is quietly restarted at the same moment, but at most twice in two
 * minutes ([healedAt]: when it was done before), so a film that truly can't play still says so.
 */
fun mayHealQuietly(healedAt: List<Long>, now: Long) = healedAt.count { now - it < 120_000 } < 2

/**
 * Moving on to [nextId] (the next episode, or the next film) while [playingId] played: a fresh player,
 * as if it were opened again. The same one again (a restart at the same moment) keeps its player.
 */
fun needsFreshPlayer(playingId: String?, nextId: String) = playingId != null && playingId != nextId

/**
 * The version to start [playingId] again with: the one playing now ([playingSource], unless it's the
 * phone's downloaded copy), else the one picked on the page ([picked]), which belongs to [startId] only.
 */
fun restartSource(playingSource: String?, downloaded: Boolean, picked: String?, playingId: String?, startId: String) =
    playingSource?.takeIf { !downloaded } ?: picked?.takeIf { playingId == startId }

/**
 * The sound and subtitles picked on a film's page, for the player to start with (Jellyfin stream
 * indexes; subtitle -1 = off). Taken once by the player that plays [itemId].
 */
data class StartTracks(val itemId: String, val audio: Int?, val subtitle: Int?)

var startTracks: StartTracks? = null

/** The picks for [itemId], if the film page made any; handed over once. */
fun takeStartTracks(itemId: String): StartTracks? = startTracks?.takeIf { it.itemId == itemId }?.also { startTracks = null }

/** The sound a film starts with: its original language when the file has it, else the file's own default track, else its first. */
fun originalAudio(source: app.sykino.client.data.Source?): Int? =
    source?.let { app.sykino.client.data.originalAudioStream(it.audio, it.origin)?.index }

/** What a film starts with when nothing was picked: its original sound, subtitles off. */
fun defaultTracks(itemId: String, source: app.sykino.client.data.Source?) = StartTracks(itemId, originalAudio(source), -1)

/**
 * A show's sound and subtitle languages, kept on this device when an episode is left, so the next episode starts with
 * the same ones (the same language, whichever track number it has there). Films keep nothing.
 */
object ShowTracks {
    private fun key(item: app.sykino.client.data.Item) = item.seriesId?.takeIf { item.isEpisode }?.let { "show-tracks:$it" }

    /** [item] was left with these tracks playing ([audio], [subtitle]: the player's own order, null = none or unknown). */
    fun remember(prefs: Prefs, item: app.sykino.client.data.Item, source: app.sykino.client.data.Source?, audio: Int?, subtitle: Int?) {
        val k = key(item) ?: return
        source ?: return
        val a = audio?.let { source.audio.getOrNull(it) }?.language?.takeIf { it.isNotBlank() && it != "und" } ?: return
        val subs = source.subtitles.filter { !it.isExternal } + source.subtitles.filter { it.isExternal }
        val s = subtitle?.let { subs.getOrNull(it) }
        // a subtitle that doesn't say its language can't be found again: nothing kept, the next one starts as usual
        if (s != null && s.language.isNullOrBlank()) return
        prefs.putString(k, "$a|${s?.language.orEmpty()}|${if (s?.isForced == true) "forced" else ""}")
    }

    /** What [item] starts with: the show's kept languages where this episode has them; null when nothing is kept. */
    fun start(prefs: Prefs, item: app.sykino.client.data.Item, source: app.sykino.client.data.Source?): StartTracks? {
        val k = key(item) ?: return null
        source ?: return null
        val parts = prefs.getString(k, null)?.split("|") ?: return null
        val audioLang = parts.getOrNull(0).orEmpty(); val subLang = parts.getOrNull(1).orEmpty(); val forced = parts.getOrNull(2) == "forced"
        val audio = source.audio.filter { it.language.equals(audioLang, true) }.let { l -> l.firstOrNull { it.isDefault } ?: l.firstOrNull() }?.index
            ?: originalAudio(source)
        val subtitle = if (subLang.isBlank()) -1 else source.subtitles.filter { it.language.equals(subLang, true) }
            .let { l -> l.firstOrNull { it.isForced == forced } ?: l.firstOrNull() }?.index ?: -1
        return StartTracks(item.id, audio, subtitle)
    }
}

/**
 * Where a picked stream sits among the player's own tracks: sound tracks in file order; subtitles
 * inside the file first, then the separate subtitle files in the order they were added.
 */
/** The other way round from [subtitleOrdinal]: the Jellyfin stream index of the player's [ordinal]-th subtitle track. */
fun subtitleIndexAt(source: app.sykino.client.data.Source?, ordinal: Int): Int? {
    val subs = source?.subtitles ?: return null
    if (ordinal < 0) return null
    val inFile = subs.filter { !it.isExternal }
    val external = subs.filter { it.isExternal }
    return inFile.getOrNull(ordinal)?.index ?: external.getOrNull(ordinal - inFile.size)?.index
}

/** The Jellyfin stream index of the player's [ordinal]-th sound track. */
fun audioIndexAt(source: app.sykino.client.data.Source?, ordinal: Int): Int? = source?.audio?.getOrNull(ordinal)?.index

fun audioOrdinal(source: app.sykino.client.data.Source?, index: Int) = source?.audio?.indexOfFirst { it.index == index }?.takeIf { it >= 0 }
fun subtitleOrdinal(source: app.sykino.client.data.Source?, index: Int): Int? {
    val subs = source?.subtitles ?: return null
    val inFile = subs.filter { !it.isExternal }
    val external = subs.filter { it.isExternal }
    inFile.indexOfFirst { it.index == index }.takeIf { it >= 0 }?.let { return it }
    return external.indexOfFirst { it.index == index }.takeIf { it >= 0 }?.let { inFile.size + it }
}

/**
 * Film Pace: the refresh rate to switch the screen to for a film of [fps] frames a second, from the
 * [rates] the screen offers at its current size; null when [current] already fits (or nothing does).
 * A rate fits when it's a whole multiple of the film's: 23.976 plays on 23.976, 47.952 or 119.88 Hz,
 * 25 on 50 Hz. The closest match wins (23.976 rather than 24), then the lowest such rate, which TVs
 * are made for; a nearly-there rate (24 for 23.976) only when nothing better exists.
 */
fun paceRate(current: Float, rates: List<Float>, fps: Double): Float? {
    if (fps < 10 || fps > 125) return null
    fun miss(rate: Float): Double {
        val k = kotlin.math.round(rate / fps)
        return if (k < 1) 1.0 else kotlin.math.abs(rate - k * fps) / rate
    }
    for (tolerance in listOf(0.0005, 0.002)) {
        if (miss(current) < tolerance) return null
        val fits = rates.filter { it >= 23f && miss(it) < tolerance }
        if (fits.isNotEmpty()) return fits.minWith(compareBy<Float> { miss(it) > 0.0001 }.thenBy { it })
    }
    return null
}

/**
 * The small "Slow connection? Try 720p" hint: shown once a film keeps running dry while it plays, so someone who doesn't
 * know about Clarity finds it. "Not now" puts it away until Sykino is started again (for every film, not just this one).
 */
object SlowHint {
    var dismissed by androidx.compose.runtime.mutableStateOf(false)

    /**
     * The next Clarity below what plays now, for a file [height] lines tall (0: unknown): Full on a 1080p file steps to
     * 720p, on a 4K one to 1080p. Null when it's already as low as it goes.
     */
    fun lower(now: app.sykino.client.data.Settings.Clarity, height: Int): app.sykino.client.data.Settings.Clarity? {
        val playing = when {
            now == app.sykino.client.data.Settings.Clarity.Full -> if (height > 0) height else 2160
            height > 0 -> minOf(now.lines, height)
            else -> now.lines
        }
        return app.sykino.client.data.Settings.Clarity.entries.filter { it.lines in 1 until playing }.maxByOrNull { it.lines }
    }
}

/**
 * True once playing ran dry 3 times within 3 minutes, each lasting more than a moment and not just after the start or a
 * jump ([jumpedAt], when the film was last started or moved): the connection can't keep up with this film's size.
 * Counted afresh for each [key] (the film, and its Clarity).
 */
@Composable
fun rememberRunsDry(key: Any?, stalled: Boolean, started: Boolean, jumpedAt: () -> Long): Boolean {
    val times = remember(key) { ArrayList<Long>() }
    var dry by remember(key) { androidx.compose.runtime.mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(key, stalled, started) {
        if (!stalled || !started || dry) return@LaunchedEffect
        val at = nowMs()
        if (at - jumpedAt() < 5000) return@LaunchedEffect
        // a blip that's gone within a second and a half doesn't count
        kotlinx.coroutines.delay(1500)
        times.add(at); times.removeAll { at - it > 180_000 }
        if (times.size >= 3) dry = true
    }
    return dry
}

/** The hint itself, in the players' glass: Not now, and the lower quality to switch to. */
@Composable
fun SlowConnectionHint(to: app.sykino.client.data.Settings.Clarity, onLower: () -> Unit, modifier: Modifier = Modifier) {
    androidx.compose.foundation.layout.Row(
        modifier.widthIn(max = 440.dp).clip(RoundedCornerShape(18.dp)).background(playerGlass)
            .border(1.dp, playerEdge, RoundedCornerShape(18.dp)).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(10.dp),
    ) {
        Text("Slow connection? A lower quality plays without the waits.", fontSize = 13.sp, color = Jb.text,
            modifier = Modifier.weight(1f, fill = false))
        PlayerButton(app.sykino.client.ui.JbIcons.close, "Not now", { SlowHint.dismissed = true }, label = "Not now", size = 40.dp, iconSize = 14.dp)
        PlayerWhiteButton("Play at ${to.label}", onLower)
    }
}
