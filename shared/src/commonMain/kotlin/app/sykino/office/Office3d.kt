// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later
// Copied from Sykino Office (office/src/commonMain) by its tools/sync-to-sykino.sh: change it there, not here.

package app.sykino.office

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/*
 * A very small 3D drawer for Server admin's Office: boxes, prisms and flat panels in one world, seen from above at an
 * angle (no perspective), each face filled flat and lit by one fixed light, the far ones first. Plain Compose drawing,
 * so it looks the same on a PC, a phone and a TV, with nothing to load. Seen without perspective, every flat panel
 * lands on the screen as a parallelogram, so a panel can carry a picture of its own (a screen's words, a clock) drawn
 * through one matrix.
 */

/** A place, a turn and nothing else: three rows of four, x' = m0·x + m1·y + m2·z + m3. */
internal class Mat3d {
    val m = FloatArray(12)

    init { identity() }

    fun identity(): Mat3d { m.fill(0f); m[0] = 1f; m[5] = 1f; m[10] = 1f; return this }
    fun set(o: Mat3d): Mat3d { o.m.copyInto(m); return this }

    fun translate(x: Float, y: Float, z: Float): Mat3d {
        m[3] += m[0] * x + m[1] * y + m[2] * z
        m[7] += m[4] * x + m[5] * y + m[6] * z
        m[11] += m[8] * x + m[9] * y + m[10] * z
        return this
    }

    /** new column [a] = aa·a + ab·b, new column [b] = ba·a + bb·b */
    private fun mix(a: Int, b: Int, aa: Float, ab: Float, ba: Float, bb: Float) {
        for (r in 0..2) {
            val ca = m[r * 4 + a]; val cb = m[r * 4 + b]
            m[r * 4 + a] = aa * ca + ab * cb
            m[r * 4 + b] = ba * ca + bb * cb
        }
    }

    /** Turns about the up axis: +z (a person's front) goes towards +x. */
    fun rotY(t: Float): Mat3d { if (t != 0f) { val c = cos(t); val s = sin(t); mix(0, 2, c, -s, s, c) }; return this }
    /** Tips about the side axis: +y (up) goes towards +z (forwards). */
    fun rotX(t: Float): Mat3d { if (t != 0f) { val c = cos(t); val s = sin(t); mix(1, 2, c, s, -s, c) }; return this }
    /** Rolls about the front axis: +x goes towards +y. */
    fun rotZ(t: Float): Mat3d { if (t != 0f) { val c = cos(t); val s = sin(t); mix(0, 1, c, s, -s, c) }; return this }
}

internal const val MAXP = 12
private const val PI_F = 3.1415927f
private const val TWO_PI = 6.2831855f

/** Face kinds: [OUTLINE] gets a darker edge, [GLOW] isn't lit (screens, bulbs), [GROUND] lies under everything in the order given. */
internal const val OUTLINE = 1
internal const val GLOW = 2
internal const val GROUND = 4
/** Part of something round: its facets' seams are filled in its own colour, no darker edges between them. */
internal const val SMOOTH = 8
/** Seen from both sides (a beam of light). */
internal const val NOCULL = 16

/** Faces in the world, as built (corners, which way they face, their lit colour, an optional picture). */
internal class FaceBuf(private var cap: Int = 1024) {
    var n = 0
    var p = FloatArray(cap * MAXP * 3); private set
    var cnt = IntArray(cap); private set
    var nrm = FloatArray(cap * 3); private set
    var color = IntArray(cap); private set
    var edge = IntArray(cap); private set
    var flags = IntArray(cap); private set
    var decal = IntArray(cap); private set
    var dw = FloatArray(cap); private set
    var dh = FloatArray(cap); private set
    var bias = FloatArray(cap); private set

    fun clear() { n = 0 }

    fun add(): Int {
        if (n == cap) {
            cap *= 2
            p = p.copyOf(cap * MAXP * 3); cnt = cnt.copyOf(cap); nrm = nrm.copyOf(cap * 3); color = color.copyOf(cap)
            edge = edge.copyOf(cap); flags = flags.copyOf(cap); decal = decal.copyOf(cap); dw = dw.copyOf(cap); dh = dh.copyOf(cap)
            bias = bias.copyOf(cap)
        }
        decal[n] = -1; bias[n] = 0f
        return n++
    }
}

/** The one light, from above, a little to the right and in front of the usual view. */
private val LX = 0.25f / 1.065f
private val LY = 0.85f / 1.065f
private val LZ = 0.55f / 1.065f

