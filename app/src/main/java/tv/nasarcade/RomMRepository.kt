package tv.nasarcade

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipInputStream

data class RomMEntry(val id: Long, val title: String, val platform: String, val fileName: String)

/** Native Android RomM API client. All requests are direct LAN HTTP(S), never browser playback. */
class RomMRepository(private val context: Context) {
    private val prefs = context.getSharedPreferences("romm", Context.MODE_PRIVATE)
    private val baseUrl get() = (prefs.getString("url", "") ?: "").trim().trimEnd('/')
    private val token get() = RomMTokenStore.get(context)

    fun configured(): Boolean = baseUrl.isNotBlank() && token.isNotBlank()

    fun saveSettings(url: String, apiToken: String) {
        require(url.startsWith("http://") || url.startsWith("https://")) { "Enter a valid RomM URL." }
        prefs.edit().putString("url", url.trim().trimEnd('/')).apply()
        RomMTokenStore.put(context, apiToken.trim())
        // A token may belong to a different RomM user; let the device-sync
        // adapter register a device under the newly configured identity.
        context.getSharedPreferences("romm_sync", Context.MODE_PRIVATE).edit()
            .remove("device_id").apply()
    }

    fun settings(): Pair<String, String> = (prefs.getString("url", "") ?: "") to token

    fun testConnection(): Boolean {
        require(configured()) { "Configure the RomM server URL and Client API Token first." }
        request("/api/roms?limit=1&with_provider_metadata=false")
        return true
    }

    fun scan(): List<RomMEntry> {
        require(configured()) { "Configure the RomM server URL and Client API Token first." }
        val entries = mutableListOf<RomMEntry>()
        var offset = 0
        while (true) {
            val response = request("/api/roms?limit=500&offset=$offset&with_provider_metadata=false")
            val array = when (response) {
                is JSONArray -> response
                is JSONObject -> response.optJSONArray("items") ?: response.optJSONArray("roms") ?: JSONArray()
                else -> JSONArray()
            }
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                val id = item.optLong("id", -1L)
                val fileName = item.optString("fs_name").takeIf { it.isNotBlank() && it != "null" }
                    ?: item.optString("file_name").takeIf { it.isNotBlank() && it != "null" }
                    ?: continue
                if (id <= 0) continue
                val title = item.optString("name").takeIf { it.isNotBlank() && it != "null" } ?: fileName
                val platform = item.optString("platform_slug").takeIf { it.isNotBlank() && it != "null" }
                    ?: item.optJSONObject("platform")?.optString("slug", "Unknown") ?: "Unknown"
                entries += RomMEntry(id, title, platform, fileName)
            }
            if (array.length() < 500) break
            offset += array.length()
        }
        return entries
    }

    fun download(entry: RomMEntry, destination: File): File {
        val path = "/api/roms/${entry.id}/content/${Uri.encode(entry.fileName)}?purpose=play"
        val connection = open(path)
        try {
            require(connection.responseCode in 200..299) {
                "RomM download failed (HTTP ${connection.responseCode})."
            }
            destination.parentFile?.mkdirs()
            val temporary = File(destination.parentFile, destination.name + ".part")
            try {
                connection.inputStream.use { input -> temporary.outputStream().use { output -> input.copyTo(output) } }
                if (!temporary.renameTo(destination)) throw IllegalStateException("Cannot finalize downloaded RomM ROM.")
            } catch (e: Exception) {
                temporary.delete()
                throw e
            }
            if (!entry.fileName.substringAfterLast('.', "").equals("zip", ignoreCase = true))
                return destination
            return try {
                extractRomArchive(destination)
            } catch (e: Exception) {
                destination.delete()
                throw e
            }
        } finally { connection.disconnect() }
    }

    private fun extractRomArchive(archive: File): File {
        val outputDir = File(archive.parentFile, archive.name + ".contents")
        outputDir.deleteRecursively()
        require(outputDir.mkdirs()) { "Cannot create ROM archive staging directory." }
        var totalBytes = 0L
        var entries = 0
        val extracted = mutableListOf<File>()
        try {
            ZipInputStream(archive.inputStream().buffered()).use { zip ->
                while (true) {
                    val item = zip.nextEntry ?: break
                    entries++
                    require(entries <= 4096) { "ROM archive contains too many entries." }
                    val target = File(outputDir, item.name).canonicalFile
                    val root = outputDir.canonicalPath + File.separator
                    require(target.path.startsWith(root)) { "ROM archive contains an unsafe path." }
                    if (item.isDirectory) {
                        target.mkdirs()
                    } else {
                        target.parentFile?.mkdirs()
                        target.outputStream().use { output ->
                            val buffer = ByteArray(32768)
                            while (true) {
                                val count = zip.read(buffer)
                                if (count < 0) break
                                totalBytes += count
                                require(totalBytes <= 512L * 1024L * 1024L) { "Expanded ROM archive exceeds 512 MiB." }
                                output.write(buffer, 0, count)
                            }
                        }
                        extracted += target
                    }
                    zip.closeEntry()
                }
            }
            val playable = extracted.filter { file ->
                file.extension.lowercase() in setOf("m3u", "cue", "iso", "chd", "pbp", "nes", "fds",
                    "sfc", "smc", "gb", "gbc", "gba", "gen", "md", "sms", "gg", "nds")
            }
            val selected = playable.firstOrNull { it.extension.equals("m3u", true) }
                ?: playable.firstOrNull { it.extension.equals("cue", true) }
                ?: playable.firstOrNull()
                ?: extracted.singleOrNull()
                ?: throw IllegalArgumentException("ZIP archive contains no supported ROM file.")
            archive.delete()
            return selected
        } catch (e: Exception) {
            outputDir.deleteRecursively()
            throw e
        }
    }

    private fun request(path: String): Any {
        val connection = open(path)
        try {
            require(connection.responseCode in 200..299) { "RomM API request failed (HTTP ${connection.responseCode})." }
            val body = connection.inputStream.bufferedReader().use { it.readText() }
            return if (body.trimStart().startsWith("[")) JSONArray(body) else JSONObject(body)
        } finally { connection.disconnect() }
    }

    private fun open(path: String): HttpURLConnection {
        val connection = URL(baseUrl + path).openConnection() as HttpURLConnection
        connection.connectTimeout = 10000
        connection.readTimeout = 60000
        connection.setRequestProperty("Authorization", "Bearer $token")
        connection.setRequestProperty("Accept", "application/json, application/octet-stream")
        return connection
    }
}
