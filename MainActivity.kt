package com.chess.lan

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.bluetooth.BluetoothAdapter
import android.content.Context
import android.content.SharedPreferences
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import android.text.InputType
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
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

// ==================== Connection ====================
class Conn(private val sock: Closeable, inp: InputStream, out: OutputStream) {
    private val w = out.bufferedWriter()
    private val r = inp.bufferedReader()
    private val ex = Executors.newSingleThreadExecutor()
    @Volatile var alive = true
    fun send(s: String) { ex.execute { try { w.write(s + "\n"); w.flush() } catch (_: Exception) { alive = false } } }
    fun listen(on: (String) -> Unit, end: () -> Unit) {
        Thread { try { r.forEachLine { if (it.isNotBlank()) on(it) } } catch (_: Exception) {}; alive = false; end() }.start()
    }
    fun close() { alive = false; try { sock.close() } catch (_: Exception) {}; ex.shutdown() }
}

// ==================== Board View ====================
class BoardView(
    ctx: Context,
    private val g: Game,
    private val mine: Boolean?,
    private val onUserMove: (Move) -> Unit,
    private val onPromotion: (Int, Int, (Char) -> Unit) -> Unit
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
    private val flip get() = mine == false

    // Theme colors
    var lightColor = 0xFFF0D9B5.toInt()
    var darkColor = 0xFFB58863.toInt()
    var showCoords = true
    var showLastMove = true
    var showLegalMoves = true
    var pieceStyle = 0 

    private val light get() = lightColor
    private val dark get() = darkColor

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
        wShader = LinearGradient(0f, s * 0.1f, 0f, s * 0.85f, 0xFFFFFFFF.toInt(), 0xFFD0D0D0.toInt(), Shader.TileMode.CLAMP)
        bShader = LinearGradient(0f, s * 0.1f, 0f, s * 0.85f, 0xFF5E5E5E.toInt(), 0xFF141414.toInt(), Shader.TileMode.CLAMP)
    }

    fun play(m: Move, promo: Char = 'Q') {
        aPiece = g.b[m.fr][m.fc]; aMove = m
        val wasPawn = aPiece.lowercaseChar() == 'p'
        g.apply(m, promo)
        last = m; sel = null; targets = listOf()
        val isPromo = wasPawn && (m.tr == 0 || m.tr == 7)
        ValueAnimator.ofFloat(0f, 1f).apply {
            duration = if (isPromo) 320 else 200
            interpolator = DecelerateInterpolator()
            addUpdateListener { aT = it.animatedValue as Float; invalidate() }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(a: Animator) { aMove = null; invalidate() }
            })
        }.start()
    }

    private fun drawPiece(c: Canvas, ch: Char, x: Float, y: Float, s: Float) {
        val t = glyph(ch); val white = ch.isUpperCase()
        c.save(); c.translate(x, y)
        p.textAlign = Paint.Align.CENTER; p.textSize = s * 0.82f
        p.style = Paint.Style.FILL; p.shader = null; p.color = 0x66000000
        c.drawText(t, s / 2 + s * 0.025f, s * 0.78f + s * 0.03f, p)
        p.shader = if (white) wShader else bShader; p.color = Color.WHITE
        c.drawText(t, s / 2, s * 0.78f, p)
        p.shader = null; p.style = Paint.Style.STROKE; p.strokeWidth = s * 0.035f
        p.color = if (white) 0xFF3A2A1A.toInt() else 0xFF9E9E9E.toInt()
        c.drawText(t, s / 2, s * 0.78f, p)
        p.style = Paint.Style.FILL
        c.restore()
    }

    override fun onDraw(c: Canvas) {
        val s = width / 8f
        c.save()
        c.clipPath(Path().apply { addRoundRect(RectF(0f, 0f, width.toFloat(), width.toFloat()), s * 0.14f, s * 0.14f, Path.Direction.CW) })
        val side = g.whiteTurn
        val chk = g.inCheck(side)
        val am = aMove
        val lm = last
        for (vr in 0..7) for (vc in 0..7) {
            val r = if (flip) 7 - vr else vr
            val cc = if (flip) 7 - vc else vc
            val x = vc * s; val y = vr * s
            val ch = g.b[r][cc]
            val lightSq = (r + cc) % 2 == 0
            p.style = Paint.Style.FILL; p.shader = null
            p.color = if (lightSq) light else dark
            c.drawRect(x, y, x + s, y + s, p)

            if (showLastMove && ((lm != null && ((lm.fr == r && lm.fc == cc) || (lm.tr == r && lm.tc == cc))) || sel == Pair(r, cc))) {
                p.color = 0x88F6F669; c.drawRect(x, y, x + s, y + s, p)
            }
            if (chk && ch == (if (side) 'K' else 'k')) {
                p.shader = RadialGradient(x + s / 2, y + s / 2, s * 0.62f, 0xFFFF3B3B.toInt(), 0x00FF3B3B, Shader.TileMode.CLAMP)
                c.drawRect(x, y, x + s, y + s, p); p.shader = null
            }
            if (showCoords) {
                p.textSize = s * 0.2f; p.color = if (lightSq) dark else light
                if (vc == 0) { p.textAlign = Paint.Align.LEFT; c.drawText("${8 - r}", x + s * 0.06f, y + s * 0.22f, p) }
                if (vr == 7) { p.textAlign = Paint.Align.RIGHT; c.drawText(('a' + cc).toString(), x + s * 0.94f, y + s * 0.94f, p) }
            }
            if (ch != '.' && !(am != null && am.tr == r && am.tc == cc)) drawPiece(c, ch, x, y, s)
            if (showLegalMoves && targets.any { it.tr == r && it.tc == cc }) {
                if (ch != '.') {
                    p.style = Paint.Style.STROKE; p.strokeWidth = s * 0.08f; p.color = 0x55000000
                    c.drawCircle(x + s / 2, y + s / 2, s * 0.44f, p); p.style = Paint.Style.FILL
                } else { p.color = 0x44000000; c.drawCircle(x + s / 2, y + s / 2, s * 0.16f, p) }
            }
        }
        if (am != null) {
            val fvr = if (flip) 7 - am.fr else am.fr; val fvc = if (flip) 7 - am.fc else am.fc
            val tvr = if (flip) 7 - am.tr else am.tr; val tvc = if (flip) 7 - am.tc else am.tc
            drawPiece(c, aPiece, (fvc + (tvc - fvc) * aT) * s, (fvr + (tvr - fvr) * aT) * s, s)
        }
        c.restore()
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.action != MotionEvent.ACTION_DOWN) return true
        if (g.over() || (mine != null && mine != g.whiteTurn)) return true
        val s = width / 8f
        val vr = (e.y / s).toInt().coerceIn(0, 7); val vc = (e.x / s).toInt().coerceIn(0, 7)
        val r = if (flip) 7 - vr else vr; val c = if (flip) 7 - vc else vc
        val m = targets.firstOrNull { it.tr == r && it.tc == c }
        val ch = g.b[r][c]
        if (m != null) {
            performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            val isPromo = g.b[m.fr][m.fc].lowercaseChar() == 'p' && (m.tr == 0 || m.tr == 7)
            if (isPromo) {
                onPromotion(r, c) { promo ->
                    play(m, promo)
                    onUserMove(Move(m.fr, m.fc, m.tr, m.tc, promo))
                }
            } else {
                play(m)
                onUserMove(m)
            }
        } else if (ch != '.' && ch.isUpperCase() == g.whiteTurn) {
            performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            sel = Pair(r, c); targets = g.legal(r, c)
        } else { sel = null; targets = listOf() }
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
    private var pieceStyle = 0

    private val themes = arrayOf(
        intArrayOf(0xFFF0D9B5.toInt(), 0xFFB58863.toInt(), 0xFF81B64C.toInt()),
        intArrayOf(0xFFDEE3E6.toInt(), 0xFF8CA2AD.toInt(), 0xFF5D8AA8.toInt()),
        intArrayOf(0xFFEDEED1.toInt(), 0xFF779556.toInt(), 0xFF4A6B2A.toInt()),
        intArrayOf(0xFFE8E8E8.toInt(), 0xFF4A4A4A.toInt(), 0xFF81B64C.toInt()),
        intArrayOf(0xFFF7ECDD.toInt(), 0xFFC7A17A.toInt(), 0xFFB58863.toInt())
    )

    private val BG = 0xFF161512.toInt()
    private val CARD = 0xFF262421.toInt()
    private val CARD2 = 0xFF2E2C28.toInt()
    private val GREEN = 0xFF81B64C.toInt()
    private val GRAY = 0xFF3C3A37.toInt()
    private val DIM = 0xFF9E9E9E.toInt()

    private var toneGen: ToneGenerator? = null

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        prefs = getSharedPreferences("chess_prefs", MODE_PRIVATE)
        loadPrefs()
        window.statusBarColor = BG; window.navigationBarColor = BG
        if (Build.VERSION.SDK_INT >= 31) requestPermissions(arrayOf("android.permission.BLUETOOTH_CONNECT"), 1)
        toneGen = try { ToneGenerator(AudioManager.STREAM_MUSIC, 40) } catch (_: Exception) { null }
        menu()
    }

    private fun loadPrefs() {
        soundEnabled = prefs.getBoolean("sound", true)
        hapticEnabled = prefs.getBoolean("haptic", true)
        moveHighlight = prefs.getBoolean("highlight", true)
        coordShow = prefs.getBoolean("coords", true)
        legalShow = prefs.getBoolean("legal", true)
        boardTheme = prefs.getInt("theme", 0)
        pieceStyle = prefs.getInt("pieceStyle", 0)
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
        }.apply()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() { if (inGame || conn != null || closer != null) menu() else super.onBackPressed() }

    override fun onDestroy() { super.onDestroy(); toneGen?.release() }

    private fun ui(f: () -> Unit) = runOnUiThread(f)
    private fun toast(x: String) = Toast.makeText(this, x, Toast.LENGTH_SHORT).show()
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun stop() { closer?.invoke(); closer = null; conn?.close(); conn = null; inGame = false }

    private fun beep(freq: Int = ToneGenerator.TONE_PROP_BEEP) {
        if (soundEnabled) try { toneGen?.startTone(freq, 60) } catch (_: Exception) {}
    }
    private fun buzz() {
        if (hapticEnabled) try {
            val v = getSystemService(VIBRATOR_SERVICE) as Vibrator
            if (Build.VERSION.SDK_INT >= 26) v.vibrate(VibrationEffect.createOneShot(30, VibrationEffect.DEFAULT_AMPLITUDE))
            else @Suppress("DEPRECATION") v.vibrate(30)
        } catch (_: Exception) {}
    }

    private fun label(s: String, size: Float, color: Int = Color.WHITE, bold: Boolean = false) = TextView(this).apply {
        text = s; textSize = size; setTextColor(color); gravity = Gravity.CENTER
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    private fun btn(txt: String, color: Int = GRAY, f: () -> Unit) = Button(this).apply {
        text = txt; setTextColor(Color.WHITE); textSize = 15f; setAllCaps(false); typeface = Typeface.DEFAULT_BOLD
        background = GradientDrawable().apply { setColor(color); cornerRadius = dp(14).toFloat() }
        stateListAnimator = null
        setOnClickListener { beep(); f() }
        layoutParams = LinearLayout.LayoutParams(0, dp(54), 1f).apply { setMargins(dp(4), dp(6), dp(4), dp(6)) }
    }

    private fun smallBtn(txt: String, color: Int = GRAY, f: () -> Unit) = Button(this).apply {
        text = txt; setTextColor(Color.WHITE); textSize = 13f; setAllCaps(false)
        background = GradientDrawable().apply { setColor(color); cornerRadius = dp(10).toFloat() }
        stateListAnimator = null
        setOnClickListener { beep(); f() }
        layoutParams = LinearLayout.LayoutParams(0, dp(44), 1f).apply { setMargins(dp(4), dp(4), dp(4), dp(4)) }
    }

    private fun row(vararg v: View) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        v.forEach { addView(it) }
    }

    private fun page() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; setBackgroundColor(BG); setPadding(dp(16), dp(16), dp(16), dp(16))
    }

    private fun ips() = try {
        NetworkInterface.getNetworkInterfaces().toList().flatMap { it.inetAddresses.toList() }
            .filter { it is Inet4Address && !it.isLoopbackAddress }.joinToString("\n") { it.hostAddress ?: "" }
    } catch (e: Exception) { "?" }

    private fun logo(sz: Float = 80f): View = label("\u265E\uFE0E", sz, GREEN)

    // ==================== Menu ====================
    private fun menu() {
        stop()
        val l = page().apply { gravity = Gravity.CENTER }
        l.addView(logo(90f))
        l.addView(label(t("الشطرنج", "Chess LAN"), 36f, Color.WHITE, true))
        l.addView(label(t("العب مع أصدقائك عبر Wi-Fi أو بلوتوث", "Play with friends over Wi-Fi or Bluetooth"), 14f, DIM).apply { setPadding(0, dp(4), 0, dp(28)) })

        l.addView(row(btn(t("لعب محلي", "Local Play"), GREEN) { startGame(null, null) }))
        l.addView(row(btn(t("إعدادات", "Settings")) { settings() }, btn(t("حول", "About")) { about() }))

        l.addView(label("Wi-Fi / " + t("هوتسبوت", "Hotspot"), 13f, DIM).apply { setPadding(0, dp(22), 0, dp(6)) })
        l.addView(row(btn(t("استضافة", "Host")) { hostWifi() }, btn(t("انضمام", "Join")) { joinWifi() }))

        l.addView(label(t("بلوتوث", "Bluetooth"), 13f, DIM).apply { setPadding(0, dp(14), 0, dp(6)) })
        l.addView(row(btn(t("استضافة", "Host")) { hostBt() }, btn(t("انضمام", "Join")) { joinBt() }))
        setContentView(l)
    }

    private fun about() {
        val l = page().apply { gravity = Gravity.CENTER }
        l.addView(logo(80f))
        l.addView(label(t("الشطرنج LAN", "Chess LAN"), 28f, Color.WHITE, true).apply { setPadding(0, dp(8), 0, dp(8)) })
        l.addView(label(t("نسخة محسّنة", "Enhanced Edition") + " v3.0", 15f, GREEN))
        l.addView(label(t(
            "لعبة شطرنج كاملة مع دعم:\n• اللعب المحلي\n• Wi-Fi وهوتسبوت\n• بلوتوث\n• ترقية البيادق\n• ثيمات وأشكال متعددة\n• إعدادات صوت واهتزاز",
            "Full chess game with:\n• Local play\n• Wi-Fi & Hotspot\n• Bluetooth\n• Pawn promotion\n• Multiple themes & styles\n• Sound & haptic settings"
        ), 13f, DIM).apply { setPadding(dp(20), dp(20), dp(20), dp(20)) })
        l.addView(row(btn(t("رجوع", "Back"), GREEN) { menu() }))
        setContentView(l)
    }

    private fun settings() {
        val l = page()
        l.addView(label(t("الإعدادات", "Settings"), 24f, Color.WHITE, true).apply { setPadding(0, dp(8), 0, dp(16)) })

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
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { setMargins(0, dp(5), 0, dp(5)) }
                addView(TextView(context).apply { text = title; setTextColor(Color.WHITE); textSize = 15f }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                addView(sw)
            }
        }

        l.addView(toggle(t("الصوت", "Sound"), soundEnabled) { soundEnabled = it })
        l.addView(toggle(t("الاهتزاز", "Haptic feedback"), hapticEnabled) { hapticEnabled = it })
        l.addView(toggle(t("إبراز آخر نقلة", "Highlight last move"), moveHighlight) { moveHighlight = it })
        l.addView(toggle(t("إظهار الإحداثيات", "Show coordinates"), coordShow) { coordShow = it })
        l.addView(toggle(t("إظهار النقلات المتاحة", "Show legal moves"), legalShow) { legalShow = it })

        l.addView(label(t("لون الرقعة", "Board theme"), 15f, DIM).apply { setPadding(0, dp(16), 0, dp(6)) })
        val themeRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        themes.forEachIndexed { i, th ->
            val sw = View(this).apply {
                background = GradientDrawable().apply {
                    colors = intArrayOf(th[0], th[1])
                    orientation = GradientDrawable.Orientation.TL_BR
                    cornerRadius = dp(10).toFloat()
                    setStroke(if (i == boardTheme) dp(3) else dp(1), if (i == boardTheme) GREEN else Color.GRAY)
                }
                layoutParams = LinearLayout.LayoutParams(0, dp(54), 1f).apply { setMargins(dp(4), dp(4), dp(4), dp(4)) }
                setOnClickListener { boardTheme = i; savePrefs(); settings() }
            }
            themeRow.addView(sw)
        }
        l.addView(themeRow)

        l.addView(label(t("حجم القطع", "Piece style"), 15f, DIM).apply { setPadding(0, dp(16), 0, dp(6)) })
        l.addView(row(
            smallBtn(t("كلاسيكي", "Classic"), if (pieceStyle == 0) GREEN else GRAY) { pieceStyle = 0; savePrefs(); settings() },
            smallBtn(t("عريض", "Bold"), if (pieceStyle == 1) GREEN else GRAY) { pieceStyle = 1; savePrefs(); settings() }
        ))

        l.addView(row(btn(t("رجوع", "Back"), GREEN) { menu() }))
        setContentView(ScrollView(this).apply { setBackgroundColor(BG); addView(l) })
    }

    // ==================== Connection helpers ====================
    private fun waitScreen(x: String) {
        val l = page().apply { gravity = Gravity.CENTER }
        l.addView(ProgressBar(this))
        l.addView(label(x, 15f).apply { setPadding(dp(16), dp(24), dp(16), dp(32)) })
        l.addView(row(btn(t("إلغاء", "Cancel")) { menu() }))
        setContentView(l)
    }

    private fun connected(c: Conn, white: Boolean) = ui { conn = c; startGame(white, c) }

    private fun hostWifi() {
        waitScreen(t("بانتظار صديقك...\n\nعنوان IP الخاص بك:\n${ips()}\n\nيجب أن يكون الجهازان على نفس شبكة Wi-Fi أو هوتسبوت أحدهما.",
            "Waiting for your friend...\n\nYour IP:\n${ips()}\n\nBoth phones must be on the same Wi-Fi, or one phone's hotspot."))
        Thread {
            try {
                val ss = ServerSocket().apply { reuseAddress = true; bind(InetSocketAddress(5555)) }
                closer = { ss.close() }
                val s = ss.accept(); ss.close()
                connected(Conn(s, s.getInputStream(), s.getOutputStream()), true)
            } catch (_: Exception) {}
        }.start()
    }

    private fun joinWifi() {
        val et = EditText(this).apply { hint = "192.168.1.5"; inputType = InputType.TYPE_CLASS_TEXT; setPadding(dp(12), dp(8), dp(12), dp(8)) }
        AlertDialog.Builder(this).setTitle(t("عنوان IP للمضيف", "Host IP address")).setView(et)
            .setPositiveButton(t("اتصال", "Connect")) { _, _ ->
                val ip = et.text.toString().trim()
                if (ip.isBlank()) { toast(t("أدخل عنواناً", "Enter an address")); return@setPositiveButton }
                waitScreen(t("جاري الاتصال بـ $ip ...", "Connecting to $ip ..."))
                Thread {
                    try {
                        val s = Socket(); closer = { s.close() }
                        s.connect(InetSocketAddress(ip, 5555), 8000)
                        connected(Conn(s, s.getInputStream(), s.getOutputStream()), false)
                    } catch (e: Exception) { ui { toast(t("فشل الاتصال", "Connection failed")); menu() } }
                }.start()
            }.setNegativeButton(t("إلغاء", "Cancel"), null).show()
    }

    @SuppressLint("MissingPermission")
    private fun hostBt() {
        @Suppress("DEPRECATION") val ad = BluetoothAdapter.getDefaultAdapter()
        if (ad == null || !ad.isEnabled) { toast(t("شغّل البلوتوث", "Turn Bluetooth on")); return }
        waitScreen(t("بانتظار صديقك عبر البلوتوث...\n\nاقرن الجهازين أولاً من إعدادات البلوتوث.",
            "Waiting for your friend via Bluetooth...\n\nPair both phones first in Bluetooth settings."))
        Thread {
            try {
                val ss = ad.listenUsingRfcommWithServiceRecord("ChessLAN", uid)
                closer = { ss.close() }
                val s = ss.accept(); ss.close()
                connected(Conn(s, s.inputStream, s.outputStream), true)
            } catch (_: Exception) {}
        }.start()
    }

    @SuppressLint("MissingPermission")
    private fun joinBt() {
        @Suppress("DEPRECATION") val ad = BluetoothAdapter.getDefaultAdapter()
        if (ad == null || !ad.isEnabled) { toast(t("شغّل البلوتوث", "Turn Bluetooth on")); return }
        val devs = try { ad.bondedDevices.toList() } catch (e: SecurityException) { toast(t("اسمح بصلاحية البلوتوث", "Allow Bluetooth permission")); return }
        if (devs.isEmpty()) { toast(t("اقرن هاتف صديقك أولاً", "Pair your friend's phone first")); return }
        AlertDialog.Builder(this).setTitle(t("اختر هاتف المضيف", "Choose host phone"))
            .setItems(devs.map { it.name ?: it.address }.toTypedArray()) { _, i ->
                waitScreen(t("جاري الاتصال...", "Connecting..."))
                Thread {
                    try {
                        ad.cancelDiscovery()
                        val s = devs[i].createRfcommSocketToServiceRecord(uid)
                        closer = { s.close() }
                        s.connect()
                        connected(Conn(s, s.inputStream, s.outputStream), false)
                    } catch (e: Exception) { ui { toast(t("فشل الاتصال", "Connection failed")); menu() } }
                }.start()
            }.show()
    }

    // ==================== Game ====================
    private fun startGame(mine: Boolean?, c: Conn?) {
        inGame = true
        val g = Game()
        val topWhite = mine == false
        val theme = themes[boardTheme.coerceIn(0, themes.size - 1)]

        fun nm(white: Boolean) = when {
            mine == null -> if (white) t("الأبيض", "White") else t("الأسود", "Black")
            mine == white -> t("أنت", "You")
            else -> t("الخصم", "Opponent")
        }
        fun missing(white: Boolean): String {
            val order = "qrbnp"; val exp = intArrayOf(1, 2, 2, 2, 8)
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

        val topName = label("", 15f).apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL }
        val topCap = label("", 18f, 0xFFBDBDBD.toInt()).apply { textSize = 16f }
        val botName = label("", 15f).apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL }
        val botCap = label("", 18f, 0xFFBDBDBD.toInt()).apply { textSize = 16f }
        val st = label("", 16f, Color.WHITE, true).apply {
            setPadding(dp(14), dp(10), dp(14), dp(10))
            background = GradientDrawable().apply { setColor(CARD); cornerRadius = dp(12).toFloat() }
        }

        fun bar(n: TextView, cap: TextView) = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = GradientDrawable().apply { setColor(CARD2); cornerRadius = dp(12).toFloat() }
            addView(n, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(cap)
        }

        var done = false
        lateinit var bv: BoardView

        fun refresh() {
            val side = g.whiteTurn; val chk = g.inCheck(side); val any = g.hasMoves(side)
            st.text = when {
                !any && chk -> t("كش مات! فاز ${if (side) "الأسود" else "الأبيض"}", "Checkmate! ${if (side) "Black" else "White"} wins")
                !any -> t("تعادل بالجمود", "Stalemate - draw")
                else -> (if (mine == null) (if (side) t("دور الأبيض", "White to move") else t("دور الأسود", "Black to move"))
                    else if (mine == side) t("دورك", "Your turn") else t("دور الخصم", "Opponent's turn")) + (if (chk) t(" - كش!", " - Check!") else "")
            }
            topName.text = (if (side == topWhite) "● " else "") + nm(topWhite)
            topName.setTextColor(if (side == topWhite) Color.WHITE else DIM)
            botName.text = (if (side != topWhite) "● " else "") + nm(!topWhite)
            botName.setTextColor(if (side != topWhite) Color.WHITE else DIM)
            topCap.text = missing(!topWhite); botCap.text = missing(topWhite)
            bv.invalidate()
            if (!any && !done) {
                done = true
                beep(if (chk) ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD else ToneGenerator.TONE_PROP_ACK)
                AlertDialog.Builder(this).setMessage(st.text)
                    .setPositiveButton(t("لعبة جديدة", "New game")) { _, _ -> startGame(mine, c) }
                    .setNegativeButton(t("القائمة", "Menu")) { _, _ -> menu() }.show()
            }
        }

        fun showPromotion(r: Int, col: Int, cb: (Char) -> Unit) {
            val opts = arrayOf(
                "\u265B\uFE0E" to 'Q', "\u265C\uFE0E" to 'R',
                "\u265D\uFE0E" to 'B', "\u265E\uFE0E" to 'N'
            )
            val names = arrayOf(t("ملكة", "Queen"), t("رخ", "Rook"), t("فيل", "Bishop"), t("حصان", "Knight"))
            AlertDialog.Builder(this)
                .setTitle(t("ترقية البيدق", "Promote pawn"))
                .setItems(opts.mapIndexed { i, (gch, _) -> "${names[i]}  $gch" }.toTypedArray()) { _, i ->
                    beep(ToneGenerator.TONE_PROP_ACK); cb(opts[i].second)
                }.setCancelable(false).show()
        }

        bv = BoardView(this, g, mine, { m ->
            c?.send("M ${m.fr} ${m.fc} ${m.tr} ${m.tc} ${m.promo}")
            beep(ToneGenerator.TONE_PROP_BEEP)
            buzz()
            refresh()
        }, { r, col, cb -> showPromotion(r, col, cb) }).apply {
            lightColor = theme[0]; darkColor = theme[1]
            showCoords = coordShow; showLastMove = moveHighlight; showLegalMoves = legalShow
            pieceStyle = this@MainActivity.pieceStyle
        }

        c?.listen({ line ->
            val p = line.split(" ")
            if (p.isNotEmpty() && p[0] == "M" && p.size >= 5) {
                ui {
                    val promo = if (p.size >= 6 && p[5].isNotEmpty()) p[5][0] else 'Q'
                    bv.play(Move(p[1].toInt(), p[2].toInt(), p[3].toInt(), p[4].toInt(), promo), promo)
                    beep(ToneGenerator.TONE_PROP_BEEP2)
                    refresh()
                }
            }
        }, { ui { if (inGame) toast(t("انقطع الاتصال", "Connection lost")) } })

        val l = page().apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8), dp(8), dp(8), dp(8)) }
        val mw = LinearLayout.LayoutParams.MATCH_PARENT; val wc = LinearLayout.LayoutParams.WRAP_CONTENT
        fun lp() = LinearLayout.LayoutParams(mw, wc).apply { setMargins(0, dp(5), 0, dp(5)) }
        l.addView(bar(topName, topCap), lp())
        l.addView(bv, LinearLayout.LayoutParams(mw, wc))
        l.addView(bar(botName, botCap), lp())
        l.addView(st, lp())
        l.addView(row(
            btn(t("القائمة", "Menu")) { menu() },
            btn(t("تراجع", "Flip")) { bv.invalidate(); toast(t("تم قلب الرقعة", "Board flipped")) }
        ))
        setContentView(l)
        refresh()
    }
}

