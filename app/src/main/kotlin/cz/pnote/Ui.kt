package cz.pnote

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt

/** Vzhled PNote: tmavý nebo světlý motiv, akcenty RAL 5026 (modrá) a RAL 3032 (rubínová), písmo jen Regular. */
object P {
    const val BLUE = 0xFF0B2751.toInt()        // RAL 5026 Perleťová noční modrá
    const val RUBY = 0xFF7B1A24.toInt()        // RAL 3032 Perleťově rubínová
    const val ON_ACCENT = 0xFFFFFFFF.toInt()

    // Barvy podle motivu (Nastavení › Vzhled)
    var BG = 0
        private set
    var SURFACE = 0
        private set
    var SURFACE_HI = 0
        private set
    var LINE = 0
        private set
    var TEXT = 0
        private set
    var DIM = 0
        private set
    var light = false
        private set

    /** vlastní obrázek pozadí, null = barva motivu */
    var background: Bitmap? = null
        private set

    /** zvýší se po každé změně vzhledu – otevřené obrazovky se podle toho překreslí */
    var version = 0
        private set

    // Velikosti písma (sp)
    // (násobí se volbou Nastavení › Vzhled › Velikost písma)
    var scale = 1f
        private set
    val SIZE_NAME get() = 24f * scale      // názvy
    val SIZE_BIG get() = 28f * scale       // velká čísla
    val SIZE_ROW get() = 14f * scale       // nadpisy karet, řádky
    val SIZE_PILL get() = 12f * scale      // pilulky, tlačítka
    val SIZE_LABEL get() = 12f * scale     // popisky

    /** motiv aktivity – hlavně barva kurzoru a výběru textu */
    val themeRes get() = if (light) R.style.Theme_PNote_Light else R.style.Theme_PNote_Dark

    lateinit var head: Typeface    // Space Grotesk Regular
    lateinit var body: Typeface    // Inter Regular

    fun init(ctx: Context) {
        if (::head.isInitialized) return
        head = ctx.resources.getFont(R.font.space_grotesk_regular)
        body = ctx.resources.getFont(R.font.inter_regular)
        reload(ctx)
    }

    fun reload(ctx: Context) {
        val prefs = Prefs(ctx)
        light = prefs.lightTheme
        scale = prefs.fontScale
        if (light) {
            BG = 0xFFF3F3F6.toInt()
            SURFACE = 0xFFFFFFFF.toInt()
            SURFACE_HI = 0xFFE6E6EC.toInt()
            LINE = 0xFFD3D3DB.toInt()
            TEXT = 0xFF15151A.toInt()
            DIM = 0xFF5C5C68.toInt()
        } else {
            BG = 0xFF111114.toInt()
            SURFACE = 0xFF1D1D22.toInt()
            SURFACE_HI = 0xFF2A2A31.toInt()
            LINE = 0xFF34343C.toInt()
            TEXT = 0xFFF2F2F5.toInt()
            DIM = 0xFFA6A6B2.toInt()
        }
        background = if (prefs.customBg) Backgrounds.load(ctx) else null
        version++
    }
}

/** Obrázek roztažený přes celou plochu (ořez na střed) + lehké ztmavení/zesvětlení kvůli čitelnosti. */
class CropDrawable(private val bmp: Bitmap, private val overlay: Int) : Drawable() {
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val m = Matrix()

    override fun draw(canvas: Canvas) {
        val b = bounds
        if (b.isEmpty) return
        val s = max(b.width() / bmp.width.toFloat(), b.height() / bmp.height.toFloat())
        m.reset()
        m.setScale(s, s)
        m.postTranslate(b.left + (b.width() - bmp.width * s) / 2f, b.top + (b.height() - bmp.height * s) / 2f)
        canvas.save()
        canvas.clipRect(b)
        canvas.drawBitmap(bmp, m, paint)
        canvas.drawColor(overlay)
        canvas.restore()
    }

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(colorFilter: ColorFilter?) {}
    @Deprecated("Drawable API")
    override fun getOpacity(): Int = PixelFormat.OPAQUE
}

fun appBackground(): Drawable =
    P.background?.let { CropDrawable(it, if (P.light) 0x66FFFFFF else 0x66000000) } ?: ColorDrawable(P.BG)

const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

fun Context.dp(v: Int): Int = (v * resources.displayMetrics.density).roundToInt()
fun Context.dpf(v: Int): Float = v * resources.displayMetrics.density

fun lp(w: Int, h: Int, weight: Float = 0f) = LinearLayout.LayoutParams(w, h, weight)

