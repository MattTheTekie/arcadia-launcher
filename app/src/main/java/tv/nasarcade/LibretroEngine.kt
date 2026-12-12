package tv.nasarcade

import android.view.Surface

/**
 * JNI bridge for a dynamically installed libretro core.
 * Core shared libraries are loaded from filesDir/cores/<coreId>.so.
 */
class LibretroEngine {
    companion object {
        init { System.loadLibrary("nasarcade_libretro") }
    }
    external fun nativeStart(
        corePath: String, romPath: String, sramPath: String, surface: Surface,
        systemPath: String, savePath: String
    ): String?
    external fun nativeRunFrame()
    external fun nativeSetButton(libretroButtonId: Int, down: Boolean)
    external fun nativeStop(saveFile: String)
}