// ==================== Chess Engine (Move & Game) ====================
// تم دمج هذه الكلاسات هنا لضمان نجاح البناء في ملف واحد
data class Move(
    val fr: Int, val fc: Int, val tr: Int, val tc: Int,
    val promo: Char = ' '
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

    init {
        val back = "rnbqkbnr"
        for (c in 0..7) {
            b[0][c] = back[c]
            b[1][c] = 'p'
            b[6][c] = 'P'
            b[7][c] = back[c].uppercaseChar()
        }
    }

    fun over(): Boolean {
        val side = whiteTurn
        return (!hasMoves(side) && inCheck(side)) || !hasMoves(side)
    }

    fun apply(m: Move, promo: Char = 'Q') {
        val piece = b[m.fr][m.fc]
        val isWhite = piece.isUpperCase()
        val isPawn = piece.lowercaseChar() == 'p'

        var finalPromo = m.promo
        if (isPawn && (m.tr == 0 || m.tr == 7)) {
            if (finalPromo == ' ' || finalPromo == '.') finalPromo = promo
            if (finalPromo == ' ' || finalPromo == '.') finalPromo = 'Q'
            val p = if (isWhite) finalPromo.uppercaseChar() else finalPromo.lowercaseChar()
            b[m.tr][m.tc] = p
        } else {
            b[m.tr][m.tc] = piece
        }
        b[m.fr][m.fc] = '.'

        if (piece.lowercaseChar() == 'k' && Math.abs(m.fc - m.tc) == 2) {
            if (m.tc == 6) { b[m.tr][5] = b[m.tr][7]; b[m.tr][7] = '.' }
            if (m.tc == 2) { b[m.tr][3] = b[m.tr][0]; b[m.tr][0] = '.' }
        }

        if (isPawn && m.fc != m.tc && b[m.tr][m.tc] == '.') {
            b[m.fr][m.tc] = '.'
        }

        epR = -1; epC = -1
        if (isPawn && Math.abs(m.tr - m.fr) == 2) {
            epR = (m.fr + m.tr) / 2
            epC = m.fc
        }

        if (piece == 'K') { castleWK = false; castleWQ = false }
        if (piece == 'k') { castleBK = false; castleBQ = false }
        if (m.fr == 7 && m.fc == 0) castleWQ = false
        if (m.fr == 7 && m.fc == 7) castleWK = false
        if (m.tr == 7 && m.tc == 0) castleWQ = false
        if (m.tr == 7 && m.tc == 7) castleWK = false
        if (m.fr == 0 && m.fc == 0) castleBQ = false
        if (m.fr == 0 && m.fc == 7) castleBK = false
        if (m.tr == 0 && m.tc == 0) castleBQ = false
        if (m.tr == 0 && m.tc == 7) castleBK = false

        whiteTurn = !whiteTurn
    }

    fun legal(r: Int, c: Int): List<Move> {
        val p = b[r][c]
        if (p == '.') return emptyList()
        if (p.isUpperCase() != whiteTurn) return emptyList()
        val res = ArrayList<Move>()
        for (tr in 0..7) for (tc in 0..7) {
            val target = b[tr][tc]
            if (target != '.' && target.isUpperCase() == p.isUpperCase()) continue
            if (isValidMove(r, c, tr, tc, p)) {
                val save = b[tr][tc]
                b[tr][tc] = p; b[r][c] = '.'
                if (!inCheck(whiteTurn)) res.add(Move(r, c, tr, tc))
                b[r][c] = p; b[tr][tc] = save
            }
        }
        return res
    }

    private fun isValidMove(r: Int, c: Int, tr: Int, tc: Int, p: Char): Boolean {
        if (r == tr && c == tc) return false
        val dr = tr - r; val dc = tc - c
        val absDr = Math.abs(dr); val absDc = Math.abs(dc)
        val target = b[tr][tc]
        val isWhite = p.isUpperCase()
        val type = p.lowercaseChar()

        when (type) {
            'p' -> {
                val dir = if (isWhite) -1 else 1
                val startRow = if (isWhite) 6 else 1
                if (dc == 0 && target == '.') {
                    if (dr == dir) return true
                    if (r == startRow && dr == 2 * dir && b[r + dir][c] == '.') return true
                }
                if (absDc == 1 && dr == dir) {
                    if (target != '.' && target.isUpperCase() != isWhite) return true
                    if (tr == epR && tc == epC) return true
                }
                return false
            }
            'n' -> return (absDr == 2 && absDc == 1) || (absDr == 1 && absDc == 2)
            'b' -> {
                if (absDr != absDc) return false
                return isClear(r, c, tr, tc)
            }
            'r' -> {
                if (dr != 0 && dc != 0) return false
                return isClear(r, c, tr, tc)
            }
            'q' -> {
                if (dr != 0 && dc != 0 && absDr != absDc) return false
                return isClear(r, c, tr, tc)
            }
            'k' -> {
                if (absDr <= 1 && absDc <= 1) return true
                if (dr == 0 && absDc == 2) {
                    if (isWhite && r == 7) {
                        if (dc == 2 && castleWK && b[7][5] == '.' && b[7][6] == '.') return true
                        if (dc == -2 && castleWQ && b[7][3] == '.' && b[7][2] == '.' && b[7][1] == '.') return true
                    } else if (!isWhite && r == 0) {
                        if (dc == 2 && castleBK && b[0][5] == '.' && b[0][6] == '.') return true
                        if (dc == -2 && castleBQ && b[0][3] == '.' && b[0][2] == '.' && b[0][1] == '.') return true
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
        var r = r1 + dr; var c = c1 + dc
        while (r != r2 || c != c2) {
            if (b[r][c] != '.') return false
            r += dr; c += dc
        }
        return true
    }

    fun inCheck(white: Boolean): Boolean {
        var kr = -1; var kc = -1
        val k = if (white) 'K' else 'k'
        for (r in 0..7) for (c in 0..7) if (b[r][c] == k) { kr = r; kc = c }
        if (kr == -1) return false
        for (r in 0..7) for (c in 0..7) {
            val p = b[r][c]
            if (p != '.' && p.isUpperCase() != white) {
                if (isValidMove(r, c, kr, kc, p)) return true
            }
        }
        return false
    }

    fun hasMoves(white: Boolean): Boolean {
        for (r in 0..7) for (c in 0..7) {
            val p = b[r][c]
            if (p != '.' && p.isUpperCase() == white) {
                for (tr in 0..7) for (tc in 0..7) {
                    if (isValidMove(r, c, tr, tc, p)) {
                        val save = b[tr][tc]
                        val saveFr = b[r][c]
                        b[tr][tc] = p; b[r][c] = '.'
                        val ok = !inCheck(white)
                        b[r][c] = saveFr; b[tr][tc] = save
                        if (ok) return true
                    }
                }
            }
        }
        return false
    }
}