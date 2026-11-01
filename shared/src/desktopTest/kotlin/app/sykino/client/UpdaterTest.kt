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
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** GitHub (the main update source) and the home service are both asked: the newer release wins, a tie goes home. */
class UpdaterTest {
    private val stands = mutableListOf<HttpServer>()

    @AfterTest fun done() { System.clearProperty("jb.update.primary"); stands.forEach { it.stop(0) } }

    private fun standIn(body: String?): String {
        val s = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        s.createContext("/") { x ->
            val bytes = (if (x.requestURI.path.endsWith("/version.json") && body != null) body else "").toByteArray()
            x.sendResponseHeaders(if (bytes.isEmpty()) 404 else 200, if (bytes.isEmpty()) -1 else bytes.size.toLong())
            if (bytes.isNotEmpty()) x.responseBody.use { it.write(bytes) }
            x.close()
        }
        s.start(); stands += s
        return "http://127.0.0.1:${s.address.port}/releases/latest/download/"
    }

    private fun api(server: String) = Jellyfin(Session(MemoryPrefs()).apply { setServer(server, "test") }, "test")

    @Test
    fun mainSourceFirst() = runBlocking {
        val base = standIn("""{"app":{"versionCode":999999999,"versionName":"9.9","apk":"Sykino.apk","sha256":"aa"},
            "pc":{"versionCode":999999999,"versionName":"9.9","file":"sykino-9.9-1-x86_64.pkg.tar.zst","sig":"sykino-9.9-1-x86_64.pkg.tar.zst.sig","sha256":"bb"}}""")
        System.setProperty("jb.update.primary", base)
        val u = assertNotNull(Updater.check(api("http://127.0.0.1:9"), "linux", 1))
        assertEquals("9.9", u.versionName)
        assertEquals(base + "sykino-9.9-1-x86_64.pkg.tar.zst", u.apkUrl)
        assertEquals(base + "sykino-9.9-1-x86_64.pkg.tar.zst.sig", u.sigUrl)
        val phone = assertNotNull(Updater.check(api("http://127.0.0.1:9"), "android", 1))
        assertEquals(base + "Sykino.apk", phone.apkUrl)
    }

    private fun release(code: Int) = """{"app":{"versionCode":$code,"versionName":"v$code","apk":"Sykino.apk"}}"""

    @Test
    fun newerOfBoth() = runBlocking {
        suspend fun pick(github: String?, home: String?): String? {
            val main = standIn(github).also { System.setProperty("jb.update.primary", it) }
            val u = Updater.check(api("http://127.0.0.1:9"), "android", 1, from = listOf(main, standIn(home)))
            return u?.let { (if (it.apkUrl.startsWith(main)) "github " else "home ") + it.versionName }
        }
        assertEquals("home v7", pick(release(5), release(7)), "GitHub behind the home service")
        assertEquals("github v9", pick(release(9), release(7)), "the home service behind GitHub")
        assertEquals("home v7", pick(release(7), release(7)), "a tie goes to the closer one")
        assertEquals("home v7", pick(null, release(7)), "GitHub not answering")
        assertEquals("github v9", pick(release(9), null), "no home service")
        assertEquals(null, pick(null, null))
        val main = standIn(null).also { System.setProperty("jb.update.primary", it) }
        assertFalse(Updater.lookup(api("http://127.0.0.1:9"), "android", 1, from = listOf(main, standIn(null))).reached)
    }

    @Test
    fun betaAsksOnlyBetaReleases() {
        val session = api("http://192.168.1.5:8096").session
        val beta = Updater.sources(session, beta = true)
        assertEquals(Updater.GITHUB_BETA, beta.first())
        assertTrue(beta.drop(1).all { it.endsWith("/beta/") }, "every home source's beta/ folder: $beta")
        val stable = Updater.sources(session)
        assertEquals(Updater.GITHUB, stable.first())
        assertTrue(stable.none { "beta" in it }, "Sykino never asks the beta releases: $stable")
    }

    @Test
    fun fallsBackWhenMainIsMissing() = runBlocking {
        // the home update service on this PC (only when it's running here)
        val home = System.getenv("JB_TEST_SERVER") ?: return@runBlocking
        System.setProperty("jb.update.primary", standIn(null))
        val u = Updater.check(api(home), "linux", 1)
        assertTrue(u != null && u.apkUrl.contains(":8097/"), "came from the home service: ${u?.apkUrl}")
    }
}
