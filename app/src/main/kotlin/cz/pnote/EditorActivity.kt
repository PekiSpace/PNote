package cz.pnote

import android.app.Activity
import android.content.Intent
import android.graphics.Paint
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

class EditorActivity : Activity() {

    companion object {
        const val EXTRA_ID = "id"
        const val EXTRA_CHECKLIST = "checklist"
    }

    private lateinit var db: NoteDb
    private var themeVersion = 0
    private lateinit var note: Note
    private lateinit var titleEdit: EditText
    private lateinit var bodyEdit: EditText
    private lateinit var listScroll: ScrollView
    private lateinit var listBox: LinearLayout
    private lateinit var info: TextView
    private lateinit var pinPill: TextView
    private lateinit var modePill: TextView

    private var items: MutableList<CheckItem> = mutableListOf()
    private var savedTitle = ""
    private var savedBody = ""
    private var savedChecklist = false
    private var closed = false
    /** otevřená existující poznámka – chrání ji zámek; nová poznámka jde napsat i zamčená */
    private var guarded = false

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
        modePill = pill("") { toggleMode() }
        bar.addView(modePill, lp(WRAP, WRAP).apply { leftMargin = dp(8) })
        pinPill = pill(if (note.pinned) "Připnuto" else "Připnout", active = note.pinned) { togglePin() }
        bar.addView(pinPill, lp(WRAP, WRAP).apply { leftMargin = dp(8) })
        bar.addView(pill("⋯") { moreMenu() }, lp(WRAP, WRAP).apply { leftMargin = dp(8) })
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

        val watcher = simpleWatcher { updateInfo() }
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
        }

        if (note.id == 0L && savedInstanceState == null) {
            when {
                shared -> bodyEdit.requestFocus()
                note.checklist -> titleEdit.requestFocus()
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
        if (note.checklist) {
            bodyEdit.setText(Checklist.toText(items))
            note.checklist = false
        } else {
            items = Checklist.fromText(bodyEdit.text.toString())
            note.checklist = true
        }
        applyMode(focusFirst = true)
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
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                setHorizontallyScrolling(false)
                maxLines = 6
                imeOptions = EditorInfo.IME_ACTION_NEXT or EditorInfo.IME_FLAG_NO_EXTRACT_UI
                setPadding(0, dp(10), 0, dp(10))
                addTextChangedListener(simpleWatcher {
                    item.text = text.toString()
                    updateInfo()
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
                }, lp(dp(22), dp(22)).apply { rightMargin = dp(12) })
                row.addView(label(item.text, P.SIZE_ROW, P.DIM).apply {
                    paintFlags = paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
                    setPadding(0, dp(10), 0, dp(10))
                    setOnClickListener {
                        item.checked = false
                        renderList(null)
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
    }

    // ---------- ukládání ----------

    private fun updateInfo() {
        if (!::info.isInitialized) return
        val stamp = if (note.id == 0L) "Nová poznámka" else "Upraveno " + Fmt.date(note.updated)
        info.text = if (note.checklist) {
            val filled = items.filter { it.text.isNotBlank() }
            stamp + " · " + Fmt.items(filled.size) + " · hotovo " + filled.count { it.checked }
        } else {
            stamp + " · " + Fmt.chars(titleEdit.text.length + bodyEdit.text.length)
        }
    }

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

    private fun togglePin() {
        note.pinned = !note.pinned
        pinPill.text = if (note.pinned) "Připnuto" else "Připnout"
        pinPill.stylePill(note.pinned)
        readFields()
        if (!note.isBlank) db.save(note)
    }

    private fun moreMenu() {
        sheet(null, listOf(
            SheetItem("Sdílet") { share() },
            SheetItem("Přesunout do koše", danger = true) { trash() }
        ))
    }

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
            Toast.makeText(this, "Přesunuto do koše", Toast.LENGTH_SHORT).show()
        }
        closed = true
        finish()
    }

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

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putLong(EXTRA_ID, note.id)
    }
}
