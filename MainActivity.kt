package com.chess.lan

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.bluetooth.BluetoothAdapter
import android.content.Context
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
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

/** Line-based connection (works for both TCP and Bluetooth sockets). */
class Conn(private val sock: Closeable, inp: InputStream, out: OutputStream) {
    private val w = out.bufferedWriter()
    private val r = inp.bufferedReader()
    private val ex = Executors.newSingleThreadExecutor()
    fun send(s: String) { ex.execute { try { w.write(s + "\n"); w.flush() } catch (_: Exception) {} } }
    fun listen(on: (String) -> Unit, end: () -> Unit) {
        Thread { try { r.forEachLine(on) } catch (_: Exception) {}; end() }.start()
    }
    fun close() { try { sock.close() } catch (_: Exception) {}; ex.shutdown() }
}

class BoardView(ctx: Context, private val g: Game, private val mine: Boolean?, private val onUserMove: (Move) -> Unit) : View(ctx) {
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
    private val light = 0xFFF0D9B5.toInt()
    private val dark = 0xFFB58863.toInt()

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

    /** Plays a move on the board with a slide animation. */
    fun play(m: Move) {
        aPiece = g.b[m.fr][m.fc]; aMove = m
        g.apply(m); last = m; sel = null; targets = listOf()
        ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 220; interpolator = DecelerateInterpolator()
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
        p.style = Paint.Style.FILL; p.shader = null; p.color = 0x55000000
        c.drawText(t, s / 2 + s * 0.02f, s * 0.78f + s * 0.025f, p)
        p.shader = if (white) wShader else bShader; p.color = Color.WHITE
        c.drawText(t, s / 2, s * 0.78f, p)
        p.shader = null; p.style = Paint.Style.STROKE; p.strokeWidth = s * 0.03f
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
            if ((lm != null && ((lm.fr == r && lm.fc == cc) || (lm.tr == r && lm.tc == cc))) || sel == Pair(r, cc)) {
                p.color = 0x77F6F669; c.drawRect(x, y, x + s, y + s, p)
            }
            if (chk && ch == (if (side) 'K' else 'k')) {
                p.shader = RadialGradient(x + s / 2, y + s / 2, s * 0.62f, 0xFFFF3B3B.toInt(), 0x00FF3B3B, Shader.TileMode.CLAMP)
                c.drawRect(x, y, x + s, y + s, p); p.shader = null
            }
            p.textSize = s * 0.2f; p.color = if (lightSq) dark else light
            if (vc == 0) { p.textAlign = Paint.Align.LEFT; c.drawText("${8 - r}", x + s * 0.06f, y + s * 0.22f, p) }
            if (vr == 7) { p.textAlign = Paint.Align.RIGHT; c.drawText(('a' + cc).toString(), x + s * 0.94f, y + s * 0.94f, p) }
            if (ch != '.' && !(am != null && am.tr == r && am.tc == cc)) drawPiece(c, ch, x, y, s)
            if (targets.any { it.tr == r && it.tc == cc }) {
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
        if (m != null) { play(m); onUserMove(m) }
        else if (ch != '.' && ch.isUpperCase() == g.whiteTurn) { sel = Pair(r, c); targets = g.legal(r, c) }
        else { sel = null; targets = listOf() }
        invalidate()
        return true
    }
}

class MainActivity : Activity() {
    private val uid: UUID = UUID.fromString("8f2f1b1e-6c1e-4d3a-9d54-3f5c0a7e1c11")
    private var conn: Conn? = null
    private var closer: (() -> Unit)? = null
    private var inGame = false
    private val ar = Locale.getDefault().language == "ar"
    private fun t(a: String, e: String) = if (ar) a else e

    private val BG = 0xFF161512.toInt()
    private val CARD = 0xFF262421.toInt()
    private val GREEN = 0xFF81B64C.toInt()
    private val GRAY = 0xFF3C3A37.toInt()
    private val DIM = 0xFF9E9E9E.toInt()

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        window.statusBarColor = BG; window.navigationBarColor = BG
        if (Build.VERSION.SDK_INT >= 31) requestPermissions(arrayOf("android.permission.BLUETOOTH_CONNECT"), 1)
        menu()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() { if (inGame || conn != null || closer != null) menu() else super.onBackPressed() }

    private fun ui(f: () -> Unit) = runOnUiThread(f)
    private fun toast(x: String) = Toast.makeText(this, x, Toast.LENGTH_SHORT).show()
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun stop() { closer?.invoke(); closer = null; conn?.close(); conn = null; inGame = false }

    private fun label(s: String, size: Float, color: Int = Color.WHITE, bold: Boolean = false) = TextView(this).apply {
        text = s; textSize = size; setTextColor(color); gravity = Gravity.CENTER
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    private fun btn(txt: String, color: Int = GRAY, f: () -> Unit) = Button(this).apply {
        text = txt; setTextColor(Color.WHITE); textSize = 16f; setAllCaps(false); typeface = Typeface.DEFAULT_BOLD
        background = GradientDrawable().apply { setColor(color); cornerRadius = dp(14).toFloat() }
        stateListAnimator = null
        setOnClickListener { f() }
        layoutParams = LinearLayout.LayoutParams(0, dp(56), 1f).apply { setMargins(dp(4), dp(6), dp(4), dp(6)) }
    }

    private fun row(vararg v: View) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        v.forEach { addView(it) }
    }

