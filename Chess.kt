package com.chess.lan

import kotlin.math.abs

class Move(val fr: Int, val fc: Int, val tr: Int, val tc: Int, val promo: Char = 'q')

private val ORTH = arrayOf(intArrayOf(-1, 0), intArrayOf(1, 0), intArrayOf(0, -1), intArrayOf(0, 1))
private val DIAG = arrayOf(intArrayOf(-1, -1), intArrayOf(-1, 1), intArrayOf(1, -1), intArrayOf(1, 1))
private val KG = ORTH + DIAG
private val KN = arrayOf(
    intArrayOf(-2, -1), intArrayOf(-2, 1), intArrayOf(-1, -2), intArrayOf(-1, 2),
    intArrayOf(1, -2), intArrayOf(1, 2), intArrayOf(2, -1), intArrayOf(2, 1)
)

class Snap(val b: Array<CharArray>, val white: Boolean, val castle: BooleanArray, val ep: IntArray?, val half: Int)

/** Board: row 0 = black side (top), row 7 = white side. Uppercase = white. */
class Game(val track: Boolean = true, blank: Boolean = false) {
    val b = Array(8) { CharArray(8) { '.' } }
    var whiteTurn = true
    var castle = booleanArrayOf(true, true, true, true) // K Q k q
    var ep: IntArray? = null
    var half = 0
    var lastCapture = false
    val moves = ArrayList<Move>()
    val sans = ArrayList<String>()
    private val keys = ArrayList<String>()
    private val undo = ArrayList<Snap>()

    init {
        if (!blank) {
            val back = "rnbqkbnr"
            for (c in 0..7) {
                b[0][c] = back[c]; b[1][c] = 'p'
                b[6][c] = 'P'; b[7][c] = back[c].uppercaseChar()
            }
        }
        if (track) keys.add(key())
    }

    private fun key(): String {
        val sb = StringBuilder()
        for (r in 0..7) sb.append(String(b[r]))
        sb.append(if (whiteTurn) 'w' else 'b')
        for (x in castle) sb.append(if (x) '1' else '0')
        val e = ep
        if (e != null) sb.append(e[0]).append(e[1])
        return sb.toString()
    }

    fun copy(): Game {
        val g = Game(false, true)
        for (i in 0..7) g.b[i] = b[i].copyOf()
        g.whiteTurn = whiteTurn; g.castle = castle.copyOf(); g.ep = ep; g.half = half
        return g
    }

    fun attacked(r: Int, c: Int, byWhite: Boolean): Boolean {
        fun at(rr: Int, cc: Int, ch: Char) =
            rr in 0..7 && cc in 0..7 && b[rr][cc] == (if (byWhite) ch.uppercaseChar() else ch)
        val pr = if (byWhite) r + 1 else r - 1
        if (at(pr, c - 1, 'p') || at(pr, c + 1, 'p')) return true
        for (d in KN) if (at(r + d[0], c + d[1], 'n')) return true
        for (d in KG) if (at(r + d[0], c + d[1], 'k')) return true
        for ((i, d) in KG.withIndex()) {
            var rr = r + d[0]; var cc = c + d[1]
            while (rr in 0..7 && cc in 0..7) {
                val x = b[rr][cc]
                if (x != '.') {
                    if (x.isUpperCase() == byWhite) {
                        val l = x.lowercaseChar()
                        if (l == 'q' || (i < 4 && l == 'r') || (i >= 4 && l == 'b')) return true
                    }
                    break
                }
                rr += d[0]; cc += d[1]
            }
        }
        return false
    }

    private fun pseudo(r: Int, c: Int): List<Move> {
        val p = b[r][c]
        if (p == '.') return emptyList()
        val w = p.isUpperCase()
        val out = ArrayList<Move>()
        fun ok(tr: Int, tc: Int) = tr in 0..7 && tc in 0..7
        fun free(tr: Int, tc: Int) = ok(tr, tc) && b[tr][tc] == '.'
        fun foe(tr: Int, tc: Int) = ok(tr, tc) && b[tr][tc] != '.' && b[tr][tc].isUpperCase() != w
        fun step(tr: Int, tc: Int) { if (free(tr, tc) || foe(tr, tc)) out.add(Move(r, c, tr, tc)) }
        fun slide(ds: Array<IntArray>) {
            for (d in ds) {
                var tr = r + d[0]; var tc = c + d[1]
                while (ok(tr, tc)) {
                    if (b[tr][tc] == '.') out.add(Move(r, c, tr, tc))
                    else { if (foe(tr, tc)) out.add(Move(r, c, tr, tc)); break }
                    tr += d[0]; tc += d[1]
                }
            }
        }
        when (p.lowercaseChar()) {
            'p' -> {
                val d = if (w) -1 else 1
                if (free(r + d, c)) {
                    out.add(Move(r, c, r + d, c))
                    if (r == (if (w) 6 else 1) && free(r + 2 * d, c)) out.add(Move(r, c, r + 2 * d, c))
                }
                for (dc in intArrayOf(-1, 1)) {
                    val tc = c + dc
                    val e = ep
                    if (foe(r + d, tc) || (e != null && e[0] == r + d && e[1] == tc)) out.add(Move(r, c, r + d, tc))
                }
            }
            'n' -> for (d in KN) step(r + d[0], c + d[1])
            'b' -> slide(DIAG)
            'r' -> slide(ORTH)
            'q' -> slide(KG)
            'k' -> {
                for (d in KG) step(r + d[0], c + d[1])
                val row = if (w) 7 else 0
                val o = if (w) 0 else 2
                if (r == row && c == 4 && !attacked(row, 4, !w)) {
                    if (castle[o] && free(row, 5) && free(row, 6) && !attacked(row, 5, !w) && !attacked(row, 6, !w))
                        out.add(Move(r, c, row, 6))
                    if (castle[o + 1] && free(row, 3) && free(row, 2) && free(row, 1) &&
                        !attacked(row, 3, !w) && !attacked(row, 2, !w)
                    ) out.add(Move(r, c, row, 2))
                }
            }
        }
        return out
    }

