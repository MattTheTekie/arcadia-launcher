package tv.nasarcade

import android.content.Context
import android.text.InputType
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.view.ViewGroup
import android.os.Handler
import android.os.Looper
import java.util.concurrent.Executors
import androidx.appcompat.app.AlertDialog

object RomMSettingsActivity {
    private val io = Executors.newSingleThreadExecutor()

    fun show(context: Context, onSaved: () -> Unit = {}) {
        val repository = RomMRepository(context)
        val (savedUrl, savedToken) = repository.settings()
        val fields = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(20, 16, 20, 16)
            ArcadeUi.roundedPanel(this)
        }
        val layout = ScrollView(context).apply {
            isFillViewport = true
            addView(fields, ViewGroup.LayoutParams(-1, -2))
        }
        val url = EditText(context).apply {
            hint = "RomM server URL"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setSingleLine()
            setText(savedUrl)
            setBackgroundResource(R.drawable.bg_input)
            setTextColor(android.graphics.Color.rgb(245, 246, 250))
            setHintTextColor(android.graphics.Color.rgb(133, 139, 153))
            textSize = 15f
            minHeight = (54 * resources.displayMetrics.density).toInt()
            setPadding(16, 12, 16, 12)
        }
        val token = EditText(context).apply {
            hint = "RomM Client API Token (rmm_...)"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setSingleLine()
            setText(savedToken)
            setBackgroundResource(R.drawable.bg_input)
            setTextColor(android.graphics.Color.rgb(245, 246, 250))
            setHintTextColor(android.graphics.Color.rgb(133, 139, 153))
            textSize = 15f
            minHeight = (54 * resources.displayMetrics.density).toInt()
            setPadding(16, 12, 16, 12)
        }
        fields.addView(url, LinearLayout.LayoutParams(-1, 54).apply { bottomMargin = 10 })
        fields.addView(token, LinearLayout.LayoutParams(-1, 54))
        val status = android.widget.TextView(context).apply {
            text = "Enter your RomM URL and client API token, then save and test."
            textSize = 13f
            setTextColor(android.graphics.Color.rgb(165, 183, 199))
            setPadding(4, 14, 4, 6)
        }
        fields.addView(status, LinearLayout.LayoutParams(-1, -2))
        val dialog = AlertDialog.Builder(context).setTitle("ROMM SERVER")
            .setMessage("Connect your RomM library to browse and launch your collection.")
            .setView(layout)
            .setPositiveButton("SAVE & TEST") { _, _ ->
                try {
                    repository.saveSettings(url.text.toString(), token.text.toString())
                    status.text = "Testing connection to RomM…"
                    status.setTextColor(android.graphics.Color.rgb(226, 190, 102))
                    io.execute {
                        val result = runCatching { repository.testConnection() }
                        Handler(Looper.getMainLooper()).post {
                            if (result.isSuccess) {
                                status.text = "Connected successfully. RomM is ready."
                                status.setTextColor(android.graphics.Color.rgb(75, 220, 170))
                                onSaved()
                            } else {
                                status.text = "Connection failed: " + (result.exceptionOrNull()?.message ?: "unknown error")
                                status.setTextColor(android.graphics.Color.rgb(245, 125, 115))
                            }
                        }
                    }
                } catch (e: Exception) {
                    status.text = e.message ?: "Invalid RomM settings"
                    status.setTextColor(android.graphics.Color.rgb(245, 125, 115))
                }
            }.setNegativeButton("CLOSE", null).create()
        dialog.setOnShowListener {
            ArcadeUi.styleDialog(dialog)
            dialog.window?.decorView?.let { decor ->
                fun silence(view: android.view.View) {
                    view.isSoundEffectsEnabled = false
                    if (view is ViewGroup) {
                        for (index in 0 until view.childCount) silence(view.getChildAt(index))
                    }
                }
                silence(decor)
            }
        }
        dialog.show()
    }
}
