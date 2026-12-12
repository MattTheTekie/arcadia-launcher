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
 * SMB transfer layer. ROM and save payloads are staged only in cacheDir.
 * This is a prototype: remote directory creation and atomic save commits remain TODO.
 */
class SmbRepository(private val context: Context) {
    private fun <T> withShare(block: (DiskShare) -> T): T {
        val p = context.getSharedPreferences("smb", Context.MODE_PRIVATE)
        val host = p.getString("host", "")!!.trim()
        val shareName = p.getString("share", "")!!.trim()
        require(host.isNotBlank() && shareName.isNotBlank()) { "Configure SMB host and share first." }
        val auth = AuthenticationContext(
            p.getString("username", "") ?: "",
            (p.getString("password", "") ?: "").toCharArray(),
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
        val remote = remotePath.replace("/", "\\").trimStart('\\')
        val handle = share.openFile(
            remote, EnumSet.of(AccessMask.GENERIC_READ), null,
            SMB2ShareAccess.ALL, SMB2CreateDisposition.FILE_OPEN, null
        )
        handle.use {
            it.inputStream.use { source ->
                cacheFile.outputStream().use { target -> source.copyTo(target) }
            }
        }
        cacheFile
    }

    fun uploadFromCache(cacheFile: File, remotePath: String) = withShare { share ->
        val remote = remotePath.replace("/", "\\").trimStart('\\')
        val handle = share.openFile(
            remote, EnumSet.of(AccessMask.GENERIC_WRITE), null,
            SMB2ShareAccess.ALL, SMB2CreateDisposition.FILE_OVERWRITE_IF, null
        )
        handle.use {
            cacheFile.inputStream().use { source ->
                it.outputStream.use { target -> source.copyTo(target) }
            }
        }
    }

    fun listRomFiles(folder: String): List<String> = withShare { share ->
        val path = folder.replace("/", "\\").trimEnd('\\')
        share.list(path).filter { it.fileName != "." && it.fileName != ".." }
            .map { if (path.isBlank()) it.fileName else "$path/${it.fileName}" }
    }
}
