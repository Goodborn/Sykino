// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import app.sykino.client.data.Identify
import app.sykino.client.data.Jellyfin
import app.sykino.client.data.Session
import app.sykino.client.data.objects
import kotlinx.coroutines.runBlocking
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Edit → Backdrop on the automation test stack's Jellyfin (SY_TEST_JELLYFIN): one from the databases, sharpest first,
 * then one from this computer; each time it's the only backdrop left, so every app shows it. Skipped without it.
 */
class BackdropStackTest {
    @Test
    fun replacesTheBackdrop() = runBlocking {
        val server = System.getenv("SY_TEST_JELLYFIN") ?: return@runBlocking
        val api = Jellyfin(Session(MemoryPrefs()).apply { setServer(server, "test") }, "test")
        assertNull(api.login("owner", "owner-pass"))
        val film = api.library("Movie", 0).first.first { it.name.startsWith("Toy Story") }
        val identify = Identify(api)
        suspend fun backdrops() = api.getArr("/Items/${film.id}/Images").objects().filter { it.optString("ImageType") == "Backdrop" }

        val offered = identify.pictures(film, Identify.BACKDROP)
        assertTrue(offered.isNotEmpty(), "the databases offer backdrops")
        assertEquals(offered.map { it.width }.sortedDescending(), offered.map { it.width }, "sharpest first")
        val pick = offered.first()
        identify.usePicture(film, pick.url, Identify.BACKDROP)
        var now = backdrops()
        assertEquals(1, now.size, "only the new one")
        assertEquals(pick.width, now.first().optInt("Width"))
        assertEquals(identify.currentSize(film, Identify.BACKDROP), "${pick.width}×${pick.height}")

        // one from this computer: a plain 1920×1080 picture
        val img = BufferedImage(1920, 1080, BufferedImage.TYPE_INT_RGB).apply { createGraphics().apply { color = java.awt.Color(30, 60, 90); fillRect(0, 0, 1920, 1080); dispose() } }
        val bytes = ByteArrayOutputStream().also { ImageIO.write(img, "png", it) }.toByteArray()
        identify.uploadPicture(film, bytes, "image/png", Identify.BACKDROP)
        now = backdrops()
        assertEquals(1, now.size)
        assertEquals(1920, now.first().optInt("Width"))
        // the item now points at it (a new tag, so every device fetches the new picture)
        assertNotNull(api.item(film.id))
        // and back to the sharpest from the databases
        identify.usePicture(film, pick.url, Identify.BACKDROP)
        println("backdrop: ${film.name} ${offered.size} offered, now ${identify.currentSize(film, Identify.BACKDROP)}")
    }
}
