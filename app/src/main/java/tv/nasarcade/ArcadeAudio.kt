package tv.nasarcade

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.ToneGenerator
import kotlin.math.PI
import kotlin.math.sin

object ArcadeAudio {
    private const val RATE = 22050
    @Volatile private var playing = false
    private var worker: Thread? = null
    private var track: AudioTrack? = null
    private var tones: ToneGenerator? = null

    @Synchronized fun startMusic() {
        if (playing) return
        // Audio output is optional: some TV boxes expose no compatible streaming
        // output. Never let a sound-device failure take down the launcher.
        runCatching {
            val minimum = AudioTrack.getMinBufferSize(RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
            check(minimum > 0) { "No compatible audio output" }
            val audio = AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                .setAudioFormat(AudioFormat.Builder().setSampleRate(RATE).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setBufferSizeInBytes(maxOf(minimum, RATE))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
            check(audio.state == AudioTrack.STATE_INITIALIZED) { "AudioTrack initialization failed" }
            audio.setVolume(0.85f)
            audio.play()
            track = audio
            playing = true
            worker = Thread {
                val melody = intArrayOf(659, 784, 988, 784, 587, 659, 784, 523, 659, 784, 880, 784, 659, 587, 523, 587)
                val samplesPerNote = RATE / 5
                val samples = ShortArray(samplesPerNote)
                var noteIndex = 0
                android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_AUDIO)
                try {
                    while (playing) {
                        val frequency = melody[noteIndex++ % melody.size]
                        for (i in samples.indices) {
                            val phase = (i * frequency * 2.0 * PI / RATE) % (2.0 * PI)
                            val envelope = minOf(1.0, i / 180.0, (samples.size - i) / 180.0)
                            val square = if (sin(phase) >= 0) 1.0 else -1.0
                            samples[i] = (square * envelope * 10500.0).toInt().toShort()
                        }
                        var offset = 0
                        while (playing && offset < samples.size) {
                            val written = audio.write(samples, offset, samples.size - offset, AudioTrack.WRITE_BLOCKING)
                            if (written <= 0) break
                            offset += written
                        }
                        if (offset == 0) break
                    }
                } catch (_: Throwable) {
                    // Audio is best-effort; a device/driver error must not crash the app.
                } finally {
                    if (worker === Thread.currentThread()) playing = false
                }
            }.apply { name = "NASArcadeChiptune"; isDaemon = true; start() }
        }.onFailure {
            playing = false
            worker = null
            runCatching { track?.release() }
            track = null
        }
    }

    @Synchronized fun stopMusic() {
        playing = false
        worker?.interrupt()
        worker = null
        runCatching { track?.pause(); track?.flush(); track?.release() }
        track = null
    }

    @Synchronized fun uiSound(important: Boolean = false) {
        runCatching {
            if (tones == null) tones = ToneGenerator(AudioManager.STREAM_MUSIC, 35)
            tones?.startTone(if (important) ToneGenerator.TONE_PROP_ACK else ToneGenerator.TONE_PROP_BEEP, if (important) 110 else 55)
        }
    }

    @Synchronized fun release() {
        stopMusic()
        runCatching { tones?.release() }
        tones = null
    }
}
