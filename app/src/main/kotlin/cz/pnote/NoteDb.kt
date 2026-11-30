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
    var checklist: Boolean = false
) {
    val inTrash get() = trashed > 0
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

/** Poznámky leží jen v telefonu, v soukromé databázi aplikace. */
class NoteDb private constructor(ctx: Context) :
    SQLiteOpenHelper(ctx.applicationContext, "pnote.db", null, 2) {

    private val app: Context = ctx.applicationContext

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
                checklist INTEGER NOT NULL DEFAULT 0
            )"""
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) db.execSQL("ALTER TABLE $T ADD COLUMN checklist INTEGER NOT NULL DEFAULT 0")
    }

    /** Po každé změně obnovit widget na ploše. */
    private fun changed() = NotesWidget.refresh(app)

    private fun Cursor.toNote() = Note(
        id = getLong(getColumnIndexOrThrow("id")),
        uid = getString(getColumnIndexOrThrow("uid")),
        title = getString(getColumnIndexOrThrow("title")),
        body = getString(getColumnIndexOrThrow("body")),
        pinned = getInt(getColumnIndexOrThrow("pinned")) != 0,
        created = getLong(getColumnIndexOrThrow("created")),
        updated = getLong(getColumnIndexOrThrow("updated")),
        trashed = getLong(getColumnIndexOrThrow("trashed")),
        checklist = getInt(getColumnIndexOrThrow("checklist")) != 0
    )

    private fun query(where: String?, args: Array<String>?): List<Note> {
        val out = ArrayList<Note>()
        readableDatabase.query(T, null, where, args, null, null, "updated DESC").use { c ->
            while (c.moveToNext()) out.add(c.toNote())
        }
        return out
    }

    fun all(): List<Note> = query(null, null)

    fun get(id: Long): Note? = query("id = ?", arrayOf(id.toString())).firstOrNull()

    fun byUid(uid: String): Note? = query("uid = ?", arrayOf(uid)).firstOrNull()

    fun save(n: Note): Long {
        val v = ContentValues().apply {
            put("uid", n.uid)
            put("title", n.title)
            put("body", n.body)
            put("pinned", if (n.pinned) 1 else 0)
            put("created", n.created)
            put("updated", n.updated)
            put("trashed", n.trashed)
            put("checklist", if (n.checklist) 1 else 0)
        }
        if (n.id == 0L) {
            n.id = writableDatabase.insertOrThrow(T, null, v)
        } else {
            writableDatabase.update(T, v, "id = ?", arrayOf(n.id.toString()))
        }
        changed()
        return n.id
    }

    fun delete(id: Long) {
        writableDatabase.delete(T, "id = ?", arrayOf(id.toString()))
        changed()
    }

    fun emptyTrash() {
        writableDatabase.delete(T, "trashed > 0", null)
        changed()
    }

    /** Smaže poznámky, které jsou v koši déle než [days] dní. */
    fun purgeTrash(days: Int) {
        val limit = System.currentTimeMillis() - days * 24L * 60 * 60 * 1000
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
}

/** Záloha do souboru JSON – pro přenos do nového telefonu. Nic se nikam neposílá. */
object Backup {
    fun toJson(notes: List<Note>): String {
        val arr = JSONArray()
        for (n in notes) {
            arr.put(JSONObject().apply {
                put("uid", n.uid)
                put("title", n.title)
                put("body", n.body)
                put("pinned", n.pinned)
                put("created", n.created)
                put("updated", n.updated)
                put("trashed", n.trashed)
                put("checklist", n.checklist)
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
                checklist = o.optBoolean("checklist", false)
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
