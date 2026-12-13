package tv.nasarcade

import androidx.appcompat.app.AlertDialog
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.PrintWriter
import java.net.Socket
import java.util.concurrent.Executors

/** Touch controller client for a TV running NAS Arcade on the same LAN. */
class ControllerActivity : AppCompatActivity() {
    private val io = Executors.newSingleThreadExecutor()
    @Volatile private var writer: PrintWriter? = null
    @Volatile private var controllerSocket: Socket? = null
    @Volatile private var connected = false
    private val writerLock = Any()
    private lateinit var status: TextView
    private lateinit var controls: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(22, 22, 22, 22)
            setBackgroundColor(android.graphics.Color.rgb(8, 13, 22))
        }
        status = TextView(this).apply {
            text = "CONNECT YOUR PHONE CONTROLLER"
            textSize = 16f
            gravity = Gravity.CENTER
            setTextColor(android.graphics.Color.rgb(224, 235, 245))
            setPadding(18, 20, 18, 20)
            ArcadeUi.roundedPanel(this)
        }
        val connect = Button(this).apply {
            text = "Connect to TV"
            isAllCaps = false
            textSize = 15f
            setTextColor(android.graphics.Color.rgb(8, 22, 28))
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = 14f * resources.displayMetrics.density
                setColor(android.graphics.Color.rgb(71, 220, 205))
            }
            setOnClickListener { ArcadeAudio.confirmSound(); askConnection() }
        }
        controls = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = android.view.View.GONE }
        root.addView(status)
        root.addView(connect)
        root.addView(controls)
        setContentView(root)
        disableSoundEffectsRecursively(window.decorView)
    }

    private fun disableSoundEffectsRecursively(view: android.view.View) {
        view.isSoundEffectsEnabled = false
        if (view is android.view.ViewGroup) {
            for (index in 0 until view.childCount) disableSoundEffectsRecursively(view.getChildAt(index))
        }
    }

    override fun onResume() {
        super.onResume()
        disableSoundEffectsRecursively(window.decorView)
        ArcadeAudio.startMusic(this)
    }

    private fun askConnection() {
        val layout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(24, 8, 24, 8) }
        val host = EditText(this).apply { hint = "TV IP address"; setSingleLine() }
        val pin = EditText(this).apply { hint = "6-digit pairing PIN"; setSingleLine(); inputType = android.text.InputType.TYPE_CLASS_NUMBER }
        layout.addView(host); layout.addView(pin)
        val dialog = AlertDialog.Builder(this).setTitle("PAIR CONTROLLER")
            .setMessage("Enter the TV's local network address and the pairing PIN shown in NAS Arcade.")
            .setView(layout)
            .setPositiveButton("CONNECT") { _, _ -> connect(host.text.toString().trim(), pin.text.toString().trim()) }
            .setNegativeButton("CLOSE", null).create()
        dialog.setOnShowListener {
            ArcadeUi.styleDialog(dialog)
            dialog.window?.decorView?.let { decor -> disableSoundEffectsRecursively(decor) }
        }
        dialog.show()
    }

    private fun connect(host: String, pin: String) {
        if (host.isBlank() || !pin.matches(Regex("\\d{6}"))) {
            status.text = "Enter the TV IP address and its six-digit pairing PIN."
            return
        }
        status.text = "Connecting…"
        io.execute {
            closeConnection()
            var candidate: Socket? = null
            try {
                val socket = Socket(host, LocalControllerServer.DEFAULT_PORT).apply {
                    tcpNoDelay = true
                    keepAlive = true
                    soTimeout = 10000
                }
                candidate = socket
                val out = PrintWriter(socket.getOutputStream(), true)
                out.println("PIN $pin")
                val response = BufferedReader(InputStreamReader(socket.getInputStream())).readLine()
                if (response?.startsWith("OK ") != true) throw IllegalStateException(response ?: "No response")
                writer = out
                controllerSocket = socket
                candidate = null
                connected = true
                runOnUiThread {
                    status.text = "Connected as player " + response.substringAfter(' ')
                    buildControls()
                }
            } catch (e: Exception) {
                connected = false
                try { candidate?.close() } catch (_: Exception) { }
                try { controllerSocket?.close() } catch (_: Exception) { }
                controllerSocket = null
                writer = null
                runOnUiThread { status.text = "Connection failed: " + (e.message ?: "check IP and PIN") }
            }
        }
    }

    private fun buildControls() {
        controls.removeAllViews()
        controls.visibility = android.view.View.VISIBLE
        val dpad = LinearLayout(this).apply { gravity = Gravity.CENTER }
        val center = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun touchButton(label: String, id: Int, parent: LinearLayout) {
            val b = Button(this).apply {
                text = label
                isAllCaps = false
                textSize = 13f
                setTextColor(android.graphics.Color.rgb(238, 244, 250))
                background = android.graphics.drawable.GradientDrawable().apply {
                    cornerRadius = 13f * resources.displayMetrics.density
                    setColor(android.graphics.Color.rgb(27, 40, 57))
                    setStroke((resources.displayMetrics.density).toInt().coerceAtLeast(1), android.graphics.Color.rgb(55, 75, 96))
                }
                minHeight = 0
                minimumHeight = 0
                setPadding(5, 4, 5, 4)
                setOnTouchListener { _, event ->
                    when (event.action) {
                        MotionEvent.ACTION_DOWN -> send(id, true)
                        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> send(id, false)
                    }
                    true
                }
            }
            val horizontal = parent.orientation == LinearLayout.HORIZONTAL
            parent.addView(b, LinearLayout.LayoutParams(
                if (horizontal) 0 else LinearLayout.LayoutParams.MATCH_PARENT,
                76,
                if (horizontal) 1f else 0f
            ).apply { if (horizontal) marginEnd = (6 * resources.displayMetrics.density).toInt() })
        }
        touchButton("↑", 4, center)
        val middle = LinearLayout(this)
        touchButton("←", 6, middle); touchButton("→", 7, middle)
        center.addView(middle); touchButton("↓", 5, center)
        dpad.addView(center, LinearLayout.LayoutParams(0, -2, 1f))
        val face = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER }
        val top = LinearLayout(this)
        touchButton("Y / △", 1, top); touchButton("X / □", 9, top)
        val bottom = LinearLayout(this)
        touchButton("B / ×", 0, bottom); touchButton("A / ○", 8, bottom)
        face.addView(top); face.addView(bottom)
        dpad.addView(face, LinearLayout.LayoutParams(0, -2, 1f))
        controls.addView(dpad)
        val utility = LinearLayout(this)
        touchButton("SELECT / VIEW", 2, utility); touchButton("START / MENU", 3, utility)
        touchButton("L1 / LB", 10, utility); touchButton("R1 / RB", 11, utility)
        controls.addView(utility)
        val extra = LinearLayout(this)
        touchButton("L2 / LT", 12, extra); touchButton("R2 / RT", 13, extra)
        touchButton("L3 / LS", 14, extra); touchButton("R3 / RS", 15, extra)
        controls.addView(extra)
    }

    private fun closeConnection() {
        connected = false
        synchronized(writerLock) {
            try { writer?.close() } catch (_: Exception) { }
            writer = null
            try { controllerSocket?.close() } catch (_: Exception) { }
            controllerSocket = null
        }
    }

    private fun send(id: Int, down: Boolean) {
        if (!connected) return
        synchronized(writerLock) {
            writer?.println("B $id " + if (down) "1" else "0")
            if (writer?.checkError() == true) {
                connected = false
                runOnUiThread {
                    status.text = "Controller connection lost. Reconnect to the TV."
                    controls.visibility = android.view.View.GONE
                }
            }
        }
    }

    private fun sendAnalog(stick: Int, axis: Int, value: Float) {
        val adjusted = if (kotlin.math.abs(value) < 0.15f) 0f else value.coerceIn(-1f, 1f)
        if (!connected) return
        synchronized(writerLock) {
            writer?.println("A $stick $axis " + (adjusted * 32767f).toInt())
        }
    }

    private fun gamepadButton(code: Int): Int? = when (code) {
        android.view.KeyEvent.KEYCODE_BUTTON_A -> 8
        android.view.KeyEvent.KEYCODE_BUTTON_B -> 0
        android.view.KeyEvent.KEYCODE_BUTTON_X -> 9
        android.view.KeyEvent.KEYCODE_BUTTON_Y -> 1
        android.view.KeyEvent.KEYCODE_BUTTON_START -> 3
        android.view.KeyEvent.KEYCODE_BUTTON_SELECT -> 2
        android.view.KeyEvent.KEYCODE_BUTTON_L1 -> 10
        android.view.KeyEvent.KEYCODE_BUTTON_R1 -> 11
        android.view.KeyEvent.KEYCODE_BUTTON_L2 -> 12
        android.view.KeyEvent.KEYCODE_BUTTON_R2 -> 13
        android.view.KeyEvent.KEYCODE_BUTTON_THUMBL -> 14
        android.view.KeyEvent.KEYCODE_BUTTON_THUMBR -> 15
        android.view.KeyEvent.KEYCODE_DPAD_UP -> 4
        android.view.KeyEvent.KEYCODE_DPAD_DOWN -> 5
        android.view.KeyEvent.KEYCODE_DPAD_LEFT -> 6
        android.view.KeyEvent.KEYCODE_DPAD_RIGHT -> 7
        else -> null
    }

    override fun onKeyDown(keyCode: Int, event: android.view.KeyEvent?): Boolean {
        val id = gamepadButton(keyCode) ?: return super.onKeyDown(keyCode, event)
        send(id, true)
        return true
    }

    override fun onKeyUp(keyCode: Int, event: android.view.KeyEvent?): Boolean {
        val id = gamepadButton(keyCode) ?: return super.onKeyUp(keyCode, event)
        send(id, false)
        return true
    }

    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
        if (event.action == MotionEvent.ACTION_MOVE &&
            (event.isFromSource(android.view.InputDevice.SOURCE_JOYSTICK) ||
             event.isFromSource(android.view.InputDevice.SOURCE_GAMEPAD))) {
            sendAnalog(0, 0, event.getAxisValue(MotionEvent.AXIS_X))
            sendAnalog(0, 1, event.getAxisValue(MotionEvent.AXIS_Y))
            sendAnalog(1, 0, event.getAxisValue(MotionEvent.AXIS_Z))
            sendAnalog(1, 1, event.getAxisValue(MotionEvent.AXIS_RZ))
            return true
        }
        return super.onGenericMotionEvent(event)
    }

    override fun onUserLeaveHint() {
        ArcadeAudio.fadeOut(700L)
        super.onUserLeaveHint()
    }

    override fun onDestroy() {
        closeConnection()
        io.shutdownNow()
        super.onDestroy()
    }
}
