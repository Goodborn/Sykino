// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.data

import kotlinx.coroutines.IO
import androidx.compose.runtime.mutableStateMapOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Sources being tried by Prowlarr in the background after they were added or saved, and how each try went, so the
 * Sources list can say "Checking…", then "Working" or what's wrong, without anyone waiting on a form.
 */
object SourceChecks {
    sealed interface State
    data object Checking : State
    data object Works : State
    data class Problem(val words: String) : State

    /** By Prowlarr source id; only the ones tried while this app was open. */
    val state = mutableStateMapOf<Int, State>()
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    fun check(prowlarr: ArrClient, id: Int) {
        if (state[id] == Checking) return
        state[id] = Checking
        scope.launch {
            state[id] = runCatching { prowlarr.checkSource(id) }.fold({ it?.let(::Problem) ?: Works }, { Problem(it.message ?: "Prowlarr didn't answer.") })
        }
    }
}
