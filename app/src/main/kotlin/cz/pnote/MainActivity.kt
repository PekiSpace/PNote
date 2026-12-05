package cz.pnote

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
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
    /** vybraný štítek (filtr), null = žádný */
    private var labelFilter: String? = null
    private lateinit var undoBar: LinearLayout
    private val handler = Handler(Looper.getMainLooper())
    private val hideUndo = Runnable { undoBar.visibility = View.GONE }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        P.init(this)
        setTheme(P.themeRes)
        secureWindow()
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
        if (prefs.lockOn) {
            header.addView(pill("Zamknout") {
                Lock.lockNow()
                lockGuard()
            }, lp(WRAP, WRAP).apply { rightMargin = dp(8) })
        }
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

        // „Přesunuto do koše · Vrátit“
        undoBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = rounded(P.SURFACE_HI, dpf(14), P.LINE, dp(1))
            elevation = dpf(6)
            setPadding(dp(14), dp(6), dp(6), dp(6))
            visibility = View.GONE
        }
        undoBar.addView(label("Přesunuto do koše", P.SIZE_ROW, P.TEXT), lp(0, WRAP, 1f))
        root.addView(undoBar, FrameLayout.LayoutParams(MATCH, WRAP).apply {
            gravity = Gravity.BOTTOM
            leftMargin = dp(16)
            rightMargin = dp(92)
            bottomMargin = dp(26)
        })

        setContentView(root)
        edgeToEdge(root)
    }

    private fun showUndo(id: Long) {
        if (undoBar.childCount > 1) undoBar.removeViewAt(1)
        undoBar.addView(pill("Vrátit", active = true) {
            handler.removeCallbacks(hideUndo)
            undoBar.visibility = View.GONE
            db.get(id)?.let {
                it.trashed = 0
                db.save(it)
            }
            refresh()
        })
        undoBar.visibility = View.VISIBLE
        handler.removeCallbacks(hideUndo)
        handler.postDelayed(hideUndo, 6000)
    }

    override fun onResume() {
        super.onResume()
        if (themeVersion != P.version) {
            recreate()
            return
        }
        if (lockGuard()) return
        if (prefs.autoPurge) db.purgeTrash(30)
        AutoBackup.runIfDue(this)
        refresh()
        TrashUndo.take()?.let { showUndo(it) }
    }

    private fun newNote(checklist: Boolean) {
        startActivity(Intent(this, EditorActivity::class.java).putExtra(EditorActivity.EXTRA_CHECKLIST, checklist))
    }

    private fun renderPills() {
        pills.removeAllViews()
        val labels = db.allLabels()
        if (labelFilter != null && labels.none { it.equals(labelFilter, ignoreCase = true) }) labelFilter = null
        fun filterPill(f: Filter) {
            pills.addView(pill(f.label, active = f == filter && labelFilter == null) {
                filter = f
                labelFilter = null
                refresh()
            }, lp(WRAP, WRAP).apply { rightMargin = dp(8) })
        }
        filterPill(Filter.ALL)
        filterPill(Filter.PINNED)
        for (l in labels) {
            pills.addView(pill("#$l", active = labelFilter.equals(l, ignoreCase = true)) {
                filter = Filter.ALL
                labelFilter = l
                refresh()
            }, lp(WRAP, WRAP).apply { rightMargin = dp(8) })
        }
        filterPill(Filter.TRASH)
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
            Filter.ALL -> all.filter { n ->
                !n.inTrash && (labelFilter == null || n.labelList().any { it.equals(labelFilter, ignoreCase = true) })
            }
            Filter.PINNED -> all.filter { !it.inTrash && it.pinned }
            Filter.TRASH -> all.filter { it.inTrash }
        }
        if (q.isNotEmpty()) {
            notes = notes.filter {
                it.title.lowercase(Locale.ROOT).contains(q) || it.body.lowercase(Locale.ROOT).contains(q) ||
                    it.labels.lowercase(Locale.ROOT).contains(q)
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
                labelFilter != null -> "Se štítkem $labelFilter nic není"
                else -> "Zatím žádné poznámky.\nNovou přidáš tlačítkem +,\npodržením + kontrolní seznam."
            }
            list.addView(label(msg, P.SIZE_ROW, P.DIM).apply {
                gravity = Gravity.CENTER
                setPadding(0, dp(48), 0, 0)
            }, lp(MATCH, WRAP))
            return
        }

        if (prefs.tiles) renderTiles(notes) else {
            for (n in notes) list.addView(card(n, tile = false), lp(MATCH, WRAP).apply { bottomMargin = dp(8) })
        }
    }

    /** Dva sloupce, dlaždice mají stejnou výšku (nadpis + 2 řádky). */
    private fun renderTiles(notes: List<Note>) {
        for (pair in notes.chunked(2)) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            row.addView(card(pair[0], tile = true), lp(0, WRAP, 1f).apply { rightMargin = dp(4) })
            if (pair.size > 1) row.addView(card(pair[1], tile = true), lp(0, WRAP, 1f).apply { leftMargin = dp(4) })
            else row.addView(View(this), lp(0, 1, 1f).apply { leftMargin = dp(4) })
            list.addView(row, lp(MATCH, WRAP).apply { bottomMargin = dp(8) })
        }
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

    /** Kompaktní karta: nadpis (vpravo stav seznamu a datum) + 2 řádky náhledu. */
    private fun card(n: Note, tile: Boolean): View {
        val pinned = n.pinned && !n.inTrash
        val tint = NoteColors.of(n.color)
        val fill = if (tint == 0) P.SURFACE else blend(P.SURFACE, tint, if (P.light) 0.16f else 0.22f)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(10), dp(14), dp(10))
            background = ripple(
                when {
                    pinned -> rounded(fill, dpf(14), P.BLUE, dp(2))
                    tint != 0 -> rounded(fill, dpf(14), tint, dp(1))
                    else -> rounded(fill, dpf(14), P.LINE, dp(1))
                }
            )
        }

        val title = n.displayTitle().ifEmpty { if (n.checklist) "Kontrolní seznam" else "Bez názvu" }
        val preview = n.preview().replace(Regex("\\n\\s*\\n+"), "\n")

        val meta = buildList {
            if (n.remind > System.currentTimeMillis() && !n.inTrash) add("🔔")
            n.labelList().firstOrNull()?.let { add("#" + it + if (n.labelList().size > 1) "…" else "") }
            if (n.checklist) {
                val (all, done) = Checklist.counts(n.body)
                add("$done/$all")
            }
            if (!tile) add(if (n.inTrash) "v koši od " + Fmt.date(n.trashed) else Fmt.date(n.updated))
        }.joinToString(" · ")

        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        head.addView(label(title, P.SIZE_ROW, P.TEXT, head = true).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }, lp(0, WRAP, 1f))
        if (meta.isNotEmpty()) {
            head.addView(label(meta, P.SIZE_LABEL, P.DIM).apply { maxLines = 1 },
                lp(WRAP, WRAP).apply { leftMargin = dp(8) })
        }
        box.addView(head, lp(MATCH, WRAP))

        if (preview.isNotEmpty() || tile) {
            box.addView(label(preview.take(300), P.SIZE_LABEL, P.DIM).apply {
                if (tile) setLines(2) else maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                setLineSpacing(dpf(2), 1f)
            }, lp(MATCH, WRAP).apply { topMargin = dp(4) })
        }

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
                showUndo(n.id)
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
        Lock.allowExternal()
        startActivity(Intent.createChooser(send, "Sdílet poznámku"))
    }
}
