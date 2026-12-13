package tv.nasarcade

import java.io.File
import java.util.zip.ZipInputStream

/** Safe ZIP ROM staging shared by SMB and RomM library sources. */
object RomArchive {
    private val playableExtensions = setOf(
        "m3u", "cue", "iso", "chd", "pbp", "nes", "fds", "sfc", "smc",
        "gb", "gbc", "gba", "gen", "md", "sms", "gg", "nds", "n64", "z64",
        "v64", "a26", "a52", "a78", "lnx", "jag", "pce", "d64", "adf",
        "z80", "sna", "szx", "tzx", "cso", "gdi", "cdi", "bin", "img", "rom"
    )

    fun extractZip(archive: File): File {
        require(archive.isFile && archive.length() > 0L) { "ROM ZIP archive is empty or missing." }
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
                    if (item.isDirectory) target.mkdirs() else {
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
            val playable = extracted.filter { it.extension.lowercase() in playableExtensions }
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
}