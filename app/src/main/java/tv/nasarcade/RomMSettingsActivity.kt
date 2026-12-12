package tv.nasarcade

import android.content.Context
import android.text.InputType
import android.widget.EditText
import android.widget.LinearLayout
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
        val layout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 8, 32, 8)
        }
        val url = EditText(context).apply {
            hint = "RomM base URL (e.g. http://romm.local:3000)"
            setSingleLine()
            setText(savedUrl)
        }
        val token = EditText(context).apply {
            hint = "RomM Client API Token (rmm_...)"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setSingleLine()
            setText(savedToken)
        }
        layout.addView(url)
        layout.addView(token)
        AlertDialog.Builder(context).setTitle("RomM library connection").setView(layout)
            .setPositiveButton("Save & Test") { _, _ ->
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
            }.setNegativeButton("Cancel", null).show()
    }
}
