// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.desktop

import java.io.File
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermissions

/**
 * Writes this file whole, for this person's eyes only: filled beside it, put on the disk for real (a power cut a
 * moment later finds either the old file or the new one, never an empty one), then swapped in in one step.
 */
internal fun File.writeSafely(fill: (OutputStream) -> Unit) {
    val tmp = File(absoluteFile.parentFile, "$name.tmp")
    // private from the moment it's there; Windows keeps a profile's folder private by itself
    runCatching {
        tmp.delete()
        Files.createFile(tmp.toPath(), PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")))
    }
    java.io.FileOutputStream(tmp).use { out ->
        fill(out)
        out.flush()
        runCatching { out.fd.sync() }
    }
    runCatching { Files.setPosixFilePermissions(tmp.toPath(), PosixFilePermissions.fromString("rw-------")) }
    // Windows refuses for a moment while a virus scanner or a backup looks at the file: tried again
    var problem: Throwable? = null
    repeat(4) { i ->
        if (i > 0) Thread.sleep(50L * i)
        problem = runCatching { Files.move(tmp.toPath(), toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE) }
            // a folder that can't swap a file in one step (some network shares): the plain way
            .recoverCatching { Files.move(tmp.toPath(), toPath(), StandardCopyOption.REPLACE_EXISTING) }.exceptionOrNull() ?: return
    }
    problem?.let { throw it }
}

internal fun File.writeSafely(text: String) = writeSafely { it.write(text.toByteArray()) }

/** The lines a program printed last (written by its reader's thread, read by the set-up's). */
internal class LastLines(private val keep: Int = 40) {
    private val lines = ArrayDeque<String>()
    @Synchronized fun add(line: String) { lines.addLast(line); if (lines.size > keep) lines.removeFirst() }
    @Synchronized fun clear() = lines.clear()
    /** All of them in lower case, to look for a cause in. */
    @Synchronized fun text() = lines.joinToString("\n").lowercase()
}
