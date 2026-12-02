package com.chess.lan

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.bluetooth.BluetoothAdapter
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.media.ToneGenerator
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.InputType
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.*
import java.io.Closeable
import java.io.InputStream
import java.io.OutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Executors
import kotlin.random.Random

/** Line-based connection (TCP or Bluetooth). Handler can be swapped between screens. */
class Conn(private val sock: Closeable, inp: InputStream, out: OutputStream) {
    private val w = out.bufferedWriter()
    private val r = inp.bufferedReader()
    private val ex = Executors.newSingleThreadExecutor()
    private var h: ((String) -> Unit)? = null
    private var endH: (() -> Unit)? = null
    private val pending = ArrayList<String>()
    private var ended = false

    init {
        Thread {
            try { r.forEachLine { line -> synchronized(this) { val hh = h; if (hh == null) pending.add(line) else hh(line) } } } catch (_: Exception) {}
            synchronized(this) { ended = true; endH?.invoke() }
        }.start()
    }

    @Synchronized fun setHandler(on: (String) -> Unit, end: () -> Unit) {
        h = on; endH = end
        val copy = ArrayList(pending); pending.clear()
        copy.forEach(on)
        if (ended) end()
    }
    fun send(s: String) { ex.execute { try { w.write(s + "\n"); w.flush() } catch (_: Exception) {} } }
    fun close() { try { sock.close() } catch (_: Exception) {}; ex.shutdown() }
}

object Sfx {
    private var tg: ToneGenerator? = null
    fun play(kind: Int) {
        try {
            if (tg == null) tg = ToneGenerator(AudioManager.STREAM_MUSIC, 60)
            val t = tg!!
            when (kind) {
                0 -> t.startTone(ToneGenerator.TONE_DTMF_1, 40)
                1 -> t.startTone(ToneGenerator.TONE_DTMF_9, 90)
                2 -> t.startTone(ToneGenerator.TONE_PROP_PROMPT, 160)
                else -> t.startTone(ToneGenerator.TONE_PROP_ACK, 320)
            }
        } catch (_: Exception) {}
    }
}

class GameCfg(val mode: Int, val mine: Boolean?, val conn: Conn?, val level: Int, val timeSec: Int, val incSec: Int, var peer: String? = null)
class TimeSel(val ar: String, val en: String, val sec: Int, val inc: Int)
class Bar(val name: TextView, val cap: TextView, val clock: TextView, val box: LinearLayout)

val TIMES = listOf(
    TimeSel("بدون وقت", "No clock", 0, 0), TimeSel("3 دقائق", "3 min", 180, 0), TimeSel("5 دقائق", "5 min", 300, 0),
    TimeSel("10 دقائق", "10 min", 600, 0), TimeSel("10+5", "10+5", 600, 5), TimeSel("15+10", "15+10", 900, 10), TimeSel("30 دقيقة", "30 min", 1800, 0)
)

class MainActivity : Activity() {
    private val uid: UUID = UUID.fromString("8f2f1b1e-6c1e-4d3a-9d54-3f5c0a7e1c11")
    private var conn: Conn? = null
    private var closer: (() -> Unit)? = null
    private var inGame = false
    private var token = 0
    private var gameCounter = 0
    private var leaveGuard: (() -> Boolean)? = null

