package com.chess.lan

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.bluetooth.BluetoothAdapter
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.SharedPreferences
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.*
import java.io.Closeable
import java.io.InputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Executors
import kotlin.math.abs

// ==================== Connection ====================
class Conn(private val sock: Closeable, inp: InputStream, out: OutputStream) {
    private val w = out.bufferedWriter()
    private val r = inp.bufferedReader()
    private val ex = Executors.newSingleThreadExecutor()
    @Volatile var alive = true

    fun send(s: String) {
        ex.execute {
            try {
                w.write(s + "\n")
                w.flush()
            } catch (_: Exception) {
                alive = false
            }
        }
    }

    fun listen(on: (String) -> Unit, end: () -> Unit) {
        Thread {
            try {
                r.forEachLine { if (it.isNotBlank()) on(it) }
            } catch (_: Exception) {
            }
            alive = false
            end()
        }.start()
    }

    fun close() {
        alive = false
        try { sock.close() } catch (_: Exception) {}
        ex.shutdown()
    }
}

// ==================== Board View ====================
class BoardView(
    ctx: Context,
    private val g: Game,
    private val mine: Boolean?,
    private val onUserMove: (Move) -> Unit,
    private val onPromotion: (Boolean, (Char) -> Unit) -> Unit
) : View(ctx) {

    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private var sel: Pair<Int, Int>? = null
    private var targets = listOf<Move>()
    private var last: Move? = null
    private var aMove: Move? = null
    private var aPiece = '.'
    private var aT = 1f
    private var wShader: Shader? = null
    private var bShader: Shader? = null
    private var goldShader: Shader? = null

    var manualFlip = false
    private val flip get() = (mine == false) xor manualFlip

    // Theme & Visual settings
    var lightColor = 0xFFF0D9B5.toInt()
    var darkColor = 0xFFB58863.toInt()
    var highlightColor = 0x99F6F669.toInt()
    var showCoords = true
    var showLastMove = true
    var showLegalMoves = true
    var pieceStyle = 0 // 0: Classic 3D, 1: Modern Vector, 2: Royal Gold-Trim

    private fun glyph(ch: Char) = when (ch.lowercaseChar()) {
        'k' -> "\u265A"; 'q' -> "\u265B"; 'r' -> "\u265C"
        'b' -> "\u265D"; 'n' -> "\u265E"; else -> "\u265F"
    } + "\uFE0E"

    override fun onMeasure(w: Int, h: Int) {
        val s = MeasureSpec.getSize(w)
        setMeasuredDimension(s, s)
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        val s = w / 8f
        wShader = LinearGradient(0f, s * 0.1f, 0f, s * 0.9f, 0xFFFFFFFF.toInt(), 0xFFD6D6D6.toInt(), Shader.TileMode.CLAMP)
        bShader = LinearGradient(0f, s * 0.1f, 0f, s * 0.9f, 0xFF525252.toInt(), 0xFF141414.toInt(), Shader.TileMode.CLAMP)
        goldShader = LinearGradient(0f, 0f, s, s, 0xFFFFE082.toInt(), 0xFFFFB300.toInt(), Shader.TileMode.CLAMP)
    }

    fun resetState() {
        sel = null
        targets = emptyList()
        last = g.history.lastOrNull()?.move
        invalidate()
    }

    fun play(m: Move, promo: Char = 'Q') {
        aPiece = g.b[m.fr][m.fc]
        aMove = m
        val wasPawn = aPiece.lowercaseChar() == 'p'
        g.apply(m, promo)
        last = m
        sel = null
        targets = emptyList()
        val isPromo = wasPawn && (m.tr == 0 || m.tr == 7)
        ValueAnimator.ofFloat(0f, 1f).apply {
            duration = if (isPromo) 300 else 190
            interpolator = if (isPromo) OvershootInterpolator(1.1f) else DecelerateInterpolator()
            addUpdateListener {
                aT = it.animatedValue as Float
                invalidate()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(a: Animator) {
                    aMove = null
                    invalidate()
                }
            })
        }.start()
    }

    private fun drawPiece(c: Canvas, ch: Char, x: Float, y: Float, s: Float) {
        val white = ch.isUpperCase()
        c.save()
        c.translate(x, y)

        if (pieceStyle == 1) {
            // Modern Custom Vector Style
            drawModernVectorPiece(c, ch, s, white)
        } else {
            // Classic 3D (0) & Royal Gold Trim (2)
            val t = glyph(ch)
            p.textAlign = Paint.Align.CENTER
            p.textSize = s * 0.84f
            p.typeface = Typeface.DEFAULT

            // Drop Shadow
            p.style = Paint.Style.FILL
            p.shader = null
            p.color = 0x66000000
            c.drawText(t, s / 2 + s * 0.03f, s * 0.79f + s * 0.04f, p)

            // Main Body Fill
            p.shader = if (white) wShader else bShader
            p.color = Color.WHITE
            c.drawText(t, s / 2, s * 0.79f, p)

            // Stroke / Trim
            p.shader = if (pieceStyle == 2) goldShader else null
            p.style = Paint.Style.STROKE
            p.strokeWidth = if (pieceStyle == 2) s * 0.045f else s * 0.032f
            p.color = if (pieceStyle == 2) 0xFFFFD54F.toInt() else (if (white) 0xFF2B2118.toInt() else 0xFFB0B0B0.toInt())
            c.drawText(t, s / 2, s * 0.79f, p)
        }

        p.style = Paint.Style.FILL
        p.shader = null
        c.restore()
    }

    private fun drawModernVectorPiece(c: Canvas, ch: Char, s: Float, white: Boolean) {
        val cx = s / 2f
        val fillCol = if (white) 0xFFFAFAFA.toInt() else 0xFF232323.toInt()
        val strokeCol = if (white) 0xFF232323.toInt() else 0xFFE0E0E0.toInt()
        val accentCol = if (white) 0xFFD4AF37.toInt() else 0xFF81B64C.toInt()

        // Shadow
        p.style = Paint.Style.FILL
        p.color = 0x44000000
        c.drawOval(RectF(s * 0.22f, s * 0.80f, s * 0.78f, s * 0.90f), p)

        // Base Pedestal
        val basePath = Path().apply {
            moveTo(s * 0.24f, s * 0.84f)
            lineTo(s * 0.76f, s * 0.84f)
            lineTo(s * 0.70f, s * 0.73f)
            lineTo(s * 0.30f, s * 0.73f)
            close()
        }

        val bodyPath = Path()
        when (ch.lowercaseChar()) {
            'p' -> {
                bodyPath.moveTo(s * 0.34f, s * 0.73f)
                bodyPath.quadTo(cx, s * 0.45f, s * 0.42f, s * 0.42f)
                bodyPath.lineTo(s * 0.58f, s * 0.42f)
                bodyPath.quadTo(cx, s * 0.45f, s * 0.66f, s * 0.73f)
                bodyPath.close()
                bodyPath.addCircle(cx, s * 0.31f, s * 0.13f, Path.Direction.CW)
            }
            'r' -> {
                bodyPath.moveTo(s * 0.31f, s * 0.73f)
                bodyPath.lineTo(s * 0.35f, s * 0.34f)
                bodyPath.lineTo(s * 0.28f, s * 0.34f)
                bodyPath.lineTo(s * 0.28f, s * 0.20f)
                bodyPath.lineTo(s * 0.38f, s * 0.20f)
                bodyPath.lineTo(s * 0.38f, s * 0.26f)
                bodyPath.lineTo(s * 0.45f, s * 0.26f)
                bodyPath.lineTo(s * 0.45f, s * 0.20f)
                bodyPath.lineTo(s * 0.55f, s * 0.20f)
                bodyPath.lineTo(s * 0.55f, s * 0.26f)
                bodyPath.lineTo(s * 0.62f, s * 0.26f)
                bodyPath.lineTo(s * 0.62f, s * 0.20f)
                bodyPath.lineTo(s * 0.72f, s * 0.20f)
                bodyPath.lineTo(s * 0.72f, s * 0.34f)
                bodyPath.lineTo(s * 0.65f, s * 0.34f)
                bodyPath.lineTo(s * 0.69f, s * 0.73f)
                bodyPath.close()
            }
            'b' -> {
                bodyPath.moveTo(s * 0.32f, s * 0.73f)
                bodyPath.quadTo(s * 0.28f, s * 0.42f, cx, s * 0.22f)
                bodyPath.quadTo(s * 0.72f, s * 0.42f, s * 0.68f, s * 0.73f)
                bodyPath.close()
                bodyPath.addCircle(cx, s * 0.16f, s * 0.055f, Path.Direction.CW)
            }
            'n' -> {
                bodyPath.moveTo(s * 0.30f, s * 0.73f)
                bodyPath.quadTo(s * 0.28f, s * 0.45f, s * 0.42f, s * 0.20f)
                bodyPath.lineTo(s * 0.55f, s * 0.17f)
                bodyPath.lineTo(s * 0.72f, s * 0.34f)
                bodyPath.lineTo(s * 0.66f, s * 0.44f)
                bodyPath.lineTo(s * 0.52f, s * 0.40f)
                bodyPath.quadTo(s * 0.56f, s * 0.56f, s * 0.68f, s * 0.73f)
                bodyPath.close()
            }
            'q' -> {
                bodyPath.moveTo(s * 0.30f, s * 0.73f)
                bodyPath.lineTo(s * 0.22f, s * 0.28f)
                bodyPath.lineTo(s * 0.37f, s * 0.44f)
                bodyPath.lineTo(cx, s * 0.22f)
                bodyPath.lineTo(s * 0.63f, s * 0.44f)
                bodyPath.lineTo(s * 0.78f, s * 0.28f)
                bodyPath.lineTo(s * 0.70f, s * 0.73f)
                bodyPath.close()
                bodyPath.addCircle(cx, s * 0.16f, s * 0.05f, Path.Direction.CW)
            }
            'k' -> {
                bodyPath.moveTo(s * 0.30f, s * 0.73f)
                bodyPath.lineTo(s * 0.26f, s * 0.34f)
                bodyPath.lineTo(cx, s * 0.26f)
                bodyPath.lineTo(s * 0.74f, s * 0.34f)
                bodyPath.lineTo(s * 0.70f, s * 0.73f)
                bodyPath.close()
                // Cross on top
                bodyPath.addRect(cx - s * 0.035f, s * 0.10f, cx + s * 0.035f, s * 0.27f, Path.Direction.CW)
                bodyPath.addRect(cx - s * 0.10f, s * 0.15f, cx + s * 0.10f, s * 0.21f, Path.Direction.CW)
            }
        }

        p.style = Paint.Style.FILL
        p.color = fillCol
        c.drawPath(bodyPath, p)
        c.drawPath(basePath, p)

        p.style = Paint.Style.STROKE
        p.strokeWidth = s * 0.035f
        p.strokeJoin = Paint.Join.ROUND
        p.color = strokeCol
        c.drawPath(bodyPath, p)
        c.drawPath(basePath, p)

        // Accent stripe on base
        p.style = Paint.Style.FILL
        p.color = accentCol
        c.drawRect(s * 0.31f, s * 0.75f, s * 0.69f, s * 0.78f, p)
    }

    override fun onDraw(c: Canvas) {
        val s = width / 8f
        c.save()
        c.clipPath(Path().apply {
            addRoundRect(RectF(0f, 0f, width.toFloat(), width.toFloat()), s * 0.16f, s * 0.16f, Path.Direction.CW)
        })
        val side = g.whiteTurn
        val chk = g.inCheck(side)
        val am = aMove
        val lm = last

        for (vr in 0..7) for (vc in 0..7) {
            val r = if (flip) 7 - vr else vr
            val cc = if (flip) 7 - vc else vc
            val x = vc * s
            val y = vr * s
            val ch = g.b[r][cc]
            val lightSq = (r + cc) % 2 == 0

            p.style = Paint.Style.FILL
            p.shader = null
            p.color = if (lightSq) lightColor else darkColor
            c.drawRect(x, y, x + s, y + s, p)

            if (showLastMove && ((lm != null && ((lm.fr == r && lm.fc == cc) || (lm.tr == r && lm.tc == cc))) || sel == Pair(r, cc))) {
                p.color = highlightColor
                c.drawRect(x, y, x + s, y + s, p)
            }

            if (chk && ch == (if (side) 'K' else 'k')) {
                p.shader = RadialGradient(x + s / 2, y + s / 2, s * 0.65f, 0xFFFF2E2E.toInt(), 0x00FF2E2E, Shader.TileMode.CLAMP)
                c.drawRect(x, y, x + s, y + s, p)
                p.shader = null
            }

            if (showCoords) {
                p.textSize = s * 0.19f
                p.typeface = Typeface.DEFAULT_BOLD
                p.color = if (lightSq) darkColor else lightColor
                if (vc == 0) {
                    p.textAlign = Paint.Align.LEFT
                    c.drawText("${8 - r}", x + s * 0.06f, y + s * 0.22f, p)
                }
                if (vr == 7) {
                    p.textAlign = Paint.Align.RIGHT
                    c.drawText(('a' + cc).toString(), x + s * 0.94f, y + s * 0.94f, p)
                }
            }

            if (ch != '.' && !(am != null && am.tr == r && am.tc == cc)) {
                drawPiece(c, ch, x, y, s)
            }

            if (showLegalMoves && targets.any { it.tr == r && it.tc == cc }) {
                if (ch != '.') {
                    p.style = Paint.Style.STROKE
                    p.strokeWidth = s * 0.08f
                    p.color = 0x55000000
                    c.drawCircle(x + s / 2, y + s / 2, s * 0.44f, p)
                    p.style = Paint.Style.FILL
                } else {
                    p.color = 0x44000000
                    c.drawCircle(x + s / 2, y + s / 2, s * 0.16f, p)
                }
            }
        }

        if (am != null) {
            val fvr = if (flip) 7 - am.fr else am.fr
            val fvc = if (flip) 7 - am.fc else am.fc
            val tvr = if (flip) 7 - am.tr else am.tr
            val tvc = if (flip) 7 - am.tc else am.tc
            drawPiece(c, aPiece, (fvc + (tvc - fvc) * aT) * s, (fvr + (tvr - fvr) * aT) * s, s)
        }
        c.restore()
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.action != MotionEvent.ACTION_DOWN) return true
        if (g.over() || (mine != null && mine != g.whiteTurn)) return true
        val s = width / 8f
        val vr = (e.y / s).toInt().coerceIn(0, 7)
        val vc = (e.x / s).toInt().coerceIn(0, 7)
        val r = if (flip) 7 - vr else vr
        val c = if (flip) 7 - vc else vc
        val m = targets.firstOrNull { it.tr == r && it.tc == c }
        val ch = g.b[r][c]

        if (m != null) {
            performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            val movingPiece = g.b[m.fr][m.fc]
            val isPromo = movingPiece.lowercaseChar() == 'p' && (m.tr == 0 || m.tr == 7)
            if (isPromo) {
                onPromotion(movingPiece.isUpperCase()) { promo ->
                    val finalMove = Move(m.fr, m.fc, m.tr, m.tc, promo)
                    play(finalMove, promo)
                    onUserMove(finalMove)
                }
            } else {
                play(m)
                onUserMove(m)
            }
        } else if (ch != '.' && ch.isUpperCase() == g.whiteTurn) {
            performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            sel = Pair(r, c)
            targets = g.legal(r, c)
        } else {
            sel = null
            targets = emptyList()
        }
        invalidate()
        return true
    }
}

