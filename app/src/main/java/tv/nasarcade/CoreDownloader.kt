package tv.nasarcade

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipInputStream

/** Downloads known official Android libretro core builds from the Libretro buildbot. */
object CoreDownloader {
    data class CoreOption(val id: String, val title: String, val buildbotSlug: String, val isExternalApp: Boolean = false)

    private val options = listOf(
        CoreOption("fceumm", "Nintendo NES — FCEUmm", "fceumm"),
        CoreOption("nestopia", "Nintendo NES — Nestopia", "nestopia"),
        CoreOption("quicknes", "Nintendo NES — QuickNES", "quicknes"),
        CoreOption("snes9x", "Super Nintendo — Snes9x", "snes9x"),
        CoreOption("snes9x2010", "Super Nintendo — Snes9x 2010", "snes9x2010"),
        CoreOption("snes9x2005_plus", "Super Nintendo — Snes9x 2005 Plus", "snes9x2005_plus"),
        CoreOption("gambatte", "Game Boy / Color — Gambatte", "gambatte"),
        CoreOption("sameboy", "Game Boy / Color — SameBoy", "sameboy"),
        CoreOption("mgba", "Game Boy Advance — mGBA", "mgba"),
        CoreOption("gpsp", "Game Boy Advance — gpSP", "gpsp"),
        CoreOption("genesis_plus_gx", "Mega Drive / Master System — Genesis Plus GX", "genesis_plus_gx"),
        CoreOption("picodrive", "Sega 32X / Sega CD — PicoDrive", "picodrive"),
        CoreOption("pcsx_rearmed", "PlayStation — PCSX ReARMed", "pcsx_rearmed"),
        CoreOption("beetle_psx", "PlayStation — Beetle PSX", "mednafen_psx"),
        CoreOption("melonds", "Nintendo DS — melonDS (libretro)", "melonds"),
        CoreOption("drastic", "Nintendo DS — DraStic (installed app)", "", true),
        CoreOption("mupen64plus_next", "Nintendo 64 — Mupen64Plus-Next", "mupen64plus_next"),
        CoreOption("parallel_n64", "Nintendo 64 — ParaLLEl N64", "parallel_n64"),
        CoreOption("mednafen_vb", "Nintendo Virtual Boy — Beetle VB", "mednafen_vb"),
        CoreOption("stella", "Atari 2600 — Stella", "stella"),
        CoreOption("stella2014", "Atari 2600 — Stella 2014", "stella2014"),
        CoreOption("atari800", "Atari 5200 — Atari800", "atari800"),
        CoreOption("prosystem", "Atari 7800 — ProSystem", "prosystem"),
        CoreOption("handy", "Atari Lynx — Handy", "handy"),
        CoreOption("virtualjaguar", "Atari Jaguar — Virtual Jaguar", "virtualjaguar"),
        CoreOption("beetle_pce_fast", "PC Engine — Beetle PCE Fast", "mednafen_pce_fast"),
        CoreOption("vice_x64", "Commodore 64 — VICE x64", "vice_x64"),
        CoreOption("puae", "Amiga — PUAE", "puae"),
        CoreOption("fuse", "ZX Spectrum — Fuse", "fuse"),
        CoreOption("flycast", "Dreamcast — Flycast", "flycast"),
        CoreOption("ppsspp", "PlayStation Portable — PPSSPP", "ppsspp")
    )

    fun all(): List<CoreOption> = options

