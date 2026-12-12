package tv.nasarcade

import android.content.Context
import com.hierynomus.msdtyp.AccessMask
import com.hierynomus.mssmb2.SMB2CreateDisposition
import com.hierynomus.mssmb2.SMB2ShareAccess
import com.hierynomus.smbj.SMBClient
import com.hierynomus.smbj.auth.AuthenticationContext
import com.hierynomus.smbj.share.DiskShare
import java.io.File
import java.util.EnumSet

/**
 * SMB transfer layer. ROMs are staged in cacheDir; SRAM and serialized states live
 * in app-private filesDir storage and are synchronized to the share when requested.
 */
class SmbRepository(private val context: Context) {
    /** Opens the configured share and lists its root to verify authentication and access. */
    fun testConnection(): Boolean = withShare { share ->
        share.list("")
        true
    }

    private fun <T> withShare(block: (DiskShare) -> T): T {
        val p = context.getSharedPreferences("smb", Context.MODE_PRIVATE)
        val host = p.getString("host", "")!!.trim()
        val shareName = p.getString("share", "")!!.trim()
        require(host.isNotBlank() && shareName.isNotBlank()) { "Configure SMB host and share first." }
        val auth = AuthenticationContext(
            p.getString("username", "") ?: "",
            SmbCredentialStore.get(context).toCharArray(),
            p.getString("domain", "") ?: ""
        )
        SMBClient().use { client ->
            client.connect(host).use { connection ->
                connection.authenticate(auth).use { session ->
                    (session.connectShare(shareName) as DiskShare).use { share ->
                        return block(share)
                    }
                }
            }
        }
    }

    fun downloadToCache(remotePath: String, cacheFile: File): File = withShare { share ->
        val remote = normalizeRemotePath(remotePath)
        val handle = share.openFile(
            remote, EnumSet.of(AccessMask.GENERIC_READ), null,
            SMB2ShareAccess.ALL, SMB2CreateDisposition.FILE_OPEN, null
        )
        copyHandleToAtomicCache(handle, cacheFile)
        cacheFile
    }

    /** Returns null only when the remote save file does not exist; connection or read errors propagate. */
    fun downloadToCacheIfExists(remotePath: String, cacheFile: File): File? = withShare { share ->
        val remote = normalizeRemotePath(remotePath)
        if (!share.fileExists(remote)) return@withShare null
        val handle = share.openFile(
            remote, EnumSet.of(AccessMask.GENERIC_READ), null,
            SMB2ShareAccess.ALL, SMB2CreateDisposition.FILE_OPEN, null
        )
        copyHandleToAtomicCache(handle, cacheFile)
        cacheFile
    }

    private fun copyHandleToAtomicCache(handle: com.hierynomus.smbj.share.File, cacheFile: File) {
        val parent = cacheFile.parentFile
        parent?.mkdirs()
        val temporary = File(parent, cacheFile.name + ".part")
        try {
            handle.use {
                it.inputStream.use { source ->
                    temporary.outputStream().use { target -> source.copyTo(target) }
                }
            }
            if (!temporary.renameTo(cacheFile)) throw IllegalStateException("Cannot finalize downloaded cache file.")
        } catch (e: Exception) {
            temporary.delete()
            throw e
        }
    }

    /** Upload to a sibling temporary file, then atomically rename over the destination. */
    fun uploadFromCache(cacheFile: File, remotePath: String) = withShare { share ->
        val remote = normalizeRemotePath(remotePath)
        val temporary = remote + ".nasarcade-uploading"
        try {
            val handle = share.openFile(
                temporary, EnumSet.of(AccessMask.GENERIC_WRITE, AccessMask.DELETE), null,
                SMB2ShareAccess.ALL, SMB2CreateDisposition.FILE_OVERWRITE_IF, null
            )
            handle.use {
                cacheFile.inputStream().use { source ->
                    it.outputStream.use { target -> source.copyTo(target) }
                }
                it.flush()
                it.rename(remote, true)
            }
        } catch (e: Exception) {
            runCatching { if (share.fileExists(temporary)) share.rm(temporary) }
            throw e
        }
    }

       /** Create each remote folder segment before writing a save file. */
    fun ensureRemoteDirectories(folder: String) = withShare { share ->
        val normalized = normalizeRemotePath(folder)
        if (normalized.isBlank()) return@withShare
        var current = ""
        normalized.split('\\').filter { it.isNotBlank() }.forEach { segment ->
            current = if (current.isEmpty()) segment else current + "\\" + segment
            if (!share.folderExists(current)) share.mkdir(current)
        }
    }

 /**
     * Recursively lists files under the ROM root. SMB directory attributes use
     * FILE_ATTRIBUTE_DIRECTORY (0x10). A depth limit protects against unusual
     * or extremely deep NAS directory trees.
     */
    fun listRomFiles(folder: String, maxDepth: Int = 12): List<String> = withShare { share ->
        require(maxDepth >= 0) { "maxDepth must not be negative." }
        val results = mutableListOf<String>()
        val visited = mutableSetOf<String>()

        fun walk(directory: String, depth: Int) {
            if (depth > maxDepth) return
            val normalized = normalizeRemotePath(directory)
            if (!visited.add(normalized.lowercase())) return

            share.list(normalized).forEach { entry ->
                val name = entry.fileName
                if (name == "." || name == ".." || name.isBlank()) return@forEach
                val child = if (normalized.isBlank()) name else "$normalized/$name"
                if ((entry.fileAttributes and DIRECTORY_ATTRIBUTE) != 0L) {
                    if (depth < maxDepth) walk(child, depth + 1)
                } else {
                    results += child
                }
            }
        }

        walk(folder, 0)
        results.sortedBy { it.lowercase() }
    }

    private fun normalizeRemotePath(path: String): String =
        path.replace('\\', '/').trim('/').replace('/', '\\')

    private companion object {
        const val DIRECTORY_ATTRIBUTE = 0x10L
    }
}
