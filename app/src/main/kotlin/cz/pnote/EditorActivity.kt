package cz.pnote

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

class EditorActivity : Activity() {

    companion object {
        const val EXTRA_ID = "id"
    }

    private lateinit var db: NoteDb
    private lateinit var note: Note
    private lateinit var titleEdit: EditText
    private lateinit var bodyEdit: EditText
    private lateinit var info: TextView
    private lateinit var pinPill: TextView
    private var savedTitle = ""
    private var savedBody = ""
    private var closed = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        P.init(this)
        db = NoteDb.get(this)

        val id = savedInstanceState?.getLong(EXTRA_ID, 0L)?.takeIf { it != 0L }
            ?: intent.getLongExtra(EXTRA_ID, 0L)
        note = (if (id != 0L) db.get(id) else null) ?: Note()

        val shared = id == 0L && intent?.action == Intent.ACTION_SEND
        if (shared) {
            note.title = intent.getStringExtra(Intent.EXTRA_SUBJECT).orEmpty().trim()
            note.body = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString().orEmpty()
        }
        if (note.id != 0L) {
            savedTitle = note.title
            savedBody = note.body
        }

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
        bar.addView(android.view.View(this), lp(0, 1, 1f))
        pinPill = pill(if (note.pinned) "Připnuto" else "Připnout", active = note.pinned) { togglePin() }
        bar.addView(pinPill, lp(WRAP, WRAP).apply { leftMargin = dp(8) })
        bar.addView(pill("Sdílet") { share() }, lp(WRAP, WRAP).apply { leftMargin = dp(8) })
        bar.addView(pill("Smazat", danger = true) { trash() }, lp(WRAP, WRAP).apply { leftMargin = dp(8) })
        root.addView(bar, lp(MATCH, WRAP))

        titleEdit = EditText(this).apply {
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

        bodyEdit = EditText(this).apply {
            hint = "Piš…"
            setText(note.body)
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

        info = label("", P.SIZE_LABEL, P.DIM)
        root.addView(info, lp(MATCH, WRAP).apply { topMargin = dp(6) })

        val watcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) = updateInfo()
        }
        titleEdit.addTextChangedListener(watcher)
        bodyEdit.addTextChangedListener(watcher)
        updateInfo()

        setContentView(root)
        edgeToEdge(root)

        if (note.id == 0L && savedInstanceState == null) {
            val target = if (shared) bodyEdit else titleEdit
            target.requestFocus()
            if (!shared) window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        }
    }

    private fun updateInfo() {
        val chars = titleEdit.text.length + bodyEdit.text.length
        val stamp = if (note.id == 0L) "Nová poznámka" else "Upraveno " + Fmt.date(note.updated)
        info.text = stamp + " · " + Fmt.chars(chars)
    }

    private fun readFields() {
        note.title = titleEdit.text.toString().trim()
        note.body = bodyEdit.text.toString().trimEnd()
    }

    /** Ukládá se samo – při odchodu z obrazovky. */
    private fun save() {
        if (closed) return
        readFields()
        if (note.isBlank) {
            if (note.id != 0L) {
                db.delete(note.id)
                note.id = 0
            }
            return
        }
        val changed = note.id == 0L || note.title != savedTitle || note.body != savedBody
        if (!changed) return
        note.updated = System.currentTimeMillis()
        db.save(note)
        savedTitle = note.title
        savedBody = note.body
    }

    private fun togglePin() {
        note.pinned = !note.pinned
        pinPill.text = if (note.pinned) "Připnuto" else "Připnout"
        pinPill.stylePill(note.pinned)
        readFields()
        if (!note.isBlank) db.save(note)
    }

    private fun share() {
        readFields()
        val text = listOf(note.title, note.body.trim()).filter { it.isNotEmpty() }.joinToString("\n\n")
        if (text.isEmpty()) return
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
            if (note.title.isNotEmpty()) putExtra(Intent.EXTRA_SUBJECT, note.title)
        }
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

    override fun onPause() {
        super.onPause()
        save()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putLong(EXTRA_ID, note.id)
    }
}
