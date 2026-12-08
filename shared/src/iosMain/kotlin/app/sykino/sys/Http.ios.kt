// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.sys

import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.darwin.Darwin

actual fun httpEngine(): HttpClientEngine = Darwin.create {
    configureSession {
        // a page asks the server a dozen things at once
        HTTPMaximumConnectionsPerHost = 16
        // home servers are often plain http on the home network (Info.plist allows local networking)
        waitsForConnectivity = false
    }
}
