package tv.nasarcade

import android.content.Context
import android.text.InputType
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.view.ViewGroup
import android.widget.Toast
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
            setPadding(20, 12, 20, 12)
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
        val dialog = AlertDialog.Builder(context).setTitle("ROMM SERVER")
            .setMessage("Connect your RomM library to browse and launch your collection.")
            .setView(layout)
            .setPositiveButton("SAVE & TEST") { _, _ ->
                try {
                    repository.saveSettings(url.text.toString(), token.text.toString())
                    Toast.makeText(context, "Testing RomM connection…", Toast.LENGTH_SHORT).show()
                    io.execute {
                        val result = runCatching { repository.testConnection() }
                        Handler(Looper.getMainLooper()).post {
                            if (result.isSuccess) {
                                Toast.makeText(context, "RomM connected", Toast.LENGTH_SHORT).show()
                                onSaved()
                            } else {
                                Toast.makeText(context, "RomM test failed: " + (result.exceptionOrNull()?.message ?: "unknown error"), Toast.LENGTH_LONG).show()
                            }
                        }
                    }
                } catch (e: Exception) {
                    Toast.makeText(context, e.message ?: "Invalid RomM settings", Toast.LENGTH_LONG).show()
                }
            }.setNegativeButton("CLOSE", null).create()
        dialog.setOnShowListener { ArcadeUi.styleDialog(dialog) }
        dialog.show()
    }
}
