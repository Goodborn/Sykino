// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.desktop

import java.awt.Component
import java.awt.datatransfer.DataFlavor
import java.awt.dnd.DnDConstants
import java.awt.dnd.DropTarget
import java.awt.dnd.DropTargetAdapter
import java.awt.dnd.DropTargetDropEvent
import java.io.File

/** Subtitle files dropped on the player's windows (the film, its controls layer or the app window) go to the open film. */
object SubtitleDrop {
    private val extensions = setOf("srt", "ass", "ssa", "vtt", "sub", "sup", "smi")

    /** Set by the player while a film is open. */
    @Volatile var handler: ((List<File>) -> Unit)? = null

    fun isSubtitle(f: File) = f.extension.lowercase() in extensions

    /** Lets [c] take dropped files; only subtitles are used, and only while a film is open. */
    fun install(c: Component) {
        runCatching {
            c.dropTarget = DropTarget(c, DnDConstants.ACTION_COPY, object : DropTargetAdapter() {
                override fun drop(e: DropTargetDropEvent) {
                    val files = runCatching {
                        e.acceptDrop(DnDConstants.ACTION_COPY)
                        @Suppress("UNCHECKED_CAST")
                        (e.transferable.getTransferData(DataFlavor.javaFileListFlavor) as List<File>)
                    }.getOrNull().orEmpty().filter(::isSubtitle)
                    e.dropComplete(files.isNotEmpty())
                    if (files.isNotEmpty()) handler?.invoke(files)
                }
            })
        }
    }
}
