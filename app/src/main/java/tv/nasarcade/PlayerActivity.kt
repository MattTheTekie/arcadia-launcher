package tv.nasarcade

import android.os.Bundle
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import java.io.File
import java.util.concurrent.Executors

/**
 * ROM staging proof-of-concept. A libretro host/core is not present yet,
 * so this Activity does not claim to emulate or execute the staged ROM.
 */
class PlayerActivity : AppCompatActivity() {
    private val io = Executors.newSingleThreadExecutor()
    private var stagedRom: File? = null
    private var stagedSave: File? = null
    private lateinit var smb: SmbRepository
    private var saveRemotePath: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val message = TextView(this).apply {
            textSize = 22f
            setPadding(40, 40, 40, 40)
            text = "Preparing game from NAS…"
        }
        setContentView(message)
        smb = SmbRepository(this)
        val romPath = intent.getStringExtra("romPath") ?: run { finish(); return }
        val title = intent.getStringExtra("title") ?: "Game"
        saveRemotePath = romPath.substringBeforeLast('/', "") + "/Saves/" +
            romPath.substringAfterLast('/') + ".srm"
        io.execute {
            try {
                val rom = File(cacheDir, "session_${System.currentTimeMillis()}.rom")
                stagedRom = smb.downloadToCache(romPath, rom)
                val save = File(cacheDir, "session_${System.currentTimeMillis()}.srm")
                stagedSave = try { smb.downloadToCache(saveRemotePath!!, save) }
                    catch (_: Exception) { null }
                runOnUiThread {
                    message.text = "$title\n\nROM staged temporarily.\n\nNo libretro runtime or emulator core is bundled yet; gameplay is not available in this build."
                }
            } catch (e: Exception) {
                runOnUiThread { message.text = "Could not load from SMB:\n${e.message}" }
            }
        }
    }

    override fun onDestroy() {
        stagedRom?.delete()
        stagedSave?.delete()
        io.shutdown()
        super.onDestroy()
    }
}
