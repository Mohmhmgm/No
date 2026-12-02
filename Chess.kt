package com.chess.lan

import kotlin.math.abs

class Move(val fr: Int, val fc: Int, val tr: Int, val tc: Int)

private val ORTH = arrayOf(intArrayOf(-1, 0), intArrayOf(1, 0), intArrayOf(0, -1), intArrayOf(0, 1))
private val DIAG = arrayOf(intArrayOf(-1, -1), intArrayOf(-1, 1), intArrayOf(1, -1), intArrayOf(1, 1))
private val KG = ORTH + DIAG
private val KN = arrayOf(
    intArrayOf(-2, -1), intArrayOf(-2, 1), intArrayOf(-1, -2), intArrayOf(-1, 2),
    intArrayOf(1, -2), intArrayOf(1, 2), intArrayOf(2, -1), intArrayOf(2, 1)
)

/** Board: row 0 = black side (top), row 7 = white side. Uppercase = white. */
class Game {
    val b = Array(8) { CharArray(8) { '.' } }
    var whiteTurn = true
    var castle = booleanArrayOf(true, true, true, true) // K Q k q
    var ep: IntArray? = null

    init {
        val back = "rnbqkbnr"
        for (c in 0..7) {
            b[0][c] = back[c]; b[1][c] = 'p'
            b[6][c] = 'P'; b[7][c] = back[c].uppercaseChar()
        }
    }

    private fun copy(): Game {
        val g = Game()
        for (i in 0..7) g.b[i] = b[i].copyOf()
        g.whiteTurn = whiteTurn; g.castle = castle.copyOf(); g.ep = ep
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

    /** Applies a move (pawns auto-promote to queen). */
    fun apply(m: Move) {
        val p = b[m.fr][m.fc]
        val w = p.isUpperCase()
        val lp = p.lowercaseChar()
        if (lp == 'p' && m.fc != m.tc && b[m.tr][m.tc] == '.') b[m.fr][m.tc] = '.' // en passant
        if (lp == 'k' && abs(m.tc - m.fc) == 2) { // castling: move the rook
            if (m.tc == 6) { b[m.fr][5] = b[m.fr][7]; b[m.fr][7] = '.' }
            else { b[m.fr][3] = b[m.fr][0]; b[m.fr][0] = '.' }
        }
        b[m.tr][m.tc] = if (lp == 'p' && (m.tr == 0 || m.tr == 7)) (if (w) 'Q' else 'q') else p
        b[m.fr][m.fc] = '.'
        if (p == 'K') { castle[0] = false; castle[1] = false }
        if (p == 'k') { castle[2] = false; castle[3] = false }
        for ((rr, cc, i) in listOf(Triple(7, 7, 0), Triple(7, 0, 1), Triple(0, 7, 2), Triple(0, 0, 3)))
            if ((m.fr == rr && m.fc == cc) || (m.tr == rr && m.tc == cc)) castle[i] = false
        ep = if (lp == 'p' && abs(m.tr - m.fr) == 2) intArrayOf((m.fr + m.tr) / 2, m.fc) else null
        whiteTurn = !whiteTurn
    }

    fun status(mine: Boolean?): String {
        val side = whiteTurn
        val chk = inCheck(side)
        if (!hasMoves(side)) return if (chk) "Checkmate! ${if (side) "Black" else "White"} wins" else "Stalemate - draw"
        val base = when {
            mine == null -> (if (side) "White" else "Black") + " to move"
            mine == side -> "Your turn"
            else -> "Opponent's turn"
        }
        return base + if (chk) " - Check!" else ""
    }
}