private fun shade(argb: Int, k: Float): Int {
    val a = argb ushr 24
    val r = ((argb shr 16 and 255) * k).toInt().coerceIn(0, 255)
    val g = ((argb shr 8 and 255) * k).toInt().coerceIn(0, 255)
    val b = ((argb and 255) * k * 0.97f).toInt().coerceIn(0, 255)
    return (a shl 24) or (r shl 16) or (g shl 8) or b
}

/** Builds faces into [out] through a stack of turns and moves. */
internal class Builder(val out: FaceBuf) {
    private val stack = Array(24) { Mat3d() }
    private var top = 0
    val mat get() = stack[top]
    var flags = OUTLINE

    fun reset() { top = 0; stack[0].identity() }
    fun push() { stack[top + 1].set(stack[top]); top++ }
    fun pop() { top-- }

    inline fun at(x: Float, y: Float, z: Float, yaw: Float = 0f, body: () -> Unit) {
        push(); mat.translate(x, y, z).rotY(yaw); body(); pop()
    }

    private val c = FloatArray(24)

    private fun world(i: Int, x: Float, y: Float, z: Float, into: FloatArray) {
        val m = mat.m
        into[i] = m[0] * x + m[1] * y + m[2] * z + m[3]
        into[i + 1] = m[4] * x + m[5] * y + m[6] * z + m[7]
        into[i + 2] = m[8] * x + m[9] * y + m[10] * z + m[11]
    }

    private fun lit(base: Int, nx: Float, ny: Float, nz: Float, f: Int): Int =
        if (f and GLOW != 0) base else shade(base, 0.52f + 0.5f * (nx * LX + ny * LY + nz * LZ).coerceAtLeast(0f))

    private fun face(idx: IntArray, base: Int, nx: Float, ny: Float, nz: Float, col: Int, f: Int = flags) {
        val o = out
        val i = o.add()
        o.cnt[i] = 4
        val pp = o.p
        for (k in 0 until 4) { val s = idx[base + k] * 3; val d = (i * MAXP + k) * 3; pp[d] = c[s]; pp[d + 1] = c[s + 1]; pp[d + 2] = c[s + 2] }
        o.nrm[i * 3] = nx; o.nrm[i * 3 + 1] = ny; o.nrm[i * 3 + 2] = nz
        val l = lit(col, nx, ny, nz, f)
        o.color[i] = l; o.edge[i] = if (f and SMOOTH != 0) l else shade(l, 0.7f); o.flags[i] = f
    }

    /** A box from (x0,y0,z0) to (x1,y1,z1) in the present frame; [topColor] for its lid (a desk's top). */
    fun box(x0: Float, y0: Float, z0: Float, x1: Float, y1: Float, z1: Float, color: Int, topColor: Int = color) {
        for (i in 0 until 8) world(i * 3, if (i and 1 != 0) x1 else x0, if (i and 2 != 0) y1 else y0, if (i and 4 != 0) z1 else z0, c)
        val m = mat.m
        face(BOX, 0, -m[0], -m[4], -m[8], color)
        face(BOX, 4, m[0], m[4], m[8], color)
        face(BOX, 8, -m[1], -m[5], -m[9], color)
        face(BOX, 12, m[1], m[5], m[9], topColor)
        face(BOX, 16, -m[2], -m[6], -m[10], color)
        face(BOX, 20, m[2], m[6], m[10], color)
    }

    /**
     * A flat panel: corner [o], then along [u] (its picture's left to right) and [v] (top to bottom). It faces
     * v × u; [decal] ≥ 0 draws that picture on it, [w] by [h] of its own units.
     */
    fun panel(ox: Float, oy: Float, oz: Float, ux: Float, uy: Float, uz: Float, vx: Float, vy: Float, vz: Float,
              color: Int, decal: Int = -1, w: Float = 0f, h: Float = 0f, f: Int = flags, bias: Float = if (decal >= 0) 0.06f else 0f) {
        world(0, ox, oy, oz, c); world(3, ox + ux, oy + uy, oz + uz, c)
        world(6, ox + ux + vx, oy + uy + vy, oz + uz + vz, c); world(9, ox + vx, oy + vy, oz + vz, c)
        // its facing, in the world
        var nx = (c[10] - c[1]) * (c[5] - c[2]) - (c[11] - c[2]) * (c[4] - c[1])
        var ny = (c[11] - c[2]) * (c[3] - c[0]) - (c[9] - c[0]) * (c[5] - c[2])
        var nz = (c[9] - c[0]) * (c[4] - c[1]) - (c[10] - c[1]) * (c[3] - c[0])
        val l = sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(1e-6f); nx /= l; ny /= l; nz /= l
        val i = out.add()
        out.cnt[i] = 4
        for (k in 0 until 12) out.p[i * MAXP * 3 + k] = c[k]
        out.nrm[i * 3] = nx; out.nrm[i * 3 + 1] = ny; out.nrm[i * 3 + 2] = nz
        val lc = lit(color, nx, ny, nz, f)
        out.color[i] = lc; out.edge[i] = shade(lc, 0.7f); out.flags[i] = f
        out.decal[i] = decal; out.dw[i] = w; out.dh[i] = h; out.bias[i] = bias
    }