// ==================== Main Activity ====================
class MainActivity : Activity() {
    private val uid: UUID = UUID.fromString("8f2f1b1e-6c1e-4d3a-9d54-3f5c0a7e1c11")
    private var conn: Conn? = null
    private var closer: (() -> Unit)? = null
    private var inGame = false
    private val ar = Locale.getDefault().language == "ar"
    private fun t(a: String, e: String) = if (ar) a else e

    private lateinit var prefs: SharedPreferences
    private var soundEnabled = true
    private var hapticEnabled = true
    private var moveHighlight = true
    private var coordShow = true
    private var legalShow = true
    private var boardTheme = 0
    private var pieceStyle = 1 // Default to High-Res Modern Vector
    private var timeMinutes = 10 // 0 = Unlimited, 3, 5, 10, 15

    // 8 Rich Board Themes (Light, Dark, Accent)
    private val themes = arrayOf(
        intArrayOf(0xFFF0D9B5.toInt(), 0xFFB58863.toInt(), 0xFF81B64C.toInt()), // 0: Classic Wood
        intArrayOf(0xFFEDEED1.toInt(), 0xFF779556.toInt(), 0xFF4A6B2A.toInt()), // 1: Tournament Green
        intArrayOf(0xFFDEE3E6.toInt(), 0xFF8CA2AD.toInt(), 0xFF5D8AA8.toInt()), // 2: Ice Blue
        intArrayOf(0xFFE8E8E8.toInt(), 0xFF4D4D4D.toInt(), 0xFF81B64C.toInt()), // 3: Monochrome Marble
        intArrayOf(0xFF3C3F41.toInt(), 0xFF232526.toInt(), 0xFF00E676.toInt()), // 4: Dark Obsidian
        intArrayOf(0xFFE6DAF0.toInt(), 0xFF8866A8.toInt(), 0xFFAB47BC.toInt()), // 5: Royal Amethyst
        intArrayOf(0xFFF7E4C6.toInt(), 0xFFC87D55.toInt(), 0xFFE65100.toInt()), // 6: Desert Terracotta
        intArrayOf(0xFFD5E8E4.toInt(), 0xFF49847B.toInt(), 0xFF26A69A.toInt())  // 7: Emerald Sea
    )

