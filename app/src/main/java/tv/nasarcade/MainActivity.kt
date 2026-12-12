package tv.nasarcade

import android.content.Intent
import android.os.Bundle
import android.view.KeyEvent
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {
    private lateinit var adapter: GameAdapter
    private lateinit var recentAdapter: GameAdapter
    private lateinit var status: TextView
    private lateinit var heroTitle: TextView
    private lateinit var heroMeta: TextView
    private lateinit var heroDescription: TextView
    private var allGames: List<Game> = emptyList()
    private val io = Executors.newSingleThreadExecutor()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (resources.configuration.smallestScreenWidthDp < 600) {
            startActivity(Intent(this, ControllerActivity::class.java))
            finish()
            return
        }
        setContentView(R.layout.activity_main)
        status = findViewById(R.id.status)
        heroTitle = findViewById(R.id.heroTitle)
        heroMeta = findViewById(R.id.heroMeta)
        heroDescription = findViewById(R.id.heroDescription)

        val openGame: (Game) -> Unit = { game ->
            startActivity(Intent(this, PlayerActivity::class.java).apply {
                putExtra("title", game.title)
                putExtra("romPath", game.remoteRomPath)
                putExtra("coreId", game.coreId)
                game.rommId?.let { putExtra("rommId", it) }
                game.rommFileName?.let { putExtra("rommFileName", it) }
            })
        }
        adapter = GameAdapter(emptyList(), openGame) { showSelected(it) }
        recentAdapter = GameAdapter(emptyList(), openGame) { showSelected(it) }
        findViewById<RecyclerView>(R.id.gameList).apply {
            layoutManager = LinearLayoutManager(this@MainActivity, RecyclerView.HORIZONTAL, false)
            adapter = this@MainActivity.adapter
        }
        findViewById<RecyclerView>(R.id.recentList).apply {
            layoutManager = LinearLayoutManager(this@MainActivity, RecyclerView.HORIZONTAL, false)
            adapter = recentAdapter
        }

        findViewById<Button>(R.id.searchButton).setOnClickListener { showSearch() }
        findViewById<Button>(R.id.collectionButton).setOnClickListener { scanLibrary() }
        findViewById<Button>(R.id.playlistsButton).setOnClickListener {
            status.text = "Playlists are coming soon. Your complete collection is available below."
        }
        findViewById<Button>(R.id.mediaButton).setOnClickListener {
            status.text = "Media browsing is not configured. Game ROMs remain available in My Collection."
        }
        findViewById<Button>(R.id.systemButton).setOnClickListener { showSystemActions() }
        findViewById<Button>(R.id.connectButton).setOnClickListener {
            SmbSettingsActivity.show(this) { scanLibrary() }
        }
        findViewById<Button>(R.id.settingsButton).setOnClickListener { showSystemActions() }
        findViewById<Button>(R.id.scanButton).setOnClickListener { scanLibrary() }
        findViewById<Button>(R.id.rommButton).setOnClickListener {
            RomMSettingsActivity.show(this) { scanLibrary() }
        }
        findViewById<Button>(R.id.controllerButton).setOnClickListener {
            startActivity(Intent(this, ControllerActivity::class.java))
        }
        status.text = "Connect SMB or RomM, then scan your local library."
        scanLibrary()
    }

    private fun showSelected(game: Game) {
        heroTitle.text = game.title.uppercase()
        heroMeta.text = "${game.system.uppercase()}   •   ${game.coreId}"
        heroDescription.text = "Ready to play from your local library."
    }

    private fun showSearch() {
        val field = EditText(this).apply { hint = "Search your games"; setSingleLine(true) }
        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle("Search collection")
            .setView(field)
            .setPositiveButton("Search") { _, _ ->
                val query = field.text.toString().trim()
                val matches = if (query.isEmpty()) allGames else allGames.filter {
                    it.title.contains(query, ignoreCase = true) || it.system.contains(query, ignoreCase = true)
                }
                adapter.submit(matches)
                status.text = "${matches.size} games match" + if (query.isNotEmpty()) " “$query”" else ""
                matches.firstOrNull()?.let { showSelected(it) }
            }
            .setNeutralButton("Show all") { _, _ -> adapter.submit(allGames); status.text = "${allGames.size} games in your collection" }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showSystemActions() {
        val labels = arrayOf("SMB connection", "RomM connection", "Scan local libraries", "Phone controller")
        androidx.appcompat.app.AlertDialog.Builder(this).setTitle("System")
            .setItems(labels) { _, which ->
                when (which) {
                    0 -> SmbSettingsActivity.show(this) { scanLibrary() }
                    1 -> RomMSettingsActivity.show(this) { scanLibrary() }
                    2 -> scanLibrary()
                    3 -> startActivity(Intent(this, ControllerActivity::class.java))
                }
            }.show()
    }

    private fun scanLibrary() {
        status.text = "Scanning local libraries…"
        io.execute {
            try {
                val games = mutableListOf<Game>()
                val sourceErrors = mutableListOf<String>()
                val smbPrefs = getSharedPreferences("smb", MODE_PRIVATE)
                if (!smbPrefs.getString("host", "").isNullOrBlank() &&
                    !smbPrefs.getString("share", "").isNullOrBlank()) {
                    runCatching { games.addAll(LibraryRepository(this).scan()) }
                        .onFailure { sourceErrors += "SMB: ${it.message ?: "connection failed"}" }
                }
                if (RomMRepository(this).configured()) {
                    games.addAll(runCatching { RomMRepository(this).scan() }
                        .onFailure { sourceErrors += "RomM: ${it.message ?: "connection failed"}" }
                        .getOrDefault(emptyList()).mapNotNull { RomScanner.fromRomM(it) })
                }
                runOnUiThread {
                    allGames = games.distinctBy { it.remoteRomPath }.sortedBy { it.title.lowercase() }
                    adapter.submit(allGames)
                    recentAdapter.submit(allGames.asReversed())
                    allGames.firstOrNull()?.let { showSelected(it) }
                    status.text = when {
                        allGames.isNotEmpty() && sourceErrors.isNotEmpty() ->
                            "${allGames.size} games found • " + sourceErrors.joinToString(" • ")
                        allGames.isNotEmpty() -> "${allGames.size} games in your local collection"
                        sourceErrors.isNotEmpty() -> sourceErrors.joinToString("\n")
                        else -> "No ROMs found. Connect SMB or RomM, then scan again."
                    }
                }
            } catch (e: Exception) {
                runOnUiThread { status.text = "Library scan failed: ${e.message ?: "check SMB or RomM settings"}" }
            }
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean = super.onKeyDown(keyCode, event)

    override fun onDestroy() {
        io.shutdown()
        super.onDestroy()
    }
}
