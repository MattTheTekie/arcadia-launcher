package tv.nasarcade

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.MediaMetadataRetriever
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import org.jsoup.nodes.Element

/**
 * Rotating launcher soundtrack from NullRights' public CC0 chiptune catalogue.
 * Each catalogue entry is dedicated to CC0 1.0; downloads are cached locally.
 */
object ArcadeAudio {
    private data class Track(val id: String, val title: String, val artist: String)

    private val fallbackTracks = listOf(
        Track("c0s6f5mrta", "Summer Park - 8bit tune (loop)", "Scribe"),
        Track("zdspb89csg", "Drozerix - Computer Adventures", "Drozerix"),
        Track("v0q3hsvhlz", "Retro", "Unknown artist"),
        Track("9wkenesrgo", "Melodic Power Track C64 Style", "skrjablin"),
        Track("z8qduohv73", "Melodic Adventure Theme and Rhythmic Variation C64 Style", "skrjablin")
    )
    @Volatile private var tracks: List<Track> = fallbackTracks
    // A process-lifetime shuffle bag: each catalogue track is attempted once
    // before the bag is refilled. Reopening the app starts a fresh shuffle cycle.
    private val trackQueue = mutableListOf<Track>()
    private val playedTrackIds = mutableSetOf<String>()
    private var shuffleCycleInitialized = false

    private fun addUnseenTracksToQueue(catalogue: List<Track>) {
        trackQueue.removeAll { it.id in playedTrackIds }
        val queued = trackQueue.mapTo(mutableSetOf()) { it.id }
        catalogue.filter { it.id !in playedTrackIds && it.id !in queued }
            .shuffled()
            .let(trackQueue::addAll)
    }

    private fun nextShuffleBatch(): List<Track> {
        if (!shuffleCycleInitialized) {
            shuffleCycleInitialized = true
            addUnseenTracksToQueue(tracks)
        }
        if (trackQueue.isEmpty()) {
            playedTrackIds.clear()
            addUnseenTracksToQueue(tracks)
        }
        val batch = trackQueue.toList()
        trackQueue.clear()
        return batch
    }
    private const val CATALOG_URL = "https://nullrights.com/genre/chiptune"
    private const val DOWNLOAD_BASE = "https://nullrights.com/download/"
    private const val CATALOG_CACHE_NAME = "nas-arcade-chiptune-catalog.json"
    @Volatile private var catalogueRefreshRunning = false

    private fun cachedCatalogue(app: Context) {
        val cache = File(app.filesDir, CATALOG_CACHE_NAME)
        if (!cache.isFile) return
        runCatching {
            val root = JSONObject(cache.readText())
            val entries = root.getJSONArray("tracks")
            val loaded = (0 until entries.length()).mapNotNull { index ->
                val item = entries.optJSONObject(index) ?: return@mapNotNull null
                val id = item.optString("id")
                val title = item.optString("title")
                if (id.isBlank() || title.isBlank()) null
                else Track(id, title, item.optString("artist", "Unknown artist"))
            }.distinctBy { it.id }
            if (loaded.size > 5) {
                tracks = loaded
                addUnseenTracksToQueue(loaded)
            }
        }
    }

    /** Load the last good catalogue immediately, then refresh it once at launcher boot. */
    fun refreshCatalogueOnBoot(context: Context) {
        val app = context.applicationContext
        appFilesDirectoryForCleanup = app.filesDir
        appCacheDirectoryForCleanup = app.cacheDir
        cachedCatalogue(app)
        refreshCatalogue(app)
    }

