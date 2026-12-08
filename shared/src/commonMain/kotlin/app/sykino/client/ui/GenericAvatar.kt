// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.ui

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke

/** Smiley faces for profiles without a picture; Kids gets the starry one, the rest all differ (8 faces in 8 colours). */
object GenericAvatars {
    private val colours = listOf(
        Color(0xFF2D7BF0) to Color(0xFF1FA3E8),   // blue
        Color(0xFF12A86E) to Color(0xFF34D399),   // green
        Color(0xFF8B5CF6) to Color(0xFFC084FC),   // purple
        Color(0xFFEF4A2B) to Color(0xFFF7931E),   // orange
        Color(0xFFE23C8C) to Color(0xFFF472B6),   // pink
        Color(0xFF0E9FA0) to Color(0xFF22D3EE),   // teal
        Color(0xFFD99A06) to Color(0xFFF5C518),   // yellow
        Color(0xFF5B5BD6) to Color(0xFF8B8CF0),   // indigo
    )
    private const val FACES = 8

    /** Stable, distinct index per profile: the order of profile ids (Kids excluded). */
    fun assign(ids: List<String>): Map<String, Int> = ids.sorted().withIndex().associate { (i, id) -> id to i }

    /** Each profile's face, by id and by name, so every screen shows the face Who's watching shows. */
    private var known by mutableStateOf(emptyMap<String, Int>())

    /** Takes in the server's profiles (id to name); a new profile gets the next face along. */
    fun learn(profiles: List<Pair<String, String>>) {
        val slots = assign(profiles.filterNot { isKids(it.second, it.first) }.map { it.first })
        known = slots + profiles.mapNotNull { (id, name) -> slots[id]?.let { name.lowercase() to it } }
    }

    fun isKids(name: String, id: String? = null) = app.sykino.client.data.KidProfiles.isKid(id, name)

    /** The two colours of a face (its gradient), for drawings that dress someone in them (Server admin's Office). */
    fun colourOf(index: Int): Pair<Color, Color> = colours[app.sykino.sys.floorMod(index, colours.size)]

    /** The face for a profile; one not seen yet (a hidden one) still gets a steady face of its own. */
    fun slotFor(id: String?, name: String): Int =
        id?.let { known[it] } ?: known[name.lowercase()] ?: (known.size + app.sykino.sys.floorMod(name.lowercase().hashCode(), FACES * colours.size))

    @Composable
    fun Face(index: Int, kids: Boolean, modifier: Modifier) {
        Canvas(modifier) {
            if (kids) { drawKids(); return@Canvas }
            val (a, b) = colours[index % colours.size]
            drawCircle(Brush.linearGradient(listOf(a, b), Offset.Zero, Offset(size.width, size.height)))
            when (index % FACES) {
                0 -> { eyes(); smile(0.22f) }
                1 -> { happyEyes(); grin() }
                2 -> { winkEyes(); smile(0.2f) }
                3 -> { eyes(); laugh() }
                4 -> { shades(); smile(0.16f) }
                5 -> { heartEyes(); smile(0.2f) }
                6 -> { happyEyes(); tongue() }
                else -> { eyes(); wow() }
            }
        }
    }

    private val white = Color.White
    private fun DrawScope.w() = size.width

    private fun DrawScope.eyes() {
        val r = Size(w() * 0.075f, w() * 0.115f)
        drawOval(white, Offset(w() * 0.34f - r.width / 2, w() * 0.36f), r)
        drawOval(white, Offset(w() * 0.66f - r.width / 2, w() * 0.36f), r)
    }

    private fun DrawScope.happyEyes() {
        for (x in listOf(0.34f, 0.66f)) drawArc(white, 200f, 140f, false,
            Offset(w() * (x - 0.07f), w() * 0.38f), Size(w() * 0.14f, w() * 0.12f),
            style = Stroke(w() * 0.045f, cap = StrokeCap.Round))
    }

    private fun DrawScope.winkEyes() {
        val r = Size(w() * 0.075f, w() * 0.115f)
        drawOval(white, Offset(w() * 0.34f - r.width / 2, w() * 0.36f), r)
        drawArc(white, 200f, 140f, false, Offset(w() * 0.59f, w() * 0.4f), Size(w() * 0.14f, w() * 0.1f),
            style = Stroke(w() * 0.045f, cap = StrokeCap.Round))
    }

