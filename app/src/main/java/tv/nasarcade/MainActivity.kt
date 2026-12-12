package tv.nasarcade

import android.content.Intent
import android.os.Bundle
import android.widget.Button
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView

class MainActivity : AppCompatActivity() {
    private lateinit var adapter: GameAdapter
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        val status = findViewById<TextView>(R.id.status)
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
            status.text = "Configure your SMB server in the connection settings."
            SmbSettingsActivity.show(this)
        }
        findViewById<Button>(R.id.settingsButton).setOnClickListener {
            SmbSettingsActivity.show(this)
        }
        // Demo entries are placeholders until the remote library scanner is implemented.
        adapter.submit(listOf(
            Game("Example: Super Mario World", "SNES • Demo entry", "ROMs/SNES/example.sfc", "snes9x"),
            Game("Example: Sonic the Hedgehog", "Mega Drive • Demo entry", "ROMs/MegaDrive/example.md", "genesis_plus_gx")
        ))
    }
}
