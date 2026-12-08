// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import app.sykino.sys.JavaRandom
import app.sykino.sys.fmt
import app.sykino.sys.format
import app.sykino.sys.resolveUrl
import app.sykino.sys.stripAccents
import app.sykino.sys.urlDecode
import app.sykino.sys.urlEncode
import app.sykino.sys.webAddress
import kotlin.test.Test
import kotlin.test.assertEquals

/** The helpers every device shares give what the JVM's own classes gave. */
class SysHelpersTest {
    @Test fun printfLikeTheJvm() {
        val cases = listOf<Pair<String, Array<Any?>>>(
            "%d" to arrayOf(42), "%02d" to arrayOf(7), "%02d" to arrayOf(123), "%d:%02d:%02d" to arrayOf(1, 2, 3),
            "%.1f" to arrayOf(1.25), "%.1f" to arrayOf(1.35), "%.1f GB" to arrayOf(12.04), "%.0f MB" to arrayOf(999.5),
            "%.2f" to arrayOf(-0.004), "%s and %s" to arrayOf("a", null), "%02x" to arrayOf(10), "%02x" to arrayOf((-1).toByte()),
            "%,d" to arrayOf(1234567), "%5.1f%%" to arrayOf(3.14159), "%-4s|" to arrayOf("ab"), "%x" to arrayOf(255L),
            "%.1f" to arrayOf(0.05), "%.3f" to arrayOf(2.0005), "%d" to arrayOf(-5L),
        )
        for ((p, a) in cases) assertEquals(String.format(java.util.Locale.ROOT, p, *a), p.fmt(*a), "$p ${a.toList()}")
    }

    @Test fun urlsLikeTheJvm() {
        for (s in listOf("Toy Story", "a+b&c=d/é", "日本", "~*._-", ""))
            assertEquals(java.net.URLEncoder.encode(s, "UTF-8"), urlEncode(s))
        assertEquals("a b+é", urlDecode(java.net.URLEncoder.encode("a b+é", "UTF-8")))
        for (u in listOf("http://192.168.1.5:8096/web/index.html?x=1", "https://name.ts.net", "http://user:pw@host:80/p", "http://[::1]:8096/", "http://host"))
            java.net.URI(u).let { j ->
                val m = webAddress(u)
                assertEquals(j.host, m.host, u); assertEquals(j.port, m.port, u); assertEquals(j.scheme, m.scheme, u)
                assertEquals(j.path, m.path, u); assertEquals(j.query, m.query, u); assertEquals(j.userInfo, m.userInfo, u)
                assertEquals(java.net.URI(j.scheme, j.userInfo, "10.0.0.2", j.port, j.path, j.query, null).toString(), m.rebuild(host = "10.0.0.2"), u)
            }
        assertEquals(java.net.URI("http://h:1/a/b/desc.xml").resolve("ctl/x").toString(), resolveUrl("http://h:1/a/b/desc.xml", "ctl/x"))
        assertEquals(java.net.URI("http://h:1/a/b/desc.xml").resolve("/ctl").toString(), resolveUrl("http://h:1/a/b/desc.xml", "/ctl"))
    }

    @Test fun randomLikeTheJvm() {
        val j = java.util.Random(7); val m = JavaRandom(7)
        repeat(50) { assertEquals(j.nextFloat(), m.nextFloat()); assertEquals(j.nextInt(100), m.nextInt(100)); assertEquals(j.nextDouble(), m.nextDouble()) }
        assertEquals(j.nextGaussian(), m.nextGaussian(), 1e-12)
        assertEquals(j.nextLong(), m.nextLong())
    }

    @Test fun textAndDates() {
        assertEquals("Amelie Ecole", stripAccents("Amélie École"))
        val d = kotlinx.datetime.LocalDate(2026, 12, 8)
        assertEquals(java.time.LocalDate.of(2026, 12, 8).format(java.time.format.DateTimeFormatter.ofPattern("EEEE d MMMM yyyy", java.util.Locale.ENGLISH)),
            d.format("EEEE d MMMM yyyy"))
        assertEquals("08 Dec 26", d.format("dd MMM yy"))
    }
}
