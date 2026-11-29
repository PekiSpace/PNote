package cz.pnote

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.text.Collator
import java.util.Locale

class MainActivity : Activity() {

    private enum class Filter(val label: String) { ALL("Vše"), PINNED("Připnuté"), TRASH("Koš") }

    private lateinit var db: NoteDb
    private lateinit var prefs: Prefs
    private lateinit var list: LinearLayout
    private lateinit var count: TextView
    private lateinit var search: EditText
    private lateinit var pills: LinearLayout
    private lateinit var fab: TextView
    private var filter = Filter.ALL

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        P.init(this)
        db = NoteDb.get(this)
        prefs = Prefs(this)

        val root = FrameLayout(this).apply { setBackgroundColor(P.BG) }

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), 0)
        }

        // Hlavička
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(label("PNote", P.SIZE_NAME, P.TEXT, head = true), lp(0, WRAP, 1f))
        header.addView(pill("Nastavení") {
            startActivity(Intent(this, SettingsActivity::class.java))
        })
        col.addView(header, lp(MATCH, WRAP))

        count = label("", P.SIZE_LABEL, P.DIM)
        col.addView(count, lp(MATCH, WRAP).apply { topMargin = dp(4) })

        // Hledání
        search = EditText(this).apply {
            hint = "Hledat v poznámkách"
            setHintTextColor(P.DIM)
            setTextColor(P.TEXT)
            textSize = P.SIZE_ROW
            typeface = P.body
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT
            background = rounded(P.SURFACE, dpf(14), P.LINE, dp(1))
            setPadding(dp(14), dp(11), dp(14), dp(11))
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) = refresh()
            })
        }
        col.addView(search, lp(MATCH, WRAP).apply { topMargin = dp(14) })

        // Filtry
        pills = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val pillScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(pills)
        }
        col.addView(pillScroll, lp(MATCH, WRAP).apply { topMargin = dp(12); bottomMargin = dp(6) })

        // Seznam
        list = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(6), 0, dp(96))
        }
        val scroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            clipToPadding = false
            addView(list, FrameLayout.LayoutParams(MATCH, WRAP))
        }
        col.addView(scroll, lp(MATCH, 0, 1f))

        root.addView(col, FrameLayout.LayoutParams(MATCH, MATCH))

        // Tlačítko nové poznámky
        fab = label("+", P.SIZE_BIG, P.ON_SKY, head = true).apply {
            gravity = Gravity.CENTER
            includeFontPadding = false
            background = ripple(rounded(P.SKY, dpf(18)))
            elevation = dpf(6)
            contentDescription = "Nová poznámka"
            setOnClickListener { startActivity(Intent(this@MainActivity, EditorActivity::class.java)) }
        }
        root.addView(fab, FrameLayout.LayoutParams(dp(60), dp(60)).apply {
            gravity = Gravity.BOTTOM or Gravity.END
            rightMargin = dp(20)
            bottomMargin = dp(20)
        })

        setContentView(root)
        edgeToEdge(root)
    }

    override fun onResume() {
        super.onResume()
        if (prefs.autoPurge) db.purgeTrash(30)
        refresh()
    }

    private fun renderPills() {
        pills.removeAllViews()
        for (f in Filter.values()) {
            pills.addView(pill(f.label, active = f == filter) {
                filter = f
                refresh()
            }, lp(WRAP, WRAP).apply { rightMargin = dp(8) })
        }
    }

    private fun refresh() {
        renderPills()
        val all = db.all()
        val q = search.text.toString().trim().lowercase(Locale.ROOT)

        var notes = when (filter) {
            Filter.ALL -> all.filter { !it.inTrash }
            Filter.PINNED -> all.filter { !it.inTrash && it.pinned }
            Filter.TRASH -> all.filter { it.inTrash }
        }
        if (q.isNotEmpty()) {
            notes = notes.filter {
                it.title.lowercase(Locale.ROOT).contains(q) || it.body.lowercase(Locale.ROOT).contains(q)
            }
        }
        notes = sorted(notes)

        val active = all.count { !it.inTrash }
        count.text = if (filter == Filter.TRASH) {
            "V koši: " + Fmt.notes(notes.size) + if (prefs.autoPurge) " · mažou se po 30 dnech" else ""
        } else {
            Fmt.notes(active)
        }
        fab.visibility = if (filter == Filter.TRASH) View.GONE else View.VISIBLE

        list.removeAllViews()

        if (filter == Filter.TRASH && notes.isNotEmpty()) {
            val row = LinearLayout(this).apply { gravity = Gravity.END }
            row.addView(pill("Vysypat koš", danger = true) { confirmEmptyTrash() })
            list.addView(row, lp(MATCH, WRAP).apply { bottomMargin = dp(10) })
        }

        if (notes.isEmpty()) {
            val msg = when {
                q.isNotEmpty() -> "Nic nenalezeno"
                filter == Filter.TRASH -> "Koš je prázdný"
                filter == Filter.PINNED -> "Žádné připnuté poznámky"
                else -> "Zatím žádné poznámky.\nNovou přidáš tlačítkem +"
            }
            list.addView(label(msg, P.SIZE_ROW, P.DIM).apply {
                gravity = Gravity.CENTER
                setPadding(0, dp(48), 0, 0)
            }, lp(MATCH, WRAP))
            return
        }

        for (n in notes) list.addView(card(n), lp(MATCH, WRAP).apply { bottomMargin = dp(10) })
    }

    private fun sorted(notes: List<Note>): List<Note> {
        val byField: List<Note> = when (prefs.sort) {
            "created" -> notes.sortedByDescending { it.created }
            "title" -> {
                val col = Collator.getInstance(Locale.forLanguageTag("cs-CZ"))
                notes.sortedWith { a, b -> col.compare(displayTitle(a), displayTitle(b)) }
            }
            else -> notes.sortedByDescending { it.updated }
        }
        return if (filter == Filter.TRASH) byField else byField.sortedByDescending { it.pinned }
    }

    private fun displayTitle(n: Note): String =
        n.title.trim().ifEmpty { n.body.trim().lineSequence().firstOrNull()?.trim().orEmpty() }

    private fun card(n: Note): View {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = ripple(
                rounded(P.SURFACE, dpf(16), if (n.pinned && !n.inTrash) P.SKY else P.LINE, dp(1))
            )
        }

        val hasTitle = n.title.isNotBlank()
        val title = if (hasTitle) n.title.trim() else displayTitle(n)
        val preview = if (hasTitle) n.body.trim()
        else n.body.trim().lineSequence().drop(1).joinToString("\n").trim()

        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        top.addView(label(title.ifEmpty { "Bez názvu" }, P.SIZE_ROW, P.TEXT, head = true).apply {
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }, lp(0, WRAP, 1f))
        if (n.pinned && !n.inTrash) {
            top.addView(label("Připnuto", P.SIZE_LABEL, P.SKY), lp(WRAP, WRAP).apply { leftMargin = dp(8) })
        }
        box.addView(top, lp(MATCH, WRAP))

        if (preview.isNotEmpty()) {
            box.addView(label(preview.take(400), P.SIZE_LABEL, P.DIM).apply {
                maxLines = 4
                ellipsize = TextUtils.TruncateAt.END
                setLineSpacing(dpf(2), 1f)
            }, lp(MATCH, WRAP).apply { topMargin = dp(6) })
        }

        val dateText = if (n.inTrash) "V koši od " + Fmt.date(n.trashed) else Fmt.date(n.updated)
        box.addView(label(dateText, P.SIZE_LABEL, P.DIM), lp(MATCH, WRAP).apply { topMargin = dp(8) })

        box.setOnClickListener {
            if (n.inTrash) trashMenu(n) else open(n)
        }
        box.setOnLongClickListener {
            if (n.inTrash) trashMenu(n) else noteMenu(n)
            true
        }
        return box
    }

    private fun open(n: Note) {
        startActivity(Intent(this, EditorActivity::class.java).putExtra(EditorActivity.EXTRA_ID, n.id))
    }

    private fun noteMenu(n: Note) {
        sheet(displayTitle(n).ifEmpty { "Bez názvu" }, listOf(
            SheetItem("Otevřít") { open(n) },
            SheetItem(if (n.pinned) "Odepnout" else "Připnout") {
                n.pinned = !n.pinned
                db.save(n)
                refresh()
            },
            SheetItem("Sdílet") { share(n) },
            SheetItem("Přesunout do koše", danger = true) {
                n.trashed = System.currentTimeMillis()
                db.save(n)
                refresh()
                Toast.makeText(this, "Přesunuto do koše", Toast.LENGTH_SHORT).show()
            }
        ))
    }

    private fun trashMenu(n: Note) {
        sheet(displayTitle(n).ifEmpty { "Bez názvu" }, listOf(
            SheetItem("Obnovit") {
                n.trashed = 0
                db.save(n)
                refresh()
            },
            SheetItem("Smazat natrvalo", danger = true) {
                db.delete(n.id)
                refresh()
            }
        ))
    }

    private fun confirmEmptyTrash() {
        sheet("Vysypat koš? Poznámky už nepůjde obnovit.", listOf(
            SheetItem("Vysypat koš", danger = true) {
                db.emptyTrash()
                refresh()
            },
            SheetItem("Zrušit") {}
        ))
    }

    private fun share(n: Note) {
        val text = listOf(n.title.trim(), n.body.trim()).filter { it.isNotEmpty() }.joinToString("\n\n")
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
            if (n.title.isNotBlank()) putExtra(Intent.EXTRA_SUBJECT, n.title.trim())
        }
        startActivity(Intent.createChooser(send, "Sdílet poznámku"))
    }
}
