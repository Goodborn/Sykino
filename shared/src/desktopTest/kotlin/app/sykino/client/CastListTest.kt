// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import app.sykino.client.cast.CastFinder
import kotlin.test.Test
import kotlin.test.assertEquals

/** Linux's own search is read right, and a TV heard at several addresses is listed once. */
class CastListTest {
    private val avahi = """
        +;enp8s0;IPv4;Living\032Room;_googlecast._tcp;local
        =;docker0;IPv4;Living\032Room;_googlecast._tcp;local;tv.local;172.17.0.1;8009;"id=abc" "fn=Living Room" "md=Google TV" "ca=4101"
        =;enp8s0;IPv6;Living\032Room;_googlecast._tcp;local;tv.local;fe80::1;8009;"id=abc" "fn=Living Room" "md=Google TV" "ca=4101"
        =;enp8s0;IPv4;Living\032Room;_googlecast._tcp;local;tv.local;192.168.1.40;8009;"id=abc" "fn=Living Room" "md=Google TV" "ca=4101"
        =;enp8s0;IPv4;Kitchen\032speaker;_googlecast._tcp;local;sp.local;192.168.1.41;8009;"id=def" "fn=Kitchen speaker" "md=Google Home" "ca=2052"
    """.trimIndent()

    @Test fun readsLinuxSearch() {
        val found = CastFinder.parseAvahi(avahi)
        assertEquals(3, found.size, "the speaker (no picture) is left out")
        assertEquals("Living Room" to "Google TV", found.first().first to found.first().second.model)
    }

    @Test fun oneEntryPerTv() {
        val one = CastFinder.oneEach(CastFinder.parseAvahi(avahi))
        assertEquals(listOf("192.168.1.40"), one.map { it.second.host })
    }

    private fun dlna(name: String, host: String) = app.sykino.client.cast.DlnaDevice("http://$host:49152/d.xml", name, null, host, "http://$host:49152/avt", null)

    @Test fun chromecastAndDlnaOfOneTvAreOneEntry() {
        // the Chromecast's main address is IPv6, its DLNA player answers on IPv4
        val cast = "Living Room TV" to app.sykino.client.cast.Way.Cast("fe80::1", 8009, "Smart TV Pro", listOf("192.168.1.40"))
        val list = CastFinder.merge(listOf(cast), listOf(dlna("Living Room TV", "192.168.1.40")), emptyList())
        assertEquals(1, list.size, "one entry: $list")
        assertEquals(listOf("Chromecast", "DLNA"), list.single().ways.map { it.label }, "Chromecast is tried first")
        // no shared address at all (the Chromecast heard only at an old one): the same name joins them
        val byName = CastFinder.merge(listOf("Living Room TV" to app.sykino.client.cast.Way.Cast("192.168.1.77", 8009, null)),
            listOf(dlna("Living room TV", "192.168.1.40")), emptyList())
        assertEquals(listOf("Chromecast", "DLNA"), byName.single().ways.map { it.label })
        // two different TVs stay two
        val two = CastFinder.merge(listOf("Living Room TV" to app.sykino.client.cast.Way.Cast("192.168.1.40", 8009, null)),
            listOf(dlna("Bedroom TV", "192.168.1.50")), emptyList())
        assertEquals(2, two.size)
    }
}
