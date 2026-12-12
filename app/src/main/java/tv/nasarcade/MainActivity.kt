package tv.nasarcade

import android.content.Intent
import android.os.Bundle
import android.view.KeyEvent
import android.widget.Button
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {
    private lateinit var adapter: GameAdapter
    private lateinit var status: TextView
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
        val list = findViewById<RecyclerView>(R.id.gameList)
        adapter = GameAdapter(emptyList()) { game ->
            startActivity(Intent(this, PlayerActivity::class.java).apply {
                putExtra("title", game.title)
                putExtra("romPath", game.remoteRomPath)
                putExtra("coreId", game.coreId)
                game.rommId?.let { putExtra("rommId", it) }
                game.rommFileName?.let { putExtra("rommFileName", it) }
            })
        }
        list.layoutManager = LinearLayoutManager(this, RecyclerView.HORIZONTAL, false)
        list.adapter = adapter
        findViewById<Button>(R.id.connectButton).setOnClickListener {
            SmbSettingsActivity.show(this) { scanLibrary() }
        }
        findViewById<Button>(R.id.settingsButton).setOnClickListener {
            SmbSettingsActivity.show(this)
        }
        findViewById<Button>(R.id.scanButton).setOnClickListener { scanLibrary() }
        findViewById<Button>(R.id.rommButton).setOnClickListener {
            RomMSettingsActivity.show(this) { scanLibrary() }
        }
        findViewById<Button>(R.id.controllerButton).setOnClickListener {
            startActivity(Intent(this, ControllerActivity::class.java))
        }
        status.text = "Connect SMB or RomM, then scan your local library."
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
                    val rommGames = runCatching { RomMRepository(this).scan() }
                        .onFailure { sourceErrors += "RomM: ${it.message ?: "connection failed"}" }
                        .getOrDefault(emptyList())
                        .mapNotNull { entry ->
                        RomScanner.fromRomM(entry)
                    }
                    games.addAll(rommGames)
                }
                runOnUiThread {
                    adapter.submit(games.distinctBy { it.remoteRomPath })
                    status.text = when {
                        games.isNotEmpty() && sourceErrors.isNotEmpty() ->
                            "${games.size} games found • " + sourceErrors.joinToString(" • ")
                        games.isNotEmpty() -> "${games.size} games found • local library sources"
                        sourceErrors.isNotEmpty() -> sourceErrors.joinToString("\n")
                        else -> "No ROMs found. Configure SMB or RomM and scan again."
                    }
                }
            } catch (e: Exception) {
                runOnUiThread { status.text = "Library scan failed: ${e.message ?: "check SMB or RomM settings"}" }
            }
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        // Let Android TV's normal focus navigation handle remote and gamepad input.
        return super.onKeyDown(keyCode, event)
    }

    override fun onDestroy() {
        io.shutdown()
        super.onDestroy()
    }
}
