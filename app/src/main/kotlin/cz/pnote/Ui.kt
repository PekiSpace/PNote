package cz.pnote

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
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
import android.widget.LinearLayout
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt

/** Vzhled PNote: měděná hnědá RAL 8004, akcenty RAL 5026 (modrá) a RAL 3032 (rubínová), písmo jen Regular. */
object P {
    const val BG = 0xFF945847.toInt()          // RAL 8004 Měděná hnědá
    const val SURFACE = 0xFF7F4A3B.toInt()     // tmavší měď – karty
    const val SURFACE_HI = 0xFF6E3F32.toInt()
    const val LINE = 0xFFA9705E.toInt()
    const val TEXT = 0xFFFFF6F1.toInt()
    const val DIM = 0xFFF1D5CA.toInt()
    const val BLUE = 0xFF0B2751.toInt()        // RAL 5026 Perleťová noční modrá
    const val RUBY = 0xFF7B1A24.toInt()        // RAL 3032 Perleťově rubínová
    const val ON_ACCENT = 0xFFFFFFFF.toInt()

    // Velikosti písma (sp)
    const val SIZE_NAME = 24f      // názvy
    const val SIZE_BIG = 28f       // velká čísla
    const val SIZE_ROW = 14f       // nadpisy karet, řádky
    const val SIZE_PILL = 12f      // pilulky, tlačítka
    const val SIZE_LABEL = 12f     // popisky

    lateinit var head: Typeface    // Space Grotesk Regular
    lateinit var body: Typeface    // Inter Regular

    fun init(ctx: Context) {
        if (::head.isInitialized) return
        head = ctx.resources.getFont(R.font.space_grotesk_regular)
        body = ctx.resources.getFont(R.font.inter_regular)
    }
}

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
            active -> rounded(P.BLUE, c.dpf(999))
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

/** Malý štítek s barevným pozadím. */
fun Context.chip(text: String, color: Int) = label(text, P.SIZE_LABEL, P.ON_ACCENT).apply {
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
    if (Build.VERSION.SDK_INT >= 30) {
        window.setDecorFitsSystemWindows(false)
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
    window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
        View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
        View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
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
