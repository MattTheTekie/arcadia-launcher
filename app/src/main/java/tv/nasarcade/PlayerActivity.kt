package tv.nasarcade

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.view.KeyEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.app.AlertDialog
import android.widget.Button
import android.widget.LinearLayout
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
    private lateinit var status: TextView
    private lateinit var installButton: Button
    private lateinit var downloadButton: Button
    private var stagedRom: File? = null
    private var saveFile: File? = null
    private var saveRemotePath: String? = null
    private var coreFile: File? = null
    private var surfaceReady = false
    private var coreStarted = false
    private var romTitle = "Game"
    private var coreId = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        smb = SmbRepository(this)
        engine = LibretroEngine()
        romTitle = intent.getStringExtra("title") ?: "Game"
        coreId = intent.getStringExtra("coreId") ?: ""
        val romPath = intent.getStringExtra("romPath") ?: run { finish(); return }
        val baseName = romPath.substringAfterLast('/').substringBeforeLast('.')
        File(filesDir, "saves").mkdirs()
        File(filesDir, "system").mkdirs()
        File(filesDir, "cores").mkdirs()
        val romKey = MessageDigest.getInstance("SHA-256")
            .digest(romPath.toByteArray(Charsets.UTF_8))
            .take(8).joinToString("") { "%02x".format(it) }
        saveFile = File(filesDir, "saves/" + baseName + "_" + romKey + ".srm")
        coreFile = File(filesDir, "cores/" + coreId + ".so")
        if (coreId == "fceumm") {
            val bundledCore = File(applicationInfo.nativeLibraryDir, "libfceumm_libretro.so")
            if (bundledCore.isFile && !coreFile!!.exists()) bundledCore.copyTo(coreFile!!, overwrite = true)
        }
        saveRemotePath = romPath.substringBeforeLast('/', "") + "/Saves/" + baseName + ".srm"

        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        status = TextView(this).apply {
            text = "Preparing " + romTitle + " from NAS…"
            textSize = 18f
            setPadding(24, 12, 24, 12)
        }
        downloadButton = Button(this).apply {
            text = "Download libretro core"
            isEnabled = false
            setOnClickListener { chooseCoreDownload() }
        }
        installButton = Button(this).apply {
            text = "Import core file (.so)"
            isEnabled = false
            setOnClickListener { chooseCore() }
        }
        surface = SurfaceView(this).apply {
            holder.addCallback(this@PlayerActivity)
            isFocusable = true
            isFocusableInTouchMode = true
        }
        root.addView(status, LinearLayout.LayoutParams(-1, -2))
        root.addView(downloadButton, LinearLayout.LayoutParams(-1, -2))
        root.addView(installButton, LinearLayout.LayoutParams(-1, -2))
        root.addView(surface, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)

        io.execute {
            try {
                val rom = File(cacheDir, "nas_arcade_" + System.currentTimeMillis() + ".rom")
                smb.downloadToCache(romPath, rom)
                stagedRom = rom
                val remoteSave = smb.downloadToCacheIfExists(saveRemotePath!!, saveFile!!)
                if (remoteSave == null) saveFile!!.delete()
                runOnUiThread {
                    status.text = "ROM ready • " + romTitle
                    installButton.isEnabled = !coreFile!!.exists()
                    downloadButton.isEnabled = true
                    if (coreFile!!.exists()) startCoreIfReady()
                    else status.text = romTitle + " is staged. Download or import the " + coreId + " libretro core to start."
                }
            } catch (e: Exception) {
                runOnUiThread { status.text = "Could not load from SMB:\n" + e.message }
            }
        }
    }

    private fun chooseCoreDownload() {
        if (coreStarted) {
            status.text = "Stop the current game before changing its core."
            return
        }
        val choices = CoreDownloader.optionsFor(coreId)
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
                        runOnUiThread {
                            coreId = selected.id
                            coreFile = downloaded
                            status.text = selected.title + " installed. Starting " + romTitle + "…"
                            downloadButton.isEnabled = true
                            installButton.isEnabled = false
                            startCoreIfReady()
                        }
                    } catch (e: Exception) {
                        runOnUiThread {
                            status.text = "Core download failed: " + (e.message ?: "Unknown error")
                            downloadButton.isEnabled = true
                            installButton.isEnabled = true
                        }
                    }
                }
            }
            .setNegativeButton("Cancel", null)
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
        if (requestCode != REQUEST_CORE || resultCode != RESULT_OK) return
        val uri: Uri = data?.data ?: return
        io.execute {
            try {
                contentResolver.openInputStream(uri).use { input ->
                    requireNotNull(input) { "Could not read selected core." }
                    coreFile!!.outputStream().use { output -> input.copyTo(output) }
                }
                runOnUiThread {
                    installButton.isEnabled = false
                    status.text = "Core installed. Starting " + romTitle + "…"
                    startCoreIfReady()
                }
            } catch (e: Exception) {
                runOnUiThread { status.text = "Core install failed: " + e.message }
            }
        }
    }

    override fun surfaceCreated(holder: SurfaceHolder) { surfaceReady = true; startCoreIfReady() }
    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit
    override fun surfaceDestroyed(holder: SurfaceHolder) { surfaceReady = false; stopCore() }

    private fun startCoreIfReady() {
        if (!surfaceReady || coreStarted || stagedRom == null || coreFile?.exists() != true) return
        try {
            val error = engine.nativeStart(
                coreFile!!.absolutePath, stagedRom!!.absolutePath, saveFile!!.absolutePath,
                surface.holder.surface, File(filesDir, "system").absolutePath,
                File(filesDir, "saves").absolutePath
            )
            if (error != null) { status.text = "Could not start core: " + error; return }
            coreStarted = true
            running.set(true)
            downloadButton.isEnabled = false
            installButton.isEnabled = false
            status.text = romTitle + " • Running"
            Thread({
                var next = SystemClock.elapsedRealtime()
                val frameIntervalMs = engine.nativeFrameIntervalMillis().coerceIn(5L, 100L)
                while (running.get()) {
                    engine.nativeRunFrame()
                    next += frameIntervalMs
                    val wait = next - SystemClock.elapsedRealtime()
                    if (wait > 0) SystemClock.sleep(wait)
                    else if (wait < -250L) next = SystemClock.elapsedRealtime()
                }
            }, "NAS-Arcade-Emulation").start()
            surface.requestFocus()
        } catch (e: Exception) { status.text = "Core startup failed: " + e.message }
    }

    private fun stopCore() {
        if (!coreStarted) return
        running.set(false)
        try { engine.nativeStop(saveFile!!.absolutePath) } catch (_: Exception) { }
        coreStarted = false
        if (!isFinishing && ::downloadButton.isInitialized) {
            downloadButton.isEnabled = stagedRom != null
            installButton.isEnabled = coreFile?.exists() != true
        }
        io.execute {
            try {
                val save = saveFile
                val remote = saveRemotePath
                if (save != null && remote != null && save.exists()) {
                    smb.ensureRemoteDirectories(remote.substringBeforeLast('/', ""))
                    smb.uploadFromCache(save, remote)
                }
            } catch (e: Exception) {
                runOnUiThread { status.text = "Game stopped; save sync failed: " + e.message }
            }
        }
    }

    private fun buttonId(code: Int): Int? = when (code) {
        KeyEvent.KEYCODE_DPAD_UP -> 4
        KeyEvent.KEYCODE_DPAD_DOWN -> 5
        KeyEvent.KEYCODE_DPAD_LEFT -> 6
        KeyEvent.KEYCODE_DPAD_RIGHT -> 7
        KeyEvent.KEYCODE_BUTTON_A -> 8
        KeyEvent.KEYCODE_BUTTON_B -> 0
        KeyEvent.KEYCODE_BUTTON_X -> 9
        KeyEvent.KEYCODE_BUTTON_Y -> 1
        KeyEvent.KEYCODE_BUTTON_SELECT -> 2
        KeyEvent.KEYCODE_BUTTON_START -> 3
        KeyEvent.KEYCODE_BUTTON_L1 -> 10
        KeyEvent.KEYCODE_BUTTON_R1 -> 11
        KeyEvent.KEYCODE_BUTTON_L2 -> 12
        KeyEvent.KEYCODE_BUTTON_R2 -> 13
        else -> null
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        val id = buttonId(keyCode) ?: return super.onKeyDown(keyCode, event)
        if (coreStarted) engine.nativeSetButton(id, true)
        return true
    }
    override fun onKeyUp(keyCode: Int, event: KeyEvent?): Boolean {
        val id = buttonId(keyCode) ?: return super.onKeyUp(keyCode, event)
        if (coreStarted) engine.nativeSetButton(id, false)
        return true
    }
    override fun onResume() { super.onResume(); startCoreIfReady() }
    override fun onPause() { stopCore(); super.onPause() }
    override fun onDestroy() { stopCore(); stagedRom?.delete(); io.shutdown(); super.onDestroy() }

    companion object { private const val REQUEST_CORE = 4102 }
}
