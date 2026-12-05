package cz.pnote

import android.Manifest
import android.app.Activity
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Intent
import android.graphics.Paint
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import java.util.Calendar

class EditorActivity : Activity() {

    companion object {
        const val EXTRA_ID = "id"
        const val EXTRA_CHECKLIST = "checklist"
        private const val HISTORY_MAX = 200
    }

    private lateinit var db: NoteDb
    private var themeVersion = 0
    private lateinit var note: Note
    private lateinit var titleEdit: EditText
    private lateinit var bodyEdit: EditText
    private lateinit var listScroll: ScrollView
    private lateinit var listBox: LinearLayout
    private lateinit var info: TextView
    private lateinit var modePill: TextView
    private lateinit var undoPill: TextView
    private lateinit var redoPill: TextView

    private var items: MutableList<CheckItem> = mutableListOf()
    private var savedTitle = ""
    private var savedBody = ""
    private var savedChecklist = false
    private var closed = false
    /** otevřená existující poznámka – chrání ji zámek; nová poznámka jde napsat i zamčená */
    private var guarded = false

    // Zpět / Znovu: stavy poznámky (název + text nebo seznam), změny se slučují po 0,6 s klidu
    private val history = ArrayList<String>()
    private var hIndex = -1
    private var pending = false
    private var applying = false
    private val handler = Handler(Looper.getMainLooper())
    private val recordLater = Runnable { record() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        P.init(this)
        setTheme(P.themeRes)
        secureWindow()
        themeVersion = P.version
        db = NoteDb.get(this)

        val id = savedInstanceState?.getLong(EXTRA_ID, 0L)?.takeIf { it != 0L }
            ?: intent.getLongExtra(EXTRA_ID, 0L)
        note = (if (id != 0L) db.get(id) else null) ?: Note()
        guarded = intent.getLongExtra(EXTRA_ID, 0L) != 0L

        val shared = id == 0L && intent?.action == Intent.ACTION_SEND
        if (shared) {
            note.title = intent.getStringExtra(Intent.EXTRA_SUBJECT).orEmpty().trim()
            note.body = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString().orEmpty()
        } else if (note.id == 0L && intent.getBooleanExtra(EXTRA_CHECKLIST, false)) {
            note.checklist = true
        }
        if (note.id != 0L) {
            savedTitle = note.title
            savedBody = note.body
            savedChecklist = note.checklist
        }
        items = Checklist.parse(note.body)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(P.BG)
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }

        // Horní lišta
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        bar.addView(pill("‹ Zpět") { finish() })
        bar.addView(View(this), lp(0, 1, 1f))
        undoPill = pill("↶") { undo() }.apply { contentDescription = "Vrátit změnu" }
        bar.addView(undoPill, lp(WRAP, WRAP).apply { leftMargin = dp(8) })
        redoPill = pill("↷") { redo() }.apply { contentDescription = "Znovu" }
        bar.addView(redoPill, lp(WRAP, WRAP).apply { leftMargin = dp(6) })
        modePill = pill("") { toggleMode() }
        bar.addView(modePill, lp(WRAP, WRAP).apply { leftMargin = dp(8) })
        bar.addView(pill("⋯") { moreMenu() }.apply { contentDescription = "Další volby" },
            lp(WRAP, WRAP).apply { leftMargin = dp(8) })
        root.addView(bar, lp(MATCH, WRAP))

        titleEdit = EditText(this).apply {
            styleCursor()
            hint = "Název"
            setText(note.title)
            setHintTextColor(P.DIM)
            setTextColor(P.TEXT)
            textSize = P.SIZE_NAME
            typeface = P.head
            background = null
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            imeOptions = EditorInfo.IME_ACTION_NEXT
            setPadding(0, dp(18), 0, dp(6))
        }
        root.addView(titleEdit, lp(MATCH, WRAP))

        // Textová poznámka
        bodyEdit = EditText(this).apply {
            styleCursor()
            hint = "Piš…"
            setText(if (note.checklist) "" else note.body)
            setHintTextColor(P.DIM)
            setTextColor(P.TEXT)
            textSize = P.SIZE_ROW
            typeface = P.body
            background = null
            gravity = Gravity.TOP or Gravity.START
            inputType = InputType.TYPE_CLASS_TEXT or
                InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            isSingleLine = false
            setHorizontallyScrolling(false)
            isVerticalScrollBarEnabled = true
            setLineSpacing(dpf(4), 1f)
            setPadding(0, dp(6), 0, dp(6))
        }
        root.addView(bodyEdit, lp(MATCH, 0, 1f))

