// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.data

import app.sykino.sys.WebSocketLink
import app.sykino.sys.openWebSocket
import app.sykino.sys.nanoTime
import app.sykino.sys.nowMs
import app.sykino.sys.sysEnv
import app.sykino.sys.sysProp
import kotlin.concurrent.Volatile
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import app.sykino.json.JSONArray
import app.sykino.json.JSONObject

/**
 * Jellyfin SyncPlay: rooms where everyone watches in step. The server decides when the room
 * plays, pauses and seeks; each member follows its commands and reports when it's ready.
 * Works with the official Jellyfin apps in the same room.
 */
class SyncPlay(private val api: Jellyfin, private val scope: CoroutineScope) {
    data class Room(val id: String, val name: String, val state: String, val people: List<String>, val progress: Float? = null) {
        /** "Mia's room · Interstellar" -> host part and film (when the host shares it). */
        val host get() = name.substringBefore(" · ")
        val film get() = name.substringAfter(" · ", "").ifEmpty { null }
        /** Whose room: "Mia's room" (ours) or "Mia's group" (Jellyfin's own apps) -> "Mia". */
        val who get() = host.replace(Regex("'s (room|group)$", RegexOption.IGNORE_CASE), "")
    }

    /** What the server wants done, at [atLocalMs] (this device's clock). */
    data class Command(val kind: String, val atLocalMs: Long, val positionMs: Long, val playlistItemId: String?)

    /** The film the room is on. */
    data class Queue(val itemId: String, val playlistItemId: String, val startMs: Long, val playing: Boolean)

    /** Open rooms on the server (refreshed while the home screen shows). */
    var rooms by mutableStateOf<List<Room>>(emptyList())
        private set
    /** The room we're in, if any. */
    var room by mutableStateOf<Room?>(null)
        private set
    /** A short message for the player: someone joined or left, or something about the room. */
    data class Notice(val text: String, val who: String? = null, val kind: Kind = Kind.Info, val at: Long = nanoTime()) {
        enum class Kind { Joined, Left, Info }
    }
    var notice by mutableStateOf<Notice?>(null)
        private set

    val commands = MutableSharedFlow<Command>(extraBufferCapacity = 16)
    /** A message from an admin (Admin → Message): shown over whatever is on screen, the player too. */
    data class Message(val header: String, val text: String, val timeoutMs: Long, val at: Long = nanoTime())
    val messages = MutableSharedFlow<Message>(extraBufferCapacity = 4)
    /** An admin pressed Stop on this device's film (Admin → Stop): the player closes. */
    val stops = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    /** A phone casting to this device (or a Jellyfin app used as its remote) asks it to play a film. */
    data class PlayRequest(val itemId: String, val startMs: Long, val sourceId: String?, val audio: Int?, val subtitle: Int?)
    val plays = MutableSharedFlow<PlayRequest>(extraBufferCapacity = 2)
    /** The phone casting this film went quiet (closed, killed, out of battery, offline): the player pauses it. */
    val castLost = MutableSharedFlow<String>(extraBufferCapacity = 1)
    private var castItem: String? = null
    private var castAliveAt = 0L
    private var castWatch: Job? = null
    /** The remote's buttons: Pause, Unpause, PlayPause, Seek ([positionMs]), Stop, and the volume ones ([value] 0..100). */
    data class RemoteCommand(val name: String, val positionMs: Long = 0, val value: Int? = null)
    val remote = MutableSharedFlow<RemoteCommand>(extraBufferCapacity = 8)
    /** This device's volume can be set from a remote (told to the server with the capabilities). */
    var volumeCommands = false
    /** Diagnostics (the PC app writes these to its player log). */
    var log: (String) -> Unit = { if (sysEnv("JB_DEBUG") != null || sysProp("jb.debug") != null) println("syncplay: $it") }
    val queue = MutableStateFlow<Queue?>(null)
    /** This device opened the room it's in: only the host picks another episode, for everyone. */
    var hosting by mutableStateOf(false)
        private set

