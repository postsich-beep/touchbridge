package ua.touchbridge.ui

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * Разбор SVG-контура (M L H V C Q A Z, строчные и прописные) в абсолютные отрезки.
 * Дуги переводятся в кривые Безье. Без Android — проверяется тестами и годится для Canvas.Path.
 */
sealed class Seg {
    class Move(val x: Float, val y: Float) : Seg()
    class Line(val x: Float, val y: Float) : Seg()
    class Cubic(val x1: Float, val y1: Float, val x2: Float, val y2: Float, val x: Float, val y: Float) : Seg()
    class Quad(val x1: Float, val y1: Float, val x: Float, val y: Float) : Seg()
    object Close : Seg()
}

object SvgPath {
    fun parse(d: String): List<Seg> {
        val out = ArrayList<Seg>()
        val tok = Tok(d)
        var cmd = ' '
        var x = 0f
        var y = 0f
        var sx = 0f
        var sy = 0f
        while (true) {
            val c = tok.command()
            if (c != null) cmd = c else if (!tok.hasNumber()) break
            if (cmd == ' ') break
            val rel = cmd.isLowerCase()
            when (cmd.uppercaseChar()) {
                'M' -> {
                    var nx = tok.num(); var ny = tok.num()
                    if (rel) { nx += x; ny += y }
                    x = nx; y = ny; sx = x; sy = y
                    out.add(Seg.Move(x, y))
                    cmd = if (rel) 'l' else 'L' // следующие пары — линии
                }
                'L' -> {
                    var nx = tok.num(); var ny = tok.num()
                    if (rel) { nx += x; ny += y }
                    x = nx; y = ny
                    out.add(Seg.Line(x, y))
                }
                'H' -> { var nx = tok.num(); if (rel) nx += x; x = nx; out.add(Seg.Line(x, y)) }
                'V' -> { var ny = tok.num(); if (rel) ny += y; y = ny; out.add(Seg.Line(x, y)) }
                'C' -> {
                    val ox = if (rel) x else 0f
                    val oy = if (rel) y else 0f
                    val a = tok.num() + ox; val b = tok.num() + oy
                    val c2 = tok.num() + ox; val d2 = tok.num() + oy
                    val e = tok.num() + ox; val f = tok.num() + oy
                    out.add(Seg.Cubic(a, b, c2, d2, e, f)); x = e; y = f
                }
                'Q' -> {
                    val ox = if (rel) x else 0f
                    val oy = if (rel) y else 0f
                    val a = tok.num() + ox; val b = tok.num() + oy
                    val e = tok.num() + ox; val f = tok.num() + oy
                    out.add(Seg.Quad(a, b, e, f)); x = e; y = f
                }
                'A' -> {
                    val rx = tok.num(); val ry = tok.num(); val rot = tok.num()
                    val large = tok.num() != 0f; val sweep = tok.num() != 0f
                    var nx = tok.num(); var ny = tok.num()
                    if (rel) { nx += x; ny += y }
                    arc(out, x, y, rx, ry, rot, large, sweep, nx, ny)
                    x = nx; y = ny
                }
                'Z' -> { out.add(Seg.Close); x = sx; y = sy; cmd = ' ' }
                else -> break
            }
        }
        return out
    }

