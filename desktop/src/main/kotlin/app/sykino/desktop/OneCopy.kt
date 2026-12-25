// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.desktop

import java.io.File
import java.net.StandardProtocolFamily
import java.net.UnixDomainSocketAddress
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.channels.ServerSocketChannel
import java.nio.channels.SocketChannel
import java.nio.file.StandardOpenOption

/**
 * One Sykino at a time for a person (Sykino and Sykino Beta each their own): opening it again brings the open window
 * to the front. Two at once shared one set of settings, and whichever wrote last undid the other's (a sign-in, a
 * volume, a set-up halfway), and two set-ups could run over each other.
 *
 * The first holds a lock on a file, which the system itself lets go of however Sykino ends, and listens on a socket
 * that's a file too (no port, so no firewall ever asks about it). Whenever any of this doesn't work, Sykino just opens.
 */
internal object OneCopy {
    private var lock: FileChannel? = null
    private var ear: ServerSocketChannel? = null
    private var dir: File? = null
    /** Brings the window to the front (set once there is one). */
    @Volatile var show: (() -> Unit)? = null

    /** True when this Sykino may open; false when one is open already and has come to the front instead. */
    fun first(folder: File = Os.config, patienceMs: Long = 6000): Boolean {
        val until = System.currentTimeMillis() + patienceMs
        runCatching { folder.mkdirs() }
        while (true) {
            val got = runCatching { hold(folder) }.getOrElse { return true }
            if (got) return true
            if (runCatching { ask(folder) }.getOrDefault(false)) return false
            // it's just closing, or it hangs: waited for a moment, then this one opens all the same
            if (System.currentTimeMillis() > until) return true
            Thread.sleep(200)
        }
    }

    @Synchronized private fun hold(folder: File): Boolean {
        val ch = FileChannel.open(File(folder, "open.lock").toPath(), StandardOpenOption.CREATE, StandardOpenOption.WRITE)
        val mine = try { ch.tryLock() } catch (e: java.nio.channels.OverlappingFileLockException) { null } catch (e: Throwable) { ch.close(); throw e }
        if (mine == null) { ch.close(); return false }
        lock = ch; dir = folder
        runCatching { listen(folder) }
        return true
    }

    private fun socket(folder: File) = File(folder, "open.sock")

    private fun listen(folder: File) {
        val at = socket(folder)
        at.delete()   // left behind by one that was stopped hard; nobody else can be on it while the lock is held
        val server = ServerSocketChannel.open(StandardProtocolFamily.UNIX).bind(UnixDomainSocketAddress.of(at.toPath()))
        ear = server
        Thread({
            while (server.isOpen) {
                val c = runCatching { server.accept() }.getOrNull() ?: break
                runCatching { c.use { val s = show; if (s != null) { s(); it.write(ByteBuffer.wrap(byteArrayOf(1))) } } }
            }
        }, "one-copy").apply { isDaemon = true; start() }
    }

    /** Asks the open one to show itself; true when it says it did. */
    private fun ask(folder: File): Boolean {
        val answer = java.util.concurrent.CompletableFuture<Boolean>()
        Thread({
            answer.complete(runCatching {
                SocketChannel.open(UnixDomainSocketAddress.of(socket(folder).toPath())).use { it.read(ByteBuffer.allocate(1)) == 1 }
            }.getOrDefault(false))
        }, "ask-open-one").apply { isDaemon = true; start() }
        return runCatching { answer.get(2, java.util.concurrent.TimeUnit.SECONDS) }.getOrDefault(false)
    }

    /** This one is closing (or starting itself anew): the next may open at once. */
    @Synchronized fun release() {
        show = null
        runCatching { ear?.close() }; ear = null
        if (lock != null) runCatching { dir?.let(::socket)?.delete() }
        runCatching { lock?.close() }; lock = null
    }
}
