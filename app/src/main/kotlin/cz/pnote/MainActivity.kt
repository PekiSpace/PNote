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
    private var themeVersion = 0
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
        setTheme(P.themeRes)
        themeVersion = P.version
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
                styleCursor()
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

        // Filtry + přepínač seznam / dlaždice
        pills = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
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

        // Nová poznámka (podržením nový kontrolní seznam)
        fab = label("+", P.SIZE_BIG, P.ON_ACCENT, head = true).apply {
            gravity = Gravity.CENTER
            includeFontPadding = false
            background = ripple(rounded(P.BLUE, dpf(18)))
            elevation = dpf(6)
            contentDescription = "Nová poznámka"
            setOnClickListener { newNote(false) }
            setOnLongClickListener {
                newNote(true)
                true
            }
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
        if (themeVersion != P.version) {
            recreate()
            return
        }
        if (prefs.autoPurge) db.purgeTrash(30)
        refresh()
    }

    private fun newNote(checklist: Boolean) {
        startActivity(Intent(this, EditorActivity::class.java).putExtra(EditorActivity.EXTRA_CHECKLIST, checklist))
    }

    private fun renderPills() {
        pills.removeAllViews()
        for (f in Filter.values()) {
            pills.addView(pill(f.label, active = f == filter) {
                filter = f
                refresh()
            }, lp(WRAP, WRAP).apply { rightMargin = dp(8) })
        }
        pills.addView(View(this).apply { setBackgroundColor(P.LINE) },
            lp(dp(1), dp(20)).apply { leftMargin = dp(4); rightMargin = dp(12) })
        pills.addView(pill("Seznam", active = !prefs.tiles) {
            prefs.tiles = false
            refresh()
        }, lp(WRAP, WRAP).apply { rightMargin = dp(8) })
        pills.addView(pill("Dlaždice", active = prefs.tiles) {
            prefs.tiles = true
            refresh()
        })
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
                else -> "Zatím žádné poznámky.\nNovou přidáš tlačítkem +,\npodržením + kontrolní seznam."
            }
            list.addView(label(msg, P.SIZE_ROW, P.DIM).apply {
                gravity = Gravity.CENTER
                setPadding(0, dp(48), 0, 0)
            }, lp(MATCH, WRAP))
            return
        }

        if (prefs.tiles) renderTiles(notes) else {
            for (n in notes) list.addView(card(n, tile = false), lp(MATCH, WRAP).apply { bottomMargin = dp(10) })
        }
    }

    /** Dva sloupce, každá dlaždice jde do kratšího z nich. */
    private fun renderTiles(notes: List<Note>) {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val left = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val right = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        row.addView(left, lp(0, WRAP, 1f).apply { rightMargin = dp(5) })
        row.addView(right, lp(0, WRAP, 1f).apply { leftMargin = dp(5) })
        var hl = 0
        var hr = 0
        for (n in notes) {
            val h = 3 + minOf(n.preview().length / 28 + n.preview().count { it == '\n' }, 8)
            val target = if (hl <= hr) left else right
            if (target === left) hl += h else hr += h
            target.addView(card(n, tile = true), lp(MATCH, WRAP).apply { bottomMargin = dp(10) })
        }
        list.addView(row, lp(MATCH, WRAP))
    }

    private fun sorted(notes: List<Note>): List<Note> {
        val byField: List<Note> = when (prefs.sort) {
            "created" -> notes.sortedByDescending { it.created }
            "title" -> {
                val col = Collator.getInstance(Locale.forLanguageTag("cs-CZ"))
                notes.sortedWith { a, b -> col.compare(a.displayTitle(), b.displayTitle()) }
            }
            else -> notes.sortedByDescending { it.updated }
        }
        return if (filter == Filter.TRASH) byField else byField.sortedByDescending { it.pinned }
    }

    private fun card(n: Note, tile: Boolean): View {
        val pinned = n.pinned && !n.inTrash
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(if (tile) 14 else 16), dp(14), dp(if (tile) 14 else 16), dp(14))
            background = ripple(
                if (pinned) rounded(P.SURFACE, dpf(16), P.BLUE, dp(2))
                else rounded(P.SURFACE, dpf(16), P.LINE, dp(1))
            )
        }

        val title = n.displayTitle()
        val preview = n.preview()

        if (pinned || n.checklist) {
            val chips = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            if (pinned) chips.addView(chip("Připnuto", P.BLUE), lp(WRAP, WRAP).apply { rightMargin = dp(6) })
            if (n.checklist) {
                val (all, done) = Checklist.counts(n.body)
                chips.addView(chip("Seznam $done/$all", P.SURFACE_HI, P.TEXT))
            }
            box.addView(chips, lp(MATCH, WRAP).apply { bottomMargin = dp(8) })
        }

        if (title.isNotEmpty() || preview.isEmpty()) {
            box.addView(label(title.ifEmpty { "Bez názvu" }, P.SIZE_ROW, P.TEXT, head = true).apply {
                maxLines = if (tile) 3 else 2
                ellipsize = TextUtils.TruncateAt.END
            }, lp(MATCH, WRAP))
        }

        if (preview.isNotEmpty()) {
            box.addView(label(preview.take(600), P.SIZE_LABEL, P.DIM).apply {
                maxLines = if (tile) 10 else 4
                ellipsize = TextUtils.TruncateAt.END
                setLineSpacing(dpf(2), 1f)
            }, lp(MATCH, WRAP).apply { if (title.isNotEmpty()) topMargin = dp(6) })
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
        sheet(n.displayTitle().ifEmpty { "Bez názvu" }, listOf(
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
        sheet(n.displayTitle().ifEmpty { "Bez názvu" }, listOf(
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
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, n.shareText())
            if (n.title.isNotBlank()) putExtra(Intent.EXTRA_SUBJECT, n.title.trim())
        }
        startActivity(Intent.createChooser(send, "Sdílet poznámku"))
    }
}
