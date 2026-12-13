package tv.nasarcade

import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.FrameLayout
import android.view.Gravity
import android.view.View
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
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
    private var bootComplete = false

    override fun onBackPressed() {
        ArcadeAudio.backSound()
        super.onBackPressed()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContentView(R.layout.activity_main)
        ArcadeAudio.startMusic(this)
        showBootSequence()
        status = findViewById(R.id.status)
        heroTitle = findViewById(R.id.heroTitle)
        heroMeta = findViewById(R.id.heroMeta)
        heroDescription = findViewById(R.id.heroDescription)
        heroArtwork = findViewById(R.id.heroArtwork)
        searchField = findViewById(R.id.searchField)
        categoryRow = findViewById(R.id.consoleCategories)
        val mainScroll = findViewById<android.widget.ScrollView>(R.id.mainScroll)
        fun scrollToView(target: View) {
            val bounds = android.graphics.Rect()
            target.getDrawingRect(bounds)
            mainScroll.offsetDescendantRectToMyCoords(target, bounds)
            mainScroll.smoothScrollTo(0, bounds.top)
        }
        fun iconButton(id: Int, drawableId: Int) {
            findViewById<Button>(id).apply {
                setCompoundDrawablesWithIntrinsicBounds(null, getDrawable(drawableId), null, null)
                compoundDrawablePadding = 5
                gravity = Gravity.CENTER
            }
        }
        iconButton(R.id.navHome, R.drawable.ic_nav_home)
        iconButton(R.id.navLibrary, R.drawable.ic_nav_games)
        iconButton(R.id.navSystems, R.drawable.ic_nav_systems)
        iconButton(R.id.navSettings, R.drawable.ic_nav_settings)
        iconButton(R.id.setupButton, R.drawable.ic_nav_settings)
        iconButton(R.id.scanButton, R.drawable.ic_action_refresh)
        iconButton(R.id.controllerButton, R.drawable.ic_action_controller)
        iconButton(R.id.flashpointButton, R.drawable.ic_nav_games)
        findViewById<Button>(R.id.navHome).setOnClickListener { ArcadeAudio.confirmSound(); mainScroll.smoothScrollTo(0, 0) }
        findViewById<Button>(R.id.navLibrary).setOnClickListener {
            ArcadeAudio.confirmSound()
            scrollToView(findViewById(R.id.featuredList))
        }
        findViewById<Button>(R.id.navSystems).setOnClickListener {
            ArcadeAudio.confirmSound()
            scrollToView(categoryRow)
        }
        findViewById<Button>(R.id.navSettings).setOnClickListener {
            ArcadeAudio.confirmSound()
            findViewById<Button>(R.id.setupButton).requestFocus()
        }
        window.decorView.systemUiVisibility = (android.view.View.SYSTEM_UI_FLAG_FULLSCREEN or android.view.View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or android.view.View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY)

        val openGame: (Game) -> Unit = { game ->
            database.recordPlay(game.remoteRomPath)
            startActivity(Intent(this, PlayerActivity::class.java).apply {
                putExtra("title", game.title)
                putExtra("system", game.system)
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
        findViewById<Button>(R.id.setupButton).setOnClickListener {
            ArcadeAudio.confirmSound()
            showLibrarySetup()
        }
        findViewById<Button>(R.id.scanButton).setOnClickListener { ArcadeAudio.confirmSound(); scanLibrary() }
        findViewById<Button>(R.id.flashpointButton).setOnClickListener {
            ArcadeAudio.confirmSound()
            startActivity(Intent(this, FlashpointActivity::class.java))
        }
        findViewById<Button>(R.id.controllerButton).setOnClickListener {
            ArcadeAudio.confirmSound()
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

    private fun showBootSequence() {
        val host = findViewById<FrameLayout>(android.R.id.content)
        val overlay = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setBackgroundColor(android.graphics.Color.rgb(7, 10, 18)); alpha = 0f }
        val logo = ImageView(this).apply { setImageResource(R.drawable.ic_nas_arcade); scaleType = ImageView.ScaleType.FIT_CENTER }
        overlay.addView(logo, LinearLayout.LayoutParams(112, 112))
        val title = TextView(this).apply { text = "NAS ARCADE"; setTextColor(android.graphics.Color.rgb(63, 232, 211)); textSize = 18f; typeface = if (android.os.Build.VERSION.SDK_INT >= 26) resources.getFont(R.font.press_start_2p) else Typeface.MONOSPACE; letterSpacing = 0.12f; gravity = Gravity.CENTER }
        overlay.addView(title, LinearLayout.LayoutParams(-2, -2).apply { topMargin = 20 })
        val subtitle = TextView(this).apply { text = "POWERING UP YOUR GAME ROOM"; setTextColor(android.graphics.Color.LTGRAY); textSize = 11f; typeface = Typeface.MONOSPACE; letterSpacing = 0.10f; gravity = Gravity.CENTER }
        overlay.addView(subtitle, LinearLayout.LayoutParams(-2, -2).apply { topMargin = 12 })
        val progress = View(this).apply { setBackgroundColor(android.graphics.Color.rgb(53, 208, 210)) }
        overlay.addView(progress, LinearLayout.LayoutParams(180, 4).apply { topMargin = 28 })
        host.addView(overlay, FrameLayout.LayoutParams(-1, -1))
        overlay.animate().alpha(1f).setDuration(450).start()
        logo.scaleX = 0.75f; logo.scaleY = 0.75f; logo.animate().scaleX(1f).scaleY(1f).setDuration(850).start()
        Handler(Looper.getMainLooper()).postDelayed({ overlay.animate().alpha(0f).setDuration(350).withEndAction { host.removeView(overlay); bootComplete = true }.start() }, 2400)
    }
    private fun bindShelf(id: Int, shelfAdapter: GameAdapter) {
        findViewById<RecyclerView>(id).apply {
            layoutManager = LinearLayoutManager(this@MainActivity, RecyclerView.HORIZONTAL, false)
            adapter = shelfAdapter
            setHasFixedSize(true)
        }
    }

    private fun showLibrarySetup() {
        val options = arrayOf("SMB NETWORK SHARE", "ROMM GAME SERVER")
        val dialog = androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle("LIBRARY SETUP")
            .setMessage("Choose where your game library is hosted.")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> SmbSettingsActivity.show(this) { scanLibrary() }
                    1 -> RomMSettingsActivity.show(this) { scanLibrary() }
                }
            }
            .setNegativeButton("CLOSE", null)
            .create()
        dialog.setOnShowListener { ArcadeUi.styleDialog(dialog) }
        dialog.show()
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
            val count = if (system == null) allGames.size else systemCounts[system.lowercase()] ?: 0
            val selected = selectedSystem.equals(system, true)
            val button = Button(this).apply {
                text = if (system == null) "ALL  $count" else "${system.uppercase()}  $count"
                isAllCaps = false
                textSize = 11f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                letterSpacing = 0.035f
                minHeight = 0
                minimumHeight = 0
                setPadding((16 * resources.displayMetrics.density).toInt(), 0,
                    (16 * resources.displayMetrics.density).toInt(), 0)
                setTextColor(if (selected) android.graphics.Color.rgb(7, 20, 25) else android.graphics.Color.rgb(190, 202, 216))
                background = android.graphics.drawable.GradientDrawable().apply {
                    shape = android.graphics.drawable.GradientDrawable.RECTANGLE
                    cornerRadius = 22 * resources.displayMetrics.density
                    setColor(if (selected) android.graphics.Color.rgb(71, 220, 205) else android.graphics.Color.rgb(25, 34, 48))
                    if (!selected) setStroke((1 * resources.displayMetrics.density).toInt().coerceAtLeast(1), android.graphics.Color.rgb(48, 63, 82))
                }
                isFocusable = true
                setOnClickListener {
                    ArcadeAudio.confirmSound()
                    selectedSystem = system
                    rebuildConsoleCategories()
                    filterLibrary(searchField.text.toString())
                }
            }
            categoryRow.addView(button, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                (38 * resources.displayMetrics.density).toInt()
            ).apply { marginEnd = (9 * resources.displayMetrics.density).toInt() })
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

    override fun onResume() { super.onResume(); ArcadeAudio.startMusic(this) }

    // Keep the music playing while another in-app screen prepares a game; fade only when leaving the app.
    override fun onUserLeaveHint() {
        ArcadeAudio.fadeOut(650L)
        super.onUserLeaveHint()
    }

    override fun onPause() { super.onPause() }

    override fun onDestroy() {
        io.shutdown()
        super.onDestroy()
    }
}