    private fun refreshCatalogue(app: Context) {
        synchronized(this) {
            if (catalogueRefreshRunning) return
            catalogueRefreshRunning = true
        }
        Thread({
            try {
                val pool = Executors.newFixedThreadPool(8)
                val pages = try {
                    (1..47).map { page ->
                        java.util.concurrent.Callable {
                            val url = if (page == 1) CATALOG_URL else "$CATALOG_URL?page=$page"
                            val connection = (URL(url).openConnection() as HttpURLConnection).apply {
                                connectTimeout = 7000
                                readTimeout = 10000
                                instanceFollowRedirects = true
                                setRequestProperty("User-Agent", "NAS-Arcade/1.0 (Android TV)")
                            }
                            try {
                                connection.connect()
                                if (connection.responseCode !in 200..299) return@Callable emptyList<Track>()
                                val document = connection.inputStream.use { Jsoup.parse(it, "UTF-8", url) }
                                document.select("a[href^=/track/]").mapNotNull { link ->
                                    val id = link.attr("href").substringAfterLast('/').trim()
                                    val title = link.text().trim()
                                    if (id.isBlank() || title.isBlank()) null
                                    else {
                                        var parent: Element? = link
                                        var artist = "Unknown artist"
                                        repeat(5) {
                                            parent = parent?.parent()
                                            val candidate = parent?.select("a[href^=/artist/], a[href^=/creator/]")
                                                ?.firstOrNull()?.text()?.trim()
                                            if (!candidate.isNullOrBlank() && candidate != title) artist = candidate
                                        }
                                        Track(id, title, artist)
                                    }
                                }
                            } finally {
                                connection.disconnect()
                            }
                        }
                    }.let { pool.invokeAll(it).flatMap { future -> runCatching { future.get() }.getOrDefault(emptyList()) } }
                } finally {
                    pool.shutdownNow()
                }
                val catalogue = pages.distinctBy { it.id }
                if (catalogue.size >= 20) {
                    val json = JSONObject().put("tracks", JSONArray().apply {
                        catalogue.forEach { track ->
                            put(JSONObject().put("id", track.id).put("title", track.title).put("artist", track.artist))
                        }
                    })
                    val temp = File(app.cacheDir, "$CATALOG_CACHE_NAME.tmp")
                    temp.writeText(json.toString())
                    val target = File(app.filesDir, CATALOG_CACHE_NAME)
                    if (target.exists()) target.delete()
                    if (temp.renameTo(target)) {
                        synchronized(this) {
                            tracks = catalogue
                            addUnseenTracksToQueue(catalogue)
                        }
                    }
                }
            } catch (_: Throwable) {
                // Keep the bundled fallback catalogue and retry on the next launcher start.
            } finally {
                synchronized(this) { catalogueRefreshRunning = false }
            }
        }, "NASArcadeMusicCatalogue").apply { isDaemon = true; start() }
    }

    /** Download the next queued song while the current song is playing. */
    private fun preloadNextTrack(app: Context, request: Int) {
        val next = synchronized(this) { trackQueue.firstOrNull() } ?: return
        val cache = File(app.filesDir, "nas-arcade-${next.id}.audio")
        if (cache.isFile && cache.length() >= 12_000L) return
        Thread({
            try {
                // Re-check after starting the worker so overlapping preload requests stay harmless.
                if (synchronized(this@ArcadeAudio) { request != generation }) return@Thread
                if (cache.isFile && cache.length() >= 12_000L) return@Thread
                val connection = (URL(DOWNLOAD_BASE + next.id).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 15000
                    readTimeout = 30000
                    instanceFollowRedirects = true
                    requestMethod = "GET"
                    setRequestProperty("User-Agent", "NAS-Arcade/1.0 (Android TV)")
                    setRequestProperty("Referer", CATALOG_URL)
                }
                try {
                    connection.connect()
                    check(connection.responseCode in 200..299) { "Soundtrack preload failed: HTTP ${connection.responseCode}" }
                    val temp = File(app.cacheDir, "nas-arcade-${next.id}.preload.part")
                    connection.inputStream.use { input -> temp.outputStream().use { output -> input.copyTo(output) } }
                    check(temp.length() > 12_000L) { "Soundtrack preload was incomplete" }
                    if (synchronized(this@ArcadeAudio) { request != generation }) {
                        temp.delete()
                        return@Thread
                    }
                    if (cache.exists()) cache.delete()
                    check(temp.renameTo(cache)) { "Could not cache preloaded soundtrack" }
                } finally {
                    connection.disconnect()
                }
            } catch (_: Throwable) {
                // Normal playback retries the download if preloading could not finish.
            }
        }, "NASArcadeMusicPreload").apply { isDaemon = true; start() }
    }

