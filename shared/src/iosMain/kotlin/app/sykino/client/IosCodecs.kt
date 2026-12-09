// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import app.sykino.client.data.Jellyfin
import app.sykino.client.data.Source
import kotlinx.cinterop.ExperimentalForeignApi

/**
 * What the iPhone's own player (AVPlayer) plays as it is. Anything else is the server's to repackage or convert: an
 * MKV with an H.264 or HEVC picture is only repackaged (the picture copied untouched), other pictures are converted.
 */
@OptIn(ExperimentalForeignApi::class)
internal object IosCodecs {
    /** The kinds of file AVPlayer opens. */
    private val CONTAINERS = setOf("mp4", "m4v", "mov")
    /** Sound AVPlayer plays (Dolby Digital and Dolby Digital Plus too); DTS and TrueHD it doesn't. */
    private val AUDIO = setOf("aac", "mp3", "ac3", "eac3", "alac", "flac")

    /** AV1, only on iPhones with a decoder for it (iPhone 15 Pro and later). */
    private val av1 by lazy { runCatching { platform.VideoToolbox.VTIsHardwareDecodeSupported(0x61763031u) }.getOrDefault(false) }

    fun canDecode(codec: String): Boolean = when (codec.lowercase()) {
        "h264", "avc", "hevc", "h265" -> true
        "av1" -> av1
        else -> false
    }

    fun canPlayAudio(codec: String) = codec.lowercase() in AUDIO
    fun canOpen(container: String) = container.lowercase() in CONTAINERS

    /** Text subtitles (drawn by Sykino); the rest are pictures (Blu-ray, DVD), which the server burns into the picture. */
    fun textSubtitle(codec: String) = codec.lowercase() in setOf("srt", "subrip", "ass", "ssa", "vtt", "webvtt", "mov_text", "text", "tx3g")

    /** The HEVC picture kinds iPhones show (HDR10, HLG and Dolby Vision on every one since the iPhone 12). */
    val pictureRanges = listOf("SDR", "HDR10", "HDR10Plus", "HLG", "DOVI", "DOVIWithHDR10", "DOVIWithHLG", "DOVIWithSDR")

    /** The original file plays here as it is (a download comes down untouched). */
    fun playsAsIs(src: Source): Boolean {
        val video = src.video?.let(::canDecode) ?: true
        val audio = src.audio.firstOrNull()?.codec?.let(::canPlayAudio) ?: true
        return canOpen(src.container) && video && audio
    }

    /**
     * The server's MP4 of a film that can't play here as it is, for downloading: the picture copied when it's H.264 or
     * HEVC (else made again as H.264), the sound copied when it plays here (else AAC), in the film's original language.
     */
    fun remuxQuery(api: Jellyfin, itemId: String, src: Source): String {
        val video = src.video?.lowercase()?.takeIf(::canDecode)?.let { if (it == "avc") "h264" else if (it == "h265") "hevc" else it } ?: "h264"
        val audio = originalAudio(src)
        return "/Videos/$itemId/stream.mp4?mediaSourceId=${src.id}&deviceId=${api.session.deviceId}&static=false&container=mp4" +
            "&videoCodec=$video&audioCodec=aac,ac3,eac3&maxAudioChannels=6&allowVideoStreamCopy=true&allowAudioStreamCopy=true" +
            (audio?.let { "&audioStreamIndex=$it" } ?: "") + "&playSessionId=download-$itemId"
    }
}
