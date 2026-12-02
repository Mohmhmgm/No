package com.chess.lan

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothServerSocket
import android.bluetooth.BluetoothSocket
import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.SharedPreferences
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.Closeable
import java.io.InputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.util.Locale
import java.util.Random
import java.util.UUID
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

// -----------------------------------------------------------------------------
// Chess model and rules. This file is self-contained; no external chess library
// or third-party dependency is required.
// -----------------------------------------------------------------------------
data class Move(
    val fr: Int,
    val fc: Int,
    val tr: Int,
    val tc: Int,
    val promo: Char = 'Q'
)

private data class PositionSnapshot(
    val board: Array<CharArray>,
    val whiteTurn: Boolean,
    val whiteKingSide: Boolean,
    val whiteQueenSide: Boolean,
    val blackKingSide: Boolean,
    val blackQueenSide: Boolean,
    val enPassant: Int,
    val halfMove: Int,
    val fullMove: Int
)

data class MoveRecord(val move: Move, val notation: String)

class Game {
    var b: Array<CharArray> = emptyBoard()
        private set
    var whiteTurn: Boolean = true
        private set
    var history: MutableList<MoveRecord> = mutableListOf()
        private set

    private var whiteKingSide = true
    private var whiteQueenSide = true
    private var blackKingSide = true
    private var blackQueenSide = true
    private var enPassant = -1
    private var halfMove = 0
    private var fullMove = 1
    private val repetitions = HashMap<String, Int>()
    private val snapshots = ArrayList<PositionSnapshot>()

    init {
        reset()
    }

    fun reset() {
        b = arrayOf(
            "rnbqkbnr".toCharArray(), "pppppppp".toCharArray(),
            "........".toCharArray(), "........".toCharArray(),
            "........".toCharArray(), "........".toCharArray(),
            "PPPPPPPP".toCharArray(), "RNBQKBNR".toCharArray()
        )
        whiteTurn = true
        whiteKingSide = true
        whiteQueenSide = true
        blackKingSide = true
        blackQueenSide = true
        enPassant = -1
        halfMove = 0
        fullMove = 1
        history.clear()
        snapshots.clear()
        repetitions.clear()
        repetitions[positionKey()] = 1
    }

    private fun inside(r: Int, c: Int) = r in 0..7 && c in 0..7
    private fun sameSide(a: Char, white: Boolean) = a != '.' && a.isUpperCase() == white
    private fun enemy(a: Char, white: Boolean) = a != '.' && a.isUpperCase() != white

    private fun snapshot() = PositionSnapshot(
        Array(8) { b[it].clone() }, whiteTurn,
        whiteKingSide, whiteQueenSide, blackKingSide, blackQueenSide,
        enPassant, halfMove, fullMove
    )

    private fun restore(s: PositionSnapshot) {
        b = Array(8) { s.board[it].clone() }
        whiteTurn = s.whiteTurn
        whiteKingSide = s.whiteKingSide
        whiteQueenSide = s.whiteQueenSide
        blackKingSide = s.blackKingSide
        blackQueenSide = s.blackQueenSide
        enPassant = s.enPassant
        halfMove = s.halfMove
        fullMove = s.fullMove
    }

    fun searchCopy(): Game {
        val copy = Game()
        copy.restore(snapshot())
        copy.history.clear()
        copy.history.addAll(history)
        copy.repetitions.clear()
        copy.repetitions.putAll(repetitions)
        return copy
    }

    fun legal(r: Int, c: Int): List<Move> {
        if (!inside(r, c)) return emptyList()
        val piece = b[r][c]
        if (piece == '.' || piece.isUpperCase() != whiteTurn) return emptyList()
        return legalMovesFrom(r, c)
    }

    fun allLegalMoves(): List<Move> {
        val out = ArrayList<Move>(40)
        for (r in 0..7) for (c in 0..7) {
            val piece = b[r][c]
            if (piece != '.' && piece.isUpperCase() == whiteTurn) out.addAll(legalMovesFrom(r, c))
        }
        return out
    }

    private fun legalMovesFrom(r: Int, c: Int): List<Move> {
        val piece = b[r][c]
        val pseudo = pseudoMoves(r, c, piece)
        val result = ArrayList<Move>(pseudo.size)
        for (m in pseudo) {
            val before = snapshot()
            applyCore(m)
            val safe = !inCheck(!whiteTurn)
            restore(before)
            if (safe) result.add(m)
        }
        return result
    }

    private fun pseudoMoves(r: Int, c: Int, piece: Char): List<Move> {
        val out = ArrayList<Move>()
        val white = piece.isUpperCase()
        val type = piece.lowercaseChar()
        fun add(tr: Int, tc: Int, promo: Char = 'Q') {
            if (inside(tr, tc) && !sameSide(b[tr][tc], white) && b[tr][tc].lowercaseChar() != 'k') {
                out.add(Move(r, c, tr, tc, promo))
            }
        }
        when (type) {
            'p' -> {
                val d = if (white) -1 else 1
                val start = if (white) 6 else 1
                val last = if (white) 0 else 7
                val one = r + d
                if (inside(one, c) && b[one][c] == '.') {
                    if (one == last) listOf('Q', 'R', 'B', 'N').forEach { out.add(Move(r, c, one, c, it)) }
                    else {
                        out.add(Move(r, c, one, c))
                        val two = r + d * 2
                        if (r == start && b[two][c] == '.') out.add(Move(r, c, two, c))
                    }
                }
                for (dc in intArrayOf(-1, 1)) {
                    val tr = r + d
                    val tc = c + dc
                    if (inside(tr, tc) && ((enemy(b[tr][tc], white) && b[tr][tc].lowercaseChar() != 'k') || (enPassant == tr * 8 + tc && b[r][tc].lowercaseChar() == 'p'))) {
                        if (tr == last) listOf('Q', 'R', 'B', 'N').forEach { out.add(Move(r, c, tr, tc, it)) }
                        else out.add(Move(r, c, tr, tc))
                    }
                }
            }
            'n' -> {
                val ds = arrayOf(
                    intArrayOf(-2, -1), intArrayOf(-2, 1), intArrayOf(-1, -2), intArrayOf(-1, 2),
                    intArrayOf(1, -2), intArrayOf(1, 2), intArrayOf(2, -1), intArrayOf(2, 1)
                )
                ds.forEach { add(r + it[0], c + it[1]) }
            }
            'b', 'r', 'q' -> {
                val dirs = ArrayList<IntArray>()
                if (type != 'r') dirs.addAll(listOf(intArrayOf(-1, -1), intArrayOf(-1, 1), intArrayOf(1, -1), intArrayOf(1, 1)))
                if (type != 'b') dirs.addAll(listOf(intArrayOf(-1, 0), intArrayOf(1, 0), intArrayOf(0, -1), intArrayOf(0, 1)))
                for (d in dirs) {
                    var tr = r + d[0]
                    var tc = c + d[1]
                    while (inside(tr, tc)) {
                        if (sameSide(b[tr][tc], white)) break
                        if (b[tr][tc].lowercaseChar() != 'k') out.add(Move(r, c, tr, tc))
                        if (b[tr][tc] != '.') break
                        tr += d[0]
                        tc += d[1]
                    }
                }
            }
            'k' -> {
                for (dr in -1..1) for (dc in -1..1) if (dr != 0 || dc != 0) add(r + dr, c + dc)
                if (white && r == 7 && c == 4 && !inCheck(true)) {
                    if (whiteKingSide && b[7][5] == '.' && b[7][6] == '.' && b[7][7] == 'R' &&
                        !isSquareAttacked(7, 5, false) && !isSquareAttacked(7, 6, false)) out.add(Move(7, 4, 7, 6))
                    if (whiteQueenSide && b[7][1] == '.' && b[7][2] == '.' && b[7][3] == '.' && b[7][0] == 'R' &&
                        !isSquareAttacked(7, 3, false) && !isSquareAttacked(7, 2, false)) out.add(Move(7, 4, 7, 2))
                } else if (!white && r == 0 && c == 4 && !inCheck(false)) {
                    if (blackKingSide && b[0][5] == '.' && b[0][6] == '.' && b[0][7] == 'r' &&
                        !isSquareAttacked(0, 5, true) && !isSquareAttacked(0, 6, true)) out.add(Move(0, 4, 0, 6))
                    if (blackQueenSide && b[0][1] == '.' && b[0][2] == '.' && b[0][3] == '.' && b[0][0] == 'r' &&
                        !isSquareAttacked(0, 3, true) && !isSquareAttacked(0, 2, true)) out.add(Move(0, 4, 0, 2))
                }
            }
        }
        return out
    }

    private fun isSquareAttacked(r: Int, c: Int, byWhite: Boolean): Boolean {
        // Pawn attacks are intentionally checked from the attacking side's origin row.
        val pawnRow = r + if (byWhite) 1 else -1
        for (dc in intArrayOf(-1, 1)) {
            val pc = c + dc
            if (inside(pawnRow, pc) && b[pawnRow][pc] == if (byWhite) 'P' else 'p') return true
        }
        val knightSteps = arrayOf(
            intArrayOf(-2, -1), intArrayOf(-2, 1), intArrayOf(-1, -2), intArrayOf(-1, 2),
            intArrayOf(1, -2), intArrayOf(1, 2), intArrayOf(2, -1), intArrayOf(2, 1)
        )
        for (d in knightSteps) {
            val rr = r + d[0]; val cc = c + d[1]
            if (inside(rr, cc) && b[rr][cc] == if (byWhite) 'N' else 'n') return true
        }
        for (dr in -1..1) for (dc in -1..1) {
            if (dr == 0 && dc == 0) continue
            val rr = r + dr; val cc = c + dc
            if (inside(rr, cc) && b[rr][cc] == if (byWhite) 'K' else 'k') return true
        }
        val dirs = listOf(
            intArrayOf(-1, 0), intArrayOf(1, 0), intArrayOf(0, -1), intArrayOf(0, 1),
            intArrayOf(-1, -1), intArrayOf(-1, 1), intArrayOf(1, -1), intArrayOf(1, 1)
        )
        for (d in dirs) {
            var rr = r + d[0]; var cc = c + d[1]; var distance = 1
            while (inside(rr, cc)) {
                val x = b[rr][cc]
                if (x != '.') {
                    if (x.isUpperCase() == byWhite) {
                        val kind = x.lowercaseChar()
                        if (kind == 'q' || (distance == 1 && kind == 'k') ||
                            (d[0] == 0 || d[1] == 0) && kind == 'r' ||
                            (d[0] != 0 && d[1] != 0) && kind == 'b') return true
                    }
                    break
                }
                rr += d[0]; cc += d[1]; distance++
            }
        }
        return false
    }

