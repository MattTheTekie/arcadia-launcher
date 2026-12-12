package tv.nasarcade

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/** Persistent, indexed catalog of games discovered from SMB and RomM. */
class GameDatabase(context: Context) :
    SQLiteOpenHelper(context, "nas_arcade_library.db", null, 1) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("""
            CREATE TABLE games (
                remote_path TEXT PRIMARY KEY NOT NULL,
                title TEXT NOT NULL,
                system TEXT NOT NULL,
                core_id TEXT NOT NULL,
                romm_id INTEGER,
                romm_file_name TEXT,
                source TEXT NOT NULL DEFAULT 'smb',
                scanned_at INTEGER NOT NULL
            )
        """.trimIndent())
        db.execSQL("CREATE INDEX games_title_idx ON games(title COLLATE NOCASE)")
        db.execSQL("CREATE INDEX games_system_idx ON games(system COLLATE NOCASE)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // Version 1 is the initial on-device catalog schema.
    }

    /** Replace one source after a successful scan without touching other sources. */
    @Synchronized
    fun replaceSource(source: String, games: List<Game>) {
        require(source == "smb" || source == "romm") { "Unknown library source: $source" }
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete("games", "source = ?", arrayOf(source))
            val now = System.currentTimeMillis()
            games.distinctBy { it.remoteRomPath }.forEach { game ->
                val values = ContentValues().apply {
                    put("remote_path", game.remoteRomPath)
                    put("title", game.title)
                    put("system", game.system)
                    put("core_id", game.coreId)
                    if (game.rommId == null) putNull("romm_id") else put("romm_id", game.rommId)
                    if (game.rommFileName == null) putNull("romm_file_name") else put("romm_file_name", game.rommFileName)
                    put("source", source)
                    put("scanned_at", now)
                }
                db.insertOrThrow("games", null, values)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    @Synchronized
    fun replaceAll(games: List<Game>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete("games", null, null)
            val now = System.currentTimeMillis()
            games.distinctBy { it.remoteRomPath }.forEach { game ->
                val values = ContentValues().apply {
                    put("remote_path", game.remoteRomPath)
                    put("title", game.title)
                    put("system", game.system)
                    put("core_id", game.coreId)
                    if (game.rommId == null) putNull("romm_id") else put("romm_id", game.rommId)
                    if (game.rommFileName == null) putNull("romm_file_name") else put("romm_file_name", game.rommFileName)
                    put("source", if (game.rommId == null) "smb" else "romm")
                    put("scanned_at", now)
                }
                db.insertOrThrow("games", null, values)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    @Synchronized
    fun allGames(): List<Game> {
        val result = mutableListOf<Game>()
        readableDatabase.query(
            "games",
            arrayOf("title", "system", "remote_path", "core_id", "romm_id", "romm_file_name"),
            null, null, null, null, "title COLLATE NOCASE ASC"
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val rommIndex = cursor.getColumnIndexOrThrow("romm_id")
                val fileIndex = cursor.getColumnIndexOrThrow("romm_file_name")
                result += Game(
                    title = cursor.getString(0),
                    system = cursor.getString(1),
                    remoteRomPath = cursor.getString(2),
                    coreId = cursor.getString(3),
                    rommId = if (cursor.isNull(rommIndex)) null else cursor.getLong(rommIndex),
                    rommFileName = if (cursor.isNull(fileIndex)) null else cursor.getString(fileIndex)
                )
            }
        }
        return result
    }
}
