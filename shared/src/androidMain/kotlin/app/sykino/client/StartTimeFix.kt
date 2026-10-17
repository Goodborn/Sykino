// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import java.io.ByteArrayOutputStream

/**
 * When the server converts the sound, the first piece of the stream starts the sound a hair before
 * zero (the encoder's warm-up), and the player refuses a start time below zero. This reads just the
 * small header at the front of each piece and moves such a start to zero; the picture and sound
 * themselves pass through untouched.
 */
@OptIn(UnstableApi::class)
class StartTimeFix(private val inner: DataSource) : DataSource {
    private var head: ByteArray? = null
    private var headPos = 0

    override fun addTransferListener(transferListener: TransferListener) = inner.addTransferListener(transferListener)

    override fun open(dataSpec: DataSpec): Long {
        val length = inner.open(dataSpec)
        head = null; headPos = 0
        if (dataSpec.position == 0L && dataSpec.uri.path?.endsWith(".mp4") == true) head = readHead()
        return length
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        val h = head
        if (h != null && headPos < h.size) {
            val n = minOf(length, h.size - headPos)
            System.arraycopy(h, headPos, buffer, offset, n)
            headPos += n
            return n
        }
        return inner.read(buffer, offset, length)
    }

    override fun getUri(): Uri? = inner.uri
    override fun getResponseHeaders(): Map<String, List<String>> = inner.responseHeaders
    override fun close() { head = null; inner.close() }

    /** The boxes before the picture and sound (up to and including "moof"), with the start times fixed. */
    private fun readHead(): ByteArray {
        val out = ByteArrayOutputStream()
        while (true) {
            val header = readUpTo(8)
            out.write(header)
            if (header.size < 8) break
            val size = u32(header, 0)
            val type = String(header, 4, 4, Charsets.ISO_8859_1)
            // only the small boxes in front; the picture and sound ("mdat") stream straight through
            if (size < 8 || size > 4_000_000 || type !in setOf("styp", "sidx", "prft", "emsg", "moof")) break
            val box = header + readUpTo((size - 8).toInt())
            if (type == "moof") fixStarts(box, 8, box.size)
            out.write(box, 8, box.size - 8)
            if (type == "moof" || box.size < size) break
        }
        return out.toByteArray()
    }

    /** moof > traf > tfdt: a start below zero (version 1, top bit set) becomes zero. */
    private fun fixStarts(b: ByteArray, from: Int, to: Int) {
        var at = from
        while (at + 8 <= to) {
            val size = u32(b, at).toInt()
            if (size < 8 || at + size > to) return
            when (String(b, at + 4, 4, Charsets.ISO_8859_1)) {
                "traf" -> fixStarts(b, at + 8, at + size)
                "tfdt" -> if (size >= 20 && b[at + 8].toInt() == 1 && b[at + 12] < 0) b.fill(0, at + 12, at + 20)
            }
            at += size
        }
    }

    private fun readUpTo(n: Int): ByteArray {
        val buf = ByteArray(n)
        var got = 0
        while (got < n) {
            val r = inner.read(buf, got, n - got)
            if (r == C.RESULT_END_OF_INPUT) break
            got += r
        }
        return if (got == n) buf else buf.copyOf(got)
    }

    private fun u32(b: ByteArray, at: Int): Long =
        ((b[at].toLong() and 0xFF) shl 24) or ((b[at + 1].toLong() and 0xFF) shl 16) or
            ((b[at + 2].toLong() and 0xFF) shl 8) or (b[at + 3].toLong() and 0xFF)

    class Factory(private val inner: DataSource.Factory) : DataSource.Factory {
        override fun createDataSource(): DataSource = StartTimeFix(inner.createDataSource())
    }
}
