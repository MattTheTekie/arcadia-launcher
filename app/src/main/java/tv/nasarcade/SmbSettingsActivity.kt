package tv.nasarcade

import android.content.Context
import android.graphics.Color
import android.text.InputType
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.os.Handler
import android.os.Looper
import androidx.appcompat.app.AlertDialog

object SmbSettingsActivity {
    fun show(context: Context, onSaved: () -> Unit = {}) {
        val appContext = context.applicationContext
        val prefs = appContext.getSharedPreferences("smb", Context.MODE_PRIVATE)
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
                setTextColor(Color.rgb(245, 246, 250))
                setHintTextColor(Color.rgb(133, 139, 153))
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
        val savedPassword = runCatching { SmbCredentialStore.get(appContext) }.getOrElse { "" }
        val password = field(
            "Password", savedPassword,
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        )
        val domain = field("Domain (optional)", prefs.getString("domain", "") ?: "")
        val romFolder = field("ROM folder path on share", prefs.getString("romFolder", "ROMs") ?: "ROMs")
        val status = TextView(context).apply {
            setTextColor(Color.rgb(255, 190, 90))
            textSize = 13f
            setPadding(4, 4, 4, 12)
            isFocusable = false
        }
        fields.addView(status, LinearLayout.LayoutParams(-1, -2))

        fun persistSettings(): Boolean {
            return try {
                SmbCredentialStore.put(appContext, password.text.toString())
                prefs.edit().putString("host", host.text.toString().trim())
                    .putString("share", share.text.toString().trim())
                    .putString("username", username.text.toString())
                    .putString("domain", domain.text.toString())
                    .putString("romFolder", romFolder.text.toString().trim().trim('/'))
                    .apply()
                true
            } catch (e: Exception) {
                status.text = "Could not save the SMB password: ${e.message ?: "secure storage unavailable"}"
                false
            }
        }

        val dialog = AlertDialog.Builder(context).setTitle("SMB connection").setView(layout)
            .setPositiveButton("Save", null)
            .setNeutralButton("Save & Test", null)
            .setNegativeButton("Cancel", null)
            .create()

        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (persistSettings()) {
                    onSaved()
                    dialog.dismiss()
                }
            }
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener { button ->
                if (!persistSettings()) return@setOnClickListener
                button.isEnabled = false
                status.setTextColor(Color.rgb(120, 210, 255))
                status.text = "Testing SMB connection…"
                Thread({
                    val result = runCatching { SmbRepository(appContext).testConnection() }
                    Handler(Looper.getMainLooper()).post {
                        button.isEnabled = true
                        val connected = result.getOrDefault(false)
                        if (connected) {
                            status.setTextColor(Color.rgb(100, 230, 150))
                            status.text = "SMB connection successful."
                            onSaved()
                        } else {
                            status.setTextColor(Color.rgb(255, 120, 120))
                            val reason = result.exceptionOrNull()?.let {
                                it.message?.takeIf(String::isNotBlank) ?: it.javaClass.simpleName
                            } ?: "Unable to access share."
                            status.text = "SMB connection failed: $reason"
                        }
                    }
                }, "NAS-Arcade-SMB-Test").start()
            }
        }
        dialog.show()
    }
}
