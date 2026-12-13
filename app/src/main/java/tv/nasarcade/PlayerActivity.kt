package tv.nasarcade

import android.content.Intent
import android.content.ClipData
import android.content.ContentValues
import androidx.core.content.FileProvider
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.os.SystemClock
import android.provider.OpenableColumns
import android.view.KeyEvent
import android.view.Gravity
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.ViewGroup
import android.view.View
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.appcompat.app.AlertDialog
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class PlayerActivity : AppCompatActivity(), SurfaceHolder.Callback {
    private val io = Executors.newSingleThreadExecutor()
    private val running = AtomicBoolean(false)
    private lateinit var smb: SmbRepository
    private lateinit var engine: LibretroEngine
    private lateinit var surface: SurfaceView
    private lateinit var controlsScroll: LinearLayout
    private lateinit var status: TextView
    private lateinit var startButton: Button
    private lateinit var downloadButton: Button
    private lateinit var changeCoreButton: Button
    private lateinit var saveStateButton: Button
    private lateinit var loadStateButton: Button
    private lateinit var controllerButton: Button
    private lateinit var playerFrame: FrameLayout
    private lateinit var playerRoot: LinearLayout
    private lateinit var gameHeader: LinearLayout
    private lateinit var coreLabel: TextView
    private lateinit var gameMenu: LinearLayout
    private lateinit var menuDefaultButton: Button
    @Volatile private var menuVisible = false
    private var startHeld = false
    private var selectHeld = false
    private var captureMappingFor: Int? = null
    private var mappingCaptureDialog: AlertDialog? = null
    private var stagedRom: File? = null
    private var drasticRomUri: Uri? = null
    private var drasticLaunched = false
    private var stagedRomDirectory: File? = null
    private var saveFile: File? = null
    private var saveRemotePath: String? = null
    private var coreFile: File? = null
    private var surfaceReady = false
    private var coreStarted = false
    private var coreStarting = false
    private var startRequested = false
    private var romTitle = "Game"
    private var systemName = ""
    private var coreId = ""
    private var romKey = ""
    private var scanlineStrength = 0
    private var crtMenuButton: Button? = null
    private var controllerServer: LocalControllerServer? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        smb = SmbRepository(this)
        cleanupStaleRomTempFiles()
        engine = LibretroEngine()
        romTitle = intent.getStringExtra("title") ?: "Game"
        systemName = intent.getStringExtra("system") ?: ""
        coreId = intent.getStringExtra("coreId") ?: ""
        scanlineStrength = getSharedPreferences("video", MODE_PRIVATE)
            .getInt("crt_scanlines", 0).coerceIn(0, 100)
        val romPath = intent.getStringExtra("romPath") ?: run { finish(); return }
        val baseName = romPath.substringAfterLast('/').substringBeforeLast('.')
        File(filesDir, "saves").mkdirs()
        File(filesDir, "system").mkdirs()
        File(filesDir, "cores").mkdirs()
        romKey = MessageDigest.getInstance("SHA-256")
            .digest(romPath.toByteArray(Charsets.UTF_8))
            .take(8).joinToString("") { "%02x".format(it) }
        val savedCore = getSharedPreferences("game_cores", MODE_PRIVATE).getString(
            romKey, RomScanner.defaultCoreFor(systemName, romPath, coreId)
        ) ?: coreId
        // Keep DraStic selections only while its Android app is installed.
        coreId = if (savedCore == "drastic" && !CoreDownloader.isDrasticInstalled(this)) "melonds" else savedCore
        if (savedCore == "drastic" && coreId != savedCore) {
            getSharedPreferences("game_cores", MODE_PRIVATE).edit().putString(romKey, coreId).apply()
        }
        saveFile = File(filesDir, "saves/" + baseName + "_" + romKey + ".srm")
        coreFile = File(filesDir, "cores/" + coreId + ".so")
        if (coreId == "fceumm") {
            val bundledCore = File(applicationInfo.nativeLibraryDir, "libfceumm_libretro.so")
            if (bundledCore.isFile && !coreFile!!.exists()) bundledCore.copyTo(coreFile!!, overwrite = true)
        }
        saveRemotePath = romPath.substringBeforeLast('/', "") + "/Saves/" + baseName + ".srm"
        File(filesDir, "states").mkdirs()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.rgb(7, 10, 18))
            setPadding(18, 12, 18, 8)
        }
        status = TextView(this).apply {
            text = "PREPARING YOUR GAME"
            textSize = 13f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setTextColor(Color.rgb(205, 218, 231))
            gravity = Gravity.CENTER_VERTICAL
            val density = resources.displayMetrics.density
            setPadding((16 * density).toInt(), (12 * density).toInt(), (16 * density).toInt(), (12 * density).toInt())
            background = GradientDrawable().apply {
                setColor(Color.rgb(16, 27, 42))
                cornerRadius = 12f * density
                setStroke(density.toInt(), Color.rgb(39, 62, 78))
            }
        }
        downloadButton = Button(this).apply {
            text = "Download required game core"
            isEnabled = false
            setOnClickListener { ArcadeAudio.uiSound(true)
chooseCoreDownload() }
        }
        changeCoreButton = Button(this).apply {
            text = "CHANGE CORE"
            isEnabled = true
            setOnClickListener { ArcadeAudio.uiSound(true)
chooseCoreSelection() }
        }
        startButton = Button(this).apply {
            text = "▶  PLAY GAME"
            isEnabled = false
            textSize = 16f
            minHeight = (50 * resources.displayMetrics.density).toInt()
            setOnClickListener {
                ArcadeAudio.uiSound(true)
if (stagedRom == null) {
                    status.text = "Your game is still being prepared. Please wait…"
                } else {
                    startRequested = true
                    refreshStartButton()
                    if (coreId == "drastic") {
                        launchDrastic()
                    } else if (coreFile?.isFile != true || coreFile?.length() == 0L) {
                        status.text = "One-time setup: install the matching game core to play."
                        chooseCoreDownload()
                    } else {
                        status.text = "Starting " + romTitle + "…"
                        startCoreIfReady()
                    }
                }
            }
        }
        saveStateButton = Button(this).apply {
            text = "Save State"; isEnabled = false
            setOnClickListener { ArcadeAudio.uiSound(true)
chooseStateSlot(save = true) }
        }
        loadStateButton = Button(this).apply {
            text = "Load State"; isEnabled = false
            setOnClickListener { ArcadeAudio.uiSound(true)
chooseStateSlot(save = false) }
        }
        controllerButton = Button(this).apply {
            text = "Pair Phone Controllers"
            setOnClickListener { ArcadeAudio.uiSound(true)
showControllerPairing() }
        }
        surface = SurfaceView(this).apply {
            holder.addCallback(this@PlayerActivity)
            isFocusable = true
            isFocusableInTouchMode = true
            visibility = View.GONE
        }
        val gameHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(12, 10, 12, 10)
            background = GradientDrawable().apply {
                setColor(Color.rgb(17, 25, 40))
                cornerRadius = 14f * resources.displayMetrics.density
            }
        }
        val logo = ImageView(this).apply {
            setImageResource(R.drawable.ic_nas_arcade)
            contentDescription = "NAS Arcade"
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        this.gameHeader = gameHeader
        this.playerRoot = root
        gameHeader.addView(logo, LinearLayout.LayoutParams(58, 58))
        val gameHeading = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(14, 0, 0, 0)
        }
        gameHeading.addView(TextView(this).apply {
            text = romTitle
            textSize = 21f
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setTextColor(Color.WHITE)
            typeface = android.graphics.Typeface.DEFAULT_BOLD
        })
        coreLabel = TextView(this).apply {
            text = coreId.uppercase() + "  •  " + systemName.uppercase()
            textSize = 11f
            setTextColor(Color.rgb(63, 213, 201))
            setPadding(0, 4, 0, 0)
        }
        gameHeading.addView(coreLabel)
        gameHeader.addView(gameHeading, LinearLayout.LayoutParams(0, -2, 1f))
        val density = resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()
        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = GradientDrawable().apply {
                setColor(Color.rgb(15, 21, 32))
                cornerRadius = dp(12).toFloat()
                setStroke(dp(1), Color.rgb(43, 57, 72))
            }
        }
        fun sectionLabel(label: String, detail: String) {
            val heading = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(2), dp(5), dp(2), dp(5))
            }
            heading.addView(TextView(this).apply {
                text = label
                textSize = 11f
                typeface = android.graphics.Typeface.DEFAULT_BOLD
                letterSpacing = 0.08f
                setTextColor(Color.rgb(65, 211, 202))
            })
            heading.addView(TextView(this).apply {
                text = detail
                textSize = 10f
                setTextColor(Color.rgb(139, 153, 171))
                setPadding(0, dp(2), 0, 0)
            })
            controls.addView(heading, LinearLayout.LayoutParams(-1, -2).apply {
                topMargin = dp(4)
            })
        }
        fun optionRow(left: Button, right: Button? = null) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            row.addView(left, LinearLayout.LayoutParams(0, dp(48), 1f).apply {
                marginEnd = if (right != null) dp(6) else 0
            })
            if (right != null) row.addView(right, LinearLayout.LayoutParams(0, dp(48), 1f).apply {
                marginStart = dp(6)
            })
            controls.addView(row, LinearLayout.LayoutParams(-1, -2).apply {
                topMargin = dp(3)
                bottomMargin = dp(3)
            })
        }
        downloadButton.text = "DOWNLOAD CORE"
        saveStateButton.text = "SAVE STATE"
        loadStateButton.text = "LOAD STATE"
        controllerButton.text = "PHONE CONTROLLERS"
        sectionLabel("GAME CORE", "Install or import a core compatible with this console.")
        optionRow(downloadButton)
        sectionLabel("SAVE DATA", "Manage save states while a game is running.")
        optionRow(saveStateButton, loadStateButton)
        sectionLabel("DISPLAY & CONTROLLERS", "Tune the picture and connect another controller.")
        optionRow(controllerButton)
        // Core, save and display actions remain visible in the console dashboard.
        controlsScroll = controls.apply { visibility = View.VISIBLE }
        root.addView(gameHeader, LinearLayout.LayoutParams(-1, dp(68)))
        root.addView(status, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
        root.addView(startButton, LinearLayout.LayoutParams(-1, dp(54)).apply { topMargin = dp(6); bottomMargin = dp(2) })
        root.addView(changeCoreButton, LinearLayout.LayoutParams(-1, dp(44)).apply { topMargin = dp(3); bottomMargin = dp(3) })
        root.addView(controlsScroll, LinearLayout.LayoutParams(-1, -2))
        root.addView(surface, LinearLayout.LayoutParams(-1, 0, 1f))
        playerFrame = FrameLayout(this)
        playerFrame.addView(root, FrameLayout.LayoutParams(-1, -1))
        gameMenu = buildGameMenu().apply { visibility = View.GONE; alpha = 0f }
        playerFrame.addView(gameMenu, FrameLayout.LayoutParams(-1, -1))
        styleButtonsRecursively(root)
        disableSoundEffectsRecursively(root)
        refreshCoreControls()
        setContentView(playerFrame)
        window.decorView.systemUiVisibility = (android.view.View.SYSTEM_UI_FLAG_FULLSCREEN or android.view.View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or android.view.View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY)

        if (coreId == "drastic" && android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.Q &&
            checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(android.Manifest.permission.WRITE_EXTERNAL_STORAGE), 4102)
        } else {
            prepareRom(romPath)
        }
    }

    private fun prepareRom(romPath: String) {
        io.execute {
            try {
                val rom = File(cacheDir, "nas_arcade_" + System.currentTimeMillis() + ".rom")
                var playableRom = rom
                smb.downloadToCache(romPath, rom)
                if (romPath.substringAfterLast('.', "").lowercase() in setOf("zip", "rar", "7z")) {
                    playableRom = RomArchive.extract(rom, romPath.substringAfterLast('.', ""))
                    stagedRomDirectory = playableRom.parentFile
                }
                val remoteSave = smb.downloadToCacheIfExists(saveRemotePath!!, saveFile!!)
                if (remoteSave == null) saveFile!!.delete()
                if (coreId == "drastic") {
                    // DraStic is a separate app and cannot read this launcher's private
                    // filesDir. Publish the staged ROM in shared Downloads and grant
                    // DraStic access to the resulting MediaStore URI.
                    // Some DraStic builds do not recognise generic .rom filenames.
                    // Preserve the actual ROM bytes, but expose the staged copy as .nds.
                    val originalName = playableRom.name
                        .substringAfterLast('/').substringAfterLast('\\')
                        .ifBlank { "game" }
                    val safeName = originalName.substringBeforeLast('.', originalName)
                        .ifBlank { "game" } + ".nds"
                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                        val displayName = "NASArcade_${romKey}_${safeName}"
                        // Stage in DraStic's shared folder, then launch via ACTION_VIEW.
                        // DraStic can reject GAMEPATH while deserializing shortcut data.
                        val values = ContentValues().apply {
                            put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
                            put(MediaStore.MediaColumns.MIME_TYPE, "application/octet-stream")
                            put(MediaStore.MediaColumns.RELATIVE_PATH, "DraStic/")
                            put(MediaStore.MediaColumns.IS_PENDING, 1)
                        }
                        val sharedUri = contentResolver.insert(MediaStore.Files.getContentUri("external"), values)
                            ?: throw IllegalStateException("Android could not create a shared ROM file in DraStic storage.")
                        try {
                            contentResolver.openOutputStream(sharedUri, "w")!!.use { output ->
                                playableRom.inputStream().use { input -> input.copyTo(output) }
                            }
                            contentResolver.update(sharedUri, ContentValues().apply {
                                put(MediaStore.MediaColumns.IS_PENDING, 0)
                            }, null, null)
                        } catch (e: Exception) {
                            contentResolver.delete(sharedUri, null, null)
                            throw e
                        }
                        drasticRomUri = sharedUri
                        playableRom = File(
                            Environment.getExternalStorageDirectory(),
                            "DraStic/$displayName"
                        )
                    } else {
                        // DraStic's configured shared-storage root is /DraStic.
                        val folder = File(Environment.getExternalStorageDirectory(), "DraStic").apply { mkdirs() }
                        val persistentRom = File(folder, "NASArcade_" + romKey + "_" + safeName)
                        if (playableRom.canonicalPath != persistentRom.canonicalPath) {
                            playableRom.copyTo(persistentRom, overwrite = true)
                        }
                        playableRom = persistentRom
                        drasticRomUri = FileProvider.getUriForFile(
                            this@PlayerActivity,
                            "$packageName.files",
                            persistentRom
                        )
                    }
                }
                // The archive itself is only a staging download; keep just the extracted ROM.
                if (playableRom.canonicalPath != rom.canonicalPath) rom.delete()
                stagedRom = playableRom
                runOnUiThread {
                    status.text = "ROM ready • " + romTitle
                                downloadButton.isEnabled = coreId != "drastic"
                    if (coreId == "drastic") status.text = romTitle + " is ready. DraStic will open when you press Play Game."
                    else if (coreFile!!.exists()) status.text = romTitle + " is ready. Press Start Game when you are ready."
                    else status.text = romTitle + " is ready. Download or import the " + coreId + " core, then press Start Game."
                    refreshStartButton()
                    if (stagedRom?.isFile == true) startButton.requestFocus()
                }
            } catch (e: Exception) {
                runOnUiThread { status.text = "Could not download ROM:\n" + e.message }
            }
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 4102) {
            if (grantResults.firstOrNull() == android.content.pm.PackageManager.PERMISSION_GRANTED) {
                val romPath = intent.getStringExtra("romPath")
                if (romPath != null) prepareRom(romPath)
            } else {
                status.text = "Storage permission is needed to stage a DraStic game in Downloads."
            }
        }
    }

    private fun refreshStartButton() {
        if (!::startButton.isInitialized) return
        val ready = stagedRom?.isFile == true
        val external = coreId == "drastic"
        val installed = external || coreFile?.isFile == true
        startButton.text = when {
            coreStarted -> "GAME RUNNING"
            coreStarting -> "STARTING GAME…"
            !ready -> "LOADING GAME…"
            !installed -> "DOWNLOAD CORE FIRST"
            external -> "PLAY GAME IN DRASTIC"
            else -> "PLAY GAME"
        }
        startButton.isEnabled = ready && installed && !coreStarted && !coreStarting
        if (::downloadButton.isInitialized) downloadButton.isEnabled = ready && !external && !coreStarted && !coreStarting
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        surfaceReady = holder.surface.isValid
        startCoreIfReady()
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        surfaceReady = holder.surface.isValid && width > 0 && height > 0
        startCoreIfReady()
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        surfaceReady = false
        if (coreStarted) stopCore()
    }

    /** Launch the separately installed DraStic DS emulator with the staged ROM. */
    private fun launchDrastic() {
        val rom = stagedRom
        if (rom == null || !rom.isFile) {
            status.text = "Nintendo DS game is not ready yet."
            return
        }
        try {
            // Android 10+ can share the MediaStore item directly. On Android 7-9,
            // DraStic needs the real shared-storage file URI; permit that legacy
            // URI only for this explicit handoff to DraStic (and restore policy
            // immediately after startActivity).
            val modernStorage = android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q
            val romUri = if (modernStorage) {
                drasticRomUri ?: throw IllegalStateException("Shared DraStic ROM URI is missing.")
            } else {
                Uri.fromFile(rom)
            }
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setClassName("com.dsemu.drastic", "com.dsemu.drastic.DraSticActivity")
                setDataAndType(romUri, "application/octet-stream")
                addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)
                if (modernStorage) {
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    clipData = ClipData.newUri(contentResolver, rom.name, romUri)
                }
            }
            ArcadeAudio.fadeOut(850L)
            getSharedPreferences("drastic_handoff", MODE_PRIVATE).edit()
                .putBoolean("pending", true)
                .putString("path", rom.absolutePath)
                .putString("uri", drasticRomUri?.toString())
                .commit()
            drasticLaunched = true
            if (modernStorage) {
                startActivity(intent)
            } else {
                val previousPolicy = android.os.StrictMode.getVmPolicy()
                try {
                    // An empty VM policy does not enable file-URI exposure detection.
                    android.os.StrictMode.setVmPolicy(
                        android.os.StrictMode.VmPolicy.Builder().build()
                    )
                    startActivity(intent)
                } finally {
                    android.os.StrictMode.setVmPolicy(previousPolicy)
                }
            }
            startRequested = false
            refreshStartButton()
            status.text = "Opening " + romTitle + " in DraStic…"
        } catch (_: android.content.ActivityNotFoundException) {
            drasticLaunched = false
            cleanupDrasticRom()
            ArcadeAudio.startMusic(this)
            startRequested = false
            refreshStartButton()
            status.text = "DraStic is not installed. Install the DraStic Nintendo DS emulator, then press PLAY GAME again."
        } catch (e: Exception) {
            drasticLaunched = false
            cleanupDrasticRom()
            ArcadeAudio.startMusic(this)
            startRequested = false
            refreshStartButton()
            status.text = "Could not open DraStic: " + (e.message ?: "launch failed")
        }
    }

    private fun refreshCoreControls() {
        if (!::downloadButton.isInitialized) return
        val external = coreId == "drastic"
        downloadButton.text = "DOWNLOAD CORE"
        // Only offer installation when the selected core is missing; never expose a reinstall action.
        downloadButton.visibility = if (external || coreFile?.isFile == true) View.GONE else View.VISIBLE
        downloadButton.isEnabled = stagedRom?.isFile == true && !external && !coreStarting && !coreStarted
        changeCoreButton.isEnabled = !coreStarted && !coreStarting
    }

    private fun chooseCoreSelection() {
        if (coreStarted || coreStarting) {
            status.text = "Stop the game before changing its emulator."
            return
        }
        val choices = CoreDownloader.optionsForSystem(this, systemName, coreId)
        if (choices.isEmpty()) {
            status.text = "No downloadable core is currently configured for $systemName. "
            return
        }
        val labels = choices.map { option ->
            when {
                option.isExternalApp -> option.title + if (option.id == coreId) "  •  CURRENT" else ""
                option.id == coreId -> option.title + "  •  CURRENT"
                CoreDownloader.installed(this, option.id) -> option.title + "  •  INSTALLED"
                else -> option.title
            }
        }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Choose emulator • $systemName")
            .setItems(labels) { _, which ->
                val selected = choices[which]
                coreId = selected.id
                coreFile = File(filesDir, "cores/" + coreId + ".so")
                coreLabel.text = coreId.uppercase() + "  •  " + systemName.uppercase()
                getSharedPreferences("game_cores", MODE_PRIVATE).edit().putString(romKey, coreId).apply()
                startRequested = false
                status.text = if (coreId == "drastic") {
                    "DraStic selected. PLAY GAME will open the installed Nintendo DS emulator."
                } else if (coreFile?.isFile == true) {
                    selected.title + " selected and installed. Press PLAY GAME when ready."
                } else {
                    selected.title + " selected. Download this core before playing."
                }
                refreshCoreControls()
                refreshStartButton()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun chooseCoreDownload() {
        if (coreStarted) {
            status.text = "Stop the current game before changing its core."
            return
        }
        val choices = CoreDownloader.optionsForSystem(this, systemName, coreId).filterNot { it.isExternalApp }
        if (choices.isEmpty()) {
            startRequested = false
            refreshStartButton()
            status.text = "No downloadable core is configured for $systemName. "
            return
        }
        val labels = choices.map { option ->
            option.title + if (CoreDownloader.installed(this, option.id)) " (Installed)" else ""
        }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Download an Android libretro core")
            .setItems(labels) { _, which ->
                val selected = choices[which]
                status.text = "Downloading " + selected.title + "…"
                downloadButton.isEnabled = false
                        io.execute {
                    try {
                        val downloaded = CoreDownloader.download(this, selected)
                        coreId = selected.id
                        coreFile = downloaded
                        getSharedPreferences("game_cores", MODE_PRIVATE).edit().putString(romKey, coreId).apply()
                        runOnUiThread {
                            status.text = selected.title + " installed. Starting " + romTitle + "…"
                            downloadButton.isEnabled = true
                                                status.text = if (startRequested) "Core installed. Starting " + romTitle + "…"
                                else selected.title + " installed. Press Start Game when ready."
                            refreshCoreControls()
                            coreLabel.text = coreId.uppercase() + "  •  " + systemName.uppercase()
                            refreshCoreControls()
                            refreshStartButton()
                            if (startRequested) startCoreIfReady()
                        }
                    } catch (e: Exception) {
                        runOnUiThread {
                            startRequested = false
                            status.text = "Core download failed: " + (e.message ?: "Unknown error")
                            refreshCoreControls()
                            refreshStartButton()
                        }
                    }
                }
            }
            .setNegativeButton("Cancel") { _, _ ->
                startRequested = false
                refreshStartButton()
                status.text = romTitle + " is ready. Press Start Game when ready."
            }
            .show()
    }

    private fun startCoreIfReady() {
        if (startRequested && ::surface.isInitialized && surface.visibility != View.VISIBLE) {
            surface.visibility = View.VISIBLE
        }
        // Surface callbacks can arrive before/after the Start button depending
        // on Activity recreation. Trust the Surface validity as well as the
        // callback flag so a ready SurfaceView cannot leave the game waiting.
        if (!surfaceReady && ::surface.isInitialized && surface.holder.surface.isValid &&
            surface.width > 0 && surface.height > 0) {
            surfaceReady = true
        }
        if (!startRequested || !surfaceReady || coreStarted || coreStarting || stagedRom == null || coreFile?.isFile != true) return
        coreStarting = true
        status.text = "Loading " + romTitle + " into " + coreId + "…"
        downloadButton.isEnabled = false

        // Core initialization and retro_load_game() are third-party native code.
        // Never run them on Android's UI thread: a slow or stuck core must not
        // freeze the player screen or make the launch status look like a crash.
        val corePath = coreFile!!.absolutePath
        val romPath = stagedRom!!.absolutePath
        val savePath = saveFile!!.absolutePath
        val videoSurface = surface.holder.surface
        io.execute {
            val result = runCatching {
                engine.nativeStart(
                    corePath, romPath, savePath, videoSurface,
                    File(filesDir, "system").absolutePath,
                    File(filesDir, "saves").absolutePath
                )
            }
            runOnUiThread {
                coreStarting = false
                val error = result.getOrElse { it.message ?: it.javaClass.simpleName }
                if (error != null) {
                    status.text = "Could not start " + romTitle + ": " + error
                    startRequested = false
                    surface.visibility = View.GONE
                    refreshStartButton()
                    return@runOnUiThread
                }
                if (!surfaceReady || isFinishing) {
                    io.execute { runCatching { engine.nativeStop(savePath) } }
                    startRequested = false
                    surface.visibility = View.GONE
                    status.text = "Video surface changed while starting. Press PLAY GAME to retry."
                    refreshStartButton()
                    return@runOnUiThread
                }

                startRequested = false
                coreStarted = true
                running.set(true)
                // Gameplay takes the entire display; controls return when the
                // game stops or the Activity is paused.
                gameHeader.visibility = View.GONE
                playerRoot.setPadding(0, 0, 0, 0)
                status.visibility = android.view.View.GONE
                startButton.visibility = android.view.View.GONE
                changeCoreButton.visibility = View.GONE
                controlsScroll.visibility = android.view.View.GONE
                surface.visibility = View.VISIBLE
                engine.nativeSetCrtScanlines(scanlineStrength)
                ArcadeAudio.fadeOut(900L)
                saveStateButton.isEnabled = true
                loadStateButton.isEnabled = true
                downloadButton.isEnabled = false
                        status.text = romTitle + " • Running"
                Thread({
                    var next = SystemClock.elapsedRealtime()
                    val frameIntervalMs = engine.nativeFrameIntervalMillis().coerceIn(5L, 100L)
                    while (running.get()) {
                        if (menuVisible) {
                            SystemClock.sleep(16)
                            next = SystemClock.elapsedRealtime()
                            continue
                        }
                        engine.nativeRunFrame()
                        next += frameIntervalMs
                        val wait = next - SystemClock.elapsedRealtime()
                        if (wait > 0) SystemClock.sleep(wait)
                        else if (wait < -250L) next = SystemClock.elapsedRealtime()
                    }
                }, "NAS-Arcade-Emulation").start()
                surface.requestFocus()
            }
        }
    }

    private fun stopCore() {
        if (!coreStarted) return
        running.set(false)
        try {
            engine.nativeStop(saveFile!!.absolutePath)
        } catch (_: Exception) { }
        controllerServer?.close()
        controllerServer = null
        saveStateButton.isEnabled = false
        loadStateButton.isEnabled = false
        coreStarted = false
        startRequested = false
        if (::gameHeader.isInitialized) gameHeader.visibility = View.VISIBLE
        if (::playerRoot.isInitialized) {
            val density = resources.displayMetrics.density
            playerRoot.setPadding((18 * density).toInt(), (12 * density).toInt(), (18 * density).toInt(), (8 * density).toInt())
        }
        if (::status.isInitialized) status.visibility = android.view.View.VISIBLE
        if (::startButton.isInitialized) startButton.visibility = android.view.View.VISIBLE
        if (::changeCoreButton.isInitialized) changeCoreButton.visibility = View.VISIBLE
        if (::controlsScroll.isInitialized) controlsScroll.visibility = android.view.View.VISIBLE
        if (::surface.isInitialized) surface.visibility = View.GONE
        if (!isFinishing && ::downloadButton.isInitialized) {
            refreshStartButton()
            refreshCoreControls()
        }
        io.execute {
            try {
                val save = saveFile
                val remote = saveRemotePath
                if (remote != null) {
                    smb.ensureRemoteDirectories(remote.substringBeforeLast('/', ""))
                    if (save != null && save.exists()) smb.uploadFromCache(save, remote)
                }
            } catch (e: Exception) {
                runOnUiThread { status.text = "Game stopped; save sync failed: " + e.message }
            }
        }
    }

    private fun stateCoreKey(): String = coreId.replace(Regex("[^A-Za-z0-9_-]"), "_")
    private fun autoStateFile() = File(filesDir, "states/$romKey.${stateCoreKey()}.auto.state")
    private fun slotStateFile(slot: Int) = File(filesDir, "states/$romKey.${stateCoreKey()}.slot$slot.state")

    private fun stateRemotePath(slot: Int): String? {
        val savePath = saveRemotePath ?: return null
        val base = savePath.removeSuffix(".srm") + "." + stateCoreKey()
        return if (slot == 0) "$base.auto.state" else "$base.slot$slot.state"
    }

    private fun chooseStateSlot(save: Boolean) {
        if (!coreStarted) {
            status.text = "Start the game before using save states."
            return
        }
        val density = resources.displayMetrics.density
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((20 * density).toInt(), (8 * density).toInt(),
                (20 * density).toInt(), (8 * density).toInt())
        }
        val description = TextView(this).apply {
            text = if (save) "Choose a slot to store the current game position."
                else "Choose a saved slot to restore. Empty slots cannot be loaded."
            textSize = 13f
            setTextColor(Color.rgb(173, 190, 207))
            setPadding(0, 0, 0, (12 * density).toInt())
        }
        content.addView(description)
        val dialog = AlertDialog.Builder(this)
            .setTitle(if (save) "SAVE STATE SLOTS" else "LOAD STATE SLOTS")
            .setView(content)
            .setNegativeButton("CLOSE", null)
            .create()
        for (slot in 1..5) {
            val file = slotStateFile(slot)
            val localSaved = file.exists() && file.length() > 0L
            val nasAvailable = stateRemotePath(slot) != null
            val label = when {
                localSaved -> "SLOT $slot   •   SAVED  •   ${java.text.SimpleDateFormat("MMM d, h:mm a", java.util.Locale.getDefault()).format(java.util.Date(file.lastModified()))}"
                nasAvailable -> "SLOT $slot   •   NAS BACKUP"
                else -> "SLOT $slot   •   EMPTY"
            }
            val button = Button(this).apply {
                text = label
                isAllCaps = false
                textSize = 13f
                isFocusable = true
                isFocusableInTouchMode = true
                isEnabled = save || localSaved || nasAvailable
                minHeight = (54 * density).toInt()
                setOnClickListener {
                    dialog.dismiss()
                    ArcadeAudio.uiSound(true)
                    if (save) saveStateSlot(slot) else loadStateSlot(slot)
                }
                stylePlayerButton(this)
                alpha = if (isEnabled) 1f else 0.48f
            }
            content.addView(button, LinearLayout.LayoutParams(-1, (54 * density).toInt()).apply {
                bottomMargin = (7 * density).toInt()
            })
        }
        dialog.setOnShowListener {
            ArcadeUi.styleDialog(dialog)
            content.getChildAt(1)?.requestFocus()
        }
        dialog.show()
    }

    private fun saveStateSlot(slot: Int) {
        if (!coreStarted) return
        val file = slotStateFile(slot)
        val stateDirectory = file.parentFile
        if (stateDirectory != null && !stateDirectory.exists() && !stateDirectory.mkdirs()) {
            status.text = "Could not create the save-state folder."
            return
        }
        if (!engine.nativeSaveState(file.absolutePath)) {
            status.text = "This core does not support libretro save states."
            return
        }
        status.text = "Saved state slot $slot"
        val remote = stateRemotePath(slot)
        if (remote != null) io.execute {
            runCatching {
                smb.ensureRemoteDirectories(remote.substringBeforeLast('/', ""))
                smb.uploadFromCache(file, remote)
            }.onFailure { e -> runOnUiThread { status.text = "State saved locally; NAS sync failed: " + e.message } }
        }
    }

    private fun loadStateSlot(slot: Int) {
        if (!coreStarted) return
        val file = slotStateFile(slot)
        val remote = stateRemotePath(slot)
        if (remote != null) {
            status.text = "Checking NAS for state slot $slot…"
            io.execute {
                val result = runCatching { smb.downloadToCacheIfExists(remote, file) }
                runOnUiThread {
                    when {
                        result.isFailure -> status.text = "Could not refresh state slot: " + result.exceptionOrNull()?.message
                        result.getOrNull() != null -> applyState(file, slot)
                        file.exists() -> applyState(file, slot)
                        else -> status.text = "No saved state in slot $slot."
                    }
                }
            }
        } else if (file.exists()) applyState(file, slot)
        else status.text = "No saved state in slot $slot."
    }

    private fun applyState(file: File, slot: Int) {
        status.text = if (engine.nativeLoadState(file.absolutePath))
            "Loaded state slot $slot" else "Could not load slot $slot (core/state may be incompatible)."
    }

    private fun cycleCrtOptions() {
        val values = intArrayOf(0, 25, 55, 85)
        val labels = arrayOf("OFF", "LIGHT", "MEDIUM", "HEAVY")
        val current = values.indexOf(scanlineStrength).coerceAtLeast(0)
        val next = (current + 1) % values.size
        scanlineStrength = values[next]
        getSharedPreferences("video", MODE_PRIVATE).edit()
            .putInt("crt_scanlines", scanlineStrength).apply()
        if (coreStarted) engine.nativeSetCrtScanlines(scanlineStrength)
        crtMenuButton?.text = "CRT SCANLINES: " + labels[next]
        status.text = "CRT scanlines: " + labels[next]
    }

    private fun showControllerPairing() {
        if (!coreStarted) {
            status.text = "Start the game before pairing extra controllers."
            return
        }
        try {
            if (controllerServer == null) {
                controllerServer = LocalControllerServer(
                    // Phone slots are numbered 1..3 for the UI. Libretro player
                    // ports are zero-based: slot 1 -> player 1 (port 0),
                    // slot 2 -> player 2 (port 1), slot 3 -> player 3 (port 2).
                    onButton = { slot, button, down ->
                        if (coreStarted && slot in 1..3) engine.nativeSetButton(slot - 1, button, down)
                    },
                    onAnalog = { slot, stick, axis, value ->
                        if (coreStarted && slot in 1..3) engine.nativeSetAnalog(slot - 1, stick, axis, value)
                    },
                    onPointer = { slot, x, y, pressed ->
                        if (coreStarted && slot in 1..3) engine.nativeSetPointer(slot - 1, x, y, pressed)
                    }
                ).also { it.start() }
            }
            val server = controllerServer!!
            val density = resources.displayMetrics.density
            val payload = android.net.Uri.Builder().scheme("arcadia").authority("pair")
                .appendQueryParameter("host", server.address)
                .appendQueryParameter("port", server.port.toString())
                .appendQueryParameter("pin", server.pin).build().toString()
            val matrix = com.google.zxing.MultiFormatWriter().encode(payload, com.google.zxing.BarcodeFormat.QR_CODE, 720, 720)
            val pixels = IntArray(720 * 720) { index ->
                if (matrix[index % 720, index / 720]) android.graphics.Color.BLACK else android.graphics.Color.WHITE
            }
            val qrBitmap = android.graphics.Bitmap.createBitmap(720, 720, android.graphics.Bitmap.Config.ARGB_8888)
                .apply { setPixels(pixels, 0, 720, 0, 0, 720, 720) }
            val pairingContent = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = android.view.Gravity.CENTER
                setPadding((20 * density).toInt(), (12 * density).toInt(), (20 * density).toInt(), 0)
                addView(android.widget.ImageView(this@PlayerActivity).apply {
                    setImageBitmap(qrBitmap)
                    contentDescription = "Scan to pair Arcadia phone controller"
                    scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
                }, LinearLayout.LayoutParams((360 * density).toInt(), (360 * density).toInt()))
                addView(android.widget.TextView(this@PlayerActivity).apply {
                    text = "TV: ${server.address}   PORT: ${server.port}\nPAIRING PIN: ${server.pin}\n\nScan with the phone controller, or enter these details manually."
                    textSize = 13f
                    gravity = android.view.Gravity.CENTER
                    setTextColor(android.graphics.Color.WHITE)
                    setPadding(0, (12 * density).toInt(), 0, 0)
                }, LinearLayout.LayoutParams(-1, -2))
            }
            val dialog = AlertDialog.Builder(this).setTitle("PHONE CONTROLLERS")
                .setView(pairingContent).setPositiveButton("DONE", null).create()
            dialog.setOnShowListener {
                ArcadeUi.styleDialog(dialog)
                dialog.window?.setLayout(
                    (resources.displayMetrics.widthPixels * 0.88f).toInt(),
                    android.view.ViewGroup.LayoutParams.WRAP_CONTENT
                )
            }
            dialog.show()
        } catch (e: Exception) { status.text = "Could not start local controller server: " + e.message }
    }

    private fun confirmResetGame() {
        if (!coreStarted) return
        val dialog = AlertDialog.Builder(this)
            .setTitle("RESET GAME?")
            .setMessage("Restart this game from its opening screen? Unsaved progress since the last in-game save may be lost.")
            .setPositiveButton("RESET") { _, _ ->
                if (coreStarted && engine.nativeReset()) {
                    hideGameMenu()
                    status.text = romTitle + " • Restarted"
                } else {
                    status.text = "This core could not reset the game."
                }
            }
            .setNegativeButton("CANCEL", null)
            .create()
        dialog.setOnShowListener { ArcadeUi.styleDialog(dialog) }
        dialog.show()
    }

    private fun buildGameMenu(): LinearLayout {
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, 0)
            setBackgroundColor(Color.TRANSPARENT)
            isClickable = true
            isFocusable = true
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(20, 18, 20, 18)
            background = GradientDrawable().apply {
                setColor(Color.rgb(13, 22, 39))
                cornerRadius = 16f * resources.displayMetrics.density
            }
        }
        val logo = ImageView(this).apply {
            setImageResource(R.drawable.ic_nas_arcade)
            contentDescription = "NAS Arcade"
        }
        content.addView(logo, LinearLayout.LayoutParams(64, 64))
        val heading = TextView(this).apply {
            text = "PAUSED  •  " + romTitle.uppercase()
            textSize = 17f
            setTextColor(Color.rgb(63, 232, 211))
            gravity = Gravity.CENTER
            setPadding(8, 12, 8, 18)
        }
        content.addView(heading)
        val hint = TextView(this).apply {
            text = "PRESS START + SELECT OR BACK TO OPEN THIS MENU"
            textSize = 10f
            setTextColor(Color.rgb(150, 174, 190))
            gravity = Gravity.CENTER
            setPadding(8, 0, 8, 14)
        }
        content.addView(hint)
        fun menuButton(label: String, action: () -> Unit): Button {
            val button = Button(this).apply {
                text = label
                isAllCaps = false
                textSize = 14f
                isFocusable = true
                isFocusableInTouchMode = true
                setOnClickListener { ArcadeAudio.uiSound(true); action() }
                stylePlayerButton(this)
            }
            content.addView(button, LinearLayout.LayoutParams(-1, 52).apply {
                topMargin = 5
            })
            return button
        }
        menuDefaultButton = menuButton("RESUME GAME") { hideGameMenu() }
        menuButton("SAVE STATE") { hideGameMenu(); chooseStateSlot(save = true) }
        menuButton("LOAD STATE") { hideGameMenu(); chooseStateSlot(save = false) }
        menuButton("RESET GAME") { confirmResetGame() }
        menuButton("CONTROLLER MAPPING") { showControllerMapping() }
        menuButton("PHONE CONTROLLERS") { showControllerPairing() }
        val crtLabel = when (scanlineStrength) { 0 -> "OFF"; in 1..35 -> "LIGHT"; in 36..70 -> "MEDIUM"; else -> "HEAVY" }
        crtMenuButton = menuButton("CRT SCANLINES: $crtLabel") { cycleCrtOptions() }
        menuButton("QUIT TO LIBRARY") {
            hideGameMenu()
            stopCore()
            finish()
        }
        panel.addView(content, LinearLayout.LayoutParams(
            minOf((560 * resources.displayMetrics.density).toInt(), (resources.displayMetrics.widthPixels - 48).coerceAtLeast(280)),
            -2
        ))
        return panel
    }

    /** Apply one consistent focusable button style across the player UI. */
    private fun disableSoundEffectsRecursively(view: View) {
        view.isSoundEffectsEnabled = false
        if (view is ViewGroup) for (index in 0 until view.childCount) disableSoundEffectsRecursively(view.getChildAt(index))
    }

    private fun styleButtonsRecursively(view: View) {
        if (view is Button) stylePlayerButton(view, view === startButton)
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) styleButtonsRecursively(view.getChildAt(index))
        }
    }

    private fun stylePlayerButton(button: Button, primary: Boolean = false) {
        val density = resources.displayMetrics.density
        fun shape(fill: Int, stroke: Int, strokeWidth: Int = 0) = GradientDrawable().apply {
            setColor(fill)
            cornerRadius = 9f * density
            if (strokeWidth > 0) setStroke((strokeWidth * density).toInt(), stroke)
        }
        val normalFill = if (primary) Color.rgb(20, 105, 101) else Color.rgb(27, 32, 43)
        val selector = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), shape(Color.rgb(38, 52, 61), Color.rgb(34, 199, 207), 2))
            addState(intArrayOf(android.R.attr.state_pressed), shape(Color.rgb(38, 48, 59), Color.rgb(34, 199, 207), 1))
            addState(intArrayOf(-android.R.attr.state_enabled), shape(Color.rgb(22, 26, 35), Color.TRANSPARENT))
            addState(intArrayOf(), shape(normalFill, Color.TRANSPARENT))
        }
        button.isSoundEffectsEnabled = false
        button.background = selector
        button.backgroundTintList = null
        button.stateListAnimator = null
        button.isAllCaps = false
        button.setTextColor(android.content.res.ColorStateList(
            arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf()),
            intArrayOf(Color.rgb(115, 125, 139), Color.rgb(235, 241, 247))
        ))
        button.textSize = if (primary) 16f else 13f
        button.minWidth = 0
        button.minimumWidth = 0
        button.minHeight = (42 * density).toInt()
        button.minimumHeight = (42 * density).toInt()
        button.setPadding((14 * density).toInt(), (8 * density).toInt(), (14 * density).toInt(), (8 * density).toInt())
    }

    private fun showGameMenu() {
        if (!coreStarted || menuVisible) return
        menuVisible = true
        gameMenu.visibility = View.VISIBLE
        gameMenu.bringToFront()
        gameMenu.scaleX = 0.94f
        gameMenu.scaleY = 0.94f
        gameMenu.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(180).start()
        ArcadeAudio.uiSound(true)
        menuDefaultButton.requestFocus()
    }

    private fun hideGameMenu() {
        if (!menuVisible) return
        menuVisible = false
        engine.nativeSetButton(0, 2, false)
        engine.nativeSetButton(0, 3, false)
        gameMenu.animate().alpha(0f).setDuration(140).withEndAction {
            gameMenu.visibility = View.GONE
            surface.requestFocus()
        }.start()
    }

    private fun showControllerMapping() {
        val actions = listOf(
            4 to "D-pad Up", 5 to "D-pad Down", 6 to "D-pad Left", 7 to "D-pad Right",
            8 to "A", 0 to "B", 9 to "X", 1 to "Y", 2 to "Select", 3 to "Start",
            10 to "L1", 11 to "R1", 12 to "L2", 13 to "R2", 14 to "L3", 15 to "R3"
        )
        val density = resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(8), dp(18), dp(8))
        }
        val scroll = android.widget.ScrollView(this).apply {
            isFillViewport = false
            addView(content)
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("CONTROLLER MAPPING")
            .setMessage("Choose MAP beside a control, then press the physical controller button.")
            .setView(scroll)
            .setNeutralButton("RESET DEFAULTS", null)
            .setNegativeButton("DONE", null)
            .create()
        fun populate() {
            content.removeAllViews()
            actions.forEach { (buttonId, label) ->
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, dp(5), 0, dp(5))
                }
                val current = TextView(this).apply {
                    text = "$label   •   ${KeyEvent.keyCodeToString(mappedKeyCode(buttonId)).removePrefix("KEYCODE_")}"
                    textSize = 13f
                    setTextColor(android.graphics.Color.WHITE)
                    isFocusable = false
                }
                row.addView(current, LinearLayout.LayoutParams(0, dp(46), 1f))
                val map = Button(this).apply {
                    text = "MAP"
                    isAllCaps = false
                    minHeight = dp(42)
                    setOnClickListener {
                        dialog.dismiss()
                        captureControllerKey(buttonId, label)
                    }
                }
                row.addView(map, LinearLayout.LayoutParams(dp(88), dp(44)))
                content.addView(row, LinearLayout.LayoutParams(-1, -2))
                val divider = View(this).apply {
                    setBackgroundColor(android.graphics.Color.rgb(45, 59, 77))
                }
                content.addView(divider, LinearLayout.LayoutParams(-1, dp(1)))
            }
        }
        populate()
        dialog.setOnShowListener {
            ArcadeUi.styleDialog(dialog)
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL)?.setOnClickListener {
                getSharedPreferences("controller", MODE_PRIVATE).edit().clear().apply()
                status.text = "Controller mapping reset to defaults."
                populate()
            }
        }
        dialog.show()
    }

    private fun mappedKeyCode(button: Int): Int {
        val defaults = mapOf(
            4 to KeyEvent.KEYCODE_DPAD_UP, 5 to KeyEvent.KEYCODE_DPAD_DOWN,
            6 to KeyEvent.KEYCODE_DPAD_LEFT, 7 to KeyEvent.KEYCODE_DPAD_RIGHT,
            8 to KeyEvent.KEYCODE_BUTTON_A, 0 to KeyEvent.KEYCODE_BUTTON_B,
            9 to KeyEvent.KEYCODE_BUTTON_X, 1 to KeyEvent.KEYCODE_BUTTON_Y,
            2 to KeyEvent.KEYCODE_BUTTON_SELECT, 3 to KeyEvent.KEYCODE_BUTTON_START,
            10 to KeyEvent.KEYCODE_BUTTON_L1, 11 to KeyEvent.KEYCODE_BUTTON_R1,
            12 to KeyEvent.KEYCODE_BUTTON_L2, 13 to KeyEvent.KEYCODE_BUTTON_R2,
            14 to KeyEvent.KEYCODE_BUTTON_THUMBL, 15 to KeyEvent.KEYCODE_BUTTON_THUMBR
        )
        return getSharedPreferences("controller", MODE_PRIVATE)
            .getInt("button_$button", defaults[button] ?: KeyEvent.KEYCODE_UNKNOWN)
    }

    private fun captureControllerKey(button: Int, label: String) {
        captureMappingFor = button
        // A separate Dialog window receives controller input before the Activity's
        // dispatchKeyEvent. Intercept at the dialog itself so D-pad focus navigation
        // cannot consume the button the player is trying to bind.
        val dialog = object : AlertDialog(this) {
            override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                if (captureMappingFor != null && event.action == KeyEvent.ACTION_DOWN &&
                    event.keyCode != KeyEvent.KEYCODE_BACK) {
                    finishControllerMapping(event.keyCode)
                    return true
                }
                return super.dispatchKeyEvent(event)
            }

            override fun dispatchGenericMotionEvent(event: android.view.MotionEvent): Boolean {
                if (captureMappingFor != null && event.action == android.view.MotionEvent.ACTION_MOVE &&
                    (event.isFromSource(android.view.InputDevice.SOURCE_JOYSTICK) ||
                     event.isFromSource(android.view.InputDevice.SOURCE_GAMEPAD))) {
                    val keyCode = when {
                        event.getAxisValue(android.view.MotionEvent.AXIS_HAT_Y) < -0.5f ||
                            event.getAxisValue(android.view.MotionEvent.AXIS_Y) < -0.7f -> KeyEvent.KEYCODE_DPAD_UP
                        event.getAxisValue(android.view.MotionEvent.AXIS_HAT_Y) > 0.5f ||
                            event.getAxisValue(android.view.MotionEvent.AXIS_Y) > 0.7f -> KeyEvent.KEYCODE_DPAD_DOWN
                        event.getAxisValue(android.view.MotionEvent.AXIS_HAT_X) < -0.5f ||
                            event.getAxisValue(android.view.MotionEvent.AXIS_X) < -0.7f -> KeyEvent.KEYCODE_DPAD_LEFT
                        event.getAxisValue(android.view.MotionEvent.AXIS_HAT_X) > 0.5f ||
                            event.getAxisValue(android.view.MotionEvent.AXIS_X) > 0.7f -> KeyEvent.KEYCODE_DPAD_RIGHT
                        else -> null
                    }
                    if (keyCode != null) {
                        finishControllerMapping(keyCode)
                        return true
                    }
                }
                return super.dispatchGenericMotionEvent(event)
            }
        }.apply {
            setTitle("Map $label")
            setMessage("Press the button or direction on the connected controller.")
            setButton(AlertDialog.BUTTON_NEGATIVE, "Cancel") { _, _ -> dismiss() }
        }
        mappingCaptureDialog = dialog
        dialog.setOnDismissListener {
            if (mappingCaptureDialog === dialog) {
                mappingCaptureDialog = null
                captureMappingFor = null
            }
        }
        dialog.setOnShowListener { ArcadeUi.styleDialog(dialog) }
        dialog.show()
    }

    private fun finishControllerMapping(keyCode: Int) {
        val button = captureMappingFor ?: return
        if (keyCode == KeyEvent.KEYCODE_BACK) return
        getSharedPreferences("controller", MODE_PRIVATE).edit()
            .putInt("button_$button", keyCode).apply()
        captureMappingFor = null
        mappingCaptureDialog?.dismiss()
        mappingCaptureDialog = null
        ArcadeAudio.uiSound(true)
        showControllerMapping()
    }

    private fun buttonId(code: Int): Int? {
        val ids = (0..15)
        return ids.firstOrNull { mappedKeyCode(it) == code }
    }

    override fun onGenericMotionEvent(event: android.view.MotionEvent): Boolean {
        if (coreStarted && event.action == android.view.MotionEvent.ACTION_MOVE &&
            (event.isFromSource(android.view.InputDevice.SOURCE_JOYSTICK) ||
             event.isFromSource(android.view.InputDevice.SOURCE_GAMEPAD))) {
            fun axis(axis: Int): Int {
                val raw = event.getAxisValue(axis)
                val dead = if (kotlin.math.abs(raw) < 0.15f) 0f else raw
                return (dead.coerceIn(-1f, 1f) * 32767f).toInt()
            }
            engine.nativeSetAnalog(0, 0, 0, axis(android.view.MotionEvent.AXIS_X))
            engine.nativeSetAnalog(0, 0, 1, axis(android.view.MotionEvent.AXIS_Y))
            engine.nativeSetAnalog(0, 1, 0, axis(android.view.MotionEvent.AXIS_Z))
            engine.nativeSetAnalog(0, 1, 1, axis(android.view.MotionEvent.AXIS_RZ))
            return true
        }
        return super.onGenericMotionEvent(event)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        // Give mapping capture first refusal: pause-menu D-pad navigation must not
        // swallow the very direction/button the user is trying to bind.
        if (captureMappingFor != null && event.action == KeyEvent.ACTION_DOWN &&
            event.keyCode != KeyEvent.KEYCODE_BACK) {
            finishControllerMapping(event.keyCode)
            return true
        }
        if ((!coreStarted || menuVisible) && event.keyCode in intArrayOf(KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT)) {
            if (event.action == KeyEvent.ACTION_DOWN) ArcadeUi.moveFocusSilently(window.decorView, event.keyCode)
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (!menuVisible && coreStarted && keyCode == KeyEvent.KEYCODE_BACK) {
            ArcadeAudio.backSound()
            showGameMenu()
            return true
        }
        if (menuVisible) {
            if (keyCode == KeyEvent.KEYCODE_BACK || keyCode == KeyEvent.KEYCODE_BUTTON_B ||
                keyCode == KeyEvent.KEYCODE_BUTTON_2 || keyCode == KeyEvent.KEYCODE_ESCAPE) {
                ArcadeAudio.backSound()
                hideGameMenu()
                return true
            }
            if (keyCode == KeyEvent.KEYCODE_BUTTON_A || keyCode == KeyEvent.KEYCODE_BUTTON_1 ||
                keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER) {
                val focused = gameMenu.findFocus() as? Button
                (focused?.takeIf { it.isEnabled } ?: menuDefaultButton).performClick()
                return true
            }
            return super.onKeyDown(keyCode, event)
        }
        if (!coreStarted && !coreStarting && (keyCode == KeyEvent.KEYCODE_BUTTON_A || keyCode == KeyEvent.KEYCODE_BUTTON_1 || keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER)) {
            val focused = currentFocus
            if (focused is Button && focused.isEnabled) {
                focused.performClick()
                return true
            }
            if (::startButton.isInitialized && startButton.isEnabled) {
                startButton.performClick()
                return true
            }
        }
        // Before gameplay, let Android move focus between the Play, core and settings controls.
        if (!coreStarted) return super.onKeyDown(keyCode, event)
        val id = buttonId(keyCode) ?: return super.onKeyDown(keyCode, event)
        if (id == 3) startHeld = true
        if (id == 2) selectHeld = true
        if (coreStarted && startHeld && selectHeld) {
            engine.nativeSetButton(0, 2, false)
            engine.nativeSetButton(0, 3, false)
            showGameMenu()
            return true
        }
        if (coreStarted) engine.nativeSetButton(0, id, true)
        return true
    }
    override fun onKeyUp(keyCode: Int, event: KeyEvent?): Boolean {
        if (menuVisible && (keyCode == KeyEvent.KEYCODE_BUTTON_A || keyCode == KeyEvent.KEYCODE_BUTTON_1 ||
            keyCode == KeyEvent.KEYCODE_BUTTON_B || keyCode == KeyEvent.KEYCODE_BUTTON_2 ||
            keyCode == KeyEvent.KEYCODE_DPAD_CENTER ||
            keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_ESCAPE)) return true
        if (!coreStarted) return super.onKeyUp(keyCode, event)
        val id = buttonId(keyCode) ?: return super.onKeyUp(keyCode, event)
        if (id == 3) startHeld = false
        if (id == 2) selectHeld = false
        if (coreStarted && !menuVisible) engine.nativeSetButton(0, id, false)
        return true
    }
    override fun onResume() {
        super.onResume()
        disableSoundEffectsRecursively(window.decorView)
        if (drasticLaunched) {
            cleanupDrasticRom()
            finish()
            return
        }
        ArcadeAudio.startMusic(this)
        startCoreIfReady()
    }

    private fun cleanupDrasticRom() {
        stagedRom?.delete()
        stagedRom = null
        stagedRomDirectory?.deleteRecursively()
        stagedRomDirectory = null
        drasticRomUri?.let { uri -> runCatching { contentResolver.delete(uri, null, null) } }
        drasticRomUri = null
        getSharedPreferences("drastic_handoff", MODE_PRIVATE).edit().clear().commit()
    }
    override fun onPause() {
        ArcadeAudio.fadeOut(700L)
        hideGameMenu()
        stopCore()
        super.onPause()
    }
    private fun cleanupStaleRomTempFiles() {
        // cacheDir is used for downloaded ROM staging; save data lives separately in filesDir/saves.
        cacheDir.listFiles()?.forEach { file ->
            if (file.name.startsWith("nas_arcade_") || file.name.endsWith(".part") ||
                file.name.endsWith(".rom.contents") || file.name.endsWith(".contents")) {
                runCatching { if (file.isDirectory) file.deleteRecursively() else file.delete() }
            }
        }
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.Q) {
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                .listFiles()?.filter { it.isFile && it.name.startsWith("NASArcade_") }
                ?.forEach { runCatching { it.delete() } }
        }
    }

    override fun onDestroy() {
        stopCore()
        // Keep DraStic's public Downloads handoff alive while its external app runs.
        if (!drasticLaunched) cleanupDrasticRom()
        else stagedRomDirectory?.deleteRecursively()
        io.shutdownNow()
        super.onDestroy()
    }

    companion object {
        /** Remove a DraStic handoff left behind if Android killed the launcher process. */
        fun cleanupInterruptedDrasticHandoff(context: android.content.Context) {
            val prefs = context.getSharedPreferences("drastic_handoff", android.content.Context.MODE_PRIVATE)
            if (!prefs.getBoolean("pending", false)) return
            val path = prefs.getString("path", null)
            val uri = prefs.getString("uri", null)
            if (!uri.isNullOrBlank()) {
                runCatching { context.contentResolver.delete(Uri.parse(uri), null, null) }
            }
            if (!path.isNullOrBlank()) runCatching { File(path).delete() }
            prefs.edit().clear().commit()
        }
    }
}
