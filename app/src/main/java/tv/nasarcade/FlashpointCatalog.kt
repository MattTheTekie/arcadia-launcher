package tv.nasarcade

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/** Flashpoint's live catalogue adapter. Search results become normal library rows. */
object FlashpointCatalog {
    fun search(rawQuery: String): List<Game> {
        val words = rawQuery.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
            .joinToString(" ") { it.replace("\"", "") }
        val query = if (words.isBlank()) "platform:Flash" else "$words platform:Flash"
        val address = "https://flashpointarchive.org/api/search?query=" +
            URLEncoder.encode(query, "UTF-8") + "&limit=100"
        val connection = (URL(address).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15000
            readTimeout = 30000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "NAS-Arcade/0.13 (Android TV)")
            setRequestProperty("Accept", "application/json")
        }
        try {
            if (connection.responseCode !in 200..299) {
                throw IllegalStateException("Flashpoint search returned HTTP ${connection.responseCode}")
            }
            val json = connection.inputStream.bufferedReader().use { JSONObject(it.readText()) }
            val games = json.optJSONArray("games")
                ?: throw IllegalStateException("Flashpoint returned an unsupported search response.")
            val results = ArrayList<Game>()
            for (index in 0 until games.length()) {
                val item = games.optJSONObject(index) ?: continue
                val id = item.optString("id")
                val title = item.optString("title")
                if (id.isBlank() || title.isBlank()) continue
                val gameData = item.optJSONArray("gameData")
                var newest: JSONObject? = null
                if (gameData != null) {
                    for (n in 0 until gameData.length()) {
                        val entry = gameData.optJSONObject(n) ?: continue
                        if (newest == null || entry.optString("dateAdded") > newest!!.optString("dateAdded")) {
                            newest = entry
                        }
                    }
                }
                val launch = newest?.optString("launchCommand").orEmpty()
                    .ifBlank { item.optString("legacyLaunchCommand") }
                val zipUrl = newest?.let { entry ->
                    val millis = dateToMillis(entry.optString("dateAdded"))
                    if (millis > 0L) "https://download.unstable.life/gib-roms/Games/$id-$millis.zip" else ""
                }.orEmpty()
                val directSwf = launch.startsWith("https://") &&
                    launch.substringBefore('?').endsWith(".swf", true)
                if (zipUrl.isBlank() && !directSwf) continue
                val tags = item.optJSONArray("tags")?.let { array ->
                    (0 until array.length()).mapNotNull { array.optJSONObject(it)?.optString("name") }
                        .filter { it.isNotBlank() }.joinToString(" • ")
                }.orEmpty()
                results += Game(
                    title = title,
                    system = "Flashpoint",
                    remoteRomPath = "flashpoint://$id",
                    coreId = "ruffle",
                    flashpointZipUrl = zipUrl,
                    flashpointLaunchCommand = launch,
                    flashpointDeveloper = item.optString("developer"),
                    flashpointDescription = item.optString("originalDescription"),
                    flashpointTags = tags
                )
            }
            return results.distinctBy { it.remoteRomPath }.sortedBy { it.title.lowercase(Locale.ROOT) }
        } finally {
            connection.disconnect()
        }
    }

    private fun dateToMillis(value: String): Long {
        val utc = TimeZone.getTimeZone("UTC")
        val formats = listOf("yyyy-MM-dd'T'HH:mm:ss.SSS", "yyyy-MM-dd'T'HH:mm:ss")
        for (format in formats) {
            val parsed = runCatching {
                SimpleDateFormat(format, Locale.US).apply { timeZone = utc }
                    .parse(value.take(if (format.contains(".SSS")) 23 else 19))?.time
            }.getOrNull()
            if (parsed != null) return parsed
        }
        return 0L
    }
}
