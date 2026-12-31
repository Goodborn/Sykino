// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import app.sykino.client.data.Findable
import app.sykino.client.data.Jellyfin
import app.sykino.client.data.Pictures
import app.sykino.client.data.Session
import app.sykino.client.data.Settings
import app.sykino.client.ui.arrange
import com.sun.net.httpserver.HttpServer
import coil3.request.CachePolicy
import coil3.request.ErrorResult
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.net.InetSocketAddress
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import okio.Path.Companion.toOkioPath
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/** Top new releases: only ever Seerr's list, and its posters show whatever the connection. */
class TopRowTest {
    /** A Jellyfin full of new films and no Seerr: its films show in their own rows, never as Top new releases. */
    @Test
    fun withNoSeerrThereIsNoSuchRow() {
        val films = (1..12).joinToString(",") { """{"Id":"film$it","Name":"New film $it","Type":"Movie","ProductionYear":2026}""" }
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { ex ->
                val path = ex.requestURI.path
                val body = when {
                    path == "/UserViews" -> """{"Items":[{"Id":"lib","Name":"Films","CollectionType":"movies"}]}"""
                    path == "/Items/Latest" -> "[$films]"
                    path == "/Items" && "IsPlayed" !in ex.requestURI.query && "IsResumable" !in ex.requestURI.query -> """{"Items":[$films],"TotalRecordCount":12}"""
                    else -> """{"Items":[],"TotalRecordCount":0}"""
                }.toByteArray()
                ex.sendResponseHeaders(200, body.size.toLong())
                ex.responseBody.use { it.write(body) }
            }
            start()
        }
        try {
            val prefs = ScreensTest.MemoryPrefs().apply {
                putString("serverUrl", "http://127.0.0.1:${server.address.port}"); putString("serverId", "s"); putString("token", "t")
                putString("userId", "u1"); putString("userName", "Mia"); putString("deviceId", "pc")
            }
            val rows = runBlocking { Jellyfin(Session(prefs), "Test").homeRowsOrNull() }.orEmpty()
            assertEquals(listOf("recent-lib"), arrange(rows, null, Settings.HomeRowKind.entries.toList()).map { it.key })
        } finally { server.stop(0) }
    }

    /** A poster fetched by way of Seerr's relay is found again, with no network, under TMDB's address or another relay's. */
    @Test
    fun aKeptPosterShowsWithSeerrOutOfReach() = runBlocking {
        val png = ByteArrayOutputStream().also { javax.imageio.ImageIO.write(BufferedImage(4, 6, BufferedImage.TYPE_INT_RGB), "png", it) }.toByteArray()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { ex -> ex.sendResponseHeaders(200, png.size.toLong()); ex.responseBody.use { it.write(png) } }
            start()
        }
        val dir = Files.createTempDirectory("sykino-pictures").toFile()
        val context = coil3.PlatformContext.INSTANCE
        val loader = Pictures.loader(context, dir.toOkioPath())
        try {
            fun ask(url: String, network: Boolean) = ImageRequest.Builder(context).data(url).memoryCachePolicy(CachePolicy.DISABLED)
                .networkCachePolicy(if (network) CachePolicy.ENABLED else CachePolicy.DISABLED).build()
            val path = "w342/kept.png"
            assertIs<ErrorResult>(loader.execute(ask(Findable.IMAGES + path, network = false)), "not on the device yet")
            assertIs<SuccessResult>(loader.execute(ask("http://127.0.0.1:${server.address.port}/imageproxy/tmdb/t/p/$path", network = true)))
            assertIs<SuccessResult>(loader.execute(ask(Findable.IMAGES + path, network = false)), "under TMDB's own address")
            assertIs<SuccessResult>(loader.execute(ask("http://10.0.0.9:5055/imageproxy/tmdb/t/p/$path", network = false)), "by another relay")
        } finally {
            server.stop(0); loader.shutdown(); dir.deleteRecursively()
        }
        Unit
    }
}