    /** A flat piece of floor (or anything lying flat), drawn under everything else in the order given. */
    fun ground(x0: Float, z0: Float, x1: Float, z1: Float, color: Int, y: Float = 0f, decal: Int = -1, w: Float = 0f, h: Float = 0f) =
        panel(x0, y, z0, x1 - x0, 0f, 0f, 0f, 0f, z1 - z0, color, decal, w, h, GROUND)

    private val lx = FloatArray(MAXP); private val ly = FloatArray(MAXP); private val lz = FloatArray(MAXP)

    /** A flat polygon of [n] corners given in [lx]/[ly]/[lz] (the present frame), facing local (nx, ny, nz). */
    private fun poly(n: Int, nxl: Float, nyl: Float, nzl: Float, color: Int, f: Int, bias: Float) {
        val m = mat.m
        var nx = m[0] * nxl + m[1] * nyl + m[2] * nzl; var ny = m[4] * nxl + m[5] * nyl + m[6] * nzl; var nz = m[8] * nxl + m[9] * nyl + m[10] * nzl
        val l = sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(1e-6f); nx /= l; ny /= l; nz /= l
        val i = out.add()
        out.cnt[i] = n
        for (k in 0 until n) world((i * MAXP + k) * 3, lx[k], ly[k], lz[k], out.p)
        out.nrm[i * 3] = nx; out.nrm[i * 3 + 1] = ny; out.nrm[i * 3 + 2] = nz
        val lc = lit(color, nx, ny, nz, f)
        out.color[i] = lc; out.edge[i] = if (f and SMOOTH != 0) lc else shade(lc, 0.7f); out.flags[i] = f; out.bias[i] = bias
    }

    /**
     * A ball (squashed by [rx], [ry], [rz]) round (x, y, z), in [lat] rings of [lon] facets; [top] < 1 keeps only the
     * upper part (a cap of hair, a hat).
     */
    fun ball(x: Float, y: Float, z: Float, rx: Float, ry: Float, rz: Float, color: Int, lat: Int = 4, lon: Int = 8, top: Float = 1f, bias: Float = 0f) {
        val f = flags
        for (i in 0 until lat) {
            val t0 = PI_F * top * i / lat; val t1 = PI_F * top * (i + 1) / lat
            val s0 = sin(t0); val c0 = cos(t0); val s1 = sin(t1); val c1 = cos(t1)
            val tm = (t0 + t1) / 2; val sm = sin(tm); val cm = cos(tm)
            for (j in 0 until lon) {
                val p0 = TWO_PI * j / lon; val p1 = TWO_PI * (j + 1) / lon; val pm = (p0 + p1) / 2
                var n = 0
                if (i > 0) { lx[n] = x + rx * s0 * cos(p0); ly[n] = y + ry * c0; lz[n] = z + rz * s0 * sin(p0); n++
                    lx[n] = x + rx * s0 * cos(p1); ly[n] = y + ry * c0; lz[n] = z + rz * s0 * sin(p1); n++ }
                else { lx[n] = x; ly[n] = y + ry; lz[n] = z; n++ }
                lx[n] = x + rx * s1 * cos(p1); ly[n] = y + ry * c1; lz[n] = z + rz * s1 * sin(p1); n++
                lx[n] = x + rx * s1 * cos(p0); ly[n] = y + ry * c1; lz[n] = z + rz * s1 * sin(p0); n++
                poly(n, sm * cos(pm) / rx, cm / ry, sm * sin(pm) / rz, color, f, bias)
            }
        }
    }

    /** One triangle, corners in the present frame. */
    fun tri(ax: Float, ay: Float, az: Float, bx: Float, by: Float, bz: Float, cx: Float, cy: Float, cz: Float, color: Int, f: Int = flags) {
        lx[0] = ax; ly[0] = ay; lz[0] = az; lx[1] = bx; ly[1] = by; lz[1] = bz; lx[2] = cx; ly[2] = cy; lz[2] = cz
        val ux = bx - ax; val uy = by - ay; val uz = bz - az; val vx = cx - ax; val vy = cy - ay; val vz = cz - az
        poly(3, uy * vz - uz * vy, uz * vx - ux * vz, ux * vy - uy * vx, color, f, 0f)
    }

