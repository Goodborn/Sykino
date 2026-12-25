// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.desktop

import app.sykino.client.data.Jellyfin
import app.sykino.client.data.Session
import app.sykino.json.JSONArray
import app.sykino.json.JSONObject
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import java.io.File
import java.net.InetSocketAddress
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertTrue

/** Downloads cut off at awkward moments still come to their end, with the film whole. */
class DownloadFinishTest {
    private val film = ByteArray(300_000) { (it % 251).toByte() }

    private fun finishes(name: String, part: ByteArray) {
        val dir = kotlin.io.path.createTempDirectory("sykino-dl").toFile()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { ex ->
                if (!ex.requestURI.path.endsWith("/Download")) { ex.sendResponseHeaders(404, -1); ex.close(); return@createContext }
                // as Jellyfin does: part of the file when asked, and 416 when there's nothing after that point
                val from = ex.requestHeaders.getFirst("Range")?.removePrefix("bytes=")?.removeSuffix("-")?.toInt() ?: 0
                if (from >= film.size) { ex.sendResponseHeaders(416, -1); ex.close(); return@createContext }
                ex.sendResponseHeaders(if (from > 0) 206 else 200, (film.size - from).toLong())
                ex.responseBody.use { it.write(film, from, film.size - from) }
            }
            start()
        }
        try {
            val file = File(dir, "f.mkv"); File(dir, "f.mkv.part").writeBytes(part)
            val prefs = FilePrefs(File(dir, "p.json"))
            prefs.putString("index", JSONArray(listOf(JSONObject().put("id", "f").put("file", file.path)
                .put("json", """{"Id":"f","Name":"Film","Type":"Movie"}""").put("poster", "").put("total", film.size).put("done", false))).toString())
            val session = Session(FilePrefs(File(dir, "s.json"))).apply { setServer("http://127.0.0.1:${server.address.port}", "s", "s") }
            val d = DesktopDownloads(prefs)
            runBlocking { d.sync(Jellyfin(session, "Test")) }
            val until = System.currentTimeMillis() + 15_000
            while (d.file("f") == null) { assertTrue(System.currentTimeMillis() < until, "$name: never finished"); Thread.sleep(50) }
            assertContentEquals(film, file.readBytes(), name)
        } finally { server.stop(0); dir.deleteRecursively() }
    }

    @Test fun cutOffHalfway() = finishes("half of it here", film.copyOf(120_000))
    @Test fun closedJustAsItFinished() = finishes("all of it here", film)
    @Test fun moreThanTheFilmHere() = finishes("too much here", film + ByteArray(10))
}