    private val BG = 0xFF141311.toInt()
    private val CARD = 0xFF22201D.toInt()
    private val CARD2 = 0xFF2B2925.toInt()
    private val GREEN = 0xFF81B64C.toInt()
    private val BLUE = 0xFF3B82F6.toInt()
    private val GOLD = 0xFFD97706.toInt()
    private val GRAY = 0xFF383632.toInt()
    private val DIM = 0xFFA3A3A3.toInt()

    private var toneGen: ToneGenerator? = null
    private val timerHandler = Handler(Looper.getMainLooper())
    private var timerRunnable: Runnable? = null

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        prefs = getSharedPreferences("chess_pro_prefs", MODE_PRIVATE)
        loadPrefs()
        window.statusBarColor = BG
        window.navigationBarColor = BG
        if (Build.VERSION.SDK_INT >= 31) {
            requestPermissions(arrayOf("android.permission.BLUETOOTH_CONNECT", "android.permission.BLUETOOTH_SCAN"), 1)
        }
        toneGen = try { ToneGenerator(AudioManager.STREAM_MUSIC, 45) } catch (_: Exception) { null }
        menu()
    }

    private fun loadPrefs() {
        soundEnabled = prefs.getBoolean("sound", true)
        hapticEnabled = prefs.getBoolean("haptic", true)
        moveHighlight = prefs.getBoolean("highlight", true)
        coordShow = prefs.getBoolean("coords", true)
        legalShow = prefs.getBoolean("legal", true)
        boardTheme = prefs.getInt("theme", 0)
        pieceStyle = prefs.getInt("pieceStyle", 1)
        timeMinutes = prefs.getInt("timeMinutes", 10)
    }

    private fun savePrefs() {
        prefs.edit().apply {
            putBoolean("sound", soundEnabled)
            putBoolean("haptic", hapticEnabled)
            putBoolean("highlight", moveHighlight)
            putBoolean("coords", coordShow)
            putBoolean("legal", legalShow)
            putInt("theme", boardTheme)
            putInt("pieceStyle", pieceStyle)
            putInt("timeMinutes", timeMinutes)
        }.apply()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (inGame || conn != null || closer != null) menu() else super.onBackPressed()
    }

    override fun onDestroy() {
        super.onDestroy()
        stopTimer()
        toneGen?.release()
    }

    private fun stopTimer() {
        timerRunnable?.let { timerHandler.removeCallbacks(it) }
        timerRunnable = null
    }

    private fun ui(f: () -> Unit) = runOnUiThread(f)
    private fun toast(x: String) = Toast.makeText(this, x, Toast.LENGTH_SHORT).show()
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun stop() {
        stopTimer()
        closer?.invoke()
        closer = null
        conn?.close()
        conn = null
        inGame = false
    }

    private fun beep(freq: Int = ToneGenerator.TONE_PROP_BEEP) {
        if (soundEnabled) try { toneGen?.startTone(freq, 65) } catch (_: Exception) {}
    }

    private fun buzz() {
        if (hapticEnabled) try {
            val v = getSystemService(VIBRATOR_SERVICE) as Vibrator
            if (Build.VERSION.SDK_INT >= 26) v.vibrate(VibrationEffect.createOneShot(28, VibrationEffect.DEFAULT_AMPLITUDE))
            else @Suppress("DEPRECATION") v.vibrate(28)
        } catch (_: Exception) {}
    }

    private fun label(s: String, size: Float, color: Int = Color.WHITE, bold: Boolean = false) = TextView(this).apply {
        text = s
        textSize = size
        setTextColor(color)
        gravity = Gravity.CENTER
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    private fun btn(txt: String, color: Int = GRAY, f: () -> Unit) = Button(this).apply {
        text = txt
        setTextColor(Color.WHITE)
        textSize = 15f
        isAllCaps = false
        typeface = Typeface.DEFAULT_BOLD
        background = GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(14).toFloat()
        }
        stateListAnimator = null
        setOnClickListener { beep(); f() }
        layoutParams = LinearLayout.LayoutParams(0, dp(52), 1f).apply { setMargins(dp(4), dp(5), dp(4), dp(5)) }
    }

    private fun smallBtn(txt: String, color: Int = GRAY, f: () -> Unit) = Button(this).apply {
        text = txt
        setTextColor(Color.WHITE)
        textSize = 13f
        isAllCaps = false
        typeface = Typeface.DEFAULT_BOLD
        background = GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(10).toFloat()
        }
        stateListAnimator = null
        setOnClickListener { beep(); f() }
        layoutParams = LinearLayout.LayoutParams(0, dp(42), 1f).apply { setMargins(dp(3), dp(3), dp(3), dp(3)) }
    }

    private fun row(vararg v: View) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        v.forEach { addView(it) }
    }

    private fun page() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundColor(BG)
        setPadding(dp(16), dp(16), dp(16), dp(16))
    }

    private fun getNetworkIps(): List<String> = try {
        NetworkInterface.getNetworkInterfaces().toList()
            .flatMap { it.inetAddresses.toList() }
            .filter { it is Inet4Address && !it.isLoopbackAddress }
            .mapNotNull { it.hostAddress }
            .sortedByDescending { it.startsWith("192.168.43.") || it.startsWith("192.168.137.") || it.startsWith("192.168.") }
    } catch (_: Exception) { emptyList() }

    private fun logo(sz: Float = 86f): View = label("\u265E\uFE0E", sz, GREEN)

    // ==================== Main Menu ====================
    private fun menu() {
        stop()
        val l = page().apply { gravity = Gravity.CENTER }
        l.addView(logo(88f))
        l.addView(label(t("الشطرنج الاحترافي", "Chess LAN Pro"), 32f, Color.WHITE, true))
        l.addView(label(t("العب عبر نقطة الاتصال (Hotspot)، Wi-Fi أو البلوتوث", "Play via Hotspot, Wi-Fi or Bluetooth"), 13f, DIM).apply {
            setPadding(0, dp(4), 0, dp(22))
        })

        // Local Play Card
        l.addView(row(btn(t("⚔️ لعب محلي (لاعبان)", "⚔️ Local Play (2P)"), GREEN) { startGame(null, null) }))

        // Hotspot & Wi-Fi Section
        val netCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(12))
            background = GradientDrawable().apply { setColor(CARD); cornerRadius = dp(16).toFloat() }
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                setMargins(0, dp(10), 0, dp(10))
            }
        }
        netCard.addView(label(t("📡 نقطة اتصال (Hotspot) / Wi-Fi", "📡 Hotspot / Wi-Fi Multiplayer"), 14f, Color.WHITE, true).apply {
            setPadding(0, 0, 0, dp(6))
        })
        netCard.addView(row(
            btn(t("إنشاء غرفة (مضيف)", "Host Game"), BLUE) { hostWifi() },
            btn(t("انضمام لغرفة", "Join Game"), GRAY) { joinWifi() }
        ))
        l.addView(netCard)

        // Bluetooth Section
        val btCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(12))
            background = GradientDrawable().apply { setColor(CARD); cornerRadius = dp(16).toFloat() }
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                setMargins(0, dp(4), 0, dp(12))
            }
        }
        btCard.addView(label(t("ᛒ اللعب عبر البلوتوث", "ᛒ Bluetooth Multiplayer"), 14f, Color.WHITE, true).apply {
            setPadding(0, 0, 0, dp(6))
        })
        btCard.addView(row(
            btn(t("استضافة بلوتوث", "Host BT"), GRAY) { hostBt() },
            btn(t("انضمام بلوتوث", "Join BT"), GRAY) { joinBt() }
        ))
        l.addView(btCard)

        // Settings & About
        l.addView(row(
            btn(t("⚙️ الإعدادات والثيمات", "⚙️ Settings & Themes"), GOLD) { settings() },
            btn(t("ℹ️ حول", "ℹ️ About"), GRAY) { about() }
        ))

        setContentView(ScrollView(this).apply { setBackgroundColor(BG); addView(l) })
    }

    private fun about() {
        val l = page().apply { gravity = Gravity.CENTER }
        l.addView(logo(80f))
        l.addView(label(t("الشطرنج الاحترافي LAN", "Chess LAN Pro"), 26f, Color.WHITE, true).apply { setPadding(0, dp(8), 0, dp(4)) })
        l.addView(label("v4.0 Ultra", 14f, GREEN))
        l.addView(label(t(
            "• ربط مباشر عبر نقطة الاتصال (Hotspot) و Wi-Fi\n• ترقية البيادق مع اختيار القطعة (ملكة، رخ، فيل، حصان)\n• 3 أنماط قطع عالية الدقة (Modern Vector, Classic, Royal)\n• 8 ثيمات احترافية للرقعة\n• مؤقت شطرنج وسجل نقلات وتراجع",
            "• Direct Hotspot & Wi-Fi Multiplayer\n• Interactive Pawn Promotion (Q, R, B, N)\n• 3 High-Res Piece Styles (Vector, Classic, Royal)\n• 8 Professional Board Themes\n• Chess Clock, Move History & Undo"
        ), 14f, DIM).apply { setPadding(dp(16), dp(20), dp(16), dp(24)) })
        l.addView(row(btn(t("رجوع", "Back"), GREEN) { menu() }))
        setContentView(l)
    }

    // ==================== Settings & Themes ====================
    private fun settings() {
        val l = page()
        l.addView(label(t("⚙️ الإعدادات والمظهر", "⚙️ Settings & Appearance"), 22f, Color.WHITE, true).apply {
            setPadding(0, dp(4), 0, dp(14))
        })

        fun toggle(title: String, value: Boolean, onChange: (Boolean) -> Unit): View {
            val sw = Switch(this).apply {
                isChecked = value
                setOnCheckedChangeListener { _, b -> onChange(b); savePrefs() }
            }
            return LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14), dp(10), dp(14), dp(10))
                background = GradientDrawable().apply { setColor(CARD); cornerRadius = dp(12).toFloat() }
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    setMargins(0, dp(4), 0, dp(4))
                }
                addView(TextView(context).apply { text = title; setTextColor(Color.WHITE); textSize = 15f },
                    LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                addView(sw)
            }
        }

        l.addView(toggle(t("🔊 المؤثرات الصوتية", "🔊 Sound Effects"), soundEnabled) { soundEnabled = it })
        l.addView(toggle(t("📳 الاهتزاز عند الحركة", "📳 Haptic Feedback"), hapticEnabled) { hapticEnabled = it })
        l.addView(toggle(t("🟨 إبراز آخر نقلة", "🟨 Highlight Last Move"), moveHighlight) { moveHighlight = it })
        l.addView(toggle(t("🔢 إظهار إحداثيات الرقعة", "🔢 Show Coordinates"), coordShow) { coordShow = it })
        l.addView(toggle(t("🟢 إظهار النقلات القانونية", "🟢 Show Legal Moves"), legalShow) { legalShow = it })

        // Time Control Setting
        l.addView(label(t("⏱️ وقت المباراة (لكل لاعب)", "⏱️ Match Time (Per Player)"), 14f, DIM).apply { setPadding(0, dp(14), 0, dp(6)) })
        val times = listOf(0 to t("مفتوح", "Unlimited"), 3 to "3m", 5 to "5m", 10 to "10m", 15 to "15m")
        val timeRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        times.forEach { (mins, lbl) ->
            timeRow.addView(smallBtn(lbl, if (timeMinutes == mins) GREEN else GRAY) {
                timeMinutes = mins; savePrefs(); settings()
            })
        }
        l.addView(timeRow)

        // Piece Style Setting
        l.addView(label(t("♟️ شكل وتصميم القطع", "♟️ Piece Design Style"), 14f, DIM).apply { setPadding(0, dp(14), 0, dp(6)) })
        l.addView(row(
            smallBtn(t("عصري عالي الدقة", "Vector HD"), if (pieceStyle == 1) GREEN else GRAY) { pieceStyle = 1; savePrefs(); settings() },
            smallBtn(t("كلاسيكي 3D", "Classic 3D"), if (pieceStyle == 0) GREEN else GRAY) { pieceStyle = 0; savePrefs(); settings() },
            smallBtn(t("ملكي ذهبي", "Royal Gold"), if (pieceStyle == 2) GREEN else GRAY) { pieceStyle = 2; savePrefs(); settings() }
        ))

        // Board Theme Setting (2 rows of 4)
        l.addView(label(t("🎨 ثيمات الرقعة (8 ألوان)", "🎨 Board Themes (8 Colors)"), 14f, DIM).apply { setPadding(0, dp(14), 0, dp(6)) })
        for (rowIdx in 0..1) {
            val themeRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
            for (colIdx in 0..3) {
                val i = rowIdx * 4 + colIdx
                val th = themes[i]
                val sw = View(this).apply {
                    background = GradientDrawable().apply {
                        colors = intArrayOf(th[0], th[1])
                        orientation = GradientDrawable.Orientation.TL_BR
                        cornerRadius = dp(12).toFloat()
                        setStroke(if (i == boardTheme) dp(3) else dp(1), if (i == boardTheme) GREEN else 0xFF555555.toInt())
                    }
                    layoutParams = LinearLayout.LayoutParams(0, dp(52), 1f).apply { setMargins(dp(4), dp(4), dp(4), dp(4)) }
                    setOnClickListener { beep(); boardTheme = i; savePrefs(); settings() }
                }
                themeRow.addView(sw)
            }
            l.addView(themeRow)
        }

        l.addView(Spacer(this).apply { layoutParams = LinearLayout.LayoutParams(0, dp(14)) })
        l.addView(row(btn(t("✔️ حفظ والعودة", "✔️ Save & Back"), GREEN) { menu() }))
        setContentView(ScrollView(this).apply { setBackgroundColor(BG); addView(l) })
    }

    // ==================== Hotspot / Wi-Fi & Bluetooth ====================
    private fun waitScreen(title: String, subtitle: String, ipToCopy: String? = null) {
        val l = page().apply { gravity = Gravity.CENTER }
        l.addView(ProgressBar(this))
        l.addView(label(title, 18f, Color.WHITE, true).apply { setPadding(dp(16), dp(20), dp(16), dp(8)) })
        l.addView(label(subtitle, 14f, DIM).apply { setPadding(dp(16), dp(4), dp(16), dp(20)) })
        if (ipToCopy != null && ipToCopy.isNotBlank()) {
            l.addView(row(btn(t("📋 نسخ عنوان IP", "📋 Copy IP Address"), BLUE) {
                val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("HostIP", ipToCopy))
                toast(t("تم النسخ: $ipToCopy", "Copied: $ipToCopy"))
            }))
        }
        l.addView(row(btn(t("إلغاء", "Cancel"), GRAY) { menu() }))
        setContentView(l)
    }

    private fun connected(c: Conn, white: Boolean) = ui {
        conn = c
        startGame(white, c)
    }

    private fun hostWifi() {
        val ipList = getNetworkIps()
        val primaryIp = ipList.firstOrNull() ?: "192.168.43.1"
        val allIps = if (ipList.isEmpty()) t("افتح نقطة الاتصال (Hotspot) أولاً", "Turn on Hotspot first") else ipList.joinToString("\n")

        waitScreen(
            t("بانتظار انضمام صديقك...", "Waiting for friend to join..."),
            t("1. افتح نقطة الاتصال (Hotspot) من هاتفك.\n2. اجعل صديقك يتصل بشبكتك.\n3. أعطه عنوان IP التالي:\n\n$allIps",
                "1. Turn on your phone's Hotspot.\n2. Have your friend connect to it.\n3. Share this IP:\n\n$allIps"),
            primaryIp
        )

        Thread {
            try {
                val ss = ServerSocket().apply {
                    reuseAddress = true
                    bind(InetSocketAddress(5555))
                }
                closer = { ss.close() }
                val s = ss.accept()
                ss.close()
                connected(Conn(s, s.getInputStream(), s.getOutputStream()), true)
            } catch (_: Exception) {}
        }.start()
    }

    private fun joinWifi() {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(8))
        }
        val et = EditText(this).apply {
            hint = "192.168.43.1"
            setText("192.168.43.1")
            inputType = InputType.TYPE_CLASS_PHONE
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        box.addView(TextView(this).apply {
            text = t("اتصل بنقطة اتصال (Hotspot) المضيف ثم أدخل عنوان IP الخاص به:", "Connect to Host's Hotspot then enter their IP:")
            textSize = 13f
            setPadding(0, 0, 0, dp(8))
        })
        box.addView(et)

        // Quick Hotspot Preset Buttons
        val presets = row(
            smallBtn("192.168.43.1", GRAY) { et.setText("192.168.43.1") },
            smallBtn("192.168.137.1", GRAY) { et.setText("192.168.137.1") }
        )
        box.addView(presets)

        AlertDialog.Builder(this)
            .setTitle(t("الانضمام عبر نقطة الاتصال / Wi-Fi", "Join via Hotspot / Wi-Fi"))
            .setView(box)
            .setPositiveButton(t("اتصال", "Connect")) { _, _ ->
                val ip = et.text.toString().trim()
                if (ip.isBlank()) {
                    toast(t("أدخل عنوان IP صحيح", "Enter a valid IP"))
                    return@setPositiveButton
                }
                waitScreen(t("جاري الاتصال بالمضيف...", "Connecting to Host..."), ip)
                Thread {
                    try {
                        val s = Socket()
                        closer = { s.close() }
                        s.connect(InetSocketAddress(ip, 5555), 8000)
                        connected(Conn(s, s.getInputStream(), s.getOutputStream()), false)
                    } catch (_: Exception) {
                        ui {
                            toast(t("فشل الاتصال! تأكد من IP وأنك متصل بنفس الشبكة", "Connection failed! Check IP & network"))
                            menu()
                        }
                    }
                }.start()
            }
            .setNegativeButton(t("إلغاء", "Cancel"), null)
            .show()
    }

    @SuppressLint("MissingPermission")
    private fun hostBt() {
        @Suppress("DEPRECATION") val ad = BluetoothAdapter.getDefaultAdapter()
        if (ad == null || !ad.isEnabled) {
            toast(t("شغّل البلوتوث أولاً", "Turn Bluetooth on first"))
            return
        }
        waitScreen(
            t("بانتظار صديقك عبر البلوتوث...", "Waiting for friend via Bluetooth..."),
            t("تأكد من اقتران الجهازين في إعدادات البلوتوث.", "Make sure both phones are paired in Bluetooth settings.")
        )
        Thread {
            try {
                val ss = ad.listenUsingRfcommWithServiceRecord("ChessLANPro", uid)
                closer = { ss.close() }
                val s = ss.accept()
                ss.close()
                connected(Conn(s, s.getInputStream(), s.getOutputStream()), true)
            } catch (_: Exception) {}
        }.start()
    }

    @SuppressLint("MissingPermission")
    private fun joinBt() {
        @Suppress("DEPRECATION") val ad = BluetoothAdapter.getDefaultAdapter()
        if (ad == null || !ad.isEnabled) {
            toast(t("شغّل البلوتوث أولاً", "Turn Bluetooth on first"))
            return
        }
        val devs = try {
            ad.bondedDevices.toList()
        } catch (_: SecurityException) {
            toast(t("يرجى منح صلاحية البلوتوث", "Allow Bluetooth permission"))
            return
        }
        if (devs.isEmpty()) {
            toast(t("اقرن هاتف صديقك من الإعدادات أولاً", "Pair your friend's phone first"))
            return
        }
        AlertDialog.Builder(this)
            .setTitle(t("اختر هاتف المضيف", "Choose Host Phone"))
            .setItems(devs.map { it.name ?: it.address }.toTypedArray()) { _, i ->
                waitScreen(t("جاري الاتصال...", "Connecting..."), devs[i].name ?: "")
                Thread {
                    try {
                        ad.cancelDiscovery()
                        val s = devs[i].createRfcommSocketToServiceRecord(uid)
                        closer = { s.close() }
                        s.connect()
                        connected(Conn(s, s.getInputStream(), s.getOutputStream()), false)
                    } catch (_: Exception) {
                        ui {
                            toast(t("فشل الاتصال عبر البلوتوث", "Bluetooth connection failed"))
                            menu()
                        }
                    }
                }.start()
            }.show()
    }

    // ==================== Active Game Screen ====================
    private fun startGame(mine: Boolean?, c: Conn?) {
        stopTimer()
        inGame = true
        val g = Game()
        val theme = themes[boardTheme.coerceIn(0, themes.size - 1)]

        var whiteSec = timeMinutes * 60
        var blackSec = timeMinutes * 60
        var done = false
        var manualFlipped = false

        fun isTopWhite() = (mine == false) xor manualFlipped

        fun nm(white: Boolean) = when {
            mine == null -> if (white) t("الأبيض", "White") else t("الأسود", "Black")
            mine == white -> t("أنت", "You")
            else -> t("الخصم", "Opponent")
        }

        fun formatTime(sec: Int): String {
            if (timeMinutes == 0) return "∞"
            val m = sec / 60
            val s = sec % 60
            return String.format(Locale.US, "%02d:%02d", m, s)
        }

        fun missing(white: Boolean): String {
            val order = "qrbnp"
            val exp = intArrayOf(1, 2, 2, 2, 8)
            val glyphs = if (white) "\u2655\u2656\u2657\u2658\u2659" else "\u265B\u265C\u265D\u265E\u265F"
            val sb = StringBuilder()
            for (i in 0..4) {
                val ch = if (white) order[i].uppercaseChar() else order[i]
                var n = 0
                for (r in 0..7) for (cc in 0..7) if (g.b[r][cc] == ch) n++
                repeat(maxOf(0, exp[i] - n)) { sb.append(glyphs[i]).append('\uFE0E') }
            }
            return sb.toString()
        }

        val topName = label("", 15f, Color.WHITE, true).apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL }
        val topCap = label("", 15f, 0xFFBDBDBD.toInt())
        val topClock = label(formatTime(blackSec), 15f, Color.WHITE, true).apply {
            setPadding(dp(10), dp(4), dp(10), dp(4))
            background = GradientDrawable().apply { setColor(BG); cornerRadius = dp(8).toFloat() }
        }

        val botName = label("", 15f, Color.WHITE, true).apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL }
        val botCap = label("", 15f, 0xFFBDBDBD.toInt())
        val botClock = label(formatTime(whiteSec), 15f, Color.WHITE, true).apply {
            setPadding(dp(10), dp(4), dp(10), dp(4))
            background = GradientDrawable().apply { setColor(BG); cornerRadius = dp(8).toFloat() }
        }

        val historyView = TextView(this).apply {
            text = t("بداية المباراة", "Game Started")
            textSize = 12f
            setTextColor(DIM)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.START
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(4), dp(8), dp(4))
        }

        val st = label("", 15f, Color.WHITE, true).apply {
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = GradientDrawable().apply { setColor(CARD); cornerRadius = dp(12).toFloat() }
        }

        fun bar(n: TextView, cap: TextView, clk: TextView) = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = GradientDrawable().apply { setColor(CARD2); cornerRadius = dp(12).toFloat() }
            addView(n, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            addView(cap, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(dp(8), 0, dp(8), 0) })
            addView(clk)
        }

        lateinit var bv: BoardView

        fun endGameDialog(msg: String) {
            if (done) return
            done = true
            stopTimer()
            AlertDialog.Builder(this)
                .setTitle(t("نهاية المباراة", "Game Over"))
                .setMessage(msg)
                .setPositiveButton(t("لعب مرة أخرى", "Play Again")) { _, _ ->
                    c?.send("RESTART")
                    startGame(mine, c)
                }
                .setNegativeButton(t("القائمة الرئيسية", "Main Menu")) { _, _ -> menu() }
                .setCancelable(false)
                .show()
        }

        fun refresh() {
            val side = g.whiteTurn
            val chk = g.inCheck(side)
            val any = g.hasMoves(side)
            val topW = isTopWhite()

            st.text = when {
                !any && chk -> t("🏆 كش مات! فاز ${if (side) "الأسود" else "الأبيض"}", "🏆 Checkmate! ${if (side) "Black" else "White"} wins")
                !any -> t("🤝 تعادل بالجمود", "🤝 Stalemate - Draw")
                else -> (if (mine == null) (if (side) t("⚪ دور الأبيض", "⚪ White's turn") else t("⚫ دور الأسود", "⚫ Black's turn"))
                else if (mine == side) t("🟢 دورك الآن", "🟢 Your turn") else t("⏳ دور الخصم", "⏳ Opponent's turn")) +
                        (if (chk) t(" — كش ملك!", " — CHECK!") else "")
            }

            topName.text = (if (side == topW) "● " else "") + nm(topW)
            topName.setTextColor(if (side == topW) GREEN else DIM)
            botName.text = (if (side != topW) "● " else "") + nm(!topW)
            botName.setTextColor(if (side != topW) GREEN else DIM)

            topCap.text = missing(!topW)
            botCap.text = missing(topW)

            topClock.text = formatTime(if (topW) whiteSec else blackSec)
            botClock.text = formatTime(if (!topW) whiteSec else blackSec)

            if (g.history.isNotEmpty()) {
                historyView.text = g.history.takeLast(8).joinToString("  ") { it.notation }
            } else {
                historyView.text = t("بداية المباراة", "Game Started")
            }

            bv.invalidate()

            if (!any && !done) {
                beep(if (chk) ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD else ToneGenerator.TONE_PROP_ACK)
                endGameDialog(st.text.toString())
            }
        }

        // Visual Pawn Promotion Selector Dialog
        fun showPromotionDialog(isWhite: Boolean, cb: (Char) -> Unit) {
            val choices = listOf(
                Triple('Q', if (isWhite) "\u2655\uFE0E" else "\u265B\uFE0E", t("ملكة", "Queen")),
                Triple('R', if (isWhite) "\u2656\uFE0E" else "\u265C\uFE0E", t("رخ (قلعة)", "Rook")),
                Triple('B', if (isWhite) "\u2657\uFE0E" else "\u265D\uFE0E", t("فيل", "Bishop")),
                Triple('N', if (isWhite) "\u2658\uFE0E" else "\u265E\uFE0E", t("حصان", "Knight"))
            )

            val container = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                setPadding(dp(12), dp(20), dp(12), dp(20))
                setBackgroundColor(CARD)
            }

            val dlg = AlertDialog.Builder(this)
                .setTitle(t("✨ اختر ترقية البيدق", "✨ Promote Pawn To"))
                .setView(container)
                .setCancelable(false)
                .create()

            choices.forEach { (code, symbol, name) ->
                val item = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    setPadding(dp(8), dp(12), dp(8), dp(12))
                    background = GradientDrawable().apply {
                        setColor(CARD2)
                        cornerRadius = dp(12).toFloat()
                        setStroke(dp(1), GREEN)
                    }
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        setMargins(dp(4), 0, dp(4), 0)
                    }
                    addView(TextView(context).apply {
                        text = symbol
                        textSize = 36f
                        setTextColor(Color.WHITE)
                        gravity = Gravity.CENTER
                    })
                    addView(TextView(context).apply {
                        text = name
                        textSize = 12f
                        setTextColor(DIM)
                        gravity = Gravity.CENTER
                    })
                    setOnClickListener {
                        beep(ToneGenerator.TONE_PROP_ACK)
                        dlg.dismiss()
                        cb(code)
                    }
                }
                container.addView(item)
            }
            dlg.show()
        }

        bv = BoardView(this, g, mine, { m ->
            c?.send("M ${m.fr} ${m.fc} ${m.tr} ${m.tc} ${m.promo}")
            beep(ToneGenerator.TONE_PROP_BEEP)
            buzz()
            refresh()
        }, { isWhite, cb -> showPromotionDialog(isWhite, cb) }).apply {
            lightColor = theme[0]
            darkColor = theme[1]
            showCoords = coordShow
            showLastMove = moveHighlight
            showLegalMoves = legalShow
            pieceStyle = this@MainActivity.pieceStyle
        }

        // Start Chess Clock if enabled
        if (timeMinutes > 0) {
            timerRunnable = object : Runnable {
                override fun run() {
                    if (!inGame || done) return
                    if (g.whiteTurn) {
                        whiteSec--
                        if (whiteSec <= 0) {
                            whiteSec = 0
                            refresh()
                            endGameDialog(t("⏱️ انتهى وقت الأبيض! فاز الأسود", "⏱️ White ran out of time! Black wins"))
                            return
                        }
                    } else {
                        blackSec--
                        if (blackSec <= 0) {
                            blackSec = 0
                            refresh()
                            endGameDialog(t("⏱️ انتهى وقت الأسود! فاز الأبيض", "⏱️ Black ran out of time! White wins"))
                            return
                        }
                    }
                    val topW = isTopWhite()
                    topClock.text = formatTime(if (topW) whiteSec else blackSec)
                    botClock.text = formatTime(if (!topW) whiteSec else blackSec)
                    timerHandler.postDelayed(this, 1000)
                }
            }
            timerHandler.postDelayed(timerRunnable!!, 1000)
        }

        // Network Listener
        c?.listen({ line ->
            val p = line.split(" ")
            if (p.isEmpty()) return@listen
            ui {
                when (p[0]) {
                    "M" -> if (p.size >= 5) {
                        val promo = if (p.size >= 6 && p[5].isNotEmpty()) p[5][0] else 'Q'
                        bv.play(Move(p[1].toInt(), p[2].toInt(), p[3].toInt(), p[4].toInt(), promo), promo)
                        beep(ToneGenerator.TONE_PROP_BEEP2)
                        buzz()
                        refresh()
                    }
                    "UNDO" -> {
                        if (g.undo()) {
                            bv.resetState()
                            refresh()
                            toast(t("تم التراجع عن النقلة", "Move undone"))
                        }
                    }
                    "RESIGN" -> {
                        endGameDialog(t("🏳️ استسلم الخصم! أنت الفائز", "🏳️ Opponent resigned! You win"))
                    }
                    "RESTART" -> {
                        startGame(mine, c)
                    }
                }
            }
        }, {
            ui {
                if (inGame && !done) {
                    toast(t("انقطع الاتصال بالخصم", "Connection to opponent lost"))
                }
            }
        })

        val l = page().apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(8), dp(10), dp(8))
        }
        val mw = LinearLayout.LayoutParams.MATCH_PARENT
        val wc = LinearLayout.LayoutParams.WRAP_CONTENT
        fun lp() = LinearLayout.LayoutParams(mw, wc).apply { setMargins(0, dp(4), 0, dp(4)) }

        l.addView(historyView, lp())
        l.addView(bar(topName, topCap, topClock), lp())
        l.addView(bv, LinearLayout.LayoutParams(mw, wc))
        l.addView(bar(botName, botCap, botClock), lp())
        l.addView(st, lp())

        // Action Buttons Row
        l.addView(row(
            smallBtn(t("🏠 القائمة", "🏠 Menu"), GRAY) { menu() },
            smallBtn(t("🔄 قلب", "🔄 Flip"), GRAY) {
                manualFlipped = !manualFlipped
                bv.manualFlip = manualFlipped
                bv.invalidate()
                refresh()
            },
            smallBtn(t("↩️ تراجع", "↩️ Undo"), BLUE) {
                if (g.undo()) {
                    c?.send("UNDO")
                    bv.resetState()
                    refresh()
                } else {
                    toast(t("لا توجد نقلات للتراجع", "Nothing to undo"))
                }
            },
            smallBtn(t("🏳️ استسلام", "🏳️ Resign"), 0xFFB91C1C.toInt()) {
                AlertDialog.Builder(this)
                    .setMessage(t("هل أنت متأكد من الاستسلام؟", "Are you sure you want to resign?"))
                    .setPositiveButton(t("نعم", "Yes")) { _, _ ->
                        c?.send("RESIGN")
                        endGameDialog(t("🏳️ لقد استسلمت", "🏳️ You resigned"))
                    }
                    .setNegativeButton(t("لا", "No"), null)
                    .show()
            }
        ))

        setContentView(l)
        refresh()
    }
}

