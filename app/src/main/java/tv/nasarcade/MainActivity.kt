package tv.nasarcade

import android.content.Intent
import android.os.Bundle
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.TextView
import android.text.Editable
import android.text.TextWatcher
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
        val field = EditText(this).apply {
            hint = "Search every game and system"
            setSingleLine(true)
            setSelectAllOnFocus(false)
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("Search library")
            .setView(field)
            .setPositiveButton("Close", null)
            .create()
        field.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                val query = s?.toString()?.trim().orEmpty()
                val matches = if (query.isEmpty()) allGames else allGames.filter { game ->
                    game.title.contains(query, true) ||
                        game.system.contains(query, true) ||
                        game.coreId.contains(query, true)
                }
                featuredAdapter.submit(matches)
                continueAdapter.submit(matches)
                recentAdapter.submit(matches)
                matches.firstOrNull()?.let { showSelected(it) }
                status.text = if (query.isEmpty()) "${allGames.size} games in your library"
                    else "${matches.size} results for “$query”"
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })
        dialog.setOnDismissListener { updateShelves(allGames) }
        dialog.show()
        field.requestFocus()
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
        status.text = "Scanning connected libraries…"
        io.execute {
            val errors = mutableListOf<String>()
            val prefs = getSharedPreferences("smb", MODE_PRIVATE)
            val smbConfigured = !prefs.getString("host", "").isNullOrBlank() &&
                !prefs.getString("share", "").isNullOrBlank()
            val smbGames: List<Game>? = if (smbConfigured) {
                runCatching { LibraryRepository(this).scan() }
                    .onFailure { errors += "SMB scan failed: ${it.message ?: "connection error"}" }
                    .getOrNull()
            } else null

            val rommConfigured = runCatching { RomMRepository(this).configured() }.getOrDefault(false)
            val rommGames: List<Game>? = if (rommConfigured) {
                runCatching { RomMRepository(this).scan().mapNotNull { RomScanner.fromRomM(it) } }
                    .onFailure { errors += "RomM scan failed: ${it.message ?: "connection error"}" }
                    .getOrNull()
            } else null

            val database = GameDatabase(this)
            runCatching { if (smbGames != null) database.replaceSource("smb", smbGames) }
                .onFailure { errors += "SMB catalog update failed: ${it.message ?: "database error"}" }
            runCatching { if (rommGames != null) database.replaceSource("romm", rommGames) }
                .onFailure { errors += "RomM catalog update failed: ${it.message ?: "database error"}" }

            val cachedGames = runCatching { database.allGames() }
                .onFailure { errors += "Catalog read failed: ${it.message ?: "database error"}" }
                .getOrDefault(allGames)
            runOnUiThread {
                allGames = cachedGames
                updateShelves(allGames)
                status.text = when {
                    errors.isNotEmpty() && allGames.isNotEmpty() ->
                        "${allGames.size} saved games • " + errors.joinToString(" • ")
                    errors.isNotEmpty() -> errors.joinToString("\n")
                    allGames.isNotEmpty() -> "${allGames.size} games saved in your library"
                    else -> "No games found. Connect SMB or RomM, then scan."
                }
            }
        }
    }

    override fun onDestroy() { io.shutdown(); super.onDestroy() }
}
