// Where GitHub answers outlast the app: an SQLite database of the last answer to each read (keyed
// as GithubCache keys them) and when each repository was last prefetched.
package dev.neoworks.neo.github

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/** What GithubCache keeps its answers in beside memory. */
interface GithubStore {
    fun get(key: String): String?

    fun put(key: String, value: String)

    /** When [repo] was last prefetched (epoch millis), or null. */
    fun prefetchedAt(repo: String): Long?

    fun setPrefetched(repo: String, at: Long)
}

/** For tests and for a client that keeps nothing past memory. */
class MemoryStore : GithubStore {
    private val answers = HashMap<String, String>()
    private val prefetched = HashMap<String, Long>()

    @Synchronized override fun get(key: String): String? = answers[key]

    @Synchronized override fun put(key: String, value: String) {
        answers[key] = value
    }

    @Synchronized override fun prefetchedAt(repo: String): Long? = prefetched[repo]

    @Synchronized override fun setPrefetched(repo: String, at: Long) {
        prefetched[repo] = at
    }
}

/** At most this many answers; the ones written longest ago go first. */
private const val MAX_ANSWERS = 5_000

class SqliteStore(context: Context) : SQLiteOpenHelper(context, "github.db", null, 1), GithubStore {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE answers (key TEXT PRIMARY KEY, value TEXT NOT NULL, at INTEGER NOT NULL)")
        db.execSQL("CREATE INDEX answers_at ON answers (at)")
        db.execSQL("CREATE TABLE prefetched (repo TEXT PRIMARY KEY, at INTEGER NOT NULL)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    override fun get(key: String): String? =
        readableDatabase.rawQuery("SELECT value FROM answers WHERE key = ?", arrayOf(key)).use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }

    override fun put(key: String, value: String) {
        val db = writableDatabase
        db.insertWithOnConflict(
            "answers",
            null,
            ContentValues().apply {
                put("key", key)
                put("value", value)
                put("at", System.currentTimeMillis())
            },
            SQLiteDatabase.CONFLICT_REPLACE,
        )
        db.execSQL(
            "DELETE FROM answers WHERE key IN (SELECT key FROM answers ORDER BY at DESC LIMIT -1 OFFSET ?)",
            arrayOf(MAX_ANSWERS),
        )
    }

    override fun prefetchedAt(repo: String): Long? =
        readableDatabase.rawQuery("SELECT at FROM prefetched WHERE repo = ?", arrayOf(repo)).use { c ->
            if (c.moveToFirst()) c.getLong(0) else null
        }

    override fun setPrefetched(repo: String, at: Long) {
        writableDatabase.insertWithOnConflict(
            "prefetched",
            null,
            ContentValues().apply {
                put("repo", repo)
                put("at", at)
            },
            SQLiteDatabase.CONFLICT_REPLACE,
        )
    }
}