fun rounded(color: Int, radius: Float, strokeColor: Int = 0, strokeWidth: Int = 0) =
    GradientDrawable().apply {
        setColor(color)
        cornerRadius = radius
        if (strokeWidth > 0) setStroke(strokeWidth, strokeColor)
    }

fun ripple(content: Drawable) = RippleDrawable(ColorStateList.valueOf(0x22FFFFFF), content, null)

fun Context.label(text: CharSequence, sizeSp: Float, color: Int = P.TEXT, head: Boolean = false) =
    TextView(this).apply {
        this.text = text
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
        setTextColor(color)
        typeface = if (head) P.head else P.body
    }

fun TextView.stylePill(active: Boolean, danger: Boolean = false) {
    val c = context
    setTextColor(if (active || danger) P.ON_ACCENT else P.TEXT)
    background = ripple(
        when {
            active -> if (P.light) rounded(P.BLUE, c.dpf(999)) else rounded(P.BLUE, c.dpf(999), 0xFF3A5A8C.toInt(), c.dp(1))
            danger -> rounded(P.RUBY, c.dpf(999))
            else -> rounded(P.SURFACE, c.dpf(999), P.LINE, c.dp(1))
        }
    )
}

fun Context.pill(text: String, active: Boolean = false, danger: Boolean = false, onClick: () -> Unit) =
    label(text, P.SIZE_PILL).apply {
        gravity = Gravity.CENTER
        maxLines = 1
        setPadding(dp(14), dp(8), dp(14), dp(8))
        stylePill(active, danger)
        setOnClickListener { onClick() }
    }

/** Kurzor v barvě textu – je vidět na motivu i na vlastním obrázku. */
fun EditText.styleCursor() {
    if (Build.VERSION.SDK_INT >= 29) {
        val w = (2 * resources.displayMetrics.density).roundToInt()
        setTextCursorDrawable(GradientDrawable().apply {
            setColor(P.TEXT)
            setSize(w, 0)
        })
    }
}

/** Malý štítek s barevným pozadím. */
fun Context.chip(text: String, color: Int, fg: Int = P.ON_ACCENT) = label(text, P.SIZE_LABEL, fg).apply {
    background = rounded(color, dpf(999))
    setPadding(dp(8), dp(2), dp(8), dp(3))
}

/** Zaškrtávací políčko kontrolního seznamu. */
fun Context.checkBox(checked: Boolean, onClick: () -> Unit) = label(if (checked) "✓" else "", P.SIZE_LABEL, P.ON_ACCENT).apply {
    gravity = Gravity.CENTER
    includeFontPadding = false
    background = if (checked) rounded(P.BLUE, dpf(6)) else rounded(0, dpf(6), P.TEXT, dp(2))
    contentDescription = if (checked) "Hotovo" else "Nehotovo"
    setOnClickListener { onClick() }
}

/** Obsah pod systémovými lištami a klávesnicí (edge-to-edge na všech verzích). */
fun Activity.edgeToEdge(root: View) {
    root.background = appBackground()
    window.setBackgroundDrawable(ColorDrawable(P.BG))
    if (Build.VERSION.SDK_INT >= 30) {
        window.setDecorFitsSystemWindows(false)
        val light = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
            WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
        window.insetsController?.setSystemBarsAppearance(if (P.light) light else 0, light)
    } else {
        legacyFullscreenFlags()
    }
    val l0 = root.paddingLeft
    val t0 = root.paddingTop
    val r0 = root.paddingRight
    val b0 = root.paddingBottom
    root.setOnApplyWindowInsetsListener { v, insets ->
        val s = barInsets(insets)
        v.setPadding(l0 + s[0], t0 + s[1], r0 + s[2], b0 + s[3])
        insets
    }
    root.requestApplyInsets()
}

@Suppress("DEPRECATION")
private fun Activity.legacyFullscreenFlags() {
    var flags = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
        View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
        View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
    if (P.light) flags = flags or View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
    window.decorView.systemUiVisibility = flags
}

@Suppress("DEPRECATION")
private fun barInsets(insets: WindowInsets): IntArray =
    if (Build.VERSION.SDK_INT >= 30) {
        val s = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
        val ime = insets.getInsets(WindowInsets.Type.ime())
        intArrayOf(s.left, s.top, s.right, max(s.bottom, ime.bottom))
    } else {
        intArrayOf(
            insets.systemWindowInsetLeft, insets.systemWindowInsetTop,
            insets.systemWindowInsetRight, insets.systemWindowInsetBottom
        )
    }

