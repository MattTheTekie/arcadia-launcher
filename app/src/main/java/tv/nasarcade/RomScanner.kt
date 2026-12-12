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

    private val rommPlatforms = mapOf(
        "nes" to SystemInfo("Nintendo Entertainment System", "fceumm"),
        "famicom" to SystemInfo("Nintendo Entertainment System", "fceumm"),
        "snes" to SystemInfo("Super Nintendo", "snes9x"),
        "super-nintendo" to SystemInfo("Super Nintendo", "snes9x"),
        "gb" to SystemInfo("Game Boy", "gambatte"),
        "gbc" to SystemInfo("Game Boy Color", "gambatte"),
        "gba" to SystemInfo("Game Boy Advance", "mgba"),
        "genesis" to SystemInfo("Sega Mega Drive", "genesis_plus_gx"),
        "megadrive" to SystemInfo("Sega Mega Drive", "genesis_plus_gx"),
        "master-system" to SystemInfo("Sega Master System", "genesis_plus_gx"),
        "mastersystem" to SystemInfo("Sega Master System", "genesis_plus_gx"),
        "game-gear" to SystemInfo("Sega Game Gear", "genesis_plus_gx"),
        "gamegear" to SystemInfo("Sega Game Gear", "genesis_plus_gx"),
        "psx" to SystemInfo("PlayStation", "pcsx_rearmed"),
        "playstation" to SystemInfo("PlayStation", "pcsx_rearmed"),
        "n64" to SystemInfo("Nintendo 64", "mupen64plus_next"),
        "nintendo-64" to SystemInfo("Nintendo 64", "mupen64plus_next"),
        "nds" to SystemInfo("Nintendo DS", "melonds"),
        "nintendo-ds" to SystemInfo("Nintendo DS", "melonds")
    )

    /** RomM may store archives or nonstandard filenames; use its platform slug as a fallback. */
    fun fromRomM(entry: RomMEntry): Game? {
        val extension = entry.fileName.substringAfterLast('.', "").lowercase()
        val platform = entry.platform.lowercase().replace('_', '-').trim()
        val info = systems[extension] ?: rommPlatforms[platform] ?: return null
        return Game(
            title = entry.title,
            system = info.label,
            remoteRomPath = "romm://${entry.id}/${entry.fileName}",
            coreId = info.core,
            rommId = entry.id,
            rommFileName = entry.fileName
        )
    }

    fun fromRemotePaths(paths: List<String>): List<Game> = paths.mapNotNull { path ->
        val normalized = path.replace('\\', '/')
        val fileName = normalized.substringAfterLast('/')
        val ext = fileName.substringAfterLast('.', "").lowercase()
        val system = systems[ext] ?: return@mapNotNull null
        Game(fileName.substringBeforeLast('.'), system.label, normalized, system.core)
    }.distinctBy { it.remoteRomPath }
        .sortedBy { it.title.lowercase() }
}
