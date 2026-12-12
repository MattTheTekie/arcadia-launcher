package tv.nasarcade

import android.os.Build
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipInputStream

/** Downloads known official Android libretro core builds from the Libretro buildbot. */
object CoreDownloader {
    data class CoreOption(val id: String, val title: String, val buildbotSlug: String)

    private val options = listOf(
        CoreOption("fceumm", "Nintendo NES — FCEUmm", "fceumm"),
        CoreOption("snes9x", "Super Nintendo — Snes9x", "snes9x"),
        CoreOption("gambatte", "Game Boy / Color — Gambatte", "gambatte"),
        CoreOption("mgba", "Game Boy Advance — mGBA", "mgba"),
        CoreOption("genesis_plus_gx", "Mega Drive / Master System — Genesis Plus GX", "genesis_plus_gx"),
        CoreOption("pcsx_rearmed", "PlayStation — PCSX ReARMed", "pcsx_rearmed"),
        CoreOption("melonds", "Nintendo DS — melonDS", "melonds"),
        CoreOption("mupen64plus_next", "Nintendo 64 — Mupen64Plus-Next (GLES3)", "mupen64plus_next_gles3")
    )

    fun all(): List<CoreOption> = options
    fun optionsFor(coreId: String): List<CoreOption> = options.sortedBy { if (it.id == coreId) 0 else 1 }
    fun installed(context: android.content.Context, coreId: String): Boolean =
        File(context.filesDir, "cores/" + coreId + ".so").let { it.isFile && it.length() > 0L }

    fun download(context: android.content.Context, option: CoreOption): File {
        require(options.any { it == option }) { "Unknown core selection." }
        val appIs64Bit = android.os.Process.is64Bit()
        val abi = Build.SUPPORTED_ABIS.firstOrNull {
            (it == "arm64-v8a" || it == "armeabi-v7a" || it == "x86_64") &&
                it.endsWith("64") == appIs64Bit
        } ?: throw IllegalStateException("This Android app ABI is not supported by the Libretro buildbot.")
        val archiveUrl = "https://buildbot.libretro.com/nightly/android/latest/" + abi + "/" + option.buildbotSlug + "_libretro_android.so.zip"
        val folder = File(context.filesDir, "cores").apply { mkdirs() }
        val target = File(folder, option.id + ".so")
        val archive = File(folder, option.id + ".download.zip")
        val extracted = File(folder, option.id + ".so.part")
        var connection: HttpURLConnection? = null
        try {
            connection = (URL(archiveUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 20000
                readTimeout = 60000
                instanceFollowRedirects = true
                requestMethod = "GET"
                setRequestProperty("User-Agent", "NAS-Arcade/0.3")
                connect()
            }
            if (connection.responseCode != HttpURLConnection.HTTP_OK)
                throw IllegalStateException("Core download unavailable for " + abi + " (HTTP " + connection.responseCode + ").")
            if (connection.contentLengthLong > MAX_ARCHIVE_BYTES) throw IllegalStateException("Core archive is unexpectedly large.")
            connection.inputStream.use { input ->
                FileOutputStream(archive).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        total += count
                        if (total > MAX_ARCHIVE_BYTES) throw IllegalStateException("Core archive exceeded the size limit.")
                        output.write(buffer, 0, count)
                    }
                }
            }
            var found = false
            ZipInputStream(BufferedInputStream(archive.inputStream())).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    val name = entry.name.substringAfterLast('/')
                    if (!entry.isDirectory && name.endsWith(".so") && !found) {
                        FileOutputStream(extracted).use { output ->
                            val buffer = ByteArray(64 * 1024)
                            var total = 0L
                            while (true) {
                                val count = zip.read(buffer)
                                if (count < 0) break
                                total += count
                                if (total > MAX_CORE_BYTES) throw IllegalStateException("Extracted core exceeded the size limit.")
                                output.write(buffer, 0, count)
                            }
                        }
                        found = true
                    }
                    zip.closeEntry()
                }
            }
            if (!found || !isElf(extracted)) throw IllegalStateException("The archive did not contain a valid Android core.")
            if (target.exists() && !target.delete()) throw IllegalStateException("Could not replace the previous core.")
            if (!extracted.renameTo(target)) throw IllegalStateException("Could not install the downloaded core.")
            return target
        } finally {
            connection?.disconnect()
            archive.delete()
            extracted.delete()
        }
    }

    private fun isElf(file: File): Boolean {
        if (!file.isFile || file.length() < 64L) return false
        return file.inputStream().use { it.read() == 0x7f && it.read() == 0x45 && it.read() == 0x4c && it.read() == 0x46 }
    }
    private const val MAX_ARCHIVE_BYTES = 150L * 1024L * 1024L
    private const val MAX_CORE_BYTES = 300L * 1024L * 1024L
}