    fun legal(r: Int, c: Int): List<Move> {
        val w = b[r][c].isUpperCase()
        return pseudo(r, c).filter { m -> val g = copy(); g.apply(m); !g.inCheck(w) }
    }

    fun allMoves(w: Boolean): List<Move> {
        val out = ArrayList<Move>()
        for (r in 0..7) for (c in 0..7) {
            val ch = b[r][c]
            if (ch != '.' && ch.isUpperCase() == w) out.addAll(legal(r, c))
        }
        return out
    }

    fun inCheck(w: Boolean): Boolean {
        for (r in 0..7) for (c in 0..7) if (b[r][c] == (if (w) 'K' else 'k')) return attacked(r, c, !w)
        return false
    }

    fun hasMoves(w: Boolean): Boolean {
        for (r in 0..7) for (c in 0..7)
            if (b[r][c] != '.' && b[r][c].isUpperCase() == w && legal(r, c).isNotEmpty()) return true
        return false
    }

    fun over() = !hasMoves(whiteTurn)

    private fun notation(m: Move): String {
        val p = b[m.fr][m.fc]
        val lp = p.lowercaseChar()
        if (lp == 'k' && abs(m.tc - m.fc) == 2) return if (m.tc == 6) "O-O" else "O-O-O"
        val cap = b[m.tr][m.tc] != '.' || (lp == 'p' && m.fc != m.tc)
        val sq = ('a' + m.tc).toString() + (8 - m.tr)
        if (lp == 'p') {
            var s = (if (cap) ('a' + m.fc).toString() + "x" else "") + sq
            if (m.tr == 0 || m.tr == 7) s += "=" + m.promo.uppercaseChar()
            return s
        }
        var dis = ""
        for (r in 0..7) for (c in 0..7) {
            if ((r != m.fr || c != m.fc) && b[r][c] == p && legal(r, c).any { it.tr == m.tr && it.tc == m.tc })
                dis = if (c != m.fc) ('a' + m.fc).toString() else (8 - m.fr).toString()
        }
        return p.uppercaseChar().toString() + dis + (if (cap) "x" else "") + sq
    }

    private fun snap() = Snap(Array(8) { b[it].copyOf() }, whiteTurn, castle.copyOf(), ep, half)

    /** Applies a move. Pawns promote to m.promo. */
    fun apply(m: Move) {
        var san = ""
        if (track) { undo.add(snap()); san = notation(m) }
        val p = b[m.fr][m.fc]
        val w = p.isUpperCase()
        val lp = p.lowercaseChar()
        var cap = b[m.tr][m.tc] != '.'
        if (lp == 'p' && m.fc != m.tc && b[m.tr][m.tc] == '.') { b[m.fr][m.tc] = '.'; cap = true } // en passant
        if (lp == 'k' && abs(m.tc - m.fc) == 2) { // castling: move the rook
            if (m.tc == 6) { b[m.fr][5] = b[m.fr][7]; b[m.fr][7] = '.' }
            else { b[m.fr][3] = b[m.fr][0]; b[m.fr][0] = '.' }
        }
        val pc = if (m.promo in "qrbn") m.promo else 'q'
        val promoCh = if (w) pc.uppercaseChar() else pc
        b[m.tr][m.tc] = if (lp == 'p' && (m.tr == 0 || m.tr == 7)) promoCh else p
        b[m.fr][m.fc] = '.'
        if (p == 'K') { castle[0] = false; castle[1] = false }
        if (p == 'k') { castle[2] = false; castle[3] = false }
        for ((rr, cc, i) in listOf(Triple(7, 7, 0), Triple(7, 0, 1), Triple(0, 7, 2), Triple(0, 0, 3)))
            if ((m.fr == rr && m.fc == cc) || (m.tr == rr && m.tc == cc)) castle[i] = false
        ep = if (lp == 'p' && abs(m.tr - m.fr) == 2) intArrayOf((m.fr + m.tr) / 2, m.fc) else null
        half = if (lp == 'p' || cap) 0 else half + 1
        lastCapture = cap
        whiteTurn = !whiteTurn
        if (track) {
            val suffix = if (inCheck(whiteTurn)) (if (hasMoves(whiteTurn)) "+" else "#") else ""
            sans.add(san + suffix); moves.add(m); keys.add(key())
        }
    }

