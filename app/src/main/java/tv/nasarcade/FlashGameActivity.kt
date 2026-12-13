package tv.nasarcade

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import java.io.File

/**
 * Hands Flashpoint SWFs to the official native Ruffle Android application.
 *
 * Ruffle Android is currently distributed as an application rather than an embeddable
 * Android library, so we use its documented ACTION_VIEW/content-URI entry point instead
 * of silently falling back to a browser/WebView player.
 */
class FlashGameActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val path = intent.getStringExtra("swfPath")
        val swf = path?.let(::File)
        if (swf == null || !swf.isFile) {
            showMessage("Flash game file is missing. Return to Flashpoint and download it again.")
            return
        }

        if (Build.VERSION.SDK_INT < 26) {
            showMessage("The native Ruffle Android app requires Android 8.0 or newer. This device cannot run the native player.")
            return
        }

        val uri = runCatching {
            FileProvider.getUriForFile(this, "$packageName.files", swf)
        }.getOrElse {
            showMessage("NAS Arcade could not share this Flash game with Ruffle: ${it.message ?: "file access error"}")
            return
        }

        val launch = Intent(Intent.ACTION_VIEW).apply {
            setPackage(RUFFLE_PACKAGE)
            setDataAndType(uri, "application/x-shockwave-flash")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try {
            startActivity(launch)
            finish()
        } catch (_: ActivityNotFoundException) {
            showInstallPrompt()
        } catch (e: Exception) {
            showMessage("Could not open the native Ruffle player: ${e.message ?: "launch failed"}")
        }
    }

    private fun showInstallPrompt() {
        AlertDialog.Builder(this)
            .setTitle("Native Ruffle is not installed")
            .setMessage(
                "NAS Arcade now sends Flashpoint games to the official native Ruffle Android player. " +
                    "Install Ruffle, then open this Flashpoint game again. The browser-based player is no longer used."
            )
            .setPositiveButton("GET RUFFLE") { _, _ ->
                runCatching {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(RUFFLE_RELEASES)))
                }
                finish()
            }
            .setNegativeButton("CLOSE") { _, _ -> finish() }
            .setOnCancelListener { finish() }
            .show()
    }

    private fun showMessage(message: String) {
        setContentView(TextView(this).apply {
            text = message
            textSize = 16f
            setTextColor(android.graphics.Color.WHITE)
            gravity = android.view.Gravity.CENTER
            setPadding(28, 24, 28, 24)
            setBackgroundColor(android.graphics.Color.rgb(7, 10, 18))
        })
        AlertDialog.Builder(this)
            .setTitle("Flashpoint playback")
            .setMessage(message)
            .setPositiveButton("OK") { _, _ -> finish() }
            .setOnCancelListener { finish() }
            .show()
    }

    override fun onUserLeaveHint() {
        ArcadeAudio.stopMusic()
        super.onUserLeaveHint()
    }

    companion object {
        private const val RUFFLE_PACKAGE = "rs.ruffle"
        private const val RUFFLE_RELEASES = "https://github.com/ruffle-rs/ruffle-android/releases/latest"
    }
}
