package com.chess.lan

import android.content.Context
import android.content.SharedPreferences
import android.graphics.*
import kotlin.reflect.KProperty

class IntPref(private val key: String, private val def: Int) {
    operator fun getValue(o: Any?, p: KProperty<*>): Int = Cfg.sp.getInt(key, def)
    operator fun setValue(o: Any?, p: KProperty<*>, v: Int) { Cfg.sp.edit().putInt(key, v).apply() }
}
class BoolPref(private val key: String, private val def: Boolean) {
    operator fun getValue(o: Any?, p: KProperty<*>): Boolean = Cfg.sp.getBoolean(key, def)
    operator fun setValue(o: Any?, p: KProperty<*>, v: Boolean) { Cfg.sp.edit().putBoolean(key, v).apply() }
}
class StrPref(private val key: String, private val def: String) {
    operator fun getValue(o: Any?, p: KProperty<*>): String = Cfg.sp.getString(key, def) ?: def
    operator fun setValue(o: Any?, p: KProperty<*>, v: String) { Cfg.sp.edit().putString(key, v).apply() }
}

/** All persisted settings. */
object Cfg {
    lateinit var sp: SharedPreferences
    fun init(c: Context) { sp = c.getSharedPreferences("chess_cfg", Context.MODE_PRIVATE) }
    var boardTheme by IntPref("bt", 0)
    var pieceSet by IntPref("ps", 1)
    var pieceColors by IntPref("pc", 0)
    var accent by IntPref("ac", 0)
    var anim by IntPref("an", 1)
    var lang by IntPref("lg", 0)
    var sound by BoolPref("snd", true)
    var haptic by BoolPref("hap", true)
    var legalDots by BoolPref("dots", true)
    var coords by BoolPref("crd", true)
    var lastHL by BoolPref("lhl", true)
    var autoQueen by BoolPref("aq", false)
    var autoFlip by BoolPref("af", false)
    var name by StrPref("name", "")
    var aiLevel by IntPref("lvl", 2)
    var colorSel by IntPref("col", 0)
    var timeIdx by IntPref("tim", 0)
    var wins by IntPref("w", 0)
    var losses by IntPref("l", 0)
    var draws by IntPref("d", 0)
}

class BT(val ar: String, val en: String, val light: Int, val dark: Int)
val BOARDS = listOf(
    BT("كلاسيك", "Classic", 0xFFF0D9B5.toInt(), 0xFFB58863.toInt()),
    BT("أخضر", "Green", 0xFFEEEED2.toInt(), 0xFF769656.toInt()),
    BT("أزرق", "Blue", 0xFFDEE3E6.toInt(), 0xFF8CA2AD.toInt()),
    BT("بنفسجي", "Purple", 0xFFE8E0F0.toInt(), 0xFF9272B8.toInt()),
    BT("رخام", "Marble", 0xFFE4E4E4.toInt(), 0xFF8E8E8E.toInt()),
    BT("مرجان", "Coral", 0xFFFBE3D6.toInt(), 0xFFD9775A.toInt()),
    BT("ليلي", "Night", 0xFF6D7A8C.toInt(), 0xFF2F3A4A.toInt())
)

class PC(val ar: String, val en: String, val wTop: Int, val wBot: Int, val wLine: Int, val bTop: Int, val bBot: Int, val bLine: Int)
val SCHEMES = listOf(
    PC("كلاسيك", "Classic", 0xFFFFFFFF.toInt(), 0xFFD5D5D5.toInt(), 0xFF3A2A1A.toInt(), 0xFF5E5E5E.toInt(), 0xFF141414.toInt(), 0xFF9E9E9E.toInt()),
    PC("ذهبي وكحلي", "Gold & Navy", 0xFFFFE8A3.toInt(), 0xFFE0B23C.toInt(), 0xFF6B4E0A.toInt(), 0xFF4B63A0.toInt(), 0xFF1B2A4D.toInt(), 0xFFA9BCE8.toInt()),
    PC("أحمر وأزرق", "Red & Blue", 0xFFFF8A80.toInt(), 0xFFD32F2F.toInt(), 0xFF5A0F0F.toInt(), 0xFF82B1FF.toInt(), 0xFF2962FF.toInt(), 0xFF0D1F5A.toInt()),
    PC("نعناعي وفحمي", "Mint & Charcoal", 0xFFE0F7F0.toInt(), 0xFF9FE0C8.toInt(), 0xFF1F5E4B.toInt(), 0xFF6D7B8A.toInt(), 0xFF2B343D.toInt(), 0xFFB0BEC5.toInt()),
    PC("تباين عالٍ", "High contrast", 0xFFFFFFFF.toInt(), 0xFFFFFFFF.toInt(), 0xFF000000.toInt(), 0xFF000000.toInt(), 0xFF000000.toInt(), 0xFFFFFFFF.toInt())
)
val ACCENTS = listOf(0xFF81B64C.toInt(), 0xFF4C9BE8.toInt(), 0xFFF29F3A.toInt(), 0xFFA878E0.toInt(), 0xFFE5534B.toInt())
val ACCENT_NAMES = listOf("أخضر" to "Green", "أزرق" to "Blue", "برتقالي" to "Orange", "بنفسجي" to "Purple", "أحمر" to "Red")

