// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.sykino.client.ui.EagerSideways
import app.sykino.client.ui.SykinoTheme
import app.sykino.client.ui.mouseDrag
import app.sykino.client.ui.rowSnap
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * A Home row dragged sideways, held still and let go: a click straight after opens the poster under it
 * (it used to only stop the row's last, invisible settling, so it took a second click).
 */
@OptIn(ExperimentalComposeUiApi::class, ExperimentalFoundationApi::class)
class RowClickTest {
    /** Drags, holds still, lets go; then after [clickAfter] ms one click (none if null). Returns whether it opened and when the row came to rest. */
    private fun run(type: PointerType, clickAfter: Long?): Pair<Boolean, Long> {
        var clicks = 0
        var state: androidx.compose.foundation.lazy.LazyListState? = null
        val scene = ImageComposeScene(900, 300, Density(1f)) {
            CompositionLocalProvider(LocalPlatform provides ScreensTest.FakePlatform(false)) {
                SykinoTheme {
                    EagerSideways {
                        val s = rememberLazyListState().also { state = it }
                        val snap = rowSnap(s)
                        LazyRow(state = s, flingBehavior = snap, modifier = Modifier.mouseDrag(s, snap)) {
                            items(30) { i ->
                                Box(Modifier.size(170.dp, 250.dp).background(if (i % 2 == 0) Color.Red else Color.Blue)
                                    .combinedClickable(onClick = { clicks++ }, onLongClick = {}))
                            }
                        }
                    }
                }
            }
        }
        var t = 0L
        fun frame() { scene.render(t); t += 16_000_000L }
        fun ms() = t / 1_000_000L
        fun at() = state!!.firstVisibleItemIndex * 100_000 + state!!.firstVisibleItemScrollOffset
        repeat(10) { frame() }
        // drag 175 px to the left (a poster and a bit, so it settles onto an edge), hold still, let go
        var x = 700f
        scene.sendPointerEvent(PointerEventType.Press, Offset(x, 150f), type = type, timeMillis = ms())
        repeat(25) { x -= 7f; frame(); scene.sendPointerEvent(PointerEventType.Move, Offset(x, 150f), type = type, timeMillis = ms()) }
        repeat(8) { frame(); scene.sendPointerEvent(PointerEventType.Move, Offset(x, 150f), type = type, timeMillis = ms()) }
        scene.sendPointerEvent(PointerEventType.Release, Offset(x, 150f), type = type, timeMillis = ms())
        val released = ms()
        var last = at(); var restAt = 0L
        while (ms() - released < (clickAfter ?: 1500)) {
            frame()
            val now = at(); if (now != last) { last = now; restAt = ms() - released }
        }
        var opened = false
        if (clickAfter != null) {
            scene.sendPointerEvent(PointerEventType.Press, Offset(450f, 150f), type = type, timeMillis = ms())
            frame()
            scene.sendPointerEvent(PointerEventType.Release, Offset(450f, 150f), type = type, timeMillis = ms())
            repeat(5) { frame() }
            opened = clicks > 0
        }
        scene.close()
        return opened to restAt
    }

    @Test
    fun clickRightAfterADrag() {
        for (type in listOf(PointerType.Mouse, PointerType.Touch)) {
            val rest = run(type, null).second
            val firstOk = (0L..1200L step 32).firstOrNull { run(type, it).first }
            println("row-click $type: row at rest ${rest} ms after letting go, first click that opens at ${firstOk} ms")
            assertTrue(firstOk != null && firstOk <= rest + 32, "$type: once the row is still, a click opens the poster (rest $rest ms, click works from $firstOk ms)")
        }
    }
}
