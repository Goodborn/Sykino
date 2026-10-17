// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.desktop

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The next episode, started by itself when one ends, plays. At the end mpv pauses on the last
 * picture, and the next episode used to open paused too: it never started, and the player said
 * "Your connection is slow" until the episode was opened again. Needs libmpv and ffmpeg.
 */
class NextEpisodeTest {
    private fun clip(dir: File, name: String) = File(dir, name).also {
        val p = ProcessBuilder("ffmpeg", "-loglevel", "error", "-f", "lavfi", "-i", "testsrc2=size=160x90:rate=24:duration=2",
            "-c:v", "libx264", "-preset", "ultrafast", it.path).redirectErrorStream(true).start()
        check(p.waitFor() == 0) { p.inputStream.bufferedReader().readText() }
    }

    private fun waitFor(what: String, check: () -> Boolean) {
        val until = System.currentTimeMillis() + 10_000
        while (!check()) { assertTrue(System.currentTimeMillis() < until, "timed out waiting: $what"); Thread.sleep(100) }
    }

    @Test fun nextEpisodePlaysAfterTheLastOneEnded() {
        val dir = kotlin.io.path.createTempDirectory("sykino-next").toFile()
        val engine = MpvEngine(mapOf("vo" to "null", "ao" to "null"))
        try {
            engine.awaitReady()
            engine.load(clip(dir, "e1.mkv").path, 0.0)
            waitFor("the first episode to end") { engine.flag("eof-reached") }
            assertEquals("yes", engine.get("pause"), "mpv pauses on the last picture (keep-open)")

            engine.load(clip(dir, "e2.mkv").path, 0.0)
            waitFor("the next episode to play") { (engine.double("time-pos") ?: 0.0) > 0.5 }
            assertEquals("no", engine.get("pause"))
        } finally {
            engine.destroy()
            dir.deleteRecursively()
        }
    }
}