    fun inCheck(white: Boolean): Boolean {
        val king = if (white) 'K' else 'k'
        for (r in 0..7) for (c in 0..7) if (b[r][c] == king) return isSquareAttacked(r, c, !white)
        return false
    }

    fun hasMoves(white: Boolean = whiteTurn): Boolean {
        if (white == whiteTurn) return allLegalMoves().isNotEmpty()
        val old = whiteTurn
        whiteTurn = white
        val result = allLegalMoves().isNotEmpty()
        whiteTurn = old
        return result
    }

    fun play(move: Move): Boolean {
        if (!inside(move.fr, move.fc) || !inside(move.tr, move.tc)) return false
        val legal = legalMovesFrom(move.fr, move.fc)
        val chosen = legal.firstOrNull {
            it.tr == move.tr && it.tc == move.tc &&
                (b[move.fr][move.fc].lowercaseChar() != 'p' || move.tr !in intArrayOf(0, 7) ||
                    it.promo.equals(move.promo, true))
        } ?: return false
        val before = snapshot()
        val notation = makeNotation(chosen)
        applyCore(chosen)
        val check = inCheck(whiteTurn)
        val noMoves = allLegalMoves().isEmpty()
        val suffix = if (check && noMoves) "#" else if (check) "+" else ""
        history.add(MoveRecord(chosen, notation + suffix))
        val key = positionKey()
        repetitions[key] = (repetitions[key] ?: 0) + 1
        // Keep the full pre-move state in a private parallel stack for reliable undo.
        snapshots.add(before)
        return true
    }

    fun undo(): Boolean {
        if (history.isEmpty() || snapshots.isEmpty()) return false
        val current = positionKey()
        val count = repetitions[current] ?: 0
        if (count <= 1) repetitions.remove(current) else repetitions[current] = count - 1
        val before = snapshots.removeAt(snapshots.lastIndex)
        history.removeAt(history.lastIndex)
        restore(before)
        return true
    }

    internal fun searchMake(move: Move) = applyCore(move)
    internal fun searchRestore(s: Any) = restore(s as PositionSnapshot)
    internal fun searchSnapshot(): Any = snapshot()

    private fun makeNotation(m: Move): String {
        val piece = b[m.fr][m.fc]
        val target = b[m.tr][m.tc]
        val castle = piece.lowercaseChar() == 'k' && abs(m.tc - m.fc) == 2
        if (castle) return if (m.tc > m.fc) "O-O" else "O-O-O"
        val capture = target != '.' || (piece.lowercaseChar() == 'p' && m.fc != m.tc)
        val prefix = if (piece.lowercaseChar() == 'p') "" else piece.uppercaseChar().toString()
        val from = "${('a' + m.fc)}${8 - m.fr}"
        val to = "${('a' + m.tc)}${8 - m.tr}"
        val promote = if (piece.lowercaseChar() == 'p' && m.tr in intArrayOf(0, 7)) "=${m.promo.uppercaseChar()}" else ""
        return prefix + (if (capture) if (prefix.isEmpty()) from[0].toString() + "x" else "x" else "") + to + promote
    }

    private fun applyCore(m: Move) {
        val piece = b[m.fr][m.fc]
        val target = b[m.tr][m.tc]
        val white = piece.isUpperCase()
        val kind = piece.lowercaseChar()
        // Moving/captured rooks can remove castling rights.
        if (piece == 'K') { whiteKingSide = false; whiteQueenSide = false }
        if (piece == 'k') { blackKingSide = false; blackQueenSide = false }
        if (piece == 'R' && m.fr == 7 && m.fc == 0) whiteQueenSide = false
        if (piece == 'R' && m.fr == 7 && m.fc == 7) whiteKingSide = false
        if (piece == 'r' && m.fr == 0 && m.fc == 0) blackQueenSide = false
        if (piece == 'r' && m.fr == 0 && m.fc == 7) blackKingSide = false
        if (target == 'R' && m.tr == 7 && m.tc == 0) whiteQueenSide = false
        if (target == 'R' && m.tr == 7 && m.tc == 7) whiteKingSide = false
        if (target == 'r' && m.tr == 0 && m.tc == 0) blackQueenSide = false
        if (target == 'r' && m.tr == 0 && m.tc == 7) blackKingSide = false

        // En-passant capture.
        if (kind == 'p' && m.fc != m.tc && target == '.') b[m.fr][m.tc] = '.'
        b[m.tr][m.tc] = piece
        b[m.fr][m.fc] = '.'

        // Castling rook move.
        if (kind == 'k' && abs(m.tc - m.fc) == 2) {
            if (m.tc == 6) { b[m.tr][5] = b[m.tr][7]; b[m.tr][7] = '.' }
            else if (m.tc == 2) { b[m.tr][3] = b[m.tr][0]; b[m.tr][0] = '.' }
        }
        // Promotion: promote character is always stored uppercase in Move.
        if (kind == 'p' && m.tr in intArrayOf(0, 7)) {
            val chosen = m.promo.uppercaseChar().takeIf { it in "QRBN" } ?: 'Q'
            b[m.tr][m.tc] = if (white) chosen else chosen.lowercaseChar()
        }

        enPassant = -1
        if (kind == 'p' && abs(m.tr - m.fr) == 2) enPassant = ((m.tr + m.fr) / 2) * 8 + m.fc
        halfMove = if (kind == 'p' || target != '.' || (kind == 'p' && m.fc != m.tc)) 0 else halfMove + 1
        if (!whiteTurn) fullMove++
        whiteTurn = !whiteTurn
    }

    private fun positionKey(): String {
        val board = buildString(72) { for (r in 0..7) for (c in 0..7) append(b[r][c]) }
        val rights = buildString {
            if (whiteKingSide) append('K'); if (whiteQueenSide) append('Q')
            if (blackKingSide) append('k'); if (blackQueenSide) append('q')
        }.ifEmpty { "-" }
        return "$board|${if (whiteTurn) 'w' else 'b'}|$rights|$enPassant"
    }

    fun isThreefold() = (repetitions[positionKey()] ?: 0) >= 3
    fun isFiftyMoveDraw() = halfMove >= 100

    fun isInsufficientMaterial(): Boolean {
        val pieces = ArrayList<Pair<Char, Pair<Int, Int>>>()
        for (r in 0..7) for (c in 0..7) {
            val p = b[r][c]
            if (p != '.' && p.lowercaseChar() != 'k') pieces.add(p to (r to c))
        }
        if (pieces.isEmpty()) return true
        if (pieces.any { it.first.lowercaseChar() in "pqr" }) return false
        if (pieces.size <= 1) return true
        if (pieces.size == 2 && pieces.all { it.first.lowercaseChar() == 'n' }) {
            val whiteKnights = pieces.count { it.first.isUpperCase() }
            val blackKnights = pieces.size - whiteKnights
            if (whiteKnights == 2 || blackKnights == 2) return true
        }
        if (pieces.all { it.first.lowercaseChar() == 'b' }) {
            val colors = pieces.map { (it.second.first + it.second.second) % 2 }.distinct()
            return colors.size == 1
        }
        return false
    }

    companion object {
        private fun emptyBoard() = Array(8) { CharArray(8) { '.' } }
    }
}

// -----------------------------------------------------------------------------
// Small built-in chess engine: four levels, alpha-beta search and a time/node
// ceiling so the UI remains responsive on older Android phones.
// -----------------------------------------------------------------------------
object ChessAI {
    private val random = Random()
    private val values = mapOf('p' to 100, 'n' to 320, 'b' to 335, 'r' to 500, 'q' to 900, 'k' to 20000)
    private class SearchLimit : RuntimeException()
    private var deadline = 0L
    private var nodeLimit = 30000
    private var nodes = 0

    fun chooseMove(game: Game, level: Int): Move? {
        val legal = game.allLegalMoves()
        if (legal.isEmpty()) return null
        if (level <= 0) return legal[random.nextInt(legal.size)]
        deadline = SystemClock.elapsedRealtime() + if (level >= 3) 1450L else 700L
        nodeLimit = when (level) { 1 -> 2500; 2 -> 12000; else -> 40000 }
        nodes = 0
        var best = legal[random.nextInt(legal.size)]
        val maxDepth = when (level) { 1 -> 1; 2 -> 3; else -> 5 }
        for (depth in 1..maxDepth) {
            try {
                var alpha = -1_000_000
                var localBest = best
                val ordered = orderMoves(game, legal)
                for (m in ordered) {
                    checkLimit()
                    val snap = game.searchSnapshot()
                    game.searchMake(m)
                    val score = -negamax(game, depth - 1, -1_000_000, -alpha, 1)
                    game.searchRestore(snap)
                    if (score > alpha) { alpha = score; localBest = m }
                }
                best = localBest
            } catch (_: SearchLimit) {
                break
            } catch (_: Throwable) {
                break
            }
        }
        return best
    }

    private fun checkLimit() {
        nodes++
        if (nodes > nodeLimit || SystemClock.elapsedRealtime() > deadline) throw SearchLimit()
    }

    private fun negamax(g: Game, depth: Int, alphaIn: Int, beta: Int, ply: Int): Int {
        checkLimit()
        val alphaStart = alphaIn
        val moves = g.allLegalMoves()
        if (moves.isEmpty()) return if (g.inCheck(g.whiteTurn)) -100000 + ply else 0
        if (depth <= 0) return if (g.whiteTurn) evaluateWhite(g) else -evaluateWhite(g)
        var alpha = alphaIn
        val ordered = orderMoves(g, moves)
        for (m in ordered) {
            val snap = g.searchSnapshot()
            g.searchMake(m)
            val score = -negamax(g, depth - 1, -beta, -alpha, ply + 1)
            g.searchRestore(snap)
            if (score > alpha) alpha = score
            if (alpha >= beta) break
        }
        if (alpha == alphaStart) return alpha
        return alpha
    }

    private fun orderMoves(g: Game, moves: List<Move>): List<Move> = moves.sortedByDescending { m ->
        val attacker = g.b[m.fr][m.fc].lowercaseChar()
        var victim = g.b[m.tr][m.tc].lowercaseChar()
        if (attacker == 'p' && m.fc != m.tc && victim == '.') victim = 'p'
        val capture = if (victim == '.') 0 else (values[victim] ?: 0) * 10 - (values[attacker] ?: 0)
        val promotion = if (attacker == 'p' && m.tr in intArrayOf(0, 7)) (values[m.promo.lowercaseChar()] ?: 900) else 0
        capture + promotion + if (attacker == 'k' && abs(m.tc - m.fc) == 2) 30 else 0
    }

