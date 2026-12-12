package tv.nasarcade

import android.view.KeyEvent

/**
 * Common gamepad/remote key normalization. The eventual libretro input bridge
 * should consume these normalized actions and map them to RETRO_DEVICE_JOYPAD.
 */
enum class PadAction { UP, DOWN, LEFT, RIGHT, ACCEPT, BACK, START, SELECT, A, B, X, Y, L1, R1, L2, R2, UNKNOWN }

object ControllerSupport {
    fun fromKeyCode(code: Int): PadAction = when (code) {
        KeyEvent.KEYCODE_DPAD_UP -> PadAction.UP
        KeyEvent.KEYCODE_DPAD_DOWN -> PadAction.DOWN
        KeyEvent.KEYCODE_DPAD_LEFT -> PadAction.LEFT
        KeyEvent.KEYCODE_DPAD_RIGHT -> PadAction.RIGHT
        KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_BUTTON_A -> PadAction.ACCEPT
        KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_BUTTON_B -> PadAction.BACK
        KeyEvent.KEYCODE_BUTTON_START -> PadAction.START
        KeyEvent.KEYCODE_BUTTON_SELECT -> PadAction.SELECT
        KeyEvent.KEYCODE_BUTTON_X -> PadAction.X
        KeyEvent.KEYCODE_BUTTON_Y -> PadAction.Y
        KeyEvent.KEYCODE_BUTTON_L1 -> PadAction.L1
        KeyEvent.KEYCODE_BUTTON_R1 -> PadAction.R1
        KeyEvent.KEYCODE_BUTTON_L2 -> PadAction.L2
        KeyEvent.KEYCODE_BUTTON_R2 -> PadAction.R2
        else -> PadAction.UNKNOWN
    }
}