    private fun DrawScope.shades() {
        val y = w() * 0.37f
        drawRoundRect(Color(0xE6121215), Offset(w() * 0.22f, y), Size(w() * 0.24f, w() * 0.12f),
            androidx.compose.ui.geometry.CornerRadius(w() * 0.05f))
        drawRoundRect(Color(0xE6121215), Offset(w() * 0.54f, y), Size(w() * 0.24f, w() * 0.12f),
            androidx.compose.ui.geometry.CornerRadius(w() * 0.05f))
        drawLine(Color(0xE6121215), Offset(w() * 0.44f, y + w() * 0.04f), Offset(w() * 0.56f, y + w() * 0.04f), w() * 0.03f)
    }

    private fun DrawScope.smile(depth: Float) {
        drawArc(white, 20f, 140f, false, Offset(w() * 0.28f, w() * (0.62f - depth)), Size(w() * 0.44f, w() * depth * 2),
            style = Stroke(w() * 0.05f, cap = StrokeCap.Round))
    }

    private fun DrawScope.grin() {
        val p = Path().apply {
            moveTo(w() * 0.28f, w() * 0.58f)
            quadraticTo(w() * 0.5f, w() * 0.84f, w() * 0.72f, w() * 0.58f)
            close()
        }
        drawPath(p, white)
    }

    private fun DrawScope.laugh() {
        drawArc(white, 0f, 180f, true, Offset(w() * 0.32f, w() * 0.5f), Size(w() * 0.36f, w() * 0.3f))
        drawArc(Color(0xFFFF7FA6), 30f, 120f, true, Offset(w() * 0.4f, w() * 0.62f), Size(w() * 0.2f, w() * 0.16f))
    }

    private fun DrawScope.heartEyes() {
        for (x in listOf(0.34f, 0.66f)) {
            val c = Offset(w() * x, w() * 0.42f)
            val r = w() * 0.085f
            drawPath(Path().apply {
                moveTo(c.x, c.y + r * 0.95f)
                cubicTo(c.x - r * 1.5f, c.y - r * 0.05f, c.x - r * 0.75f, c.y - r * 1.2f, c.x, c.y - r * 0.4f)
                cubicTo(c.x + r * 0.75f, c.y - r * 1.2f, c.x + r * 1.5f, c.y - r * 0.05f, c.x, c.y + r * 0.95f)
                close()
            }, white)
        }
    }

    private fun DrawScope.tongue() {
        drawArc(white, 20f, 140f, false, Offset(w() * 0.3f, w() * 0.44f), Size(w() * 0.4f, w() * 0.3f),
            style = Stroke(w() * 0.05f, cap = StrokeCap.Round))
        drawArc(Color(0xFFFF7FA6), 0f, 180f, true, Offset(w() * 0.46f, w() * 0.64f), Size(w() * 0.14f, w() * 0.16f))
    }

    private fun DrawScope.wow() {
        drawOval(white, Offset(w() * 0.42f, w() * 0.6f), Size(w() * 0.16f, w() * 0.18f), style = Stroke(w() * 0.05f))
    }

    private fun DrawScope.drawKids() {
        drawCircle(Brush.linearGradient(listOf(Color(0xFF22C6F0), Color(0xFFE84393)), Offset.Zero, Offset(w(), w())))
        for (x in listOf(0.36f, 0.64f)) {
            drawCircle(white, w() * 0.085f, Offset(w() * x, w() * 0.42f))
            drawCircle(Color(0xFF111827), w() * 0.045f, Offset(w() * x, w() * 0.43f))
        }
        drawArc(white, 0f, 180f, true, Offset(w() * 0.34f, w() * 0.52f), Size(w() * 0.32f, w() * 0.26f))
        drawOval(Color(0xFFFF7FA6), Offset(w() * 0.44f, w() * 0.63f), Size(w() * 0.12f, w() * 0.07f))
        // little star, top right
        val c = Offset(w() * 0.76f, w() * 0.2f)
        val star = Path()
        for (i in 0 until 10) {
            val r = if (i % 2 == 0) w() * 0.1f else w() * 0.045f
            val a = app.sykino.sys.toRadians((i * 36 - 90).toDouble())
            val pt = Offset(c.x + r * kotlin.math.cos(a).toFloat(), c.y + r * kotlin.math.sin(a).toFloat())
            if (i == 0) star.moveTo(pt.x, pt.y) else star.lineTo(pt.x, pt.y)
        }
        star.close()
        drawPath(star, Color(0xFFFFD43B))
    }
}
