package tv.nasarcade

import android.content.Context
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.UUID

/**
 * RomM's documented device-sync API adapter.
 * Negotiates once per game session, applies server operations, preserves conflicts
 * as archival saves, and completes the sync session. No browser or media endpoint.
 */
class RomMSaveSync(private val context: Context) {
    private val prefs = context.getSharedPreferences("romm_sync", Context.MODE_PRIVATE)
    private val repository = RomMRepository(context)

    data class LocalSave(val slot: String, val file: File, val emulator: String? = null)

    fun sync(
        rom: RomMEntry,
        coreId: String,
        localFiles: List<LocalSave>
    ): String {
        require(repository.configured()) { "RomM is not configured." }
        var deviceId = ensureDevice()
        val localBySlot = localFiles.filter { it.file.isFile }.associateBy { it.slot }
        val saves = JSONArray()
        localBySlot.values.forEach { local ->
            saves.put(JSONObject()
                .put("rom_id", rom.id)
                .put("file_name", local.file.name)
                .put("slot", local.slot)
                .put("emulator", local.emulator ?: JSONObject.NULL)
                .put("content_hash", md5(local.file))
                .put("file_size_bytes", local.file.length()))
        }
        val body = JSONObject()
            .put("device_id", deviceId)
            .put("saves", saves)
            .put("rom_ids", JSONArray().put(rom.id))
            .put("restore_unlisted", true)
            .put("cores", JSONArray().put(coreId))
            .put("emulators", JSONObject.NULL)
        val negotiated = try {
            jsonRequest("POST", "/api/sync/negotiate", body.toString())
        } catch (e: Exception) {
            if (e.message?.contains("HTTP 404") != true) throw e
            prefs.edit().remove("device_id").apply()
            deviceId = ensureDevice()
            body.put("device_id", deviceId)
            jsonRequest("POST", "/api/sync/negotiate", body.toString())
        }
        val sessionId = negotiated.optLong("session_id", -1L)
        require(sessionId > 0L) { "RomM did not return a sync session." }
        val operations = negotiated.optJSONArray("operations") ?: JSONArray()
        var completed = 0
        var failed = 0
        val conflicts = File(context.filesDir, "romm-conflicts").apply { mkdirs() }
        for (i in 0 until operations.length()) {
            val operation = operations.optJSONObject(i) ?: continue
            try {
                val action = operation.optString("action", operation.optString("type"))
                val slot = operation.optString("slot", "default")
                val local = localBySlot[slot]
                when (action) {
                    "no_op", "noop" -> completed++
                    "delete" -> {
                        local?.file?.delete()
                        completed++
                    }
                    "upload" -> {
                        if (local == null) throw IllegalStateException("Local file for slot " + slot + " is missing.")
                        upload(rom.id, deviceId, sessionId, local, slot, coreId)
                        completed++
                    }
                    "download" -> {
                        val saveId = operation.optLong("save_id", -1L)
                        if (saveId <= 0L) throw IllegalStateException("RomM download operation has no save ID.")
                        val target = targetFor(slot, operation.optString("file_name"), localFiles)
                        download(saveId, deviceId, sessionId, target)
                        completed++
                    }
                    "conflict" -> {
                        val saveId = operation.optLong("save_id", -1L)
                        if (saveId <= 0L || local == null)
                            throw IllegalStateException("Cannot preserve conflict for slot " + slot + ".")
                        val archive = File(conflicts, rom.id.toString() + "_" + slot.replace(Regex("[^A-Za-z0-9_-]"), "_") +
                            "_" + System.currentTimeMillis() + "_" + local.file.name)
                        local.file.copyTo(archive, overwrite = true)
                        val archiveSave = LocalSave(slot = "archive-" + UUID.randomUUID().toString(), file = archive, emulator = local.emulator)
                        upload(rom.id, deviceId, sessionId, archiveSave, null, coreId)
                        targetFor(slot, operation.optString("file_name"), localFiles).let {
                            download(saveId, deviceId, sessionId, it)
                        }
                        completed++
                    }
                    else -> throw IllegalStateException("Unsupported RomM sync action: " + action)
                }
            } catch (_: Exception) {
                failed++
            }
        }
        jsonRequest("POST", "/api/sync/sessions/" + sessionId + "/complete",
            JSONObject().put("operations_completed", completed)
                .put("operations_failed", failed).toString())
        if (failed > 0) throw IllegalStateException("RomM sync completed with " + failed + " failed operation(s).")
        return "RomM saves synchronized (" + completed + " operation(s))."
    }

