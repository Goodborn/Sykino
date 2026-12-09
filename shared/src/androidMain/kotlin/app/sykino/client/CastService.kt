// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Bundle
import android.os.Looper
import android.os.PowerManager
import androidx.compose.runtime.snapshotFlow
import androidx.media3.common.DeviceInfo
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.session.CommandButton
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import app.sykino.client.cast.CastSession
import app.sykino.client.cast.Casting
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

/**
 * While a film plays on a TV: the phone's media notification and lock screen controls for it, the volume
 * keys turn the film's own loudness up and down (within the TV's volume, which stays the TV remote's), and Sykino stays connected (and keeps Jellyfin's resume point) with the
 * screen off. The film itself plays on the TV either way.
 */
class CastService : MediaSessionService() {
    private var session: MediaSession? = null
    private val scope = app.sykino.client.cast.castScope(Dispatchers.Main)
    private var wake: PowerManager.WakeLock? = null
    private var wifi: WifiManager.WifiLock? = null

    override fun onCreate() {
        super.onCreate()
        val player = TvPlayer(skipMs = { Casting.skipMs })
        val open = packageManager.getLaunchIntentForPackage(packageName)?.let {
            PendingIntent.getActivity(this, 7301, it.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        }
        // Stop casting in the notification and on the lock screen, there in every state (also while it keeps trying)
        val stopButton = CommandButton.Builder(CommandButton.ICON_STOP).setDisplayName("Stop casting").setSessionCommand(STOP_CAST).build()
        session = MediaSession.Builder(this, player).setId("sykino-cast").apply { open?.let { setSessionActivity(it) } }
            .setCallback(object : MediaSession.Callback {
                override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo) =
                    MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                        .setAvailableSessionCommands(MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon().add(STOP_CAST).build())
                        .build()
                override fun onCustomCommand(session: MediaSession, controller: MediaSession.ControllerInfo, customCommand: SessionCommand,
                                             args: Bundle): ListenableFuture<SessionResult> {
                    if (customCommand.customAction == STOP_CAST.customAction) Casting.session?.end(stopTv = true)
                    return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                }
            })
            .setMediaButtonPreferences(listOf(stopButton))
            .build()
            .also { addSession(it) }
        wake = (getSystemService(Context.POWER_SERVICE) as PowerManager).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "sykino:cast")
            .apply { setReferenceCounted(false) }
        @Suppress("DEPRECATION")
        wifi = (applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager)
            .createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "sykino:cast").apply { setReferenceCounted(false) }
        scope.launch {
            snapshotFlow { Casting.session?.let { s -> Triple(s.remote, s.phase, s.item) } }.collect {
                player.refresh()
                val s = Casting.session
                // awake only while a film is on (a paused one too: the TV may be unpaused from the lock screen)
                if (s != null && s.active) { runCatching { wake?.acquire(4 * 3_600_000L) }; runCatching { wifi?.acquire() } }
                else { runCatching { if (wake?.isHeld == true) wake?.release() }; runCatching { if (wifi?.isHeld == true) wifi?.release() } }
                if (s == null) stopSelf()
            }
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    // stays in the foreground while paused too: Android would otherwise stop Sykino and the remote with it
    override fun onUpdateNotification(session: MediaSession, startInForegroundRequired: Boolean) =
        super.onUpdateNotification(session, startInForegroundRequired || Casting.session?.active == true)

    // swiped away from recent apps: the film plays on, so do its controls
    override fun onTaskRemoved(rootIntent: Intent?) {
        // the app swiped away: the film stops on the TV too, never left playing with nobody holding the remote
        Casting.session?.end(stopTv = true)
        if (Casting.session == null) stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
        runCatching { if (wake?.isHeld == true) wake?.release() }
        runCatching { if (wifi?.isHeld == true) wifi?.release() }
        session?.run { player.release(); release() }
        session = null
        super.onDestroy()
    }

    companion object {
        private val STOP_CAST = SessionCommand("app.sykino.STOP_CAST", Bundle.EMPTY)
        fun start(context: Context) {
            runCatching { context.startService(Intent(context, CastService::class.java)) }
        }
    }
}

/** The film on the TV as an Android player, so the system's media controls work on it. */
private class TvPlayer(private val skipMs: () -> Long) : SimpleBasePlayer(Looper.getMainLooper()) {
    fun refresh() = invalidateState()

    private val s: CastSession? get() = Casting.session

