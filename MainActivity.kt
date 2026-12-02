package com.chess.lan

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.bluetooth.BluetoothAdapter
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import java.io.Closeable
import java.io.InputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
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

class BoardView(ctx: Context, private val g: Game, private val mine: Boolean?, private val onMove: (Move) -> Unit) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private var sel: Pair<Int, Int>? = null
    private var targets = listOf<Move>()
    private val flip get() = mine == false

    private fun glyph(ch: Char) = when (ch.lowercaseChar()) {
        'k' -> "\u265A"; 'q' -> "\u265B"; 'r' -> "\u265C"
        'b' -> "\u265D"; 'n' -> "\u265E"; else -> "\u265F"
    } + "\uFE0E"

    override fun onMeasure(w: Int, h: Int) {
        val s = MeasureSpec.getSize(w)
        setMeasuredDimension(s, s)
    }

    override fun onDraw(c: Canvas) {
        val s = width / 8f
        p.textAlign = Paint.Align.CENTER
        for (vr in 0..7) for (vc in 0..7) {
            val r = if (flip) 7 - vr else vr
            val cc = if (flip) 7 - vc else vc
            p.style = Paint.Style.FILL
            p.color = if ((r + cc) % 2 == 0) 0xFFEEEED2.toInt() else 0xFF769656.toInt()
            if (sel == Pair(r, cc)) p.color = 0xFFF6F669.toInt()
            c.drawRect(vc * s, vr * s, (vc + 1) * s, (vr + 1) * s, p)
            if (targets.any { it.tr == r && it.tc == cc }) {
                p.color = 0x99333333.toInt()
                c.drawCircle(vc * s + s / 2, vr * s + s / 2, s * 0.14f, p)
            }
            val ch = g.b[r][cc]
            if (ch != '.') {
                p.textSize = s * 0.8f
                val t = glyph(ch); val x = vc * s + s / 2; val y = vr * s + s * 0.76f
                p.style = Paint.Style.STROKE; p.strokeWidth = s * 0.04f; p.color = Color.BLACK
                c.drawText(t, x, y, p)
                p.style = Paint.Style.FILL
                p.color = if (ch.isUpperCase()) Color.WHITE else Color.BLACK
                c.drawText(t, x, y, p)
            }
        }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.action != MotionEvent.ACTION_DOWN) return true
        if (g.over() || (mine != null && mine != g.whiteTurn)) return true
        val s = width / 8f
        val vr = (e.y / s).toInt().coerceIn(0, 7); val vc = (e.x / s).toInt().coerceIn(0, 7)
        val r = if (flip) 7 - vr else vr; val c = if (flip) 7 - vc else vc
        val m = targets.firstOrNull { it.tr == r && it.tc == c }
        val ch = g.b[r][c]
        if (m != null) { sel = null; targets = listOf(); onMove(m) }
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

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        if (Build.VERSION.SDK_INT >= 31) requestPermissions(arrayOf("android.permission.BLUETOOTH_CONNECT"), 1)
        menu()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() { if (inGame || conn != null || closer != null) menu() else super.onBackPressed() }

    private fun ui(f: () -> Unit) = runOnUiThread(f)
    private fun toast(t: String) = Toast.makeText(this, t, Toast.LENGTH_SHORT).show()
    private fun btn(t: String, f: () -> Unit) = Button(this).apply { text = t; setOnClickListener { f() } }
    private fun stop() { closer?.invoke(); closer = null; conn?.close(); conn = null; inGame = false }

    private fun ips() = try {
        NetworkInterface.getNetworkInterfaces().toList().flatMap { it.inetAddresses.toList() }
            .filter { it is Inet4Address && !it.isLoopbackAddress }.joinToString(" / ") { it.hostAddress ?: "" }
    } catch (e: Exception) { "?" }

    private fun menu() {
        stop()
        val l = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(48, 96, 48, 48) }
        l.addView(TextView(this).apply { text = "\u265E Chess LAN"; textSize = 30f; gravity = Gravity.CENTER; setPadding(0, 0, 0, 48) })
        l.addView(btn("Play on this device") { startGame(null, null) })
        l.addView(btn("Host game (Wi-Fi / Hotspot)") { hostWifi() })
        l.addView(btn("Join game (Wi-Fi / Hotspot)") { joinWifi() })
        l.addView(btn("Host game (Bluetooth)") { hostBt() })
        l.addView(btn("Join game (Bluetooth)") { joinBt() })
        setContentView(l)
    }

    private fun waitScreen(t: String) {
        val l = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(48, 96, 48, 48) }
        l.addView(TextView(this).apply { text = t; textSize = 18f; setPadding(0, 0, 0, 48) })
        l.addView(btn("Cancel") { menu() })
        setContentView(l)
    }

    private fun connected(c: Conn, white: Boolean) = ui { conn = c; startGame(white, c) }

    // ---- Wi-Fi / hotspot (TCP, port 5555) ----
    private fun hostWifi() {
        waitScreen("Waiting for your friend...\n\nYour IP: ${ips()}\nPort: 5555\n\nBoth phones must be on the same Wi-Fi, or one phone's hotspot.")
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
        val et = EditText(this).apply { hint = "Host IP, e.g. 192.168.1.5"; inputType = InputType.TYPE_CLASS_TEXT }
        AlertDialog.Builder(this).setTitle("Host IP address").setView(et)
            .setPositiveButton("Connect") { _, _ ->
                val ip = et.text.toString().trim()
                waitScreen("Connecting to $ip ...")
                Thread {
                    try {
                        val s = Socket(); closer = { s.close() }
                        s.connect(InetSocketAddress(ip, 5555), 8000)
                        connected(Conn(s, s.getInputStream(), s.getOutputStream()), false)
                    } catch (e: Exception) { ui { toast("Connection failed"); menu() } }
                }.start()
            }.setNegativeButton("Cancel", null).show()
    }

    // ---- Bluetooth (devices must be paired first in system settings) ----
    @SuppressLint("MissingPermission")
    private fun hostBt() {
        @Suppress("DEPRECATION") val ad = BluetoothAdapter.getDefaultAdapter()
        if (ad == null || !ad.isEnabled) { toast("Turn Bluetooth on"); return }
        waitScreen("Waiting for your friend via Bluetooth...\n\nPair both phones first in system Bluetooth settings.")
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
        if (ad == null || !ad.isEnabled) { toast("Turn Bluetooth on"); return }
        val devs = try { ad.bondedDevices.toList() } catch (e: SecurityException) { toast("Allow Bluetooth permission"); return }
        if (devs.isEmpty()) { toast("Pair with your friend's phone first"); return }
        AlertDialog.Builder(this).setTitle("Choose host phone")
            .setItems(devs.map { it.name ?: it.address }.toTypedArray()) { _, i ->
                waitScreen("Connecting...")
                Thread {
                    try {
                        ad.cancelDiscovery()
                        val s = devs[i].createRfcommSocketToServiceRecord(uid)
                        closer = { s.close() }
                        s.connect()
                        connected(Conn(s, s.inputStream, s.outputStream), false)
                    } catch (e: Exception) { ui { toast("Connection failed"); menu() } }
                }.start()
            }.show()
    }

    // ---- Game screen ----
    private fun startGame(mine: Boolean?, c: Conn?) {
        inGame = true
        val g = Game()
        val st = TextView(this).apply { textSize = 18f; gravity = Gravity.CENTER; setPadding(0, 48, 0, 24) }
        val who = TextView(this).apply {
            gravity = Gravity.CENTER
            text = when (mine) { null -> "Local game"; true -> "You are White"; false -> "You are Black" }
        }
        lateinit var bv: BoardView
        fun refresh() { st.text = g.status(mine); bv.invalidate() }
        bv = BoardView(this, g, mine) { m ->
            g.apply(m); c?.send("M ${m.fr} ${m.fc} ${m.tr} ${m.tc}"); refresh()
        }
        c?.listen({ line ->
            val p = line.split(" ")
            if (p.size == 5 && p[0] == "M") ui { g.apply(Move(p[1].toInt(), p[2].toInt(), p[3].toInt(), p[4].toInt())); refresh() }
        }, { ui { if (inGame) toast("Connection lost") } })
        refresh()
        val l = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        l.addView(st); l.addView(who); l.addView(bv)
        l.addView(btn("Menu") { menu() })
        setContentView(l)
    }
}