class SheetItem(val label: String, val danger: Boolean = false, val action: () -> Unit)

/** Jednoduchá nabídka ve vzhledu P místo systémového dialogu. */
fun Activity.sheet(title: String?, items: List<SheetItem>) {
    val d = Dialog(this)
    d.requestWindowFeature(Window.FEATURE_NO_TITLE)
    val box = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = rounded(P.SURFACE, dpf(20), P.LINE, dp(1))
        setPadding(dp(8), dp(14), dp(8), dp(8))
    }
    if (!title.isNullOrBlank()) {
        box.addView(label(title, P.SIZE_LABEL, P.DIM).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(12), 0, dp(12), dp(8))
        })
    }
    for (item in items) {
        box.addView(label(item.label, P.SIZE_ROW, P.TEXT).apply {
            setPadding(dp(12), dp(13), dp(12), dp(13))
            background = ripple(rounded(if (item.danger) P.RUBY else Color.TRANSPARENT, dpf(12)))
            setOnClickListener {
                d.dismiss()
                item.action()
            }
        }, lp(MATCH, WRAP).apply { if (item.danger) { topMargin = dp(4); bottomMargin = dp(4) } })
    }
    d.setContentView(box)
    d.show()
    d.window?.apply {
        setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        setLayout(resources.displayMetrics.widthPixels - dp(48), WRAP)
    }
}

/**
 * Dotaz na heslo ve vzhledu P. S [confirm] se heslo zadává dvakrát.
 * Prázdné heslo jde potvrdit, jen když [allowEmpty].
 */
fun Activity.askPassword(
    title: String,
    note: String?,
    okLabel: String,
    confirm: Boolean,
    allowEmpty: Boolean,
    onOk: (String) -> Unit
) {
    val d = Dialog(this)
    d.requestWindowFeature(Window.FEATURE_NO_TITLE)
    val box = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = rounded(P.SURFACE, dpf(20), P.LINE, dp(1))
        setPadding(dp(18), dp(16), dp(18), dp(14))
    }
    box.addView(label(title, P.SIZE_ROW, P.TEXT, head = true))
    if (!note.isNullOrBlank()) {
        box.addView(label(note, P.SIZE_LABEL, P.DIM).apply { setLineSpacing(dpf(2), 1f) },
            lp(MATCH, WRAP).apply { topMargin = dp(4) })
    }
    fun field(hintText: String) = EditText(this).apply {
        styleCursor()
        hint = hintText
        setHintTextColor(P.DIM)
        setTextColor(P.TEXT)
        textSize = P.SIZE_ROW
        typeface = P.body
        isSingleLine = true
        inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
        background = rounded(P.SURFACE_HI, dpf(12), P.LINE, dp(1))
        setPadding(dp(12), dp(10), dp(12), dp(10))
    }
    val pw = field("Heslo")
    box.addView(pw, lp(MATCH, WRAP).apply { topMargin = dp(12) })
    val pw2 = if (confirm) field("Heslo znovu").also {
        box.addView(it, lp(MATCH, WRAP).apply { topMargin = dp(8) })
    } else null
    val err = label("", P.SIZE_LABEL, P.TEXT).apply { visibility = View.GONE }
    box.addView(err, lp(MATCH, WRAP).apply { topMargin = dp(6) })

    val row = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.END
    }
    row.addView(pill("Zrušit") { d.dismiss() }, lp(WRAP, WRAP).apply { rightMargin = dp(8) })
    row.addView(pill(okLabel, active = true) {
        val a = pw.text.toString()
        val problem = when {
            a.isEmpty() && !allowEmpty -> "Zadej heslo"
            pw2 != null && a != pw2.text.toString() -> "Hesla se neshodují"
            else -> null
        }
        if (problem != null) {
            err.text = problem
            err.visibility = View.VISIBLE
        } else {
            d.dismiss()
            onOk(a)
        }
    })
    box.addView(row, lp(MATCH, WRAP).apply { topMargin = dp(12) })

    d.setContentView(box)
    d.show()
    d.window?.apply {
        setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        setLayout(resources.displayMetrics.widthPixels - dp(48), WRAP)
        setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        if (Prefs(this@askPassword).lockOn) addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
    }
    pw.requestFocus()
}

/** Smíchá barvu [a] s [b] v poměru [t] (0 = a, 1 = b). */
fun blend(a: Int, b: Int, t: Float): Int {
    fun ch(x: Int, y: Int) = (x + (y - x) * t).roundToInt().coerceIn(0, 255)
    return Color.argb(
        255,
        ch(Color.red(a), Color.red(b)),
        ch(Color.green(a), Color.green(b)),
        ch(Color.blue(a), Color.blue(b))
    )
}

