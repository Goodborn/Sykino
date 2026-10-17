// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import app.sykino.client.data.Jellyfin
import app.sykino.client.data.Session
import app.sykino.client.data.Updater
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import kotlinx.coroutines.runBlocking
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Updates come from the newest release on GitHub (a stand-in here), for every app. */
class UpdaterTest {
    private val stands = mutableListOf<HttpServer>()

    @AfterTest fun done() { System.clearProperty("jb.update.source"); stands.forEach { it.stop(0) } }

    private fun standIn(body: String?): String {
        val s = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        s.createContext("/") { x ->
            val bytes = (if (x.requestURI.path.endsWith("/version.json") && body != null) body else "").toByteArray()
            x.sendResponseHeaders(if (bytes.isEmpty()) 404 else 200, if (bytes.isEmpty()) -1 else bytes.size.toLong())
            if (bytes.isNotEmpty()) x.responseBody.use { it.write(bytes) }
            x.close()
        }
        s.start(); stands += s
        return "http://127.0.0.1:${s.address.port}/releases/latest/download/".also { System.setProperty("jb.update.source", it) }
    }

    // no server needed: an app still on the server screen gets its updates too
    private fun api() = Jellyfin(Session(MemoryPrefs()), "test")

    @Test
    fun readsTheNewestRelease() = runBlocking {
        val base = standIn("""{"app":{"versionCode":999999999,"versionName":"9.9","apk":"Sykino.apk","sha256":"aa"},
            "pc":{"versionCode":999999999,"versionName":"9.9","file":"sykino-9.9-1-x86_64.pkg.tar.zst","sig":"sykino-9.9-1-x86_64.pkg.tar.zst.sig","sha256":"bb"}}""")
        val u = assertNotNull(Updater.check(api(), "linux", 1))
        assertEquals("9.9", u.versionName)
        assertEquals(base + "sykino-9.9-1-x86_64.pkg.tar.zst", u.apkUrl)
        assertEquals(base + "sykino-9.9-1-x86_64.pkg.tar.zst.sig", u.sigUrl)
        assertEquals(base + "Sykino.apk", assertNotNull(Updater.check(api(), "android", 1)).apkUrl)
        assertNull(Updater.check(api(), "android", 999999999), "already on the newest")
        assertTrue(!Updater.unreachable)
    }

    @Test
    fun saysWhenGitHubCantBeReached() = runBlocking {
        standIn(null)
        assertNull(Updater.check(api(), "android", 1))
        assertTrue(Updater.unreachable)
    }
}