    private fun ensureDevice(): String {
        val cached = prefs.getString("device_id", null)
        if (!cached.isNullOrBlank()) return cached
        val hostname = prefs.getString("hostname", null) ?: run {
            val created = "nas-arcade-" + UUID.randomUUID().toString().take(8)
            prefs.edit().putString("hostname", created).apply()
            created
        }
        val request = JSONObject()
            .put("name", "NAS Arcade - " + Build.MODEL)
            .put("platform", "android_tv")
            .put("client", "nas-arcade")
            .put("client_version", "0.3.0")
            .put("hostname", hostname)
            .put("sync_mode", "api")
            .put("capabilities", JSONObject().put("remote_install", false))
            .put("allow_existing", true)
        val response = jsonRequest("POST", "/api/devices", request.toString())
        val id = response.optString("device_id", response.optString("id"))
        require(id.isNotBlank() && id != "null") { "RomM did not register a sync device." }
        prefs.edit().putString("device_id", id).apply()
        return id
    }

    private fun targetFor(slot: String, remoteName: String, files: List<LocalSave>): File {
        files.firstOrNull { it.slot == slot }?.let { return it.file }
        if (slot == "default" || slot == "autosave") {
            files.firstOrNull { it.slot == "autosave" || it.slot == "default" }?.let { return it.file }
        }
        val safe = remoteName.substringAfterLast('/').substringAfterLast('\\')
            .takeIf { it.isNotBlank() && it != "null" }
        val folder = File(context.filesDir, "romm-sync").apply { mkdirs() }
        val name = safe ?: ("romm-" + slot.replace(Regex("[^A-Za-z0-9_-]"), "_") + ".save")
        return File(folder, name)
    }

    private fun upload(
        romId: Long,
        deviceId: String,
        sessionId: Long,
        local: LocalSave,
        slot: String?,
        coreId: String
    ) {
        val boundary = "NASArcade" + UUID.randomUUID().toString().replace("-", "")
        val query = buildString {
            append("rom_id=").append(romId)
            append("&device_id=").append(enc(deviceId))
            append("&session_id=").append(sessionId)
            append("&content_hash=").append(md5(local.file))
            if (slot != null) append("&slot=").append(enc(slot))
            if (local.emulator != null) append("&emulator=").append(enc(local.emulator))
            else if (slot != null && slot.startsWith("state-")) append("&emulator=").append(enc(coreId))
            append("&overwrite=false&autocleanup=true&autocleanup_limit=10")
        }
        val connection = open("/api/saves?" + query, "POST")
        val header = ("--" + boundary + "\r\n" +
            "Content-Disposition: form-data; name=\"saveFile\"; filename=\"" +
            local.file.name.replace("\"", "_") + "\"\r\n" +
            "Content-Type: application/octet-stream\r\n\r\n").toByteArray()
        val footer = ("\r\n--" + boundary + "--\r\n").toByteArray()
        connection.doOutput = true
        connection.setFixedLengthStreamingMode(header.size.toLong() + local.file.length() + footer.size)
        connection.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + boundary)
        try {
            connection.outputStream.use { output ->
                output.write(header)
                local.file.inputStream().use { it.copyTo(output) }
                output.write(footer)
            }
            require(connection.responseCode in 200..299) {
                "RomM save upload failed (HTTP " + connection.responseCode + ")."
            }
            connection.inputStream.close()
        } finally { connection.disconnect() }
    }

    private fun download(saveId: Long, deviceId: String, sessionId: Long, target: File) {
        val connection = open("/api/saves/" + saveId + "/content?device_id=" + enc(deviceId) +
            "&session_id=" + sessionId + "&optimistic=true", "GET")
        val temporary = File(target.parentFile ?: context.filesDir, target.name + ".part")
        try {
            require(connection.responseCode in 200..299) {
                "RomM save download failed (HTTP " + connection.responseCode + ")."
            }
            target.parentFile?.mkdirs()
            connection.inputStream.use { input -> temporary.outputStream().use { output -> input.copyTo(output) } }
            if (!temporary.renameTo(target)) throw IllegalStateException("Cannot finalize RomM save download.")
        } catch (e: Exception) {
            temporary.delete()
            throw e
        } finally { connection.disconnect() }
    }

    private fun jsonRequest(method: String, path: String, body: String): JSONObject {
        val connection = open(path, method)
        connection.doOutput = true
        connection.setRequestProperty("Content-Type", "application/json")
        try {
            connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val response = stream?.bufferedReader()?.use { it.readText() } ?: "{}"
            require(code in 200..299) { "RomM sync request failed (HTTP " + code + "): " + response.take(300) }
            return if (response.isBlank()) JSONObject() else JSONObject(response)
        } finally { connection.disconnect() }
    }

    private fun open(path: String, method: String): HttpURLConnection {
        val settings = repository.settings()
        val base = settings.first.trimEnd('/')
        val token = settings.second
        val connection = URL(base + path).openConnection() as HttpURLConnection
        connection.requestMethod = method
        connection.connectTimeout = 10000
        connection.readTimeout = 60000
        connection.setRequestProperty("Authorization", "Bearer " + token)
        connection.setRequestProperty("Accept", "application/json, application/octet-stream")
        return connection
    }

    private fun md5(file: File): String {
        val digest = MessageDigest.getInstance("MD5")
        file.inputStream().use { input ->
            val buffer = ByteArray(32768)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun enc(value: String): String = URLEncoder.encode(value, "UTF-8")
}
