// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import app.sykino.client.data.Monitor
import app.sykino.client.data.findMonitors
import app.sykino.client.data.monitorHosts
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import java.net.InetSocketAddress
import kotlin.test.Test
import kotlin.test.assertEquals

/** Advanced's addresses of Goodiecat and GoodieOffice. */
class FindMonitorsTest {
    private fun server(path: String, answer: String) = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/") { ex ->
            val b = (if (ex.requestURI.path == path) answer else "Not here").toByteArray()
            ex.sendResponseHeaders(if (ex.requestURI.path == path) 200 else 404, b.size.toLong()); ex.responseBody.use { it.write(b) }
        }
        start()
    }

    @Test fun onlyOneThatAnswersAsItselfCounts() = runBlocking {
        val cat = server("/api/goodiecat/hello", """{"goodiecat":true,"name":"A name of their own"}""")
        val office = server("/api/here", """{"address":"192.168.1.4:8095","qr":[]}""")
        val other = server("/", "<title>Something else</title>")
        try {
            // (192.0.2.1 is nobody's address: only the known ports on this PC answer)
            val here = findMonitors(listOf("127.0.0.1"), mapOf(Monitor.Goodiecat to cat.address.port, Monitor.Office to office.address.port))
            assertEquals("http://127.0.0.1:${cat.address.port}", here[Monitor.Goodiecat])
            assertEquals("http://127.0.0.1:${office.address.port}", here[Monitor.Office])
            assertEquals(emptyMap(), findMonitors(listOf("192.0.2.1"), mapOf(Monitor.Goodiecat to cat.address.port)))
            val wrong = findMonitors(listOf("127.0.0.1"), mapOf(Monitor.Goodiecat to other.address.port, Monitor.Office to cat.address.port))
            assertEquals(emptyList(), wrong.values.filter { it.endsWith(":${other.address.port}") || it.endsWith(":${cat.address.port}") })
        } finally { listOf(cat, office, other).forEach { it.stop(0) } }
    }

    @Test fun theHomeAddressIsShownBeforeTheOthers() {
        assertEquals(listOf("192.168.1.4", "100.70.1.2", "films.example.com", "localhost"),
            monitorHosts("http://localhost:8096", listOf("https://films.example.com", "http://100.70.1.2:8096", "http://192.168.1.4:8096"), own = listOf("192.168.1.4")))
        assertEquals(listOf("192.168.1.9", "192.168.1.4"), monitorHosts("http://192.168.1.9:8096", listOf("http://192.168.1.4:8096")))
    }
}
