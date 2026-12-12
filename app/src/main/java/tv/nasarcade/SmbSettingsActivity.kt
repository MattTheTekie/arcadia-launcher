package tv.nasarcade

import android.content.Context
import android.text.InputType
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Toast
import androidx.appcompat.app.AlertDialog

object SmbSettingsActivity {
    fun show(context: Context, onSaved: () -> Unit = {}) {
        val prefs = context.getSharedPreferences("smb", Context.MODE_PRIVATE)
        val layout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 8, 32, 8)
        }
        fun field(hint: String, value: String = "", type: Int = InputType.TYPE_CLASS_TEXT) =
            EditText(context).apply {
                this.hint = hint
                inputType = type
                setText(value)
                layout.addView(this)
            }
        val host = field("Server hostname or IP", prefs.getString("host", "") ?: "")
        val share = field("Share name", prefs.getString("share", "") ?: "")
        val username = field("Username", prefs.getString("username", "") ?: "")
        val password = field(
            "Password", SmbCredentialStore.get(context),
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        )
        val domain = field("Domain (optional)", prefs.getString("domain", "") ?: "")
        val romFolder = field("ROM folder path on share", prefs.getString("romFolder", "ROMs") ?: "ROMs")
        AlertDialog.Builder(context).setTitle("SMB connection").setView(layout)
            .setPositiveButton("Save") { _, _ ->
                prefs.edit().putString("host", host.text.toString().trim())
                    .putString("share", share.text.toString().trim())
                    .putString("username", username.text.toString())
                    .putString("domain", domain.text.toString())
                    .putString("romFolder", romFolder.text.toString().trim().trim('/')).apply()
                SmbCredentialStore.put(context, password.text.toString())
                Toast.makeText(context, "SMB settings saved", Toast.LENGTH_SHORT).show()
                onSaved()
            }.setNegativeButton("Cancel", null).show()
    }
}
