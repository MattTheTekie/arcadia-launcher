package tv.nasarcade

import android.content.Intent
import androidx.core.content.FileProvider
import android.net.Uri
import android.os.Bundle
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
    private lateinit var installButton: Button
    private lateinit var startButton: Button
    private lateinit var downloadButton: Button
    private lateinit var changeCoreButton: Button
    private lateinit var saveStateButton: Button
    private lateinit var loadStateButton: Button
    private lateinit var crtButton: Button
    private lateinit var controllerButton: Button
    private lateinit var biosButton: Button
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
    private var stagedRom: File? = null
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
    private var rommId: Long? = null
    private var rommFileName: String? = null
    private var romKey = ""
    private var rommSyncNotice: String? = null
    private var scanlineStrength = 0
    private var controllerServer: LocalControllerServer? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        smb = SmbRepository(this)
        engine = LibretroEngine()
        romTitle = intent.getStringExtra("title") ?: "Game"
        systemName = intent.getStringExtra("system") ?: ""
        coreId = intent.getStringExtra("coreId") ?: ""
        scanlineStrength = getSharedPreferences("video", MODE_PRIVATE)
            .getInt("crt_scanlines", 0).coerceIn(0, 100)
        val romPath = intent.getStringExtra("romPath") ?: run { finish(); return }
        rommId = intent.getLongExtra("rommId", -1L).takeIf { it > 0L }
        rommFileName = intent.getStringExtra("rommFileName")
        val baseName = (rommFileName ?: romPath.substringAfterLast('/')).substringBeforeLast('.')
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
        saveRemotePath = if (rommId == null) romPath.substringBeforeLast('/', "") + "/Saves/" + baseName + ".srm" else null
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
        installButton = Button(this).apply {
            text = "IMPORT CORE"
            isEnabled = false
            setOnClickListener { ArcadeAudio.uiSound(true)
chooseCore() }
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
        crtButton = Button(this).apply {
            text = "CRT Scanlines: " + when (scanlineStrength) {
                0 -> "Off"; in 1..35 -> "Light"; in 36..70 -> "Medium"; else -> "Heavy"
            }
            setOnClickListener {
                ArcadeAudio.uiSound(true)
val labels = arrayOf("Off", "Light", "Medium", "Heavy")
                val values = intArrayOf(0, 25, 55, 85)
                val selected = values.indexOf(scanlineStrength).coerceAtLeast(0)
                AlertDialog.Builder(this@PlayerActivity).setTitle("CRT DISPLAY")
                    .setMessage("Choose the strength of the retro CRT scanline effect.")
                    .setSingleChoiceItems(labels, selected) { dialog, which ->
                        scanlineStrength = values[which]
                        getSharedPreferences("video", MODE_PRIVATE).edit()
                            .putInt("crt_scanlines", scanlineStrength).apply()
                        engine.nativeSetCrtScanlines(scanlineStrength)
                        text = "CRT DISPLAY  ·  " + labels[which]
                        dialog.dismiss()
                    }.setNegativeButton("CLOSE", null).create().also { dialog ->
                        dialog.setOnShowListener { ArcadeUi.styleDialog(dialog) }
                        dialog.show()
                    }
            }
        }
        controllerButton = Button(this).apply {
            text = "Pair Phone Controllers"
            setOnClickListener { ArcadeAudio.uiSound(true)
showControllerPairing() }
        }
        biosButton = Button(this).apply {
            text = "Import BIOS / Firmware"
            setOnClickListener {
                ArcadeAudio.uiSound(true)
val pick = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "*/*"
                    putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                }
                startActivityForResult(pick, REQUEST_BIOS)
            }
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
        installButton.text = "IMPORT CORE"
        saveStateButton.text = "SAVE STATE"
        loadStateButton.text = "LOAD STATE"
        crtButton.text = "CRT DISPLAY"
        controllerButton.text = "PHONE CONTROLLERS"
        biosButton.text = "IMPORT BIOS / FIRMWARE"
        sectionLabel("GAME CORE", "Install or import a core compatible with this console.")
        optionRow(downloadButton, installButton)
        sectionLabel("SAVE DATA", "Manage save states while a game is running.")
        optionRow(saveStateButton, loadStateButton)
        sectionLabel("DISPLAY & CONTROLLERS", "Tune the picture and connect another controller.")
        optionRow(crtButton, controllerButton)
        optionRow(biosButton)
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
        refreshCoreControls()
        setContentView(playerFrame)
        window.decorView.systemUiVisibility = (android.view.View.SYSTEM_UI_FLAG_FULLSCREEN or android.view.View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or android.view.View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY)

        io.execute {
            try {
                val rom = File(cacheDir, "nas_arcade_" + System.currentTimeMillis() + ".rom")
                val id = rommId
                var playableRom = rom
                if (id != null) {
                    val fileName = requireNotNull(rommFileName)
                    playableRom = RomMRepository(this).download(RomMEntry(id, romTitle, "", fileName), rom)
                } else {
                    smb.downloadToCache(romPath, rom)
                    val remoteSave = smb.downloadToCacheIfExists(saveRemotePath!!, saveFile!!)
                    if (remoteSave == null) saveFile!!.delete()
                }
                val rommSyncMessage = if (id != null && coreFile?.exists() == true) runCatching {
                    RomMSaveSync(this).sync(
                        RomMEntry(id, romTitle, "", requireNotNull(rommFileName)),
                        coreId, rommLocalSaveFiles()
                    )
                }.fold({ it }, { "RomM save sync unavailable: " + (it.message ?: "permission or server error") }) else null
                rommSyncNotice = rommSyncMessage?.takeIf { it.startsWith("RomM save sync unavailable:") }
                if (coreId == "drastic") {
                    val folder = File(filesDir, "drastic").apply { mkdirs() }
                    val safeName = (rommFileName ?: romPath.substringAfterLast('/'))
                        .substringAfterLast('/').substringAfterLast('\\')
                    val persistentRom = File(folder, safeName.ifBlank { "game.nds" })
                    if (playableRom.canonicalPath != persistentRom.canonicalPath) {
                        playableRom.copyTo(persistentRom, overwrite = true)
                    }
                    playableRom = persistentRom
                }
                stagedRom = playableRom
                stagedRomDirectory = playableRom.parentFile?.takeIf { it.name == rom.name + ".contents" }
                runOnUiThread {
                    status.text = "ROM ready • " + romTitle + (rommSyncMessage?.let { "\n" + it } ?: "")
                    installButton.isEnabled = coreId != "drastic" && !coreFile!!.exists()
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

    /** Launch the separately installed DraStic DS emulator with the staged ROM. */
    private fun launchDrastic() {
        val rom = stagedRom
        if (rom == null || !rom.isFile) {
            status.text = "Nintendo DS game is not ready yet."
            return
        }
        try {
            val uri = FileProvider.getUriForFile(
                this, packageName + ".files", rom
            )
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setClassName("com.dsemu.drastic", "com.dsemu.drastic.DraSticActivity")
                data = uri
                putExtra("GAMEPATH", rom.absolutePath)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            ArcadeAudio.fadeOut(850L)
            startActivity(intent)
            startRequested = false
            refreshStartButton()
            status.text = "Opening " + romTitle + " in DraStic…"
        } catch (_: android.content.ActivityNotFoundException) {
            ArcadeAudio.startMusic(this)
            startRequested = false
            refreshStartButton()
            status.text = "DraStic is not installed. Install the DraStic Nintendo DS emulator, then press PLAY GAME again."
        } catch (e: Exception) {
            ArcadeAudio.startMusic(this)
            startRequested = false
            refreshStartButton()
            status.text = "Could not open DraStic: " + (e.message ?: "launch failed")
        }
    }

    private fun refreshCoreControls() {
        if (!::downloadButton.isInitialized) return
        val external = coreId == "drastic"
        downloadButton.text = if (external) "DRASTIC SELECTED" else if (coreFile?.isFile == true) "REINSTALL CORE" else "DOWNLOAD CORE"
        downloadButton.isEnabled = stagedRom?.isFile == true && !external && !coreStarting && !coreStarted
        installButton.isEnabled = stagedRom?.isFile == true && !external && !coreStarted
        changeCoreButton.isEnabled = !coreStarted && !coreStarting
    }

    private fun chooseCoreSelection() {
        if (coreStarted || coreStarting) {
            status.text = "Stop the game before changing its emulator."
            return
        }
        val choices = CoreDownloader.optionsForSystem(this, systemName, coreId)
        if (choices.isEmpty()) {
            status.text = "No downloadable core is currently configured for $systemName. You can import a compatible core file."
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
            status.text = "No downloadable core is configured for $systemName. Use IMPORT CORE to add a compatible .so file."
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
                installButton.isEnabled = false
                io.execute {
                    try {
                        val downloaded = CoreDownloader.download(this, selected)
                        coreId = selected.id
                        coreFile = downloaded
                        getSharedPreferences("game_cores", MODE_PRIVATE).edit().putString(romKey, coreId).apply()
                        val rommStateSync = if (rommId != null) runCatching {
                            RomMSaveSync(this).sync(
                                RomMEntry(rommId!!, romTitle, "", requireNotNull(rommFileName)),
                                coreId, rommLocalSaveFiles()
                            )
                        }.fold({ it }, { "RomM save sync failed: " + (it.message ?: "unknown error") }) else null
                        rommSyncNotice = rommStateSync?.takeIf { it.startsWith("RomM save sync failed:") }
                        runOnUiThread {
                            status.text = when {
                                rommStateSync != null -> selected.title + " installed; " + rommStateSync
                                else -> selected.title + " installed. Starting " + romTitle + "…"
                            }
                            downloadButton.isEnabled = true
                            installButton.isEnabled = false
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

    private fun chooseCore() {
        if (coreStarted) {
            status.text = "Stop the current game before replacing its core."
            return
        }
        val pick = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/octet-stream"
        }
        startActivityForResult(pick, REQUEST_CORE)
    }

    @Deprecated("Legacy result API retained for Android 7.1 compatibility.")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) return
        if (requestCode == REQUEST_BIOS) {
            val uris = mutableListOf<Uri>()
            data?.clipData?.let { clip -> for (i in 0 until clip.itemCount) uris += clip.getItemAt(i).uri }
            data?.data?.let { if (uris.isEmpty()) uris += it }
            if (uris.isEmpty()) return
            status.text = "Importing BIOS / firmware…"
            io.execute {
                var imported = 0
                val failures = mutableListOf<String>()
                uris.distinct().forEach { uri ->
                    runCatching {
                        val name = contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                            ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
                            ?: uri.lastPathSegment?.substringAfterLast(':')
                            ?: throw IllegalArgumentException("Selected file has no name.")
                        val safeName = name.substringAfterLast('/').substringAfterLast('\\')
                        require(safeName.isNotBlank() && safeName != "." && safeName != "..") { "Invalid BIOS filename." }
                        val folder = File(filesDir, "system").apply { mkdirs() }
                        val target = File(folder, safeName)
                        val temporary = File(folder, safeName + ".part")
                        contentResolver.openInputStream(uri).use { input ->
                            requireNotNull(input) { "Cannot read $safeName." }
                            temporary.outputStream().use { output -> input.copyTo(output) }
                        }
                        val backup = File(folder, safeName + ".previous")
                        backup.delete()
                        val hadPrevious = target.exists()
                        if (hadPrevious && !target.renameTo(backup)) throw IllegalStateException("Cannot preserve existing $safeName.")
                        if (!temporary.renameTo(target)) {
                            if (hadPrevious) backup.renameTo(target)
                            throw IllegalStateException("Cannot install $safeName.")
                        }
                        backup.delete()
                        imported++
                    }.onFailure { failures += it.message ?: "Import failed" }
                }
                runOnUiThread {
                    status.text = if (failures.isEmpty()) "$imported BIOS / firmware file(s) imported."
                    else "$imported imported; " + failures.joinToString("; ")
                }
            }
            return
        }
        if (requestCode != REQUEST_CORE) return
        val uri: Uri = data?.data ?: return
        io.execute {
            try {
                contentResolver.openInputStream(uri).use { input ->
                    requireNotNull(input) { "Could not read selected core." }
                    coreFile!!.outputStream().use { output -> input.copyTo(output) }
                }
                val rommSyncMessage = if (rommId != null) runCatching {
                    RomMSaveSync(this).sync(
                        RomMEntry(rommId!!, romTitle, "", requireNotNull(rommFileName)),
                        coreId, rommLocalSaveFiles()
                    )
                }.fold({ it }, { "RomM save sync failed: " + (it.message ?: "unknown error") }) else null
                rommSyncNotice = rommSyncMessage?.takeIf { it.startsWith("RomM save sync failed:") }
                getSharedPreferences("game_cores", MODE_PRIVATE).edit().putString(romKey, coreId).apply()
                runOnUiThread {
                    refreshCoreControls()
                    status.text = if (startRequested) "Core installed. Starting " + romTitle + "…"
                        else "Core installed. Press Start Game when ready. " + (rommSyncMessage ?: "")
                    refreshStartButton()
                    if (startRequested) startCoreIfReady()
                }
            } catch (e: Exception) {
                runOnUiThread { status.text = "Core install failed: " + e.message }
            }
        }
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        surfaceReady = true
        refreshStartButton()
        startCoreIfReady()
    }
    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit
    override fun surfaceDestroyed(holder: SurfaceHolder) { surfaceReady = false; stopCore() }

    private fun refreshStartButton() {
        if (!::startButton.isInitialized) return
        startButton.text = if (coreId == "drastic") "▶  PLAY IN DRASTIC" else "▶  PLAY GAME"
        startButton.isEnabled = stagedRom?.isFile == true &&
            !coreStarted && !coreStarting && !startRequested
        if (::changeCoreButton.isInitialized) refreshCoreControls()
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
        installButton.isEnabled = false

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
                installButton.isEnabled = false
                status.text = romTitle + " • Running" + (rommSyncNotice?.let { "\n" + it } ?: "")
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
                if (rommId == null && remote != null) {
                    smb.ensureRemoteDirectories(remote.substringBeforeLast('/', ""))
                    if (save != null && save.exists()) smb.uploadFromCache(save, remote)
                } else if (rommId != null) {
                    val message = RomMSaveSync(this).sync(
                        RomMEntry(rommId!!, romTitle, "", requireNotNull(rommFileName)),
                        coreId, rommLocalSaveFiles()
                    )
                    runOnUiThread { status.text = "Game stopped • " + message }
                }
            } catch (e: Exception) {
                runOnUiThread { status.text = "Game stopped; save sync failed: " + e.message }
            }
        }
    }

    private fun rommLocalSaveFiles(): List<RomMSaveSync.LocalSave> {
        val files = mutableListOf<RomMSaveSync.LocalSave>()
        // RomM's device-sync negotiate API handles save files. Its snapshot
        // state-bank API is separate and is not wired into this frontend yet.
        saveFile?.let { files += RomMSaveSync.LocalSave("autosave", it) }
        return files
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
            val nasAvailable = rommId == null && stateRemotePath(slot) != null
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
        if (rommId != null) {
            if (file.exists()) applyState(file, slot)
            else status.text = "No local state in slot $slot. RomM snapshot state sync is not available yet."
        } else if (remote != null) {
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

    private fun showCrtOptions() {
        val labels = arrayOf("Off", "Light", "Medium", "Heavy")
        val values = intArrayOf(0, 25, 55, 85)
        val selected = values.indexOf(scanlineStrength).coerceAtLeast(0)
        val dialog = AlertDialog.Builder(this).setTitle("CRT DISPLAY")
            .setMessage("Choose the strength of the retro scanline effect.")
            .setSingleChoiceItems(labels, selected) { dialog, which ->
                scanlineStrength = values[which]
                getSharedPreferences("video", MODE_PRIVATE).edit()
                    .putInt("crt_scanlines", scanlineStrength).apply()
                engine.nativeSetCrtScanlines(scanlineStrength)
                dialog.dismiss()
            }.setNegativeButton("CLOSE", null).create()
        dialog.setOnShowListener { ArcadeUi.styleDialog(dialog) }
        dialog.show()
    }

    private fun showControllerPairing() {
        if (!coreStarted) {
            status.text = "Start the game before pairing extra controllers."
            return
        }
        try {
            if (controllerServer == null) {
                controllerServer = LocalControllerServer(
                    onButton = { port, button, down ->
                        if (coreStarted) engine.nativeSetButton(port, button, down)
                    },
                    onAnalog = { port, stick, axis, value ->
                        if (coreStarted) engine.nativeSetAnalog(port, stick, axis, value)
                    }
                ).also { it.start() }
            }
            val server = controllerServer!!
            val dialog = AlertDialog.Builder(this).setTitle("PHONE CONTROLLERS")
                .setMessage("Connect a phone running NAS Arcade to this same Wi-Fi network.\n\nTV ADDRESS: ${server.address}\nPORT: ${server.port}\nPAIRING PIN: ${server.pin}\n\nUp to three extra controllers can join. No cloud relay or video streaming is used.")
                .setPositiveButton("DONE", null).create()
            dialog.setOnShowListener { ArcadeUi.styleDialog(dialog) }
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
        menuButton("CRT SCANLINES") { showCrtOptions() }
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
        val actions = linkedMapOf(
            4 to "D-pad Up", 5 to "D-pad Down", 6 to "D-pad Left", 7 to "D-pad Right",
            8 to "A", 0 to "B", 9 to "X", 1 to "Y", 2 to "Select", 3 to "Start",
            10 to "L1", 11 to "R1", 12 to "L2", 13 to "R2", 14 to "L3", 15 to "R3"
        )
        val labels = actions.map { (id, label) ->
            val code = mappedKeyCode(id)
            "$label  •  ${KeyEvent.keyCodeToString(code).removePrefix("KEYCODE_")}"
        }.toTypedArray()
        val dialog = AlertDialog.Builder(this).setTitle("CONTROLLER MAPPING")
            .setMessage("Select a control to assign a different controller button.")
            .setItems(labels) { _, index -> captureControllerKey(actions.keys.elementAt(index), actions.values.elementAt(index)) }
            .setNeutralButton("RESET DEFAULTS") { _, _ ->
                getSharedPreferences("controller", MODE_PRIVATE).edit().clear().apply()
                status.text = "Controller mapping reset to defaults."
            }
            .setNegativeButton("DONE", null).create()
        dialog.setOnShowListener { ArcadeUi.styleDialog(dialog) }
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
        val dialog = AlertDialog.Builder(this)
            .setTitle("Map $label")
            .setMessage("Press the button or direction on the connected controller.")
            .setNegativeButton("Cancel", null)
            .create()
        dialog.setOnKeyListener { _, keyCode, event ->
            if (event.action == KeyEvent.ACTION_DOWN && keyCode != KeyEvent.KEYCODE_BACK) {
                getSharedPreferences("controller", MODE_PRIVATE).edit()
                    .putInt("button_$button", keyCode).apply()
                dialog.dismiss()
                ArcadeAudio.uiSound(true)
                showControllerMapping()
                true
            } else false
        }
        dialog.setOnShowListener { ArcadeUi.styleDialog(dialog) }
        dialog.show()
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
        ArcadeAudio.startMusic(this)
        startCoreIfReady()
    }
    override fun onPause() {
        ArcadeAudio.fadeOut(500L)
        hideGameMenu()
        stopCore()
        super.onPause()
    }
    override fun onDestroy() {
        stopCore()
        if (coreId != "drastic") stagedRom?.delete()
        stagedRomDirectory?.deleteRecursively()
        io.shutdown()
        super.onDestroy()
    }

    companion object { private const val REQUEST_CORE = 4102; private const val REQUEST_BIOS = 4103 }
}
