// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.sykino.client.data.Jellyfin
import app.sykino.client.data.SubtitleHelp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * The player's "Fix timing for me" and "Translate" (admins with Bazarr only, see [SubtitleHelp]): what's going on,
 * in words, for the subtitles panel. The work goes on while the panel is closed; the player starts the film again at
 * the same moment once it's done, so the fixed or new subtitles show.
 */
class SubtitleTools(private val api: Jellyfin, private val scope: CoroutineScope) {
    private var help: SubtitleHelp? = null
    /** Bazarr can help here. */
    var available by mutableStateOf(false); private set
    /** The language subtitles get translated into (two letters), once known. */
    var wanted by mutableStateOf<String?>(null); private set
    /** What's under way, e.g. "Listening to the film…"; null when nothing is. */
    var busy by mutableStateOf<String?>(null); private set
    /** How the last try went, for the panel; cleared when the next one starts. */
    var note by mutableStateOf<String?>(null); private set
    private var job: Job? = null

    init {
        scope.launch {
            val h = SubtitleHelp.forAdmin(api) ?: return@launch
            help = h; wanted = h.wanted(); available = true
        }
    }

    /** [onDone]: start the film again here, the subtitles now in time. */
    fun fix(itemId: String, sourceId: String?, index: Int, onDone: () -> Unit) {
        val h = help ?: return
        if (busy != null) return
        busy = "Listening to the film…"; note = null
        job = scope.launch {
            try { h.fixTiming(itemId, sourceId, index); note = "Fixed. The subtitles now follow the speech."; onDone() }
            catch (e: SubtitleHelp.Trouble) { note = e.message }
            catch (e: Exception) { note = "That didn't work. Try again later." }
            finally { busy = null }
        }
    }

    /** [onDone]: start the film again here with these subtitles (their stream index, null to keep the current ones). */
    fun translate(itemId: String, sourceId: String?, index: Int, onDone: (Int?) -> Unit) {
        val h = help ?: return
        val to = wanted ?: return
        if (busy != null) return
        busy = "Translating into ${SubtitleHelp.name(to, app.sykino.client.ui.Words.language.code)}…"; note = null
        job = scope.launch {
            try {
                val made = h.translate(itemId, sourceId, index, to)
                note = if (made != null) "Done. ${SubtitleHelp.name(to, app.sykino.client.ui.Words.language.code)} subtitles are on." else "Done. They'll be in the subtitle list in a minute."
                onDone(made)
            }
            catch (e: SubtitleHelp.Trouble) { note = e.message }
            catch (e: Exception) { note = "That didn't work. Try again later." }
            finally { busy = null }
        }
    }

    /** The film changed: nothing said about the last one stays. */
    fun reset() { if (busy == null) note = null }
}
