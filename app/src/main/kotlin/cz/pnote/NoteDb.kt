package cz.pnote

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

data class Note(
    var id: Long = 0,
    var uid: String = UUID.randomUUID().toString(),
    var title: String = "",
    var body: String = "",
    var pinned: Boolean = false,
    var created: Long = System.currentTimeMillis(),
    var updated: Long = System.currentTimeMillis(),
    /** 0 = není v koši, jinak čas přesunu do koše */
    var trashed: Long = 0,
    /** kontrolní seznam místo textu */
    var checklist: Boolean = false,
    /** čas připomínky, 0 = žádná */
    var remind: Long = 0,
    /** index barvy z [NoteColors], 0 = bez barvy */
    var color: Int = 0,
    /** štítky oddělené čárkou */
    var labels: String = "",
    /** obsah nejde dešifrovat – při ukládání se název a text nepřepíšou */
    var broken: Boolean = false
) {
    val inTrash get() = trashed > 0

    fun labelList(): List<String> = Labels.parse(labels)
    val isBlank get() = title.isBlank() && body.isBlank()

    fun displayTitle(): String = title.trim().ifEmpty {
        if (checklist) "" else body.trim().lineSequence().firstOrNull()?.trim().orEmpty()
    }

    fun preview(): String = when {
        checklist -> Checklist.preview(body)
        title.isNotBlank() -> body.trim()
        else -> body.trim().lineSequence().drop(1).joinToString("\n").trim()
    }

    fun shareText(): String =
        listOf(title.trim(), if (checklist) Checklist.share(body) else body.trim())
            .filter { it.isNotEmpty() }.joinToString("\n\n")
}

/**
 * Poznámky leží jen v telefonu, v soukromé databázi aplikace.
 * Název a text jsou zašifrované (viz [Crypto]), smazaná data SQLite přepisuje nulami.
 */
