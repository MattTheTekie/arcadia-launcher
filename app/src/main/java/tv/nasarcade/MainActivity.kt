package tv.nasarcade

import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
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
    private lateinit var searchField: EditText
    private lateinit var categoryRow: LinearLayout
    private var selectedSystem: String? = null
    private var allGames: List<Game> = emptyList()
    private val io = Executors.newSingleThreadExecutor()
    private val database by lazy { GameDatabase(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        status = findViewById(R.id.status)
        heroTitle = findViewById(R.id.heroTitle)
        heroMeta = findViewById(R.id.heroMeta)
        heroDescription = findViewById(R.id.heroDescription)
        heroArtwork = findViewById(R.id.heroArtwork)
        searchField = findViewById(R.id.searchField)
        categoryRow = findViewById(R.id.consoleCategories)
        val mainScroll = findViewById<android.widget.ScrollView>(R.id.mainScroll)
        findViewById<Button>(R.id.navHome).setOnClickListener { mainScroll.smoothScrollTo(0, 0) }
        findViewById<Button>(R.id.navLibrary).setOnClickListener {
            mainScroll.smoothScrollTo(0, findViewById<RecyclerView>(R.id.featuredList).top)
        }
        findViewById<Button>(R.id.navSystems).setOnClickListener {
            mainScroll.smoothScrollTo(0, categoryRow.top)
        }
        findViewById<Button>(R.id.navSettings).setOnClickListener {
            mainScroll.smoothScrollTo(0, findViewById<Button>(R.id.connectButton).top)
        }
        window.decorView.systemUiVisibility = (android.view.View.SYSTEM_UI_FLAG_FULLSCREEN or android.view.View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or android.view.View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY)

        val openGame: (Game) -> Unit = { game ->
            database.recordPlay(game.remoteRomPath)
            startActivity(Intent(this, PlayerActivity::class.java).apply {
                putExtra("title", game.title)
                putExtra("romPath", game.remoteRomPath)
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

        searchField.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                filterLibrary(s?.toString().orEmpty())
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })
        findViewById<Button>(R.id.connectButton).setOnClickListener {
            SmbSettingsActivity.show(this) { scanLibrary() }
        }
        findViewById<Button>(R.id.rommButton).setOnClickListener {
            RomMSettingsActivity.show(this) { scanLibrary() }
        }
        findViewById<Button>(R.id.scanButton).setOnClickListener { scanLibrary() }
        findViewById<Button>(R.id.controllerButton).setOnClickListener {
            startActivity(Intent(this, ControllerActivity::class.java))
        }

        allGames = runCatching { database.allGames() }.getOrDefault(emptyList())
        if (allGames.isNotEmpty()) {
            updateShelves(allGames)
            status.text = "${allGames.size} games saved on this device • checking sources…"
        } else {
            status.text = "Connect a library to add games."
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

    private fun showSelected(game: Game) {
        heroTitle.text = game.title
        heroMeta.text = "${game.system}  •  ${game.coreId}"
        heroDescription.text = "In your collection  •  Select to play"
        ArtworkLoader.load(this, game, heroArtwork, ArtworkLoader.Kind.SNAP)
    }

    private fun filterLibrary(rawQuery: String) {
        val query = rawQuery.trim()
        val activeSystem = selectedSystem?.trim()?.lowercase()
        val matches = allGames.filter { game ->
            (activeSystem == null || game.system.trim().lowercase() == activeSystem) &&
                (query.isEmpty() || game.title.contains(query, true) ||
                    game.system.contains(query, true) || game.coreId.contains(query, true))
        }
        featuredAdapter.submit(matches)
        continueAdapter.submit(database.recentlyPlayed().filter { it in matches }.ifEmpty { matches.take(12) })
        recentAdapter.submit(matches.asReversed())
        matches.firstOrNull()?.let { showSelected(it) }
        status.text = if (query.isEmpty()) "${allGames.size} games in your library"
            else "${matches.size} results for “$query”"
    }

    private fun updateShelves(games: List<Game>) {
        rebuildConsoleCategories()
        featuredAdapter.submit(games)
        val recent = runCatching { database.recentlyPlayed() }.getOrDefault(emptyList())
        continueAdapter.submit(recent.ifEmpty { games.take(12) })
        recentAdapter.submit(games.asReversed())
        games.firstOrNull()?.let { showSelected(it) }
    }

    private fun rebuildConsoleCategories() {
        if (!::categoryRow.isInitialized) return
        val systemCounts = allGames.asSequence()
            .map { it.system.trim() }
            .filter { it.isNotEmpty() }
            .groupingBy { it.lowercase() }
            .eachCount()
        val systems = allGames.map { it.system.trim() }
            .filter { it.isNotEmpty() }
            .distinctBy { it.lowercase() }
            .sortedBy { it.lowercase() }
        categoryRow.removeAllViews()
        (listOf<String?>(null) + systems).forEach { system ->
            val count = if (system == null) allGames.size
                else systemCounts[system.lowercase()] ?: 0
            val button = Button(this).apply {
                text = if (system == null) "All ($count)" else "$system ($count)"
                isAllCaps = false
                minHeight = 0
                minimumHeight = 0
                setPadding(18, 4, 18, 4)
                textSize = 12f
                setTextColor(android.graphics.Color.WHITE)
                setBackgroundTintList(android.content.res.ColorStateList.valueOf(if (selectedSystem.equals(system, true)) android.graphics.Color.rgb(35, 151, 158) else android.graphics.Color.rgb(39, 45, 57)))
                setOnClickListener { selectedSystem = system; rebuildConsoleCategories(); filterLibrary(searchField.text.toString()) }
            }
            categoryRow.addView(button, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, (36 * resources.displayMetrics.density).toInt()).apply { marginEnd = (8 * resources.displayMetrics.density).toInt() })
        }
    }
    private fun scanLibrary() {
        status.text = "Refreshing connected libraries…"
        io.execute {
            val errors = mutableListOf<String>()
            val prefs = getSharedPreferences("smb", MODE_PRIVATE)
            val smbConfigured = !prefs.getString("host", "").isNullOrBlank() &&
                !prefs.getString("share", "").isNullOrBlank()
            val smbGames: List<Game>? = if (smbConfigured) {
                runCatching { LibraryRepository(this).scan() }
                    .onFailure { errors += "SMB: ${it.message ?: "connection error"}" }.getOrNull()
            } else null

            val rommConfigured = runCatching { RomMRepository(this).configured() }.getOrDefault(false)
            val rommGames: List<Game>? = if (rommConfigured) {
                runCatching { RomMRepository(this).scan().mapNotNull { RomScanner.fromRomM(it) } }
                    .onFailure { errors += "RomM: ${it.message ?: "connection error"}" }.getOrNull()
            } else null

            runCatching { if (smbGames != null) database.replaceSource("smb", smbGames) }
                .onFailure { errors += "SMB catalog: ${it.message ?: "database error"}" }
            runCatching { if (rommGames != null) database.replaceSource("romm", rommGames) }
                .onFailure { errors += "RomM catalog: ${it.message ?: "database error"}" }
            val cached = runCatching { database.allGames() }.getOrDefault(allGames)
            runOnUiThread {
                allGames = cached
                rebuildConsoleCategories()
                filterLibrary(searchField.text.toString())
                status.text = when {
                    errors.isNotEmpty() && allGames.isNotEmpty() ->
                        "${allGames.size} saved games • " + errors.joinToString(" • ")
                    errors.isNotEmpty() -> errors.joinToString("\n")
                    allGames.isNotEmpty() -> "${allGames.size} games saved on this device"
                    else -> "No games yet. Connect SMB or RomM, then scan."
                }
            }
        }
    }

    override fun onDestroy() {
        io.shutdown()
        super.onDestroy()
    }
}
