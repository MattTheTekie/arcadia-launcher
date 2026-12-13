package tv.nasarcade

import android.content.Context
import android.text.InputType
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.view.ViewGroup
import android.widget.TextView
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import androidx.appcompat.app.AlertDialog

object SmbSettingsActivity {
    fun show(context: Context, onSaved: () -> Unit = {}) {
        val prefs = context.getSharedPreferences("smb", Context.MODE_PRIVATE)
        val fields = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(20, 16, 20, 16)
            ArcadeUi.roundedPanel(this)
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
        val password = field(
            "Password", SmbCredentialStore.get(context),
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        )
        val domain = field("Domain (optional)", prefs.getString("domain", "") ?: "")
        val romFolder = field("ROM folder path on share", prefs.getString("romFolder", "ROMs") ?: "ROMs")
        val testStatus = TextView(context).apply {
            text = "Enter your NAS details, then choose Save & Test."
            setTextColor(Color.rgb(170, 180, 195))
            textSize = 13f
            setPadding(4, 8, 4, 8)
            isFocusable = false
        }
        fields.addView(testStatus, LinearLayout.LayoutParams(-1, -2))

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
                testStatus.text = "SMB settings saved."
                testStatus.setTextColor(Color.rgb(63, 210, 170))
            }
            .setNeutralButton("Save & Test", null)
            .setNegativeButton("Cancel", null)
            .create()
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
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener { button ->
                persistSettings(notify = false)
                button.isEnabled = false
                testStatus.text = "Testing connection to ${host.text.toString().trim()}…"
                testStatus.setTextColor(Color.rgb(220, 190, 90))
                Thread({
                    val result = runCatching { SmbRepository(context.applicationContext).testConnection() }
                    Handler(Looper.getMainLooper()).post {
                        if (!dialog.isShowing) return@post
                        button.isEnabled = true
                        val connected = result.getOrDefault(false)
                        if (connected) {
                            testStatus.text = "Connected successfully. SMB share is accessible."
                            testStatus.setTextColor(Color.rgb(63, 210, 170))
                            onSaved()
                        } else {
                            val reason = result.exceptionOrNull()?.localizedMessage
                                ?.takeIf { it.isNotBlank() } ?: "Unable to access the share."
                            testStatus.text = "Connection failed: $reason"
                            testStatus.setTextColor(Color.rgb(245, 120, 110))
                        }
                    }
                }, "NAS-Arcade-SMB-Test").start()
            }
        }
        dialog.show()
    }
}
