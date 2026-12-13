package tv.nasarcade

import com.github.junrar.Archive
import org.apache.commons.compress.archivers.sevenz.SevenZFile
import java.io.File
import java.io.FilterOutputStream
import java.io.OutputStream
import java.util.zip.ZipInputStream

/** Safe ROM archive staging shared by SMB and RomM library sources. */
object RomArchive {
    private val playableExtensions = setOf(
        "m3u", "cue", "iso", "chd", "pbp", "nes", "fds", "sfc", "smc", "gb", "gbc", "gba",
        "gen", "md", "sms", "gg", "nds", "n64", "z64", "v64", "a26", "a52", "a78", "lnx",
        "jag", "pce", "d64", "adf", "z80", "sna", "szx", "tzx", "cso", "gdi", "cdi", "bin", "img", "rom"
    )
    private const val MAX_ENTRIES = 4096
    private const val MAX_EXPANDED_BYTES = 512L * 1024L * 1024L

    fun extract(archive: File, archiveFormat: String = archive.extension): File = when (archiveFormat.substringAfterLast('.').lowercase()) {
        "zip" -> extractZip(archive)
        "rar" -> extractRar(archive)
        "7z" -> extract7z(archive)
        else -> throw IllegalArgumentException("Unsupported ROM archive format.")
    }

    private fun prepare(archive: File): File {
        require(archive.isFile && archive.length() > 0L) { "ROM archive is empty or missing." }
        val dir = File(archive.parentFile, archive.name + ".contents")
        dir.deleteRecursively()
        require(dir.mkdirs()) { "Cannot create ROM archive staging directory." }
        return dir
    }

    private fun target(root: File, name: String): File {
        val file = File(root, name).canonicalFile
        require(file.path.startsWith(root.canonicalPath + File.separator)) { "ROM archive contains an unsafe path." }
        return file
    }

    private fun choose(files: List<File>): File {
        val playable = files.filter { it.extension.lowercase() in playableExtensions }
        return playable.firstOrNull { it.extension.equals("m3u", true) }
            ?: playable.firstOrNull { it.extension.equals("cue", true) }
            ?: playable.firstOrNull() ?: files.singleOrNull()
            ?: throw IllegalArgumentException("Archive contains no supported ROM file.")
    }

    private fun finish(archive: File, files: List<File>): File {
        val selected = choose(files)
        archive.delete()
        return selected
    }

    private fun extractZip(archive: File): File {
        val dir = prepare(archive)
        var total = 0L
        var count = 0
        val files = mutableListOf<File>()
        try {
            ZipInputStream(archive.inputStream().buffered()).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    require(++count <= MAX_ENTRIES) { "ROM archive contains too many entries." }
                    val file = target(dir, entry.name)
                    if (entry.isDirectory) file.mkdirs() else {
                        file.parentFile?.mkdirs()
                        file.outputStream().buffered().use { out ->
                            val buffer = ByteArray(32768)
                            while (true) {
                                val n = zip.read(buffer)
                                if (n < 0) break
                                total += n
                                require(total <= MAX_EXPANDED_BYTES) { "Expanded ROM archive exceeds 512 MiB." }
                                out.write(buffer, 0, n)
                            }
                        }
                        files.add(file)
                    }
                    zip.closeEntry()
                }
            }
            return finish(archive, files)
        } catch (e: Exception) { dir.deleteRecursively(); throw e }
    }

    private fun extract7z(archive: File): File {
        val dir = prepare(archive)
        var total = 0L
        var count = 0
        val files = mutableListOf<File>()
        try {
            SevenZFile(archive).use { seven ->
                while (true) {
                    val entry = seven.nextEntry ?: break
                    require(++count <= MAX_ENTRIES) { "ROM archive contains too many entries." }
                    val file = target(dir, entry.name)
                    if (entry.isDirectory) file.mkdirs() else {
                        file.parentFile?.mkdirs()
                        file.outputStream().buffered().use { out ->
                            val buffer = ByteArray(32768)
                            while (true) {
                                val n = seven.read(buffer)
                                if (n < 0) break
                                total += n
                                require(total <= MAX_EXPANDED_BYTES) { "Expanded ROM archive exceeds 512 MiB." }
                                out.write(buffer, 0, n)
                            }
                        }
                        files.add(file)
                    }
                }
            }
            return finish(archive, files)
        } catch (e: Exception) { dir.deleteRecursively(); throw e }
    }

    private fun extractRar(archiveFile: File): File {
        val dir = prepare(archiveFile)
        var total = 0L
        var count = 0
        val files = mutableListOf<File>()
        try {
            Archive(archiveFile).use { rar ->
                require(!rar.isEncrypted) { "Password-protected RAR archives are not supported yet." }
                while (true) {
                    val entry = rar.nextFileHeader() ?: break
                    require(++count <= MAX_ENTRIES) { "ROM archive contains too many entries." }
                    require(!entry.isEncrypted) { "Password-protected RAR entries are not supported yet." }
                    val file = target(dir, entry.fileNameString)
                    if (entry.isDirectory) file.mkdirs() else {
                        file.parentFile?.mkdirs()
                        val limited = LimitedOutputStream(file.outputStream().buffered(), MAX_EXPANDED_BYTES - total)
                        limited.use { rar.extractFile(entry, it) }
                        total += limited.count
                        files.add(file)
                    }
                }
            }
            return finish(archiveFile, files)
        } catch (e: Exception) { dir.deleteRecursively(); throw e }
    }

    private class LimitedOutputStream(output: OutputStream, private val limit: Long) : FilterOutputStream(output) {
        var count = 0L
            private set
        override fun write(value: Int) {
            require(count < limit) { "Expanded ROM archive exceeds 512 MiB." }
            out.write(value)
            count++
        }
        override fun write(buffer: ByteArray, offset: Int, length: Int) {
            require(length.toLong() <= limit - count) { "Expanded ROM archive exceeds 512 MiB." }
            out.write(buffer, offset, length)
            count += length
        }
    }
}