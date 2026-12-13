package tv.nasarcade

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.ToneGenerator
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
    private const val CATALOG_URL = "https://nullrights.com/genre/chiptune"
    private const val DOWNLOAD_BASE = "https://nullrights.com/download/"

    @Volatile private var loading = false
    @Volatile private var generation = 0
    @Volatile private var currentTrack: Track? = null
    private var player: MediaPlayer? = null
    private var tones: ToneGenerator? = null

    @Synchronized fun startMusic(context: Context) {
        if (loading || player?.isPlaying == true) return
        loading = true
        val request = ++generation
        val app = context.applicationContext
        Thread({
            for (track in tracks.shuffled()) {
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
                        isLooping = true
                        setVolume(0.78f, 0.78f)
                        prepare()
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
                        prepared.start()
                        loading = false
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

    @Synchronized fun stopMusic() {
        generation++
        loading = false
        runCatching { player?.stop(); player?.release() }
        player = null
        currentTrack = null
    }

    @Synchronized fun uiSound(important: Boolean = false) {
        runCatching {
            if (tones == null) tones = ToneGenerator(AudioManager.STREAM_MUSIC, 35)
            tones?.startTone(
                if (important) ToneGenerator.TONE_PROP_ACK else ToneGenerator.TONE_PROP_BEEP,
                if (important) 110 else 55
            )
        }
    }

    @Synchronized fun release() {
        stopMusic()
        runCatching { tones?.release() }
        tones = null
    }
}
