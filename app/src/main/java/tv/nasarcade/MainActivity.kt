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
        setContentView(R.layout.activity_main)
        status = findViewById(R.id.status)
        val list = findViewById<RecyclerView>(R.id.gameList)
        adapter = GameAdapter(emptyList()) { game ->
            startActivity(Intent(this, PlayerActivity::class.java).apply {
                putExtra("title", game.title)
                putExtra("romPath", game.remoteRomPath)
                putExtra("coreId", game.coreId)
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
        status.text = "Connect your NAS, then scan the ROMs folder."
    }

    private fun scanLibrary() {
        status.text = "Scanning SMB share…"
        io.execute {
            try {
                val games = LibraryRepository(this).scan()
                runOnUiThread {
                    adapter.submit(games)
                    status.text = if (games.isEmpty())
                        "No supported ROM files found in the configured ROM folder or its subfolders."
                    else "${games.size} games found • SMB library"
                }
            } catch (e: Exception) {
                runOnUiThread { status.text = "SMB scan failed: ${e.message ?: "check connection settings"}" }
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
