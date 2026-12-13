package tv.nasarcade

import androidx.appcompat.app.AlertDialog
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.BufferedWriter
import java.io.OutputStreamWriter
import java.net.Socket
import java.util.concurrent.Executors

/** Touch controller client for a TV running Arcadia Launcher on the same LAN. */
class ControllerActivity : AppCompatActivity() {
    private val io = Executors.newSingleThreadExecutor()
    @Volatile private var writer: BufferedWriter? = null
    @Volatile private var controllerSocket: Socket? = null
    @Volatile private var connected = false
    private val writerLock = Any()
    private var lastBackSoundAt = 0L

    private fun playBackSoundOnce() {
        val now = android.os.SystemClock.uptimeMillis()
        if (now - lastBackSoundAt > 250L) ArcadeAudio.backSound()
        lastBackSoundAt = now
    }

    private lateinit var status: TextView
    private lateinit var controls: LinearLayout
    private lateinit var preset: Spinner
    private var selectedControllerPort = 2
    private var qrControllerPort = 2
    private val presets = listOf("SNES", "MEGA DRIVE", "PS1", "N64", "DS TOUCH")
    private val qrScanLauncher = registerForActivityResult(ScanContract()) { result ->
        val scanned = result.contents
        if (!scanned.isNullOrBlank()) {
            runCatching {
                val uri = android.net.Uri.parse(scanned)
                require(uri.scheme == "arcadia" && uri.host == "pair")
                val host = requireNotNull(uri.getQueryParameter("host"))
                val port = uri.getQueryParameter("port")?.toIntOrNull() ?: LocalControllerServer.DEFAULT_PORT
                val pin = requireNotNull(uri.getQueryParameter("pin"))
                Triple(host, port, pin)
            }.onSuccess { (host, port, pin) -> connect(host, port, pin, qrControllerPort) }
                .onFailure { status.text = "QR scan failed: ${it.message ?: "invalid code"}" }
        } else {
            status.text = "QR scan cancelled. Tap Connect to TV to try again."
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                playBackSoundOnce()
                finish()
            }
        })
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val density = resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(16))
            setBackgroundColor(android.graphics.Color.rgb(8, 13, 22))
        }
        status = TextView(this).apply {
            text = "ARCADIA PHONE CONTROLLER"
            textSize = 17f
            gravity = Gravity.CENTER
            setTextColor(android.graphics.Color.rgb(224, 235, 245))
            setPadding(dp(12), dp(16), dp(12), dp(16))
            ArcadeUi.roundedPanel(this)
            isSoundEffectsEnabled = false
        }
        val connect = Button(this).apply {
            text = "Connect to TV"
            isAllCaps = false
            textSize = 15f
            isSoundEffectsEnabled = false
            setTextColor(android.graphics.Color.rgb(8, 22, 28))
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dp(14).toFloat()
                setColor(android.graphics.Color.rgb(71, 220, 205))
            }
            setOnClickListener { askConnection() }
        }
        controls = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            isSoundEffectsEnabled = false
        }
        root.addView(status, LinearLayout.LayoutParams(-1, -2))
        root.addView(connect, LinearLayout.LayoutParams(-1, dp(52)).apply { topMargin = dp(10) })
        root.addView(controls, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            isSoundEffectsEnabled = false
            addView(root, android.widget.FrameLayout.LayoutParams(-1, -2))
        }
        setContentView(scroll)
        disableSoundEffectsRecursively(window.decorView)
    }

    private fun disableSoundEffectsRecursively(view: View) {
        view.isSoundEffectsEnabled = false
        if (view is ViewGroup) for (i in 0 until view.childCount) disableSoundEffectsRecursively(view.getChildAt(i))
    }

    override fun onResume() {
        super.onResume()
        disableSoundEffectsRecursively(window.decorView)
        ArcadeAudio.startMusic(this)
    }

    private fun askConnection() {
        val density = resources.displayMetrics.density
        val layout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding((20*density).toInt(), 8, (20*density).toInt(), 8) }
        val host = EditText(this).apply { hint = "TV IP address"; setSingleLine(); inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL; keyListener = android.text.method.DigitsKeyListener.getInstance("0123456789."); isSoundEffectsEnabled = false }
        val port = EditText(this).apply {
            hint = "TV network port (45821)"
            setSingleLine()
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            setText(LocalControllerServer.DEFAULT_PORT.toString())
            isSoundEffectsEnabled = false
        }
        val pin = EditText(this).apply { hint = "6-digit pairing PIN"; setSingleLine(); inputType = android.text.InputType.TYPE_CLASS_NUMBER; isSoundEffectsEnabled = false }
        val slotLabel = TextView(this).apply { text = "PLAYER SLOT"; setPadding(0, (10*density).toInt(), 0, 0) }
        val slot = Spinner(this).apply {
            adapter = ArrayAdapter(this@ControllerActivity, android.R.layout.simple_spinner_dropdown_item,
                listOf("Controller 2 (default)", "Controller 1", "Controller 3"))
            setSelection(0)
            isSoundEffectsEnabled = false
        }
        layout.addView(host)
        layout.addView(port)
        layout.addView(pin)
        layout.addView(slotLabel)
        layout.addView(slot)
        val dialog = AlertDialog.Builder(this).setTitle("PAIR WITH YOUR TV")
            .setMessage("Enter the TV's local IP, port and pairing PIN. Choose the player slot this phone should use.")
            .setView(layout)
             .setPositiveButton("CONNECT") { _, _ ->
                val slotNumber = when (slot.selectedItemPosition) { 1 -> 1; 2 -> 3; else -> 2 }
                connect(host.text.toString().trim(), port.text.toString().trim().toIntOrNull() ?: -1,
                    pin.text.toString().trim(), slotNumber)
            }
            .setNeutralButton("SCAN QR") { _, _ ->
                qrControllerPort = when (slot.selectedItemPosition) { 1 -> 1; 2 -> 3; else -> 2 }
                val options = ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                    .setPrompt("Point camera at the TV QR code • move closer until it fills the frame")
                    .setBeepEnabled(true)
                    .setOrientationLocked(true)
                    .setAutoFocusEnabled(true)
                    .setBarcodeImageEnabled(false)
                qrScanLauncher.launch(options)
            }
            .setNegativeButton("CANCEL", null).create()
        dialog.setOnShowListener {
            ArcadeUi.styleDialog(dialog)
            dialog.window?.decorView?.let(::disableSoundEffectsRecursively)
        }
        dialog.show()
    }

    private fun connect(host: String, tcpPort: Int, pin: String, controllerPort: Int) {
        val octets = host.split(".")
        val validIpv4 = octets.size == 4 && octets.all { part ->
            part.isNotEmpty() && part.all { it.isDigit() } && part.toIntOrNull()?.let { it in 0..255 } == true
        }
        if (!validIpv4 || tcpPort !in 1..65535 || !pin.matches(Regex("\\d{6}"))) {
            status.text = "Enter a valid IPv4 address, port (1–65535) and six-digit pairing PIN."
            return
        }
        status.text = "Connecting to TV…"
        io.execute {
            closeConnection()
            var candidate: Socket? = null
            try {
                val socket = Socket().apply {
                    tcpNoDelay = true
                    keepAlive = true
                    soTimeout = 10000
                    connect(java.net.InetSocketAddress(host, tcpPort), 7000)
                }
                candidate = socket
                val out = BufferedWriter(OutputStreamWriter(socket.getOutputStream(), Charsets.UTF_8))
                out.write("PIN $pin PORT $controllerPort\n")
                out.flush()
                val response = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.UTF_8)).readLine()
                if (response?.startsWith("OK ") != true) throw IllegalStateException(when (response) {
                    "FULL" -> "Controller $controllerPort is already occupied. Choose another slot."
                    "DENIED" -> "Pairing PIN is incorrect."
                    "RATE_LIMITED" -> "Too many PIN attempts. Wait one minute and retry."
                    null -> "TV closed the connection without replying. Check the TV IP, port and that its controller pairing screen is open."
                    else -> "TV rejected pairing: $response"
                })
                synchronized(writerLock) {
                    writer = out
                    controllerSocket = socket
                    connected = true
                    selectedControllerPort = controllerPort
                }
                candidate = null
                runOnUiThread {
                    status.text = "CONNECTED  •  CONTROLLER " + response.substringAfter(' ')
                    buildControls()
                }
            } catch (e: Exception) {
                try { candidate?.close() } catch (_: Exception) { }
                closeConnection()
                runOnUiThread { status.text = "Connection failed: " + (e.message ?: "check TV IP, port and PIN") }
            }
        }
    }

    private fun buildControls() {
        controls.removeAllViews()
        controls.orientation = LinearLayout.HORIZONTAL
        controls.visibility = View.VISIBLE
        val density = resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()
        val columns = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; isSoundEffectsEnabled = false }
        val leftPanel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; isSoundEffectsEnabled = false }
        val rightPanel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; isSoundEffectsEnabled = false }
        controls.addView(columns, LinearLayout.LayoutParams(-1, -2))
        columns.addView(leftPanel, LinearLayout.LayoutParams(0, -2, 1.1f).apply { marginEnd = dp(8) })
        columns.addView(rightPanel, LinearLayout.LayoutParams(0, -2, 1f))
        val heading = TextView(this).apply {
            text = "CONTROLLER PRESET"
            textSize = 11f
            setTextColor(android.graphics.Color.rgb(83, 220, 207))
            isSoundEffectsEnabled = false
        }
        leftPanel.addView(heading)
        preset = Spinner(this).apply {
            adapter = ArrayAdapter(this@ControllerActivity, android.R.layout.simple_spinner_dropdown_item, presets)
            isSoundEffectsEnabled = false
        }
        leftPanel.addView(preset, LinearLayout.LayoutParams(-1, dp(48)))
        val gamepad = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(16), dp(10), dp(16))
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dp(26).toFloat()
                setColor(android.graphics.Color.rgb(17, 27, 42))
                setStroke(dp(1), android.graphics.Color.rgb(43, 61, 82))
            }
            isSoundEffectsEnabled = false
        }
        val dpad = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; isSoundEffectsEnabled = false }
        fun button(label: String, id: Int, parent: LinearLayout, height: Int = 58, weight: Float = 1f) {
            val circular = id in setOf(0, 1, 4, 5, 6, 7, 8, 9)
            val b = Button(this).apply {
                text = label
                isAllCaps = false
                textSize = if (circular) 16f else 11f
                isSoundEffectsEnabled = false
                setTextColor(android.graphics.Color.rgb(238, 244, 250))
                background = android.graphics.drawable.GradientDrawable().apply {
                    shape = if (circular) android.graphics.drawable.GradientDrawable.OVAL else android.graphics.drawable.GradientDrawable.RECTANGLE
                    cornerRadius = if (circular) dp(height / 2).toFloat() else dp(18).toFloat()
                    setColor(if (circular) android.graphics.Color.rgb(37, 58, 79) else android.graphics.Color.rgb(27, 40, 57))
                    setStroke(dp(1), android.graphics.Color.rgb(65, 93, 117))
                }
                minHeight = 0
                minimumHeight = 0
                minWidth = 0
                minimumWidth = 0
                setPadding(dp(3), dp(3), dp(3), dp(3))
                setOnTouchListener { _, event ->
                    when (event.actionMasked) {
                        MotionEvent.ACTION_DOWN -> { alpha = 0.72f; send(id, true) }
                        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { alpha = 1f; send(id, false) }
                    }
                    true
                }
            }
            val horizontal = parent.orientation == LinearLayout.HORIZONTAL
            val params = if (circular) {
                LinearLayout.LayoutParams(dp(height), dp(height)).apply { marginEnd = dp(5); bottomMargin = dp(4) }
            } else if (horizontal) {
                LinearLayout.LayoutParams(0, dp(height), weight).apply { marginEnd = dp(5) }
            } else {
                LinearLayout.LayoutParams(-1, dp(height)).apply { bottomMargin = dp(5) }
            }
            parent.addView(b, params)
        }
        button("▲", 4, dpad, 52)
        val leftRight = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; isSoundEffectsEnabled = false }
        button("◀", 6, leftRight, 52); button("▶", 7, leftRight, 52)
        dpad.addView(leftRight)
        button("▼", 5, dpad, 52)
        gamepad.addView(dpad, LinearLayout.LayoutParams(dp(124), -2).apply { marginEnd = dp(8) })
        val face = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; isSoundEffectsEnabled = false }
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; isSoundEffectsEnabled = false }
        val bottom = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; isSoundEffectsEnabled = false }
        val faceButtons = mutableListOf<Button>()
        fun faceButton(label: String, id: Int, row: LinearLayout) {
            val before = row.childCount
            button(label, id, row, 56)
            faceButtons += row.getChildAt(before) as Button
        }
        faceButton("Y / △", 1, top); faceButton("X / □", 9, top)
        faceButton("B / ×", 0, bottom); faceButton("A / ○", 8, bottom)
        face.addView(top); face.addView(bottom)
        gamepad.addView(face, LinearLayout.LayoutParams(0, -2, 1f))
        leftPanel.addView(gamepad, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })

        val shoulder = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; isSoundEffectsEnabled = false }
        button("L1 / L", 10, shoulder, 50); button("R1 / R", 11, shoulder, 50)
        button("SELECT", 2, shoulder, 50); button("START", 3, shoulder, 50)
        rightPanel.addView(shoulder, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(28) })
        val analog = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; isSoundEffectsEnabled = false }
        button("L2 / Z", 12, analog, 48); button("R2", 13, analog, 48)
        button("L3", 14, analog, 48); button("R3", 15, analog, 48)
        rightPanel.addView(analog, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })

        val touchLabel = TextView(this).apply {
            text = "DS TOUCH SCREEN  •  DRAG TO TOUCH"
            textSize = 11f
            setTextColor(android.graphics.Color.rgb(83, 220, 207))
            gravity = Gravity.CENTER
            isSoundEffectsEnabled = false
        }
        val touchPad = TextView(this).apply {
            text = "TOUCH SCREEN"
            textSize = 14f
            gravity = Gravity.CENTER
            setTextColor(android.graphics.Color.rgb(224, 235, 245))
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(android.graphics.Color.rgb(18, 31, 48))
                setStroke(dp(1), android.graphics.Color.rgb(55, 75, 96))
            }
            isSoundEffectsEnabled = false
            setOnTouchListener { view, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                        sendPointer(event.x / view.width.coerceAtLeast(1) * 65535f - 32768f,
                            event.y / view.height.coerceAtLeast(1) * 65535f - 32768f, true)
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> sendPointer(0f, 0f, false)
                }
                true
            }
        }
        rightPanel.addView(touchLabel, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
        rightPanel.addView(touchPad, LinearLayout.LayoutParams(-1, dp(132)).apply { topMargin = dp(6) })

        preset.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) {
                val labels = when (presets[position]) {
                    "MEGA DRIVE" -> listOf("C", "A", "B", "Y", "X", "Z")
                    "N64" -> listOf("C↑", "C←", "B", "A", "Z", "R")
                    "DS TOUCH" -> listOf("X", "Y", "B", "A", "L", "R")
                    else -> listOf("Y / △", "X / □", "B / ×", "A / ○", "L", "R")
                }
                faceButtons.forEachIndexed { index, b -> b.text = labels[index] }
                touchLabel.visibility = if (presets[position] == "DS TOUCH") View.VISIBLE else View.GONE
                touchPad.visibility = if (presets[position] == "DS TOUCH") View.VISIBLE else View.GONE
            }
        }
        touchLabel.visibility = View.GONE
        touchPad.visibility = View.GONE
        disableSoundEffectsRecursively(controls)
    }

    private fun sendPointer(x: Float, y: Float, pressed: Boolean) {
        sendLine("P ${x.toInt()} ${y.toInt()} ${if (pressed) 1 else 0}")
    }

    private fun send(id: Int, down: Boolean) {
        sendLine("B $id ${if (down) 1 else 0}")
    }

    private fun sendLine(line: String) {
        // Touch listeners run on the UI thread. Never write/flush a socket there:
        // Android StrictMode throws NetworkOnMainThreadException for those writes.
        if (!connected) return
        io.execute {
            var failure: String? = null
            synchronized(writerLock) {
                val socket = controllerSocket
                val out = writer
                if (!connected || socket == null || out == null) return@execute
                try {
                    if (socket.isClosed || !socket.isConnected || socket.isOutputShutdown) {
                        failure = "TV socket is already closed"
                    } else {
                        out.write(line)
                        out.newLine()
                        out.flush()
                    }
                } catch (e: Exception) {
                    failure = e.javaClass.simpleName + (e.message?.let { ": $it" } ?: "")
                }
            }
            failure?.let(::connectionLost)
        }
    }

    private fun connectionLost(reason: String) {
        synchronized(writerLock) {
            if (!connected) return
            connected = false
            try { writer?.close() } catch (_: Exception) { }
            writer = null
            try { controllerSocket?.close() } catch (_: Exception) { }
            controllerSocket = null
        }
        runOnUiThread {
            status.text = "Controller connection lost ($reason). Check the TV game and network, then reconnect."
            controls.visibility = View.GONE
        }
    }

    private fun closeConnection() {
        synchronized(writerLock) {
            connected = false
            try { writer?.close() } catch (_: Exception) { }
            writer = null
            try { controllerSocket?.close() } catch (_: Exception) { }
            controllerSocket = null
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
        if (keyCode == android.view.KeyEvent.KEYCODE_BACK && event?.repeatCount == 0) playBackSoundOnce()
        val id = gamepadButton(keyCode) ?: return super.onKeyDown(keyCode, event)
        send(id, true); return true
    }

    override fun onKeyUp(keyCode: Int, event: android.view.KeyEvent?): Boolean {
        val id = gamepadButton(keyCode) ?: return super.onKeyUp(keyCode, event)
        send(id, false); return true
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

    private fun sendAnalog(stick: Int, axis: Int, value: Float) {
        val adjusted = if (kotlin.math.abs(value) < 0.15f) 0f else value.coerceIn(-1f, 1f)
        sendLine("A $stick $axis ${(adjusted * 32767f).toInt()}")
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