// ==================== Chess Engine (Move, History & Game) ====================
data class Move(
    val fr: Int, val fc: Int, val tr: Int, val tc: Int,
    val promo: Char = ' '
)

data class BoardSnapshot(
    val board: Array<CharArray>,
    val whiteTurn: Boolean,
    val epR: Int,
    val epC: Int,
    val castleWK: Boolean,
    val castleWQ: Boolean,
    val castleBK: Boolean,
    val castleBQ: Boolean,
    val move: Move,
    val notation: String
)

class Game {
    val b = Array(8) { CharArray(8) { '.' } }
    var whiteTurn = true
    private var epR = -1
    private var epC = -1
    private var castleWK = true
    private var castleWQ = true
    private var castleBK = true
    private var castleBQ = true
    val history = ArrayList<BoardSnapshot>()

    init {
        val back = "rnbqkbnr"
        for (c in 0..7) {
            b[0][c] = back[c]
            b[1][c] = 'p'
            b[6][c] = 'P'
            b[7][c] = back[c].uppercaseChar()
        }
    }

    fun over(): Boolean = !hasMoves(whiteTurn)

    fun undo(): Boolean {
        if (history.isEmpty()) return false
        val snap = history.removeAt(history.size - 1)
        for (r in 0..7) b[r] = snap.board[r].copyOf()
        whiteTurn = snap.whiteTurn
        epR = snap.epR
        epC = snap.epC
        castleWK = snap.castleWK
        castleWQ = snap.castleWQ
        castleBK = snap.castleBK
        castleBQ = snap.castleBQ
        return true
    }