    private fun evaluateWhite(g: Game): Int {
        var score = 0
        var bishopsWhite = 0
        var bishopsBlack = 0
        for (r in 0..7) for (c in 0..7) {
            val p = g.b[r][c]
            if (p == '.') continue
            val white = p.isUpperCase()
            val kind = p.lowercaseChar()
            val sign = if (white) 1 else -1
            score += sign * (values[kind] ?: 0)
            val center = 7 - (abs(3.5f - r) + abs(3.5f - c)).toInt()
            when (kind) {
                'p' -> score += sign * ((if (white) 6 - r else r - 1) * 7 + center * 2)
                'n' -> score += sign * center * 8
                'b' -> { score += sign * center * 4; if (white) bishopsWhite++ else bishopsBlack++ }
                'q' -> score += sign * center * 2
                'k' -> if (g.history.size < 24) score -= sign * center * 3
            }
        }
        if (bishopsWhite >= 2) score += 28
        if (bishopsBlack >= 2) score -= 28
        return score
    }
}

// -----------------------------------------------------------------------------
// Socket wrapper. Network IO is never performed on the Android UI thread.
// -----------------------------------------------------------------------------
private class Conn(sock: Closeable, input: InputStream, output: OutputStream) {
    private val socket = sock
    private val reader: BufferedReader = input.bufferedReader()
    private val writer: BufferedWriter = output.bufferedWriter()
    private val writerExecutor: ExecutorService = Executors.newSingleThreadExecutor()
    @Volatile var alive = true
        private set

    fun send(message: String) {
        if (!alive) return
        writerExecutor.execute {
            try {
                synchronized(writer) {
                    writer.write(message)
                    writer.newLine()
                    writer.flush()
                }
            } catch (_: Exception) { alive = false }
        }
    }

    fun listen(onMessage: (String) -> Unit, onClosed: () -> Unit) {
        Thread({
            try {
                while (alive) {
                    val line = reader.readLine() ?: break
                    if (line.isNotBlank()) onMessage(line)
                }
            } catch (_: Exception) {
                // A peer disconnect is handled through onClosed.
            } finally {
                val wasAlive = alive
                alive = false
                if (wasAlive) onClosed()
            }
        }, "Chess-network-reader").apply { isDaemon = true; start() }
    }

    fun close() {
        alive = false
        try { socket.close() } catch (_: Exception) {}
        try { writerExecutor.shutdownNow() } catch (_: Exception) {}
    }
}

// -----------------------------------------------------------------------------
// Board renderer and touch controller.
// -----------------------------------------------------------------------------
private class BoardView(
    context: Context,
    private val game: Game,
    private val playerColor: Boolean?,
    private val onMove: (Move) -> Unit,
    private val onPromotion: (Boolean, (Char) -> Unit) -> Unit
) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var selected: Pair<Int, Int>? = null
    private var targets: List<Move> = emptyList()
    private var hint: Move? = null
    private var lastMove: Move? = null
    var flipped = false
        set(value) { field = value; invalidate() }
    var lightSquare = 0xFFF0D9B5.toInt()
    var darkSquare = 0xFFB58863.toInt()
    var highlightColor = 0x997EE06A.toInt()
    var showCoordinates = true
    var showLastMove = true
    var showLegalMoves = true
    var pieceStyle = 1

    private val whiteGradient = LinearGradient(0f, 0f, 0f, 120f, 0xFFFFFFFF.toInt(), 0xFFD7D7D7.toInt(), Shader.TileMode.CLAMP)
    private val blackGradient = LinearGradient(0f, 0f, 0f, 120f, 0xFF666666.toInt(), 0xFF151515.toInt(), Shader.TileMode.CLAMP)
    private val goldGradient = LinearGradient(0f, 0f, 120f, 120f, 0xFFFFF1A8.toInt(), 0xFFB7791F.toInt(), Shader.TileMode.CLAMP)

    init {
        isClickable = true
        contentDescription = "Chess board"
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = MeasureSpec.getSize(heightMeasureSpec)
        val maxW = if (MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED) w else w
        val maxH = if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.UNSPECIFIED) maxW else h
        val size = min(maxW, maxH).coerceAtLeast(1)
        setMeasuredDimension(size, size)
    }

    fun refreshBoard() {
        selected = null
        targets = emptyList()
        lastMove = game.history.lastOrNull()?.move
        hint = null
        invalidate()
    }

    fun showHint(move: Move?) { hint = move; invalidate() }

    private fun glyph(piece: Char): String = when (piece) {
        'K' -> "♔"; 'Q' -> "♕"; 'R' -> "♖"; 'B' -> "♗"; 'N' -> "♘"; 'P' -> "♙"
        'k' -> "♚"; 'q' -> "♛"; 'r' -> "♜"; 'b' -> "♝"; 'n' -> "♞"; else -> "♟"
    } + "\uFE0E"

    private fun drawPiece(canvas: Canvas, piece: Char, x: Float, y: Float, size: Float) {
        val white = piece.isUpperCase()
        val centerX = x + size / 2f
        val baseline = y + size * 0.79f
        val text = glyph(piece)
        paint.textAlign = Paint.Align.CENTER
        paint.typeface = Typeface.create("serif", Typeface.BOLD)
        paint.textSize = size * if (pieceStyle == 3) 0.72f else 0.82f
        paint.style = Paint.Style.FILL
        paint.shader = null
        paint.color = 0x55000000
        canvas.drawText(text, centerX + size * 0.025f, baseline + size * 0.045f, paint)

        if (pieceStyle == 0) {
            paint.color = if (white) 0xFFFFFDF5.toInt() else 0xFF171717.toInt()
            canvas.drawText(text, centerX, baseline, paint)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = size * 0.025f
            paint.color = if (white) 0xFF594A3A.toInt() else 0xFFE8E0D0.toInt()
            canvas.drawText(text, centerX, baseline, paint)
        } else if (pieceStyle == 2) {
            paint.shader = if (white) goldGradient else blackGradient
            paint.color = Color.WHITE
            canvas.drawText(text, centerX, baseline, paint)
            paint.shader = null
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = size * 0.035f
            paint.color = 0xFFB7791F.toInt()
            canvas.drawText(text, centerX, baseline, paint)
        } else {
            paint.shader = if (white) whiteGradient else blackGradient
            paint.color = Color.WHITE
            canvas.drawText(text, centerX, baseline, paint)
            paint.shader = null
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = size * 0.032f
            paint.color = if (white) 0xFF40352B.toInt() else 0xFFBDBDBD.toInt()
            canvas.drawText(text, centerX, baseline, paint)
            if (pieceStyle == 3) {
                paint.style = Paint.Style.FILL
                paint.textSize = size * 0.15f
                paint.color = if (white) 0xFFB7791F.toInt() else 0xFF81B64C.toInt()
                canvas.drawCircle(centerX, y + size * 0.82f, size * 0.035f, paint)
            }
        }
        paint.style = Paint.Style.FILL
        paint.shader = null
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val size = width / 8f
        if (size <= 0f) return
        canvas.save()
        val clip = Path().apply {
            addRoundRect(RectF(0f, 0f, width.toFloat(), height.toFloat()), size * 0.12f, size * 0.12f, Path.Direction.CW)
        }
        canvas.clipPath(clip)
        for (vr in 0..7) for (vc in 0..7) {
            val r = if (flipped) 7 - vr else vr
            val c = if (flipped) 7 - vc else vc
            val x = vc * size
            val y = vr * size
            val isLight = (r + c) % 2 == 0
            paint.style = Paint.Style.FILL
            paint.shader = null
            paint.color = if (isLight) lightSquare else darkSquare
            canvas.drawRect(x, y, x + size, y + size, paint)

            if (showLastMove && lastMove != null &&
                ((lastMove!!.fr == r && lastMove!!.fc == c) || (lastMove!!.tr == r && lastMove!!.tc == c))) {
                paint.color = highlightColor
                canvas.drawRect(x, y, x + size, y + size, paint)
            }
            if (selected == Pair(r, c)) {
                paint.color = 0x777EE06A
                canvas.drawRect(x, y, x + size, y + size, paint)
            }
            if (hint != null && ((hint!!.fr == r && hint!!.fc == c) || (hint!!.tr == r && hint!!.tc == c))) {
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = size * 0.055f
                paint.color = 0xFFFFD54F.toInt()
                canvas.drawRect(x + size * 0.07f, y + size * 0.07f, x + size * 0.93f, y + size * 0.93f, paint)
                paint.style = Paint.Style.FILL
            }

            val piece = game.b[r][c]
            if (game.inCheck(game.whiteTurn) && piece == if (game.whiteTurn) 'K' else 'k') {
                paint.shader = RadialGradient(x + size / 2, y + size / 2, size * 0.75f,
                    intArrayOf(0x99FF2424.toInt(), 0x00FF2424), null, Shader.TileMode.CLAMP)
                canvas.drawRect(x, y, x + size, y + size, paint)
                paint.shader = null
            }

            if (showCoordinates) {
                paint.textSize = size * 0.17f
                paint.typeface = Typeface.DEFAULT_BOLD
                paint.color = if (isLight) darkSquare else lightSquare
                if (vc == 0) {
                    paint.textAlign = Paint.Align.LEFT
                    canvas.drawText("${8 - r}", x + size * 0.055f, y + size * 0.20f, paint)
                }
                if (vr == 7) {
                    paint.textAlign = Paint.Align.RIGHT
                    canvas.drawText(('a' + c).toString(), x + size * 0.94f, y + size * 0.95f, paint)
                }
            }
            if (piece != '.') drawPiece(canvas, piece, x, y, size)
            if (showLegalMoves && targets.any { it.tr == r && it.tc == c }) {
                if (piece == '.') {
                    paint.color = 0x66000000
                    canvas.drawCircle(x + size / 2, y + size / 2, size * 0.13f, paint)
                } else {
                    paint.style = Paint.Style.STROKE
                    paint.strokeWidth = size * 0.065f
                    paint.color = 0x88000000.toInt()
                    canvas.drawCircle(x + size / 2, y + size / 2, size * 0.43f, paint)
                    paint.style = Paint.Style.FILL
                }
            }
        }
        canvas.restore()
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.action != MotionEvent.ACTION_DOWN) return true
        if (playerColor != null && playerColor != game.whiteTurn) return true
        if (game.allLegalMoves().isEmpty()) return true
        val size = width / 8f
        if (size <= 0) return true
        val vr = (event.y / size).toInt().coerceIn(0, 7)
        val vc = (event.x / size).toInt().coerceIn(0, 7)
        val r = if (flipped) 7 - vr else vr
        val c = if (flipped) 7 - vc else vc
        val destination = targets.firstOrNull { it.tr == r && it.tc == c }
        val piece = game.b[r][c]
        if (destination != null) {
            performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            val moving = game.b[destination.fr][destination.fc]
            if (moving.lowercaseChar() == 'p' && destination.tr in intArrayOf(0, 7)) {
                onPromotion(moving.isUpperCase()) { selectedPromotion ->
                    onMove(Move(destination.fr, destination.fc, destination.tr, destination.tc, selectedPromotion))
                }
            } else onMove(destination)
            selected = null
            targets = emptyList()
        } else if (piece != '.' && piece.isUpperCase() == game.whiteTurn) {
            selected = r to c
            targets = game.legal(r, c)
            hint = null
            performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        } else {
            selected = null
            targets = emptyList()
        }
        invalidate()
        return true
    }
}

