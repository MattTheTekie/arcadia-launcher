package tv.nasarcade

/**
 * Resolves a ROM's console from its directory first, then falls back to its
 * extension. Folder names are normalized, so "Sega 32X", "sega_32x" and
 * "32x" all resolve to the same platform.
 */
object RomScanner {
    private data class SystemInfo(val label: String, val core: String)

    private val systems = mapOf(
        "nes" to SystemInfo("Nintendo Entertainment System", "fceumm"),
        "fds" to SystemInfo("Famicom Disk System", "fceumm"),
        "sfc" to SystemInfo("Super Nintendo", "snes9x"),
        "smc" to SystemInfo("Super Nintendo", "snes9x"),
        "gb" to SystemInfo("Game Boy", "gambatte"),
        "gbc" to SystemInfo("Game Boy Color", "gambatte"),
        "gba" to SystemInfo("Game Boy Advance", "mgba"),
        "gen" to SystemInfo("Sega Mega Drive / Genesis", "genesis_plus_gx"),
        "md" to SystemInfo("Sega Mega Drive / Genesis", "genesis_plus_gx"),
        "sms" to SystemInfo("Sega Master System", "genesis_plus_gx"),
        "gg" to SystemInfo("Sega Game Gear", "genesis_plus_gx"),
        "32x" to SystemInfo("Sega 32X", "picodrive"),
        "iso" to SystemInfo("PlayStation", "pcsx_rearmed"),
        "chd" to SystemInfo("PlayStation", "pcsx_rearmed"),
        "pbp" to SystemInfo("PlayStation", "pcsx_rearmed"),
        "nds" to SystemInfo("Nintendo DS", "melonds")
    )

    private val folderSystems = mapOf(
        "nes" to systems.getValue("nes"),
        "nintendo" to systems.getValue("nes"),
        "nintendoentertainmentsystem" to systems.getValue("nes"),
        "famicom" to systems.getValue("nes"),
        "fds" to systems.getValue("fds"),
        "snes" to systems.getValue("sfc"),
        "supernintendo" to systems.getValue("sfc"),
        "supernintendoentertainmentsystem" to systems.getValue("sfc"),
        "superfamicom" to systems.getValue("sfc"),
        "gameboy" to systems.getValue("gb"),
        "gb" to systems.getValue("gb"),
        "gameboycolor" to systems.getValue("gbc"),
        "gbc" to systems.getValue("gbc"),
        "gameboyadvance" to systems.getValue("gba"),
        "gba" to systems.getValue("gba"),
        "megadrive" to systems.getValue("gen"),
        "segamegadrive" to systems.getValue("gen"),
        "genesis" to systems.getValue("gen"),
        "segagenesis" to systems.getValue("gen"),
        "mastersystem" to systems.getValue("sms"),
        "segamastersystem" to systems.getValue("sms"),
        "sms" to systems.getValue("sms"),
        "gamegear" to systems.getValue("gg"),
        "segagamegear" to systems.getValue("gg"),
        "gg" to systems.getValue("gg"),
        "32x" to systems.getValue("32x"),
        "sega32x" to systems.getValue("32x"),
        "megadrive32x" to systems.getValue("32x"),
        "genesis32x" to systems.getValue("32x"),
        "segacd" to SystemInfo("Sega CD / Mega-CD", "picodrive"),
        "megacd" to SystemInfo("Sega CD / Mega-CD", "picodrive"),
        "segamegacd" to SystemInfo("Sega CD / Mega-CD", "picodrive"),
        "playstation" to systems.getValue("iso"),
        "ps1" to systems.getValue("iso"),
        "psx" to systems.getValue("iso"),
        "sonyplaystation" to systems.getValue("iso"),
        "nds" to systems.getValue("nds"),
        "nintendods" to systems.getValue("nds"),
        "ds" to systems.getValue("nds")
    )

    private fun folderSystem(path: String): SystemInfo? =
        path.replace('\\\\', '/').split('/')
            .dropLast(1)
            .asReversed()
            .firstNotNullOfOrNull { segment ->
                val key = segment.lowercase().filter { it.isLetterOrDigit() }
                folderSystems[key]
            }

    /** RomM's platform slug is authoritative when the filename is nonstandard. */
    fun fromRomM(entry: RomMEntry): Game? {
        val extension = entry.fileName.substringAfterLast('.', "").lowercase()
        val platform = entry.platform.lowercase().replace('_', '-').trim()
        val info = systems[extension] ?: rommPlatforms[platform] ?: return null
        return Game(entry.title, info.label, "romm://${entry.id}/${entry.fileName}",
            info.core, entry.id, entry.fileName)
    }

    private val rommPlatforms = mapOf(
        "nes" to systems.getValue("nes"), "famicom" to systems.getValue("nes"),
        "snes" to systems.getValue("sfc"), "super-nintendo" to systems.getValue("sfc"),
        "gb" to systems.getValue("gb"), "gbc" to systems.getValue("gbc"),
        "gba" to systems.getValue("gba"), "genesis" to systems.getValue("gen"),
        "megadrive" to systems.getValue("gen"), "mega-drive" to systems.getValue("gen"),
        "master-system" to systems.getValue("sms"), "mastersystem" to systems.getValue("sms"),
        "game-gear" to systems.getValue("gg"), "gamegear" to systems.getValue("gg"),
        "32x" to systems.getValue("32x"), "sega-32x" to systems.getValue("32x"),
        "sega-cd" to SystemInfo("Sega CD / Mega-CD", "picodrive"),
        "mega-cd" to SystemInfo("Sega CD / Mega-CD", "picodrive"),
        "psx" to systems.getValue("iso"), "ps1" to systems.getValue("iso"),
        "playstation" to systems.getValue("iso"), "nds" to systems.getValue("nds"),
        "nintendo-ds" to systems.getValue("nds")
    )

    fun fromRemotePaths(paths: List<String>): List<Game> = paths.mapNotNull { rawPath ->
        val path = rawPath.replace('\\\\', '/')
        val fileName = path.substringAfterLast('/')
        val extension = fileName.substringAfterLast('.', "").lowercase()
        // Folder layout wins over ambiguous extensions; extension remains a fallback.
        val info = folderSystem(path) ?: systems[extension] ?: return@mapNotNull null
        if (extension !in systems.keys) return@mapNotNull null
        Game(fileName.substringBeforeLast('.'), info.label, path, info.core)
    }.distinctBy { it.remoteRomPath.lowercase() }
        .sortedBy { it.title.lowercase() }
}
