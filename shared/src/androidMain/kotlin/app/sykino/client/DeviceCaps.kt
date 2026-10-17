// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import android.content.Context
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.AudioCapabilities

/** What this phone or TV can play itself. */
object DeviceCaps {
    private val decoders by lazy { MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter { !it.isEncoder } }

    private val audioMimes = mapOf(
        "aac" to "audio/mp4a-latm", "mp3" to "audio/mpeg", "mp2" to "audio/mpeg-L2",
        "ac3" to "audio/ac3", "eac3" to "audio/eac3", "truehd" to "audio/true-hd",
        "dts" to "audio/vnd.dts", "dca" to "audio/vnd.dts", "dtshd" to "audio/vnd.dts.hd",
        "flac" to "audio/flac", "opus" to "audio/opus", "vorbis" to "audio/vorbis", "alac" to "audio/alac",
    )
    private val encodings = mapOf("ac3" to C.ENCODING_AC3, "eac3" to C.ENCODING_E_AC3, "truehd" to C.ENCODING_DOLBY_TRUEHD,
        "dts" to C.ENCODING_DTS, "dca" to C.ENCODING_DTS, "dtshd" to C.ENCODING_DTS_HD)

    /**
     * Whether this device can play a film's sound: its own decoder, or (with passthrough on) the
     * soundbar or receiver taking it as it is. If not, the server converts just the sound.
     */
    @OptIn(UnstableApi::class)
    fun canPlayAudio(context: Context, codec: String, passthrough: Boolean): Boolean {
        val c = codec.lowercase()
        if (c.startsWith("pcm")) return true
        val mime = audioMimes[c] ?: return true   // unknown: let the player try
        if (decoders.any { d -> d.supportedTypes.any { it.equals(mime, ignoreCase = true) } }) return true
        val enc = encodings[c] ?: return false
        @Suppress("DEPRECATION")
        return passthrough && runCatching { AudioCapabilities.getCapabilities(context).supportsEncoding(enc) }.getOrDefault(false)
    }

    /**
     * The HDR kinds this device shows as they are, named as Jellyfin names them. HDR10 and HLG
     * always (a device without an HDR screen still decodes them); Dolby Vision only with a Dolby
     * Vision decoder: profile 5 (no HDR10 picture underneath) and profile 8 (on top of HDR10, HLG or SDR).
     * [baseLayer]: the server marks a copied profile 8 picture as plain HEVC (Jellyfin 12.2 and newer), so
     * any HEVC device shows its HDR10, HLG or SDR picture as it is, instead of the server re-encoding it.
     */
    fun pictureRanges(baseLayer: Boolean): List<String> = buildList {
        addAll(listOf("SDR", "HDR10", "HDR10Plus", "HLG"))
        if (MediaCodecInfo.CodecProfileLevel.DolbyVisionProfileDvheStn in dvProfiles) add("DOVI")
        if (MediaCodecInfo.CodecProfileLevel.DolbyVisionProfileDvheSt in dvProfiles || (baseLayer && hevc))
            addAll(listOf("DOVIWithHDR10", "DOVIWithHLG", "DOVIWithSDR", "DOVIWithHDR10Plus"))
    }

    private val dvProfiles: List<Int> by lazy {
        decoders.filter { d -> d.supportedTypes.any { it.equals("video/dolby-vision", ignoreCase = true) } }
            .flatMap { d -> runCatching { d.getCapabilitiesForType("video/dolby-vision").profileLevels.map { it.profile } }.getOrDefault(emptyList()) }
    }

    private val hevc: Boolean by lazy { decoders.any { d -> d.supportedTypes.any { it.equals("video/hevc", ignoreCase = true) } } }
}