    /** A flat round patch (an eye, a lens) round (x, y, z), upright and facing +z in the present frame. */
    fun disc(x: Float, y: Float, z: Float, rx: Float, ry: Float, color: Int, sides: Int = 8, bias: Float = 0.02f) {
        val n = sides.coerceIn(3, MAXP)
        for (k in 0 until n) { val a = TWO_PI * k / n; lx[k] = x + rx * cos(a); ly[k] = y + ry * sin(a); lz[k] = z }
        poly(n, 0f, 0f, 1f, color, flags, bias)
    }

    /** A tube along the down axis: from y = [y0] down [len], [r] thick, [sides] facets, a lid at the top only. */
    fun limb(y0: Float, len: Float, r: Float, color: Int, sides: Int = 8, rEnd: Float = r) =
        cyl(0f, y0 - len, 0f, rEnd, len, color, sides, rTop = r)

    /** An upright prism round the up axis ([sides] sides, a lid on top), standing at (x, y0, z). */
    fun cyl(x: Float, y0: Float, z: Float, r: Float, h: Float, color: Int, sides: Int = 8, topColor: Int = color, rTop: Float = r,
            rz: Float = r, rzTop: Float = rTop * rz / r) {
        val n = sides.coerceIn(3, MAXP)
        val m = mat.m
        for (s in 0 until n) {
            val a0 = s * 6.2831855f / n; val a1 = (s + 1) * 6.2831855f / n
            world(0, x + r * cos(a0), y0, z + rz * sin(a0), c); world(3, x + r * cos(a1), y0, z + rz * sin(a1), c)
            world(6, x + rTop * cos(a1), y0 + h, z + rzTop * sin(a1), c); world(9, x + rTop * cos(a0), y0 + h, z + rzTop * sin(a0), c)
            val am = (a0 + a1) / 2; val lx = cos(am) / r; val lz = sin(am) / rz
            var nx = m[0] * lx + m[2] * lz; var ny = m[4] * lx + m[6] * lz; var nz = m[8] * lx + m[10] * lz
            val nl = sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(1e-6f); nx /= nl; ny /= nl; nz /= nl
            face(QUAD, 0, nx, ny, nz, color)
        }
        // the lid
        val i = out.add()
        out.cnt[i] = n
        for (s in 0 until n) { val a = s * 6.2831855f / n; world((i * MAXP + s) * 3, x + rTop * cos(a), y0 + h, z + rzTop * sin(a), out.p) }
        out.nrm[i * 3] = m[1]; out.nrm[i * 3 + 1] = m[5]; out.nrm[i * 3 + 2] = m[9]
        val l = lit(topColor, m[1], m[5], m[9], flags)
        out.color[i] = l; out.edge[i] = if (flags and SMOOTH != 0) l else shade(l, 0.7f); out.flags[i] = flags
    }

    private companion object {
        val BOX = intArrayOf(0, 2, 6, 4, 1, 3, 7, 5, 0, 1, 5, 4, 2, 3, 7, 6, 0, 1, 3, 2, 4, 5, 7, 6)
        val QUAD = intArrayOf(0, 1, 2, 3)
    }
}

/** Draws a panel's picture, [w] by [h] of the panel's own units, already turned and placed onto the panel. */
internal fun interface DecalPainter { fun DrawScope.paint(id: Int, w: Float, h: Float) }

/**
 * The camera (turned [yaw] about the up axis, looking down at [pitch], [scale] pixels a unit, centred on
 * [tx],[ty],[tz] at [cx],[cy] on the screen) and the drawing: faces turned away are skipped, the rest drawn
 * far to near.
 */
internal class Renderer {
    var yaw = 0.5f; var pitch = 0.6f; var scale = 30f
    var cx = 0f; var cy = 0f; var tx = 0f; var ty = 0f; var tz = 0f
    private var cyw = 1f; private var syw = 0f; private var cp = 1f; private var sp = 0f

    fun setup() { cyw = cos(yaw); syw = sin(yaw); cp = cos(pitch); sp = sin(pitch) }

    /** How flat things on the floor look from here (1: straight above). */
    val squash get() = sp

    fun sx(x: Float, z: Float) = cx + ((x - tx) * cyw - (z - tz) * syw) * scale
    fun sy(x: Float, y: Float, z: Float) = cy + (((x - tx) * syw + (z - tz) * cyw) * sp - (y - ty) * cp) * scale
    fun depth(x: Float, y: Float, z: Float) = ((x - tx) * syw + (z - tz) * cyw) * cp + (y - ty) * sp