    fun apply(m: Move, promo: Char = 'Q') {
        val boardCopy = Array(8) { b[it].copyOf() }
        val piece = b[m.fr][m.fc]
        val captured = b[m.tr][m.tc]
        val isWhite = piece.isUpperCase()
        val isPawn = piece.lowercaseChar() == 'p'

        // Build algebraic notation
        val pChar = if (isPawn) "" else piece.uppercaseChar().toString()
        val capChar = if (captured != '.' || (isPawn && m.fc != m.tc)) "x" else ""
        val destSq = "${'a' + m.tc}${8 - m.tr}"
        var note = "$pChar$capChar$destSq"

        // 1. Handle En Passant capture BEFORE moving piece
        if (isPawn && m.fc != m.tc && captured == '.') {
            b[m.fr][m.tc] = '.'
        }

        // 2. Move piece & handle Pawn Promotion
        var finalPromo = m.promo
        if (isPawn && (m.tr == 0 || m.tr == 7)) {
            if (finalPromo == ' ' || finalPromo == '.') finalPromo = promo
            if (finalPromo == ' ' || finalPromo == '.') finalPromo = 'Q'
            val p = if (isWhite) finalPromo.uppercaseChar() else finalPromo.lowercaseChar()
            b[m.tr][m.tc] = p
            note += "=${finalPromo.uppercaseChar()}"
        } else {
            b[m.tr][m.tc] = piece
        }
        b[m.fr][m.fc] = '.'

        // 3. Handle Castling Rook Movement
        if (piece.lowercaseChar() == 'k' && abs(m.fc - m.tc) == 2) {
            if (m.tc == 6) {
                b[m.tr][5] = b[m.tr][7]
                b[m.tr][7] = '.'
                note = "O-O"
            }
            if (m.tc == 2) {
                b[m.tr][3] = b[m.tr][0]
                b[m.tr][0] = '.'
                note = "O-O-O"
            }
        }

        history.add(
            BoardSnapshot(
                boardCopy, whiteTurn, epR, epC,
                castleWK, castleWQ, castleBK, castleBQ, m, note
            )
        )

        // 4. Update En Passant target square
        epR = -1
        epC = -1
        if (isPawn && abs(m.tr - m.fr) == 2) {
            epR = (m.fr + m.tr) / 2
            epC = m.fc
        }

        // 5. Update Castling Rights
        if (piece == 'K') { castleWK = false; castleWQ = false }
        if (piece == 'k') { castleBK = false; castleBQ = false }
        if ((m.fr == 7 && m.fc == 0) || (m.tr == 7 && m.tc == 0)) castleWQ = false
        if ((m.fr == 7 && m.fc == 7) || (m.tr == 7 && m.tc == 7)) castleWK = false
        if ((m.fr == 0 && m.fc == 0) || (m.tr == 0 && m.tc == 0)) castleBQ = false
        if ((m.fr == 0 && m.fc == 7) || (m.tr == 0 && m.tc == 7)) castleBK = false

        whiteTurn = !whiteTurn
    }

