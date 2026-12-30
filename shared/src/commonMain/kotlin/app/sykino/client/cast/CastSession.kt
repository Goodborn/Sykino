// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.cast

import app.sykino.sys.fmt
import app.sykino.sys.nanoTime
import app.sykino.sys.nowMs
import app.sykino.sys.sysEnv
import app.sykino.sys.sysProp
import app.sykino.sys.webAddress
import kotlinx.coroutines.IO
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.sykino.client.data.Item
import app.sykino.client.data.Jellyfin
import app.sykino.client.data.PlayInfo
import app.sykino.client.data.Source
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull

/** The film playing on a TV right now, if any (one at a time). */
object Casting {
    var session by mutableStateOf<CastSession?>(null)
        internal set
    /** The phone app: shows its lock-screen controls while a film is cast, and takes them away after. */
    var onSession: ((CastSession?) -> Unit)? = null
    /** How far the skips jump (Settings), for the phone's lock screen controls. */
    var skipMs = 10_000L
    /** The person's subtitle size, height, dark box and Hush, as Sykino's player takes them (set by the app). */
    var look: () -> app.sykino.json.JSONObject? = { null }
    /** A film starts on the TV, after the one before it there in the same sitting (null: picked afresh); set by the app. */
    var onFilm: (item: Item, before: Item?) -> Unit = { _, _ -> }
    /** The server's address on this device, for the lock screen's poster. */
    var imageBase: String? = null
        private set
    var log: (String) -> Unit = { if (sysEnv("JB_DEBUG") != null || sysProp("jb.debug") != null) println("cast: $it") }

    /** Casts [item] to [target] from [startMs] (a film already cast elsewhere stops there first). */
    fun start(api: Jellyfin, target: CastTarget, item: Item, startMs: Long, sourceId: String? = null, audio: Int? = null, subtitle: Int? = null): CastSession {
        session?.end(stopTv = session?.target?.key != target.key)
        onFilm(item, null)
        val s = CastSession(api, target, item, sourceId, audio, subtitle)
        imageBase = api.session.serverUrl.trimEnd('/')
        session = s
        onSession?.invoke(s)
        s.begin(startMs)
        return s
    }

    internal fun ended(s: CastSession) {
        s.relay?.close(); s.relay = null
        if (session === s) { session = null; CastResume.clear(); onSession?.invoke(null) }
    }

    /**
     * Picks up the film this device was casting when the app last closed (an update, the system ending it), when
     * the TV still plays it: its remote and mini bar come back. Nothing when there was none or the TV moved on.
     */
    suspend fun resume(api: Jellyfin) {
        if (session == null) runCatching { CastResume.resume(api) }.onFailure { log("picking up the cast: $it") }
    }

    /** [s], a film picked up again ([resume]), is the one on the TV now. */
    internal fun picked(api: Jellyfin, s: CastSession) {
        imageBase = api.session.serverUrl.trimEnd('/')
        session = s
        onSession?.invoke(s)
    }
}

