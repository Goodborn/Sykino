// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.cast

import java.io.IOException
import java.util.concurrent.TimeUnit
import javax.xml.parsers.DocumentBuilderFactory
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
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.w3c.dom.Element

/** A TV's DLNA player, as its description file says: where to send play / pause / seek, and its volume. */
data class DlnaDevice(val location: String, val name: String, val model: String?, val host: String, val transport: String, val rendering: String?) {
    companion object {
        /** Reads the description at [location]; null when it's not a player that takes films. */
        fun read(http: OkHttpClient, location: String): DlnaDevice? = runCatching {
            val xml = http.newCall(Request.Builder().url(location).build()).execute().use { it.body.string() }
            val f = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
            // no outside files or doctypes from a device on the network
            runCatching { f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            val doc = f.newDocumentBuilder().parse(xml.byteInputStream())
            fun Element.text(tag: String) = getElementsByTagNameNS("*", tag).item(0)?.textContent?.trim()?.ifEmpty { null }
            val root = doc.documentElement
            val base = root.text("URLBase") ?: location
            val services = root.getElementsByTagNameNS("*", "service").let { l -> (0 until l.length).map { l.item(it) as Element } }
            fun control(kind: String) = services.firstOrNull { it.text("serviceType")?.contains(":$kind:") == true }
                ?.text("controlURL")?.let { java.net.URI(base).resolve(it).toString() }
            val device = root.getElementsByTagNameNS("*", "device").item(0) as? Element ?: return null
            val transport = control("AVTransport") ?: return null
            DlnaDevice(location, device.text("friendlyName") ?: "TV",
                listOfNotNull(device.text("manufacturer"), device.text("modelName")).joinToString(" ").ifEmpty { null },
                java.net.URI(location).host, transport, control("RenderingControl"))
        }.getOrNull()
    }
}

/**
 * A smart TV's own DLNA / UPnP player (Samsung, LG, Sony, Philips, Panasonic, Hisense… and Kodi, VLC and
 * most media boxes): the TV fetches the film from the server and plays it full screen; the phone asks it
 * how far it is once a second.
 */
class Dlna(private val device: DlnaDevice, private val http: OkHttpClient = client, private val log: (String) -> Unit = {}) : Receiver {
    override val state = MutableStateFlow(RemoteState())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var poll: Job? = null
    private var loadedAt = 0L
    private var seenPlaying = false
    private var lastPos = 0L
    /** The clock moved since the film was given to the TV (a TV can say PLAYING while stuck on a format it can't play). */
    private var progressed = false
    private var lastRel = -1L
    private var movedAt = 0L

    override suspend fun connect() = withContext(Dispatchers.IO) {
        // answers at all: its transport state
        soap(device.transport, AVT, "GetTransportInfo", "")
        Unit
    }

    private fun soap(url: String, service: String, action: String, args: String): String {
        val body = """<?xml version="1.0" encoding="utf-8"?><s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" """ +
            """s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/"><s:Body><u:$action xmlns:u="$service">""" +
            """<InstanceID>0</InstanceID>$args</u:$action></s:Body></s:Envelope>"""
        val req = Request.Builder().url(url)
            .header("SOAPACTION", "\"$service#$action\"")
            .post(body.toRequestBody("text/xml; charset=\"utf-8\"".toMediaType()))
            .build()
        http.newCall(req).execute().use { r ->
            val text = r.body.string()
            if (!r.isSuccessful) throw IOException("TV said ${r.code} to $action: ${tag(text, "errorDescription") ?: ""}")
            return text
        }
    }

