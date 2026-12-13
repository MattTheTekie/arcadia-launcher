package tv.nasarcade

import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.zip.ZipInputStream
import java.util.concurrent.Executors

data class FlashpointGame(
    val id: String, val title: String, val developer: String, val description: String,
    val launchCommand: String, val gameZipUrl: String, val platform: String, val tags: String
)

class FlashpointActivity : AppCompatActivity() {
    private val io = Executors.newSingleThreadExecutor()
    private lateinit var query: EditText
    private lateinit var results: LinearLayout
    private lateinit var status: TextView
    private var currentResults: List<FlashpointGame> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(22, 16, 22, 12)
            setBackgroundColor(Color.rgb(7, 10, 18))
        }
        val heading = TextView(this).apply {
            text = "FLASHPOINT ARCADE"
            textSize = 20f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.rgb(63, 232, 211))
        }
        root.addView(heading)
        val subtitle = TextView(this).apply {
            text = "SEARCH THE FLASHPOINT ARCHIVE • DOWNLOAD • PLAY"
            textSize = 10f
            setTextColor(Color.LTGRAY)
            setPadding(0, 5, 0, 12)
        }
        root.addView(subtitle)
        query = EditText(this).apply {
            hint = "Search Flash games"
            setSingleLine(true)
            textSize = 16f
            setTextColor(Color.WHITE)
            setHintTextColor(Color.GRAY)
            setPadding(14, 8, 14, 8)
            setBackgroundColor(Color.rgb(25, 34, 48))
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
        }
        root.addView(query, LinearLayout.LayoutParams(-1, 50))
        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val search = Button(this).apply {
            text = "SEARCH"
            setOnClickListener { searchGames(query.text.toString()) }
        }
        actions.addView(search, LinearLayout.LayoutParams(0, 48, 1f))
        val popular = Button(this).apply {
            text = "POPULAR FLASH"
            setOnClickListener { query.setText(""); searchGames("") }
        }
        actions.addView(popular, LinearLayout.LayoutParams(0, 48, 1f))
        root.addView(actions)
        status = TextView(this).apply {
            text = "Search the Flashpoint catalogue. Games are downloaded only when you choose one."
            setTextColor(Color.rgb(175, 190, 205))
            textSize = 12f
            setPadding(2, 10, 2, 10)
        }
        root.addView(status)
        val scroll = ScrollView(this)
        results = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(results)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
        query.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH) {
                searchGames(query.text.toString()); true
            } else false
        }
        searchGames("")
    }

    private fun searchGames(raw: String) {
        status.text = "Searching Flashpoint…"
        results.removeAllViews()
        io.execute {
            val outcome = runCatching {
                val words = raw.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
                    .joinToString(" ") { "\"${it.replace("\"", "")}\"" }
                val searchQuery = if (words.isBlank()) "platform:Flash" else "$words platform:Flash"
                val url = "https://flashpointarchive.org/api/search?query=" +
                    URLEncoder.encode(searchQuery, "UTF-8") + "&limit=100"
                val json = JSONObject(httpText(url))
                val array = json.optJSONArray("games") ?: throw IllegalStateException("Flashpoint returned an unreadable search response.")
                val games = ArrayList<FlashpointGame>()
                for (i in 0 until array.length()) {
                    val g = array.optJSONObject(i) ?: continue
                    val id = g.optString("id")
                    val title = g.optString("title")
                    if (id.isBlank() || title.isBlank()) continue
                    val data = g.optJSONArray("gameData")
                    var newest: JSONObject? = null
                    if (data != null) for (n in 0 until data.length()) {
                        val d = data.optJSONObject(n) ?: continue
                        if (newest == null || d.optString("dateAdded") > newest!!.optString("dateAdded")) newest = d
                    }
                    val launch = newest?.optString("launchCommand").orEmpty()
                        .ifBlank { g.optString("legacyLaunchCommand") }
                    val platform = g.optJSONArray("platforms")?.let { p ->
                        (0 until p.length()).mapNotNull { p.optJSONObject(it)?.optString("name") }.joinToString(", ")
                    }.orEmpty().ifBlank { "Flash" }
                    val tags = g.optJSONArray("tags")?.let { t ->
                        (0 until t.length()).mapNotNull { t.optJSONObject(it)?.optString("name") }.joinToString(" • ")
                    }.orEmpty()
                    val zipUrl = newest?.let { d ->
                        val date = d.optString("dateAdded")
                        val millis = dateToMillis(date)
                        if (millis > 0L) "https://download.unstable.life/gib-roms/Games/$id-$millis.zip" else ""
                    }.orEmpty()
                    // Legacy loose SWFs are not GameZIPs; list them only when a safe SWF URL is available.
                    val legacy = launch.startsWith("https://") && launch.substringBefore('?').endsWith(".swf", true)
                    if (zipUrl.isBlank() && !legacy) continue
                    games += FlashpointGame(id, title, g.optString("developer"), g.optString("originalDescription"),
                        launch, zipUrl, platform, tags)
                }
                games
            }
            runOnUiThread {
                if (outcome.isSuccess) {
                    currentResults = outcome.getOrDefault(emptyList())
                    status.text = "${currentResults.size} playable Flashpoint entries found on this page."
                    currentResults.forEach { addGameRow(it) }
                    if (currentResults.isEmpty()) status.text = "No downloadable Flash games found. Try another search."
                } else status.text = "Flashpoint search failed: ${outcome.exceptionOrNull()?.message ?: "network error"}"
            }
        }
    }

    private fun addGameRow(game: FlashpointGame) {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(16, 12, 16, 12)
            setBackgroundColor(Color.rgb(18, 27, 42))
            isFocusable = true
            isFocusableInTouchMode = true
        }
        val title = TextView(this).apply {
            text = game.title
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
        }
        card.addView(title)
        val meta = TextView(this).apply {
            text = listOf(game.developer, game.platform).filter { it.isNotBlank() }.joinToString(" • ")
            textSize = 11f
            setTextColor(Color.rgb(63, 210, 205))
            setPadding(0, 4, 0, 4)
        }
        card.addView(meta)
        if (game.description.isNotBlank()) card.addView(TextView(this).apply {
            text = game.description.take(220)
            textSize = 11f
            setTextColor(Color.rgb(180, 190, 205))
            maxLines = 3
        })
        if (game.tags.isNotBlank()) card.addView(TextView(this).apply {
            text = game.tags.take(180)
            textSize = 10f
            setTextColor(Color.rgb(130, 150, 170))
            setPadding(0, 4, 0, 2)
        })
        val play = Button(this).apply {
            text = "DOWNLOAD & PLAY"
            setOnClickListener { downloadAndPlay(game) }
        }
        card.addView(play, LinearLayout.LayoutParams(-1, 46))
        results.addView(card, LinearLayout.LayoutParams(-1, -2).apply {
            bottomMargin = (9 * resources.displayMetrics.density).toInt()
        })
    }

    private fun downloadAndPlay(game: FlashpointGame) {
        status.text = "Downloading ${game.title} from Flashpoint…"
        io.execute {
            val outcome = runCatching {
                val dir = File(filesDir, "flashpoint/${game.id}").apply { mkdirs() }
                val swf: File
                if (game.gameZipUrl.isNotBlank()) {
                    val zipFile = File(cacheDir, "${game.id}.zip")
                    download(game.gameZipUrl, zipFile)
                    swf = extractGameZip(zipFile, dir, game.launchCommand)
                    zipFile.delete()
                } else {
                    val name = game.launchCommand.substringAfterLast('/').substringBefore('?').ifBlank { "game.swf" }
                    swf = File(dir, name)
                    download(game.launchCommand, swf)
                }
                swf
            }
            runOnUiThread {
                if (outcome.isSuccess) {
                    val file = outcome.getOrThrow()
                    status.text = "Ready: ${game.title}"
                    startActivity(Intent(this, FlashGameActivity::class.java).apply {
                        putExtra("title", game.title)
                        putExtra("swfPath", file.absolutePath)
                    })
                } else status.text = "Download failed: ${outcome.exceptionOrNull()?.message ?: "unknown error"}"
            }
        }
    }

    private fun extractGameZip(zip: File, destination: File, launch: String): File {
        val targetSuffix = launch.substringAfter("://", launch).substringBefore('?').trimStart('/')
        var firstSwf: File? = null
        var chosen: File? = null
        var total = 0L
        ZipInputStream(BufferedInputStream(zip.inputStream())).use { input ->
            while (true) {
                val entry = input.nextEntry ?: break
                val name = entry.name.replace('\\', '/')
                if (name.startsWith("/") || name.split('/').any { it == ".." }) continue
                if (!name.startsWith("content/") || entry.isDirectory) continue
                val out = File(destination, name.removePrefix("content/")).canonicalFile
                if (!out.path.startsWith(destination.canonicalPath + File.separator)) continue
                out.parentFile?.mkdirs()
                FileOutputStream(out).use { output ->
                    val buffer = ByteArray(32 * 1024)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        total += count
                        if (total > 768L * 1024L * 1024L) throw IllegalStateException("Game archive exceeds the 768 MB safety limit.")
                        output.write(buffer, 0, count)
                    }
                }
                if (out.extension.equals("swf", true)) {
                    if (firstSwf == null) firstSwf = out
                    val normalized = name.removePrefix("content/")
                    if (targetSuffix.isNotBlank() && (normalized.endsWith(targetSuffix, true) ||
                        normalized.endsWith(targetSuffix.substringAfter('/', targetSuffix), true))) chosen = out
                }
                input.closeEntry()
            }
        }
        return chosen ?: firstSwf ?: throw IllegalStateException("This Flashpoint archive contains no SWF entry file.")
    }

    private fun download(address: String, file: File) {
        val connection = (URL(address).openConnection() as HttpURLConnection).apply {
            connectTimeout = 20000
            readTimeout = 60000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "NAS-Arcade/0.12")
        }
        try {
            if (connection.responseCode !in 200..299) throw IllegalStateException("Server returned HTTP ${connection.responseCode}")
            connection.inputStream.use { input ->
                file.outputStream().use { output ->
                    val buffer = ByteArray(32 * 1024)
                    var total = 0L
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        total += n
                        if (total > 1024L * 1024L * 1024L) throw IllegalStateException("Download exceeds 1 GB safety limit.")
                        output.write(buffer, 0, n)
                    }
                }
            }
        } finally { connection.disconnect() }
    }

    private fun httpText(address: String): String {
        val connection = (URL(address).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15000
            readTimeout = 25000
            setRequestProperty("User-Agent", "NAS-Arcade/0.12")
        }
        try {
            if (connection.responseCode !in 200..299) throw IllegalStateException("HTTP ${connection.responseCode}")
            return connection.inputStream.bufferedReader().use { it.readText() }
        } finally { connection.disconnect() }
    }

    private fun dateToMillis(value: String): Long {
        val utc = TimeZone.getTimeZone("UTC")
        val withMillis = runCatching {
            SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS", Locale.US).apply { timeZone = utc }
                .parse(value.take(23))?.time
        }.getOrNull()
        if (withMillis != null) return withMillis
        return runCatching {
            SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).apply { timeZone = utc }
                .parse(value.take(19))?.time ?: 0L
        }.getOrDefault(0L)
    }

    override fun onDestroy() {
        io.shutdownNow()
        super.onDestroy()
    }
}