class CastSession internal constructor(
    private val api: Jellyfin,
    target: CastTarget,
    first: Item,
    private var sourceId: String?,
    audio: Int?,
    subtitle: Int?,
) {
    enum class Phase { Connecting, Pairing, Starting, Playing, Ended, Stopped, Failed }

    var item by mutableStateOf(first); private set
    var phase by mutableStateOf(Phase.Connecting); private set
    /** A line under the title: what's happening ("Trying an easier format…") or why it stopped. */
    var note by mutableStateOf<String?>(null); private set
    /** What the TV is doing, in the film's own time. */
    var remote by mutableStateOf(RemoteState()); private set
    var way by mutableStateOf<Way?>(null); private set
    var audioIndex by mutableStateOf(audio); private set
    var subtitleIndex by mutableStateOf(subtitle); private set
    /** The film's file: its sound and subtitle tracks, for the remote's menus. */
    var source by mutableStateOf<Source?>(null); private set
    /** The film's volume can be turned from the phone (Chromecast, or an app that takes it; a DLNA TV has only its own). */
    val hasVolume get() = remote.volume != null && receiver !is Dlna && (receiver as? AppRemote)?.hasVolume != false

    private val scope = castScope(Dispatchers.Main)
    private var receiver: Receiver? = null
    private var media: CastMedia? by mutableStateOf(null)
    /** The subtitles on now are pictures (DVD or Blu-ray) the server draws into the film: their size and box can't change. */
    val pictureSubs: Boolean get() = media?.burnt == true
    /** What the TV was given (tests). */
    internal val playingMedia get() = media
    private var watch: Job? = null
    private var run: Job? = null
    private var reported = false
    private var lastReport = 0L
    private val log get() = Casting.log

    val active get() = phase == Phase.Connecting || phase == Phase.Pairing || phase == Phase.Starting || phase == Phase.Playing
    /** The TV is playing it: play, pause and jumps reach it only now (a Play pressed while it still loads started the
     *  sound on its own, without the picture). */
    val ready get() = phase == Phase.Playing

    /** Sykino's own player is on the TV: subtitles that move and shift, Hush, the TV's statistics. */
    val sykinoPlayer get() = (receiver as? Chromecast)?.sykino == true
    /** Subtitle size and dark box reach the TV (Sykino's player, or Google's); moving and timing only Sykino's. */
    val hasLook get() = receiver is Chromecast
    /** Subtitles earlier (below 0) or later, for this film on the TV. */
    var subDelayMs by mutableStateOf(0L)
    /** How the film is sent, for the statistics. */
    val sent: CastStats? get() = media?.stats

    /** Sends the person's subtitle look and Hush to the TV ([Casting.look]). */
    fun applyLook() {
        val r = receiver as? Chromecast ?: return
        val look = Casting.look()?.put("delayMs", subDelayMs) ?: return
        scope.launch { r.setStyle(look) }
    }

    /** What Sykino's player on the TV is showing (null with Google's player). */
    suspend fun tvStats(): app.sykino.json.JSONObject? = (receiver as? Chromecast)?.tvStats()

    /** The film's position now (counted on while it plays). */
    fun positionNow() = remote.positionNow()

    /** The TV and its ways, best first (its Chromecast may be added at the start, see [CastFinder.withChromecast]). */
    var target by mutableStateOf(target); private set

    internal fun begin(startMs: Long) {
        run = scope.launch {
            target = CastFinder.withChromecast(target)
            runCatching { api.item(item.id) }.getOrNull()?.let { full -> source = full.sources.firstOrNull { it.id == sourceId } ?: full.sources.firstOrNull() }
            // not picked: the person's usual (Jellyfin's pick for them); -1 = picked Off
            subtitleIndex = when (val picked = subtitleIndex) { null -> source?.defaultSubtitle?.takeIf { it >= 0 }; -1 -> null; else -> picked }
            startSomewhere(startMs, fromWay = 0, fromRung = 0)
        }
    }

    /** Tries each way of reaching the TV, and each format, until one plays. */
    private suspend fun startSomewhere(startMs: Long, fromWay: Int, fromRung: Int) {
        // the server's address as the TV opens it: only Chromecast and DLNA need it (the app on a TV has its own)
        var base: String? = null
        // what the connection carries, measured while the TV is reached and its player opens (it used to wait its own
        // few seconds after that); only when a way that streams from the server is left to try
        val speed = if (target.ways.drop(fromWay).any { it is Way.Cast || it is Way.Upnp }) scope.async(Dispatchers.IO) { CastPlan.speed(api) } else null
        for ((wi, w) in target.ways.withIndex()) {
            if (wi < fromWay) continue
            // loading again on the same Chromecast (other tracks, an easier format): its connection stays, as closing
            // it makes the TV close the film for the new one too
            val same = (receiver as? Chromecast)?.takeIf { w == way && it.state.value.failed == null && !it.state.value.closed }
            way = w
            phase = Phase.Connecting
            note = null
            if (w is Way.Wake) {
                // Sykino on the TV, opened there: it plays the file itself, every format, jumps right away
                val app = runCatching { wake(w) }.onFailure { log("opening Sykino on the TV: $it") }.getOrNull() ?: continue
                val r = AppRemote(api, app.sessionId, app.deviceId, log, gotItMs = 10_000)
                if (runCatching { r.connect() }.isFailure) continue
                receiver?.let { old -> if (old !== r) runCatching { old.close() } }
                receiver = r
                phase = Phase.Starting
                note = null
                keep(Way.App(app.sessionId, app.deviceId, "Sykino", target.name), null)
                if (runCatching { r.playItem(item.id, startMs, item.runTimeTicks / 10_000, sourceId, audioIndex, subtitleIndex) }.isSuccess && waitStarted(r, 30_000)) {
                    playing(r, null); return
                }
                note = "Trying another way…"
                runCatching { r.stop() }
                continue
            }
            var r = same ?: connectTo(w) ?: continue
            receiver?.let { old -> if (old !== r) runCatching { old.close() } }
            receiver = r
            phase = Phase.Starting
            if (r is AppRemote) {
                keep(w, null)
                val ok = runCatching { r.playItem(item.id, startMs, item.runTimeTicks / 10_000, sourceId, audioIndex, subtitleIndex) }.isSuccess && waitStarted(r, 30_000)
                if (ok) { playing(r, null); return }
                note = "Trying another way…"
                runCatching { r.stop() }
                continue
            }
            // a TV that couldn't load the film from the server's address gets it through this phone once, before easier formats
            var relayTried = false
            // a format this TV already couldn't play (this run) isn't tried again: straight to the next
            val known = TvMemory.couldnt(tvId)?.let { it + 1 } ?: 0
            var rung = maxOf(if (wi == fromWay) fromRung else 0, if (fromRung == 0) known.coerceAtMost(CastPlan.TRIES - 1) else 0) - 1
            // what this TV shows: asked of it once by Sykino's player there (kept), else what was learned by trying
            if (r is Chromecast && r.sykino && TvMemory.caps(tvId) == null) runCatching { r.askCaps() }.getOrNull()?.let {
                log("the TV can show: ${it.toJson()}"); TvMemory.setCaps(tvId, it)
            }
            val caps = TvMemory.caps(tvId).takeIf { r is Chromecast }
            // what the connection carries: the best tries stay under it (a film that stalls gets the next, worse, try)
            val cap = if (r is AppRemote) null else CastPlan.capFor(speed?.await() ?: CastPlan.speed(api)).also { c ->
                log("connection: ${c?.let { "keeping the best tries under %.0f Mbps".fmt(it / 1e6) } ?: "fast enough for the file itself"}")
            }
            while (++rung < CastPlan.TRIES) {
                // the TV dropped the connection (some do when a format makes their player give up): connect again
                if (r.state.value.failed == "Lost the TV") {
                    runCatching { r.close() }
                    r = connectTo(w) ?: break
                    receiver = r
                }
                val tvBase = base ?: tvBase(w).also { base = it }
                val m = runCatching { CastPlan.media(api, item, rung, r is Chromecast, startMs, sourceId, audioIndex, subtitleIndex, tvBase, (r as? Dlna)?.hlsType, (r as? Dlna)?.formats.orEmpty(), capBps = cap, tv = caps,
                    // many TVs ignore subtitles given as their own file: drawn into the picture, every TV shows them
                    drawText = r is Dlna) }
                    .onFailure { log("no stream (try $rung): $it") }.getOrNull() ?: continue
                log("${w.label} try ${m.rung}: ${m.contentType} ${if (m.converted) "converted" else "as it is"} ${m.url.substringAfter("?").replace(Regex("ApiKey=[^&]*"), "ApiKey=…")}")
                media = m
                // Sykino's player reaches the sound for Hush only with the server's permission header; without it the film plays as usual
                val sent = if (r is Chromecast && r.sykino) m.copy(cors = CastPlan.corsOk(api, m.url)) else m
                // the person's subtitle look and Hush go with the film
                if (r is Chromecast) Casting.look()?.let { r.setStyle(it.put("delayMs", subDelayMs)) }
                media = sent
                keep(w, sent)
                val loaded = runCatching { r.load(sent, startMs) }.onFailure { log("load failed: $it") }.isSuccess
                if (loaded && waitStarted(r, if (m.converted) 45_000 else 30_000)) { playing(r, m); return }
                if (r.state.value.closed) { stopped("Stopped on the TV"); return }
                // the TV said it can't play this format (not that it couldn't reach it): remembered for its next films
                if (r.state.value.failed == "The TV couldn't play it" && (relay != null || !mayNotReach(tvBase, w)))
                    TvMemory.setCouldnt(tvId, m.rung)
                api.stopConversion(info(m))
                if (!relayTried && relay == null && mayNotReach(tvBase, w)) {
                    relayTried = true
                    val through = tvBase(w, force = true)
                    if (through != tvBase) {
                        log("the TV may not reach the server's address: same try again through this phone")
                        base = through
                        note = "Trying through this phone…"
                        rung--
                        continue
                    }
                }
                note = "Trying an easier format…"
            }
        }
        phase = Phase.Failed
        note = if (!reachedTv) "Couldn't reach ${target.name}. Check that it's on and that this phone is on the same Wi-Fi (guest Wi-Fi often keeps devices apart)."
            else "${target.name} couldn't play this. Check that the TV is on and on the same network."
        // whatever the TV got going is stopped there too (it played on, sound only, after the phone gave up)
        runCatching { receiver?.stop() }
        api.stopConversion(info(media))
        runCatching { receiver?.close() }
        Casting.ended(this)
    }

    /** What's on the TV now, kept on this device: an app closed meanwhile picks it up again ([CastResume]). */
    private fun keep(w: Way, m: CastMedia?) {
        val kept = if (w is Way.Cast) w.copy(host = castHost ?: w.host, alts = (w.hosts - (castHost ?: w.host)).distinct()) else w
        runCatching { CastResume.save(api, target, kept, item.id, sourceId, audioIndex, subtitleIndex, m) }
    }

    /** Takes up [m], still on the TV from before this app closed ([CastResume]): followed as if just started. */
    internal fun rejoin(w: Way, r: Receiver, m: CastMedia?) {
        way = w; receiver = r; media = m; reachedTv = true
        if (w is Way.Cast) castHost = w.host
        source = item.sources.firstOrNull { it.id == sourceId } ?: item.sources.firstOrNull()
        phase = Phase.Starting
        run = scope.launch {
            if (waitStarted(r, 45_000)) { playing(r, m); return@launch }
            if (r.state.value.closed) { stopped("Stopped on the TV"); return@launch }
            // still loading there after all this time: started again from where it is, as after any failed try
            api.stopConversion(info(m))
            note = "Trying again…"
            startSomewhere(remote.positionNow(), 0, m?.rung ?: 0)
        }
    }

    /** This TV, for what it can show (kept per TV, see [TvMemory]). */
    private val tvId get() = TvMemory.id(target)

    /** Passes the film on from this device when the TV can't open the server (away from home, over Tailscale). */
    internal var relay: CastRelay? = null

    /** [force]: through this phone even when the TV might open the server itself (it just failed to). */
    private suspend fun tvBase(w: Way, force: Boolean = false): String {
        val server = CastPlan.tvAddress(api)
        if ((!force && !CastPlan.tvCantOpen(server)) || sysEnv("JB_CAST_SERVER") != null) { log("the TV opens the server itself (${if (CastPlan.tvCantOpen(server)) "test" else "an address it can reach"})"); return server }
        val tv = when (w) { is Way.Cast -> castHost ?: w.host; is Way.Upnp -> w.device.host; else -> null } ?: return server
        relay?.let { return it.base }
        val r = withContext(Dispatchers.IO) { CastRelay.open(server, tv, log) }
            ?: run { log("TV can't reach the server and this phone has no address on the TV's network to pass it on from"); return server }
        relay = r
        log("TV can't reach the server ($server): passing it on through ${r.base.substringBeforeLast('/')}")
        return r.base
    }

    /**
     * Whether a TV that failed to play from [base] may simply not reach it: anything but an IP address on the TV's own
     * network (a name only this phone knows, a certificate the TV doesn't trust, another network).
     */
    private fun mayNotReach(base: String, w: Way): Boolean {
        if (w !is Way.Cast && w !is Way.Upnp) return false
        val u = runCatching { webAddress(base) }.getOrNull() ?: return true
        val host = u.host?.trim('[', ']') ?: return true
        val tv = (w as? Way.Cast)?.let { castHost ?: it.host } ?: (w as Way.Upnp).device.host
        val ip = host.matches(Regex("""\d{1,3}(\.\d{1,3}){3}"""))
        return !(u.scheme == "http" && ip && CastFinder.onOwnNetwork(host) && CastFinder.onOwnNetwork(tv))
    }

    /** The TV's address that answered (a TV may give several, some old or on another network). */
    private var castHost: String? = null
    /** Any connection to the TV worked (else the failure says so: it's the network, not the film). */
    private var reachedTv = false

    /** Connects by [w]; a Chromecast at each address it gave in turn, the ones on this phone's Wi-Fi first. */
    private suspend fun connectTo(w: Way): Receiver? {
        if (w !is Way.Cast) return runCatching { withTimeout(10_000) { open(w).also { it.connect() } } }
            .onFailure { log("${w.label}: can't connect: $it") }.getOrNull()?.also { reachedTv = true }
        val hosts = w.hosts
        // every address at once, the first to answer is used (an old address no longer slows the start); the ones on
        // this phone's network get a head start, as they're the likeliest
        val winner = kotlinx.coroutines.CompletableDeferred<Pair<Int, Chromecast>?>()
        val tries = kotlinx.coroutines.coroutineScope {
            val jobs = hosts.mapIndexed { i, h ->
                launch(Dispatchers.IO) {
                    if (i > 0 && CastFinder.onOwnNetwork(hosts[0])) delay(300L * i)
                    val r = Chromecast(h, w.port, log)
                    val ok = runCatching { withTimeout(8_000) { r.connect() } }
                        .onFailure { log("Chromecast: can't connect (address ${i + 1} of ${hosts.size}, ${if (':' in h) "IPv6" else "IPv4"}, ${if (CastFinder.onOwnNetwork(h)) "on" else "NOT on"} this phone's network): $it") }
                        .isSuccess
                    if (!(ok && winner.complete(i to r))) runCatching { r.close() }
                }
            }
            launch { jobs.joinAll(); winner.complete(null) }
            winner.await().also { jobs.forEach { it.cancel() } }
        }
        val (i, r) = tries ?: return null
        castHost = hosts[i]
        reachedTv = true
        log("Chromecast: connected at address ${i + 1} of ${hosts.size} (${if (':' in hosts[i]) "IPv6" else "IPv4"})")
        return r
    }

    private fun open(w: Way): Receiver = when (w) {
        is Way.Cast -> Chromecast(castHost ?: w.host, w.port, log)
        is Way.Upnp -> Dlna(w.device, log = log)
        is Way.App -> AppRemote(api, w.sessionId, w.deviceId, log, gotItMs = if (w.sykino) 10_000 else null)
        is Way.Wake -> throw IllegalStateException("opened by wake()")
    }

    // --- Sykino opened on the TV ------------------------------------------------------------------

    /** The code the TV shows, typed here (null: use the TV's Chromecast instead). */
    private var codeAnswer: kotlinx.coroutines.CompletableDeferred<String?>? = null

    fun submitCode(code: String) { codeAnswer?.complete(code) }
    fun skipPairing() { codeAnswer?.complete(null) }

    /** Pairs this phone with the TV once: the TV shows a code to type here. */
    private suspend fun pair(w: Way.Wake): Boolean {
        repeat(3) { attempt ->
            val p = runCatching { TvRemote.startPairing(w.host) }.onFailure { log("pairing: $it") }.getOrNull() ?: return false
            phase = Phase.Pairing
            note = if (attempt == 0) null else "That code didn't match. There's a new one on the TV."
            val answer = kotlinx.coroutines.CompletableDeferred<String?>()
            codeAnswer = answer
            val code = withTimeoutOrNull(300_000) { answer.await() }
            codeAnswer = null
            if (code == null) { p.close(); TvRemote.decline(w.host); phase = Phase.Connecting; note = null; return false }
            phase = Phase.Connecting
            note = "Pairing…"
            if (p.finish(code)) { note = null; return true }
        }
        return false
    }

    /** Opens Sykino on the TV and waits for it to turn up on the server; null when it doesn't. */
    private suspend fun wake(w: Way.Wake): Way.App? {
        if (!TvRemote.paired(w.host) && (TvRemote.declined(w.host) || !pair(w))) return null
        phase = Phase.Starting
        note = "Opening Sykino on ${target.name}…"
        // the apps already there: one that turns up new after the TV is told to open Sykino is that TV (when the server
        // sees every device at one address, as in some Docker set-ups)
        val before = runCatching { CastFinder.apps(api) }.getOrNull().orEmpty().map { it.second.deviceId }.toSet()
        for (link in TvRemote.linksFor(w.host)) {
            if (!TvRemote.open(w.host, link) && !(pair(w).also { if (it) note = "Opening Sykino on ${target.name}…" } && TvRemote.open(w.host, link))) return null
            // Sykino starting there signs in and turns up on the server within a few seconds (the one this phone
            // opened before gets longer: it's surely there)
            val app = withTimeoutOrNull(if (TvRemote.worked(w.host) == link) 25_000 else 12_000) {
                while (true) {
                    runCatching { CastFinder.apps(api) }.getOrNull()?.let { l -> l.firstOrNull { (ip, a) -> ip == w.host && a.sykino } ?: l.firstOrNull { (_, a) -> a.sykino && a.deviceId !in before } }?.let { return@withTimeoutOrNull it.second }
                    delay(1000)
                }
                @Suppress("UNREACHABLE_CODE") null
            }
            if (app != null) { TvRemote.opened(w.host, link); return app }
        }
        TvRemote.noSykino(w.host)
        return null
    }

    /** The film starts (or is paused at its start) within [ms]; false when the TV says no or never gets going. */
    private suspend fun waitStarted(r: Receiver, ms: Long): Boolean {
        val ok = withTimeoutOrNull(ms) {
            while (true) {
                val s = r.state.value
                remote = s.copy(positionMs = s.positionMs + offsetFor(s.positionMs))
                if (s.failed != null || s.closed) return@withTimeoutOrNull false
                if (s.started) return@withTimeoutOrNull true
                delay(250)
            }
            @Suppress("UNREACHABLE_CODE") false
        } ?: false
        return ok
    }

    private fun info(m: CastMedia?) = PlayInfo(m?.url ?: "", m?.mediaSourceId ?: "", m?.playSessionId ?: "", 0.0, emptyList(), converted = m?.converted == true)

    /** It plays: follow the TV, keep Jellyfin's resume point, and deal with the end, a stop on the TV, or a problem. */
    private fun playing(r: Receiver, m: CastMedia?) {
        phase = Phase.Playing
        note = if (m?.subtitlesLeftOut == true) "${target.name} can't show these subtitles. Text subtitles work." else null
        watch?.cancel()
        watch = scope.launch {
            var lostSince = 0L
            var loadingSince = 0L
            var awaySince = 0L
            var pingedAt = 0L
            while (isActive) {
                val s = r.state.value
                val off = offsetFor(s.positionMs)
                remote = s.copy(positionMs = s.positionMs + off, durationMs = if (item.runTimeTicks > 0) item.runTimeTicks / 10_000 else s.durationMs + off)
                if (!r.playsFromServer) {
                    val now = nowMs()
                    if (!reported) { reported = true; lastReport = now; report(Jellyfin.Report.Start) }
                    else if (now - lastReport > 10_000) { lastReport = now; report(Jellyfin.Report.Progress) }
                }
                // the TV can't be reached for now: the phone lets go soon when it's the TV that's gone, and waits
                // longer when it's the phone that's offline (the film plays on there)
                if (s.unreachable) {
                    if (awaySince == 0L) { awaySince = now(); phoneFineSince = 0L }
                    note = "Can't reach ${target.name} right now."
                    if (tvGone(awaySince)) { stopped("Lost ${target.name}."); return@launch }
                    delay(1000); continue
                } else if (awaySince != 0L) { awaySince = 0L; note = null }
                // paused on a converted stream: the server would end the conversion after a while, so it's told it's still wanted
                val mm = media
                if (mm != null && mm.converted && !s.playing && now() - pingedAt > 30_000) {
                    pingedAt = now()
                    runCatching { api.post("/Sessions/Playing/Ping?playSessionId=${mm.playSessionId}", app.sykino.json.JSONObject()) }
                }
                // loading for ever partway (the server's conversion stopped, the TV gave up quietly): as a failure
                if (s.buffering && !s.ended && s.failed == null) { if (loadingSince == 0L) loadingSince = now() } else loadingSince = 0L
                val stalled = loadingSince > 0 && now() - loadingSince > 45_000
                when {
                    s.ended -> { finished(); return@launch }
                    s.closed -> { stopped("Stopped on the TV"); return@launch }
                    s.failed == "Lost the TV" && r is Chromecast -> {
                        // the phone dropped off the Wi-Fi for a moment: find the TV again, the film plays on there
                        if (lostSince == 0L) { lostSince = now(); phoneFineSince = 0L }
                        note = "Reconnecting to ${target.name}…"
                        val again = withTimeoutOrNull(5000) { runCatching { Chromecast((way as Way.Cast).host, (way as Way.Cast).port, log).also { it.connect(); it.rejoin() } }.getOrNull() }
                        if (again != null) { runCatching { r.close() }; receiver = again; note = null; playing(again, m); return@launch }
                        if (tvGone(lostSince)) { stopped("Lost ${target.name}."); return@launch }
                        delay(2000)
                    }
                    s.failed != null || stalled -> {
                        // it stopped playing partway: the next format from here
                        val at = remote.positionNow()
                        log("failed while playing at $at: ${s.failed ?: "loading for 45 s"}")
                        val wi = target.ways.indexOf(way).coerceAtLeast(0)
                        val next = (media?.rung ?: 0) + 1
                        api.stopConversion(info(media))
                        note = "Trying an easier format…"
                        if (r is AppRemote || next >= CastPlan.TRIES) startSomewhere(at, wi + 1, 0) else startSomewhere(at, wi, next)
                        return@launch
                    }
                }
                delay(500)
            }
        }
    }

    private fun now() = nowMs()

    /**
     * What to add to the TV's clock for the film's: the start point of a stream that began partway. One with subtitles
     * drawn in keeps the film's own clock (see [CastPlan]), and TVs that read the clock from the stream already count
     * from the film's start: then nothing is added.
     */
    private fun offsetFor(tvMs: Long): Long {
        val m = media ?: return 0
        return if (m.burnt && !m.seekable && m.offsetMs > 0 && tvMs >= m.offsetMs - 15_000) 0 else m.offsetMs
    }
    private var phoneFineSince = 0L
    private var pingedServerAt = 0L

    /**
     * Whether to let go of a TV that stopped answering at [lostSince]. When the phone itself is online (the server
     * answers), the TV is gone: 20 s with the app open, 10 s in the background. When the phone is offline too, it
     * waits for its Wi-Fi up to 3 minutes, and the short count starts once it's back.
     */
    private suspend fun tvGone(lostSince: Long): Boolean {
        if (now() - pingedServerAt > 3000) {
            pingedServerAt = now()
            val fine = withTimeoutOrNull(3000) { api.pings() } ?: false
            phoneFineSince = if (!fine) 0L else phoneFineSince.takeIf { it > 0 } ?: now()
        }
        val giveUp = if (app.sykino.client.AppVisibility.visible) 20_000L else 10_000L
        return (phoneFineSince > 0 && now() - maxOf(lostSince, phoneFineSince) > giveUp) || now() - lostSince > 180_000
    }

    private suspend fun report(kind: Jellyfin.Report) {
        val m = media ?: return
        runCatching { api.report(kind, item, info(m), remote.positionNow(), !remote.playing) }
    }

    private suspend fun finished() {
        if (receiver?.playsFromServer == false) report(Jellyfin.Report.Stop)
        api.stopConversion(info(media))
        // a series goes on with its next episode, as in the player
        val next = if (item.isEpisode) runCatching { api.nextEpisode(item) }.getOrNull() else null
        if (next != null) {
            Casting.onFilm(next, item)
            item = next; reported = false; source = null; media = null
            runCatching { api.item(next.id) }.getOrNull()?.let { full -> source = full.sources.firstOrNull() }
            sourceId = null
            startSomewhere(0, target.ways.indexOf(way).coerceAtLeast(0), 0)
            return
        }
        phase = Phase.Ended
        note = "Finished"
        runCatching { receiver?.close() }
        Casting.ended(this)
    }

    private suspend fun stopped(why: String) {
        if (receiver?.playsFromServer == false && reported) report(Jellyfin.Report.Stop)
        api.stopConversion(info(media))
        phase = Phase.Stopped
        note = why
        runCatching { receiver?.close() }
        Casting.ended(this)
    }

    // --- the remote's buttons -----------------------------------------------------------------

    private fun act(block: suspend (Receiver) -> Unit) {
        val r = receiver ?: return
        scope.launch {
            runCatching { block(r) }.onFailure {
                log("button: $it")
                // never a silent nothing: the person knows the TV didn't take it, and what still works
                say("${target.name} didn't take that. Its own remote still works.")
            }
        }
    }

    /** A short line on the remote, gone after a few seconds (unless something newer replaced it). */
    private fun say(text: String) {
        note = text
        scope.launch { delay(7000); if (note == text) note = null }
    }

    fun playPause() = if (!ready) Unit else act { r ->
        if (remote.playing) r.pause() else r.play()
        refreshNow(r)
    }

    fun seekTo(ms: Long) {
        if (!ready) return
        val to = ms.coerceIn(0, (remote.durationMs - 1000).coerceAtLeast(0))
        val m = media
        if (m != null && !m.seekable) {
            // a DLNA conversion: start it again from there
            remote = remote.copy(positionMs = to, at = nanoTime(), buffering = true)
            reload(to, m.rung)
            return
        }
        remote = remote.copy(positionMs = to, at = nanoTime())
        val r = receiver ?: return
        scope.launch {
            runCatching { r.seek(to - (media?.offsetMs ?: 0)); refreshNow(r) }.onFailure {
                // the TV won't jump in this stream: the next, easier kind starts from there
                log("jump failed: $it")
                val rung = media?.rung ?: 0
                if (r is Dlna && rung + 1 < CastPlan.TRIES) { note = "Jumping…"; remote = remote.copy(positionMs = to, buffering = true); reload(to, rung + 1) }
                else say("${target.name} didn't take the jump. Its own remote still works.")
            }
        }
    }

    fun seekBy(ms: Long) = seekTo(positionNow() + ms)

    fun setVolume(level: Float) {
        val v = level.coerceIn(0f, 1f)
        remote = remote.copy(volume = v)
        act { it.setVolume(v) }
    }

    fun setSubtitle(index: Int?) {
        val i = index?.takeIf { it >= 0 }
        subtitleIndex = i
        val r = receiver ?: return
        val m = media
        scope.launch {
            // the app on the TV and a Chromecast switch by themselves; with them in the picture (or a DLNA TV) it plays again
            if (r is AppRemote && r.setText(i)) return@launch
            if (r is Chromecast && m != null && !m.burnt && (i == null || m.textTracks.any { it.id == i }) && r.setText(i)) {
                media = m.copy(activeText = i); return@launch
            }
            // a DLNA TV without HLS can't show picture subtitles (DVD, PGS) at all: starting the film again would bring
            // the same picture without them, and some TVs answer a restart partway with "file not supported"
            if (r is Dlna && m != null && !m.burnt && m.subtitleFile == null) {
                val codec = i?.let { n -> source?.subtitles?.firstOrNull { it.index == n }?.codec }
                val cantShow = i == null || (codec != null && !CastPlan.isText(codec) && (r.hlsType == null || m.rung > 1))
                if (cantShow) {
                    if (i != null) say("${target.name} can't show these subtitles. Text subtitles work.")
                    return@launch
                }
            }
            reload(positionNow(), m?.rung ?: 0)
        }
    }

    fun setAudio(index: Int) {
        audioIndex = index
        val r = receiver ?: return
        scope.launch {
            if (r is AppRemote && r.setAudio(index)) return@launch
            reload(positionNow(), media?.rung ?: 0)
        }
    }

    /** Plays the film again from [atMs] the same way (other tracks, or a jump in a stream the TV can't jump in). */
    private fun reload(atMs: Long, rung: Int) {
        watch?.cancel()
        scope.launch {
            api.stopConversion(info(media))
            startSomewhere(atMs, target.ways.indexOf(way).coerceAtLeast(0), rung)
        }
    }

    private suspend fun refreshNow(r: Receiver) {
        val s = r.state.value
        remote = s.copy(positionMs = s.positionMs + offsetFor(s.positionMs), durationMs = remote.durationMs)
    }

    /** Stops casting: the film stops on the TV ([stopTv]) or plays on there without the phone. */
    fun end(stopTv: Boolean = true) {
        val r = receiver
        watch?.cancel(); run?.cancel()
        phase = Phase.Stopped
        Casting.ended(this)
        castScope(Dispatchers.IO).launch {
            withContext(NonCancellable) {
                if (r?.playsFromServer == false && reported) runCatching { api.report(Jellyfin.Report.Stop, item, info(media), remote.positionNow(), true) }
                if (stopTv) { runCatching { r?.stop() }; api.stopConversion(info(media)) }
                runCatching { r?.close() }
            }
            scope.cancel()
        }
    }
}