    private fun page() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; setBackgroundColor(BG); setPadding(dp(20), dp(20), dp(20), dp(20))
    }

    private fun ips() = try {
        NetworkInterface.getNetworkInterfaces().toList().flatMap { it.inetAddresses.toList() }
            .filter { it is Inet4Address && !it.isLoopbackAddress }.joinToString(" / ") { it.hostAddress ?: "" }
    } catch (e: Exception) { "?" }

    private fun menu() {
        stop()
        val l = page().apply { gravity = Gravity.CENTER }
        l.addView(label("\u265E\uFE0E", 84f, GREEN))
        l.addView(label(t("الشطرنج", "Chess LAN"), 34f, Color.WHITE, true))
        l.addView(label(t("العب مع أصدقائك عبر Wi-Fi أو بلوتوث", "Play with friends over Wi-Fi or Bluetooth"), 14f, DIM).apply { setPadding(0, dp(4), 0, dp(32)) })
        l.addView(row(btn(t("لعب على نفس الجهاز", "Play on this device"), GREEN) { startGame(null, null) }))
        l.addView(label("Wi-Fi / " + t("هوتسبوت", "Hotspot"), 13f, DIM).apply { setPadding(0, dp(20), 0, dp(4)) })
        l.addView(row(btn(t("استضافة", "Host")) { hostWifi() }, btn(t("انضمام", "Join")) { joinWifi() }))
        l.addView(label(t("بلوتوث", "Bluetooth"), 13f, DIM).apply { setPadding(0, dp(12), 0, dp(4)) })
        l.addView(row(btn(t("استضافة", "Host")) { hostBt() }, btn(t("انضمام", "Join")) { joinBt() }))
        setContentView(l)
    }

    private fun waitScreen(x: String) {
        val l = page().apply { gravity = Gravity.CENTER }
        l.addView(ProgressBar(this))
        l.addView(label(x, 17f).apply { setPadding(0, dp(24), 0, dp(32)) })
        l.addView(row(btn(t("إلغاء", "Cancel")) { menu() }))
        setContentView(l)
    }

    private fun connected(c: Conn, white: Boolean) = ui { conn = c; startGame(white, c) }

    // ---- Wi-Fi / hotspot (TCP, port 5555) ----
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
        val et = EditText(this).apply { hint = "192.168.1.5"; inputType = InputType.TYPE_CLASS_TEXT }
        AlertDialog.Builder(this).setTitle(t("عنوان IP للمضيف", "Host IP address")).setView(et)
            .setPositiveButton(t("اتصال", "Connect")) { _, _ ->
                val ip = et.text.toString().trim()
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

    // ---- Bluetooth (devices must be paired first in system settings) ----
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

    // ---- Game screen ----
    private fun startGame(mine: Boolean?, c: Conn?) {
        inGame = true
        val g = Game()
        val topWhite = mine == false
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
        val topCap = label("", 18f, 0xFFBDBDBD.toInt())
        val botName = label("", 15f).apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL }
        val botCap = label("", 18f, 0xFFBDBDBD.toInt())
        val st = label("", 17f, Color.WHITE, true).apply {
            setPadding(dp(16), dp(12), dp(16), dp(12))
            background = GradientDrawable().apply { setColor(CARD); cornerRadius = dp(12).toFloat() }
        }
        fun bar(n: TextView, cap: TextView) = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(10), dp(14), dp(10))
            background = GradientDrawable().apply { setColor(CARD); cornerRadius = dp(12).toFloat() }
            addView(n, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)); addView(cap)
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
                AlertDialog.Builder(this).setMessage(st.text)
                    .setPositiveButton(t("حسناً", "OK"), null)
                    .setNegativeButton(t("القائمة", "Menu")) { _, _ -> menu() }.show()
            }
        }
        bv = BoardView(this, g, mine) { m -> c?.send("M ${m.fr} ${m.fc} ${m.tr} ${m.tc}"); refresh() }
        c?.listen({ line ->
            val p = line.split(" ")
            if (p.size == 5 && p[0] == "M") ui { bv.play(Move(p[1].toInt(), p[2].toInt(), p[3].toInt(), p[4].toInt())); refresh() }
        }, { ui { if (inGame) toast(t("انقطع الاتصال", "Connection lost")) } })
        val l = page().apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8), dp(8), dp(8), dp(8)) }
        val mw = LinearLayout.LayoutParams.MATCH_PARENT; val wc = LinearLayout.LayoutParams.WRAP_CONTENT
        fun lp() = LinearLayout.LayoutParams(mw, wc).apply { setMargins(0, dp(6), 0, dp(6)) }
        l.addView(bar(topName, topCap), lp())
        l.addView(bv, LinearLayout.LayoutParams(mw, wc))
        l.addView(bar(botName, botCap), lp())
        l.addView(st, lp())
        l.addView(row(btn(t("القائمة", "Menu")) { menu() }))
        setContentView(l)
        refresh()
    }
}
