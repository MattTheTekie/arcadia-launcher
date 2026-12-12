package tv.nasarcade

import android.content.Context
import android.text.InputType
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Toast
import androidx.appcompat.app.AlertDialog

object RomMSettingsActivity {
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
            .setPositiveButton("Save") { _, _ ->
                try {
                    repository.saveSettings(url.text.toString(), token.text.toString())
                    Toast.makeText(context, "RomM settings saved", Toast.LENGTH_SHORT).show()
                    onSaved()
                } catch (e: Exception) {
                    Toast.makeText(context, e.message ?: "Invalid RomM settings", Toast.LENGTH_LONG).show()
                }
            }.setNegativeButton("Cancel", null).show()
    }
}