    fun legal(r: Int, c: Int): List<Move> {
        val p = b[r][c]
        if (p == '.' || p.isUpperCase() != whiteTurn) return emptyList()
        val res = ArrayList<Move>()
        for (tr in 0..7) for (tc in 0..7) {
            val target = b[tr][tc]
            if (target != '.' && target.isUpperCase() == p.isUpperCase()) continue
            if (isValidMove(r, c, tr, tc, p)) {
                val saveTarget = b[tr][tc]
                var saveEp = '.'
                if (p.lowercaseChar() == 'p' && c != tc && saveTarget == '.') {
                    saveEp = b[r][tc]
                    b[r][tc] = '.'
                }
                b[tr][tc] = p
                b[r][c] = '.'

                if (!inCheck(whiteTurn)) {
                    res.add(Move(r, c, tr, tc))
                }

                b[r][c] = p
                b[tr][tc] = saveTarget
                if (saveEp != '.') b[r][tc] = saveEp
            }
        }
        return res
    }

    private fun isValidMove(r: Int, c: Int, tr: Int, tc: Int, p: Char, checkAttacksOnly: Boolean = false): Boolean {
        if (r == tr && c == tc) return false
        val dr = tr - r
        val dc = tc - c
        val absDr = abs(dr)
        val absDc = abs(dc)
        val target = b[tr][tc]
        val isWhite = p.isUpperCase()
        val type = p.lowercaseChar()

        when (type) {
            'p' -> {
                val dir = if (isWhite) -1 else 1
                val startRow = if (isWhite) 6 else 1
                if (!checkAttacksOnly && dc == 0 && target == '.') {
                    if (dr == dir) return true
                    if (r == startRow && dr == 2 * dir && b[r + dir][c] == '.') return true
                }
                if (absDc == 1 && dr == dir) {
                    if (checkAttacksOnly) return true
                    if (target != '.' && target.isUpperCase() != isWhite) return true
                    if (tr == epR && tc == epC) return true
                }
                return false
            }
            'n' -> return (absDr == 2 && absDc == 1) || (absDr == 1 && absDc == 2)
            'b' -> return absDr == absDc && isClear(r, c, tr, tc)
            'r' -> return (dr == 0 || dc == 0) && isClear(r, c, tr, tc)
            'q' -> return (dr == 0 || dc == 0 || absDr == absDc) && isClear(r, c, tr, tc)
            'k' -> {
                if (absDr <= 1 && absDc <= 1) return true
                if (!checkAttacksOnly && dr == 0 && absDc == 2 && !inCheck(isWhite)) {
                    if (isWhite && r == 7) {
                        if (dc == 2 && castleWK && b[7][5] == '.' && b[7][6] == '.' &&
                            !isSquareAttacked(7, 5, false) && !isSquareAttacked(7, 6, false)) return true
                        if (dc == -2 && castleWQ && b[7][3] == '.' && b[7][2] == '.' && b[7][1] == '.' &&
                            !isSquareAttacked(7, 3, false) && !isSquareAttacked(7, 2, false)) return true
                    } else if (!isWhite && r == 0) {
                        if (dc == 2 && castleBK && b[0][5] == '.' && b[0][6] == '.' &&
                            !isSquareAttacked(0, 5, true) && !isSquareAttacked(0, 6, true)) return true
                        if (dc == -2 && castleBQ && b[0][3] == '.' && b[0][2] == '.' && b[0][1] == '.' &&
                            !isSquareAttacked(0, 3, true) && !isSquareAttacked(0, 2, true)) return true
                    }
                }
                return false
            }
        }
        return false
    }