// -----------------------------------------------------------------------------
// Android activity: polished native UI, local / AI / Hotspot-Wi-Fi multiplayer,
// settings, clocks, move history, promotion chooser and connection handling.
// -----------------------------------------------------------------------------
class MainActivity : Activity() {
    private enum class Mode { LOCAL, AI, NETWORK }

    private val uiHandler = Handler(Looper.getMainLooper())
    private val networkExecutor = Executors.newCachedThreadPool()
    private val aiExecutor = Executors.newSingleThreadExecutor()
    private val bluetoothServiceId = UUID.fromString("2c6e18f8-4b66-4a2f-95f1-3a7d6cf8d23b")
    private var pendingBluetoothAction: (() -> Unit)? = null
    @Volatile private var waitingBluetoothServer: Closeable? = null
    @Volatile private var waitingBluetoothSocket: Closeable? = null
    private lateinit var prefs: SharedPreferences
    private var connection: Conn? = null
    @Volatile private var waitingServer: ServerSocket? = null
    @Volatile private var waitingWifiSocket: Closeable? = null
    @Volatile private var connectAttempt = 0
    private var sessionId = 0
    private var game: Game? = null
    private var board: BoardView? = null
    private var mode = Mode.LOCAL
    private var myWhite = true
    private var gameOver = false
    private var aiThinking = false
    private var aiLevel = 2
    private var timeMinutes = 10
    private var whiteSeconds = 600
    private var blackSeconds = 600
    private var lastTick = 0L
    private var timerRunnable: Runnable? = null
    private var tvStatus: TextView? = null
    private var tvHistory: TextView? = null
    private var tvTopName: TextView? = null
    private var tvBottomName: TextView? = null
    private var tvTopClock: TextView? = null
    private var tvBottomClock: TextView? = null

    private var soundEnabled = true
    private var vibrationEnabled = true
    private var showCoords = true
    private var showLastMove = true
    private var showLegalMoves = true
    private var autoFlip = true
    private var boardTheme = 0
    private var pieceStyle = 1

    private val themes = arrayOf(
        intArrayOf(0xFFF0D9B5.toInt(), 0xFFB58863.toInt(), 0xFF88B05D.toInt()),
        intArrayOf(0xFFEDEED1.toInt(), 0xFF779556.toInt(), 0xFFB6C88B.toInt()),
        intArrayOf(0xFFDEE3E6.toInt(), 0xFF8CA2AD.toInt(), 0xFF8FC0DD.toInt()),
        intArrayOf(0xFFE8E8E8.toInt(), 0xFF4D4D4D.toInt(), 0xFF8BC34A.toInt()),
        intArrayOf(0xFF3C3F41.toInt(), 0xFF232526.toInt(), 0xFF00E676.toInt()),
        intArrayOf(0xFFE6DAF0.toInt(), 0xFF8866A8.toInt(), 0xFFC18AD7.toInt()),
        intArrayOf(0xFFF7E4C6.toInt(), 0xFFC87D55.toInt(), 0xFFFFB74D.toInt()),
        intArrayOf(0xFFD5E8E4.toInt(), 0xFF49847B.toInt(), 0xFF80CBC4.toInt()),
        intArrayOf(0xFFDDE7F7.toInt(), 0xFF456A9A.toInt(), 0xFF90CAF9.toInt()),
        intArrayOf(0xFFF3E5D8.toInt(), 0xFF8D6E63.toInt(), 0xFFFFCC80.toInt())
    )

    private val BG = 0xFF101315.toInt()
    private val CARD = 0xFF1B2226.toInt()
    private val CARD_ALT = 0xFF252F35.toInt()
    private val GREEN = 0xFF81B64C.toInt()
    private val BLUE = 0xFF2879D0.toInt()
    private val GOLD = 0xFFD89B35.toInt()
    private val RED = 0xFFB94A48.toInt()
    private val DIM = 0xFFAAB4B9.toInt()

