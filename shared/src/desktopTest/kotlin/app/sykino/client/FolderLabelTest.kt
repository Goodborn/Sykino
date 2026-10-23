// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import app.sykino.client.data.RootFolder
import app.sykino.client.ui.folderLabel
import kotlin.test.Test
import kotlin.test.assertEquals

/** The folder choice on a yes reads as disks, not container paths. */
class FolderLabelTest {
    private fun f(path: String, free: Long = 0) = RootFolder(1, path, free, true)

    @Test fun names() {
        assertEquals("Movies", folderLabel(f("/movies")))
        assertEquals("Movies (SSD)", folderLabel(f("/moviesssd")))
        assertEquals("Films (HDD)", folderLabel(f("/data/films-hdd/")))
        assertEquals("Ssd", folderLabel(f("/ssd")))
        assertEquals("Movies (SSD) · 271.8 GB free", folderLabel(f("/moviesssd", 271_831_957_504)))
    }
}
