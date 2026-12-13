package tv.nasarcade

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import androidx.appcompat.app.AlertDialog

/** Shared dark, rounded dialog treatment for the launcher and player settings. */
object ArcadeUi {
    private fun dp(dialog: AlertDialog, value: Int): Int =
        (value * dialog.context.resources.displayMetrics.density).toInt()

    fun styleDialog(dialog: AlertDialog) {
        dialog.window?.decorView?.let(::disableSoundEffectsRecursively)
        val density = dialog.context.resources.displayMetrics.density
        dialog.window?.setBackgroundDrawable(GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 18f * density
            setColor(Color.rgb(17, 25, 38))
            setStroke((density).toInt().coerceAtLeast(1), Color.rgb(49, 68, 88))
        })
        listOf(
            AlertDialog.BUTTON_POSITIVE,
            AlertDialog.BUTTON_NEGATIVE,
            AlertDialog.BUTTON_NEUTRAL
        ).forEach { which ->
            dialog.getButton(which)?.apply {
                setTextColor(Color.rgb(75, 222, 207))
                isAllCaps = false
                textSize = 13f
            }
        }
        dialog.listView?.apply {
            divider = android.graphics.drawable.ColorDrawable(Color.rgb(39, 54, 72))
            dividerHeight = dp(dialog, 1)
            setBackgroundColor(Color.TRANSPARENT)
        }
        dialog.window?.decorView?.let(::disableSoundEffectsRecursively)
    }

    private fun disableSoundEffectsRecursively(view: android.view.View) {
        view.isSoundEffectsEnabled = false
        if (view is android.view.ViewGroup) {
            for (index in 0 until view.childCount) disableSoundEffectsRecursively(view.getChildAt(index))
        }
    }

    /** Move focus ourselves so Android never plays its built-in D-pad navigation click. */
    fun moveFocusSilently(root: android.view.View, keyCode: Int): Boolean {
        val direction = when (keyCode) {
            android.view.KeyEvent.KEYCODE_DPAD_UP -> android.view.View.FOCUS_UP
            android.view.KeyEvent.KEYCODE_DPAD_DOWN -> android.view.View.FOCUS_DOWN
            android.view.KeyEvent.KEYCODE_DPAD_LEFT -> android.view.View.FOCUS_LEFT
            android.view.KeyEvent.KEYCODE_DPAD_RIGHT -> android.view.View.FOCUS_RIGHT
            else -> return false
        }
        val current = root.findFocus() ?: return true
        val next = current.focusSearch(direction)
        if (next != null && next !== current && next.isShown && next.isEnabled) {
            next.requestFocus()
            next.requestRectangleOnScreen(android.graphics.Rect(0, 0, next.width, next.height), true)
        }
        return true
    }

    fun roundedPanel(view: android.view.View, fill: Int = Color.rgb(20, 30, 45)) {
        val density = view.resources.displayMetrics.density
        view.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 16f * density
            setColor(fill)
            setStroke(density.toInt().coerceAtLeast(1), Color.rgb(48, 66, 85))
        }
    }
}