    override suspend fun load(media: CastMedia, startMs: Long) = withContext(Dispatchers.IO) {
        poll?.cancel()
        state.value = RemoteState(durationMs = media.durationMs, volume = state.value.volume)
        runCatching { soap(device.transport, AVT, "Stop", "") }
        // DLNA.ORG_OP=01: the TV may ask for any part of the file (jumps); a conversion can only be played from its start
        val flags = if (media.seekable) "DLNA.ORG_OP=01;DLNA.ORG_CI=0;DLNA.ORG_FLAGS=01700000000000000000000000000000"
            else "DLNA.ORG_OP=00;DLNA.ORG_CI=1;DLNA.ORG_FLAGS=01700000000000000000000000000000"
        val dur = media.durationMs.takeIf { it > 0 }?.let { " duration=\"${hms(it - media.offsetMs)}.000\"" } ?: ""
        val didl = """<DIDL-Lite xmlns="urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/" xmlns:dc="http://purl.org/dc/elements/1.1/" """ +
            """xmlns:upnp="urn:schemas-upnp-org:metadata-1-0/upnp/"><item id="sykino" parentID="0" restricted="1">""" +
            "<dc:title>${esc(media.title)}</dc:title><upnp:class>object.item.videoItem.movie</upnp:class>" +
            (media.imageUrl?.let { "<upnp:albumArtURI>${esc(it)}</upnp:albumArtURI>" } ?: "") +
            """<res protocolInfo="http-get:*:${media.contentType}:$flags"$dur>${esc(media.url)}</res></item></DIDL-Lite>"""
        soap(device.transport, AVT, "SetAVTransportURI", "<CurrentURI>${esc(media.url)}</CurrentURI><CurrentURIMetaData>${esc(didl)}</CurrentURIMetaData>")
        soap(device.transport, AVT, "Play", "<Speed>1</Speed>")
        loadedAt = System.currentTimeMillis(); seenPlaying = false; lastPos = 0
        progressed = false; lastRel = -1; movedAt = loadedAt
        val from = startMs - media.offsetMs
        // TVs only take a jump once the film is open
        if (media.seekable && from > 3000) scope.launch {
            repeat(40) {
                delay(500)
                if (transportState() == "PLAYING") { runCatching { seekNow(from) }; return@launch }
            }
        }
        poll = scope.launch { while (isActive) { runCatching { refresh() }.onFailure { log("dlna: $it") }; delay(1000) } }
        Unit
    }

    private fun transportState() = runCatching { tag(soap(device.transport, AVT, "GetTransportInfo", ""), "CurrentTransportState") }.getOrNull()

    private fun refresh() {
        val ts = transportState() ?: run {
            if (System.currentTimeMillis() - loadedAt > 15_000 && !state.value.playing) state.update { it.copy(failed = "Lost the TV") }
            return
        }
        val pos = soap(device.transport, AVT, "GetPositionInfo", "")
        val rel = tag(pos, "RelTime")?.let(::parseHms)
        val total = tag(pos, "TrackDuration")?.let(::parseHms)?.takeIf { it > 0 }
        val playing = ts == "PLAYING"
        val waiting = ts == "TRANSITIONING"
        if (playing) seenPlaying = true
        if (rel != null && rel > 0) lastPos = rel
        val nowMs = System.currentTimeMillis()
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
                positionMs = rel ?: it.positionMs,
                durationMs = if (it.durationMs > 0) it.durationMs else total ?: 0,
                playing = playing || waiting,
                buffering = waiting || (!progressed && !stopped),
                ended = seenPlaying && stopped && dur > 0 && lastPos > dur - 90_000,
                closed = seenPlaying && stopped && !(dur > 0 && lastPos > dur - 90_000),
                // opened but never played: the TV can't play this one
                failed = if ((!seenPlaying && stopped && since > 8000) || stuck) "The TV couldn't play it" else it.failed,
                at = System.nanoTime(),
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

    override suspend fun play() = withContext(Dispatchers.IO) { soap(device.transport, AVT, "Play", "<Speed>1</Speed>"); state.update { it.copy(playing = true, at = System.nanoTime()) }; Unit }
    override suspend fun pause() = withContext(Dispatchers.IO) {
        soap(device.transport, AVT, "Pause", "")
        state.update { it.copy(positionMs = it.positionNow(), playing = false, at = System.nanoTime()) }; Unit
    }
    override suspend fun seek(ms: Long) = withContext(Dispatchers.IO) { seekNow(ms); state.update { it.copy(positionMs = ms, at = System.nanoTime()) }; Unit }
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
        val client: OkHttpClient = OkHttpClient.Builder().connectTimeout(4, TimeUnit.SECONDS).readTimeout(8, TimeUnit.SECONDS).build()

        fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
        private fun unesc(s: String) = s.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&amp;", "&")
        internal fun tag(xml: String, name: String) = Regex("<(?:\\w+:)?$name(?:\\s[^>]*)?>([^<]*)</(?:\\w+:)?$name>").find(xml)?.groupValues?.get(1)?.let(::unesc)?.trim()
        internal fun hms(ms: Long): String { val s = ms.coerceAtLeast(0) / 1000; return "%d:%02d:%02d".format(java.util.Locale.ROOT, s / 3600, s / 60 % 60, s % 60) }
        /** "1:02:03", "01:02:03.500" or "NOT_IMPLEMENTED" (null). */
        internal fun parseHms(t: String): Long? {
            val p = t.trim().split(':')
            if (p.size != 3) return null
            val h = p[0].toLongOrNull() ?: return null; val m = p[1].toLongOrNull() ?: return null; val s = p[2].toDoubleOrNull() ?: return null
            return h * 3_600_000 + m * 60_000 + (s * 1000).toLong()
        }
    }
}
