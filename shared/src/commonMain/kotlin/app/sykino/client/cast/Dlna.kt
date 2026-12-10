// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.cast

import app.sykino.sys.resolveUrl
import app.sykino.sys.fmt
import app.sykino.sys.nanoTime
import app.sykino.sys.nowMs
import app.sykino.sys.sysEnv
import app.sykino.sys.webAddress
import kotlin.concurrent.Volatile
import kotlinx.coroutines.IO
import kotlinx.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import app.sykino.sys.Http

/** A TV's DLNA player, as its description file says: where to send play / pause / seek, and its volume. */
data class DlnaDevice(val location: String, val name: String, val model: String?, val host: String, val transport: String, val rendering: String?,
                      /** Its ConnectionManager: which formats it says it plays. */
                      val connection: String? = null) {
    companion object {
        /** Reads the description at [location]; null when it's not a player that takes films. */
        suspend fun read(http: Http, location: String): DlnaDevice? = runCatching {
            val xml = http.get(location).text
            // read as text: no outside files or doctypes from a device on the network
            fun String.text(tag: String) = Dlna.tag(this, tag)?.ifEmpty { null }
            val base = xml.text("URLBase") ?: location
            val services = Dlna.blocks(xml, "service")
            fun control(kind: String) = services.firstOrNull { it.text("serviceType")?.contains(":$kind:") == true }
                ?.text("controlURL")?.let { resolveUrl(base, it) }
            val device = Dlna.blocks(xml, "device", nested = true).firstOrNull() ?: return null
            val transport = control("AVTransport") ?: return null
            DlnaDevice(location, device.text("friendlyName") ?: "TV",
                listOfNotNull(device.text("manufacturer"), device.text("modelName")).joinToString(" ").ifEmpty { null },
                webAddress(location).host.orEmpty(), transport, control("RenderingControl"), control("ConnectionManager"))
        }.getOrNull()
    }
}

/**
 * A smart TV's own DLNA / UPnP player (Samsung, LG, Sony, Philips, Panasonic, Hisense… and Kodi, VLC and
 * most media boxes): the TV fetches the film from the server and plays it full screen; the phone asks it
 * how far it is once a second.
 */
class Dlna(private val device: DlnaDevice, private val http: Http = client, private val log: (String) -> Unit = {}) : Receiver {
    override val state = MutableStateFlow(RemoteState())
    private val scope = castScope(Dispatchers.IO)
    private var poll: Job? = null
    private var loadedAt = 0L
    private var seenPlaying = false
    private var lastPos = 0L
    /** The clock moved since the film was given to the TV (a TV can say PLAYING while stuck on a format it can't play). */
    private var progressed = false
    private var lastRel = -1L
    private var movedAt = 0L

    /**
     * The name this TV gives HLS (the streaming kind Chromecasts use: the TV jumps around in it by itself, and its
     * sound stays in step), when its list of formats has it; null for TVs that only take one long stream.
     */
    var hlsType: String? = null
        private set
    /** Every format the TV says it plays (lower case, e.g. "video/x-matroska"); empty when it didn't say. */
    var formats: Set<String> = emptySet()
        private set

    override suspend fun connect() = withContext(Dispatchers.IO) {
        // answers at all: its transport state
        soap(device.transport, AVT, "GetTransportInfo", "")
        device.connection?.let { cm ->
            runCatching {
                val sink = tag(soap(cm, CM, "GetProtocolInfo", "", instance = false), "Sink").orEmpty()
                val types = sink.split(',').map { it.trim().split(':') }.filter { it.size >= 3 && it[0] == "http-get" }.map { it[2] }
                formats = types.map { it.lowercase() }.toSet()
                hlsType = types.firstOrNull { t -> t.contains("mpegurl", true) || t.equals("application/x-hls", true) }
                log("dlna: ${device.name} takes HLS as ${hlsType ?: "-"}")
            }
        }
        Unit
    }

    private fun soap(url: String, service: String, action: String, args: String, instance: Boolean = true): String {
        val body = """<?xml version="1.0" encoding="utf-8"?><s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" """ +
            """s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/"><s:Body><u:$action xmlns:u="$service">""" +
            (if (instance) "<InstanceID>0</InstanceID>" else "") + """$args</u:$action></s:Body></s:Envelope>"""
        // asked from plain code too (each step waits for the TV's answer anyway), on the caller's own thread
        val r = kotlinx.coroutines.runBlocking {
            http.send("POST", url, mapOf("SOAPACTION" to "\"$service#$action\""), body.encodeToByteArray(), "text/xml; charset=\"utf-8\"")
        }
        val text = r.text
        if (!r.isSuccessful) throw IOException("TV said ${r.code} to $action: ${tag(text, "errorDescription") ?: ""}")
        return text
    }

