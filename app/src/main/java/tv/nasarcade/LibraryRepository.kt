package tv.nasarcade

import android.content.Context

class LibraryRepository(private val context: Context) {
    private val smb = SmbRepository(context)

    /** Lists supported ROM files directly under the configured SMB ROM root. */
    fun scan(): List<Game> {
        val root = context.getSharedPreferences("smb", Context.MODE_PRIVATE)
            .getString("romFolder", "ROMs") ?: "ROMs"
        return RomScanner.fromRemotePaths(smb.listRomFiles(root))
    }
}
