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
    var trashed: Long = 0
) {
    val inTrash get() = trashed > 0
    val isBlank get() = title.isBlank() && body.isBlank()
}

/** Poznámky leží jen v telefonu, v soukromé databázi aplikace. */
class NoteDb private constructor(ctx: Context) :
    SQLiteOpenHelper(ctx.applicationContext, "pnote.db", null, 1) {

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
                trashed INTEGER NOT NULL DEFAULT 0
            )"""
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {}

    private fun Cursor.toNote() = Note(
        id = getLong(getColumnIndexOrThrow("id")),
        uid = getString(getColumnIndexOrThrow("uid")),
        title = getString(getColumnIndexOrThrow("title")),
        body = getString(getColumnIndexOrThrow("body")),
        pinned = getInt(getColumnIndexOrThrow("pinned")) != 0,
        created = getLong(getColumnIndexOrThrow("created")),
        updated = getLong(getColumnIndexOrThrow("updated")),
        trashed = getLong(getColumnIndexOrThrow("trashed"))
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
        }
        if (n.id == 0L) {
            n.id = writableDatabase.insertOrThrow(T, null, v)
        } else {
            writableDatabase.update(T, v, "id = ?", arrayOf(n.id.toString()))
        }
        return n.id
    }

    fun delete(id: Long) {
        writableDatabase.delete(T, "id = ?", arrayOf(id.toString()))
    }

    fun emptyTrash() {
        writableDatabase.delete(T, "trashed > 0", null)
    }

    /** Smaže poznámky, které jsou v koši déle než [days] dní. */
    fun purgeTrash(days: Int) {
        val limit = System.currentTimeMillis() - days * 24L * 60 * 60 * 1000
        writableDatabase.delete(T, "trashed > 0 AND trashed < ?", arrayOf(limit.toString()))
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
                trashed = o.optLong("trashed", 0)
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