    @Volatile private var loading = false
    @Volatile private var generation = 0
    @Volatile private var currentTrack: Track? = null
    private var player: MediaPlayer? = null
    private var fallbackPlayer: AudioTrack? = null
    @Volatile private var trackListener: ((String, String) -> Unit)? = null
    private val fadeHandler = Handler(Looper.getMainLooper())
    private var fadeTask: Runnable? = null
    private var currentVolume = 0f
    private var fallbackVolume = 0f
    @Volatile private var mutedForGameplay = false
    @Volatile private var appFilesDirectoryForCleanup: File? = null
    @Volatile private var appCacheDirectoryForCleanup: File? = null
    @Volatile private var hasPlayedRemoteTrack = false
    private const val MUSIC_VOLUME = 0.72f

    /** Start an original synthesized chiptune immediately, so the boot screen is never silent. */
    @Synchronized private fun startFallbackMusic() {
        val existing = fallbackPlayer
        if (existing != null) {
            // Resume only a track that was deliberately paused (e.g. entering gameplay).
            // A soundtrack that has naturally finished must stay finished, not restart.
            if (existing.playState == AudioTrack.PLAYSTATE_PAUSED) {
                runCatching {
                    // A fresh foreground starts this one-shot theme at its beginning.
                    existing.setLoopPoints(0, 0, 0)
                    existing.setPlaybackHeadPosition(0)
                    existing.setVolume(0f)
                    existing.play()
                    fallbackVolume = 0f
                }
            }
            return
        }
        runCatching {
            val sampleRate = 22050
            val seconds = 8
            val samples = ShortArray(sampleRate * seconds)
            // A short, one-shot retro arpeggio in C major; it must never loop.
            val melody = intArrayOf(523, 659, 784, 659, 587, 698, 880, 698,
                523, 659, 784, 988, 880, 784, 659, 587)
            val bass = intArrayOf(131, 165, 196, 147)
            val samplesPerStep = sampleRate / 2
            for (i in samples.indices) {
                val step = (i / samplesPerStep) % melody.size
                val within = i % samplesPerStep
                val t = i.toDouble() / sampleRate
                val leadHz = melody[step]
                val bassHz = bass[(step / 4) % bass.size]
                val lead = if ((t * leadHz) % 1.0 < 0.5) 1.0 else -1.0
                val low = if ((t * bassHz) % 1.0 < 0.5) 1.0 else -1.0
                val fadeIn = minOf(1.0, within / (sampleRate * 0.025))
                val fadeOut = minOf(1.0, (samplesPerStep - within).toDouble() / (sampleRate * 0.045))
                val envelope = fadeIn * fadeOut
                samples[i] = ((lead * 0.13 + low * 0.055) * envelope * Short.MAX_VALUE).toInt().toShort()
            }
            val audio = AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build())
                .setAudioFormat(AudioFormat.Builder()
                    .setSampleRate(sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .build())
                .setBufferSizeInBytes(samples.size * 2)
                .setTransferMode(AudioTrack.MODE_STATIC)
                .build()
            audio.write(samples, 0, samples.size)
            // The fallback cue is retained only as an unused helper; never loop or play it.
            audio.setPlaybackHeadPosition(0)
            audio.setVolume(0f)
            audio.play()
            fallbackPlayer = audio
            fallbackVolume = 0f
        }
    }

    @Synchronized private fun stopFallbackMusic() {
        runCatching { fallbackPlayer?.pause(); fallbackPlayer?.flush(); fallbackPlayer?.release() }
        fallbackPlayer = null
        fallbackVolume = 0f
    }

