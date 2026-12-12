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
 * Launcher soundtrack sourced from nullrights.com.
 * Track: "Summer Park - 8bit tune (loop)" by Scribe.
 * Source listing: https://nullrights.com/track/c0s6f5mrta
 * License: CC0 1.0 (public domain dedication).
 */
object ArcadeAudio {
    private const val TRACK_URL = "https://nullrights.com/download/c0s6f5mrta"
    private const val TRACK_FILE = "nas-arcade-menu-theme.mp3"

    @Volatile private var loading = false
    @Volatile private var generation = 0
    private var player: MediaPlayer? = null
    private var tones: ToneGenerator? = null

    @Synchronized fun startMusic(context: Context) {
        if (loading || player?.isPlaying == true) return
        loading = true
        val request = ++generation
        val app = context.applicationContext
        Thread({
            var downloaded: File? = null
            try {
                val cache = File(app.filesDir, TRACK_FILE)
                if (!cache.isFile || cache.length() < 16_000L) {
                    val connection = (URL(TRACK_URL).openConnection() as HttpURLConnection).apply {
                        connectTimeout = 15000
                        readTimeout = 30000
                        instanceFollowRedirects = true
                        requestMethod = "GET"
                        setRequestProperty("User-Agent", "NAS-Arcade/1.0 (Android TV)")
                    }
                    try {
                        connection.connect()
                        check(connection.responseCode in 200..299) { "Music server returned HTTP ${connection.responseCode}" }
                        val temp = File(app.cacheDir, TRACK_FILE + ".part")
                        connection.inputStream.use { input ->
                            temp.outputStream().use { output -> input.copyTo(output) }
                        }
                        check(temp.length() > 16_000L) { "Downloaded soundtrack is empty or incomplete" }
                        if (cache.exists()) cache.delete()
                        check(temp.renameTo(cache)) { "Could not cache soundtrack" }
                    } finally {
                        connection.disconnect()
                    }
                }
                downloaded = cache
                synchronized(this) {
                    if (request != generation) return@Thread
                }
                val media = MediaPlayer()
                media.setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                media.setDataSource(cache.absolutePath)
                media.isLooping = true
                media.setVolume(0.85f, 0.85f)
                media.setOnErrorListener { mp, _, _ ->
                    runCatching { mp.reset(); mp.release() }
                    synchronized(this) { if (player === mp) player = null }
                    true
                }
                media.prepare()
                synchronized(this) {
                    if (request != generation) {
                        media.release()
                        return@Thread
                    }
                    player?.release()
                    player = media
                    media.start()
                    loading = false
                }
            } catch (_: Throwable) {
                synchronized(this) {
                    if (request == generation) loading = false
                }
            }
        }, "NASArcadeMusicDownload").apply { isDaemon = true; start() }
    }

    @Synchronized fun stopMusic() {
        generation++
        loading = false
        runCatching { player?.stop(); player?.release() }
        player = null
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
