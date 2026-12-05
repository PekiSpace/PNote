package cz.pnote

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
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
        private const val REQ_LOCK_ON = 4
        private const val REQ_LOCK_OFF = 5
        private const val REQ_PIN_CHANGE = 6
        private const val REQ_AUTO_DIR = 7
    }

    /** heslo pro právě probíhající export (prázdné = nešifrovaná záloha) */
    private var exportPassword = ""

    private lateinit var db: NoteDb
    private lateinit var prefs: Prefs
    private lateinit var content: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        P.init(this)
        setTheme(P.themeRes)
        secureWindow()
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

        // Zabezpečení
        content.addView(section(
            "Zabezpečení",
            "Poznámky jsou v telefonu vždy zašifrované (AES-256, klíč v úložišti klíčů Androidu). " +
                "Zámek brání v otevření aplikace a skryje ji v přehledu aplikací i z widgetu. " +
                "Zapomenutý PIN nejde obnovit – měj zálohu."
        ) { box ->
            box.addView(switchRow("Zámek PINem", prefs.lockOn) {
                if (prefs.lockOn) startLock(LockActivity.VERIFY, REQ_LOCK_OFF)
                else startLock(LockActivity.SETUP, REQ_LOCK_ON)
            })
            if (prefs.lockOn) {
                if (biometricAvailable()) {
                    box.addView(switchRow("Odemykat otiskem / obličejem", prefs.bio) {
                        prefs.bio = !prefs.bio
                        render()
                    }, lp(MATCH, WRAP).apply { topMargin = dp(10) })
                }
                box.addView(label("Zamknout po odchodu z aplikace", P.SIZE_LABEL, P.DIM),
                    lp(MATCH, WRAP).apply { topMargin = dp(14); bottomMargin = dp(6) })
                val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                listOf(0L to "Hned", 60_000L to "Za 1 min", 300_000L to "Za 5 min").forEach { (ms, name) ->
                    row.addView(pill(name, active = prefs.lockTimeout == ms) {
                        prefs.lockTimeout = ms
                        render()
                    }, lp(WRAP, WRAP).apply { rightMargin = dp(8) })
                }
                box.addView(HorizontalScrollView(this).apply {
                    isHorizontalScrollBarEnabled = false
                    addView(row)
                })
                box.addView(pill("Změnit PIN") { startLock(LockActivity.VERIFY, REQ_PIN_CHANGE) },
                    lp(WRAP, WRAP).apply { topMargin = dp(14) })
            }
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
                "S heslem je soubor zašifrovaný, bez hesla čitelný. Import přidá nové a přepíše jen starší verze."
        ) { box ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            row.addView(pill("Exportovat", active = true) { export() }, lp(WRAP, WRAP).apply { rightMargin = dp(8) })
            row.addView(pill("Importovat") { import() })
            box.addView(row)
            box.addView(label("V aplikaci je " + Fmt.notes(total), P.SIZE_LABEL, P.DIM),
                lp(MATCH, WRAP).apply { topMargin = dp(10) })
        })

        // Automatická záloha
        content.addView(section(
            "Automatická záloha",
            "Jednou denně do složky, kterou vybereš. Drží se posledních 7 záloh, starší se mažou. " +
                "Heslo zálohy zůstává v telefonu zašifrované."
        ) { box ->
            if (prefs.autoBackupDir.isEmpty()) {
                box.addView(pill("Vybrat složku a zapnout", active = true) { pickAutoDir() }, lp(WRAP, WRAP))
            } else {
                val folder = try {
                    DocumentsContract.getTreeDocumentId(Uri.parse(prefs.autoBackupDir)).substringAfter(':').ifEmpty { "kořen úložiště" }
                } catch (e: Exception) {
                    "?"
                }
                val state = when {
                    prefs.autoBackupError.isNotEmpty() -> "Poslední pokus selhal: " + prefs.autoBackupError
                    prefs.lastAutoBackup > 0 -> "Poslední záloha " + Fmt.date(prefs.lastAutoBackup)
                    else -> "Zatím žádná záloha"
                }
                box.addView(label("Složka: $folder", P.SIZE_ROW), lp(MATCH, WRAP))
                box.addView(label(
                    state + " · " + if (prefs.autoBackupPassword.isEmpty()) "bez hesla" else "s heslem",
                    P.SIZE_LABEL, P.DIM
                ), lp(MATCH, WRAP).apply { topMargin = dp(4); bottomMargin = dp(10) })
                val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                row.addView(pill("Zálohovat teď", active = true) {
                    background { if (AutoBackup.run(applicationContext)) "Záloha hotová" else "Záloha selhala: " + prefs.autoBackupError }
                }, lp(WRAP, WRAP).apply { rightMargin = dp(8) })
                row.addView(pill("Jiná složka") { pickAutoDir() }, lp(WRAP, WRAP).apply { rightMargin = dp(8) })
                row.addView(pill("Heslo") { askAutoPassword(null) }, lp(WRAP, WRAP).apply { rightMargin = dp(8) })
                row.addView(pill("Vypnout", danger = true) {
                    releaseAutoDir()
                    prefs.autoBackupDir = ""
                    prefs.autoBackupPassword = ""
                    prefs.autoBackupError = ""
                    AutoBackup.schedule(this)
                    render()
                })
                box.addView(HorizontalScrollView(this).apply {
                    isHorizontalScrollBarEnabled = false
                    addView(row)
                })
            }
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

    override fun onResume() {
        super.onResume()
        lockGuard()
    }

    @Suppress("DEPRECATION")
    private fun startLock(mode: Int, req: Int) {
        startActivityForResult(Intent(this, LockActivity::class.java).putExtra(LockActivity.EXTRA_MODE, mode), req)
    }

    /** Zámek zapnut / vypnut: obnovit okna (skrytí v přehledu), widget a hlavní obrazovku. */
    private fun lockChanged() {
        P.reload(this)
        NotesWidget.updateAll(this)
        recreate()
    }

    private fun themeChanged() {
        P.reload(this)
        NotesWidget.updateAll(this)
        recreate()
    }

    @Suppress("DEPRECATION")
    private fun pickAutoDir() {
        Lock.allowExternal()
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), REQ_AUTO_DIR)
    }

    private fun releaseAutoDir() {
        val old = prefs.autoBackupDir
        if (old.isEmpty()) return
        try {
            contentResolver.releasePersistableUriPermission(
                Uri.parse(old),
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
        } catch (e: Exception) {
        }
    }

    /** Heslo automatické zálohy; [dir] = nově vybraná složka, která se zapne až po potvrzení. */
    private fun askAutoPassword(dir: Uri?) {
        askPassword(
            "Heslo automatické zálohy",
            "S heslem budou zálohy zašifrované. Bez hesla (nech prázdné) budou čitelné. Zapomenuté heslo nejde obnovit.",
            "Uložit", confirm = true, allowEmpty = true
        ) { pw ->
            prefs.autoBackupPassword = pw
            if (dir != null) {
                if (prefs.autoBackupDir != dir.toString()) releaseAutoDir()
                prefs.autoBackupDir = dir.toString()
                prefs.autoBackupError = ""
                AutoBackup.schedule(this)
                background { if (AutoBackup.run(applicationContext)) "Automatická záloha zapnutá, první je hotová" else "Záloha selhala: " + prefs.autoBackupError }
            } else {
                render()
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun pickBackground() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "image/*"
        }
        Lock.allowExternal()
        startActivityForResult(i, REQ_BG)
    }

    private fun export() {
        askPassword(
            "Heslo zálohy",
            "S heslem bude soubor zašifrovaný. Bez hesla (nech prázdné) se uloží jako čitelný text. " +
                "Zapomenuté heslo nejde obnovit.",
            "Pokračovat", confirm = true, allowEmpty = true
        ) { pw ->
            exportPassword = pw
            pickExportFile()
        }
    }

    @Suppress("DEPRECATION")
    private fun pickExportFile() {
        val i = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/json"
            putExtra(Intent.EXTRA_TITLE, "PNote_zaloha_" + Fmt.fileDate(System.currentTimeMillis()) + ".json")
        }
        Lock.allowExternal()
        startActivityForResult(i, REQ_EXPORT)
    }

    @Suppress("DEPRECATION")
    private fun import() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("application/json", "text/plain", "application/octet-stream"))
        }
        Lock.allowExternal()
        startActivityForResult(i, REQ_IMPORT)
    }

    @Deprecated("Activity API")
    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        when (requestCode) {
            REQ_LOCK_ON -> {
                if (resultCode == RESULT_OK) lockChanged()
                return
            }
            REQ_LOCK_OFF -> {
                if (resultCode == RESULT_OK) {
                    prefs.clearLock()
                    lockChanged()
                }
                return
            }
            REQ_PIN_CHANGE -> {
                if (resultCode == RESULT_OK) startLock(LockActivity.SETUP, REQ_LOCK_ON)
                return
            }
            REQ_AUTO_DIR -> {
                val tree = data?.data
                if (resultCode == RESULT_OK && tree != null) {
                    try {
                        contentResolver.takePersistableUriPermission(
                            tree,
                            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                        )
                        askAutoPassword(tree)
                    } catch (e: Exception) {
                        toast("Do téhle složky nejde trvale zapisovat")
                    }
                }
                return
            }
        }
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
                    val pw = exportPassword
                    exportPassword = ""
                    background {
                        val notes = db.all()
                        val plain = Backup.toJson(notes)
                        val out = if (pw.isEmpty()) plain else BackupCrypto.encrypt(plain, pw)
                        contentResolver.openOutputStream(uri, "wt")?.use {
                            it.write(out.toByteArray(Charsets.UTF_8))
                        } ?: error("Soubor nejde zapsat")
                        "Exportováno" + (if (pw.isEmpty()) " (bez hesla): " else " (šifrovaně): ") + Fmt.notes(notes.size)
                    }
                }
                REQ_IMPORT -> {
                    val json = contentResolver.openInputStream(uri)?.use {
                        it.readBytes().toString(Charsets.UTF_8)
                    } ?: error("Soubor nejde přečíst")
                    if (BackupCrypto.isEncrypted(json)) {
                        askPassword("Heslo zálohy", "Záloha je zašifrovaná.", "Importovat",
                            confirm = false, allowEmpty = false) { pw ->
                            background { importJson(BackupCrypto.decrypt(json, pw)) }
                        }
                    } else {
                        background { importJson(json) }
                    }
                }
            }
        } catch (e: Exception) {
            toast("Chyba: " + (e.message ?: e.javaClass.simpleName))
        }
    }

    private fun importJson(json: String): String {
        val (added, updated) = Backup.import(db, json)
        return "Importováno – nové: $added, aktualizované: $updated"
    }

    /** Šifrování hesla chvíli trvá – mimo hlavní vlákno, výsledek jako toast. */
    private fun background(work: () -> String) {
        toast("Pracuji…")
        Thread {
            val result = try {
                work()
            } catch (e: Exception) {
                "Chyba: " + (e.message ?: e.javaClass.simpleName)
            }
            runOnUiThread {
                toast(result)
                if (!isFinishing && !isDestroyed) render()
            }
        }.start()
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()
}
