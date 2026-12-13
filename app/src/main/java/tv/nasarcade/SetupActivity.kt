package tv.nasarcade

import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import java.util.concurrent.Executors

/** Dedicated, controller-friendly hub for library and device configuration. */
class SetupActivity : AppCompatActivity() {
    private val io = Executors.newSingleThreadExecutor()
    private lateinit var status: TextView
    private lateinit var refreshButton: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val host = FrameLayout(this)
        host.addView(RetroParticleView(this), FrameLayout.LayoutParams(-1, -1))
        host.addView(View(this).apply { setBackgroundColor(Color.argb(218, 6, 10, 19)) },
            FrameLayout.LayoutParams(-1, -1))
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(30, 22, 30, 22)
        }
        val title = TextView(this).apply {
            text = "SETUP"
            textSize = 26f
            typeface = Typeface.create("monospace", Typeface.BOLD)
            setTextColor(Color.rgb(80, 232, 211))
        }
        root.addView(title, LinearLayout.LayoutParams(-1, -2))
        root.addView(TextView(this).apply {
            text = "Configure your game sources, controller and library."
            textSize = 13f
            setTextColor(Color.rgb(180, 195, 210))
            setPadding(0, 8, 0, 18)
        }, LinearLayout.LayoutParams(-1, -2))
        status = TextView(this).apply {
            text = "Choose a setup option."
            textSize = 12f
            setTextColor(Color.rgb(140, 164, 182))
            setPadding(0, 0, 0, 14)
        }
        root.addView(status)
        fun action(label: String, click: () -> Unit): Button {
            val button = Button(this).apply {
                text = label
                isAllCaps = false
                textSize = 14f
                gravity = Gravity.CENTER_VERTICAL
                setTextColor(Color.rgb(238, 245, 250))
                background = GradientDrawable().apply {
                    setColor(Color.rgb(20, 31, 47))
                    cornerRadius = 12f * resources.displayMetrics.density
                    setStroke((resources.displayMetrics.density).toInt().coerceAtLeast(1), Color.rgb(48, 75, 92))
                }
                isFocusable = true
                isFocusableInTouchMode = true
                minHeight = (54 * resources.displayMetrics.density).toInt()
                setPadding(20, 8, 20, 8)
                setOnClickListener { ArcadeAudio.confirmSound(); click() }
            }
            root.addView(button, LinearLayout.LayoutParams(-1, 56).apply { bottomMargin = 9 })
            return button
        }
        refreshButton = action("REFRESH GAME LIBRARY") { refreshLibrary() }
        action("CONTROLLER SETTINGS") {
            startActivity(Intent(this, ControllerActivity::class.java))
        }
        action("SMB NETWORK SHARE") {
            SmbSettingsActivity.show(this) { status.text = "SMB settings saved. Refresh the library to rescan." }
        }
        action("ROMM GAME SERVER") {
            RomMSettingsActivity.show(this) { status.text = "RomM settings saved. Refresh the library to rescan." }
        }
        action("BACK TO LIBRARY") { finish() }
        val scroll = android.widget.ScrollView(this).apply {
            isFillViewport = true
            addView(root, android.view.ViewGroup.LayoutParams(-1, -2))
            descendantFocusability = android.view.ViewGroup.FOCUS_AFTER_DESCENDANTS
        }
        host.addView(scroll, FrameLayout.LayoutParams(-1, -1))
        setContentView(host)
        refreshButton.requestFocus()
    }

    private fun refreshLibrary() {
        refreshButton.isEnabled = false
        status.text = "Scanning configured libraries…"
        io.execute {
            val errors = mutableListOf<String>()
            val prefs = getSharedPreferences("smb", MODE_PRIVATE)
            val smbConfigured = !prefs.getString("host", "").isNullOrBlank() &&
                !prefs.getString("share", "").isNullOrBlank()
            if (smbConfigured) {
                runCatching { LibraryRepository(this).scan() }
                    .onSuccess { GameDatabase(this).replaceSource("smb", it) }
                    .onFailure { errors += "SMB: ${it.message ?: "connection error"}" }
            }
            val rommConfigured = runCatching { RomMRepository(this).configured() }.getOrDefault(false)
            if (rommConfigured) {
                runCatching { RomMRepository(this).scan().mapNotNull { RomScanner.fromRomM(it) } }
                    .onSuccess { GameDatabase(this).replaceSource("romm", it) }
                    .onFailure { errors += "RomM: ${it.message ?: "connection error"}" }
            }
            runOnUiThread {
                refreshButton.isEnabled = true
                val count = runCatching { GameDatabase(this).allGames().size }.getOrDefault(0)
                status.text = when {
                    errors.isNotEmpty() -> errors.joinToString(" • ")
                    count > 0 -> "Library refreshed • $count games indexed."
                    else -> "No games found. Configure SMB or RomM, then refresh."
                }
            }
        }
    }

    override fun onUserLeaveHint() {
        ArcadeAudio.stopMusic()
        super.onUserLeaveHint()
    }

    override fun onDestroy() {
        io.shutdownNow()
        super.onDestroy()
    }
}
