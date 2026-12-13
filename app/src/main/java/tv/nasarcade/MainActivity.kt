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
    private var flashpointSearchToken = 0
    private var flashpointSearchRunnable: Runnable? = null
    private var overlayHide: Runnable? = null
    private var selectedSystem: String? = RECENTS_CATEGORY
    private var loadingOverlay: FrameLayout? = null
    private val displayLimit = 250
    private val defaultLimit = 60
    private var allGames: List<Game> = emptyList()
    private var flashpointGames: List<Game> = emptyList()
    private val io = Executors.newSingleThreadExecutor()
    private val database by lazy { GameDatabase(this) }
    private var bootComplete = false
    private var sortDescending = false

    private var lastBackSoundAt = 0L

    private fun playBackSoundOnce() {
        val now = android.os.SystemClock.uptimeMillis()
        if (now - lastBackSoundAt > 250L) ArcadeAudio.backSound()
        lastBackSoundAt = now
    }

    override fun onBackPressed() {
        playBackSoundOnce()
        super.onBackPressed()
    }

    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        if (event.keyCode in intArrayOf(android.view.KeyEvent.KEYCODE_DPAD_UP, android.view.KeyEvent.KEYCODE_DPAD_DOWN, android.view.KeyEvent.KEYCODE_DPAD_LEFT, android.view.KeyEvent.KEYCODE_DPAD_RIGHT)) {
            if (event.action == android.view.KeyEvent.ACTION_DOWN) ArcadeUi.moveFocusSilently(window.decorView, event.keyCode)
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onKeyDown(keyCode: Int, event: android.view.KeyEvent?): Boolean {
        if (keyCode == android.view.KeyEvent.KEYCODE_BACK && event?.repeatCount == 0) playBackSoundOnce()
        return super.onKeyDown(keyCode, event)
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
        // Disable framework navigation/focus sounds at the window root as well as
        // the content tree. Android TV can dispatch focus sounds from the decor view.
        disableSoundEffectsRecursively(window.decorView)
        showBootSequence()
        status = findViewById(R.id.status)
        searchField = findViewById(R.id.searchField)
        categoryRow = findViewById(R.id.consoleCategories)
        sortButton = findViewById(R.id.sortButton)
        sortButton.isSoundEffectsEnabled = false
        sortButton.setCompoundDrawablesWithIntrinsicBounds(getDrawable(R.drawable.ic_sort_arcade), null, null, null)
        sortButton.contentDescription = "Sort games A to Z"
        musicOverlay = findViewById(R.id.musicOverlay)
        ArcadeAudio.setTrackListener { title, artist ->
            runOnUiThread { showTrackOverlay(title, artist) }
        }
        fun iconButton(id: Int, drawableId: Int) {
            findViewById<Button>(id).apply {
                isSoundEffectsEnabled = false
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
            updateSortLabel()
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
            categoryRow.getChildAt(1.coerceAtMost(categoryRow.childCount - 1))?.requestFocus()
        }
        findViewById<Button>(R.id.navSettings).setOnClickListener {
            ArcadeAudio.confirmSound()
            startActivity(Intent(this, SetupActivity::class.java))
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
                val query = s?.toString().orEmpty()
                filterLibrary(query)
                if (selectedSystem.equals("Flashpoint", true) || selectedSystem == ALL_CATEGORY) {
                    flashpointSearchRunnable?.let { overlayHandler.removeCallbacks(it) }
                    if (query.trim().isNotEmpty()) {
                        val task = Runnable { searchFlashpoint(query, showProgress = false) }
                        flashpointSearchRunnable = task
                        overlayHandler.postDelayed(task, 500L)
                    }
                }
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })
        searchField.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH) {
                val query = searchField.text.toString()
                if (selectedSystem.equals("Flashpoint", true) ||
                    selectedSystem == ALL_CATEGORY || selectedSystem == RECENTS_CATEGORY) {
                    searchFlashpoint(query)
                } else filterLibrary(query)
                true
            } else false
        }
        sortButton.setOnClickListener {
            ArcadeAudio.confirmSound()
            sortDescending = !sortDescending
            updateSortLabel()
            filterLibrary(searchField.text.toString())
        }

        updateSortLabel()
        allGames = runCatching { database.allGames() }.getOrDefault(emptyList())
        flashpointGames = runCatching { database.allFlashpointGames() }.getOrDefault(emptyList())
        if (allGames.isNotEmpty()) {
            updateShelves(allGames)
            status.text = "${allGames.size} games saved on this device • checking sources…"
        } else {
            status.text = "Connect a library to add games."
        }
        // Load the Flashpoint archive during startup alongside connected game libraries.
        scanLibrary()
    }

    private fun showBootSequence() {
        val host = findViewById<FrameLayout>(android.R.id.content)
        val overlay = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setBackgroundColor(android.graphics.Color.rgb(7, 10, 18)); alpha = 1f; isSoundEffectsEnabled = false }
        val logo = ImageView(this).apply { setImageResource(R.drawable.ic_nas_arcade); scaleType = ImageView.ScaleType.FIT_CENTER }
        overlay.addView(logo, LinearLayout.LayoutParams(112, 112))
        val title = TextView(this).apply { text = "ARCADIA LAUNCHER"; setTextColor(android.graphics.Color.rgb(63, 232, 211)); textSize = 18f; typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD); letterSpacing = 0.12f; gravity = Gravity.CENTER }
        overlay.addView(title, LinearLayout.LayoutParams(-2, -2).apply { topMargin = 20 })
        val subtitle = TextView(this).apply { text = "POWERING UP YOUR GAME ROOM"; setTextColor(android.graphics.Color.LTGRAY); textSize = 11f; typeface = Typeface.MONOSPACE; letterSpacing = 0.10f; gravity = Gravity.CENTER }
        overlay.addView(subtitle, LinearLayout.LayoutParams(-2, -2).apply { topMargin = 12 })
        val progress = View(this).apply { setBackgroundColor(android.graphics.Color.rgb(53, 208, 210)) }
        overlay.addView(progress, LinearLayout.LayoutParams(180, 4).apply { topMargin = 28 })
        host.addView(overlay, FrameLayout.LayoutParams(-1, -1))
        logo.scaleX = 0.75f; logo.scaleY = 0.75f; logo.animate().scaleX(1f).scaleY(1f).setDuration(850).start()
        Handler(Looper.getMainLooper()).postDelayed({ overlay.animate().alpha(0f).setDuration(350).withEndAction { host.removeView(overlay); bootComplete = true }.start() }, 2400)
    }
    private fun disableSoundEffectsRecursively(view: View) {
        view.isSoundEffectsEnabled = false
        if (view is android.view.ViewGroup) {
            for (index in 0 until view.childCount) disableSoundEffectsRecursively(view.getChildAt(index))
        }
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
            selectedSystem == ALL_CATEGORY || selectedSystem == null -> (allGames + flashpointGames)
                .distinctBy { it.remoteRomPath }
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
        // Recents already arrives in played_at DESC order; do not replace it with A-Z.
        val sorted = if (selectedSystem == RECENTS_CATEGORY && query.isBlank()) {
            matches
        } else if (sortDescending) {
            matches.sortedByDescending { it.title.lowercase() }
        } else {
            matches.sortedBy { it.title.lowercase() }
        }
        val limited = if (query.isNotBlank()) sorted.take(displayLimit) else sorted
        featuredAdapter.submit(limited)
        status.text = when {
            flashMode && query.isBlank() -> "${limited.size} Flashpoint games • search the archive for more"
            flashMode -> "${limited.size} results for “$query”"
            selectedSystem == RECENTS_CATEGORY && query.isBlank() && limited.isEmpty() -> "NO RECENT GAMES YET • PLAY A GAME TO SEE IT HERE"
            selectedSystem == RECENTS_CATEGORY && query.isBlank() -> "RECENTLY PLAYED • ${limited.size} games"
            selectedSystem == FAVORITES_CATEGORY && query.isBlank() -> "FAVORITES • ${limited.size} games"
            selectedSystem == ALL_CATEGORY && query.isBlank() -> "${limited.size} games • scroll to browse"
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
        loadingOverlay?.let { (it.parent as? FrameLayout)?.removeView(it) }
        val host = findViewById<FrameLayout>(android.R.id.content)
        val overlay = FrameLayout(this).apply {
            isSoundEffectsEnabled = false
            isClickable = true
            isFocusable = true
            elevation = 1000f
            setBackgroundColor(android.graphics.Color.rgb(5, 8, 15))
        }
        overlay.addView(RetroParticleView(this), FrameLayout.LayoutParams(-1, -1))
        overlay.addView(View(this).apply {
            setBackgroundColor(android.graphics.Color.argb(118, 3, 7, 15))
        }, FrameLayout.LayoutParams(-1, -1))
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(34, 30, 34, 30)
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(android.graphics.Color.argb(232, 10, 18, 31))
                cornerRadius = 22f * resources.displayMetrics.density
                setStroke((2 * resources.displayMetrics.density).toInt(), android.graphics.Color.rgb(43, 205, 198))
            }
        }
        val logo = ImageView(this).apply {
            setImageResource(R.drawable.ic_nas_arcade)
            contentDescription = "ARCADIA LAUNCHER loading"
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        panel.addView(logo, LinearLayout.LayoutParams(104, 104))
        val title = TextView(this).apply {
            text = "ARCADIA LAUNCHER"
            textSize = 17f
            typeface = Typeface.create("monospace", Typeface.BOLD)
            letterSpacing = 0.12f
            gravity = Gravity.CENTER
            setTextColor(android.graphics.Color.rgb(73, 232, 211))
            setPadding(0, 16, 0, 8)
        }
        panel.addView(title, LinearLayout.LayoutParams(-1, -2))
        val detail = TextView(this).apply {
            text = message
            textSize = 12f
            typeface = Typeface.create("monospace", Typeface.BOLD)
            gravity = Gravity.CENTER
            setTextColor(android.graphics.Color.rgb(220, 230, 240))
            setPadding(0, 4, 0, 18)
        }
        panel.addView(detail, LinearLayout.LayoutParams(-1, -2))
        val progress = android.widget.ProgressBar(this).apply { isIndeterminate = true }
        panel.addView(progress, LinearLayout.LayoutParams((220 * resources.displayMetrics.density).toInt(), 5))
        val hint = TextView(this).apply {
            text = "LOADING • PLEASE WAIT"
            textSize = 9f
            typeface = Typeface.MONOSPACE
            gravity = Gravity.CENTER
            setTextColor(android.graphics.Color.rgb(115, 151, 169))
            setPadding(0, 18, 0, 0)
        }
        panel.addView(hint, LinearLayout.LayoutParams(-1, -2))
        overlay.addView(panel, FrameLayout.LayoutParams(
            minOf((440 * resources.displayMetrics.density).toInt(), resources.displayMetrics.widthPixels - 48),
            -2, Gravity.CENTER
        ))
        host.addView(overlay, FrameLayout.LayoutParams(-1, -1))
        loadingOverlay = overlay
        logo.startAnimation(android.view.animation.AnimationUtils.loadAnimation(this, android.R.anim.fade_in).apply {
            duration = 900
            repeatCount = android.view.animation.Animation.INFINITE
            repeatMode = android.view.animation.Animation.REVERSE
        })
        overlay.alpha = 0f
        overlay.animate().alpha(1f).setDuration(180).start()
    }

    private fun hideLoading() {
        val overlay = loadingOverlay ?: return
        loadingOverlay = null
        overlay.animate().alpha(0f).setDuration(140).withEndAction {
            (overlay.parent as? FrameLayout)?.removeView(overlay)
        }.start()
    }

    private fun searchFlashpoint(rawQuery: String, showProgress: Boolean = true) {
        val token = ++flashpointSearchToken
        if (showProgress) {
            status.text = "Searching the Flashpoint archive…"
            showLoading("SEARCHING FLASHPOINT…")
        }
        io.execute {
            val result = runCatching { FlashpointCatalog.search(rawQuery) }
            runOnUiThread {
                if (token != flashpointSearchToken) return@runOnUiThread
                if (showProgress) hideLoading()
                if (result.isSuccess) {
                    val found = result.getOrDefault(emptyList())
                    runCatching { database.upsertFlashpoint(found) }
                    flashpointGames = runCatching { database.allFlashpointGames() }.getOrDefault(found)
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
        val mode = if (sortDescending) "Z–A" else "A–Z"
        sortButton.text = ""
        sortButton.setCompoundDrawablesWithIntrinsicBounds(getDrawable(R.drawable.ic_sort_arcade), null, null, null)
        sortButton.isEnabled = selectedSystem != RECENTS_CATEGORY
        sortButton.alpha = if (sortButton.isEnabled) 1f else 0.45f
        sortButton.contentDescription = if (selectedSystem == RECENTS_CATEGORY) {
            "Recents are sorted by last played"
        } else if (sortDescending) "Sort games Z to A" else "Sort games A to Z"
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
                ALL_CATEGORY -> (allGames + flashpointGames).distinctBy { it.remoteRomPath }.size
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
                isSoundEffectsEnabled = false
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
                    updateSortLabel()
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
        showLoading("LOADING GAME LIBRARY & FLASHPOINT…")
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

            // Fetch the default Flashpoint/Flash catalog on startup and keep the last
            // successful cache if the archive is temporarily unavailable.
            runCatching { FlashpointCatalog.search("") }
                .onSuccess { games ->
                    runCatching { database.upsertFlashpoint(games) }
                        .onFailure { errors += "Flashpoint cache: ${it.message ?: "database error"}" }
                }
                .onFailure { errors += "Flashpoint: ${it.message ?: "network error"}" }

            val cached = runCatching { database.allGames() }.getOrDefault(allGames)
            val cachedFlashpoint = runCatching { database.allFlashpointGames() }.getOrDefault(flashpointGames)
            runOnUiThread {
                hideLoading()
                allGames = cached
                flashpointGames = cachedFlashpoint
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
        // Re-apply after returning from another Activity in case the TV window reset it.
        disableSoundEffectsRecursively(window.decorView)
        ArcadeAudio.startMusic(this)
        if (::categoryRow.isInitialized && ::searchField.isInitialized) {
            allGames = runCatching { database.allGames() }.getOrDefault(allGames)
            flashpointGames = runCatching { database.allFlashpointGames() }.getOrDefault(flashpointGames)
            rebuildConsoleCategories()
            filterLibrary(searchField.text.toString())
        }
    }

    // Keep the music playing while another in-app screen prepares a game; fade only when leaving the app.
    override fun onUserLeaveHint() {
        // Fade down when the user leaves the launcher; keep the player cached.
        ArcadeAudio.fadeOut(700L)
        super.onUserLeaveHint()
    }

    override fun onPause() {
        // onPause also runs when opening Setup or another in-app screen.
        // Leave soundtrack handling to onUserLeaveHint and explicit gameplay transitions.
        super.onPause()
    }

    override fun onDestroy() {
        overlayHide?.let { overlayHandler.removeCallbacks(it) }
        loadingOverlay?.let { (it.parent as? FrameLayout)?.removeView(it) }
        loadingOverlay = null
        ArcadeAudio.setTrackListener(null)
        io.shutdownNow()
        super.onDestroy()
    }
}
