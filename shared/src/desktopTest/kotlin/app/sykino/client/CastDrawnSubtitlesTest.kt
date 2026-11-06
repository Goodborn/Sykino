// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import app.sykino.client.cast.CastPlan
import app.sykino.client.data.Jellyfin
import app.sykino.client.data.Session
import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/**
 * A DLNA TV's one long stream that starts partway, with text subtitles drawn in: each line shows while it's said, not
 * minutes off. Saves 40 s of the stream and the subtitle file to JB_DRAWN_DIR (checked frame by frame there).
 * JB_DRAWN_DIR plus JB_TEST_SERVER (sykino-shots: Tears of Steel has subtitles) / JB_TEST_USER.
 */
class CastDrawnSubtitlesTest {
    @Test fun drawnSubtitlesKeepTime() = runBlocking {
        val dir = System.getenv("JB_DRAWN_DIR")?.let(::File) ?: return@runBlocking
        val server = System.getenv("JB_TEST_SERVER") ?: return@runBlocking
        val api = Jellyfin(Session(MemoryPrefs()).apply { setServer(server, "Test") }, "Cast test")
        assertTrue(api.login(System.getenv("JB_TEST_USER") ?: "Mia", System.getenv("JB_TEST_PASS") ?: "") == null)
        val film = api.library("Movie", 0, term = "Tears of Steel", limit = 3).first.first { it.name == "Tears of Steel" }
        val src = api.item(film.id)!!.sources.first()
        val sub = src.subtitles.first { it.codec == "subrip" }.index
        val startMs = (System.getenv("JB_DRAWN_FROM")?.toLong() ?: 200) * 1000
        val plain = System.getenv("JB_DRAWN_PLAIN") != null
        val m = CastPlan.media(api, film, 1, false, startMs, src.id, null, if (plain) null else sub, server, drawText = true)
        println("drawn=${m.burnt} offset=${m.offsetMs} ${m.url.substringBefore("?")}")
        assertTrue(plain || m.burnt, "subtitles drawn in")
        dir.mkdirs()
        // as the TV gets it: the raw stream, its first part
        val p = ProcessBuilder("curl", "-s", "--max-time", "8", "-o", File(dir, "drawn.ts").path, m.url).inheritIO().start()
        p.waitFor()
        // sound and picture start together (they were 200 s apart: a stream TVs call unsupported)
        fun first(sel: String) = ProcessBuilder("ffprobe", "-v", "error", "-select_streams", sel, "-show_entries", "packet=pts_time",
            "-of", "csv=p=0", "-read_intervals", "%+#1", File(dir, "drawn.ts").path).start().inputStream.bufferedReader().readText()
            .lines().first { it.isNotBlank() }.trim(',').toDouble()
        val v = first("v"); val a = first("a")
        println("picture starts at $v s, sound at $a s")
        assertTrue(kotlin.math.abs(v - a) < 1.0, "picture $v and sound $a start together")
        // the line said at this point in the film is the one drawn (read off the 6th picture: 205 s, one a second)
        if (!plain && File("/usr/bin/tesseract").exists()) {
            val png = File(dir, "at.png")
            ProcessBuilder("ffmpeg", "-y", "-v", "error", "-i", File(dir, "drawn.ts").path, "-map", "0:v", "-frames:v", "1",
                "-vf", "select=gte(n\\,5),crop=iw:ih/3:0:2*ih/3", "-fps_mode", "passthrough", png.path).start().waitFor()
            val said = ProcessBuilder("tesseract", png.path, "-").start().inputStream.bufferedReader().readText()
            println("drawn: ${said.lines().firstOrNull { it.isNotBlank() }}")
            assertTrue("line 52" in said, "at 205 s the 204.0–207.5 s line shows: $said")
        }
        val srt = api.getText("/Videos/${film.id}/${src.id}/Subtitles/$sub/Stream.srt")
        File(dir, "subs.srt").writeText(srt)
        api.stopConversion(app.sykino.client.data.PlayInfo(m.url, m.mediaSourceId, m.playSessionId, 0.0, emptyList(), converted = true))
    }
}