    override suspend fun load(media: CastMedia, startMs: Long) = withContext(Dispatchers.IO) {
        poll?.cancel()
        state.value = RemoteState(durationMs = media.durationMs, volume = state.value.volume)
        runCatching { soap(device.transport, AVT, "Stop", "") }
        // DLNA.ORG_OP=01: the TV may ask for any part of the file (jumps); a conversion can only be played from its start
        val flags = if (media.seekable) "DLNA.ORG_OP=01;DLNA.ORG_CI=0;DLNA.ORG_FLAGS=01700000000000000000000000000000"
            else "DLNA.ORG_OP=00;DLNA.ORG_CI=1;DLNA.ORG_FLAGS=01700000000000000000000000000000"
        val dur = media.durationMs.takeIf { it > 0 }?.let { " duration=\"${hms(it - media.offsetMs)}.000\"" } ?: ""
        // subtitles as their own file, in the ways TVs look for them: Samsung's CaptionInfo, and a second <res> (LG, Sony…)
        val sub = media.subtitleFile?.let { u ->
            """<sec:CaptionInfoEx sec:type="srt">${esc(u)}</sec:CaptionInfoEx><sec:CaptionInfo sec:type="srt">${esc(u)}</sec:CaptionInfo>""" +
                """<res protocolInfo="http-get:*:text/srt:*">${esc(u)}</res>"""
        } ?: ""
        val didl = """<DIDL-Lite xmlns="urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/" xmlns:dc="http://purl.org/dc/elements/1.1/" """ +
            """xmlns:upnp="urn:schemas-upnp-org:metadata-1-0/upnp/" xmlns:sec="http://www.sec.co.kr/"><item id="sykino" parentID="0" restricted="1">""" +
            "<dc:title>${esc(media.title)}</dc:title><upnp:class>object.item.videoItem.movie</upnp:class>" +
            (media.imageUrl?.let { "<upnp:albumArtURI>${esc(it)}</upnp:albumArtURI>" } ?: "") +
            """<res protocolInfo="http-get:*:${media.contentType}:$flags"$dur>${esc(media.url)}</res>$sub</item></DIDL-Lite>"""
        fun set(meta: String) = soap(device.transport, AVT, "SetAVTransportURI", "<CurrentURI>${esc(media.url)}</CurrentURI><CurrentURIMetaData>${esc(meta)}</CurrentURIMetaData>")
        // strict TVs refuse details they don't know: then the plainest description, then none at all
        runCatching { set(didl) }
            .recoverCatching { set(didl.replace("http-get:*:${media.contentType}:$flags", "http-get:*:${media.contentType}:*").replace(dur, "")) }
            .recoverCatching { set("") }
            .getOrThrow()
        // some TVs say "not now" to Play while they open the film: asked again for a few seconds
        var played: Throwable? = null
        for (i in 0 until 8) {
            played = runCatching { soap(device.transport, AVT, "Play", "<Speed>1</Speed>") }.exceptionOrNull() ?: break
            if (transportState() == "PLAYING") { played = null; break }
            delay(600)
        }
        played?.let { throw it }
        loadedAt = nowMs(); seenPlaying = false; lastPos = 0
        progressed = false; lastRel = -1; movedAt = loadedAt
        val from = startMs - media.offsetMs
        // the resume point: TVs only take a jump once the film really plays (its clock moves), and some drop the first
        // one; checked, and when the TV won't jump in this stream at all it's reported, so an easier one starts there
        if (media.seekable && from > 3000) scope.launch {
            repeat(60) { if (!progressed) delay(500) }
            if (!seekChecked(from)) {
                log("dlna: the TV didn't jump to the resume point")
                state.update { it.copy(positionMs = from, at = nanoTime(), failed = it.failed ?: "The TV couldn't jump in this stream") }
            }
        }
        poll = scope.launch { while (isActive) { runCatching { refresh() }.onFailure { log("dlna: $it") }; delay(1000) } }
        Unit
    }

