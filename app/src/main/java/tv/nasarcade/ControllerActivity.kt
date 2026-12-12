package tv.nasarcade

import android.app.AlertDialog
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
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(18, 18, 18, 18)
        }
        status = TextView(this).apply { text = "Connect to NAS Arcade on your local Wi-Fi"; textSize = 18f }
        val connect = Button(this).apply { text = "Connect to TV"; setOnClickListener { askConnection() } }
        controls = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = android.view.View.GONE }
        root.addView(status)
        root.addView(connect)
        root.addView(controls)
        setContentView(root)
    }

    private fun askConnection() {
        val layout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(24, 8, 24, 8) }
        val host = EditText(this).apply { hint = "TV IP address"; setSingleLine() }
        val pin = EditText(this).apply { hint = "6-digit pairing PIN"; setSingleLine(); inputType = android.text.InputType.TYPE_CLASS_NUMBER }
        layout.addView(host); layout.addView(pin)
        AlertDialog.Builder(this).setTitle("Pair local controller").setView(layout)
            .setPositiveButton("Connect") { _, _ -> connect(host.text.toString().trim(), pin.text.toString().trim()) }
            .setNegativeButton("Cancel", null).show()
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
            ))
        }
        touchButton("↑", 4, center)
        val middle = LinearLayout(this)
        touchButton("←", 6, middle); touchButton("→", 7, middle)
        center.addView(middle); touchButton("↓", 5, center)
        dpad.addView(center, LinearLayout.LayoutParams(0, -2, 1f))
        val face = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER }
        val top = LinearLayout(this)
        touchButton("Y", 1, top); touchButton("X", 9, top)
        val bottom = LinearLayout(this)
        touchButton("B", 0, bottom); touchButton("A", 8, bottom)
        face.addView(top); face.addView(bottom)
        dpad.addView(face, LinearLayout.LayoutParams(0, -2, 1f))
        controls.addView(dpad)
        val utility = LinearLayout(this)
        touchButton("Select", 2, utility); touchButton("Start", 3, utility)
        touchButton("L", 10, utility); touchButton("R", 11, utility)
        controls.addView(utility)
        val extra = LinearLayout(this)
        touchButton("L2", 12, extra); touchButton("R2", 13, extra)
        touchButton("L3", 14, extra); touchButton("R3", 15, extra)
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

    override fun onDestroy() {
        closeConnection()
        io.shutdownNow()
        super.onDestroy()
    }
}