        // Kontrolní seznam
        listBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(6), 0, dp(24))
        }
        listScroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            addView(listBox)
        }
        root.addView(listScroll, lp(MATCH, 0, 1f))

        info = label("", P.SIZE_LABEL, P.DIM)
        root.addView(info, lp(MATCH, WRAP).apply { topMargin = dp(6) })

        val watcher = simpleWatcher {
            updateInfo()
            changed()
        }
        titleEdit.addTextChangedListener(watcher)
        bodyEdit.addTextChangedListener(watcher)

        setContentView(root)
        edgeToEdge(root)
        applyMode(focusFirst = false)

        if (note.broken) {
            titleEdit.isEnabled = false
            bodyEdit.isEnabled = false
            listScroll.visibility = View.GONE
            bodyEdit.visibility = View.VISIBLE
            bodyEdit.setText(Crypto.BROKEN)
            modePill.visibility = View.GONE
            undoPill.visibility = View.GONE
            redoPill.visibility = View.GONE
        }

        record()

        if (note.id == 0L && savedInstanceState == null) {
            when {
                shared -> bodyEdit.requestFocus()
                else -> titleEdit.requestFocus()
            }
            if (!shared) window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        }
    }

    private fun simpleWatcher(after: () -> Unit) = object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        override fun afterTextChanged(s: Editable?) = after()
    }

    // ---------- Zpět / Znovu ----------

    private fun snapshot(): String = JSONObject().apply {
        put("t", titleEdit.text.toString())
        put("c", note.checklist)
        put("b", if (note.checklist) Checklist.serialize(items) else bodyEdit.text.toString())
        put("s", if (note.checklist) 0 else bodyEdit.selectionEnd.coerceAtLeast(0))
    }.toString()

    /** Volá se při každé změně – stav se uloží do historie po chvilce klidu. */
    private fun changed() {
        if (applying || !::undoPill.isInitialized) return
        pending = true
        handler.removeCallbacks(recordLater)
        handler.postDelayed(recordLater, 600)
        updateUndoPills()
    }

    private fun record() {
        handler.removeCallbacks(recordLater)
        pending = false
        val s = snapshot()
        if (hIndex >= 0 && history[hIndex] == s) {
            updateUndoPills()
            return
        }
        while (history.size > hIndex + 1) history.removeAt(history.size - 1)
        history.add(s)
        if (history.size > HISTORY_MAX) history.removeAt(0)
        hIndex = history.size - 1
        updateUndoPills()
    }

    private fun undo() {
        if (pending) record()
        if (hIndex <= 0) return
        hIndex--
        restore(history[hIndex])
    }

    private fun redo() {
        if (pending) record()
        if (hIndex >= history.size - 1) return
        hIndex++
        restore(history[hIndex])
    }

    private fun restore(state: String) {
        val o = JSONObject(state)
        applying = true
        titleEdit.setText(o.optString("t"))
        val checklist = o.optBoolean("c")
        val body = o.optString("b")
        if (checklist) {
            items = Checklist.parse(body)
            bodyEdit.setText("")
        } else {
            bodyEdit.setText(body)
            bodyEdit.setSelection(o.optInt("s", body.length).coerceIn(0, body.length))
        }
        note.checklist = checklist
        applyMode(focusFirst = false)
        applying = false
        updateUndoPills()
    }

    private fun updateUndoPills() {
        if (!::undoPill.isInitialized) return
        undoPill.alpha = if (hIndex > 0 || pending) 1f else 0.35f
        redoPill.alpha = if (hIndex < history.size - 1 && !pending) 1f else 0.35f
    }

    // ---------- režim text / seznam ----------

    private fun applyMode(focusFirst: Boolean) {
        modePill.text = if (note.checklist) "Text" else "Seznam"
        bodyEdit.visibility = if (note.checklist) View.GONE else View.VISIBLE
        listScroll.visibility = if (note.checklist) View.VISIBLE else View.GONE
        if (note.checklist) {
            if (items.none { !it.checked }) items.add(0, CheckItem("", false))
            renderList(if (focusFirst) items.first { !it.checked } else null)
        }
        updateInfo()
    }

    private fun toggleMode() {
        if (pending) record()
        if (note.checklist) {
            applying = true
            bodyEdit.setText(Checklist.toText(items))
            applying = false
            note.checklist = false
        } else {
            items = Checklist.fromText(bodyEdit.text.toString())
            note.checklist = true
        }
        applyMode(focusFirst = true)
        record()
    }

    private fun renderList(focus: CheckItem?) {
        listBox.removeAllViews()
        val open = items.filter { !it.checked }
        val done = items.filter { it.checked }
        var focusView: EditText? = null

        for (item in open) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            row.addView(checkBox(false) {
                item.checked = true
                renderList(null)
                changed()
            }, lp(dp(22), dp(22)).apply { rightMargin = dp(12) })

            val edit = EditText(this).apply {
                styleCursor()
                setText(item.text)
                hint = "Položka"
                setHintTextColor(P.DIM)
                setTextColor(P.TEXT)
                textSize = P.SIZE_ROW
                typeface = P.body
                background = null
                isEnabled = !note.broken
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                setHorizontallyScrolling(false)
                maxLines = 6
                imeOptions = EditorInfo.IME_ACTION_NEXT or EditorInfo.IME_FLAG_NO_EXTRACT_UI
                setPadding(0, dp(10), 0, dp(10))
                addTextChangedListener(simpleWatcher {
                    item.text = text.toString()
                    updateInfo()
                    changed()
                })
                setOnEditorActionListener { _, actionId, event ->
                    val enter = event != null && event.keyCode == KeyEvent.KEYCODE_ENTER &&
                        event.action == KeyEvent.ACTION_DOWN
                    if (actionId == EditorInfo.IME_ACTION_NEXT || actionId == EditorInfo.IME_ACTION_DONE || enter) {
                        addAfter(item)
                        true
                    } else false
                }
                setOnKeyListener { _, keyCode, event ->
                    if (keyCode == KeyEvent.KEYCODE_DEL && event.action == KeyEvent.ACTION_DOWN &&
                        text.isEmpty() && open.size > 1
                    ) {
                        removeItem(item, focusPrevious = true)
                        true
                    } else false
                }
            }
            row.addView(edit, lp(0, WRAP, 1f))
            row.addView(label("×", P.SIZE_NAME, P.DIM).apply {
                setPadding(dp(10), 0, dp(4), 0)
                contentDescription = "Odebrat položku"
                setOnClickListener { removeItem(item, focusPrevious = false) }
            })
            listBox.addView(row, lp(MATCH, WRAP))
            if (item === focus) focusView = edit
        }

        listBox.addView(label("+ Přidat položku", P.SIZE_ROW, P.DIM).apply {
            setPadding(dp(34), dp(12), 0, dp(12))
            setOnClickListener {
                val n = CheckItem("", false)
                val lastOpen = items.indexOfLast { !it.checked }
                items.add(lastOpen + 1, n)
                renderList(n)
            }
        }, lp(MATCH, WRAP))

        if (done.isNotEmpty()) {
            listBox.addView(label("Hotovo · ${done.size}", P.SIZE_LABEL, P.DIM),
                lp(MATCH, WRAP).apply { topMargin = dp(14); bottomMargin = dp(4) })
            for (item in done) {
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                row.addView(checkBox(true) {
                    item.checked = false
                    renderList(null)
                    changed()
                }, lp(dp(22), dp(22)).apply { rightMargin = dp(12) })
                row.addView(label(item.text, P.SIZE_ROW, P.DIM).apply {
                    paintFlags = paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
                    setPadding(0, dp(10), 0, dp(10))
                    setOnClickListener {
                        item.checked = false
                        renderList(null)
                        changed()
                    }
                }, lp(0, WRAP, 1f))
                row.addView(label("×", P.SIZE_NAME, P.DIM).apply {
                    setPadding(dp(10), 0, dp(4), 0)
                    contentDescription = "Odebrat položku"
                    setOnClickListener { removeItem(item, focusPrevious = false) }
                })
                listBox.addView(row, lp(MATCH, WRAP))
            }
        }

        focusView?.let { v ->
            v.requestFocus()
            v.setSelection(v.text.length)
        }
        updateInfo()
    }

    private fun addAfter(item: CheckItem) {
        val n = CheckItem("", false)
        items.add(items.indexOf(item) + 1, n)
        renderList(n)
    }

    private fun removeItem(item: CheckItem, focusPrevious: Boolean) {
        val open = items.filter { !it.checked }
        val prev = open.getOrNull(open.indexOf(item) - 1)
        items.remove(item)
        if (items.none { !it.checked }) items.add(0, CheckItem("", false))
        renderList(if (focusPrevious) prev else null)
        changed()
    }

    // ---------- informační řádek ----------

    private fun updateInfo() {
        if (!::info.isInitialized) return
        val parts = ArrayList<String>()
        if (note.pinned) parts.add("Připnuto")
        if (note.remind > System.currentTimeMillis()) parts.add("Připomenu " + Fmt.date(note.remind))
        note.labelList().takeIf { it.isNotEmpty() }?.let { parts.add(it.joinToString(", ")) }
        parts.add(if (note.id == 0L) "Nová poznámka" else "Upraveno " + Fmt.date(note.updated))
        if (note.checklist) {
            val filled = items.filter { it.text.isNotBlank() }
            parts.add(Fmt.items(filled.size) + " · hotovo " + filled.count { it.checked })
        } else {
            parts.add(Fmt.chars(titleEdit.text.length + bodyEdit.text.length))
        }
        info.text = parts.joinToString(" · ")
    }

    // ---------- ukládání ----------

    private fun readFields() {
        note.title = titleEdit.text.toString().trim()
        note.body = if (note.checklist) Checklist.serialize(items) else bodyEdit.text.toString().trimEnd()
    }

    /** Ukládá se samo – při odchodu z obrazovky. */
    private fun save() {
        if (closed || note.broken) return
        readFields()
        if (note.isBlank) {
            if (note.id != 0L) {
                db.delete(note.id)
                note.id = 0
            }
            return
        }
        val changed = note.id == 0L || note.title != savedTitle || note.body != savedBody ||
            note.checklist != savedChecklist
        if (!changed) return
        note.updated = System.currentTimeMillis()
        db.save(note)
        savedTitle = note.title
        savedBody = note.body
        savedChecklist = note.checklist
    }

    /** Připnutí, připomínka, barva, štítky – uloží se hned (prázdná poznámka až s textem). */
    private fun saveMeta() {
        readFields()
        if (!note.isBlank && !note.broken) {
            db.save(note)
            savedTitle = note.title
            savedBody = note.body
            savedChecklist = note.checklist
        }
        updateInfo()
    }

    // ---------- nabídka ⋯ ----------

    private fun moreMenu() {
        val reminder = if (note.remind > System.currentTimeMillis()) "Připomínka: " + Fmt.date(note.remind) else "Připomenout…"
        val color = if (note.color == 0) "Barva…" else "Barva: " + NoteColors.names[note.color]
        val labels = note.labelList().let { if (it.isEmpty()) "Štítky…" else "Štítky: " + it.joinToString(", ") }
        sheet(null, listOf(
            SheetItem(if (note.pinned) "Odepnout" else "Připnout") {
                note.pinned = !note.pinned
                saveMeta()
            },
            SheetItem(reminder) { reminderMenu() },
            SheetItem(color) {
                colorPicker(note.color) {
                    note.color = it
                    saveMeta()
                }
            },
            SheetItem(labels) { labelsDialog() },
            SheetItem("Sdílet") { share() },
            SheetItem("Přesunout do koše", danger = true) { trash() }
        ))
    }

    // ---------- připomínka ----------

    private fun reminderMenu() {
        val now = Calendar.getInstance()
        val opts = ArrayList<SheetItem>()
        opts.add(SheetItem("Za hodinu") { setReminder(System.currentTimeMillis() + 60 * 60 * 1000L) })
        if (now.get(Calendar.HOUR_OF_DAY) < 19) {
            opts.add(SheetItem("Dnes ve 20:00") { setReminder(at(0, 20)) })
        }
        opts.add(SheetItem("Zítra v 8:00") { setReminder(at(1, 8)) })
        opts.add(SheetItem("Vybrat datum a čas…") { pickDateTime() })
        if (note.remind > System.currentTimeMillis()) {
            opts.add(SheetItem("Zrušit připomínku", danger = true) {
                note.remind = 0
                saveMeta()
            })
        }
        sheet("Připomenout", opts)
    }

    private fun at(daysAhead: Int, hour: Int): Long = Calendar.getInstance().apply {
        add(Calendar.DAY_OF_YEAR, daysAhead)
        set(Calendar.HOUR_OF_DAY, hour)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    private fun pickDateTime() {
        val c = Calendar.getInstance().apply {
            if (note.remind > System.currentTimeMillis()) timeInMillis = note.remind
            else add(Calendar.HOUR_OF_DAY, 1)
        }
        val theme = if (P.light) android.R.style.Theme_Material_Light_Dialog else android.R.style.Theme_Material_Dialog
        val picker = DatePickerDialog(this, theme, { _, y, m, d ->
            TimePickerDialog(this, theme, { _, h, min ->
                c.set(y, m, d, h, min, 0)
                c.set(Calendar.MILLISECOND, 0)
                if (c.timeInMillis <= System.currentTimeMillis()) toast("Ten čas už byl")
                else setReminder(c.timeInMillis)
            }, c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE), true).show()
        }, c.get(Calendar.YEAR), c.get(Calendar.MONTH), c.get(Calendar.DAY_OF_MONTH))
        picker.datePicker.minDate = System.currentTimeMillis() - 1000
        picker.show()
    }

    private fun setReminder(t: Long) {
        note.remind = t
        saveMeta()
        if (note.isBlank) toast("Připomínka se uloží, až něco napíšeš")
        else toast("Připomenu " + Fmt.date(t))
        if (Build.VERSION.SDK_INT >= 33 && !Reminders.canNotify(this)) {
            Lock.allowExternal()
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
    }

    // ---------- štítky ----------

    private fun labelsDialog() {
        val (d, box) = dialogBox("Štítky", "Odděl čárkou. Podle štítků jde filtrovat na hlavní obrazovce.")
        val edit = EditText(this).apply {
            styleCursor()
            hint = "např. práce, nákup"
            setText(note.labels.let { Labels.join(Labels.parse(it)) })
            setSelection(text.length)
            setHintTextColor(P.DIM)
            setTextColor(P.TEXT)
            textSize = P.SIZE_ROW
            typeface = P.body
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            background = rounded(P.SURFACE_HI, dpf(12), P.LINE, dp(1))
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        box.addView(edit, lp(MATCH, WRAP).apply { topMargin = dp(12) })

        val known = db.allLabels()
        if (known.isNotEmpty()) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            fun renderKnown() {
                row.removeAllViews()
                val current = Labels.parse(edit.text.toString()).map { it.lowercase() }
                for (l in known) {
                    row.addView(pill(l, active = l.lowercase() in current) {
                        val list = Labels.parse(edit.text.toString()).toMutableList()
                        if (list.removeAll { it.equals(l, ignoreCase = true) }.not()) list.add(l)
                        edit.setText(Labels.join(list))
                        edit.setSelection(edit.text.length)
                    }, lp(WRAP, WRAP).apply { rightMargin = dp(6) })
                }
            }
            renderKnown()
            edit.addTextChangedListener(simpleWatcher { renderKnown() })
            box.addView(HorizontalScrollView(this).apply {
                isHorizontalScrollBarEnabled = false
                addView(row)
            }, lp(MATCH, WRAP).apply { topMargin = dp(10) })
        }

        dialogButtons(d, box, "Uložit") {
            note.labels = Labels.join(Labels.parse(edit.text.toString()))
            saveMeta()
        }
        showDialog(d, keyboard = true)
        edit.requestFocus()
    }

    // ---------- sdílení, koš ----------

    private fun share() {
        readFields()
        val text = note.shareText()
        if (text.isEmpty()) return
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
            if (note.title.isNotEmpty()) putExtra(Intent.EXTRA_SUBJECT, note.title)
        }
        Lock.allowExternal()
        startActivity(Intent.createChooser(send, "Sdílet poznámku"))
    }

    private fun trash() {
        readFields()
        if (note.isBlank) {
            if (note.id != 0L) db.delete(note.id)
        } else {
            note.updated = System.currentTimeMillis()
            note.trashed = System.currentTimeMillis()
            db.save(note)
            TrashUndo.set(note.id)
            // pod editorem není hlavní obrazovka (otevřeno z widgetu, oznámení) – „Vrátit“ by nebylo vidět
            if (isTaskRoot) toast("Přesunuto do koše")
        }
        closed = true
        finish()
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    override fun onResume() {
        super.onResume()
        if (themeVersion != P.version) {
            recreate()
            return
        }
        if (guarded) lockGuard()
    }

    override fun onPause() {
        super.onPause()
        save()
    }

    override fun onDestroy() {
        super.onDestroy()
        handler.removeCallbacks(recordLater)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putLong(EXTRA_ID, note.id)
    }
}
