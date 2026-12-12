package tv.nasarcade

/**
 * Converts supported ROM paths from the configured SMB library into display entries.
 * Paths may include nested folders; the full remote path is retained for loading.
 */
object RomScanner {
    private data class SystemInfo(val label: String, val core: String)
    private val systems = mapOf(
        "nes" to SystemInfo("Nintendo Entertainment System", "fceumm"),
        "fds" to SystemInfo("Famicom Disk System", "nestopia"),
        "sfc" to SystemInfo("Super Nintendo", "snes9x"),
        "smc" to SystemInfo("Super Nintendo", "snes9x"),
        "gb" to SystemInfo("Game Boy", "gambatte"),
        "gbc" to SystemInfo("Game Boy Color", "gambatte"),
        "gba" to SystemInfo("Game Boy Advance", "mgba"),
        "gen" to SystemInfo("Sega Mega Drive", "genesis_plus_gx"),
        "md" to SystemInfo("Sega Mega Drive", "genesis_plus_gx"),
        "sms" to SystemInfo("Sega Master System", "genesis_plus_gx"),
        "gg" to SystemInfo("Game Gear", "genesis_plus_gx"),
        "cue" to SystemInfo("CD-based system", "beetle_psx"),
        "iso" to SystemInfo("Disc image", "beetle_psx"),
        "chd" to SystemInfo("Disc image", "beetle_psx"),
        "pbp" to SystemInfo("PlayStation", "pcsx_rearmed"),
        "n64" to SystemInfo("Nintendo 64", "mupen64plus_next"),
        "z64" to SystemInfo("Nintendo 64", "mupen64plus_next"),
        "v64" to SystemInfo("Nintendo 64", "mupen64plus_next"),
        "nds" to SystemInfo("Nintendo DS", "melonds")
    )

    fun fromRemotePaths(paths: List<String>): List<Game> = paths.mapNotNull { path ->
        val normalized = path.replace('\\', '/')
        val fileName = normalized.substringAfterLast('/')
        val ext = fileName.substringAfterLast('.', "").lowercase()
        val system = systems[ext] ?: return@mapNotNull null
        Game(fileName.substringBeforeLast('.'), system.label, normalized, system.core)
    }.distinctBy { it.remoteRomPath.lowercase() }
        .sortedBy { it.title.lowercase() }
}