    private fun isClear(r1: Int, c1: Int, r2: Int, c2: Int): Boolean {
        val dr = Integer.signum(r2 - r1)
        val dc = Integer.signum(c2 - c1)
        var r = r1 + dr
        var c = c1 + dc
        while (r != r2 || c != c2) {
            if (b[r][c] != '.') return false
            r += dr
            c += dc
        }
        return true
    }

    private fun isSquareAttacked(sqR: Int, sqC: Int, byWhite: Boolean): Boolean {
        for (r in 0..7) for (c in 0..7) {
            val p = b[r][c]
            if (p != '.' && p.isUpperCase() == byWhite) {
                if (isValidMove(r, c, sqR, sqC, p, checkAttacksOnly = true)) return true
            }
        }
        return false
    }

    fun inCheck(white: Boolean): Boolean {
        var kr = -1
        var kc = -1
        val k = if (white) 'K' else 'k'
        for (r in 0..7) for (c in 0..7) if (b[r][c] == k) {
            kr = r
            kc = c
        }
        if (kr == -1) return false
        return isSquareAttacked(kr, kc, !white)
    }

    fun hasMoves(white: Boolean): Boolean {
        for (r in 0..7) for (c in 0..7) {
            val p = b[r][c]
            if (p != '.' && p.isUpperCase() == white) {
                if (legal(r, c).isNotEmpty()) return true
            }
        }
        return false
    }
}