    /**
     * Back on [media], given to this TV before this app closed: true when the TV still plays it (or has it paused),
     * then it's followed as after [load].
     */
    suspend fun rejoin(media: CastMedia): Boolean = withContext(Dispatchers.IO) {
        val ts = transportState() ?: return@withContext false
        if (ts != "PLAYING" && ts != "PAUSED_PLAYBACK" && ts != "PAUSED" && ts != "TRANSITIONING") return@withContext false
        // what it has open: its address (or the description given with it) holds this film's play session
        val open = listOfNotNull(
            runCatching { soap(device.transport, AVT, "GetPositionInfo", "").let { tag(it, "TrackURI").orEmpty() + tag(it, "TrackMetaData").orEmpty() } }.getOrNull(),
            runCatching { soap(device.transport, AVT, "GetMediaInfo", "").let { tag(it, "CurrentURI").orEmpty() + tag(it, "CurrentURIMetaData").orEmpty() } }.getOrNull(),
        ).joinToString(" ")
        if (!(media.url in open || (media.playSessionId.isNotEmpty() && media.playSessionId in open))) return@withContext false
        poll?.cancel()
        state.value = RemoteState(durationMs = media.durationMs, volume = state.value.volume)
        loadedAt = nowMs(); seenPlaying = true; lastPos = 0
        progressed = true; lastRel = -1; movedAt = loadedAt
        poll = scope.launch { while (isActive) { runCatching { refresh() }.onFailure { log("dlna: $it") }; delay(1000) } }
        true
    }

    private fun transportState() = runCatching { tag(soap(device.transport, AVT, "GetTransportInfo", ""), "CurrentTransportState") }.getOrNull()

    private fun refresh() {
        val ts = transportState() ?: run {
            // never got going: the TV went away; playing: it plays on there, the phone just can't reach it for now
            if (!seenPlaying && nowMs() - loadedAt > 15_000) state.update { it.copy(failed = "Lost the TV") }
            else state.update { it.copy(unreachable = true) }
            return
        }
        if (state.value.unreachable) state.update { it.copy(unreachable = false) }
        val pos = soap(device.transport, AVT, "GetPositionInfo", "")
        val rel = tag(pos, "RelTime")?.let(::parseHms)
        if (sysEnv("JB_DLNA_TRACE") != null) log("dlna: $ts rel=${tag(pos, "RelTime")} abs=${tag(pos, "AbsTime")} dur=${tag(pos, "TrackDuration")}")
        val total = tag(pos, "TrackDuration")?.let(::parseHms)?.takeIf { it > 0 }
        val playing = ts == "PLAYING"
        val waiting = ts == "TRANSITIONING"
        if (playing) seenPlaying = true
        if (rel != null && rel > 0) lastPos = rel
        val nowMs = nowMs()
        if (rel != null && rel != lastRel) {
            // the first report after a jump isn't the clock moving
            if (lastRel >= 0 && playing && kotlin.math.abs(rel - lastRel) < 5000) progressed = true
            lastRel = rel; movedAt = nowMs
        }
        if (!playing) movedAt = nowMs
        // says it plays, but the clock hasn't moved for a while: it can't play this
        val stuck = playing && nowMs - movedAt > (if (progressed) 25_000 else 15_000)
        val since = nowMs - loadedAt
        val stopped = ts == "STOPPED" || ts == "NO_MEDIA_PRESENT"
        val dur = state.value.durationMs
        state.update {
            it.copy(
                positionMs = jumpingTo ?: rel ?: it.positionMs,
                durationMs = if (it.durationMs > 0) it.durationMs else total ?: 0,
                playing = playing || waiting,
                buffering = waiting || (!progressed && !stopped),
                ended = seenPlaying && stopped && dur > 0 && lastPos > dur - 90_000,
                closed = seenPlaying && stopped && !(dur > 0 && lastPos > dur - 90_000),
                // opened but never played: the TV can't play this one
                failed = if ((!seenPlaying && stopped && since > 8000) || stuck) "The TV couldn't play it" else it.failed,
                at = nanoTime(),
            )
        }
        val rc = device.rendering
        if (rc != null && (since / 1000) % 5 == 0L) runCatching {
            tag(soap(rc, RC, "GetVolume", "<Channel>Master</Channel>"), "CurrentVolume")?.toIntOrNull()?.let { v ->
                state.update { it.copy(volume = v / 100f) }
            }
        }
    }

    private fun seekNow(ms: Long) { soap(device.transport, AVT, "Seek", "<Unit>REL_TIME</Unit><Target>${hms(ms)}</Target>") }

    @Volatile private var seekGen = 0

    /**
     * Jumps to [ms] and checks the TV's clock got there (a few tries: some TVs ignore a jump while still loading). True
     * when it did, or when a newer jump took over; false when the TV won't jump in this stream.
     */
    private suspend fun seekChecked(ms: Long, tries: Int = 4): Boolean {
        val gen = ++seekGen
        repeat(tries) {
            runCatching { seekNow(ms) }
            repeat(12) {
                delay(500)
                if (gen != seekGen) return true
                val rel = runCatching { tag(soap(device.transport, AVT, "GetPositionInfo", ""), "RelTime")?.let(::parseHms) }.getOrNull()
                if (rel != null && kotlin.math.abs(rel - ms) < 6000) return true
            }
        }
        return gen != seekGen
    }

