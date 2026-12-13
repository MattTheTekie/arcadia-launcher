package tv.nasarcade

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/** Persistent, indexed catalog of games discovered from SMB and RomM. */
class GameDatabase(context: Context) :
    SQLiteOpenHelper(context, "nas_arcade_library.db", null, 5) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("""
            CREATE TABLE games (
                remote_path TEXT PRIMARY KEY NOT NULL,
                title TEXT NOT NULL,
                system TEXT NOT NULL,
                core_id TEXT NOT NULL,
                romm_id INTEGER,
                romm_file_name TEXT,
                flashpoint_zip_url TEXT,
                flashpoint_launch_command TEXT,
                flashpoint_developer TEXT,
                flashpoint_description TEXT,
                flashpoint_tags TEXT,
                source TEXT NOT NULL DEFAULT 'smb',
                scanned_at INTEGER NOT NULL,
                last_played INTEGER NOT NULL DEFAULT 0,
                play_count INTEGER NOT NULL DEFAULT 0
            )
        """.trimIndent())
        db.execSQL("CREATE INDEX games_title_idx ON games(title COLLATE NOCASE)")
        db.execSQL("CREATE INDEX games_system_idx ON games(system COLLATE NOCASE)")
        db.execSQL("CREATE INDEX games_last_played_idx ON games(last_played DESC)")
        createFavoritesTable(db)
        createRecentTable(db)
    }

    private fun createRecentTable(db: SQLiteDatabase) {
        db.execSQL("""
            CREATE TABLE IF NOT EXISTS recent_games (
                remote_path TEXT PRIMARY KEY NOT NULL,
                title TEXT NOT NULL,
                system TEXT NOT NULL,
                core_id TEXT NOT NULL,
                romm_id INTEGER,
                romm_file_name TEXT,
                flashpoint_zip_url TEXT,
                flashpoint_launch_command TEXT,
                flashpoint_developer TEXT,
                flashpoint_description TEXT,
                flashpoint_tags TEXT,
                played_at INTEGER NOT NULL
            )
        """.trimIndent())
        db.execSQL("CREATE INDEX IF NOT EXISTS recent_played_idx ON recent_games(played_at DESC)")
    }

    private fun createFavoritesTable(db: SQLiteDatabase) {
        db.execSQL("""
            CREATE TABLE IF NOT EXISTS favorite_games (
                remote_path TEXT PRIMARY KEY NOT NULL,
                title TEXT NOT NULL,
                system TEXT NOT NULL,
                core_id TEXT NOT NULL,
                romm_id INTEGER,
                romm_file_name TEXT,
                flashpoint_zip_url TEXT,
                flashpoint_launch_command TEXT,
                flashpoint_developer TEXT,
                flashpoint_description TEXT,
                flashpoint_tags TEXT,
                added_at INTEGER NOT NULL
            )
        """.trimIndent())
        db.execSQL("CREATE INDEX IF NOT EXISTS favorites_added_idx ON favorite_games(added_at DESC)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            db.execSQL("ALTER TABLE games ADD COLUMN last_played INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE games ADD COLUMN play_count INTEGER NOT NULL DEFAULT 0")
            db.execSQL("CREATE INDEX games_last_played_idx ON games(last_played DESC)")
        }
        if (oldVersion < 3) createFavoritesTable(db)
        if (oldVersion < 4) {
            createRecentTable(db)
            db.execSQL("""
                INSERT OR REPLACE INTO recent_games
                (remote_path, title, system, core_id, romm_id, romm_file_name,
                 played_at)
                SELECT remote_path, title, system, core_id, romm_id, romm_file_name,
                       last_played
                FROM games WHERE last_played > 0
            """.trimIndent())
        }
        if (oldVersion < 5) {
            db.execSQL("ALTER TABLE games ADD COLUMN flashpoint_zip_url TEXT")
            db.execSQL("ALTER TABLE games ADD COLUMN flashpoint_launch_command TEXT")
            db.execSQL("ALTER TABLE games ADD COLUMN flashpoint_developer TEXT")
            db.execSQL("ALTER TABLE games ADD COLUMN flashpoint_description TEXT")
            db.execSQL("ALTER TABLE games ADD COLUMN flashpoint_tags TEXT")
        }
    }

    @Synchronized
    fun setFavorite(game: Game, favorite: Boolean) {
        val db = writableDatabase
        if (!favorite) {
            db.delete("favorite_games", "remote_path = ?", arrayOf(game.remoteRomPath))
            return
        }
        val values = ContentValues().apply {
            put("remote_path", game.remoteRomPath)
            put("title", game.title)
            put("system", game.system)
            put("core_id", game.coreId)
            if (game.rommId == null) putNull("romm_id") else put("romm_id", game.rommId)
            if (game.rommFileName == null) putNull("romm_file_name") else put("romm_file_name", game.rommFileName)
            put("flashpoint_zip_url", game.flashpointZipUrl)
            put("flashpoint_launch_command", game.flashpointLaunchCommand)
            put("flashpoint_developer", game.flashpointDeveloper)
            put("flashpoint_description", game.flashpointDescription)
            put("flashpoint_tags", game.flashpointTags)
            put("added_at", System.currentTimeMillis())
        }
        db.insertWithOnConflict("favorite_games", null, values, SQLiteDatabase.CONFLICT_REPLACE)
    }

    @Synchronized
    fun isFavorite(remotePath: String): Boolean =
        readableDatabase.query("favorite_games", arrayOf("remote_path"), "remote_path = ?",
            arrayOf(remotePath), null, null, null, "1").use { it.moveToFirst() }

    @Synchronized
    fun favoriteGames(): List<Game> = readGameRows("favorite_games", "added_at DESC", 5000)

    private fun readGameRows(table: String, order: String, limit: Int): List<Game> {
        val result = mutableListOf<Game>()
        readableDatabase.query(table,
            arrayOf("title", "system", "remote_path", "core_id", "romm_id", "romm_file_name",
                "flashpoint_zip_url", "flashpoint_launch_command", "flashpoint_developer",
                "flashpoint_description", "flashpoint_tags"),
            null, null, null, null, order, limit.coerceIn(1, 5000).toString()
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val rommIndex = cursor.getColumnIndexOrThrow("romm_id")
                val fileIndex = cursor.getColumnIndexOrThrow("romm_file_name")
                result += Game(
                    title = cursor.getString(0), system = cursor.getString(1),
                    remoteRomPath = cursor.getString(2), coreId = cursor.getString(3),
                    rommId = if (cursor.isNull(rommIndex)) null else cursor.getLong(rommIndex),
                    rommFileName = if (cursor.isNull(fileIndex)) null else cursor.getString(fileIndex),
                    flashpointZipUrl = cursor.getString(6), flashpointLaunchCommand = cursor.getString(7),
                    flashpointDeveloper = cursor.getString(8), flashpointDescription = cursor.getString(9),
                    flashpointTags = cursor.getString(10)
                )
            }
        }
        return result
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
    fun recordPlay(game: Game) {
        recordPlay(game.remoteRomPath)
        val values = ContentValues().apply {
            put("remote_path", game.remoteRomPath)
            put("title", game.title)
            put("system", game.system)
            put("core_id", game.coreId)
            if (game.rommId == null) putNull("romm_id") else put("romm_id", game.rommId)
            if (game.rommFileName == null) putNull("romm_file_name") else put("romm_file_name", game.rommFileName)
            put("flashpoint_zip_url", game.flashpointZipUrl)
            put("flashpoint_launch_command", game.flashpointLaunchCommand)
            put("flashpoint_developer", game.flashpointDeveloper)
            put("flashpoint_description", game.flashpointDescription)
            put("flashpoint_tags", game.flashpointTags)
            put("played_at", System.currentTimeMillis())
        }
        writableDatabase.insertWithOnConflict("recent_games", null, values, SQLiteDatabase.CONFLICT_REPLACE)
    }

    @Synchronized
    fun recentlyPlayed(limit: Int = 30): List<Game> =
        readGameRows("recent_games", "played_at DESC", limit)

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
    fun allFlashpointGames(): List<Game> = allGames().filter { it.isFlashpoint }

    /** Persist every Flashpoint search result so the archive index survives app restarts. */
    @Synchronized
    fun upsertFlashpoint(games: List<Game>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val now = System.currentTimeMillis()
            games.filter { it.isFlashpoint }.distinctBy { it.remoteRomPath }.forEach { game ->
                val values = ContentValues().apply {
                    put("remote_path", game.remoteRomPath)
                    put("title", game.title)
                    put("system", "Flashpoint")
                    put("core_id", game.coreId)
                    putNull("romm_id")
                    putNull("romm_file_name")
                    put("flashpoint_zip_url", game.flashpointZipUrl)
                    put("flashpoint_launch_command", game.flashpointLaunchCommand)
                    put("flashpoint_developer", game.flashpointDeveloper)
                    put("flashpoint_description", game.flashpointDescription)
                    put("flashpoint_tags", game.flashpointTags)
                    put("source", "flashpoint")
                    put("scanned_at", now)
                    put("last_played", 0L)
                    put("play_count", 0)
                }
                db.insertWithOnConflict("games", null, values, SQLiteDatabase.CONFLICT_REPLACE)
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
            arrayOf("title", "system", "remote_path", "core_id", "romm_id", "romm_file_name",
                "flashpoint_zip_url", "flashpoint_launch_command", "flashpoint_developer",
                "flashpoint_description", "flashpoint_tags"),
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
                    rommFileName = if (cursor.isNull(fileIndex)) null else cursor.getString(fileIndex),
                    flashpointZipUrl = cursor.getString(6),
                    flashpointLaunchCommand = cursor.getString(7),
                    flashpointDeveloper = cursor.getString(8),
                    flashpointDescription = cursor.getString(9),
                    flashpointTags = cursor.getString(10)
                )
            }
        }
        return result
    }
}
