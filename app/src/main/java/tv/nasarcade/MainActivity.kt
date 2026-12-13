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
    companion object {
        private const val RECENTS_CATEGORY = "@recent"
        private const val FAVORITES_CATEGORY = "@favorites"
        private const val ALL_CATEGORY = "@all"
    }
    private lateinit var featuredAdapter: GameAdapter
    private lateinit var status: TextView
    private lateinit var searchField: EditText
    private lateinit var categoryRow: LinearLayout
    private lateinit var sortButton: Button
    private lateinit var musicOverlay: TextView
    private val overlayHandler = Handler(Looper.getMainLooper())
    private var overlayHide: Runnable? = null
    private var selectedSystem: String? = RECENTS_CATEGORY
    private var loadingDialog: androidx.appcompat.app.AlertDialog? = null
    private val displayLimit = 250
    private val defaultLimit = 60
    private var allGames: List<Game> = emptyList()
    private var flashpointGames: List<Game> = emptyList()
    private var sortMode = 0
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
        // Put the animated backdrop and launcher UI in an explicit layered container.
        setContentView(R.layout.activity_main)
        window.setBackgroundDrawableResource(android.R.color.black)
        val contentHost = findViewById<FrameLayout>(android.R.id.content)
        val launcherUi = contentHost.getChildAt(0)
        contentHost.removeView(launcherUi)
        val launcherFrame = FrameLayout(this).apply {
            setBackgroundColor(android.graphics.Color.rgb(8, 9, 13))
            clipChildren = true
            clipToPadding = true
        }
        launcherFrame.addView(
            RetroParticleView(this),
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
        )
        launcherUi?.let {
            it.setBackgroundColor(android.graphics.Color.TRANSPARENT)
            launcherFrame.addView(
                it,
                FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
            )
        }
        contentHost.addView(
            launcherFrame,
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
        )
        ArcadeAudio.startMusic(this)
        showBootSequence()
        status = findViewById(R.id.status)
        searchField = findViewById(R.id.searchField)
        categoryRow = findViewById(R.id.consoleCategories)
        sortButton = findViewById(R.id.sortButton)
        musicOverlay = findViewById(R.id.musicOverlay)
        ArcadeAudio.setTrackListener { title, artist ->
            runOnUiThread { showTrackOverlay(title, artist) }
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
        findViewById<Button>(R.id.navHome).setOnClickListener {
            ArcadeAudio.confirmSound()
            selectedSystem = RECENTS_CATEGORY
            searchField.text.clear()
            rebuildConsoleCategories()
            filterLibrary("")
            findViewById<Button>(R.id.navHome).requestFocus()
        }
        findViewById<Button>(R.id.navLibrary).setOnClickListener {
            ArcadeAudio.confirmSound()
            val games = findViewById<RecyclerView>(R.id.featuredList)
            if (games.childCount > 0) games.getChildAt(0).requestFocus() else games.requestFocus()
        }
        findViewById<Button>(R.id.navSystems).setOnClickListener {
            ArcadeAudio.confirmSound()
            categoryRow.getChildAt(4.coerceAtMost(categoryRow.childCount - 1))?.requestFocus()
        }
        findViewById<Button>(R.id.navSettings).setOnClickListener {
            ArcadeAudio.confirmSound()
            showLibrarySetup()
        }
        window.decorView.systemUiVisibility = (android.view.View.SYSTEM_UI_FLAG_FULLSCREEN or android.view.View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or android.view.View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY)

        val openGame: (Game) -> Unit = { game ->
            database.recordPlay(game)
            if (game.isFlashpoint) {
                startActivity(Intent(this, FlashpointActivity::class.java).apply {
                    putExtra("flashpointId", game.remoteRomPath.substringAfter("flashpoint://"))
                    putExtra("title", game.title)
                    putExtra("developer", game.flashpointDeveloper.orEmpty())
                    putExtra("description", game.flashpointDescription.orEmpty())
                    putExtra("launchCommand", game.flashpointLaunchCommand.orEmpty())
                    putExtra("gameZipUrl", game.flashpointZipUrl.orEmpty())
                    putExtra("platform", "Flash")
                    putExtra("tags", game.flashpointTags.orEmpty())
                })
            } else {
                startActivity(Intent(this, PlayerActivity::class.java).apply {
                    putExtra("title", game.title)
                    putExtra("system", game.system)
                    putExtra("romPath", game.remoteRomPath)
                    putExtra("coreId", game.coreId)
                    game.rommId?.let { putExtra("rommId", it) }
                    game.rommFileName?.let { putExtra("rommFileName", it) }
                })
            }
        }
        featuredAdapter = GameAdapter(
            emptyList(), openGame,
            onFavoriteToggle = { game, favorite ->
                database.setFavorite(game, favorite)
                rebuildConsoleCategories()
                filterLibrary(searchField.text.toString())
            },
            isFavorite = { game -> database.isFavorite(game.remoteRomPath) }
        )
        bindShelf(R.id.featuredList, featuredAdapter)

        searchField.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                filterLibrary(s?.toString().orEmpty())
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })
        findViewById<Button>(R.id.searchButton).setOnClickListener {
            ArcadeAudio.confirmSound()
            if (selectedSystem.equals("Flashpoint", true)) searchFlashpoint(searchField.text.toString())
            else filterLibrary(searchField.text.toString())
        }
        searchField.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH) {
                if (selectedSystem.equals("Flashpoint", true)) searchFlashpoint(searchField.text.toString())
                else filterLibrary(searchField.text.toString())
                true
            } else false
        }
        sortButton.setOnClickListener {
            ArcadeAudio.confirmSound()
            sortMode = (sortMode + 1) % 3
            updateSortLabel()
            filterLibrary(searchField.text.toString())
        }

        updateSortLabel()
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
            val span = (resources.displayMetrics.widthPixels / (220f * resources.displayMetrics.density)).toInt().coerceIn(2, 5)
            layoutManager = androidx.recyclerview.widget.GridLayoutManager(this@MainActivity, span)
            adapter = shelfAdapter
            setHasFixedSize(true)
            itemAnimator = null
        }
    }

    private fun showLibrarySetup() {
        val options = arrayOf(
            "REFRESH GAME LIBRARY",
            "CONTROLLER SETTINGS",
            "SMB NETWORK SHARE",
            "ROMM GAME SERVER"
        )
        val dialog = androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle("SETUP")
            .setMessage("Manage your library sources and controller.")
            .setItems(options) { _, which ->
                ArcadeAudio.confirmSound()
                when (which) {
                    0 -> scanLibrary()
                    1 -> startActivity(Intent(this, ControllerActivity::class.java))
                    2 -> SmbSettingsActivity.show(this) { scanLibrary() }
                    3 -> RomMSettingsActivity.show(this) { scanLibrary() }
                }
            }
            .setNegativeButton("CLOSE", null)
            .create()
        dialog.setOnShowListener { ArcadeUi.styleDialog(dialog) }
        dialog.show()
    }

    private fun filterLibrary(rawQuery: String) {
        val query = rawQuery.trim()
        val flashMode = selectedSystem.equals("Flashpoint", true)
        val base = when {
            flashMode -> flashpointGames
            selectedSystem == FAVORITES_CATEGORY -> database.favoriteGames()
            selectedSystem == RECENTS_CATEGORY && query.isBlank() -> database.recentlyPlayed(defaultLimit)
            selectedSystem == RECENTS_CATEGORY && query.isNotBlank() -> allGames
            selectedSystem == ALL_CATEGORY || selectedSystem == null -> allGames
            else -> allGames.filter { it.system.equals(selectedSystem, true) }
        }
        val terms = query.lowercase().split(Regex("\\s+")).filter { it.isNotBlank() }
        val matches = if (terms.isEmpty()) base else base.filter { game ->
            val searchable = listOf(
                game.title, game.system, game.coreId, game.remoteRomPath,
                game.rommFileName.orEmpty(), game.flashpointDeveloper.orEmpty(),
                game.flashpointTags.orEmpty(), game.flashpointDescription.orEmpty()
            ).joinToString(" ").lowercase()
            terms.all { searchable.contains(it) }
        }
        val sorted = when (sortMode) {
            1 -> matches.sortedByDescending { it.title.lowercase() }
            2 -> {
                if (flashMode) matches.sortedBy { (it.flashpointDeveloper ?: "").lowercase() }
                else {
                    val recentOrder = runCatching {
                        database.recentlyPlayed(5000).mapIndexed { i, game -> game.remoteRomPath to i }.toMap()
                    }.getOrDefault(emptyMap())
                    matches.sortedWith(compareBy<Game> { recentOrder[it.remoteRomPath] ?: Int.MAX_VALUE }
                        .thenBy { it.title.lowercase() })
                }
            }
            else -> matches.sortedBy { it.title.lowercase() }
        }
        val limited = if (query.isNotBlank()) sorted.take(displayLimit) else sorted
        featuredAdapter.submit(limited)
        status.text = when {
            flashMode && query.isBlank() -> "${limited.size} Flashpoint games • search the archive for more"
            flashMode -> "${limited.size} results for “$query”"
            selectedSystem == RECENTS_CATEGORY && query.isBlank() && limited.isEmpty() -> "NO RECENT GAMES YET • PLAY A GAME TO SEE IT HERE"
            selectedSystem == RECENTS_CATEGORY && query.isBlank() -> "RECENTLY PLAYED • ${limited.size} games"
            selectedSystem == FAVORITES_CATEGORY && query.isBlank() -> "FAVORITES • ${limited.size} games"
            selectedSystem == ALL_CATEGORY && query.isBlank() -> "${allGames.size} games • scroll to browse"
            query.isNotBlank() && sorted.size > displayLimit -> "Showing first $displayLimit of ${sorted.size} matches • refine your search"
            query.isNotBlank() -> "${limited.size} results for “$query”"
            selectedSystem != null -> "${limited.size} games • $selectedSystem"
            else -> "${limited.size} games"
        }
    }

    private fun updateShelves(games: List<Game>) {
        rebuildConsoleCategories()
        filterLibrary(searchField.text.toString())
    }

    private fun showLoading(message: String) {
        loadingDialog?.dismiss()
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(28, 24, 28, 24)
        }
        content.addView(android.widget.ProgressBar(this), LinearLayout.LayoutParams(42, 42))
        content.addView(TextView(this).apply {
            text = message
            setTextColor(android.graphics.Color.WHITE)
            textSize = 14f
            setPadding(18, 0, 0, 0)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        loadingDialog = androidx.appcompat.app.AlertDialog.Builder(this)
            .setView(content)
            .setCancelable(false)
            .create().also { dialog ->
                dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
                dialog.show()
                dialog.window?.setBackgroundDrawableResource(android.graphics.Color.TRANSPARENT.let {
                    android.graphics.drawable.GradientDrawable().apply {
                        setColor(android.graphics.Color.rgb(18, 27, 42))
                        cornerRadius = 18f * resources.displayMetrics.density
                    }
                })
            }
    }

    private fun hideLoading() {
        loadingDialog?.dismiss()
        loadingDialog = null
    }

    private fun searchFlashpoint(rawQuery: String) {
        status.text = "Searching the Flashpoint archive…"
        showLoading("SEARCHING FLASHPOINT…")
        io.execute {
            val result = runCatching { FlashpointCatalog.search(rawQuery) }
            runOnUiThread {
                hideLoading()
                if (result.isSuccess) {
                    flashpointGames = result.getOrDefault(emptyList())
                    rebuildConsoleCategories()
                    filterLibrary(rawQuery)
                    if (flashpointGames.isEmpty()) status.text = "No playable Flash entries matched that search."
                } else {
                    status.text = "Flashpoint search failed: ${result.exceptionOrNull()?.message ?: "network error"}"
                }
            }
        }
    }

    private fun updateSortLabel() {
        sortButton.text = when (sortMode) {
            1 -> "SORT  Z–A"
            2 -> "SORT  RECENT / DEV"
            else -> "SORT  A–Z"
        }
    }

    private fun showTrackOverlay(title: String, artist: String) {
        overlayHide?.let { overlayHandler.removeCallbacks(it) }
        musicOverlay.text = "NOW PLAYING   •   $title  —  $artist"
        musicOverlay.animate().cancel()
        musicOverlay.alpha = 0f
        musicOverlay.visibility = View.VISIBLE
        musicOverlay.animate().alpha(1f).setDuration(450L).start()
        val hide = Runnable {
            musicOverlay.animate().alpha(0f).setDuration(700L).withEndAction {
                musicOverlay.visibility = View.GONE
            }.start()
        }
        overlayHide = hide
        overlayHandler.postDelayed(hide, 5200L)
    }

    private fun rebuildConsoleCategories() {
        if (!::categoryRow.isInitialized) return
        val systemCounts = allGames.asSequence()
            .map { it.system.trim() }
            .filter { it.isNotEmpty() }
            .groupingBy { it.lowercase() }
            .eachCount()
        val systems = (allGames.map { it.system.trim() } + "Flashpoint")
            .filter { it.isNotEmpty() }
            .distinctBy { it.lowercase() }
            .sortedBy { it.lowercase() }
        val categories = listOf(RECENTS_CATEGORY, FAVORITES_CATEGORY, ALL_CATEGORY, "Flashpoint") +
            systems.filterNot { it.equals("Flashpoint", true) }
        categoryRow.removeAllViews()
        categories.forEach { system ->
            val count = when (system) {
                RECENTS_CATEGORY -> database.recentlyPlayed(defaultLimit).size
                FAVORITES_CATEGORY -> database.favoriteGames().size
                ALL_CATEGORY -> allGames.size
                "Flashpoint" -> flashpointGames.size
                else -> systemCounts[system.lowercase()] ?: 0
            }
            val label = when (system) {
                RECENTS_CATEGORY -> "RECENTS"
                FAVORITES_CATEGORY -> "FAVORITES"
                ALL_CATEGORY -> "ALL"
                else -> system.uppercase()
            }
            val selected = selectedSystem.equals(system, true)
            val button = Button(this).apply {
                text = "$label  $count"
                isAllCaps = false
                textSize = 11f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                letterSpacing = 0.035f
                minHeight = 0
                minimumHeight = 0
                setPadding((16 * resources.displayMetrics.density).toInt(), 0,
                    (16 * resources.displayMetrics.density).toInt(), 0)
                setTextColor(if (selected) android.graphics.Color.rgb(7, 20, 25) else android.graphics.Color.rgb(190, 202, 216))
                fun chip(fill: Int, stroke: Int, width: Int) = android.graphics.drawable.GradientDrawable().apply {
                    shape = android.graphics.drawable.GradientDrawable.RECTANGLE
                    cornerRadius = 22 * resources.displayMetrics.density
                    setColor(fill)
                    if (width > 0) setStroke((width * resources.displayMetrics.density).toInt(), stroke)
                }
                background = android.graphics.drawable.StateListDrawable().apply {
                    addState(intArrayOf(android.R.attr.state_focused),
                        chip(if (selected) android.graphics.Color.rgb(71, 220, 205) else android.graphics.Color.rgb(38, 52, 61),
                            android.graphics.Color.rgb(63, 232, 211), 2))
                    addState(intArrayOf(android.R.attr.state_selected),
                        chip(android.graphics.Color.rgb(71, 220, 205), android.graphics.Color.rgb(71, 220, 205), 0))
                    addState(intArrayOf(),
                        chip(android.graphics.Color.rgb(25, 34, 48), android.graphics.Color.rgb(48, 63, 82), 1))
                }
                isSelected = selected
                isFocusable = true
                setOnClickListener {
                    ArcadeAudio.confirmSound()
                    selectedSystem = system
                    rebuildConsoleCategories()
                    val focusIndex = categories.indexOf(system)
                    categoryRow.post { categoryRow.getChildAt(focusIndex)?.requestFocus() }
                    if (system.equals("Flashpoint", true) && flashpointGames.isEmpty()) {
                        searchFlashpoint(searchField.text.toString())
                    } else filterLibrary(searchField.text.toString())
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
        showLoading("LOADING YOUR GAME LIBRARY…")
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
                hideLoading()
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

    override fun onResume() {
        super.onResume()
        ArcadeAudio.startMusic(this)
        if (::categoryRow.isInitialized && ::searchField.isInitialized) {
            rebuildConsoleCategories()
            filterLibrary(searchField.text.toString())
        }
    }

    // Keep the music playing while another in-app screen prepares a game; fade only when leaving the app.
    override fun onUserLeaveHint() {
        ArcadeAudio.fadeOut(650L)
        super.onUserLeaveHint()
    }

    override fun onPause() { super.onPause() }

    override fun onDestroy() {
        overlayHide?.let { overlayHandler.removeCallbacks(it) }
        loadingDialog?.dismiss()
        loadingDialog = null
        ArcadeAudio.setTrackListener(null)
        io.shutdown()
        super.onDestroy()
    }
}