    /** Whether a face pointing (nx, ny, nz) shows its front from here. */
    fun facing(nx: Float, ny: Float, nz: Float) = (nx * syw + nz * cyw) * cp + ny * sp > 0.0005f

    private var cap = 2048
    private var n = 0
    private var pts = FloatArray(cap * MAXP * 2)
    private var cnt = IntArray(cap)
    private var col = IntArray(cap)
    private var edg = IntArray(cap)
    private var flg = IntArray(cap)
    private var dec = IntArray(cap)
    private var dws = FloatArray(cap)
    private var dhs = FloatArray(cap)
    private var keys = LongArray(cap)

    fun begin() { setup(); n = 0 }

    private fun grow() {
        cap *= 2
        pts = pts.copyOf(cap * MAXP * 2); cnt = cnt.copyOf(cap); col = col.copyOf(cap); edg = edg.copyOf(cap); flg = flg.copyOf(cap)
        dec = dec.copyOf(cap); dws = dws.copyOf(cap); dhs = dhs.copyOf(cap); keys = keys.copyOf(cap)
    }

    /** Takes in what [b] holds that shows from here. */
    fun collect(b: FaceBuf) {
        val p = b.p
        for (f in 0 until b.n) {
            if (b.flags[f] and NOCULL == 0 && !facing(b.nrm[f * 3], b.nrm[f * 3 + 1], b.nrm[f * 3 + 2])) continue
            if (n == cap) grow()
            val c = b.cnt[f]
            var d = 0f
            val src = f * MAXP * 3; val dst = n * MAXP * 2
            for (k in 0 until c) {
                val x = p[src + k * 3]; val y = p[src + k * 3 + 1]; val z = p[src + k * 3 + 2]
                pts[dst + k * 2] = sx(x, z); pts[dst + k * 2 + 1] = sy(x, y, z)
                d += depth(x, y, z)
            }
            cnt[n] = c; col[n] = b.color[f]; edg[n] = b.edge[f]; flg[n] = b.flags[f]
            dec[n] = b.decal[f]; dws[n] = b.dw[f]; dhs[n] = b.dh[f]
            keys[n] = if (b.flags[f] and GROUND != 0) n.toLong()
                else (1L shl 44) or (((d / c + b.bias[f] + 64f) * 65536f).toLong().coerceIn(0L, (1L shl 28) - 1) shl 16) or n.toLong()
            n++
        }
    }

    private val path = Path()
    private val stroke = Stroke(1.1f, join = StrokeJoin.Round)
    private val seam = Stroke(0.9f, join = StrokeJoin.Round)
    private val matrix = Matrix()

    /**
     * Draws everything taken in, far to near; [ground] in between the floor and the rest (soft light and shadows on
     * the floor), [plain] without the edges (a slow device).
     */
    fun draw(scope: DrawScope, decals: DecalPainter, plain: Boolean, ground: DrawScope.() -> Unit) = with(scope) {
        keys.sort(0, n)
        var groundDone = false
        for (k in 0 until n) {
            val key = keys[k]
            if (!groundDone && key ushr 44 != 0L) { groundDone = true; ground() }
            val i = (key and 0xFFFF).toInt()
            val o = i * MAXP * 2
            path.reset()
            path.moveTo(pts[o], pts[o + 1])
            for (j in 1 until cnt[i]) path.lineTo(pts[o + j * 2], pts[o + j * 2 + 1])
            path.close()
            val fill = Color(col[i])
            drawPath(path, fill)
            if (flg[i] and (OUTLINE or SMOOTH) != 0 && !plain) drawPath(path, Color(edg[i]), style = if (flg[i] and SMOOTH != 0) seam else stroke)
            if (dec[i] >= 0) {
                val w = dws[i]; val h = dhs[i]
                val ox = pts[o]; val oy = pts[o + 1]
                val v = matrix.values
                matrix.reset()
                v[Matrix.ScaleX] = (pts[o + 2] - ox) / w; v[Matrix.SkewY] = (pts[o + 3] - oy) / w
                v[Matrix.SkewX] = (pts[o + 6] - ox) / h; v[Matrix.ScaleY] = (pts[o + 7] - oy) / h
                v[Matrix.TranslateX] = ox; v[Matrix.TranslateY] = oy
                val id = dec[i]
                withTransform({ transform(matrix) }) { clipRect(0f, 0f, w, h) { with(decals) { paint(id, w, h) } } }
            }
        }
        if (!groundDone) ground()
    }

    /** Where (x, y, z) lands on the screen. */
    fun at(x: Float, y: Float, z: Float) = Offset(sx(x, z), sy(x, y, z))
}