/** Draws a piece in the selected style inside the square at (x, y) of size s. */
object PieceArt {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val corner = CornerPathEffect(3f)
    private var cached = -1
    private var ws: Shader? = null
    private var bs: Shader? = null

    private fun ensure() {
        val i = Cfg.pieceColors.coerceIn(0, SCHEMES.size - 1)
        if (i != cached) {
            val s = SCHEMES[i]
            ws = LinearGradient(0f, 10f, 0f, 90f, s.wTop, s.wBot, Shader.TileMode.CLAMP)
            bs = LinearGradient(0f, 10f, 0f, 90f, s.bTop, s.bBot, Shader.TileMode.CLAMP)
            cached = i
        }
    }

    fun draw(c: Canvas, ch: Char, x: Float, y: Float, s: Float) {
        ensure()
        val sc = SCHEMES[cached]
        val white = ch.isUpperCase()
        val lp = ch.lowercaseChar()
        val sh = if (white) ws else bs
        val line = if (white) sc.wLine else sc.bLine
        c.save(); c.translate(x, y); c.scale(s / 100f, s / 100f)
        when (Cfg.pieceSet) {
            2 -> letter(c, lp, white, sh, line)
            0 -> glyph(c, lp, sh, line)
            else -> vector(c, lp, sh, line)
        }
        c.restore()
    }

    private fun shapes(c: Canvas, v: VP) {
        for (poly in v.polys) {
            path.reset(); path.moveTo(poly[0], poly[1])
            var i = 2
            while (i < poly.size) { path.lineTo(poly[i], poly[i + 1]); i += 2 }
            path.close(); c.drawPath(path, paint)
        }
        for (ci in v.circs) c.drawCircle(ci[0], ci[1], ci[2], paint)
    }

    private fun vector(c: Canvas, lp: Char, sh: Shader?, line: Int) {
        val v = VPIECES[lp] ?: return
        paint.pathEffect = corner; paint.style = Paint.Style.FILL
        c.save(); c.translate(1.2f, 2f)
        paint.shader = null; paint.color = 0x40000000; shapes(c, v)
        c.restore()
        paint.shader = sh; paint.color = Color.WHITE; shapes(c, v)
        paint.shader = null; paint.style = Paint.Style.STROKE; paint.strokeWidth = 2.2f; paint.color = line
        shapes(c, v)
        paint.strokeCap = Paint.Cap.ROUND; paint.strokeWidth = 2.6f
        for (l in v.lines) c.drawLine(l[0], l[1], l[2], l[3], paint)
        paint.pathEffect = null; paint.style = Paint.Style.FILL
    }

    private fun glyph(c: Canvas, lp: Char, sh: Shader?, line: Int) {
        val t = when (lp) { 'k' -> "\u265A"; 'q' -> "\u265B"; 'r' -> "\u265C"; 'b' -> "\u265D"; 'n' -> "\u265E"; else -> "\u265F" } + "\uFE0E"
        paint.textAlign = Paint.Align.CENTER; paint.textSize = 82f; paint.style = Paint.Style.FILL
        paint.shader = null; paint.color = 0x55000000
        c.drawText(t, 52f, 80.5f, paint)
        paint.shader = sh; paint.color = Color.WHITE
        c.drawText(t, 50f, 78f, paint)
        paint.shader = null; paint.style = Paint.Style.STROKE; paint.strokeWidth = 2.6f; paint.color = line
        c.drawText(t, 50f, 78f, paint)
        paint.style = Paint.Style.FILL
    }

    private fun letter(c: Canvas, lp: Char, white: Boolean, sh: Shader?, line: Int) {
        paint.pathEffect = null; paint.style = Paint.Style.FILL
        paint.shader = null; paint.color = 0x40000000
        c.drawCircle(51.2f, 52.5f, 40f, paint)
        paint.shader = sh; paint.color = Color.WHITE
        c.drawCircle(50f, 50f, 40f, paint)
        paint.shader = null; paint.style = Paint.Style.STROKE; paint.strokeWidth = 3f; paint.color = line
        c.drawCircle(50f, 50f, 40f, paint)
        paint.style = Paint.Style.FILL; paint.color = line
        paint.textAlign = Paint.Align.CENTER; paint.textSize = 50f; paint.typeface = Typeface.DEFAULT_BOLD
        val fm = paint.fontMetrics
        c.drawText(lp.uppercaseChar().toString(), 50f, 50f - (fm.ascent + fm.descent) / 2, paint)
        paint.typeface = Typeface.DEFAULT
    }
}
