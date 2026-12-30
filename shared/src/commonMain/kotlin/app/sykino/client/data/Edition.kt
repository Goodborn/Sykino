// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.data

import kotlin.concurrent.Volatile

/** Which Sykino this is: the one from Google Play leaves out everything that finds or downloads films for the server. */
object Edition {
    /**
     * False in the Google Play version (its manifest says so, app/src/play): requests stay, with their yes and no, but the
     * sources, the download programs, direct downloads and picking a copy aren't there. Everything a screen or a background
     * look gets from [automationKeys] is already without them.
     */
    @Volatile var downloadTools = true

    /** Whether this version shows and connects [s]. */
    fun has(s: Service) = downloadTools || s == Service.Seerr
}