    // TVs may answer OK and do nothing: checked by asking the TV what it does now (a few seconds), so the remote
    // never shows paused while the film plays on
    override suspend fun play() = withContext(Dispatchers.IO) {
        soap(device.transport, AVT, "Play", "<Speed>1</Speed>")
        if (!becomes { it == "PLAYING" || it == "TRANSITIONING" }) throw IOException("The TV didn't play")
        state.update { it.copy(playing = true, at = nanoTime()) }; Unit
    }
    override suspend fun pause() = withContext(Dispatchers.IO) {
        soap(device.transport, AVT, "Pause", "")
        if (!becomes { it == "PAUSED_PLAYBACK" || it == "PAUSED" || it == "STOPPED" }) throw IOException("The TV didn't pause")
        state.update { it.copy(positionMs = it.positionNow(), playing = false, at = nanoTime()) }; Unit
    }
    private suspend fun becomes(ok: (String) -> Boolean): Boolean {
        var heard = false
        repeat(8) { val t = transportState(); if (t != null) heard = true; if (t?.let(ok) == true) return true; delay(400) }
        // a TV that never says what it does: taken on its word
        return !heard
    }
    override suspend fun seek(ms: Long) = withContext(Dispatchers.IO) {
        state.update { it.copy(positionMs = ms, at = nanoTime()) }
        jumpingTo = ms
        try { if (!seekChecked(ms, tries = 2)) throw IOException("The TV didn't jump") } finally { if (jumpingTo == ms) jumpingTo = null }
    }

    /** A jump on its way: the TV's clock (still the old spot) isn't shown meanwhile, so the bar doesn't snap back. */
    @Volatile private var jumpingTo: Long? = null
    override suspend fun setVolume(level: Float) = withContext(Dispatchers.IO) {
        val r = device.rendering ?: return@withContext
        soap(r, RC, "SetVolume", "<Channel>Master</Channel><DesiredVolume>${(level.coerceIn(0f, 1f) * 100).toInt()}</DesiredVolume>")
        state.update { it.copy(volume = level.coerceIn(0f, 1f)) }; Unit
    }
    override suspend fun stop() = withContext(Dispatchers.IO) { poll?.cancel(); runCatching { soap(device.transport, AVT, "Stop", "") }; Unit }
    override fun close() { scope.cancel() }

    companion object {
        const val AVT = "urn:schemas-upnp-org:service:AVTransport:1"
        const val RC = "urn:schemas-upnp-org:service:RenderingControl:1"
        const val CM = "urn:schemas-upnp-org:service:ConnectionManager:1"
        val client: Http = Http(4000, 8000)

        fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
        private fun unesc(s: String) = s.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&amp;", "&")
        /**
         * The insides of every <[name]> in [xml], whatever its namespace; [nested]: an element that holds others of its
         * own name (a device's deviceList) is taken whole, to its own closing tag.
         */
        internal fun blocks(xml: String, name: String, nested: Boolean = false): List<String> {
            val open = Regex("<(?:\\w+:)?$name(?:\\s[^>]*)?>")
            val close = Regex("</(?:\\w+:)?$name\\s*>")
            val out = mutableListOf<String>()
            var at = 0
            while (true) {
                val o = open.find(xml, at) ?: break
                var depth = 1; var from = o.range.last + 1; var end = -1
                while (depth > 0) {
                    val c = close.find(xml, from) ?: break
                    val inner = if (nested) open.find(xml, from)?.takeIf { it.range.first < c.range.first } else null
                    if (inner != null) { depth++; from = inner.range.last + 1 } else { depth--; from = c.range.last + 1; if (depth == 0) end = c.range.first }
                }
                if (end < 0) break
                out += xml.substring(o.range.last + 1, end)
                at = if (nested) from else end
            }
            return out
        }
        internal fun tag(xml: String, name: String) = Regex("<(?:\\w+:)?$name(?:\\s[^>]*)?>([^<]*)</(?:\\w+:)?$name>").find(xml)?.groupValues?.get(1)?.let(::unesc)?.trim()
        internal fun hms(ms: Long): String { val s = ms.coerceAtLeast(0) / 1000; return "%d:%02d:%02d".fmt(s / 3600, s / 60 % 60, s % 60) }
        /** "1:02:03", "01:02:03.500" or "NOT_IMPLEMENTED" (null). */
        internal fun parseHms(t: String): Long? {
            val p = t.trim().split(':')
            if (p.size != 3) return null
            val h = p[0].toLongOrNull() ?: return null; val m = p[1].toLongOrNull() ?: return null; val s = p[2].toDoubleOrNull() ?: return null
            return h * 3_600_000 + m * 60_000 + (s * 1000).toLong()
        }
    }
}
