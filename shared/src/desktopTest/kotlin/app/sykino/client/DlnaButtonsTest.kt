// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import app.sykino.client.cast.Dlna
import app.sykino.client.cast.DlnaDevice
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/** A DLNA TV that answers OK to pause and jumps but does nothing: the phone finds out instead of showing it paused. */
class DlnaButtonsTest {
    private fun tv(obeys: Boolean): Pair<HttpServer, DlnaDevice> {
        var state = "PLAYING"
        var pos = "0:10:00"
        val s = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        s.createContext("/avt") { ex ->
            val action = ex.requestHeaders.getFirst("SOAPACTION").substringAfter('#').trimEnd('"')
            val body = ex.requestBody.readBytes().decodeToString()
            if (obeys) when (action) {
                "Pause" -> state = "PAUSED_PLAYBACK"
                "Play" -> state = "PLAYING"
                "Seek" -> pos = Regex("<Target>([^<]*)</Target>").find(body)!!.groupValues[1]
            }
            val out = when (action) {
                "GetTransportInfo" -> "<CurrentTransportState>$state</CurrentTransportState>"
                "GetPositionInfo" -> "<RelTime>$pos</RelTime><TrackDuration>1:40:00</TrackDuration>"
                else -> ""
            }
            val xml = """<?xml version="1.0"?><s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/"><s:Body><u:${action}Response>$out</u:${action}Response></s:Body></s:Envelope>"""
            ex.sendResponseHeaders(200, 0); ex.responseBody.use { it.write(xml.toByteArray()) }
        }
        s.start()
        val base = "http://127.0.0.1:${s.address.port}"
        return s to DlnaDevice("$base/d.xml", "Test TV", null, "127.0.0.1", "$base/avt", null)
    }

    @Test fun ignoredButtonsAreNoticed() = runBlocking {
        val (s, d) = tv(obeys = false)
        try {
            val r = Dlna(d)
            assertTrue(runCatching { r.pause() }.isFailure, "pause the TV ignored counts as not done")
            assertTrue(r.state.value.playing || !r.state.value.started, "not shown as paused: ${r.state.value}")
            assertTrue(runCatching { r.seek(30 * 60_000L) }.isFailure, "a jump the TV ignored counts as not done")
        } finally { s.stop(0) }
    }

    @Test fun obeyedButtonsWork() = runBlocking {
        val (s, d) = tv(obeys = true)
        try {
            val r = Dlna(d)
            r.pause(); assertTrue(!r.state.value.playing)
            r.play(); assertTrue(r.state.value.playing)
            r.seek(30 * 60_000L)
        } finally { s.stop(0) }
    }
}
