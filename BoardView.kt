package com.chess.lan

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.*
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator

class BoardView(ctx: Context, private val g: Game, private val mine: Boolean?) : View(ctx) {
    var onUserMove: ((Move) -> Unit)? = null
    var onPromotion: ((Move) -> Unit)? = null
    var interactive = true
    var locked = false
    var flip = (mine == false)
    var hint: Move? = null

    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private var sel: Pair<Int, Int>? = null
    private var targets = listOf<Move>()
    private var aMove: Move? = null
    private var aPiece = '.'
    private var aT = 1f
    private var anim: ValueAnimator? = null

    fun reset() { anim?.cancel(); aMove = null; sel = null; targets = listOf(); hint = null; invalidate() }

    /** Applies the move to the game and animates the piece sliding. */
    fun play(m: Move) {
        hint = null
        aPiece = g.b[m.fr][m.fc]
        g.apply(m); sel = null; targets = listOf()
        val dur = when (Cfg.anim) { 0 -> 0L; 2 -> 380L; else -> 200L }
        anim?.cancel()
        if (dur == 0L) { aMove = null; invalidate(); return }
        aMove = m; aT = 0f
        val a = ValueAnimator.ofFloat(0f, 1f)
        a.duration = dur; a.interpolator = DecelerateInterpolator()
        a.addUpdateListener { aT = it.animatedValue as Float; invalidate() }
        a.addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(an: Animator) { aMove = null; invalidate() }
        })
        anim = a; a.start()
    }

    fun commit(m: Move) { play(m); onUserMove?.invoke(m) }

    private fun isPromo(m: Move) = g.b[m.fr][m.fc].lowercaseChar() == 'p' && (m.tr == 0 || m.tr == 7)

    override fun onMeasure(w: Int, h: Int) {
        val s = MeasureSpec.getSize(w)
        setMeasuredDimension(s, s)
    }

    override fun onDraw(c: Canvas) {
        val s = width / 8f
        val th = BOARDS[Cfg.boardTheme.coerceIn(0, BOARDS.size - 1)]
        c.save()
        c.clipPath(Path().apply { addRoundRect(RectF(0f, 0f, width.toFloat(), width.toFloat()), s * 0.14f, s * 0.14f, Path.Direction.CW) })
        val side = g.whiteTurn
        val chk = g.inCheck(side)
        val am = aMove
        val lm = if (Cfg.lastHL) g.moves.lastOrNull() else null
        val hm = hint
        for (vr in 0..7) for (vc in 0..7) {
            val r = if (flip) 7 - vr else vr
            val cc = if (flip) 7 - vc else vc
            val x = vc * s; val y = vr * s
            val ch = g.b[r][cc]
            val lightSq = (r + cc) % 2 == 0
            p.style = Paint.Style.FILL; p.shader = null
            p.color = if (lightSq) th.light else th.dark
            c.drawRect(x, y, x + s, y + s, p)
            if ((lm != null && ((lm.fr == r && lm.fc == cc) || (lm.tr == r && lm.tc == cc))) || sel == Pair(r, cc)) {
                p.color = 0x77F6F669; c.drawRect(x, y, x + s, y + s, p)
            }
            if (hm != null && ((hm.fr == r && hm.fc == cc) || (hm.tr == r && hm.tc == cc))) {
                p.color = 0x884C9BE8.toInt(); c.drawRect(x, y, x + s, y + s, p)
            }
            if (chk && ch == (if (side) 'K' else 'k')) {
                p.shader = RadialGradient(x + s / 2, y + s / 2, s * 0.62f, 0xFFFF3B3B.toInt(), 0x00FF3B3B, Shader.TileMode.CLAMP)
                c.drawRect(x, y, x + s, y + s, p); p.shader = null
            }
            if (Cfg.coords) {
                p.textSize = s * 0.2f; p.color = if (lightSq) th.dark else th.light
                if (vc == 0) { p.textAlign = Paint.Align.LEFT; c.drawText("${8 - r}", x + s * 0.06f, y + s * 0.22f, p) }
                if (vr == 7) { p.textAlign = Paint.Align.RIGHT; c.drawText(('a' + cc).toString(), x + s * 0.94f, y + s * 0.94f, p) }
            }
            if (ch != '.' && !(am != null && am.tr == r && am.tc == cc)) PieceArt.draw(c, ch, x, y, s)
            if (Cfg.legalDots && targets.any { it.tr == r && it.tc == cc }) {
                if (ch != '.') {
                    p.style = Paint.Style.STROKE; p.strokeWidth = s * 0.08f; p.color = 0x66000000
                    c.drawCircle(x + s / 2, y + s / 2, s * 0.44f, p); p.style = Paint.Style.FILL
                } else { p.color = 0x44000000; c.drawCircle(x + s / 2, y + s / 2, s * 0.16f, p) }
            }
        }
        if (am != null) {
            val fvr = if (flip) 7 - am.fr else am.fr; val fvc = if (flip) 7 - am.fc else am.fc
            val tvr = if (flip) 7 - am.tr else am.tr; val tvc = if (flip) 7 - am.tc else am.tc
            PieceArt.draw(c, aPiece, (fvc + (tvc - fvc) * aT) * s, (fvr + (tvr - fvr) * aT) * s, s)
        }
        c.restore()
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.action != MotionEvent.ACTION_DOWN || !interactive || locked) return true
        if (mine != null && mine != g.whiteTurn) return true
        val s = width / 8f
        val vr = (e.y / s).toInt().coerceIn(0, 7); val vc = (e.x / s).toInt().coerceIn(0, 7)
        val r = if (flip) 7 - vr else vr; val c = if (flip) 7 - vc else vc
        val m = targets.firstOrNull { it.tr == r && it.tc == c }
        val ch = g.b[r][c]
        if (m != null) {
            if (isPromo(m) && !Cfg.autoQueen) { sel = null; targets = listOf(); onPromotion?.invoke(m) } else commit(m)
        } else if (ch != '.' && ch.isUpperCase() == g.whiteTurn) { sel = Pair(r, c); targets = g.legal(r, c) }
        else { sel = null; targets = listOf() }
        invalidate()
        return true
    }
}

/** Row of four pieces to pick a promotion from. */
class PromoView(ctx: Context, private val white: Boolean, private val pick: (Char) -> Unit) : View(ctx) {
    private val opts = "qrbn"
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val cell = (76 * resources.displayMetrics.density)
    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension((cell * 4).toInt(), cell.toInt())
    override fun onDraw(c: Canvas) {
        val th = BOARDS[Cfg.boardTheme.coerceIn(0, BOARDS.size - 1)]
        for (i in 0..3) {
            p.style = Paint.Style.FILL
            p.color = if (i % 2 == 0) th.light else th.dark
            c.drawRect(i * cell, 0f, (i + 1) * cell, cell, p)
            val ch = if (white) opts[i].uppercaseChar() else opts[i]
            PieceArt.draw(c, ch, i * cell, 0f, cell)
        }
    }
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.action == MotionEvent.ACTION_DOWN) pick(opts[(e.x / cell).toInt().coerceIn(0, 3)])
        return true
    }
}