    /** One line of the party's chat. */
    data class ChatLine(val who: String, val text: String, val mine: Boolean, val at: Long = nanoTime())
    /** The room's chat, oldest first; emptied when the room changes. */
    val chat = mutableStateListOf<ChatLine>()
    /** Lines that came while the chat panel was shut (its button's count). */
    var unread by mutableStateOf(0)
    /** The chat panel is open: new lines are seen there, not counted or shown over the film. */
    var chatOpen by mutableStateOf(false)
    /**
     * Whether this profile may send: Jellyfin only lets a profile reach other profiles' devices when the server
     * allows it (on for everyone but admins). Null until known. Anyone can read.
     */
    var canChat by mutableStateOf<Boolean?>(null)
        private set
    /** Whose lines this profile doesn't want to see (kept with the profile on the server, see [ChatSafety]). */
    var blocked by mutableStateOf<Set<String>>(emptySet())
        private set
    /** This profile said yes to the chat's rules, asked once before its first line. */
    var agreed by mutableStateOf(false)
        private set
    /** The last few things each of the others wrote in this room, for a report (also from someone blocked). */
    val wrote = mutableStateMapOf<String, List<String>>()
    private var safetyOf: String? = null

    /** Server clock minus ours, in ms. */
    @Volatile private var offsetMs = 0L
    private var socket: WebSocketLink? = null
    private var connection: Job? = null
    private var keepAlive: Job? = null
    @Volatile private var opened = kotlinx.coroutines.CompletableDeferred<Unit>()

    /** Room messages only reach an open connection, so create / join wait for it. */
    private suspend fun awaitConnected() { connect(); kotlinx.coroutines.withTimeoutOrNull(6000) { opened.await() } }

    fun serverNow() = nowMs() + offsetMs
    private fun toLocal(iso: String) = runCatching { Instant.parse(iso).toEpochMilliseconds() - offsetMs }.getOrDefault(nowMs())
    private fun whenNow() = Instant.fromEpochMilliseconds(serverNow()).toString()

    // --- the live connection ------------------------------------------------------------------

    /** Keeps a live connection to the server while signed in (reconnects on its own). */
    fun connect() {
        if (connection?.isActive == true) return
        connection = scope.launch {
            var wait = 2000L
            while (isActive) {
                // sign-in goes in the header (newer servers refuse it in the address)
                val url = api.session.serverUrl.replaceFirst("http", "ws").trimEnd('/') + "/socket?deviceId=${api.session.deviceId}"
                val closed = kotlinx.coroutines.CompletableDeferred<Unit>()
                if (opened.isCompleted) opened = kotlinx.coroutines.CompletableDeferred()
                // (Ktor's socket on every device: an address it can't be made from fails at once and is tried again like a
                // lost one, instead of waiting for ever for an end that never comes)
                try {
                    openWebSocket(url, mapOf("Authorization" to api.authHeader()),
                        onOpen = { ws -> socket = ws; wait = 2000L; log("connected"); opened.complete(Unit); scope.launch { reportCapabilities() } },
                        onMessage = { handle(it) })
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    log("connection failed: $e")
                }
                closed.complete(Unit)
                socket = null
                delay(wait); wait = (wait * 2).coerceAtMost(30_000)
            }
        }
        scope.launch { syncClock() }
    }

    fun disconnect() {
        connection?.cancel(); connection = null
        keepAlive?.cancel()
        socket?.close(); socket = null
        room = null; queue.value = null; hosting = false
    }

