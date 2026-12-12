package tv.nasarcade

/**
 * Converts files in the configured SMB ROM root into displayable entries.
 * This first scanner supports files directly inside the root folder; nested
 * folder traversal and per-system core selection are follow-up integration work.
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
        val ext = path.substringAfterLast('.', "").lowercase()
        val system = systems[ext] ?: return@mapNotNull null
        Game(path.substringAfterLast('/').substringBeforeLast('.'), system.label, path, system.core)
    }.sortedBy { it.title.lowercase() }
}
