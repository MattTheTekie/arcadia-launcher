package tv.nasarcade

import android.content.Context

class LibraryRepository(context: Context) {
    private val smb = SmbRepository(context)

    /** Lists supported ROM files directly under the configured SMB ROM root. */
    fun scan(root: String = "ROMs"): List<Game> =
        RomScanner.fromRemotePaths(smb.listRomFiles(root))

    fun testConnection(root: String = ""): List<String> = smb.listRomFiles(root)
}