    @Synchronized fun startMusic(context: Context) {
        mutedForGameplay = false
        val existing = player
        if (existing != null) {
            if (!existing.isPlaying) runCatching { existing.start() }
            fadeTo(MUSIC_VOLUME, 850L, false)
            return
        }
        // Stay silent during cold startup; do not play a short fallback cue while
        // the first full catalogue track is being downloaded and prepared.
        if (loading) return
        loading = true
        val request = ++generation
        val app = context.applicationContext
        appFilesDirectoryForCleanup = app.filesDir
        appCacheDirectoryForCleanup = app.cacheDir
        cachedCatalogue(app)
        refreshCatalogue(app)
        val candidates = nextShuffleBatch()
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
                            if (synchronized(this@ArcadeAudio) { request != generation }) {
                                temp.delete()
                                return@Thread
                            }
                            if (cache.exists()) cache.delete()
                            check(temp.renameTo(cache)) { "Could not cache soundtrack" }
                        } finally {
                            connection.disconnect()
                        }
                    }

                    val metadata = MediaMetadataRetriever()
                    val durationMs = try {
                        metadata.setDataSource(cache.absolutePath)
                        metadata.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                    } finally {
                        runCatching { metadata.release() }
                    }
                    check(durationMs >= 20_000L) { "Downloaded track is not a complete audio recording" }

                    val prepared = MediaPlayer().apply {
                        setAudioAttributes(
                            AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_MEDIA)
                                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                                .build()
                        )
                        setDataSource(cache.absolutePath)
                        // Advance through the shuffled catalogue instead of repeating one song.
                        isLooping = false
                        setVolume(0f, 0f)
                        prepare()
                    }
                    fun advanceAfterTrack() {
                        synchronized(this@ArcadeAudio) {
                            if (player === prepared) {
                                runCatching { prepared.release() }
                                player = null
                                currentTrack = null
                                currentVolume = 0f
                                loading = false
                                if (!mutedForGameplay) startMusic(app)
                            }
                        }
                    }
                    prepared.setOnCompletionListener { advanceAfterTrack() }
                    prepared.setOnErrorListener { _, _, _ ->
                        advanceAfterTrack()
                        true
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
                        hasPlayedRemoteTrack = true
                        playedTrackIds.add(track.id)
                        publishTrack(track)
                        addUnseenTracksToQueue(candidates.drop(index + 1))
                        // Fetch the following song during this one, so the next transition
                        // can prepare from local storage instead of waiting on the network.
                        preloadNextTrack(app, request)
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
                    synchronized(this) {
                        playedTrackIds.add(track.id)
                        trackQueue.removeAll { it.id in playedTrackIds }
                    }
                    // Don't retry a broken track during this app session; keep cycling through the rest.
                }
            }
            synchronized(this) { if (request == generation) loading = false }
        }, "NASArcadeMusicDownload").apply { isDaemon = true; start() }
    }

    @Synchronized fun setTrackListener(listener: ((String, String) -> Unit)?) {
        trackListener = listener
        currentTrack?.let { publishTrack(it) }
    }

    private fun publishTrack(track: Track) {
        fadeHandler.post { trackListener?.invoke(track.title, track.artist) }
    }

    /** Fade the launcher soundtrack down and pause it without discarding the cached player. */
    @Synchronized fun fadeOut(durationMs: Long = 650L) {
        mutedForGameplay = true
        fadeTo(0f, durationMs, true)
    }

    /** Resume the same track after gameplay or an external emulator returns. */
    @Synchronized fun fadeIn(durationMs: Long = 850L) {
        mutedForGameplay = false
        val media = player
        if (media != null) {
            if (!media.isPlaying) runCatching { media.start() }
        } else {
            startFallbackMusic()
        }
        fadeTo(MUSIC_VOLUME, durationMs, false)
    }

    @Synchronized private fun fadeTo(target: Float, durationMs: Long, pauseAtEnd: Boolean) {
        val media = player
        val fallback = fallbackPlayer
        if (media == null && fallback == null) return
        fadeTask?.let { fadeHandler.removeCallbacks(it) }
        val mediaFrom = currentVolume
        val fallbackFrom = fallbackVolume
        val fallbackTarget = if (media != null) 0f else target
        val startedAt = SystemClock.uptimeMillis()
        val duration = durationMs.coerceAtLeast(1L)
        val task = object : Runnable {
            override fun run() {
                synchronized(this@ArcadeAudio) {
                    if (player !== media || fallbackPlayer !== fallback) return
                    val progress = ((SystemClock.uptimeMillis() - startedAt).toFloat() / duration).coerceIn(0f, 1f)
                    val mediaVolume = mediaFrom + (target - mediaFrom) * progress
                    val fallbackNow = fallbackFrom + (fallbackTarget - fallbackFrom) * progress
                    currentVolume = mediaVolume
                    fallbackVolume = fallbackNow
                    if (media != null) runCatching { media.setVolume(mediaVolume, mediaVolume) }
                    if (fallback != null) runCatching { fallback.setVolume(fallbackNow) }
                    if (progress < 1f) {
                        fadeHandler.postDelayed(this, 16L)
                    } else {
                        fadeTask = null
                        if (pauseAtEnd && target == 0f) {
                            runCatching { media?.pause() }
                            runCatching { fallback?.pause() }
                        } else if (media != null && fallback != null && fallbackTarget == 0f) {
                            stopFallbackMusic()
                        }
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
        stopFallbackMusic()
        currentTrack = null
        currentVolume = 0f
        fallbackVolume = 0f
        trackQueue.clear()
        playedTrackIds.clear()
        shuffleCycleInitialized = false
        // Soundtrack audio is session-only: remove completed and preloaded tracks
        // when the launcher closes, while leaving the catalogue metadata intact.
        runCatching {
            appFilesDirectoryForCleanup?.listFiles()?.filter {
                it.isFile && it.name.startsWith("nas-arcade-") && it.name.endsWith(".audio")
            }?.forEach { it.delete() }
            appCacheDirectoryForCleanup?.listFiles()?.filter {
                it.isFile && it.name.startsWith("nas-arcade-") && (it.name.endsWith(".part") || it.name.endsWith(".preload.part"))
            }?.forEach { it.delete() }
        }
    }

    /** Short synthesized chiptune sweeps for explicit OK/back actions; D-pad focus stays silent. */
    @Synchronized fun confirmSound() {
        playUiSweep(520.0, 920.0, 92)
    }

    @Synchronized fun backSound() {
        playUiSweep(720.0, 310.0, 118)
    }

    @Synchronized fun uiSound(important: Boolean = true) {
        if (important) confirmSound()
    }

    private fun playUiSweep(startHz: Double, endHz: Double, durationMs: Int) {
        runCatching {
            val sampleRate = 44100
            val count = (sampleRate * durationMs / 1000).coerceAtLeast(1)
            val pcm = ShortArray(count)
            for (i in pcm.indices) {
                val progress = i.toDouble() / count
                val frequency = startHz + (endHz - startHz) * progress
                val phase = 2.0 * Math.PI * frequency * i / sampleRate
                val envelope = minOf(1.0, i / (sampleRate * 0.006)) *
                    minOf(1.0, (count - i).toDouble() / (sampleRate * 0.022))
                val wave = kotlin.math.sin(phase) * 0.72 + kotlin.math.sin(phase * 2.0) * 0.18
                pcm[i] = (wave * envelope * 15000.0).toInt().coerceIn(-32768, 32767).toShort()
            }
            val audio = AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build())
                .setAudioFormat(AudioFormat.Builder()
                    .setSampleRate(sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .build())
                .setBufferSizeInBytes(pcm.size * 2)
                .setTransferMode(AudioTrack.MODE_STATIC)
                .build()
            audio.write(pcm, 0, pcm.size)
            audio.setVolume(1f)
            audio.play()
            fadeHandler.postDelayed({
                runCatching { if (audio.playState == AudioTrack.PLAYSTATE_PLAYING) audio.stop() }
                runCatching { audio.release() }
            }, durationMs.toLong() + 100L)
        }
    }

    @Synchronized fun release() {
        stopMusic()
    }
}
