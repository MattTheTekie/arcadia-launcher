package tv.nasarcade

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.ToneGenerator
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Rotating launcher soundtrack from NullRights' public CC0 chiptune catalogue.
 * Each catalogue entry is dedicated to CC0 1.0; downloads are cached locally.
 */
object ArcadeAudio {
    private data class Track(val id: String, val title: String, val artist: String)

    private val tracks = listOf(
        Track("c0s6f5mrta", "Summer Park - 8bit tune (loop)", "Scribe"),
        Track("zdspb89csg", "Drozerix - Computer Adventures", "Drozerix"),
        Track("v0q3hsvhlz", "Retro", "Unknown artist"),
        Track("9wkenesrgo", "Melodic Power Track C64 Style", "skrjablin"),
        Track("z8qduohv73", "Melodic Adventure Theme and Rhythmic Variation C64 Style", "skrjablin")
    )
    private val trackQueue = mutableListOf<Track>()
    private const val CATALOG_URL = "https://nullrights.com/genre/chiptune"
    private const val DOWNLOAD_BASE = "https://nullrights.com/download/"

    @Volatile private var loading = false
    @Volatile private var generation = 0
    @Volatile private var currentTrack: Track? = null
    private var player: MediaPlayer? = null
    private var tones: ToneGenerator? = null
    private val fadeHandler = Handler(Looper.getMainLooper())
    private var fadeTask: Runnable? = null
    private var currentVolume = 0f
    @Volatile private var mutedForGameplay = false
    private const val MUSIC_VOLUME = 0.72f

    @Synchronized fun startMusic(context: Context) {
        mutedForGameplay = false
        val existing = player
        if (existing != null) {
            if (!existing.isPlaying) runCatching { existing.start() }
            fadeTo(MUSIC_VOLUME, 700L, false)
            return
        }
        if (loading) return
        loading = true
        val request = ++generation
        val app = context.applicationContext
        val candidates = if (trackQueue.isEmpty()) tracks.shuffled() else trackQueue.toList()
        trackQueue.clear()
        Thread({
            for ((index, track) in candidates.withIndex()) {
                var media: MediaPlayer? = null
                try {
                    synchronized(this) { if (request != generation) return@Thread }
                    val cache = File(app.filesDir, "nas-arcade-${track.id}.audio")
                    if (!cache.isFile || cache.length() < 12_000L) {
                        val connection = (URL(DOWNLOAD_BASE + track.id).openConnection() as HttpURLConnection).apply {
                            connectTimeout = 15000
                            readTimeout = 30000
                            instanceFollowRedirects = true
                            requestMethod = "GET"
                            setRequestProperty("User-Agent", "NAS-Arcade/1.0 (Android TV)")
                            setRequestProperty("Referer", CATALOG_URL)
                        }
                        try {
                            connection.connect()
                            check(connection.responseCode in 200..299) {
                                "NullRights returned HTTP ${connection.responseCode}"
                            }
                            val temp = File(app.cacheDir, "nas-arcade-${track.id}.part")
                            connection.inputStream.use { input ->
                                temp.outputStream().use { output -> input.copyTo(output) }
                            }
                            check(temp.length() > 12_000L) { "Soundtrack download was incomplete" }
                            if (cache.exists()) cache.delete()
                            check(temp.renameTo(cache)) { "Could not cache soundtrack" }
                        } finally {
                            connection.disconnect()
                        }
                    }

                    val prepared = MediaPlayer().apply {
                        setAudioAttributes(
                            AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_MEDIA)
                                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                                .build()
                        )
                        setDataSource(cache.absolutePath)
                        isLooping = false
                        setVolume(0f, 0f)
                        prepare()
                    }
                    prepared.setOnCompletionListener {
                        synchronized(this@ArcadeAudio) {
                            if (player === prepared) {
                                runCatching { prepared.release() }
                                player = null
                                currentTrack = null
                                currentVolume = 0f
                                loading = false
                                if (!mutedForGameplay) startMusic(app)
                            }
                            Unit
                        }
                    }
                    media = prepared
                    synchronized(this) {
                        if (request != generation) {
                            prepared.release()
                            return@Thread
                        }
                        player?.release()
                        player = prepared
                        currentTrack = track
                        trackQueue.addAll(candidates.drop(index + 1))
                        currentVolume = 0f
                        loading = false
                        if (!mutedForGameplay) {
                            prepared.start()
                            fadeTo(MUSIC_VOLUME, 850L, false)
                        }
                    }
                    return@Thread
                } catch (_: Throwable) {
                    runCatching { media?.release() }
                    // Try another verified CC0 catalogue track if this endpoint is unavailable.
                }
            }
            synchronized(this) { if (request == generation) loading = false }
        }, "NASArcadeMusicDownload").apply { isDaemon = true; start() }
    }

    /** Fade the launcher soundtrack down and pause it without discarding the cached player. */
    @Synchronized fun fadeOut(durationMs: Long = 650L) {
        mutedForGameplay = true
        fadeTo(0f, durationMs, true)
    }

    /** Resume the same track after gameplay or an external emulator returns. */
    @Synchronized fun fadeIn(durationMs: Long = 850L) {
        mutedForGameplay = false
        val media = player ?: return
        if (!media.isPlaying) runCatching { media.start() }
        fadeTo(MUSIC_VOLUME, durationMs, false)
    }

    @Synchronized private fun fadeTo(target: Float, durationMs: Long, pauseAtEnd: Boolean) {
        val media = player ?: return
        fadeTask?.let { fadeHandler.removeCallbacks(it) }
        val from = currentVolume
        val startedAt = SystemClock.uptimeMillis()
        val duration = durationMs.coerceAtLeast(1L)
        val task = object : Runnable {
            override fun run() {
                synchronized(this@ArcadeAudio) {
                    if (player !== media) return
                    val progress = ((SystemClock.uptimeMillis() - startedAt).toFloat() / duration).coerceIn(0f, 1f)
                    val volume = from + (target - from) * progress
                    currentVolume = volume
                    runCatching { media.setVolume(volume, volume) }
                    if (progress < 1f) {
                        fadeHandler.postDelayed(this, 16L)
                    } else {
                        fadeTask = null
                        if (pauseAtEnd && target == 0f) runCatching { media.pause() }
                    }
                    Unit
                }
            }
        }
        fadeTask = task
        fadeHandler.post(task)
    }

    @Synchronized fun stopMusic() {
        generation++
        loading = false
        mutedForGameplay = true
        fadeTask?.let { fadeHandler.removeCallbacks(it) }
        fadeTask = null
        runCatching { player?.stop(); player?.release() }
        player = null
        currentTrack = null
        currentVolume = 0f
    }

    /** Short distinct UI confirmations; deliberately not called for focus or D-pad movement. */
    @Synchronized fun confirmSound() {
        playUiTone(ToneGenerator.TONE_PROP_ACK, 78)
    }

    @Synchronized fun backSound() {
        playUiTone(ToneGenerator.TONE_PROP_NACK, 105)
    }

    @Synchronized fun uiSound(important: Boolean = true) {
        if (important) confirmSound()
    }

    private fun playUiTone(tone: Int, durationMs: Int) {
        runCatching {
            if (tones == null) tones = ToneGenerator(AudioManager.STREAM_MUSIC, 48)
            tones?.startTone(tone, durationMs)
        }
    }

    @Synchronized fun release() {
        stopMusic()
        runCatching { tones?.release() }
        tones = null
    }
}
