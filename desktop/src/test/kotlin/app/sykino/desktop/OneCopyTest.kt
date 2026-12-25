// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.desktop

import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class OneCopyTest {
    /** Another program holding the lock, as another Sykino would (a lock is per process, so it takes a real one). */
    private fun other(dir: File): Process? {
        val python = listOf("/usr/bin/python3").firstOrNull { File(it).canExecute() } ?: return null
        val p = ProcessBuilder(python, "-c", """
import fcntl,socket,sys,os
f=open(sys.argv[1]+'/open.lock','w'); fcntl.lockf(f,fcntl.LOCK_EX)
s=socket.socket(socket.AF_UNIX); s.bind(sys.argv[1]+'/open.sock'); s.listen(5)
print('up',flush=True)
while True:
    c,_=s.accept()
    if sys.argv[2]=='answers': c.send(b'\x01')
    c.close()
""", dir.path, if (dir.name.endsWith("hangs")) "silent" else "answers").start()
        assertEquals("up", p.inputStream.bufferedReader().readLine())
        return p
    }

    @Test fun theSecondOneGivesWayAndTheFirstOpensAgainAfterwards() {
        val dir = Files.createTempDirectory("one").toFile()
        val p = other(dir) ?: return
        try { assertEquals(false, OneCopy.first(dir, 1500), "one is open and showed itself") } finally { p.destroyForcibly().waitFor() }
        // stopped hard: its files are left, and don't keep the next one out
        assertTrue(OneCopy.first(dir, 1500))
        OneCopy.release()
        assertTrue(OneCopy.first(dir, 1500), "and again after closing properly")
        OneCopy.release(); dir.deleteRecursively()
    }

    @Test fun oneThatHangsNeverKeepsSykinoClosed() {
        val dir = Files.createTempDirectory("one-hangs").toFile().let { File(it, "x-hangs").apply { mkdirs() } }
        val p = other(dir) ?: return
        try { assertTrue(OneCopy.first(dir, 1000)) } finally { p.destroyForcibly().waitFor(); OneCopy.release(); dir.deleteRecursively() }
    }

    @Test fun aSavedFileIsWholeAndPrivate() {
        val f = File(Files.createTempDirectory("safe").toFile(), "keys.json")
        f.writeSafely("one"); f.writeSafely("two")
        assertEquals("two", f.readText())
        assertEquals("rw-------", java.nio.file.attribute.PosixFilePermissions.toString(Files.getPosixFilePermissions(f.toPath())))
        assertEquals(listOf("keys.json"), f.parentFile.list()!!.toList())
    }
}