class NoteDb private constructor(ctx: Context) :
    SQLiteOpenHelper(ctx.applicationContext, "pnote.db", null, 4) {

    private val app: Context = ctx.applicationContext
    private var migrated = false

    companion object {
        @Volatile private var inst: NoteDb? = null
        fun get(ctx: Context): NoteDb =
            inst ?: synchronized(this) { inst ?: NoteDb(ctx).also { inst = it } }

        private const val T = "notes"
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE $T (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                uid TEXT NOT NULL UNIQUE,
                title TEXT NOT NULL DEFAULT '',
                body TEXT NOT NULL DEFAULT '',
                pinned INTEGER NOT NULL DEFAULT 0,
                created INTEGER NOT NULL,
                updated INTEGER NOT NULL,
                trashed INTEGER NOT NULL DEFAULT 0,
                checklist INTEGER NOT NULL DEFAULT 0,
                remind INTEGER NOT NULL DEFAULT 0,
                color INTEGER NOT NULL DEFAULT 0,
                labels TEXT NOT NULL DEFAULT ''
            )"""
        )
    }

    override fun onConfigure(db: SQLiteDatabase) {
        db.rawQuery("PRAGMA secure_delete = ON", null).use { it.moveToFirst() }
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) db.execSQL("ALTER TABLE $T ADD COLUMN checklist INTEGER NOT NULL DEFAULT 0")
        if (oldVersion < 3) encryptExisting(db)
        if (oldVersion < 4) {
            db.execSQL("ALTER TABLE $T ADD COLUMN remind INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE $T ADD COLUMN color INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE $T ADD COLUMN labels TEXT NOT NULL DEFAULT ''")
        }
    }

    /** 1.5: zašifrovat poznámky uložené dřívějšími verzemi. */
    private fun encryptExisting(db: SQLiteDatabase) {
        val rows = ArrayList<Triple<Long, String, String>>()
        db.query(T, arrayOf("id", "title", "body"), null, null, null, null, null).use { c ->
            while (c.moveToNext()) rows.add(Triple(c.getLong(0), c.getString(1), c.getString(2)))
        }
        for ((id, title, body) in rows) {
            val v = ContentValues().apply {
                put("title", if (Crypto.isEncrypted(title)) title else Crypto.enc(title))
                put("body", if (Crypto.isEncrypted(body)) body else Crypto.enc(body))
            }
            db.update(T, v, "id = ?", arrayOf(id.toString()))
        }
        migrated = true
    }

    /** Po šifrování setřást soubor, aby v něm nezůstaly staré čitelné stránky. */
    override fun onOpen(db: SQLiteDatabase) {
        if (migrated) {
            migrated = false
            try { db.execSQL("VACUUM") } catch (e: Exception) {}
        }
    }

    /** Po každé změně obnovit widget na ploše. */
    private fun changed() = NotesWidget.refresh(app)

    private fun Cursor.toNote(): Note {
        val title = Crypto.dec(getString(getColumnIndexOrThrow("title")))
        val body = Crypto.dec(getString(getColumnIndexOrThrow("body")))
        return Note(
            id = getLong(getColumnIndexOrThrow("id")),
            uid = getString(getColumnIndexOrThrow("uid")),
            title = title,
            body = body,
            pinned = getInt(getColumnIndexOrThrow("pinned")) != 0,
            created = getLong(getColumnIndexOrThrow("created")),
            updated = getLong(getColumnIndexOrThrow("updated")),
            trashed = getLong(getColumnIndexOrThrow("trashed")),
            checklist = getInt(getColumnIndexOrThrow("checklist")) != 0,
            remind = getLong(getColumnIndexOrThrow("remind")),
            color = getInt(getColumnIndexOrThrow("color")),
            labels = Crypto.dec(getString(getColumnIndexOrThrow("labels"))).let { if (it == Crypto.BROKEN) "" else it },
            broken = title == Crypto.BROKEN || body == Crypto.BROKEN
        )
    }

    private fun query(where: String?, args: Array<String>?): List<Note> {
        val out = ArrayList<Note>()
        readableDatabase.query(T, null, where, args, null, null, "updated DESC").use { c ->
            while (c.moveToNext()) out.add(c.toNote())
        }
        return out
    }

    fun all(): List<Note> = query(null, null)

    /** poznámky s připomínkou v budoucnu – po restartu telefonu se znovu naplánují */
    fun withReminders(): List<Note> = query("remind > ? AND trashed = 0", arrayOf(System.currentTimeMillis().toString()))

    /** všechny použité štítky, abecedně */
    fun allLabels(): List<String> {
        val col = java.text.Collator.getInstance(java.util.Locale.forLanguageTag("cs-CZ"))
        return all().filter { !it.inTrash }.flatMap { it.labelList() }.distinctBy { it.lowercase() }.sortedWith(col)
    }

    fun get(id: Long): Note? = query("id = ?", arrayOf(id.toString())).firstOrNull()

    fun byUid(uid: String): Note? = query("uid = ?", arrayOf(uid)).firstOrNull()

    fun save(n: Note): Long {
        val v = ContentValues().apply {
            put("uid", n.uid)
            if (!n.broken) {
                put("title", Crypto.enc(n.title))
                put("body", Crypto.enc(n.body))
            }
            put("pinned", if (n.pinned) 1 else 0)
            put("created", n.created)
            put("updated", n.updated)
            put("trashed", n.trashed)
            put("checklist", if (n.checklist) 1 else 0)
            put("remind", n.remind)
            put("color", n.color)
            put("labels", Crypto.enc(Labels.join(n.labelList())))
        }
        if (n.id == 0L) {
            if (n.broken) return 0
            n.id = writableDatabase.insertOrThrow(T, null, v)
        } else {
            writableDatabase.update(T, v, "id = ?", arrayOf(n.id.toString()))
        }
        Reminders.schedule(app, n)
        changed()
        return n.id
    }

    fun delete(id: Long) {
        writableDatabase.delete(T, "id = ?", arrayOf(id.toString()))
        Reminders.cancel(app, id)
        changed()
    }

    fun emptyTrash() {
        for (n in query("trashed > 0", null)) Reminders.cancel(app, n.id)
        writableDatabase.delete(T, "trashed > 0", null)
        changed()
    }

    /** Smaže poznámky, které jsou v koši déle než [days] dní. */
    fun purgeTrash(days: Int) {
        val limit = System.currentTimeMillis() - days * 24L * 60 * 60 * 1000
        for (old in query("trashed > 0 AND trashed < ?", arrayOf(limit.toString()))) Reminders.cancel(app, old.id)
        val n = writableDatabase.delete(T, "trashed > 0 AND trashed < ?", arrayOf(limit.toString()))
        if (n > 0) changed()
    }
}

class Prefs(ctx: Context) {
    private val sp = ctx.getSharedPreferences("pnote", Context.MODE_PRIVATE)

    /** "updated" | "created" | "title" */
    var sort: String
        get() = sp.getString("sort", "updated") ?: "updated"
        set(v) = sp.edit().putString("sort", v).apply()

    var autoPurge: Boolean
        get() = sp.getBoolean("autoPurge", true)
        set(v) = sp.edit().putBoolean("autoPurge", v).apply()

    /** světlý motiv (jinak tmavý) */
    var lightTheme: Boolean
        get() = sp.getBoolean("lightTheme", false)
        set(v) = sp.edit().putBoolean("lightTheme", v).apply()

    /** vlastní obrázek pozadí v soukromé složce aplikace */
    var customBg: Boolean
        get() = sp.getBoolean("customBg", false)
        set(v) = sp.edit().putBoolean("customBg", v).apply()

    /** násobek velikosti písma: 0.9 / 1.0 / 1.15 / 1.3 */
    var fontScale: Float
        get() = sp.getFloat("fontScale", 1f)
        set(v) = sp.edit().putFloat("fontScale", v).apply()

    /** zobrazení v dlaždicích místo seznamu */
    var tiles: Boolean
        get() = sp.getBoolean("tiles", false)
        set(v) = sp.edit().putBoolean("tiles", v).apply()

    // ---------- automatická záloha ----------

    /** složka (strom SAF) pro automatické zálohy, prázdné = vypnuto */
    var autoBackupDir: String
        get() = sp.getString("autoBackupDir", "") ?: ""
        set(v) = sp.edit().putString("autoBackupDir", v).apply()

    /** heslo automatické zálohy – uložené zašifrované klíčem z úložiště klíčů */
    var autoBackupPassword: String
        get() = Crypto.dec(sp.getString("autoBackupPw", "") ?: "").let { if (it == Crypto.BROKEN) "" else it }
        set(v) = sp.edit().putString("autoBackupPw", Crypto.enc(v)).apply()

    var lastAutoBackup: Long
        get() = sp.getLong("lastAutoBackup", 0L)
        set(v) = sp.edit().putLong("lastAutoBackup", v).apply()

    /** text poslední chyby automatické zálohy, prázdné = v pořádku */
    var autoBackupError: String
        get() = sp.getString("autoBackupError", "") ?: ""
        set(v) = sp.edit().putString("autoBackupError", v).apply()

    // ---------- zámek aplikace ----------

    var lockOn: Boolean
        get() = sp.getBoolean("lockOn", false)
        set(v) = sp.edit().putBoolean("lockOn", v).apply()

    val pinSalt: String get() = sp.getString("pinSalt", "") ?: ""
    val pinHash: String get() = sp.getString("pinHash", "") ?: ""
    val pinLen: Int get() = sp.getInt("pinLen", 4)

    /** odemykání otiskem / obličejem */
    var bio: Boolean
        get() = sp.getBoolean("bio", false)
        set(v) = sp.edit().putBoolean("bio", v).apply()

    /** po jak dlouhé době na pozadí se zamkne (ms) */
    var lockTimeout: Long
        get() = sp.getLong("lockTimeout", 0L)
        set(v) = sp.edit().putLong("lockTimeout", v).apply()

    var pinFails: Int
        get() = sp.getInt("pinFails", 0)
        set(v) = sp.edit().putInt("pinFails", v).apply()

    var lockoutUntil: Long
        get() = sp.getLong("lockoutUntil", 0L)
        set(v) = sp.edit().putLong("lockoutUntil", v).apply()

    fun setPin(pin: String) {
        val salt = PinHash.newSalt()
        sp.edit()
            .putString("pinSalt", salt)
            .putString("pinHash", PinHash.hash(pin, salt))
            .putInt("pinLen", pin.length)
            .putInt("pinFails", 0)
            .putLong("lockoutUntil", 0L)
            .apply()
    }

    fun clearLock() {
        sp.edit()
            .putBoolean("lockOn", false)
            .putBoolean("bio", false)
            .remove("pinSalt").remove("pinHash").remove("pinLen")
            .putInt("pinFails", 0)
            .putLong("lockoutUntil", 0L)
            .apply()
    }
}

/** Záloha do souboru JSON – pro přenos do nového telefonu. Nic se nikam neposílá. */
object Backup {
    fun toJson(notes: List<Note>): String {
        val arr = JSONArray()
        for (n in notes.filter { !it.broken }) {
            arr.put(JSONObject().apply {
                put("uid", n.uid)
                put("title", n.title)
                put("body", n.body)
                put("pinned", n.pinned)
                put("created", n.created)
                put("updated", n.updated)
                put("trashed", n.trashed)
                put("checklist", n.checklist)
                put("remind", n.remind)
                put("color", n.color)
                put("labels", n.labels)
            })
        }
        return JSONObject().apply {
            put("app", "PNote")
            put("format", 1)
            put("exported", System.currentTimeMillis())
            put("notes", arr)
        }.toString(2)
    }

    /** Vrací (nové, aktualizované). Shoda podle uid, novější verze vyhrává. */
    fun import(db: NoteDb, json: String): Pair<Int, Int> {
        val root = JSONObject(json)
        require(root.optString("app") == "PNote") { "Soubor není záloha PNote" }
        val arr = root.getJSONArray("notes")
        var added = 0
        var updated = 0
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val now = System.currentTimeMillis()
            val incoming = Note(
                uid = o.optString("uid").ifBlank { java.util.UUID.randomUUID().toString() },
                title = o.optString("title"),
                body = o.optString("body"),
                pinned = o.optBoolean("pinned"),
                created = o.optLong("created", now),
                updated = o.optLong("updated", now),
                trashed = o.optLong("trashed", 0),
                checklist = o.optBoolean("checklist", false),
                remind = o.optLong("remind", 0),
                color = o.optInt("color", 0),
                labels = o.optString("labels", "")
            )
            val existing = db.byUid(incoming.uid)
            if (existing == null) {
                db.save(incoming)
                added++
            } else if (incoming.updated > existing.updated) {
                incoming.id = existing.id
                db.save(incoming)
                updated++
            }
        }
        return added to updated
    }
}