    /** Only show cores that are valid for the selected console family. */
    fun optionsForSystem(context: Context, system: String, currentCoreId: String): List<CoreOption> {
        val name = system.lowercase()
        val allowed = when {
            "nintendo ds" in name || name == "nds" -> setOf("melonds", "drastic")
            "nintendo entertainment" in name || "famicom" in name || name == "nes" -> setOf("fceumm", "nestopia", "quicknes")
            "playstation 2" in name || name == "ps2" -> emptySet()
            "super nintendo" in name || "super famicom" in name || name == "snes" -> setOf("snes9x", "snes9x2010", "snes9x2005_plus")
            "game boy advance" in name || name == "gba" -> setOf("mgba", "gpsp")
            "game boy" in name || name == "gbc" || name == "gb" -> setOf("gambatte", "sameboy")
            "nintendo 64" in name || name == "n64" -> setOf("mupen64plus_next", "parallel_n64")
            "mega drive" in name || "genesis" in name || "master system" in name || "game gear" in name -> setOf("genesis_plus_gx", "picodrive")
            "32x" in name || "sega cd" in name -> setOf("picodrive")
            "playstation portable" in name || name == "psp" -> setOf("ppsspp")
            "playstation" in name || name == "psx" || name == "ps1" -> setOf("pcsx_rearmed", "beetle_psx")
            "atari 2600" in name -> setOf("stella", "stella2014")
            "atari 5200" in name -> setOf("atari800")
            "atari 7800" in name -> setOf("prosystem")
            "atari lynx" in name -> setOf("handy")
            "atari jaguar" in name -> setOf("virtualjaguar")
            "virtual boy" in name -> setOf("mednafen_vb")
            "dreamcast" in name -> setOf("flycast")
            "pc engine" in name || "turbografx" in name || "supergrafx" in name -> setOf("beetle_pce_fast")
            "commodore 64" in name || name == "c64" -> setOf("vice_x64")
            "amiga" in name -> setOf("puae")
            "spectrum" in name -> setOf("fuse")
            else -> if (options.any { it.id == currentCoreId }) setOf(currentCoreId) else emptySet()
        }
        return options.filter { it.id in allowed && (it.id != "drastic" || isDrasticInstalled(context)) }
            .sortedBy { if (it.id == currentCoreId) 0 else 1 }
    }

    fun isDrasticInstalled(context: Context): Boolean = try {
        context.packageManager.getPackageInfo("com.dsemu.drastic", 0)
        true
    } catch (_: PackageManager.NameNotFoundException) {
        false
    }

    fun installed(context: android.content.Context, coreId: String): Boolean =
        File(context.filesDir, "cores/" + coreId + ".so").let { it.isFile && it.length() > 0L }
    fun download(context: android.content.Context, option: CoreOption): File {
        require(options.any { it == option } && !option.isExternalApp) { "This core is provided by an external emulator and cannot be downloaded here." }
        val abi = selectAbi(Build.SUPPORTED_ABIS.toList(), android.os.Process.is64Bit())
            ?: throw IllegalStateException("This Android app ABI is not supported by the Libretro buildbot.")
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
            if (!found || !isElfForAbi(extracted, abi)) {
                throw IllegalStateException("The archive did not contain a valid core for " + abi + ".")
            }
            val backup = File(folder, option.id + ".so.previous")
            backup.delete()
            val hadPrevious = target.exists()
            if (hadPrevious && !target.renameTo(backup))
                throw IllegalStateException("Could not preserve the previously installed core.")
            if (!extracted.renameTo(target)) {
                if (hadPrevious) backup.renameTo(target)
                throw IllegalStateException("Could not install the downloaded core.")
            }
            backup.delete()
            return target
        } finally {
            connection?.disconnect()
            archive.delete()
            extracted.delete()
        }
    }

    internal fun selectAbi(supportedAbis: List<String>, appIs64Bit: Boolean): String? =
        supportedAbis.firstOrNull { abi ->
            when (abi) {
                "arm64-v8a", "x86_64" -> appIs64Bit
                "armeabi-v7a", "x86" -> !appIs64Bit
                else -> false
            }
        }

    private fun isElfForAbi(file: File, abi: String): Boolean {
        if (!file.isFile || file.length() < 64L) return false
        return file.inputStream().use { input ->
            val header = ByteArray(20)
            var offset = 0
            while (offset < header.size) {
                val count = input.read(header, offset, header.size - offset)
                if (count < 0) return@use false
                offset += count
            }
            if (header[0] != 0x7f.toByte() || header[1] != 'E'.code.toByte() ||
                header[2] != 'L'.code.toByte() || header[3] != 'F'.code.toByte()) return@use false
            val expectedClass = if (abi == "arm64-v8a" || abi == "x86_64") 2 else 1
            val machine = (header[18].toInt() and 0xff) or ((header[19].toInt() and 0xff) shl 8)
            val expectedMachine = when (abi) {
                "arm64-v8a" -> 183
                "armeabi-v7a" -> 40
                "x86_64" -> 62
                "x86" -> 3
                else -> return@use false
            }
            (header[4].toInt() and 0xff) == expectedClass && machine == expectedMachine
        }
    }
    private const val MAX_ARCHIVE_BYTES = 150L * 1024L * 1024L
    private const val MAX_CORE_BYTES = 300L * 1024L * 1024L
}
