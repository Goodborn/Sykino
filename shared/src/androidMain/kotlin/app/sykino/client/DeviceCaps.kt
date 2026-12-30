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
import app.sykino.client.data.DeviceAbilities
import app.sykino.client.data.DeviceAbilities.Ability
import app.sykino.client.data.DeviceAbilities.Level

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

    /** Whether the decoder called [name] plays Dolby Atmos itself, not just the surround sound under it. */
    fun decodesAtmos(name: String): Boolean = decoders.any { d -> d.name == name && d.supportedTypes.any { it.equals("audio/eac3-joc", ignoreCase = true) } }

    /**
     * The HDR kinds this device shows as they are, named as Jellyfin names them. HDR10 and HLG
     * always (a device without an HDR screen still decodes them); Dolby Vision only with a Dolby
     * Vision decoder: profile 5 (no HDR10 picture underneath) and profile 8 (on top of HDR10, HLG or SDR).
     * [baseLayer]: the server marks a copied profile 8 picture as plain HEVC (Jellyfin 12.2 and newer), so
     * any HEVC device shows its HDR10, HLG or SDR picture as it is, instead of the server re-encoding it.
     */
    fun pictureRanges(baseLayer: Boolean, dolbyVision: Boolean = true): List<String> = buildList {
        addAll(listOf("SDR", "HDR10", "HDR10Plus", "HLG"))
        // [dolbyVision] off (Settings' No Dolby Vision): only the picture under it, which any HEVC decoder shows
        if (dolbyVision && MediaCodecInfo.CodecProfileLevel.DolbyVisionProfileDvheStn in dvProfiles) add("DOVI")
        if ((dolbyVision && MediaCodecInfo.CodecProfileLevel.DolbyVisionProfileDvheSt in dvProfiles) || ((baseLayer || !dolbyVision) && hevc))
            addAll(listOf("DOVIWithHDR10", "DOVIWithHLG", "DOVIWithSDR", "DOVIWithHDR10Plus"))
    }

    private val dvProfiles: List<Int> by lazy {
        decoders.filter { d -> d.supportedTypes.any { it.equals("video/dolby-vision", ignoreCase = true) } }
            .flatMap { d -> runCatching { d.getCapabilitiesForType("video/dolby-vision").profileLevels.map { it.profile } }.getOrDefault(emptyList()) }
    }

    private val hevc: Boolean by lazy { decoders.any { d -> d.supportedTypes.any { it.equals("video/hevc", ignoreCase = true) } } }

    /** A decoder made by the chip (not the processor doing the work). */
    private fun MediaCodecInfo.hardware(): Boolean =
        if (android.os.Build.VERSION.SDK_INT >= 29) isHardwareAccelerated
        else !name.lowercase().let { it.startsWith("omx.google.") || it.startsWith("c2.android.") || it.contains(".sw.") || it.contains("ffmpeg") }

    private fun decodersFor(mime: String) = decoders.filter { d -> d.supportedTypes.any { it.equals(mime, ignoreCase = true) } }

    /** The biggest picture [d] decodes of [mime]: "8K", "4K", "1080p", "720p". */
    private fun biggest(d: MediaCodecInfo, mime: String): String? = runCatching {
        val v = d.getCapabilitiesForType(mime).videoCapabilities ?: return null
        when {
            v.isSizeSupported(7680, 4320) -> "8K"
            v.isSizeSupported(3840, 2160) -> "4K"
            v.isSizeSupported(1920, 1080) -> "1080p"
            else -> "${v.supportedHeights.upper}p"
        }
    }.getOrNull()

    private val sizeRank = listOf("8K", "4K", "1080p")

    /** One picture format: hardware first (and its biggest size), else the processor, else the server converts it. */
    private fun video(name: String, mime: String, profile: Int? = null): Ability {
        val all = decodersFor(mime).filter { d -> profile == null ||
            runCatching { d.getCapabilitiesForType(mime).profileLevels.any { it.profile == profile } }.getOrDefault(false) }
        if (all.isEmpty()) return Ability(name, Level.No, "Server converts it")
        fun best(list: List<MediaCodecInfo>) = list.mapNotNull { biggest(it, mime) }.minByOrNull { sizeRank.indexOf(it).let { i -> if (i < 0) 99 else i } }
        val hw = all.filter { it.hardware() }
        return if (hw.isNotEmpty()) Ability(name, Level.Full, listOfNotNull("Hardware", best(hw)?.let { "up to $it" }).joinToString(", "))
            else Ability(name, Level.Software, listOfNotNull("Processor", best(all)?.let { "up to $it" }).joinToString(", "))
    }

    /** Everything this device plays itself, for the "This device" page. */
    @OptIn(UnstableApi::class)
    fun abilities(context: Context): DeviceAbilities {
        val dm = context.getSystemService(Context.DISPLAY_SERVICE) as android.hardware.display.DisplayManager
        val display = dm.getDisplay(android.view.Display.DEFAULT_DISPLAY)
        val mode = display?.mode
        val screen = mode?.let { "${maxOf(it.physicalWidth, it.physicalHeight)} × ${minOf(it.physicalWidth, it.physicalHeight)} · ${Math.round(it.refreshRate)} Hz" }
        val rates = display?.supportedModes?.filter { m -> mode != null && m.physicalWidth == mode.physicalWidth && m.physicalHeight == mode.physicalHeight }
            ?.map { Math.round(it.refreshRate * 100) / 100f }?.distinct()?.sorted()
            ?.takeIf { it.size > 1 }?.joinToString(", ") { r -> if (r % 1f == 0f) r.toInt().toString() else "%.2f".format(java.util.Locale.US, r) }?.let { "$it Hz" }
        @Suppress("DEPRECATION")
        val hdrTypes = runCatching { display?.hdrCapabilities?.supportedHdrTypes?.toList() }.getOrNull().orEmpty()
        val hdrScreen = android.view.Display.HdrCapabilities.HDR_TYPE_HDR10 in hdrTypes

        val hevc10 = MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10
        val pictures = listOf(
            video("H.264", "video/avc"),
            video("HEVC", "video/hevc"),
            video("HEVC 10-bit", "video/hevc", hevc10),
            video("AV1", "video/av01"),
            video("VP9", "video/x-vnd.on2.vp9"),
            video("MPEG-2", "video/mpeg2"),
            video("VC-1", "video/wvc1"),
        )
        val decodes10 = pictures[2].level != Level.No
        fun hdr(name: String, type: Int, otherwise: String): Ability = when {
            type in hdrTypes -> Ability(name, Level.Full, "Your screen shows it")
            decodes10 -> Ability(name, Level.Helped, otherwise)
            else -> Ability(name, Level.No, "Server converts it")
        }
        val dvDecoder = decodersFor("video/dolby-vision").isNotEmpty()
        val dv = when {
            dvDecoder && android.view.Display.HdrCapabilities.HDR_TYPE_DOLBY_VISION in hdrTypes -> Ability("Dolby Vision", Level.Full, "Your screen shows it")
            dvDecoder -> Ability("Dolby Vision", Level.Helped, "Decoded, shown as your screen can")
            decodes10 -> Ability("Dolby Vision", Level.Helped, if (hdrScreen) "Its HDR10 picture" else "Its picture, in plain colour")
            else -> Ability("Dolby Vision", Level.No, "Server converts it")
        }
        val ranges = listOf(
            hdr("HDR10", android.view.Display.HdrCapabilities.HDR_TYPE_HDR10, "Shown in plain colour"),
            hdr("HDR10+", android.view.Display.HdrCapabilities.HDR_TYPE_HDR10_PLUS, if (hdrScreen) "Shown as HDR10" else "Shown in plain colour"),
            dv,
            hdr("HLG", android.view.Display.HdrCapabilities.HDR_TYPE_HLG, "Shown in plain colour"),
        )

        @Suppress("DEPRECATION")
        val out = runCatching { AudioCapabilities.getCapabilities(context) }.getOrNull()
        fun passes(enc: Int) = runCatching { out?.supportsEncoding(enc) == true }.getOrDefault(false)
        fun sound(name: String, mime: String, enc: Int? = null): Ability = when {
            enc != null && passes(enc) -> Ability(name, Level.Full, "To your soundbar or receiver")
            decodersFor(mime).isNotEmpty() -> Ability(name, Level.Full, "This device plays it")
            else -> Ability(name, Level.Helped, "Server converts the sound")
        }
        val sounds = listOf(
            sound("AAC", "audio/mp4a-latm"),
            sound("Dolby Digital", "audio/ac3", C.ENCODING_AC3),
            sound("Dolby Digital+", "audio/eac3", C.ENCODING_E_AC3),
            sound("Dolby Atmos", "audio/eac3-joc", C.ENCODING_E_AC3_JOC),
            sound("Dolby TrueHD", "audio/true-hd", C.ENCODING_DOLBY_TRUEHD),
            sound("DTS", "audio/vnd.dts", C.ENCODING_DTS),
            sound("DTS-HD", "audio/vnd.dts.hd", C.ENCODING_DTS_HD),
            sound("FLAC", "audio/flac"),
            sound("Opus", "audio/opus"),
            sound("MP3", "audio/mpeg"),
        )
        val maker = android.os.Build.MANUFACTURER.orEmpty().replaceFirstChar { it.uppercase() }
        val model = android.os.Build.MODEL.orEmpty()
        val device = listOf(if (model.startsWith(maker, ignoreCase = true)) model else "$maker $model".trim(),
            "Android ${android.os.Build.VERSION.RELEASE}").filter { it.isNotBlank() }.joinToString(" · ")
        return DeviceAbilities(device, screen, rates, channels = runCatching { out?.maxChannelCount ?: 0 }.getOrDefault(0),
            groups = listOf(DeviceAbilities.Group("Picture", pictures), DeviceAbilities.Group("HDR", ranges), DeviceAbilities.Group("Sound", sounds)))
    }
}