/** Prázdný dialog ve vzhledu P s nadpisem a poznámkou; obsah se přidá do vráceného boxu. */
fun Activity.dialogBox(title: String, note: String?): Pair<Dialog, LinearLayout> {
    val d = Dialog(this)
    d.requestWindowFeature(Window.FEATURE_NO_TITLE)
    val box = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = rounded(P.SURFACE, dpf(20), P.LINE, dp(1))
        setPadding(dp(18), dp(16), dp(18), dp(14))
    }
    box.addView(label(title, P.SIZE_ROW, P.TEXT, head = true))
    if (!note.isNullOrBlank()) {
        box.addView(label(note, P.SIZE_LABEL, P.DIM).apply { setLineSpacing(dpf(2), 1f) },
            lp(MATCH, WRAP).apply { topMargin = dp(4) })
    }
    d.setContentView(box)
    return d to box
}

/** Tlačítka Zrušit / [okLabel] na konec dialogu. */
fun Activity.dialogButtons(d: Dialog, box: LinearLayout, okLabel: String, onOk: () -> Unit) {
    val row = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.END
    }
    row.addView(pill("Zrušit") { d.dismiss() }, lp(WRAP, WRAP).apply { rightMargin = dp(8) })
    row.addView(pill(okLabel, active = true) {
        d.dismiss()
        onOk()
    })
    box.addView(row, lp(MATCH, WRAP).apply { topMargin = dp(14) })
}

fun Activity.showDialog(d: Dialog, keyboard: Boolean = false) {
    d.show()
    d.window?.apply {
        setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        setLayout(resources.displayMetrics.widthPixels - dp(48), WRAP)
        if (keyboard) setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        if (Prefs(this@showDialog).lockOn) addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
    }
}

/** Výběr barvy poznámky – kolečka, vybrané má obrys. */
fun Activity.colorPicker(current: Int, onPick: (Int) -> Unit) {
    val (d, box) = dialogBox("Barva", null)
    val row = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
    }
    for (i in 0 until NoteColors.count) {
        val c = NoteColors.of(i)
        val dot = label(if (i == 0) "–" else "", P.SIZE_ROW, P.DIM).apply {
            gravity = Gravity.CENTER
            includeFontPadding = false
            background = rounded(
                if (i == 0) P.SURFACE_HI else c, dpf(999),
                if (i == current) P.TEXT else P.LINE, dp(if (i == current) 3 else 1)
            )
            contentDescription = NoteColors.names[i]
            setOnClickListener {
                d.dismiss()
                onPick(i)
            }
        }
        row.addView(dot, lp(dp(32), dp(32)).apply { setMargins(dp(4), 0, dp(4), 0) })
    }
    box.addView(row, lp(MATCH, WRAP).apply { topMargin = dp(16); bottomMargin = dp(6) })
    showDialog(d)
}

object Fmt {
    private val cs: Locale = Locale.forLanguageTag("cs-CZ")

    fun date(ms: Long): String {
        val d = Date(ms)
        val c = Calendar.getInstance().apply { timeInMillis = ms }
        val today = Calendar.getInstance()
        val yesterday = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, -1) }
        val time = SimpleDateFormat("H:mm", cs).format(d)
        return when {
            sameDay(c, today) -> "dnes $time"
            sameDay(c, yesterday) -> "včera $time"
            c.get(Calendar.YEAR) == today.get(Calendar.YEAR) ->
                SimpleDateFormat("d. M.", cs).format(d) + " " + time
            else -> SimpleDateFormat("d. M. yyyy", cs).format(d)
        }
    }

    fun fileDate(ms: Long): String = SimpleDateFormat("yyyy-MM-dd", cs).format(Date(ms))

    private fun sameDay(a: Calendar, b: Calendar) =
        a.get(Calendar.YEAR) == b.get(Calendar.YEAR) &&
            a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR)

    fun notes(n: Int) = "$n " + when {
        n == 1 -> "poznámka"
        n in 2..4 -> "poznámky"
        else -> "poznámek"
    }

    fun items(n: Int) = "$n " + when {
        n == 1 -> "položka"
        n in 2..4 -> "položky"
        else -> "položek"
    }

    fun chars(n: Int) = "$n " + when {
        n == 1 -> "znak"
        n in 2..4 -> "znaky"
        else -> "znaků"
    }
}
