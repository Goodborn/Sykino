// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import app.sykino.client.data.QBittorrent
import app.sykino.client.data.Service
import app.sykino.client.data.ServiceLink
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * "Hide unfinished downloads" against the test stack's qBittorrent (tools/automation-test-stack.sh, SY_TEST_QBIT*):
 * on and off through its WebUI API, each read back, and what it was put back afterwards. Skipped without them.
 */
class QBittorrentUnfinishedTest {
    private fun env(k: String) = System.getenv(k)

    @Test
    fun switchesTheIncompleteExtension() = runBlocking {
        val url = env("SY_TEST_QBIT") ?: return@runBlocking
        val q = QBittorrent(ServiceLink(Service.QBittorrent, url, user = env("SY_TEST_QBIT_USER"), password = env("SY_TEST_QBIT_PASS")))
        val before = q.unfinishedHidden()
        try {
            assertTrue(q.hideUnfinished(true), "qBittorrent kept it on")
            assertEquals(true, q.preferences().optBoolean(QBittorrent.INCOMPLETE_EXT))
            assertTrue(q.hideUnfinished(false), "qBittorrent kept it off")
            assertEquals(false, q.unfinishedHidden())
            // a fresh client (signs in again) sees the same
            assertTrue(q.hideUnfinished(true))
            val again = QBittorrent(ServiceLink(Service.QBittorrent, url, user = env("SY_TEST_QBIT_USER"), password = env("SY_TEST_QBIT_PASS")))
            assertEquals(true, again.unfinishedHidden())
        } finally {
            q.hideUnfinished(before)
        }
    }
}