    private fun tr(ar: String, en: String) = if (Locale.getDefault().language == "ar") ar else en
    private fun dp(value: Int) = (value * resources.displayMetrics.density + 0.5f).toInt()
    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = getSharedPreferences("chess_lan_ultra", MODE_PRIVATE)
        loadSettings()
        window.statusBarColor = BG
        window.navigationBarColor = BG
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        mainMenu()
    }

    private fun loadSettings() {
        soundEnabled = prefs.getBoolean("sound", true)
        vibrationEnabled = prefs.getBoolean("vibration", true)
        showCoords = prefs.getBoolean("coords", true)
        showLastMove = prefs.getBoolean("lastMove", true)
        showLegalMoves = prefs.getBoolean("legal", true)
        autoFlip = prefs.getBoolean("autoFlip", true)
        boardTheme = prefs.getInt("theme", 0).coerceIn(themes.indices)
        pieceStyle = prefs.getInt("pieceStyle", 1).coerceIn(0, 3)
        aiLevel = prefs.getInt("aiLevel", 2).coerceIn(0, 3)
        timeMinutes = prefs.getInt("time", 10).coerceIn(0, 60)
    }

    private fun saveSettings() {
        prefs.edit()
            .putBoolean("sound", soundEnabled)
            .putBoolean("vibration", vibrationEnabled)
            .putBoolean("coords", showCoords)
            .putBoolean("lastMove", showLastMove)
            .putBoolean("legal", showLegalMoves)
            .putBoolean("autoFlip", autoFlip)
            .putInt("theme", boardTheme)
            .putInt("pieceStyle", pieceStyle)
            .putInt("aiLevel", aiLevel)
            .putInt("time", timeMinutes)
            .apply()
    }

    private fun makeBackground(color: Int, radius: Int = 16, stroke: Int? = null): GradientDrawable = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
        if (stroke != null) setStroke(dp(1), stroke)
    }

    private fun label(text: String, size: Float, color: Int = Color.WHITE, bold: Boolean = false): TextView = TextView(this).apply {
        this.text = text
        textSize = size
        setTextColor(color)
        gravity = Gravity.CENTER
        if (bold) typeface = Typeface.DEFAULT_BOLD
        includeFontPadding = true
    }

    private fun button(text: String, color: Int = CARD_ALT, action: () -> Unit): Button = Button(this).apply {
        this.text = text
        setTextColor(Color.WHITE)
        textSize = 14f
        isAllCaps = false
        typeface = Typeface.DEFAULT_BOLD
        background = makeBackground(color, 14)
        stateListAnimator = null
        minHeight = dp(48)
        setPadding(dp(8), dp(6), dp(8), dp(6))
        setOnClickListener { action() }
        layoutParams = LinearLayout.LayoutParams(0, dp(50), 1f).apply {
            setMargins(dp(4), dp(4), dp(4), dp(4))
        }
    }

    private fun smallButton(text: String, color: Int = CARD_ALT, action: () -> Unit): Button = button(text, color, action).apply {
        textSize = 12f
        minHeight = dp(42)
        layoutParams = LinearLayout.LayoutParams(0, dp(43), 1f).apply {
            setMargins(dp(3), dp(3), dp(3), dp(3))
        }
    }

    private fun horizontal(vararg views: View) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
        views.forEach { addView(it) }
    }

    private fun page() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(14), dp(16), dp(14))
        setBackgroundColor(BG)
    }

    private fun card() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(12), dp(12), dp(12), dp(12))
        background = makeBackground(CARD, 18)
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            setMargins(0, dp(6), 0, dp(6))
        }
    }

    private fun endCurrentSession(closeConnection: Boolean = true) {
        sessionId++
        connectAttempt++ // invalidate any pending host/join task
        stopClock()
        waitingServer?.let { try { it.close() } catch (_: Exception) {} }
        waitingServer = null
        waitingWifiSocket?.let { try { it.close() } catch (_: Exception) {} }
        waitingWifiSocket = null
        waitingBluetoothServer?.let { try { it.close() } catch (_: Exception) {} }
        waitingBluetoothServer = null
        waitingBluetoothSocket?.let { try { it.close() } catch (_: Exception) {} }
        waitingBluetoothSocket = null
        if (closeConnection) {
            connection?.close()
            connection = null
        }
        game = null
        board = null
        gameOver = false
        aiThinking = false
    }

    override fun onBackPressed() {
        if (game != null || waitingServer != null || waitingWifiSocket != null || waitingBluetoothServer != null || waitingBluetoothSocket != null || connection != null) {
            AlertDialog.Builder(this)
                .setTitle(tr("العودة للقائمة؟", "Return to menu?"))
                .setMessage(tr("ستنتهي جلسة اللعب الحالية.", "The current game session will close."))
                .setPositiveButton(tr("نعم", "Yes")) { _, _ -> mainMenu() }
                .setNegativeButton(tr("متابعة اللعب", "Keep playing"), null)
                .show()
        } else super.onBackPressed()
    }

    override fun onDestroy() {
        endCurrentSession()
        networkExecutor.shutdownNow()
        aiExecutor.shutdownNow()
        super.onDestroy()
    }

    // ------------------------------ Main menu ------------------------------
    private fun mainMenu() {
        endCurrentSession()
        val root = page()
        root.gravity = Gravity.CENTER_HORIZONTAL
        root.addView(label("♞", 78f, GREEN, true).apply { setPadding(0, dp(10), 0, 0) })
        root.addView(label(tr("شطرنج LAN الاحترافي", "CHESS LAN ULTRA"), 25f, Color.WHITE, true).apply {
            setPadding(0, dp(2), 0, dp(4))
        })
        root.addView(label(tr("اللعب الذكي • المواجهات المحلية • الشبكة", "SMART PLAY • LOCAL MATCHES • HOTSPOT MULTIPLAYER"), 10f, DIM).apply {
            setPadding(dp(6), 0, dp(6), dp(18))
        })

        root.addView(button(tr("♟  لاعب ضد لاعب — على نفس الهاتف", "♟  Local two-player"), GREEN) {
            startGame(Mode.LOCAL, null, true)
        })
        root.addView(button(tr("🤖  العب ضد الكمبيوتر", "🤖  Play against computer"), BLUE) { chooseAiDifficulty() })

        val online = card()
        online.addView(label(tr("🌐 اللعب عبر نقطة الاتصال أو Wi-Fi", "🌐 Hotspot / Wi-Fi multiplayer"), 15f, Color.WHITE, true).apply {
            setPadding(0, 0, 0, dp(7))
        })
        online.addView(label(tr("هاتف يفتح الغرفة، والهاتف الثاني يتصل بعنوان IP.", "One phone hosts a room; the second joins using its IP address."), 11f, DIM).apply {
            setPadding(dp(2), 0, dp(2), dp(7))
        })
        online.addView(horizontal(
            button(tr("فتح غرفة", "Host room"), BLUE) { hostWifi() },
            button(tr("دخول غرفة", "Join room"), CARD_ALT) { joinWifi() }
        ))
        root.addView(online)
        root.addView(horizontal(
            button(tr("ᛒ استضافة بلوتوث", "ᛒ Host Bluetooth"), CARD_ALT) { hostBluetooth() },
            button(tr("انضمام بلوتوث", "Join Bluetooth"), CARD_ALT) { joinBluetooth() }
        ))

        root.addView(horizontal(
            button(tr("⚙ الإعدادات والمظهر", "⚙ Settings & themes"), GOLD) { settingsScreen() },
            button(tr("ⓘ معلومات", "ⓘ About"), CARD_ALT) { aboutScreen() }
        ))
        root.addView(label("v5.0 • Offline AI • LAN Socket Play", 10f, 0xFF718087.toInt()).apply {
            setPadding(0, dp(16), 0, dp(8))
        })
        setContentView(ScrollView(this).apply { setFillViewport(true); addView(root) })
    }

    private fun chooseAiDifficulty() {
        val names = arrayOf(
            tr("سهل جداً — نقلات عشوائية", "Beginner — relaxed moves"),
            tr("متوسط — يفكر نقلة للأمام", "Casual — short search"),
            tr("صعب — تحليل أعمق", "Hard — deeper analysis"),
            tr("خبير — أقوى تحليل متاح", "Expert — strongest built-in search")
        )
        AlertDialog.Builder(this)
            .setTitle(tr("اختر قوة الكمبيوتر", "Choose computer strength"))
            .setSingleChoiceItems(names, aiLevel) { dialog, which ->
                aiLevel = which
                saveSettings()
                dialog.dismiss()
                startGame(Mode.AI, null, true)
            }
            .setNegativeButton(tr("إلغاء", "Cancel"), null)
            .show()
    }

    private fun aboutScreen() {
        val root = page()
        root.gravity = Gravity.CENTER
        root.addView(label("♛", 74f, GOLD, true))
        root.addView(label(tr("شطرنج LAN Ultra", "Chess LAN Ultra"), 24f, Color.WHITE, true))
        root.addView(label("Version 5.0", 13f, GREEN))
        root.addView(label(tr(
            "محرك شطرنج داخلي • 4 مستويات للكمبيوتر • قواعد الشطرنج القياسية • تبييت وأخذ بالتجاوز • ترقية البيدق لأربع قطع • مؤقت وسجل نقلات • 10 ثيمات للرقعة • 4 تصاميم للقطع • لعب عبر Hotspot وWi-Fi وBluetooth",
            "Built-in chess engine • 4 computer levels • standard chess rules • castling and en passant • four promotion choices • chess clocks and move history • 10 board themes • 4 piece skins • Hotspot and Wi-Fi multiplayer"
        ), 14f, DIM).apply { setPadding(dp(18), dp(20), dp(18), dp(24)) })
        root.addView(button(tr("رجوع", "Back"), GREEN) { mainMenu() })
        setContentView(root)
    }

    // ----------------------------- Preferences -----------------------------
    private fun settingsScreen() {
        val root = page()
        root.addView(label(tr("الإعدادات والتخصيص", "Settings & customization"), 22f, Color.WHITE, true).apply {
            setPadding(0, 0, 0, dp(12))
        })

        fun toggle(title: String, checked: Boolean, change: (Boolean) -> Unit) {
            val line = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12), dp(7), dp(12), dp(7))
                background = makeBackground(CARD, 13)
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    setMargins(0, dp(3), 0, dp(3))
                }
            }
            line.addView(TextView(this).apply {
                text = title; textSize = 14f; setTextColor(Color.WHITE)
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            val sw = Switch(this).apply {
                isChecked = checked
                setOnCheckedChangeListener { _, value -> change(value); saveSettings() }
            }
            line.addView(sw)
            root.addView(line)
        }

        root.addView(label(tr("طريقة العرض", "Board display"), 13f, DIM, true).apply { gravity = Gravity.START; setPadding(0, dp(7), 0, dp(3)) })
        toggle(tr("إظهار الإحداثيات", "Show board coordinates"), showCoords) { showCoords = it }
        toggle(tr("إبراز آخر نقلة", "Highlight last move"), showLastMove) { showLastMove = it }
        toggle(tr("إظهار النقلات القانونية", "Show legal moves"), showLegalMoves) { showLegalMoves = it }
        toggle(tr("قلب الرقعة تلقائياً في اللعب الشبكي", "Auto-orient board in network games"), autoFlip) { autoFlip = it }
        toggle(tr("المؤثرات الصوتية", "Sound effects"), soundEnabled) { soundEnabled = it }
        toggle(tr("الاهتزاز", "Haptic feedback"), vibrationEnabled) { vibrationEnabled = it }

        root.addView(label(tr("قوة الكمبيوتر الافتراضية", "Default computer strength"), 13f, DIM, true).apply {
            gravity = Gravity.START; setPadding(0, dp(12), 0, dp(4))
        })
        val levelNames = arrayOf(tr("سهل", "Easy"), tr("عادي", "Normal"), tr("صعب", "Hard"), tr("خبير", "Expert"))
        val levelRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        levelNames.forEachIndexed { i, name ->
            levelRow.addView(smallButton(name, if (aiLevel == i) GREEN else CARD_ALT) {
                aiLevel = i; saveSettings(); settingsScreen()
            })
        }
        root.addView(levelRow)

        root.addView(label(tr("وقت كل لاعب", "Time per player"), 13f, DIM, true).apply {
            gravity = Gravity.START; setPadding(0, dp(12), 0, dp(4))
        })
        val times = listOf(0 to tr("بلا وقت", "∞"), 3 to "3 min", 5 to "5 min", 10 to "10 min", 15 to "15 min", 30 to "30 min", 60 to "60 min")
        val timeRows = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        times.forEach { (mins, title) ->
            timeRows.addView(smallButton(title, if (timeMinutes == mins) GREEN else CARD_ALT) {
                timeMinutes = mins; saveSettings(); settingsScreen()
            })
        }
        root.addView(timeRows)

        root.addView(label(tr("تصميم القطع", "Piece design"), 13f, DIM, true).apply {
            gravity = Gravity.START; setPadding(0, dp(12), 0, dp(4))
        })
        val skinLabels = arrayOf(tr("كلاسيكي", "Classic"), tr("معدني", "Metal"), tr("ذهبي", "Royal"), tr("بسيط", "Minimal"))
        val skinRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        skinLabels.forEachIndexed { i, title ->
            skinRow.addView(smallButton(title, if (pieceStyle == i) GREEN else CARD_ALT) {
                pieceStyle = i; saveSettings(); settingsScreen()
            })
        }
        root.addView(skinRow)

        root.addView(label(tr("ألوان الرقعة — 10 ثيمات", "Board colors — 10 themes"), 13f, DIM, true).apply {
            gravity = Gravity.START; setPadding(0, dp(12), 0, dp(4))
        })
        for (r in 0..1) {
            val line = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for (c in 0..4) {
                val index = r * 5 + c
                val colors = themes[index]
                val swatch = View(this).apply {
                    background = GradientDrawable().apply {
                        setColors(intArrayOf(colors[0], colors[1]))
                        orientation = GradientDrawable.Orientation.TL_BR
                        cornerRadius = dp(12).toFloat()
                        setStroke(dp(if (index == boardTheme) 3 else 1), if (index == boardTheme) GREEN else 0xFF59646A.toInt())
                    }
                    layoutParams = LinearLayout.LayoutParams(0, dp(48), 1f).apply {
                        setMargins(dp(3), dp(4), dp(3), dp(4))
                    }
                    setOnClickListener { boardTheme = index; saveSettings(); settingsScreen() }
                    contentDescription = "Theme ${index + 1}"
                }
                line.addView(swatch)
            }
            root.addView(line)
        }

        root.addView(button(tr("حفظ والعودة", "Save & return"), GREEN) { saveSettings(); mainMenu() }.apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(50)).apply { setMargins(0, dp(15), 0, dp(5)) }
        })
        setContentView(ScrollView(this).apply { addView(root) })
    }

    // -------------------------- Hotspot / Wi-Fi ----------------------------
    private fun networkIps(): List<String> = try {
        val all = NetworkInterface.getNetworkInterfaces()
        val result = ArrayList<String>()
        while (all.hasMoreElements()) {
            val network = all.nextElement()
            val addresses = network.inetAddresses
            while (addresses.hasMoreElements()) {
                val address = addresses.nextElement()
                if (address is Inet4Address && !address.isLoopbackAddress && !address.isLinkLocalAddress) {
                    val text = address.hostAddress
                    if (!text.isNullOrBlank()) result.add(text)
                }
            }
        }
        result.distinct().sortedByDescending { it.startsWith("192.168.") || it.startsWith("10.") }
    } catch (_: Exception) { emptyList() }

    private fun waitingScreen(title: String, detail: String, ip: String? = null) {
        val root = page().apply { gravity = Gravity.CENTER }
        root.addView(ProgressBar(this).apply { isIndeterminate = true })
        root.addView(label(title, 20f, Color.WHITE, true).apply { setPadding(dp(15), dp(18), dp(15), dp(8)) })
        root.addView(label(detail, 13f, DIM).apply { setPadding(dp(12), dp(5), dp(12), dp(12)) })
        if (!ip.isNullOrBlank()) {
            root.addView(label(ip, 18f, GREEN, true).apply { setPadding(dp(8), dp(6), dp(8), dp(12)) })
            root.addView(horizontal(
                button(tr("نسخ عنوان IP", "Copy IP address"), BLUE) {
                    val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
                    clipboard.setPrimaryClip(ClipData.newPlainText("Chess host IP", ip))
                    toast(tr("تم نسخ العنوان", "IP address copied"))
                }
            ))
        }
        root.addView(button(tr("إلغاء", "Cancel"), RED) {
            connectAttempt++
            waitingServer?.let { try { it.close() } catch (_: Exception) {} }
            waitingServer = null
            waitingWifiSocket?.let { try { it.close() } catch (_: Exception) {} }
            waitingWifiSocket = null
            waitingBluetoothServer?.let { try { it.close() } catch (_: Exception) {} }
            waitingBluetoothServer = null
            waitingBluetoothSocket?.let { try { it.close() } catch (_: Exception) {} }
            waitingBluetoothSocket = null
            mainMenu()
        })
        setContentView(root)
    }

    private fun hostWifi() {
        endCurrentSession()
        val attempt = ++connectAttempt
        val ips = networkIps()
        val addressLine = if (ips.isEmpty()) tr(
            "لم يظهر عنوان IP تلقائياً؛ اعرف عنوان الهاتف من تفاصيل نقطة الاتصال.",
            "No IP was detected automatically; check the hotspot details for this phone's address."
        ) else tr("العنوان المتاح:", "Available address:") + "\n" + ips.joinToString("\n")
        waitingScreen(
            tr("الغرفة جاهزة — بانتظار اللاعب الثاني", "Room is ready — waiting for player two"),
            tr("1) فعّل نقطة الاتصال من إعدادات الهاتف.\n2) صِل الهاتف الثاني بهذه الشبكة.\n3) افتح اللعبة لديه واختر (دخول غرفة)، ثم أدخل عنوان المضيف.\nالمنفذ: 55777\n\n", "1) Turn on your phone hotspot.\n2) Connect the second phone to this network.\n3) On that phone choose Join Room and enter the host address.\nPort: 55777\n\n") + addressLine,
            ips.firstOrNull()
        )
        networkExecutor.execute {
            var server: ServerSocket? = null
            try {
                val activeServer = ServerSocket().apply {
                    reuseAddress = true
                    soTimeout = 0
                    bind(InetSocketAddress(55777), 1)
                }
                server = activeServer
                waitingServer = activeServer
                if (attempt != connectAttempt) {
                    waitingServer = null
                    try { activeServer.close() } catch (_: Exception) {}
                    return@execute
                }
                val socket = activeServer.accept()
                socket.tcpNoDelay = true
                try { activeServer.close() } catch (_: Exception) {}
                if (attempt != connectAttempt) { try { socket.close() } catch (_: Exception) {}; return@execute }
                waitingServer = null
                val c = Conn(socket, socket.getInputStream(), socket.getOutputStream())
                runOnUiThread { if (attempt == connectAttempt) startGame(Mode.NETWORK, c, true) else c.close() }
            } catch (e: Exception) {
                if (attempt == connectAttempt) runOnUiThread {
                    waitingServer = null
                    toast(tr("تعذر فتح الغرفة. تأكد من اتصال الشبكة.", "Could not open the room. Check your network connection."))
                    mainMenu()
                }
            } finally {
                try { server?.close() } catch (_: Exception) {}
            }
        }
    }

    private fun joinWifi() {
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(9), dp(18), dp(5))
        }
        form.addView(label(tr("اتصل أولاً بنقطة اتصال المضيف، ثم أدخل عنوان IP الظاهر على هاتفه.", "First connect to the host's hotspot, then enter the IP address shown on the host phone."), 12f, DIM).apply {
            gravity = Gravity.START; setPadding(0, 0, 0, dp(8))
        })
        val ipInput = EditText(this).apply {
            hint = "192.168.43.1"
            setText("192.168.43.1")
            textSize = 16f
            setSingleLine(true)
            inputType = InputType.TYPE_CLASS_TEXT
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        form.addView(ipInput)
        AlertDialog.Builder(this)
            .setTitle(tr("دخول غرفة عبر Wi-Fi", "Join Wi-Fi room"))
            .setView(form)
            .setPositiveButton(tr("اتصال", "Connect")) { _, _ ->
                val ip = ipInput.text.toString().trim()
                if (ip.isBlank() || ip.length > 253 || ip.contains(" ")) {
                    toast(tr("أدخل عنوان IP أو اسم مضيف صحيحاً", "Enter a valid IP address or host name"))
                    return@setPositiveButton
                }
                endCurrentSession()
                val attempt = ++connectAttempt
                waitingScreen(tr("جاري الاتصال بالغرفة...", "Connecting to room..."), ip)
                networkExecutor.execute {
                    var socket: Socket? = null
                    try {
                        socket = Socket()
                        waitingWifiSocket = socket
                        socket.tcpNoDelay = true
                        socket.connect(InetSocketAddress(ip, 55777), 12000)
                        waitingWifiSocket = null
                        val c = Conn(socket, socket.getInputStream(), socket.getOutputStream())
                        if (attempt == connectAttempt) runOnUiThread {
                            if (attempt == connectAttempt) startGame(Mode.NETWORK, c, false) else c.close()
                        } else c.close()
                    } catch (_: Exception) {
                        try { socket?.close() } catch (_: Exception) {}
                        waitingWifiSocket = null
                        if (attempt == connectAttempt) runOnUiThread {
                            toast(tr("فشل الاتصال. تأكد من نفس شبكة Wi-Fi وصحة IP وأن المضيف ينتظر.", "Connection failed. Check the same Wi-Fi network, IP address, and that the host is waiting."))
                            mainMenu()
                        }
                    }
                }
            }
            .setNegativeButton(tr("إلغاء", "Cancel"), null)
            .show()
    }

    // ---------------------------- Bluetooth play ---------------------------
    private fun withBluetoothPermission(action: () -> Unit) {
        if (android.os.Build.VERSION.SDK_INT >= 31 &&
            checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
            pendingBluetoothAction = action
            requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_CONNECT), 731)
        } else action()
    }

    @Suppress("DEPRECATION")
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 731) {
            val action = pendingBluetoothAction
            pendingBluetoothAction = null
            if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) action?.invoke()
            else toast(tr("يلزم السماح بصلاحية البلوتوث للاتصال.", "Bluetooth permission is required to connect."))
        }
    }

    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    private fun hostBluetooth() = withBluetoothPermission {
        val adapter = BluetoothAdapter.getDefaultAdapter()
        if (adapter == null) {
            toast(tr("هذا الجهاز لا يدعم البلوتوث.", "Bluetooth is not supported on this device."))
            return@withBluetoothPermission
        }
        if (!adapter.isEnabled) {
            toast(tr("فعّل البلوتوث من إعدادات الهاتف أولاً.", "Turn on Bluetooth in phone settings first."))
            return@withBluetoothPermission
        }
        endCurrentSession()
        val attempt = ++connectAttempt
        waitingScreen(
            tr("بانتظار اللاعب عبر البلوتوث...", "Waiting for Bluetooth player..."),
            tr("اقرن الهاتفين من إعدادات البلوتوث أولاً، ثم اختر (انضمام بلوتوث) من الهاتف الثاني.", "Pair both phones in Android Bluetooth settings first, then choose Join Bluetooth on the second phone.")
        )
        networkExecutor.execute {
            var server: BluetoothServerSocket? = null
            try {
                val activeServer = adapter.listenUsingRfcommWithServiceRecord("Chess LAN Ultra", bluetoothServiceId)
                server = activeServer
                waitingBluetoothServer = activeServer
                if (attempt != connectAttempt) {
                    waitingBluetoothServer = null
                    try { activeServer.close() } catch (_: Exception) {}
                    return@execute
                }
                val socket = activeServer.accept()
                try { activeServer.close() } catch (_: Exception) {}
                waitingBluetoothServer = null
                if (attempt != connectAttempt) {
                    try { socket.close() } catch (_: Exception) {}
                    return@execute
                }
                val c = Conn(socket, socket.inputStream, socket.outputStream)
                runOnUiThread { if (attempt == connectAttempt) startGame(Mode.NETWORK, c, true) else c.close() }
            } catch (_: Exception) {
                if (attempt == connectAttempt) runOnUiThread {
                    waitingBluetoothServer = null
                    toast(tr("تعذر إنشاء اتصال البلوتوث. تحقق من الاقتران.", "Could not create the Bluetooth connection. Check device pairing."))
                    mainMenu()
                }
            } finally {
                try { server?.close() } catch (_: Exception) {}
            }
        }
    }

    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    private fun joinBluetooth() = withBluetoothPermission {
        val adapter = BluetoothAdapter.getDefaultAdapter()
        if (adapter == null) {
            toast(tr("هذا الجهاز لا يدعم البلوتوث.", "Bluetooth is not supported on this device."))
            return@withBluetoothPermission
        }
        if (!adapter.isEnabled) {
            toast(tr("فعّل البلوتوث من إعدادات الهاتف أولاً.", "Turn on Bluetooth in phone settings first."))
            return@withBluetoothPermission
        }
        val devices: List<BluetoothDevice> = try { adapter.bondedDevices?.toList().orEmpty() } catch (_: SecurityException) { emptyList() }
        if (devices.isEmpty()) {
            toast(tr("اقرن هاتف المضيف من إعدادات البلوتوث أولاً.", "Pair the host phone in Bluetooth settings first."))
            return@withBluetoothPermission
        }
        AlertDialog.Builder(this)
            .setTitle(tr("اختر هاتف المضيف المقترن", "Choose paired host phone"))
            .setItems(devices.map { it.name ?: it.address }.toTypedArray()) { _, index ->
                val device = devices[index]
                endCurrentSession()
                val attempt = ++connectAttempt
                waitingScreen(tr("جاري الاتصال عبر البلوتوث...", "Connecting over Bluetooth..."), device.name ?: device.address)
                networkExecutor.execute {
                    var socket: BluetoothSocket? = null
                    try {
                        socket = device.createRfcommSocketToServiceRecord(bluetoothServiceId)
                        waitingBluetoothSocket = socket
                        socket.connect()
                        waitingBluetoothSocket = null
                        if (attempt != connectAttempt) {
                            try { socket.close() } catch (_: Exception) {}
                            return@execute
                        }
                        val c = Conn(socket, socket.inputStream, socket.outputStream)
                        runOnUiThread { if (attempt == connectAttempt) startGame(Mode.NETWORK, c, false) else c.close() }
                    } catch (_: Exception) {
                        try { socket?.close() } catch (_: Exception) {}
                        waitingBluetoothSocket = null
                        if (attempt == connectAttempt) runOnUiThread {
                            toast(tr("فشل اتصال البلوتوث. تأكد من الاقتران وأن المضيف ينتظر.", "Bluetooth connection failed. Check pairing and that the host is waiting."))
                            mainMenu()
                        }
                    }
                }
            }
            .setNegativeButton(tr("إلغاء", "Cancel"), null)
            .show()
    }

    // ------------------------------ Game setup -----------------------------
    private fun startGame(newMode: Mode, conn: Conn?, playerIsWhite: Boolean) {
        endCurrentSession(closeConnection = connection !== conn)
        connection = conn
        mode = newMode
        myWhite = playerIsWhite
        game = Game()
        gameOver = false
        aiThinking = false
        whiteSeconds = timeMinutes * 60
        blackSeconds = timeMinutes * 60
        val currentSession = sessionId
        val g = game!!
        val theme = themes[boardTheme]

        val root = page().apply { setPadding(dp(9), dp(5), dp(9), dp(5)) }
        root.addView(label(tr("CHESS LAN ULTRA", "CHESS LAN ULTRA"), 11f, 0xFF87949A.toInt(), true).apply {
            setPadding(0, 0, 0, dp(3))
        })

        tvHistory = label(tr("بداية المباراة", "Game started"), 11f, DIM).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.START
            setPadding(dp(4), dp(2), dp(4), dp(3))
        }
        root.addView(tvHistory, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        tvTopName = label("", 13f, Color.WHITE, true).apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL }
        tvTopClock = label("", 15f, Color.WHITE, true).apply {
            setPadding(dp(10), dp(5), dp(10), dp(5)); background = makeBackground(CARD_ALT, 9)
        }
        val topBar = playerBar(tvTopName!!, tvTopClock!!)
        root.addView(topBar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(44)).apply { setMargins(0, dp(2), 0, dp(4)) })

        val boardHolder = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            setBackgroundColor(BG)
        }
        val bView = BoardView(this, g, if (newMode == Mode.LOCAL) null else playerIsWhite,
            onMove = { move -> handleHumanMove(move) },
            onPromotion = { white, callback -> showPromotionDialog(white, callback) }
        ).apply {
            lightSquare = theme[0]
            darkSquare = theme[1]
            highlightColor = (theme[2] and 0x00FFFFFF) or 0x66000000
            showCoordinates = showCoords
            showLastMove = showLastMove
            showLegalMoves = showLegalMoves
            pieceStyle = this@MainActivity.pieceStyle
            flipped = newMode == Mode.NETWORK && !playerIsWhite && autoFlip
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER)
        }
        board = bView
        boardHolder.addView(bView)
        root.addView(boardHolder)

        tvBottomName = label("", 13f, Color.WHITE, true).apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL }
        tvBottomClock = label("", 15f, Color.WHITE, true).apply {
            setPadding(dp(10), dp(5), dp(10), dp(5)); background = makeBackground(CARD_ALT, 9)
        }
        root.addView(playerBar(tvBottomName!!, tvBottomClock!!), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(44)).apply {
            setMargins(0, dp(4), 0, dp(3))
        })

        tvStatus = label("", 13f, Color.WHITE, true).apply {
            setPadding(dp(8), dp(7), dp(8), dp(7))
            background = makeBackground(CARD, 12)
            maxLines = 2
        }
        root.addView(tvStatus, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            setMargins(0, dp(2), 0, dp(4))
        })

        val controls = when (newMode) {
            Mode.LOCAL -> horizontal(
                smallButton(tr("تراجع", "Undo"), CARD_ALT) { undoMoves(1) },
                smallButton(tr("قلب", "Flip"), CARD_ALT) { flipBoard() },
                smallButton(tr("جديد", "New"), BLUE) { confirmNewGame() },
                smallButton(tr("القائمة", "Menu"), RED) { confirmExit() }
            )
            Mode.AI -> horizontal(
                smallButton(tr("تراجع", "Undo"), CARD_ALT) { undoMoves(2) },
                smallButton(tr("تلميح", "Hint"), GOLD) { requestHint() },
                smallButton(tr("قلب", "Flip"), CARD_ALT) { flipBoard() },
                smallButton(tr("استسلام", "Resign"), RED) { resign() }
            )
            Mode.NETWORK -> horizontal(
                smallButton(tr("قلب", "Flip"), CARD_ALT) { flipBoard() },
                smallButton(tr("معلومات الغرفة", "Room info"), BLUE) { showRoomInfo() },
                smallButton(tr("استسلام", "Resign"), RED) { resign() },
                smallButton(tr("القائمة", "Menu"), CARD_ALT) { confirmExit() }
            )
        }
        root.addView(controls)
        setContentView(root)

        refreshGame()
        startClock()
        if (conn != null) setupNetworkListener(conn, currentSession, g)
        if (newMode == Mode.AI && !g.whiteTurn) requestAiMove()
    }

    private fun playerBar(name: TextView, clock: TextView) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(12), dp(4), dp(12), dp(4))
        background = makeBackground(CARD_ALT, 11)
        addView(name, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
        addView(clock)
    }

    private fun showPromotionDialog(white: Boolean, callback: (Char) -> Unit) {
        val choices = arrayOf('Q', 'R', 'B', 'N')
        val symbols = if (white) arrayOf("♕", "♖", "♗", "♘") else arrayOf("♛", "♜", "♝", "♞")
        val names = arrayOf(tr("ملكة", "Queen"), tr("قلعة", "Rook"), tr("فيل", "Bishop"), tr("حصان", "Knight"))
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(15), dp(8), dp(15))
        }
        val dialog = AlertDialog.Builder(this).setTitle(tr("ترقية البيدق — اختر القطعة", "Pawn promotion — choose a piece"))
            .setView(box).setCancelable(false).create()
        choices.forEachIndexed { index, piece ->
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(dp(5), dp(8), dp(5), dp(8))
                background = makeBackground(CARD_ALT, 12, GREEN)
                layoutParams = LinearLayout.LayoutParams(0, dp(95), 1f).apply { setMargins(dp(3), 0, dp(3), 0) }
                addView(label(symbols[index], 34f, Color.WHITE, true))
                addView(label(names[index], 10f, DIM))
                setOnClickListener { dialog.dismiss(); callback(piece) }
            }
            box.addView(item)
        }
        dialog.show()
    }

    // ----------------------------- Game actions ----------------------------
    private fun handleHumanMove(move: Move) {
        val g = game ?: return
        if (gameOver || aiThinking) return
        if (mode == Mode.NETWORK && g.whiteTurn != myWhite) return
        if (mode == Mode.AI && g.whiteTurn != myWhite) return
        commitMove(move, local = true)
        if (mode == Mode.AI && !gameOver && g.whiteTurn != myWhite) requestAiMove()
    }

    private fun commitMove(move: Move, local: Boolean) {
        val g = game ?: return
        if (gameOver || !g.play(move)) {
            if (local) toast(tr("هذه النقلة غير قانونية", "That move is not legal"))
            return
        }
        board?.refreshBoard()
        playFeedback()
        if (local && mode == Mode.NETWORK) {
            connection?.send("M ${move.fr} ${move.fc} ${move.tr} ${move.tc} ${move.promo.uppercaseChar()}")
        }
        refreshGame()
    }

    private fun undoMoves(count: Int) {
        val g = game ?: return
        if (mode == Mode.NETWORK) {
            toast(tr("التراجع غير متاح في اللعب الشبكي حتى لا تختلف الرقعتان.", "Undo is disabled online to keep both boards synchronized."))
            return
        }
        stopClock()
        var changed = false
        repeat(count) { if (g.undo()) changed = true }
        if (changed) {
            sessionId++ // invalidate an AI calculation that may still be running
            aiThinking = false
            gameOver = false
            board?.refreshBoard()
            refreshGame()
        }
        startClock()
    }

    private fun flipBoard() {
        board?.let { it.flipped = !it.flipped }
    }

    private fun confirmNewGame() {
        AlertDialog.Builder(this)
            .setTitle(tr("بدء مباراة جديدة؟", "Start a new game?"))
            .setPositiveButton(tr("ابدأ", "Start")) { _, _ -> startGame(Mode.LOCAL, null, true) }
            .setNegativeButton(tr("إلغاء", "Cancel"), null)
            .show()
    }

    private fun confirmExit() {
        AlertDialog.Builder(this)
            .setTitle(tr("إنهاء المباراة؟", "Leave this match?"))
            .setPositiveButton(tr("القائمة", "Menu")) { _, _ -> mainMenu() }
            .setNegativeButton(tr("متابعة", "Continue"), null)
            .show()
    }

    private fun resign() {
        if (gameOver) return
        AlertDialog.Builder(this)
            .setTitle(tr("تأكيد الاستسلام", "Confirm resignation"))
            .setMessage(tr("هل تريد إنهاء المباراة بالاستسلام؟", "Do you want to resign this game?"))
            .setPositiveButton(tr("استسلام", "Resign")) { _, _ ->
                if (mode == Mode.NETWORK) connection?.send("RESIGN")
                showGameOver(tr("لقد استسلمت. انتهت المباراة.", "You resigned. Game over."))
            }
            .setNegativeButton(tr("إلغاء", "Cancel"), null)
            .show()
    }

    private fun showRoomInfo() {
        AlertDialog.Builder(this)
            .setTitle(tr("معلومات الاتصال", "Connection information"))
            .setMessage(tr("اللعب عبر Wi-Fi/نقطة الاتصال يعمل على المنفذ 55777. ويمكن اللعب عبر البلوتوث بعد اقتران الهاتفين من إعدادات النظام.", "Hotspot/Wi-Fi uses TCP port 55777. Bluetooth play is also available after pairing both phones in system settings."))
            .setPositiveButton("OK", null)
            .show()
    }

    private fun requestHint() {
        val g = game ?: return
        if (mode != Mode.AI || gameOver || aiThinking || g.whiteTurn != myWhite) return
        val token = sessionId
        val expectedPly = g.history.size
        val copy = g.searchCopy()
        toast(tr("أبحث عن أفضل نقلة...", "Searching for a good move..."))
        aiExecutor.execute {
            val best = ChessAI.chooseMove(copy, max(1, aiLevel))
            runOnUiThread {
                if (token == sessionId && game === g && !gameOver && g.history.size == expectedPly && g.whiteTurn == myWhite) {
                    board?.showHint(best)
                    if (best == null) toast(tr("لا توجد نقلات متاحة", "No legal moves"))
                    else toast(tr("التلميح: ${square(best.fr, best.fc)} ← ${square(best.tr, best.tc)}", "Hint: ${square(best.fr, best.fc)} → ${square(best.tr, best.tc)}"))
                }
            }
        }
    }

    private fun square(r: Int, c: Int) = "${('a' + c)}${8 - r}"

    private fun requestAiMove() {
        val g = game ?: return
        if (mode != Mode.AI || gameOver || aiThinking || g.whiteTurn == myWhite) return
        aiThinking = true
        refreshGame()
        val token = sessionId
        val copy = g.searchCopy()
        val level = aiLevel
        aiExecutor.execute {
            val best = ChessAI.chooseMove(copy, level)
            runOnUiThread {
                if (token != sessionId || game !== g || gameOver) return@runOnUiThread
                aiThinking = false
                if (best != null) commitMove(best, local = false) else refreshGame()
            }
        }
    }

    // ------------------------------- Status ---------------------------------
    private fun refreshGame() {
        val g = game ?: return
        val legal = g.allLegalMoves()
        val check = g.inCheck(g.whiteTurn)
        val whiteAtBottom = if (mode == Mode.NETWORK && autoFlip) myWhite else true
        val topWhite = !whiteAtBottom
        val sideText = when {
            legal.isEmpty() && check -> tr("كش مات", "Checkmate")
            legal.isEmpty() -> tr("تعادل بالجمود", "Stalemate")
            g.isThreefold() -> tr("تعادل بتكرار الوضعية", "Draw by threefold repetition")
            g.isFiftyMoveDraw() -> tr("تعادل بقاعدة الخمسين نقلة", "Draw by fifty-move rule")
            g.isInsufficientMaterial() -> tr("تعادل لعدم كفاية القطع", "Draw by insufficient material")
            else -> {
                val turn = if (g.whiteTurn) tr("الأبيض", "White") else tr("الأسود", "Black")
                val who = when {
                    mode == Mode.LOCAL -> tr("دور $turn", "$turn to move")
                    g.whiteTurn == myWhite -> tr("دورك الآن", "Your turn")
                    mode == Mode.AI -> tr("الكمبيوتر يفكر...", "Computer is thinking...")
                    else -> tr("دور الخصم", "Opponent's turn")
                }
                who + if (check) tr(" — كش!", " — Check!") else ""
            }
        }

        tvStatus?.text = sideText
        tvTopName?.text = (if (g.whiteTurn == topWhite) "● " else "") +
            if (mode == Mode.LOCAL) if (topWhite) tr("الأبيض", "White") else tr("الأسود", "Black")
            else if (topWhite == myWhite) tr("أنت", "You") else if (mode == Mode.AI) tr("الكمبيوتر", "Computer") else tr("الخصم", "Opponent")
        tvBottomName?.text = (if (g.whiteTurn != topWhite) "● " else "") +
            if (mode == Mode.LOCAL) if (!topWhite) tr("الأبيض", "White") else tr("الأسود", "Black")
            else if (!topWhite == myWhite) tr("أنت", "You") else if (mode == Mode.AI) tr("الكمبيوتر", "Computer") else tr("الخصم", "Opponent")
        tvTopName?.setTextColor(if (g.whiteTurn == topWhite) GREEN else DIM)
        tvBottomName?.setTextColor(if (g.whiteTurn != topWhite) GREEN else DIM)
        tvTopClock?.text = formatClock(if (topWhite) whiteSeconds else blackSeconds)
        tvBottomClock?.text = formatClock(if (!topWhite) whiteSeconds else blackSeconds)
        tvHistory?.text = if (g.history.isEmpty()) tr("بداية المباراة", "Game started") else
            g.history.takeLast(10).joinToString("   ") { it.notation }
        board?.invalidate()

        if (!gameOver) {
            when {
                legal.isEmpty() && check -> showGameOver(if (g.whiteTurn) tr("كش مات — فاز الأسود", "Checkmate — Black wins") else tr("كش مات — فاز الأبيض", "Checkmate — White wins"))
                legal.isEmpty() -> showGameOver(tr("تعادل — جمود", "Draw — stalemate"))
                g.isThreefold() -> showGameOver(tr("تعادل — تكررت الوضعية ثلاث مرات", "Draw — threefold repetition"))
                g.isFiftyMoveDraw() -> showGameOver(tr("تعادل — قاعدة الخمسين نقلة", "Draw — fifty-move rule"))
                g.isInsufficientMaterial() -> showGameOver(tr("تعادل — لا توجد قطع كافية للمات", "Draw — insufficient mating material"))
            }
        }
    }

    private fun formatClock(seconds: Int): String {
        if (timeMinutes == 0) return "∞"
        return String.format(Locale.US, "%02d:%02d", seconds / 60, seconds % 60)
    }

    private fun showGameOver(message: String) {
        if (gameOver) return
        gameOver = true
        stopClock()
        AlertDialog.Builder(this)
            .setTitle(tr("انتهت المباراة", "Game over"))
            .setMessage(message)
            .setCancelable(false)
            .setPositiveButton(tr("مباراة جديدة", "New game")) { _, _ ->
                when (mode) {
                    Mode.LOCAL -> startGame(Mode.LOCAL, null, true)
                    Mode.AI -> startGame(Mode.AI, null, true)
                    Mode.NETWORK -> mainMenu()
                }
            }
            .setNegativeButton(tr("القائمة الرئيسية", "Main menu")) { _, _ -> mainMenu() }
            .show()
    }

    private fun startClock() {
        stopClock()
        if (timeMinutes <= 0) return
        lastTick = SystemClock.elapsedRealtime()
        val token = sessionId
        timerRunnable = object : Runnable {
            override fun run() {
                if (token != sessionId || gameOver || game == null) return
                val now = SystemClock.elapsedRealtime()
                val elapsed = ((now - lastTick) / 1000L).toInt().coerceAtLeast(1)
                if (now - lastTick >= 1000L) {
                    lastTick += elapsed * 1000L
                    val g = game ?: return
                    if (g.whiteTurn) whiteSeconds = max(0, whiteSeconds - elapsed)
                    else blackSeconds = max(0, blackSeconds - elapsed)
                    // Refresh clock labels without recalculating the full legal move list.
                    val whiteBottom = !(mode == Mode.NETWORK && autoFlip && !myWhite)
                    tvTopClock?.text = formatClock(if (whiteBottom) blackSeconds else whiteSeconds)
                    tvBottomClock?.text = formatClock(if (whiteBottom) whiteSeconds else blackSeconds)
                    val expired = if (g.whiteTurn) whiteSeconds <= 0 else blackSeconds <= 0
                    if (expired) {
                        val winner = if (g.whiteTurn) tr("الأسود", "Black") else tr("الأبيض", "White")
                        if (mode == Mode.NETWORK) connection?.send("TIMEOUT")
                        showGameOver(tr("انتهى الوقت — فاز $winner", "$winner wins on time"))
                        return
                    }
                }
                uiHandler.postDelayed(this, 250L)
            }
        }
        uiHandler.postDelayed(timerRunnable!!, 250L)
    }

    private fun stopClock() {
        timerRunnable?.let { uiHandler.removeCallbacks(it) }
        timerRunnable = null
    }

    // ------------------------------- Network -------------------------------
    private fun setupNetworkListener(c: Conn, token: Int, expectedGame: Game) {
        c.listen({ line ->
            val parts = line.trim().split(Regex("\\s+"))
            runOnUiThread {
                if (token != sessionId || game !== expectedGame || gameOver || parts.isEmpty()) return@runOnUiThread
                when (parts[0]) {
                    "M" -> {
                        if (parts.size != 6) return@runOnUiThread
                        val fr = parts[1].toIntOrNull() ?: return@runOnUiThread
                        val fc = parts[2].toIntOrNull() ?: return@runOnUiThread
                        val tr = parts[3].toIntOrNull() ?: return@runOnUiThread
                        val tc = parts[4].toIntOrNull() ?: return@runOnUiThread
                        val promo = parts[5].firstOrNull()?.uppercaseChar() ?: 'Q'
                        if (expectedGame.whiteTurn == myWhite) return@runOnUiThread
                        if (!expectedGame.play(Move(fr, fc, tr, tc, promo))) {
                            toast(tr("وصلت نقلة غير صالحة من الطرف الآخر", "Received an invalid move from the other player"))
                            return@runOnUiThread
                        }
                        board?.refreshBoard()
                        playFeedback()
                        refreshGame()
                    }
                    "RESIGN" -> showGameOver(tr("استسلم الخصم — أنت الفائز", "Opponent resigned — you win"))
                    "TIMEOUT" -> showGameOver(tr("انتهى وقت الخصم — أنت الفائز", "Opponent ran out of time — you win"))
                }
            }
        }, {
            runOnUiThread {
                if (token == sessionId && !gameOver) {
                    stopClock()
                    toast(tr("انقطع الاتصال باللاعب الآخر", "Connection to the other player was lost"))
                    tvStatus?.text = tr("انقطع الاتصال — يمكنك العودة للقائمة", "Connection lost — return to menu")
                }
            }
        })
    }

    private fun playFeedback() {
        if (soundEnabled) {
            try {
                val tone = android.media.ToneGenerator(android.media.AudioManager.STREAM_MUSIC, 35)
                tone.startTone(android.media.ToneGenerator.TONE_PROP_BEEP, 60)
                uiHandler.postDelayed({ try { tone.release() } catch (_: Exception) {} }, 100L)
            } catch (_: Exception) {}
        }
        if (vibrationEnabled) {
            try {
                val vibrator = getSystemService(VIBRATOR_SERVICE) as Vibrator
                if (android.os.Build.VERSION.SDK_INT >= 26) vibrator.vibrate(VibrationEffect.createOneShot(22, VibrationEffect.DEFAULT_AMPLITUDE))
                else @Suppress("DEPRECATION") vibrator.vibrate(22)
            } catch (_: Exception) {}
        }
    }
}
