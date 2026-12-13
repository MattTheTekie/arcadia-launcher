package tv.nasarcade

import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.view.Surface

/**
 * JNI bridge for dynamically installed libretro cores and Android audio output.
 * Core shared libraries are loaded from filesDir/cores/<coreId>.so.
 */
class LibretroEngine {
    private var audioTrack: AudioTrack? = null

    companion object {
        init { System.loadLibrary("nasarcade_libretro") }
    }

    external fun nativeStart(
        corePath: String, romPath: String, sramPath: String, surface: Surface,
        systemPath: String, savePath: String
    ): String?
    external fun nativeRunFrame()
    external fun nativeFrameIntervalMillis(): Long
    external fun nativeSetButton(port: Int, libretroButtonId: Int, down: Boolean)
    external fun nativeSetAnalog(port: Int, stick: Int, axis: Int, value: Int)
    external fun nativeSetPointer(port: Int, x: Int, y: Int, pressed: Boolean)
    external fun nativeSetCrtScanlines(strength: Int)
    external fun nativeSaveState(path: String): Boolean
    external fun nativeLoadState(path: String): Boolean
    external fun nativeReset(): Boolean
    external fun nativeStop(saveFile: String)

    @Suppress("unused")
    fun onAudioInit(sampleRate: Double) {
        onAudioStop()
        val rate = sampleRate.toInt().coerceIn(8000, 192000)
        val minimum = AudioTrack.getMinBufferSize(
            rate, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT
        )
        val bufferSize = if (minimum > 0) maxOf(minimum * 2, 8192) else 16384
        audioTrack = AudioTrack(
            AudioManager.STREAM_MUSIC, rate,
            AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT,
            bufferSize, AudioTrack.MODE_STREAM
        ).also { it.play() }
    }

    @Suppress("unused")
    fun onAudioSamples(samples: ShortArray) {
        val track = audioTrack ?: return
        try { track.write(samples, 0, samples.size, AudioTrack.WRITE_BLOCKING) }
        catch (_: IllegalStateException) { }
    }

    @Suppress("unused")
    fun onAudioStop() {
        audioTrack?.let {
            try { it.pause(); it.flush(); it.release() } catch (_: Exception) { }
        }
        audioTrack = null
    }
}