    // never lets an odd moment (a film ending as Android asks) take the app down
    override fun getState(): State = runCatching { state() }.getOrElse { idle() }

    private fun idle() = State.Builder().setAvailableCommands(Player.Commands.EMPTY).setPlaybackState(Player.STATE_IDLE).build()

    private fun state(): State {
        val c = s ?: return idle()
        val r = c.remote
        val art = c.item.let { i -> i.seriesId?.takeIf { i.isEpisode } ?: i.id }
        val meta = MediaMetadata.Builder()
            .setTitle(c.item.title)
            .setArtist(if (c.item.isEpisode) c.item.subtitle else "On ${c.target.name}")
            .setSubtitle("On ${c.target.name}")
            .setArtworkUri(Casting.imageBase?.let { Uri.parse("$it/Items/$art/Images/Primary?maxWidth=600") })
            .setIsPlayable(true)
            .build()
        val pos = c.positionNow()
        val item = MediaItemData.Builder(c.item.id)
            .setMediaItem(MediaItem.Builder().setMediaId(c.item.id).setMediaMetadata(meta).build())
            .setMediaMetadata(meta)
            .setDurationUs(if (r.durationMs > 0) r.durationMs * 1000 else androidx.media3.common.C.TIME_UNSET)
            .setIsSeekable(true)
            .build()
        val state = when {
            !c.active -> Player.STATE_ENDED
            c.phase != CastSession.Phase.Playing || r.buffering -> Player.STATE_BUFFERING
            else -> Player.STATE_READY
        }
        return State.Builder()
            .setAvailableCommands(Player.Commands.Builder().addAll(
                Player.COMMAND_PLAY_PAUSE, Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM, Player.COMMAND_SEEK_BACK, Player.COMMAND_SEEK_FORWARD,
                Player.COMMAND_STOP, Player.COMMAND_GET_CURRENT_MEDIA_ITEM, Player.COMMAND_GET_METADATA, Player.COMMAND_GET_TIMELINE,
                Player.COMMAND_GET_DEVICE_VOLUME, Player.COMMAND_SET_DEVICE_VOLUME_WITH_FLAGS, Player.COMMAND_ADJUST_DEVICE_VOLUME_WITH_FLAGS,
            ).build())
            .setPlaylist(listOf(item))
            .setCurrentMediaItemIndex(0)
            .setPlayWhenReady(c.active && (r.playing || c.phase != CastSession.Phase.Playing), Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
            .setPlaybackState(state)
            .setContentPositionMs(PositionSupplier.getExtrapolating(pos, if (r.playing && !r.buffering && c.phase == CastSession.Phase.Playing) 1f else 0f))
            // the film's own volume in 20 steps of 5 % (full = as loud as the TV is set); a TV without it keeps the keys the phone's
            .setDeviceInfo(DeviceInfo.Builder(if (c.hasVolume) DeviceInfo.PLAYBACK_TYPE_REMOTE else DeviceInfo.PLAYBACK_TYPE_LOCAL).setMaxVolume(20).build())
            .setDeviceVolume(((r.volume ?: 1f) * 20).roundToInt())
            .setSeekBackIncrementMs(skipMs()).setSeekForwardIncrementMs(skipMs())
            .build()
    }

    private fun done(): ListenableFuture<*> = Futures.immediateVoidFuture()

    override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> {
        s?.let { if (playWhenReady != it.remote.playing) it.playPause() }
        return done()
    }
    override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int): ListenableFuture<*> {
        s?.let {
            when (seekCommand) {
                Player.COMMAND_SEEK_BACK -> it.seekBy(-skipMs())
                Player.COMMAND_SEEK_FORWARD -> it.seekBy(skipMs())
                else -> it.seekTo(positionMs)
            }
        }
        return done()
    }
    override fun handleStop(): ListenableFuture<*> { s?.end(stopTv = true); return done() }
    override fun handleSetDeviceVolume(deviceVolume: Int, flags: Int): ListenableFuture<*> { s?.setVolume(deviceVolume / 20f); return done() }
    override fun handleIncreaseDeviceVolume(flags: Int): ListenableFuture<*> { s?.let { it.setVolume((it.remote.volume ?: 1f) + 0.05f) }; return done() }
    override fun handleDecreaseDeviceVolume(flags: Int): ListenableFuture<*> { s?.let { it.setVolume((it.remote.volume ?: 1f) - 0.05f) }; return done() }
    override fun handleRelease(): ListenableFuture<*> = done()
}