    private val ar: Boolean get() = when (Cfg.lang) { 1 -> true; 2 -> false; else -> Locale.getDefault().language == "ar" }
    private fun t(a: String, e: String) = if (ar) a else e
    private val BG = 0xFF161512.toInt()
    private val CARD = 0xFF262421.toInt()
    private val GRAY = 0xFF3C3A37.toInt()
    private val DIM = 0xFF9E9E9E.toInt()
    private val accent: Int get() = ACCENTS[Cfg.accent.coerceIn(0, ACCENTS.size - 1)]

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        Cfg.init(this)
        window.statusBarColor = BG; window.navigationBarColor = BG
        if (Build.VERSION.SDK_INT >= 31) requestPermissions(arrayOf("android.permission.BLUETOOTH_CONNECT"), 1)
        menu()
    }

    override fun onDestroy() { super.onDestroy(); stop() }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (inGame) { val lg = leaveGuard; if (lg != null && lg()) return; menu() }
        else if (closer != null || conn != null) menu()
        else super.onBackPressed()
    }

    // ---------- helpers ----------
    private fun ui(f: () -> Unit) = runOnUiThread(f)
    private fun toast(x: String) = Toast.makeText(this, x, Toast.LENGTH_SHORT).show()
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun stop() { token++; gameCounter++; closer?.invoke(); closer = null; conn?.close(); conn = null; inGame = false; leaveGuard = null }
    private fun myName() = Cfg.name.ifBlank { t("لاعب", "Player") }
    private fun rr(color: Int, r: Int) = GradientDrawable().apply { setColor(color); cornerRadius = dp(r).toFloat() }

    private fun label(s: String, size: Float, color: Int = Color.WHITE, bold: Boolean = false) = TextView(this).apply {
        text = s; textSize = size; setTextColor(color); gravity = Gravity.CENTER
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    private fun btn(txt: String, color: Int = GRAY, f: () -> Unit) = Button(this).apply {
        text = txt; setTextColor(Color.WHITE); textSize = 16f; setAllCaps(false); typeface = Typeface.DEFAULT_BOLD
        background = rr(color, 14); stateListAnimator = null
        setOnClickListener { f() }
        layoutParams = LinearLayout.LayoutParams(0, dp(54), 1f).apply { setMargins(dp(4), dp(5), dp(4), dp(5)) }
    }

    private fun small(txt: String, f: () -> Unit) = Button(this).apply {
        text = txt; setTextColor(Color.WHITE); textSize = 12f; setAllCaps(false)
        background = rr(GRAY, 10); stateListAnimator = null; setPadding(dp(2), 0, dp(2), 0)
        setOnClickListener { f() }
        layoutParams = LinearLayout.LayoutParams(0, dp(44), 1f).apply { setMargins(dp(3), dp(4), dp(3), dp(4)) }
    }

    private fun row(vararg v: View) = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; v.forEach { addView(it) } }
    private fun page() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(BG); setPadding(dp(18), dp(18), dp(18), dp(18)) }
    private fun scroll(v: View) = ScrollView(this).apply { setBackgroundColor(BG); isFillViewport = true; addView(v) }
    private fun section(s: String) = label(s, 13f, DIM).apply { gravity = Gravity.START; setPadding(dp(4), dp(16), 0, dp(2)) }

    private fun chips(title: String, opts: List<String>, sel0: Int, onSel: (Int) -> Unit): LinearLayout {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(10), 0, dp(4)) }
        box.addView(label(title, 13f, DIM).apply { gravity = Gravity.START })
        val rowL = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val hs = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(rowL) }
        fun render(sel: Int) {
            rowL.removeAllViews()
            opts.forEachIndexed { i, s ->
                rowL.addView(TextView(this).apply {
                    text = s; textSize = 15f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
                    setPadding(dp(16), dp(10), dp(16), dp(10))
                    background = rr(if (i == sel) accent else GRAY, 20)
                    layoutParams = LinearLayout.LayoutParams(-2, -2).apply { setMargins(0, dp(6), dp(8), dp(2)) }
                    setOnClickListener { onSel(i); render(i) }
                })
            }
        }
        render(sel0)
        box.addView(hs)
        return box
    }

    private fun ips() = try {
        NetworkInterface.getNetworkInterfaces().toList().flatMap { it.inetAddresses.toList() }
            .filter { it is Inet4Address && !it.isLoopbackAddress }.joinToString(" / ") { it.hostAddress ?: "" }
    } catch (e: Exception) { "?" }

    private fun ipStr(i: Int) = "${i and 255}.${(i shr 8) and 255}.${(i shr 16) and 255}.${(i shr 24) and 255}"

    @Suppress("DEPRECATION")
    private fun netInfo(): Pair<String?, String?> = try {
        val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        val d = wm.dhcpInfo
        val gw = if (d.gateway != 0) ipStr(d.gateway) else null
        val bc = if (d.ipAddress != 0 && d.netmask != 0) ipStr((d.ipAddress and d.netmask) or d.netmask.inv()) else null
        Pair(gw, bc)
    } catch (e: Exception) { Pair(null, null) }

    // ---------- menu ----------
    private fun menu() {
        stop()
        val l = page().apply { gravity = Gravity.CENTER_HORIZONTAL }
        l.addView(label("\u265E\uFE0E", 72f, accent).apply { setPadding(0, dp(12), 0, 0) })
        l.addView(label(t("الشطرنج", "Chess LAN"), 32f, Color.WHITE, true))
        l.addView(label(t("العب ضد الكمبيوتر أو مع أصدقائك بدون إنترنت", "Play the computer, or friends with no internet"), 13f, DIM).apply { setPadding(0, dp(4), 0, dp(20)) })
        l.addView(row(btn(t("اللعب ضد الكمبيوتر", "Play vs Computer"), accent) { setupPage(1) }))
        l.addView(row(btn(t("لاعبان على نفس الجهاز", "Two players, one device")) { setupPage(0) }))
        l.addView(section(t("مع الأصدقاء: واي فاي / هوتسبوت", "Friends: Wi-Fi / Hotspot")))
        l.addView(row(btn(t("إنشاء لعبة", "Host")) { setupPage(2) }, btn(t("انضمام", "Join")) { joinWifi() }))
        l.addView(section(t("مع الأصدقاء: بلوتوث", "Friends: Bluetooth")))
        l.addView(row(btn(t("إنشاء لعبة", "Host")) { setupPage(3) }, btn(t("انضمام", "Join")) { joinBt() }))
        l.addView(row(btn(t("الإعدادات", "Settings")) { settings() }).apply { setPadding(0, dp(16), 0, 0) })
        setContentView(scroll(l))
    }

    private fun waitScreen(x: String) {
        val l = page().apply { gravity = Gravity.CENTER }
        l.addView(ProgressBar(this))
        l.addView(label(x, 16f).apply { setPadding(0, dp(24), 0, dp(28)) })
        l.addView(row(btn(t("إلغاء", "Cancel")) { menu() }))
        setContentView(scroll(l))
    }

    // ---------- new-game setup ----------
    private fun setupPage(mode: Int) {
        stop()
        var level = Cfg.aiLevel - 1; var color = Cfg.colorSel; var time = Cfg.timeIdx
        val l = page()
        val title = when (mode) { 1 -> t("لعبة ضد الكمبيوتر", "Vs Computer"); 0 -> t("لاعبان", "Two players"); 2 -> t("إنشاء لعبة (واي فاي / هوتسبوت)", "Host (Wi-Fi / Hotspot)"); else -> t("إنشاء لعبة (بلوتوث)", "Host (Bluetooth)") }
        l.addView(label(title, 22f, Color.WHITE, true).apply { setPadding(0, dp(8), 0, dp(8)) })
        if (mode == 1) l.addView(chips(t("المستوى", "Difficulty"), listOf(t("سهل", "Easy"), t("متوسط", "Medium"), t("صعب", "Hard"), t("خبير", "Expert")), level) { level = it })
        if (mode != 0) l.addView(chips(t("لونك", "Your color"), listOf(t("أبيض", "White"), t("أسود", "Black"), t("عشوائي", "Random")), color) { color = it })
        l.addView(chips(t("الوقت", "Time"), TIMES.map { t(it.ar, it.en) }, time) { time = it })
        l.addView(row(btn(t("ابدأ", "Start"), accent) {
            Cfg.aiLevel = level + 1; Cfg.colorSel = color; Cfg.timeIdx = time
            val ts = TIMES[time]
            val white = when (color) { 0 -> true; 1 -> false; else -> Random.nextBoolean() }
            when (mode) {
                0 -> startGame(GameCfg(0, null, null, 0, ts.sec, ts.inc))
                1 -> startGame(GameCfg(1, white, null, level + 1, ts.sec, ts.inc))
                2 -> hostWifi(white, ts)
                else -> hostBt(white, ts)
            }
        }).apply { setPadding(0, dp(20), 0, 0) })
        l.addView(row(btn(t("رجوع", "Back")) { menu() }))
        setContentView(scroll(l))
    }

    // ---------- connections ----------
    private fun hostConnected(c: Conn, white: Boolean, ts: TimeSel) = ui {
        conn = c
        c.send("HI ${myName().replace(' ', '_')}")
        c.send("T ${ts.sec} ${ts.inc} ${if (white) 0 else 1}")
        startGame(GameCfg(2, white, c, 0, ts.sec, ts.inc))
    }

    private fun guestConnected(c: Conn) = ui {
        conn = c
        c.send("HI ${myName().replace(' ', '_')}")
        waitScreen(t("تم الاتصال، جاري بدء اللعبة...", "Connected, starting the game..."))
        var peer: String? = null
        c.setHandler({ line ->
            val p = line.split(" ")
            if (p[0] == "HI" && p.size > 1) peer = p[1].replace('_', ' ')
            else if (p[0] == "T" && p.size >= 4) {
                val s = p[1].toInt(); val i = p[2].toInt(); val gw = p[3] == "1"
                ui { startGame(GameCfg(2, gw, c, 0, s, i, peer)) }
            }
        }, { ui { toast(t("انقطع الاتصال", "Connection lost")); menu() } })
    }

    private fun hostWifi(white: Boolean, ts: TimeSel) {
        waitScreen(t(
            "بانتظار صديقك...\n\nعنوان جهازك:\n${ips()}\n\nالطريقة: شغّل هوتسبوت جوالك من الإعدادات (أو اتصلا بنفس الواي فاي)، ثم يتصل صديقك بالهوتسبوت ويضغط «انضمام» وسيجدك تلقائياً.",
            "Waiting for your friend...\n\nYour address:\n${ips()}\n\nTurn on your phone's hotspot (or use the same Wi-Fi), then your friend connects to it and taps Join. They'll find you automatically."))
        Thread {
            try {
                val ss = ServerSocket().apply { reuseAddress = true; bind(InetSocketAddress(5555)) }
                val ds = DatagramSocket(null).apply { reuseAddress = true; bind(InetSocketAddress(5556)) }
                closer = { ss.close(); ds.close() }
                Thread {
                    try {
                        val buf = ByteArray(64)
                        while (true) {
                            val pk = DatagramPacket(buf, buf.size)
                            ds.receive(pk)
                            if (String(pk.data, 0, pk.length).startsWith("CHESSLAN?")) {
                                val rep = ("CHESSLAN!" + myName().replace(' ', '_')).toByteArray()
                                ds.send(DatagramPacket(rep, rep.size, pk.address, pk.port))
                            }
                        }
                    } catch (_: Exception) {}
                }.start()
                val s = ss.accept(); ss.close(); ds.close()
                hostConnected(Conn(s, s.getInputStream(), s.getOutputStream()), white, ts)
            } catch (_: Exception) {}
        }.start()
    }

    private fun discover(onDone: (List<Pair<String, String>>) -> Unit) {
        val (gw, bc) = netInfo()
        Thread {
            val found = LinkedHashMap<String, String>()
            try {
                val ds = DatagramSocket(); ds.broadcast = true; ds.soTimeout = 600
                val msg = "CHESSLAN?".toByteArray()
                val targets = listOfNotNull("255.255.255.255", bc, gw).distinct()
                for (round in 0 until 4) {
                    for (tg in targets) try { ds.send(DatagramPacket(msg, msg.size, InetAddress.getByName(tg), 5556)) } catch (_: Exception) {}
                    val end = System.currentTimeMillis() + 600
                    while (System.currentTimeMillis() < end) {
                        try {
                            val pk = DatagramPacket(ByteArray(64), 64)
                            ds.receive(pk)
                            val s = String(pk.data, 0, pk.length)
                            if (s.startsWith("CHESSLAN!")) found[pk.address.hostAddress ?: ""] = s.substring(9).replace('_', ' ')
                        } catch (_: SocketTimeoutException) { break }
                    }
                }
                ds.close()
            } catch (_: Exception) {}
            ui { onDone(found.toList()) }
        }.start()
    }

    private fun joinWifi() {
        waitScreen(t("جاري البحث عن ألعاب قريبة...\n(اتصل أولاً بهوتسبوت صديقك أو بنفس الواي فاي)", "Searching for nearby games...\n(Connect to your friend's hotspot or the same Wi-Fi first)"))
        val tok = token
        discover { found ->
            if (tok != token) return@discover
            when {
                found.size == 1 -> connectTcp(found[0].first)
                found.size > 1 -> AlertDialog.Builder(this).setTitle(t("اختر لعبة", "Choose a game"))
                    .setItems(found.map { "${it.second}  (${it.first})" }.toTypedArray()) { _, i -> connectTcp(found[i].first) }
                    .setOnCancelListener { menu() }.show()
                else -> manualIp()
            }
        }
    }

    private fun manualIp() {
        val et = EditText(this).apply { hint = "192.168.1.5"; inputType = InputType.TYPE_CLASS_TEXT; setText(netInfo().first ?: "") }
        AlertDialog.Builder(this).setTitle(t("لم أجد ألعاباً. أدخل عنوان المضيف", "No games found. Enter the host address")).setView(et)
            .setPositiveButton(t("اتصال", "Connect")) { _, _ -> connectTcp(et.text.toString().trim()) }
            .setNegativeButton(t("إلغاء", "Cancel")) { _, _ -> menu() }.setOnCancelListener { menu() }.show()
    }

    private fun connectTcp(ip: String) {
        waitScreen(t("جاري الاتصال بـ $ip ...", "Connecting to $ip ..."))
        val tok = token
        Thread {
            try {
                val s = Socket(); closer = { s.close() }
                s.connect(InetSocketAddress(ip, 5555), 8000)
                guestConnected(Conn(s, s.getInputStream(), s.getOutputStream()))
            } catch (e: Exception) { ui { if (tok == token) { toast(t("فشل الاتصال", "Connection failed")); menu() } } }
        }.start()
    }

    @SuppressLint("MissingPermission")
    private fun hostBt(white: Boolean, ts: TimeSel) {
        @Suppress("DEPRECATION") val ad = BluetoothAdapter.getDefaultAdapter()
        if (ad == null || !ad.isEnabled) { toast(t("شغّل البلوتوث", "Turn Bluetooth on")); return }
        waitScreen(t("بانتظار صديقك عبر البلوتوث...\n\nاقرن الجهازين أولاً من إعدادات البلوتوث.", "Waiting for your friend via Bluetooth...\n\nPair both phones first in Bluetooth settings."))
        Thread {
            try {
                val ss = ad.listenUsingRfcommWithServiceRecord("ChessLAN", uid)
                closer = { ss.close() }
                val s = ss.accept(); ss.close()
                hostConnected(Conn(s, s.inputStream, s.outputStream), white, ts)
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
                val tok = token
                Thread {
                    try {
                        ad.cancelDiscovery()
                        val s = devs[i].createRfcommSocketToServiceRecord(uid)
                        closer = { s.close() }
                        s.connect()
                        guestConnected(Conn(s, s.inputStream, s.outputStream))
                    } catch (e: Exception) { ui { if (tok == token) { toast(t("فشل الاتصال", "Connection failed")); menu() } } }
                }.start()
            }.show()
    }

    // ---------- settings ----------
    private fun settings() {
        stop()
        val l = page()
        l.addView(label(t("الإعدادات", "Settings"), 24f, Color.WHITE, true))
        val pg = Game()
        listOf(Move(6, 4, 4, 4), Move(1, 4, 3, 4), Move(7, 6, 5, 5), Move(0, 1, 2, 2)).forEach { pg.apply(it) }
        val pv = BoardView(this, pg, null).apply { interactive = false }
        l.addView(pv, LinearLayout.LayoutParams(dp(260), -2).apply { gravity = Gravity.CENTER_HORIZONTAL; setMargins(0, dp(12), 0, dp(8)) })

        fun card(title: String, value: String, tap: () -> Unit) = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14)); background = rr(CARD, 12)
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, dp(4), 0, dp(4)) }
            addView(label(title, 15f).apply { gravity = Gravity.START }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(label(value, 14f, accent, true))
            setOnClickListener { tap() }
        }
        fun pick(title: String, opts: List<String>, cur: Int, set: (Int) -> Unit) {
            AlertDialog.Builder(this).setTitle(title).setSingleChoiceItems(opts.toTypedArray(), cur) { d, i -> set(i); d.dismiss(); settings() }.show()
        }
        fun onOff(b: Boolean) = if (b) t("مفعّل", "On") else t("معطّل", "Off")

        l.addView(section(t("المظهر", "Appearance")))
        l.addView(card(t("لوحة الشطرنج", "Board theme"), BOARDS[Cfg.boardTheme].let { t(it.ar, it.en) }) { pick(t("لوحة الشطرنج", "Board theme"), BOARDS.map { t(it.ar, it.en) }, Cfg.boardTheme) { Cfg.boardTheme = it } })
        l.addView(card(t("شكل القطع", "Piece style"), listOf(t("رموز", "Glyphs"), t("عصري", "Modern"), t("حروف", "Letters"))[Cfg.pieceSet.coerceIn(0, 2)]) { pick(t("شكل القطع", "Piece style"), listOf(t("رموز", "Glyphs"), t("عصري", "Modern"), t("حروف", "Letters")), Cfg.pieceSet) { Cfg.pieceSet = it } })
        l.addView(card(t("ألوان القطع", "Piece colors"), SCHEMES[Cfg.pieceColors].let { t(it.ar, it.en) }) { pick(t("ألوان القطع", "Piece colors"), SCHEMES.map { t(it.ar, it.en) }, Cfg.pieceColors) { Cfg.pieceColors = it } })
        l.addView(card(t("لون التطبيق", "Accent color"), ACCENT_NAMES[Cfg.accent].let { t(it.first, it.second) }) { pick(t("لون التطبيق", "Accent color"), ACCENT_NAMES.map { t(it.first, it.second) }, Cfg.accent) { Cfg.accent = it } })
        l.addView(card(t("حركة القطع", "Animation"), listOf(t("بدون", "Off"), t("عادية", "Normal"), t("بطيئة", "Slow"))[Cfg.anim.coerceIn(0, 2)]) { pick(t("حركة القطع", "Animation"), listOf(t("بدون", "Off"), t("عادية", "Normal"), t("بطيئة", "Slow")), Cfg.anim) { Cfg.anim = it } })

        l.addView(section(t("اللعب", "Gameplay")))
        l.addView(card(t("إظهار النقلات الممكنة", "Show legal moves"), onOff(Cfg.legalDots)) { Cfg.legalDots = !Cfg.legalDots; settings() })
        l.addView(card(t("إحداثيات اللوحة", "Board coordinates"), onOff(Cfg.coords)) { Cfg.coords = !Cfg.coords; settings() })
        l.addView(card(t("تمييز آخر نقلة", "Highlight last move"), onOff(Cfg.lastHL)) { Cfg.lastHL = !Cfg.lastHL; settings() })
        l.addView(card(t("ترقية البيدق تلقائياً لوزير", "Auto-queen promotion"), onOff(Cfg.autoQueen)) { Cfg.autoQueen = !Cfg.autoQueen; settings() })
        l.addView(card(t("قلب اللوحة تلقائياً (لاعبان)", "Auto-flip board (2 players)"), onOff(Cfg.autoFlip)) { Cfg.autoFlip = !Cfg.autoFlip; settings() })
        l.addView(card(t("الصوت", "Sound"), onOff(Cfg.sound)) { Cfg.sound = !Cfg.sound; settings() })
        l.addView(card(t("الاهتزاز", "Haptics"), onOff(Cfg.haptic)) { Cfg.haptic = !Cfg.haptic; settings() })

        l.addView(section(t("الحساب", "Profile")))
        l.addView(card(t("اسمك", "Your name"), myName()) {
            val et = EditText(this).apply { setText(Cfg.name); inputType = InputType.TYPE_CLASS_TEXT }
            AlertDialog.Builder(this).setTitle(t("اسمك", "Your name")).setView(et)
                .setPositiveButton(t("حفظ", "Save")) { _, _ -> Cfg.name = et.text.toString().trim().take(16); settings() }
                .setNegativeButton(t("إلغاء", "Cancel"), null).show()
        })
        l.addView(card(t("اللغة", "Language"), listOf(t("تلقائي", "Auto"), "العربية", "English")[Cfg.lang.coerceIn(0, 2)]) { pick(t("اللغة", "Language"), listOf(t("تلقائي", "Auto"), "العربية", "English"), Cfg.lang) { Cfg.lang = it } })
        l.addView(card(t("إحصائياتك ضد الكمبيوتر", "Your record vs computer"), "${Cfg.wins} / ${Cfg.draws} / ${Cfg.losses}") {
            AlertDialog.Builder(this).setMessage(t("فوز ${Cfg.wins} · تعادل ${Cfg.draws} · خسارة ${Cfg.losses}\nتصفير الإحصائيات؟", "Wins ${Cfg.wins} · Draws ${Cfg.draws} · Losses ${Cfg.losses}\nReset stats?"))
                .setPositiveButton(t("تصفير", "Reset")) { _, _ -> Cfg.wins = 0; Cfg.draws = 0; Cfg.losses = 0; settings() }
                .setNegativeButton(t("إلغاء", "Cancel"), null).show()
        })
        l.addView(row(btn(t("رجوع", "Back"), accent) { menu() }).apply { setPadding(0, dp(12), 0, 0) })
        setContentView(scroll(l))
    }

    // ---------- game ----------
    private fun reasonText(k: Int) = when (k) {
        0 -> t("كش مات", "Checkmate"); 1 -> t("جمود (لا نقلات)", "Stalemate"); 2 -> t("استسلام", "Resignation")
        3 -> t("انتهى الوقت", "Out of time"); 4 -> t("اتفاق على التعادل", "Draw by agreement")
        5 -> t("قاعدة الخمسين نقلة", "Fifty-move rule"); 6 -> t("تكرار الوضع", "Threefold repetition"); else -> t("مادة غير كافية", "Insufficient material")
    }

    private fun bar(): Bar {
        val n = label("", 15f).apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL }
        val cp = label("", 17f, 0xFFBDBDBD.toInt()).apply { setPadding(dp(8), 0, dp(8), 0) }
        val ck = label("", 17f, Color.WHITE, true).apply { typeface = Typeface.MONOSPACE; setPadding(dp(10), dp(4), dp(10), dp(4)); background = rr(BG, 8) }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(8)); background = rr(CARD, 12)
            addView(n, LinearLayout.LayoutParams(0, -2, 1f)); addView(cp); addView(ck)
        }
        return Bar(n, cp, ck, box)
    }

    private fun startGame(cfg: GameCfg) {
        inGame = true
        val myId = ++gameCounter
        val g = Game()
        val mine = cfg.mine
        val aiWhite: Boolean? = if (cfg.mode == 1 && mine != null) !mine else null
        var ended = false; var thinking = false; var hinting = false
        var wMs = cfg.timeSec * 1000L; var bMs = wMs
        val inc = cfg.incSec * 1000L
        val timed = cfg.timeSec > 0
        var lastT = SystemClock.elapsedRealtime()
        var wantRematch = false; var peerWants = false
        var endTitle = ""; var endReason = ""
        val handler = Handler(Looper.getMainLooper())
        fun alive() = inGame && myId == gameCounter

        val top = bar(); val bot = bar()
        val st = label("", 17f, Color.WHITE, true).apply { setPadding(dp(14), dp(12), dp(14), dp(12)); background = rr(CARD, 12) }
        val mv = TextView(this).apply { textSize = 14f; setTextColor(0xFFBDBDBD.toInt()); setPadding(dp(8), dp(6), dp(8), dp(6)); typeface = Typeface.MONOSPACE }
        val mvScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(mv) }
        val bv = BoardView(this, g, mine)

        fun nm(white: Boolean): String = when {
            cfg.mode == 0 -> if (white) t("الأبيض", "White") else t("الأسود", "Black")
            white == mine -> myName()
            cfg.mode == 1 -> t("الكمبيوتر", "Computer") + " " + listOf(t("سهل", "Easy"), t("متوسط", "Medium"), t("صعب", "Hard"), t("خبير", "Expert"))[(cfg.level - 1).coerceIn(0, 3)]
            else -> cfg.peer ?: t("الخصم", "Opponent")
        }
        fun fmt(ms: Long): String =
            if (ms in 1..9999) String.format(Locale.US, "%.1f", ms / 1000.0)
            else String.format(Locale.US, "%d:%02d", maxOf(0L, ms) / 60000, (maxOf(0L, ms) / 1000) % 60)
        fun missing(white: Boolean): String {
            val order = "qrbnp"; val exp = intArrayOf(1, 2, 2, 2, 8)
            val glyphs = if (white) "\u2655\u2656\u2657\u2658\u2659" else "\u265B\u265C\u265D\u265E\u265F"
            val sb = StringBuilder()
            for (i in 0..4) {
                val ch = if (white) order[i].uppercaseChar() else order[i]
                var n = 0
                for (r in 0..7) for (c in 0..7) if (g.b[r][c] == ch) n++
                repeat(maxOf(0, exp[i] - n)) { sb.append(glyphs[i]).append('\uFE0E') }
            }
            return sb.toString()
        }

        fun refresh() {
            val side = g.whiteTurn; val chk = g.inCheck(side)
            val topW = bv.flip
            val diff = g.material(true) - g.material(false)
            top.name.text = (if (!ended && side == topW) "● " else "") + nm(topW)
            top.name.setTextColor(if (!ended && side == topW) Color.WHITE else DIM)
            bot.name.text = (if (!ended && side != topW) "● " else "") + nm(!topW)
            bot.name.setTextColor(if (!ended && side != topW) Color.WHITE else DIM)
            val topLead = if (topW) diff else -diff
            top.cap.text = missing(!topW) + (if (topLead > 0) " +$topLead" else "")
            bot.cap.text = missing(topW) + (if (-topLead > 0) " +${-topLead}" else "")
            top.clock.visibility = if (timed) View.VISIBLE else View.GONE
            bot.clock.visibility = if (timed) View.VISIBLE else View.GONE
            top.clock.text = fmt(if (topW) wMs else bMs); bot.clock.text = fmt(if (topW) bMs else wMs)
            st.text = when {
                ended -> endTitle
                cfg.mode == 0 -> (if (side) t("دور الأبيض", "White to move") else t("دور الأسود", "Black to move")) + (if (chk) t(" - كش!", " - Check!") else "")
                thinking -> t("الكمبيوتر يفكر...", "Computer is thinking...")
                mine == side -> t("دورك", "Your turn") + (if (chk) t(" - كش!", " - Check!") else "")
                else -> t("دور الخصم", "Opponent's turn") + (if (chk) t(" - كش!", " - Check!") else "")
            }
            val sb = StringBuilder()
            g.sans.forEachIndexed { i, s -> if (i % 2 == 0) sb.append("${i / 2 + 1}. "); sb.append(s).append(' ') }
            mv.text = if (sb.isEmpty()) t("— لا توجد نقلات —", "— no moves yet —") else sb.toString()
            mvScroll.post { mvScroll.fullScroll(View.FOCUS_RIGHT) }
            bv.locked = ended
            bv.invalidate()
        }

        fun next(): GameCfg = GameCfg(cfg.mode, if (mine == null) null else !mine, cfg.conn, cfg.level, cfg.timeSec, cfg.incSec, cfg.peer)
        fun rematch() {
            if (cfg.mode == 2) {
                wantRematch = true; cfg.conn?.send("REMATCH")
                if (peerWants) startGame(next()) else toast(t("بانتظار موافقة الخصم...", "Waiting for your opponent..."))
            } else startGame(next())
        }

        fun showResult() {
            AlertDialog.Builder(this).setTitle(endTitle).setMessage(endReason)
                .setPositiveButton(t("إعادة اللعب", "Rematch")) { _, _ -> rematch() }
                .setNegativeButton(t("القائمة", "Menu")) { _, _ -> menu() }
                .setNeutralButton(t("مراجعة", "Review"), null).show()
        }

        // w: 1 white wins, 2 black wins, 0 draw
        fun endGame(w: Int, k: Int, send: Boolean) {
            if (ended) return
            ended = true; handler.removeCallbacksAndMessages(null)
            if (send && cfg.mode == 2) cfg.conn?.send("END $w $k")
            endReason = reasonText(k)
            endTitle = when {
                w == 0 -> t("تعادل", "Draw")
                cfg.mode == 0 -> if (w == 1) t("فاز الأبيض", "White wins") else t("فاز الأسود", "Black wins")
                (w == 1) == mine -> t("فزت! 🎉", "You win! 🎉")
                else -> t("خسرت", "You lost")
            }
            if (cfg.mode == 1) { if (w == 0) Cfg.draws += 1 else if ((w == 1) == mine) Cfg.wins += 1 else Cfg.losses += 1 }
            if (Cfg.sound) Sfx.play(3)
            refresh(); showResult()
        }

        lateinit var aiMove: () -> Unit
        val tick = object : Runnable {
            override fun run() {
                if (!alive() || ended) return
                val now = SystemClock.elapsedRealtime(); val d = now - lastT; lastT = now
                if (timed && g.moves.isNotEmpty()) {
                    if (g.whiteTurn) wMs -= d else bMs -= d
                    if (wMs <= 0 || bMs <= 0) { endGame(if (g.whiteTurn) 2 else 1, 3, true); return }
                    val topW = bv.flip
                    top.clock.text = fmt(if (topW) wMs else bMs); bot.clock.text = fmt(if (topW) bMs else wMs)
                }
                handler.postDelayed(this, 100)
            }
        }

        fun afterMove() {
            if (timed && g.moves.size > 1) { if (!g.whiteTurn) wMs += inc else bMs += inc }
            lastT = SystemClock.elapsedRealtime()
            if (cfg.mode == 0 && Cfg.autoFlip) bv.flip = !g.whiteTurn
            val chk = g.inCheck(g.whiteTurn)
            if (Cfg.sound) Sfx.play(if (chk) 2 else if (g.lastCapture) 1 else 0)
            if (Cfg.haptic) bv.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            val side = g.whiteTurn
            if (!g.hasMoves(side)) endGame(if (chk) (if (side) 2 else 1) else 0, if (chk) 0 else 1, true)
            else { val dr = g.drawReason(); if (dr != 0) endGame(0, dr, true) }
            refresh()
            if (!ended) { handler.removeCallbacks(tick); handler.postDelayed(tick, 100); aiMove() }
        }

        aiMove = {
            val ai = aiWhite
            if (ai != null && !ended && !thinking && g.whiteTurn == ai) {
                thinking = true; refresh()
                val snap = g.copy()
                Thread {
                    val m = AI.best(snap, cfg.level)
                    ui {
                        thinking = false
                        if (alive() && !ended && g.whiteTurn == ai && m != null) { bv.play(m); afterMove() }
                    }
                }.start()
            }
        }

        bv.onUserMove = { m ->
            cfg.conn?.send("M ${m.fr} ${m.fc} ${m.tr} ${m.tc} ${m.promo}")
            afterMove()
        }
        bv.onPromotion = { m ->
            val white = g.b[m.fr][m.fc].isUpperCase()
            var dlg: AlertDialog? = null
            val pv = PromoView(this, white) { pc -> dlg?.dismiss(); bv.commit(Move(m.fr, m.fc, m.tr, m.tc, pc)) }
            dlg = AlertDialog.Builder(this).setTitle(t("اختر القطعة", "Promote to")).setView(pv).show()
        }

        cfg.conn?.setHandler({ line ->
            val p = line.split(" ")
            ui {
                if (alive()) when (p[0]) {
                    "M" -> if (p.size >= 5 && !ended) {
                        val pr = if (p.size >= 6 && p[5].isNotEmpty()) p[5][0] else 'q'
                        bv.play(Move(p[1].toInt(), p[2].toInt(), p[3].toInt(), p[4].toInt(), pr)); afterMove()
                    }
                    "HI" -> if (p.size > 1) { cfg.peer = p[1].replace('_', ' '); refresh() }
                    "END" -> if (p.size >= 3) endGame(p[1].toInt(), p[2].toInt(), false)
                    "DRAW" -> if (!ended) AlertDialog.Builder(this).setMessage(t("خصمك يعرض التعادل. هل تقبل؟", "Your opponent offers a draw. Accept?"))
                        .setPositiveButton(t("قبول", "Accept")) { _, _ -> endGame(0, 4, true) }
                        .setNegativeButton(t("رفض", "Decline")) { _, _ -> cfg.conn?.send("DRAWNO") }.show()
                    "DRAWNO" -> toast(t("رفض الخصم التعادل", "Draw declined"))
                    "REMATCH" -> { peerWants = true; if (wantRematch) startGame(next()) else toast(t("الخصم يريد إعادة اللعب", "Your opponent wants a rematch")) }
                }
            }
        }, { ui { if (alive() && !ended) { toast(t("انقطع الاتصال", "Connection lost")) } } })

        // ----- actions -----
        fun undo() {
            if (ended || thinking || g.moves.isEmpty()) return
            g.undoMove()
            if (cfg.mode == 1 && mine != null && g.whiteTurn != mine && g.moves.isNotEmpty()) g.undoMove()
            bv.reset()
            if (cfg.mode == 0 && Cfg.autoFlip) bv.flip = !g.whiteTurn
            lastT = SystemClock.elapsedRealtime(); refresh(); aiMove()
        }
        fun hint() {
            if (ended || thinking || hinting || (mine != null && mine != g.whiteTurn)) return
            hinting = true; toast(t("جاري التفكير...", "Thinking..."))
            val snap = g.copy()
            Thread {
                val m = AI.best(snap, 3)
                ui { hinting = false; if (alive() && !ended) { bv.hint = m; bv.invalidate() } }
            }.start()
        }
        fun resign() {
            AlertDialog.Builder(this).setMessage(t("هل تريد الاستسلام؟", "Resign this game?"))
                .setPositiveButton(t("استسلام", "Resign")) { _, _ ->
                    val loserWhite = if (cfg.mode == 0) g.whiteTurn else mine == true
                    endGame(if (loserWhite) 2 else 1, 2, true)
                }.setNegativeButton(t("إلغاء", "Cancel"), null).show()
        }
        leaveGuard = {
            if (!ended && g.moves.isNotEmpty() && cfg.mode != 0) {
                AlertDialog.Builder(this).setMessage(t("الخروج وإنهاء اللعبة؟", "Leave and end this game?"))
                    .setPositiveButton(t("خروج", "Leave")) { _, _ -> menu() }.setNegativeButton(t("إلغاء", "Cancel"), null).show()
                true
            } else false
        }

        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        if (cfg.mode != 2) actions.addView(small(t("↶ تراجع", "↶ Undo")) { undo() })
        if (cfg.mode != 2) actions.addView(small(t("💡 تلميح", "💡 Hint")) { hint() })
        actions.addView(small(t("⇅ قلب", "⇅ Flip")) { bv.flip = !bv.flip; refresh() })
        if (cfg.mode == 2) actions.addView(small(t("½ تعادل", "½ Draw")) { if (!ended) { cfg.conn?.send("DRAW"); toast(t("تم إرسال العرض", "Offer sent")) } })
        actions.addView(small(t("🏳 استسلام", "🏳 Resign")) { if (!ended) resign() })
        actions.addView(small(t("☰ القائمة", "☰ Menu")) { val lg = leaveGuard; if (lg == null || !lg()) menu() })

        val l = page().apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8), dp(8), dp(8), dp(8)) }
        fun lp() = LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, dp(4), 0, dp(4)) }
        l.addView(top.box, lp())
        l.addView(bv, LinearLayout.LayoutParams(-1, -2))
        l.addView(bot.box, lp())
        l.addView(mvScroll, lp())
        l.addView(st, lp())
        l.addView(actions, lp())
        setContentView(scroll(l))
        refresh()
        if (aiWhite == true) aiMove()
    }
}