    private fun handle(text: String) {
        val msg = runCatching { JSONObject(text) }.getOrNull() ?: return
        when (msg.optString("MessageType")) {
            "ForceKeepAlive" -> {
                val every = (msg.optInt("Data", 60) * 1000L / 2).coerceAtLeast(5000)
                keepAlive?.cancel()
                keepAlive = scope.launch { while (isActive) { socket?.send("""{"MessageType":"KeepAlive"}"""); delay(every) } }
            }
            "SyncPlayCommand" -> msg.optJSONObject("Data")?.let { d ->
                log("room: ${d.optString("Command")} at ${d.optLong("PositionTicks") / 10_000} ms")
                commands.tryEmit(Command(
                    kind = d.optString("Command"),
                    atLocalMs = toLocal(d.optString("When")),
                    positionMs = d.optLong("PositionTicks") / 10_000,
                    playlistItemId = d.optString("PlaylistItemId").ifEmpty { null },
                ))
            }
            // films or shows added to or deleted from the server: every list here loads again
            "LibraryChanged" -> msg.optJSONObject("Data")?.let { d ->
                val n = listOf("ItemsAdded", "ItemsRemoved", "FoldersAddedTo", "FoldersRemovedFrom").sumOf { d.optJSONArray(it)?.length() ?: 0 }
                if (n > 0) LibraryChanged.changedOnServer()
            }
            // something watched (or marked) on another device: Continue watching and the pages follow (this device's own
            // player says so itself when it stops, see Jellyfin.report)
            "UserDataChanged" -> if (!app.sykino.client.AppVisibility.playing) WatchChanged.changedOnServer()
            "SyncPlayGroupUpdate" -> msg.optJSONObject("Data")?.let(::groupUpdate)
            "Play" -> msg.optJSONObject("Data")?.let { d ->
                val id = d.optJSONArray("ItemIds")?.optString(0)?.ifEmpty { null } ?: return@let
                if (d.optString("PlayCommand", "PlayNow") != "PlayNow") return@let
                log("remote: play $id")
                castItem = id; castAliveAt = 0L
                fun idx(k: String) = if (d.has(k) && !d.isNull(k)) d.optInt(k) else null
                plays.tryEmit(PlayRequest(id, d.optLong("StartPositionTicks") / 10_000, d.optString("MediaSourceId").ifEmpty { null },
                    idx("AudioStreamIndex"), idx("SubtitleStreamIndex")))
            }
            "Playstate" -> msg.optJSONObject("Data")?.let { d ->
                val cmd = d.optString("Command")
                // the person's own phone stopping its cast is a remote's Stop; anyone else's is an admin's
                val mine = d.optString("ControllingUserId").replace("-", "").equals(api.session.userId.replace("-", ""), true)
                if (cmd == "Stop" && !mine) { log("stop from the server"); stops.tryEmit(Unit); return@let }
                if (cmd == "Stop") castItem = null
                log("remote: $cmd")
                remote.tryEmit(RemoteCommand(cmd, d.optLong("SeekPositionTicks") / 10_000))
            }
            "GeneralCommand" -> msg.optJSONObject("Data")?.let { d ->
                val name = d.optString("Name")
                if (name in VOLUME) {
                    remote.tryEmit(RemoteCommand(name, value = d.optJSONObject("Arguments")?.optString("Volume")?.toIntOrNull()))
                    return@let
                }
                // a phone casting here picks another sound or subtitle track (-1 = subtitles off)
                if (name in TRACKS) {
                    val i = d.optJSONObject("Arguments")?.optString("Index")?.toIntOrNull() ?: return@let
                    log("remote: $name $i")
                    remote.tryEmit(RemoteCommand(name, value = i))
                    return@let
                }
                // a line of party chat from someone else in the room
                val sent = d.optJSONObject("Arguments")?.optString("String")
                if (name == "SendString" && sent?.startsWith(CHAT) == true) { heard(sent); return@let }
                // a Sykino phone casting here says it's still there every few seconds
                if (name == "SendString" && d.optJSONObject("Arguments")?.optString("String") == CAST_ALIVE) { castAlive(); return@let }
                if (name != "DisplayMessage") return@let
                val args = d.optJSONObject("Arguments") ?: JSONObject()
                val text = args.optString("Text").ifBlank { return@let }
                log("message: $text")
                messages.tryEmit(Message(args.optString("Header"), text, args.optString("TimeoutMs").toLongOrNull() ?: 0L))
            }
        }
    }

    /**
     * Once a phone has said it's casting here, the film pauses when it goes quiet for [CAST_QUIET_MS], so nothing plays on
     * with nobody holding the remote. (Phones that never say so, older Sykinos and other apps, are left alone.)
     */
    private fun castAlive() {
        castAliveAt = nowMs()
        if (castWatch?.isActive == true) return
        castWatch = scope.launch {
            while (isActive) {
                delay(1000)
                val item = castItem ?: break
                if (castAliveAt > 0 && nowMs() - castAliveAt > CAST_QUIET_MS) {
                    log("the casting phone went quiet: pausing $item")
                    castItem = null
                    castLost.tryEmit(item)
                    break
                }
            }
        }
    }

