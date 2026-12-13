package tv.nasarcade

import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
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
    private lateinit var setupScroll: android.widget.ScrollView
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
        val host = FrameLayout(this)
        host.addView(RetroParticleView(this), FrameLayout.LayoutParams(-1, -1))
        host.addView(View(this).apply { setBackgroundColor(Color.argb(218, 6, 10, 19)) },
            FrameLayout.LayoutParams(-1, -1))
        val setupActions = mutableListOf<Button>()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val density = resources.displayMetrics.density
            setPadding((30 * density).toInt(), (22 * density).toInt(),
                (30 * density).toInt(), (22 * density).toInt())
            gravity = Gravity.CENTER_HORIZONTAL
            descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
        }
        val title = TextView(this).apply {
            text = "SETUP"
            textSize = 26f
            typeface = Typeface.create("monospace", Typeface.BOLD)
            setTextColor(Color.rgb(63, 232, 211))
            letterSpacing = 0.12f
            gravity = Gravity.CENTER
        }
        root.addView(title, LinearLayout.LayoutParams(-1, -2))
        root.addView(TextView(this).apply {
            text = "Configure your game sources, controller and library."
            textSize = 13f
            setTextColor(Color.rgb(180, 195, 210))
            setPadding(0, 8, 0, 18)
            gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(-1, -2))
        status = TextView(this).apply {
            text = "Choose a setup option."
            textSize = 12f
            setTextColor(Color.rgb(140, 164, 182))
            setPadding(16, 12, 16, 12)
            background = GradientDrawable().apply {
                setColor(Color.rgb(14, 24, 38))
                cornerRadius = 10f * resources.displayMetrics.density
                setStroke((resources.displayMetrics.density).toInt().coerceAtLeast(1), Color.rgb(38, 65, 81))
            }
        }
        root.addView(status)
        fun action(label: String, click: () -> Unit): Button {
            val density = resources.displayMetrics.density
            fun panel(fill: Int, stroke: Int, strokeWidth: Int) = GradientDrawable().apply {
                setColor(fill)
                cornerRadius = 12f * density
                setStroke((strokeWidth * density).toInt().coerceAtLeast(1), stroke)
            }
            val button = Button(this).apply {
                text = label
                isAllCaps = false
                textSize = 14f
                gravity = Gravity.CENTER_VERTICAL
                setTextColor(Color.rgb(238, 245, 250))
                background = android.graphics.drawable.StateListDrawable().apply {
                    addState(intArrayOf(android.R.attr.state_focused),
                        panel(Color.rgb(36, 62, 75), Color.rgb(71, 220, 205), 3))
                    addState(intArrayOf(android.R.attr.state_pressed),
                        panel(Color.rgb(45, 75, 84), Color.rgb(71, 220, 205), 2))
                    addState(intArrayOf(),
                        panel(Color.rgb(20, 31, 47), Color.rgb(48, 75, 92), 1))
                }
                isFocusable = true
                isFocusableInTouchMode = true
                isSoundEffectsEnabled = false
                minHeight = (60 * density).toInt()
                setPadding((20 * density).toInt(), (8 * density).toInt(),
                    (20 * density).toInt(), (8 * density).toInt())
                contentDescription = label
                setOnClickListener { ArcadeAudio.confirmSound(); click() }
                setOnFocusChangeListener { view, focused ->
                    if (focused && ::setupScroll.isInitialized) {
                        setupScroll.post {
                            val rect = android.graphics.Rect()
                            view.getDrawingRect(rect)
                            setupScroll.requestChildRectangleOnScreen(view, rect, true)
                        }
                    }
                }
            }
            button.id = View.generateViewId()
            root.addView(button, LinearLayout.LayoutParams(-1, (64 * density).toInt()).apply {
                bottomMargin = (10 * density).toInt()
            })
            setupActions += button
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
        setupActions.forEachIndexed { index, button ->
            button.nextFocusDownId = setupActions[(index + 1).coerceAtMost(setupActions.lastIndex)].id
            button.nextFocusUpId = setupActions[(index - 1).coerceAtLeast(0)].id
        }
        setupScroll = android.widget.ScrollView(this).apply {
            isFillViewport = true
            isSmoothScrollingEnabled = true
            val density = resources.displayMetrics.density
            val contentWidth = minOf((720 * density).toInt(), resources.displayMetrics.widthPixels - (48 * density).toInt())
            val centeredContent = FrameLayout(this@SetupActivity).apply {
                addView(root, FrameLayout.LayoutParams(contentWidth, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL))
            }
            addView(centeredContent, FrameLayout.LayoutParams(-1, -2))
            descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
            isSoundEffectsEnabled = false
        }
        host.addView(setupScroll, FrameLayout.LayoutParams(-1, -1))
        setContentView(host)
        disableSoundEffectsRecursively(window.decorView)
        refreshButton.requestFocus()
    }

    private fun disableSoundEffectsRecursively(view: View) {
        view.isSoundEffectsEnabled = false
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) disableSoundEffectsRecursively(view.getChildAt(index))
        }
    }

    override fun onResume() {
        super.onResume()
        disableSoundEffectsRecursively(window.decorView)
        ArcadeAudio.startMusic(this)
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
        ArcadeAudio.fadeOut(700L)
        super.onUserLeaveHint()
    }

    override fun onDestroy() {
        io.shutdownNow()
        super.onDestroy()
    }
}
