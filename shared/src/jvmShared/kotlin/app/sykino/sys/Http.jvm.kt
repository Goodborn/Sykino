// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.sys

import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.okhttp.OkHttp

/** One OkHttp for the whole app (its threads and open connections), shared with the players and downloads. */
object JvmHttp {
    val client: okhttp3.OkHttpClient by lazy {
        okhttp3.OkHttpClient.Builder()
            // a page's questions run side by side (OkHttp's own limit is five to one server at a time)
            .dispatcher(okhttp3.Dispatcher().apply { maxRequests = 64; maxRequestsPerHost = 16 })
            .connectTimeout(6, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(30, java.util.concurrent.TimeUnit.SECONDS)
            // a page asks the server a dozen things at once (Home's rows, a film's page), and only five connections
            // were kept open between pages: the rest were made anew each time, which over Tailscale or https is a few
            // round trips each before the first answer
            .connectionPool(okhttp3.ConnectionPool(16, 5, java.util.concurrent.TimeUnit.MINUTES))
            .build()
    }
}

actual fun httpEngine(): HttpClientEngine = OkHttp.create { preconfigured = JvmHttp.client }