    /** Tells the server this device can show messages (so admins' messages are sent here). */
    private suspend fun reportCapabilities() {
        runCatching {
            api.post("/Sessions/Capabilities/Full", JSONObject()
                .put("PlayableMediaTypes", JSONArray(listOf("Video", "Audio")))
                .put("SupportedCommands", JSONArray(listOf("DisplayMessage", "SetVolume", "SendString") + TRACKS + (if (volumeCommands) VOLUME else emptyList())))
                .put("SupportsMediaControl", true))
        }.onFailure { log("capabilities: $it") }
    }

    private fun groupUpdate(d: JSONObject) {
        log("room update: ${d.optString("Type")}")
        when (d.optString("Type")) {
            "GroupJoined" -> d.optJSONObject("Data")?.let {
                val r = parseRoom(it)
                if (r.id != room?.id) { chat.clear(); wrote.clear(); unread = 0 }
                room = r
                scope.launch { syncClock() }
                scope.launch { checkChat() }
                scope.launch { loadSafety() }
            }
            "UserJoined" -> d.optString("Data").let { notice = Notice("$it joined", it, Notice.Kind.Joined); refreshRoom() }
            "UserLeft" -> d.optString("Data").let { notice = Notice("$it left", it, Notice.Kind.Left); refreshRoom() }
            "GroupLeft", "NotInGroup", "GroupDoesNotExist" -> { room = null; queue.value = null; hosting = false; chat.clear(); unread = 0 }
            "LibraryAccessDenied" -> notice = Notice("Someone in the watch party can't see this film")
            "StateUpdate" -> d.optJSONObject("Data")?.let { s ->
                room = room?.copy(state = s.optString("State"))
                if (s.optString("State") == "Waiting") notice = Notice("Syncing everyone…")
            }
            "PlayQueue" -> d.optJSONObject("Data")?.let { q ->
                val list = q.optJSONArray("Playlist") ?: JSONArray()
                val i = q.optInt("PlayingItemIndex", -1)
                val entry = if (i in 0 until list.length()) list.getJSONObject(i) else null
                queue.value = entry?.let {
                    Queue(it.optString("ItemId"), it.optString("PlaylistItemId"), q.optLong("StartPositionTicks") / 10_000, q.optBoolean("IsPlaying"))
                }
            }
        }
    }

    private fun parseRoom(o: JSONObject) = Room(
        o.optString("GroupId"), o.optString("GroupName"), o.optString("State"),
        o.optJSONArray("Participants")?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty(),
    )

    private fun refreshRoom() {
        val id = room?.id ?: return
        scope.launch { runCatching { room = parseRoom(api.getObj("/SyncPlay/$id")) } }
    }

    /**
     * Server clock offset, NTP style: the reply with the shortest round trip wins. The server
     * also gets our ping, so it can allow for slow members.
     */
    private suspend fun syncClock() {
        var best: Pair<Long, Long>? = null   // round trip, offset
        repeat(5) {
            runCatching {
                val t0 = nowMs()
                val o = api.getObj("/GetUtcTime")
                val t3 = nowMs()
                val t1 = Instant.parse(o.getString("RequestReceptionTime")).toEpochMilliseconds()
                val t2 = Instant.parse(o.getString("ResponseTransmissionTime")).toEpochMilliseconds()
                val rtt = (t3 - t0) - (t2 - t1)
                val off = ((t1 - t0) + (t2 - t3)) / 2
                if (best == null || rtt < best!!.first) best = rtt to off
            }
            delay(150)
        }
        best?.let { (rtt, off) ->
            offsetMs = off
            log("room clock: offset $off ms, round trip $rtt ms")
            if (room != null) runCatching { api.post("/SyncPlay/Ping", JSONObject().put("Ping", rtt)) }
        }
    }

    companion object {
        val VOLUME = listOf("SetVolume", "VolumeUp", "VolumeDown", "Mute", "Unmute", "ToggleMute")
        /** The players switch these in place, so a phone casting here changes tracks without starting the film again. */
        val TRACKS = listOf("SetSubtitleStreamIndex", "SetAudioStreamIndex")
        /** A casting phone's "still here" (a SendString command), sent every [CAST_ALIVE_EVERY_MS]. */
        const val CAST_ALIVE = "sykino-cast-alive"
        /** What starts a line of party chat sent as a "SendString" command. */
        const val CHAT = "sykino-chat:"
        const val CHAT_MAX = 300
        private const val CHAT_KEPT = 200
        const val CAST_ALIVE_EVERY_MS = 3000L
        const val CAST_QUIET_MS = 15_000L
    }

