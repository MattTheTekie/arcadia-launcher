package tv.nasarcade

import android.content.Intent
import android.os.Bundle
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {
    private lateinit var featuredAdapter: GameAdapter
    private lateinit var continueAdapter: GameAdapter
    private lateinit var recentAdapter: GameAdapter
    private lateinit var status: TextView
    private lateinit var heroTitle: TextView
    private lateinit var heroMeta: TextView
    private lateinit var heroDescription: TextView
    private lateinit var heroArtwork: ImageView
    private var allGames: List<Game> = emptyList()
    private val io = Executors.newSingleThreadExecutor()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        status = findViewById(R.id.status)
        heroTitle = findViewById(R.id.heroTitle)
        heroMeta = findViewById(R.id.heroMeta)
        heroDescription = findViewById(R.id.heroDescription)
        heroArtwork = findViewById(R.id.heroArtwork)

        val openGame: (Game) -> Unit = { game ->
            rememberPlayed(game)
            startActivity(Intent(this, PlayerActivity::class.java).apply {
                putExtra("title", game.title); putExtra("romPath", game.remoteRomPath)
                putExtra("coreId", game.coreId)
                game.rommId?.let { putExtra("rommId", it) }
                game.rommFileName?.let { putExtra("rommFileName", it) }
            })
        }
        val onFocus: (Game) -> Unit = { showSelected(it) }
        featuredAdapter = GameAdapter(emptyList(), openGame, onFocus)
        continueAdapter = GameAdapter(emptyList(), openGame, onFocus)
        recentAdapter = GameAdapter(emptyList(), openGame, onFocus)
        bindShelf(R.id.featuredList, featuredAdapter)
        bindShelf(R.id.continueList, continueAdapter)
        bindShelf(R.id.recentList, recentAdapter)

        findViewById<Button>(R.id.searchButton).setOnClickListener { showSearch() }
        findViewById<Button>(R.id.collectionButton).setOnClickListener { scanLibrary() }
        findViewById<Button>(R.id.playlistsButton).setOnClickListener { status.text = "Playlists are coming soon." }
        findViewById<Button>(R.id.mediaButton).setOnClickListener { status.text = "Media browsing is not configured." }
        findViewById<Button>(R.id.systemButton).setOnClickListener { showSystemActions() }
        findViewById<Button>(R.id.connectButton).setOnClickListener { SmbSettingsActivity.show(this) { scanLibrary() } }
        findViewById<Button>(R.id.settingsButton).setOnClickListener { showSystemActions() }
        findViewById<Button>(R.id.scanButton).setOnClickListener { scanLibrary() }
        findViewById<Button>(R.id.rommButton).setOnClickListener { RomMSettingsActivity.show(this) { scanLibrary() } }
        findViewById<Button>(R.id.controllerButton).setOnClickListener { startActivity(Intent(this, ControllerActivity::class.java)) }
        allGames = runCatching { GameDatabase(this).allGames() }.getOrDefault(emptyList())
        if (allGames.isNotEmpty()) {
            updateShelves(allGames)
            status.text = "${allGames.size} games loaded from your catalog • refreshing sources…"
        } else {
            status.text = "Connect SMB or RomM, then scan your library."
        }
        scanLibrary()
    }

    private fun bindShelf(id: Int, shelfAdapter: GameAdapter) {
        findViewById<RecyclerView>(id).apply {
            layoutManager = LinearLayoutManager(this@MainActivity, RecyclerView.HORIZONTAL, false)
            adapter = shelfAdapter
            setHasFixedSize(true)
        }
    }

    private fun rememberPlayed(game: Game) {
        val prefs = getSharedPreferences("arcade_ui", MODE_PRIVATE)
        val old = prefs.getString("recent_paths", "").orEmpty().split("\n").filter { it.isNotBlank() }
        prefs.edit().putString("recent_paths", (listOf(game.remoteRomPath) + old.filter { it != game.remoteRomPath }).take(30).joinToString("\n")).apply()
    }

    private fun showSelected(game: Game) {
        heroTitle.text = game.title.uppercase()
        heroMeta.text = "${game.system.uppercase()}    •    ${game.coreId.uppercase()}"
        heroDescription.text = "A game in your collection    •    START  PLAY     A  DETAILS"
        ArtworkLoader.load(this, game, heroArtwork, ArtworkLoader.Kind.SNAP)
    }

    private fun showSearch() {
        val field = EditText(this).apply { hint = "Search games"; setSingleLine(true) }
        AlertDialog.Builder(this).setTitle("Search collection").setView(field)
            .setPositiveButton("Search") { _, _ ->
                val q = field.text.toString().trim()
                val matches = allGames.filter { q.isEmpty() || it.title.contains(q, true) || it.system.contains(q, true) }
                featuredAdapter.submit(matches); matches.firstOrNull()?.let { showSelected(it) }
                status.text = "${matches.size} games found"
            }.setNeutralButton("Show all") { _, _ -> updateShelves(allGames) }
            .setNegativeButton("Cancel", null).show()
    }

    private fun showSystemActions() {
        val labels = arrayOf("SMB connection", "RomM connection", "Scan library", "Phone controller")
        AlertDialog.Builder(this).setTitle("System").setItems(labels) { _, which ->
            when (which) {
                0 -> SmbSettingsActivity.show(this) { scanLibrary() }
                1 -> RomMSettingsActivity.show(this) { scanLibrary() }
                2 -> scanLibrary()
                3 -> startActivity(Intent(this, ControllerActivity::class.java))
            }
        }.show()
    }

    private fun updateShelves(games: List<Game>) {
        featuredAdapter.submit(games)
        val recentPaths = getSharedPreferences("arcade_ui", MODE_PRIVATE)
            .getString("recent_paths", "").orEmpty().split("\n").filter { it.isNotBlank() }
        val byPath = games.associateBy { it.remoteRomPath }
        val played = recentPaths.mapNotNull { byPath[it] }
        continueAdapter.submit(played.ifEmpty { games.take(12) })
        recentAdapter.submit(games.asReversed())
        games.firstOrNull()?.let { showSelected(it) }
    }

    private fun scanLibrary() {
        status.text = "Scanning local libraries…"
        io.execute {
            try {
                val games = mutableListOf<Game>()
                val errors = mutableListOf<String>()
                val prefs = getSharedPreferences("smb", MODE_PRIVATE)
                if (!prefs.getString("host", "").isNullOrBlank() && !prefs.getString("share", "").isNullOrBlank()) {
                    runCatching { games.addAll(LibraryRepository(this).scan()) }
                        .onFailure { errors += "SMB: ${it.message ?: "connection failed"}" }
                }
                if (RomMRepository(this).configured()) {
                    games.addAll(runCatching { RomMRepository(this).scan() }
                        .onFailure { errors += "RomM: ${it.message ?: "connection failed"}" }
                        .getOrDefault(emptyList()).mapNotNull { RomScanner.fromRomM(it) })
                }
                runOnUiThread {
                    allGames = games.distinctBy { it.remoteRomPath }.sortedBy { it.title.lowercase() }
                    runCatching { GameDatabase(this@MainActivity).replaceAll(allGames) }
                        .onFailure { errors += "Catalog: ${it.message ?: "database write failed"}" }
                    updateShelves(allGames)
                    status.text = when {
                        allGames.isNotEmpty() && errors.isNotEmpty() -> "${allGames.size} games • " + errors.joinToString(" • ")
                        allGames.isNotEmpty() -> "${allGames.size} games in your collection"
                        errors.isNotEmpty() -> errors.joinToString("\n")
                        else -> "No ROMs found. Connect SMB or RomM, then scan again."
                    }
                }
            } catch (e: Exception) {
                runOnUiThread { status.text = "Library scan failed: ${e.message ?: "check connection settings"}" }
            }
        }
    }

    override fun onDestroy() { io.shutdown(); super.onDestroy() }
}