    fun undoMove(): Boolean {
        if (undo.isEmpty()) return false
        val s = undo.removeAt(undo.size - 1)
        for (i in 0..7) b[i] = s.b[i].copyOf()
        whiteTurn = s.white; castle = s.castle.copyOf(); ep = s.ep; half = s.half
        moves.removeAt(moves.size - 1); sans.removeAt(sans.size - 1); keys.removeAt(keys.size - 1)
        lastCapture = false
        return true
    }

    fun insufficient(): Boolean {
        var minors = 0
        for (r in 0..7) for (c in 0..7) {
            val ch = b[r][c].lowercaseChar()
            if (ch == 'p' || ch == 'r' || ch == 'q') return false
            if (ch == 'n' || ch == 'b') minors++
        }
        return minors <= 1
    }

    /** 0 = none, 5 = fifty-move rule, 6 = repetition, 7 = insufficient material */
    fun drawReason(): Int = when {
        half >= 100 -> 5
        keys.isNotEmpty() && keys.count { it == keys.last() } >= 3 -> 6
        insufficient() -> 7
        else -> 0
    }

    fun material(white: Boolean): Int {
        var s = 0
        for (r in 0..7) for (c in 0..7) {
            val ch = b[r][c]
            if (ch != '.' && ch.isUpperCase() == white) s += AI.v(ch) / 100
        }
        return s
    }
}

object AI {
    fun v(ch: Char) = when (ch.lowercaseChar()) { 'p' -> 100; 'n' -> 320; 'b' -> 330; 'r' -> 500; 'q' -> 900; else -> 0 }
    private var deadline = 0L
    private var aborted = false

    private fun eval(g: Game): Int {
        var s = 0
        for (r in 0..7) for (c in 0..7) {
            val ch = g.b[r][c]
            if (ch == '.') continue
            val w = ch.isUpperCase()
            val lp = ch.lowercaseChar()
            val cen = 14 - (abs(2 * r - 7) + abs(2 * c - 7))
            var x = v(ch)
            when (lp) {
                'n', 'b' -> x += cen * 3
                'q' -> x += cen
                'p' -> x += (if (w) 6 - r else r - 1) * 6 + cen / 2
                'k' -> if ((w && r == 7) || (!w && r == 0)) x += 15
            }
            s += if (w) x else -x
        }
        return s
    }

    private fun order(g: Game, ms: List<Move>): List<Move> = ms.sortedByDescending { m ->
        val t = g.b[m.tr][m.tc]
        val a = g.b[m.fr][m.fc]
        (if (t != '.') 1000 + 10 * v(t) - v(a) / 10 else 0) + (if (a.lowercaseChar() == 'p' && (m.tr == 0 || m.tr == 7)) 800 else 0)
    }

    private fun negamax(g: Game, depth: Int, alpha0: Int, beta: Int, ply: Int): Int {
        if (System.currentTimeMillis() > deadline) { aborted = true; return 0 }
        val side = g.whiteTurn
        if (depth == 0) return if (side) eval(g) else -eval(g)
        val ms = g.allMoves(side)
        if (ms.isEmpty()) return if (g.inCheck(side)) -(100000 - ply) else 0
        var alpha = alpha0
        for (m in order(g, ms)) {
            val n = g.copy(); n.apply(m)
            val sc = -negamax(n, depth - 1, -beta, -alpha, ply + 1)
            if (aborted) return 0
            if (sc >= beta) return beta
            if (sc > alpha) alpha = sc
        }
        return alpha
    }

    /** level 1..4 (easy..expert). Call from a background thread with a copy of the game. */
    fun best(g: Game, level: Int): Move? {
        val ms = g.allMoves(g.whiteTurn).shuffled()
        if (ms.isEmpty()) return null
        if (level <= 1) {
            var bm = ms[0]; var bs = Int.MIN_VALUE
            for (m in ms) {
                val n = g.copy(); n.apply(m)
                val e = if (g.whiteTurn) eval(n) else -eval(n)
                val sc = e + (0..180).random()
                if (sc > bs) { bs = sc; bm = m }
            }
            return bm
        }
        val maxD = when (level) { 2 -> 2; 3 -> 3; else -> 5 }
        deadline = System.currentTimeMillis() + when (level) { 2 -> 1500L; 3 -> 3500L; else -> 6000L }
        var best = ms[0]
        for (d in 1..maxD) {
            aborted = false
            var bm: Move? = null; var alpha = -1000000
            val ord = order(g, ms).sortedByDescending { if (it === best) 1 else 0 }
            for (m in ord) {
                val n = g.copy(); n.apply(m)
                val sc = -negamax(n, d - 1, -1000000, -alpha, 1)
                if (aborted) break
                if (sc > alpha) { alpha = sc; bm = m }
            }
            if (aborted) break
            if (bm != null) best = bm
            if (alpha > 90000) break
        }
        return best
    }
}