    private fun arc(out: MutableList<Seg>, x1: Float, y1: Float, rxIn: Float, ryIn: Float, rotDeg: Float,
                    large: Boolean, sweep: Boolean, x2: Float, y2: Float) {
        if (x1 == x2 && y1 == y2) return
        var rx = abs(rxIn.toDouble())
        var ry = abs(ryIn.toDouble())
        if (rx == 0.0 || ry == 0.0) { out.add(Seg.Line(x2, y2)); return }
        val phi = rotDeg * PI / 180.0
        val cp = cos(phi); val sp = sin(phi)
        val dx2 = (x1 - x2) / 2.0; val dy2 = (y1 - y2) / 2.0
        val x1p = cp * dx2 + sp * dy2
        val y1p = -sp * dx2 + cp * dy2
        val lambda = x1p * x1p / (rx * rx) + y1p * y1p / (ry * ry)
        if (lambda > 1) { val s = sqrt(lambda); rx *= s; ry *= s }
        val sign = if (large == sweep) -1.0 else 1.0
        val num = rx * rx * ry * ry - rx * rx * y1p * y1p - ry * ry * x1p * x1p
        val den = rx * rx * y1p * y1p + ry * ry * x1p * x1p
        val coef = sign * sqrt(maxOf(0.0, num / den))
        val cxp = coef * (rx * y1p / ry)
        val cyp = coef * (-ry * x1p / rx)
        val cx = cp * cxp - sp * cyp + (x1 + x2) / 2.0
        val cy = sp * cxp + cp * cyp + (y1 + y2) / 2.0
        fun ang(ux: Double, uy: Double, vx: Double, vy: Double): Double = atan2(ux * vy - uy * vx, ux * vx + uy * vy)
        val ux = (x1p - cxp) / rx; val uy = (y1p - cyp) / ry
        val vx = (-x1p - cxp) / rx; val vy = (-y1p - cyp) / ry
        val th1 = ang(1.0, 0.0, ux, uy)
        var dth = ang(ux, uy, vx, vy)
        if (!sweep && dth > 0) dth -= 2 * PI
        if (sweep && dth < 0) dth += 2 * PI
        val n = maxOf(1, ceil(abs(dth) / (PI / 2)).toInt())
        val delta = dth / n
        val t = 4.0 / 3.0 * tan(delta / 4)
        for (i in 0 until n) {
            val a1 = th1 + i * delta
            val a2 = a1 + delta
            val p1x = cx + rx * cos(a1) * cp - ry * sin(a1) * sp
            val p1y = cy + rx * cos(a1) * sp + ry * sin(a1) * cp
            val p2x = cx + rx * cos(a2) * cp - ry * sin(a2) * sp
            val p2y = cy + rx * cos(a2) * sp + ry * sin(a2) * cp
            val d1x = -rx * sin(a1) * cp - ry * cos(a1) * sp
            val d1y = -rx * sin(a1) * sp + ry * cos(a1) * cp
            val d2x = -rx * sin(a2) * cp - ry * cos(a2) * sp
            val d2y = -rx * sin(a2) * sp + ry * cos(a2) * cp
            val endX = if (i == n - 1) x2.toDouble() else p2x
            val endY = if (i == n - 1) y2.toDouble() else p2y
            out.add(Seg.Cubic((p1x + t * d1x).toFloat(), (p1y + t * d1y).toFloat(),
                (p2x - t * d2x).toFloat(), (p2y - t * d2y).toFloat(), endX.toFloat(), endY.toFloat()))
        }
    }

    private class Tok(private val s: String) {
        private var i = 0
        private fun skip() { while (i < s.length && (s[i].isWhitespace() || s[i] == ',')) i++ }
        fun command(): Char? {
            skip()
            if (i < s.length && s[i].isLetter() && s[i] != 'e' && s[i] != 'E') return s[i++]
            return null
        }
        fun hasNumber(): Boolean {
            skip()
            return i < s.length && (s[i].isDigit() || s[i] == '-' || s[i] == '+' || s[i] == '.')
        }
        fun num(): Float {
            skip()
            val start = i
            if (i < s.length && (s[i] == '-' || s[i] == '+')) i++
            var dot = false
            while (i < s.length) {
                val c = s[i]
                if (c.isDigit()) i++
                else if (c == '.' && !dot) { dot = true; i++ }
                else if ((c == 'e' || c == 'E') && i + 1 < s.length) {
                    i++
                    if (s[i] == '-' || s[i] == '+') i++
                } else break
            }
            if (start == i) throw IllegalArgumentException("number expected at $i in \"$s\"")
            return s.substring(start, i).toFloat()
        }
    }
}
