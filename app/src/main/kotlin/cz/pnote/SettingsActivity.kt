package cz.pnote

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast

class SettingsActivity : Activity() {

    companion object {
        private const val REQ_EXPORT = 1
        private const val REQ_IMPORT = 2
        private const val REQ_BG = 3
    }

    private lateinit var db: NoteDb
    private lateinit var prefs: Prefs
    private lateinit var content: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        P.init(this)
        setTheme(P.themeRes)
        db = NoteDb.get(this)
        prefs = Prefs(this)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(P.BG)
            setPadding(dp(16), dp(12), dp(16), 0)
        }

        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        bar.addView(pill("‹ Zpět") { finish() })
        root.addView(bar, lp(MATCH, WRAP))
        root.addView(label("Nastavení", P.SIZE_NAME, P.TEXT, head = true), lp(MATCH, WRAP).apply { topMargin = dp(14) })

        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(8), 0, dp(24))
        }
        root.addView(ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            addView(content)
        }, lp(MATCH, 0, 1f))

        setContentView(root)
        edgeToEdge(root)
        render()
    }

    private fun render() {
        content.removeAllViews()

        // Vzhled
        content.addView(section("Vzhled", "Místo barvy motivu může být podkladem vlastní obrázek z telefonu. Zůstává jen v aplikaci.") { box ->
            box.addView(label("Motiv", P.SIZE_LABEL, P.DIM), lp(MATCH, WRAP).apply { bottomMargin = dp(6) })
            val theme = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            theme.addView(pill("Tmavý", active = !prefs.lightTheme) {
                prefs.lightTheme = false
                themeChanged()
            }, lp(WRAP, WRAP).apply { rightMargin = dp(8) })
            theme.addView(pill("Světlý", active = prefs.lightTheme) {
                prefs.lightTheme = true
                themeChanged()
            })
            box.addView(theme)

            box.addView(label("Podklad", P.SIZE_LABEL, P.DIM), lp(MATCH, WRAP).apply { topMargin = dp(14); bottomMargin = dp(6) })
            val bg = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            bg.addView(pill("Barva motivu", active = !prefs.customBg) {
                Backgrounds.clear(this)
                prefs.customBg = false
                themeChanged()
            }, lp(WRAP, WRAP).apply { rightMargin = dp(8) })
            bg.addView(pill(if (prefs.customBg) "Jiný obrázek" else "Vlastní obrázek", active = prefs.customBg) {
                pickBackground()
            })
            box.addView(bg)

            box.addView(label("Velikost písma", P.SIZE_LABEL, P.DIM), lp(MATCH, WRAP).apply { topMargin = dp(14); bottomMargin = dp(6) })
            val sizes = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            listOf(0.9f to "Malé", 1f to "Střední", 1.15f to "Velké", 1.3f to "Největší").forEach { (v, name) ->
                sizes.addView(pill(name, active = kotlin.math.abs(prefs.fontScale - v) < 0.01f) {
                    prefs.fontScale = v
                    themeChanged()
                }, lp(WRAP, WRAP).apply { rightMargin = dp(8) })
            }
            box.addView(HorizontalScrollView(this).apply {
                isHorizontalScrollBarEnabled = false
                addView(sizes)
            })
        })

        // Řazení
        content.addView(section("Řazení", "Připnuté poznámky jsou vždy nahoře.") { box ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            listOf("updated" to "Upraveno", "created" to "Vytvořeno", "title" to "Název").forEach { (key, name) ->
                row.addView(pill(name, active = prefs.sort == key) {
                    prefs.sort = key
                    render()
                }, lp(WRAP, WRAP).apply { rightMargin = dp(8) })
            }
            box.addView(row)
        })

        // Koš
        content.addView(section("Koš", "Smazané poznámky čekají v koši, odkud je jde obnovit.") { box ->
            box.addView(switchRow("Mazat z koše po 30 dnech", prefs.autoPurge) {
                prefs.autoPurge = !prefs.autoPurge
                render()
            })
        })

        // Záloha
        val total = db.all().size
        content.addView(section(
            "Záloha",
            "Všechny poznámky (i z koše) do jednoho souboru JSON – třeba pro přenos do nového telefonu. " +
                "Import přidá nové a přepíše jen starší verze."
        ) { box ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            row.addView(pill("Exportovat", active = true) { export() }, lp(WRAP, WRAP).apply { rightMargin = dp(8) })
            row.addView(pill("Importovat") { import() })
            box.addView(row)
            box.addView(label("V aplikaci je " + Fmt.notes(total), P.SIZE_LABEL, P.DIM),
                lp(MATCH, WRAP).apply { topMargin = dp(10) })
        })

        // Patička
        val version = try {
            packageManager.getPackageInfo(packageName, 0).versionName
        } catch (e: Exception) {
            ""
        }
        content.addView(label("PNote $version", P.SIZE_LABEL, P.DIM).apply {
            gravity = Gravity.CENTER
        }, lp(MATCH, WRAP).apply { topMargin = dp(28) })
        content.addView(label("Bez internetu · bez sběru dat", P.SIZE_LABEL, P.DIM).apply {
            gravity = Gravity.CENTER
        }, lp(MATCH, WRAP).apply { topMargin = dp(4) })
    }

    private fun section(title: String, note: String?, fill: (LinearLayout) -> Unit): View {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(P.SURFACE, dpf(16), P.LINE, dp(1))
            setPadding(dp(16), dp(14), dp(16), dp(16))
        }
        box.addView(label(title, P.SIZE_ROW, P.TEXT, head = true))
        if (note != null) {
            box.addView(label(note, P.SIZE_LABEL, P.DIM).apply { setLineSpacing(dpf(2), 1f) },
                lp(MATCH, WRAP).apply { topMargin = dp(4); bottomMargin = dp(12) })
        }
        fill(box)
        return box.also {
            it.layoutParams = lp(MATCH, WRAP).apply { topMargin = dp(12) }
        }
    }

    private fun switchRow(text: String, on: Boolean, toggle: () -> Unit): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        row.addView(label(text, P.SIZE_ROW), lp(0, WRAP, 1f))
        row.addView(pill(if (on) "Zapnuto" else "Vypnuto", active = on) { toggle() })
        return row
    }

    private fun themeChanged() {
        P.reload(this)
        NotesWidget.updateAll(this)
        recreate()
    }

    @Suppress("DEPRECATION")
    private fun pickBackground() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "image/*"
        }
        startActivityForResult(i, REQ_BG)
    }

    @Suppress("DEPRECATION")
    private fun export() {
        val i = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/json"
            putExtra(Intent.EXTRA_TITLE, "PNote_zaloha_" + Fmt.fileDate(System.currentTimeMillis()) + ".json")
        }
        startActivityForResult(i, REQ_EXPORT)
    }

    @Suppress("DEPRECATION")
    private fun import() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("application/json", "text/plain", "application/octet-stream"))
        }
        startActivityForResult(i, REQ_IMPORT)
    }

    @Deprecated("Activity API")
    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data ?: return
        if (resultCode != RESULT_OK) return
        try {
            when (requestCode) {
                REQ_BG -> {
                    if (Backgrounds.import(this, uri)) {
                        prefs.customBg = true
                        themeChanged()
                    } else {
                        toast("Tenhle soubor nejde použít jako obrázek")
                    }
                }
                REQ_EXPORT -> {
                    val notes = db.all()
                    contentResolver.openOutputStream(uri, "wt")?.use {
                        it.write(Backup.toJson(notes).toByteArray(Charsets.UTF_8))
                    } ?: error("Soubor nejde zapsat")
                    toast("Exportováno: " + Fmt.notes(notes.size))
                }
                REQ_IMPORT -> {
                    val json = contentResolver.openInputStream(uri)?.use {
                        it.readBytes().toString(Charsets.UTF_8)
                    } ?: error("Soubor nejde přečíst")
                    val (added, updated) = Backup.import(db, json)
                    toast("Importováno – nové: $added, aktualizované: $updated")
                    render()
                }
            }
        } catch (e: Exception) {
            toast("Chyba: " + (e.message ?: e.javaClass.simpleName))
        }
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()
}
