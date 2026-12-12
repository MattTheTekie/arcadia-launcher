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
import androidx.appcompat.app.AlertDialog

object SmbSettingsActivity {
    fun show(context: Context, onSaved: () -> Unit = {}) {
        val prefs = context.getSharedPreferences("smb", Context.MODE_PRIVATE)
        val fields = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(20, 12, 20, 12)
        }
        val layout = ScrollView(context).apply {
            isFillViewport = true
            addView(fields, ViewGroup.LayoutParams(-1, -2))
        }
        fun field(hint: String, value: String = "", type: Int = InputType.TYPE_CLASS_TEXT) =
            EditText(context).apply {
                this.hint = hint
                inputType = type
                setText(value)
                isSingleLine = true
                setSelectAllOnFocus(false)
                setBackgroundResource(R.drawable.bg_input)
                setTextColor(android.graphics.Color.rgb(245, 246, 250))
                setHintTextColor(android.graphics.Color.rgb(133, 139, 153))
                textSize = 15f
                minHeight = (54 * resources.displayMetrics.density).toInt()
                setPadding(16, 12, 16, 12)
                fields.addView(this, LinearLayout.LayoutParams(-1, 54).apply {
                    bottomMargin = 10
                })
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
        fun persistSettings(notify: Boolean = true) {
            prefs.edit().putString("host", host.text.toString().trim())
                .putString("share", share.text.toString().trim())
                .putString("username", username.text.toString())
                .putString("domain", domain.text.toString())
                .putString("romFolder", romFolder.text.toString().trim().trim('/')).apply()
            SmbCredentialStore.put(context, password.text.toString())
            if (notify) onSaved()
        }

        val dialog = AlertDialog.Builder(context).setTitle("SMB connection").setView(layout)
            .setPositiveButton("Save") { _, _ ->
                persistSettings()
                Toast.makeText(context, "SMB settings saved", Toast.LENGTH_SHORT).show()
            }
            .setNeutralButton("Save & Test", null)
            .setNegativeButton("Cancel", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener { button ->
                persistSettings(notify = false)
                button.isEnabled = false
                Toast.makeText(context, "Testing SMB connection…", Toast.LENGTH_SHORT).show()
                Thread({
                    val result = runCatching { SmbRepository(context).testConnection() }
                    Handler(Looper.getMainLooper()).post {
                        button.isEnabled = true
                        val connected = result.getOrDefault(false)
                        if (connected) onSaved()
                        val message = if (connected)
                            "SMB connection successful."
                        else "SMB connection failed: " + (result.exceptionOrNull()?.message ?: "Unable to access share.")
                        Toast.makeText(context, message, Toast.LENGTH_LONG).show()
                    }
                }, "NAS-Arcade-SMB-Test").start()
            }
        }
        dialog.show()
    }
}