    // --- rooms ------------------------------------------------------------------------------

    suspend fun refreshRooms() {
        val list = runCatching { api.getArr("/SyncPlay/List").let { a -> (0 until a.length()).map { parseRoom(a.getJSONObject(it)) } } }
            .getOrDefault(rooms)
        // only admins can see other people's playback, so only they get the progress bar
        rooms = if (!api.session.isAdmin || list.none { it.film != null }) list else runCatching {
            val sessions = api.getArr("/Sessions?activeWithinSeconds=300").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }
            list.map { r ->
                val s = sessions.firstOrNull { it.optString("UserName") in r.people && it.optJSONObject("NowPlayingItem")?.optString("Name") == r.film }
                val total = s?.optJSONObject("NowPlayingItem")?.optLong("RunTimeTicks") ?: 0L
                val pos = s?.optJSONObject("PlayState")?.optLong("PositionTicks") ?: 0L
                if (total > 0) r.copy(progress = (pos.toFloat() / total).coerceIn(0f, 1f)) else r
            }
        }.onFailure { log("room progress failed: $it") }.getOrDefault(list)
    }

    /** Opens a room, joins it, and starts [item] there at [startMs] for everyone. */
    suspend fun startRoom(name: String, item: Item, startMs: Long) = runCatching {
        awaitConnected()
        api.post("/SyncPlay/New", JSONObject().put("GroupName", name))
        // the server confirms the room over the live connection; if that's slow, look it up
        repeat(30) { if (room == null) delay(100) }
        if (room == null) { refreshRooms(); room = rooms.firstOrNull { it.name == name } }
        setQueue(item.id, startMs).getOrThrow()
        hosting = true
    }.onFailure { log("start room failed: $it") }.isSuccess

    suspend fun join(r: Room) = runCatching {
        hosting = false
        awaitConnected()
        api.post("/SyncPlay/Join", JSONObject().put("GroupId", r.id))
    }.onFailure { log("join failed: $it") }.isSuccess

    suspend fun leave() {
        runCatching { api.post("/SyncPlay/Leave", JSONObject()) }
        room = null; queue.value = null; hosting = false; chat.clear(); unread = 0
    }

    suspend fun setQueue(itemId: String, startMs: Long) = runCatching {
        api.post("/SyncPlay/SetNewQueue", JSONObject()
            .put("PlayingQueue", JSONArray().put(itemId)).put("PlayingItemPosition", 0).put("StartPositionTicks", startMs * 10_000))
    }

    // --- playback requests (the server turns them into commands for everyone) ---------------

    /** Another episode for everyone: only the host's app sends it (a guest's taps and autoplay leave the room be). */
    suspend fun moveOn(itemId: String, startMs: Long) = hosting && setQueue(itemId, startMs).isSuccess
    /** A guest at the end of an episode: the host's app starts the next one for everyone. */
    fun waitingForHost() { notice = Notice("Waiting for the host to start the next episode…") }

    fun requestPause() = fire("/SyncPlay/Pause", JSONObject())
    fun requestPlay() = fire("/SyncPlay/Unpause", JSONObject())
    fun requestSeek(ms: Long) = fire("/SyncPlay/Seek", JSONObject().put("PositionTicks", ms * 10_000))

    /** This device has the film loaded (or finished a seek / buffering) at [positionMs]. */
    fun ready(positionMs: Long, playing: Boolean) = fire("/SyncPlay/Ready", state(positionMs, playing))

    /** This device is waiting for data; the room waits with it. */
    fun buffering(positionMs: Long, playing: Boolean) = fire("/SyncPlay/Buffering", state(positionMs, playing))

    private fun state(positionMs: Long, playing: Boolean) = JSONObject()
        .put("When", whenNow()).put("PositionTicks", positionMs * 10_000).put("IsPlaying", playing)
        .put("PlaylistItemId", queue.value?.playlistItemId ?: "00000000-0000-0000-0000-000000000000")

    private fun fire(path: String, body: JSONObject) {
        scope.launch { runCatching { api.post(path, body) }.onFailure { log("$path failed: $it") } }
    }

    fun clearNotice() { notice = null }

    // --- party chat -------------------------------------------------------------------------
    // Jellyfin has no chat of its own: each line goes to every Sykino in the room as a "SendString" command,
    // which the server only passes on for profiles allowed to reach other profiles' devices.

    private suspend fun checkChat() {
        canChat = api.session.isAdmin || runCatching {
            api.getObj("/Users/Me").optJSONObject("Policy")?.optBoolean("EnableRemoteControlOfOtherUsers") == true
        }.getOrDefault(canChat ?: false)
    }

    private fun heard(s: String) {
        val o = runCatching { JSONObject(s.removePrefix(CHAT)) }.getOrNull() ?: return
        if (o.optString("r") != room?.id) return
        val text = o.optString("t").trim().take(CHAT_MAX).ifEmpty { return }
        log("chat from ${o.optString("w")}")
        val who = o.optString("w").ifBlank { "Someone" }
        wrote[who] = (wrote[who].orEmpty() + text).takeLast(3)
        if (who in blocked) return
        add(ChatLine(who, text, mine = false))
        if (!chatOpen) unread++
    }

    private suspend fun loadSafety() {
        val user = api.session.userId
        if (safetyOf != user) { blocked = emptySet(); agreed = false; safetyOf = user }
        runCatching { ChatSafety.mine(api) }.onFailure { log("chat: no block list: $it") }.getOrNull()?.let {
            if (api.session.userId != user) return
            blocked = it.blocked; agreed = agreed || it.agreed
            chat.removeAll { l -> !l.mine && l.who in it.blocked }
        }
    }

    /** The others here, and whoever this profile blocked: the people the chat's settings list. */
    val others get() = (room?.people.orEmpty() + wrote.keys + blocked).distinct().filter { it != api.session.userName }

    fun isMe(who: String) = who == api.session.userName

    fun agree() { agreed = true; scope.launch { ChatSafety.agree(api) } }

    /** [who]'s lines go and no new ones show ([on]), or show again. */
    fun block(who: String, on: Boolean) {
        blocked = if (on) blocked + who else blocked - who
        if (on) chat.removeAll { !it.mine && it.who == who }
        scope.launch { if (!ChatSafety.block(api, who, on)) log("chat: the block list wasn't saved") }
    }

    /** Tells the server's owner about [text], or the last few things [who] wrote. True once it's on the server. */
    suspend fun report(who: String, text: String? = null): Boolean =
        ChatSafety.report(api, who, text ?: wrote[who].orEmpty().joinToString(" / "))

    private fun add(line: ChatLine) {
        chat += line
        if (chat.size > CHAT_KEPT) chat.removeRange(0, chat.size - CHAT_KEPT)
    }

    /** Says [text] to everyone in the room (it shows here at once). */
    fun say(text: String) {
        val r = room ?: return
        val t = text.trim().take(CHAT_MAX).ifEmpty { return }
        val me = api.session.userName
        add(ChatLine(me, t, mine = true))
        val line = CHAT + JSONObject().put("r", r.id).put("w", me).put("t", t)
        scope.launch {
            // every Sykino of the room's people but this one (their other devices too: they ignore other rooms' lines)
            val to = runCatching {
                api.getArr("/Sessions?controllableByUserId=${api.session.userId}&activeWithinSeconds=900").objects().filter { s ->
                    s.optString("UserName") in r.people && s.optString("DeviceId") != api.session.deviceId &&
                        s.optString("Client").startsWith("Sykino") && "SendString" in s.optJSONArray("SupportedCommands").strings()
                }.map { it.optString("Id") }
            }.onFailure { log("chat: no sessions: $it") }.getOrDefault(emptyList())
            for (id in to) runCatching {
                api.post("/Sessions/$id/Command", JSONObject().put("Name", "SendString").put("Arguments", JSONObject().put("String", line)))
            }.onFailure {
                log("chat to $id failed: $it")
                if ((it as? ApiException)?.status == 403) canChat = false
            }
        }
    }
}
