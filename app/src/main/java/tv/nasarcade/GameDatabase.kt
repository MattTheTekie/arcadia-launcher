package tv.nasarcade

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/** Persistent, indexed catalog of games discovered from SMB and RomM. */
class GameDatabase(context: Context) :
    SQLiteOpenHelper(context, "nas_arcade_library.db", null, 2) {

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
                scanned_at INTEGER NOT NULL,
                last_played INTEGER NOT NULL DEFAULT 0,
                play_count INTEGER NOT NULL DEFAULT 0
            )
        """.trimIndent())
        db.execSQL("CREATE INDEX games_title_idx ON games(title COLLATE NOCASE)")
        db.execSQL("CREATE INDEX games_system_idx ON games(system COLLATE NOCASE)")
        db.execSQL("CREATE INDEX games_last_played_idx ON games(last_played DESC)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            db.execSQL("ALTER TABLE games ADD COLUMN last_played INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE games ADD COLUMN play_count INTEGER NOT NULL DEFAULT 0")
            db.execSQL("CREATE INDEX games_last_played_idx ON games(last_played DESC)")
        }
    }

    /** Persist play history alongside the game catalog. */
    @Synchronized
    fun recordPlay(remotePath: String) {
        val values = ContentValues().apply { put("last_played", System.currentTimeMillis()) }
        writableDatabase.update("games", values, "remote_path = ?", arrayOf(remotePath))
        writableDatabase.execSQL(
            "UPDATE games SET play_count = play_count + 1 WHERE remote_path = ?",
            arrayOf(remotePath)
        )
    }

    @Synchronized
    fun recentlyPlayed(limit: Int = 30): List<Game> {
        val result = mutableListOf<Game>()
        readableDatabase.query(
            "games",
            arrayOf("title", "system", "remote_path", "core_id", "romm_id", "romm_file_name"),
            "last_played > 0", null, null, null, "last_played DESC",
            limit.coerceIn(1, 100).toString()
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val rommIndex = cursor.getColumnIndexOrThrow("romm_id")
                val fileIndex = cursor.getColumnIndexOrThrow("romm_file_name")
                result += Game(cursor.getString(0), cursor.getString(1), cursor.getString(2),
                    cursor.getString(3), if (cursor.isNull(rommIndex)) null else cursor.getLong(rommIndex),
                    if (cursor.isNull(fileIndex)) null else cursor.getString(fileIndex))
            }
        }
        return result
    }

    /** Replace one source after a successful scan without touching other sources. */
    @Synchronized
    fun replaceSource(source: String, games: List<Game>) {
        require(source == "smb" || source == "romm") { "Unknown library source: $source" }
        val db = writableDatabase
        db.beginTransaction()
        try {
            val history = mutableMapOf<String, Pair<Long, Int>>()
            db.query("games", arrayOf("remote_path", "last_played", "play_count"),
                "source = ?", arrayOf(source), null, null, null).use { cursor ->
                while (cursor.moveToNext()) history[cursor.getString(0)] = cursor.getLong(1) to cursor.getInt(2)
            }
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
                    val played = history[game.remoteRomPath]
                    put("last_played", played?.first ?: 0L)
                    put("play_count", played?.second ?: 0)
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
