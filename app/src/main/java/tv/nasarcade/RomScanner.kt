package tv.nasarcade

/**
 * Platform-aware ROM scanner. Directory names take precedence over extensions,
 * which is important for shared extensions such as .bin and .iso.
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
        "nds" to SystemInfo("Nintendo DS", "melonds"),
        "n64" to SystemInfo("Nintendo 64", "mupen64plus_next"),
        "z64" to SystemInfo("Nintendo 64", "mupen64plus_next"),
        "v64" to SystemInfo("Nintendo 64", "mupen64plus_next"),
        "vb" to SystemInfo("Nintendo Virtual Boy", "mednafen_vb"),
        "gen" to SystemInfo("Sega Mega Drive / Genesis", "genesis_plus_gx"),
        "md" to SystemInfo("Sega Mega Drive / Genesis", "genesis_plus_gx"),
        "sms" to SystemInfo("Sega Master System", "genesis_plus_gx"),
        "gg" to SystemInfo("Sega Game Gear", "genesis_plus_gx"),
        "32x" to SystemInfo("Sega 32X", "picodrive"),
        "a26" to SystemInfo("Atari 2600", "stella"),
        "a52" to SystemInfo("Atari 5200", "atari800"),
        "a78" to SystemInfo("Atari 7800", "prosystem"),
        "lnx" to SystemInfo("Atari Lynx", "handy"),
        "j64" to SystemInfo("Atari Jaguar", "virtualjaguar"),
        "jag" to SystemInfo("Atari Jaguar", "virtualjaguar"),
        "pce" to SystemInfo("PC Engine / TurboGrafx-16", "beetle_pce_fast"),
        "sgx" to SystemInfo("SuperGrafx", "beetle_pce_fast"),
        "d64" to SystemInfo("Commodore 64", "vice_x64"),
        "t64" to SystemInfo("Commodore 64", "vice_x64"),
        "tap" to SystemInfo("Commodore 64 / ZX Spectrum", "vice_x64"),
        "prg" to SystemInfo("Commodore 64", "vice_x64"),
        "crt" to SystemInfo("Commodore 64", "vice_x64"),
        "adf" to SystemInfo("Amiga", "puae"),
        "adz" to SystemInfo("Amiga", "puae"),
        "dms" to SystemInfo("Amiga", "puae"),
        "ipf" to SystemInfo("Amiga", "puae"),
        "z80" to SystemInfo("ZX Spectrum", "fuse"),
        "sna" to SystemInfo("ZX Spectrum", "fuse"),
        "szx" to SystemInfo("ZX Spectrum", "fuse"),
        "tzx" to SystemInfo("ZX Spectrum", "fuse"),
        "cso" to SystemInfo("PlayStation Portable", "ppsspp"),
        "pbp" to SystemInfo("PlayStation", "pcsx_rearmed"),
        "chd" to SystemInfo("PlayStation", "pcsx_rearmed"),
        "iso" to SystemInfo("PlayStation", "pcsx_rearmed"),
        "gdi" to SystemInfo("Sega Dreamcast", "flycast"),
        "cdi" to SystemInfo("Sega Dreamcast", "flycast")
    )

    private val folderSystems = mutableMapOf<String, SystemInfo>().apply {
        fun add(info: SystemInfo, vararg names: String) {
            names.forEach { name -> put(name.lowercase().filter { it.isLetterOrDigit() }, info) }
        }
        add(systems.getValue("nes"), "NES", "Nintendo", "Nintendo Entertainment System", "Famicom", "FC", "Family Computer")
        add(systems.getValue("fds"), "FDS", "Famicom Disk System")
        add(systems.getValue("sfc"), "SNES", "Super Nintendo", "Super Nintendo Entertainment System", "Super Famicom", "SFC")
        add(systems.getValue("gb"), "Game Boy", "GB", "DMG")
        add(systems.getValue("gbc"), "Game Boy Color", "GBC")
        add(systems.getValue("gba"), "Game Boy Advance", "GBA")
        add(systems.getValue("nds"), "Nintendo DS", "NDS", "DS", "DSi")
        add(systems.getValue("n64"), "Nintendo 64", "N64", "Ultra 64")
        add(systems.getValue("vb"), "Virtual Boy", "Nintendo Virtual Boy", "VB")
        add(systems.getValue("gen"), "Mega Drive", "Sega Mega Drive", "Genesis", "Sega Genesis", "MD", "MegaDrive")
        add(systems.getValue("sms"), "Master System", "Sega Master System", "SMS", "Mark III")
        add(systems.getValue("gg"), "Game Gear", "Sega Game Gear", "GG")
        add(systems.getValue("32x"), "32X", "Sega 32X", "Mega Drive 32X", "Genesis 32X", "Super 32X")
        add(SystemInfo("Sega CD / Mega-CD", "picodrive"), "Sega CD", "Mega CD", "Mega-CD", "MegaCD", "Sega Mega CD")
        add(SystemInfo("Sega Saturn", "yabasanshiro"), "Saturn", "Sega Saturn", "SS")
        add(SystemInfo("Sega Dreamcast", "flycast"), "Dreamcast", "Sega Dreamcast", "DC")
        add(systems.getValue("a26"), "Atari 2600", "2600", "VCS", "Atari VCS")
        add(systems.getValue("a52"), "Atari 5200", "5200")
        add(systems.getValue("a78"), "Atari 7800", "7800")
        add(systems.getValue("lnx"), "Atari Lynx", "Lynx")
        add(systems.getValue("jag"), "Atari Jaguar", "Jaguar")
        add(SystemInfo("Atari ST", "hatari"), "Atari ST", "AtariST", "ST", "STE")
        add(systems.getValue("pce"), "PC Engine", "PC Engine CD", "TurboGrafx 16", "TurboGrafx-16", "TG16", "PCE", "TG-CD", "Turbo CD")
        add(systems.getValue("sgx"), "SuperGrafx", "PC Engine SuperGrafx", "SGX")
        add(systems.getValue("d64"), "Commodore 64", "C64", "Commodore", "CBM 64")
        add(systems.getValue("adf"), "Amiga", "Commodore Amiga", "Amiga 500", "Amiga 1200", "A500", "A1200")
        add(systems.getValue("z80"), "ZX Spectrum", "ZXSpectrum", "Spectrum", "Sinclair")
        add(SystemInfo("MSX", "bluemsx"), "MSX", "MSX1", "MSX2", "MSX2+")
        add(SystemInfo("Neo Geo", "fbneo"), "Neo Geo", "NeoGeo", "MVS")
        add(SystemInfo("Neo Geo Pocket", "mednafen_ngp"), "Neo Geo Pocket", "NGP")
        add(SystemInfo("Neo Geo Pocket Color", "mednafen_ngp"), "Neo Geo Pocket Color", "NGPC")
        add(SystemInfo("WonderSwan", "mednafen_wswan"), "WonderSwan", "WS")
        add(SystemInfo("WonderSwan Color", "mednafen_wswan"), "WonderSwan Color", "WSC")
        add(SystemInfo("PlayStation", "pcsx_rearmed"), "PlayStation", "PS1", "PSX", "Sony PlayStation", "PSOne")
        add(SystemInfo("PlayStation 2", "pcsx2"), "PlayStation 2", "PS2", "Sony PlayStation 2")
        add(SystemInfo("PlayStation Portable", "ppsspp"), "PlayStation Portable", "PSP", "Sony PSP")
        add(SystemInfo("Nintendo GameCube", "dolphin"), "GameCube", "Nintendo GameCube", "GC", "NGC")
        add(SystemInfo("Nintendo Wii", "dolphin"), "Wii", "Nintendo Wii")
    }

    private fun folderSystem(path: String): SystemInfo? =
        path.replace('\\', '/').split('/')
            .dropLast(1)
            .asReversed()
            .firstNotNullOfOrNull { segment ->
                folderSystems[segment.lowercase().filter { it.isLetterOrDigit() }]
            }

    private val rommPlatforms = mapOf(
        "nes" to systems.getValue("nes"), "famicom" to systems.getValue("nes"),
        "snes" to systems.getValue("sfc"), "super-nintendo" to systems.getValue("sfc"),
        "gb" to systems.getValue("gb"), "gbc" to systems.getValue("gbc"),
        "gba" to systems.getValue("gba"), "nds" to systems.getValue("nds"),
        "nintendo-ds" to systems.getValue("nds"),
        "nintendo-64" to systems.getValue("n64"), "n64" to systems.getValue("n64"),
        "genesis" to systems.getValue("gen"), "megadrive" to systems.getValue("gen"),
        "mega-drive" to systems.getValue("gen"), "master-system" to systems.getValue("sms"),
        "game-gear" to systems.getValue("gg"), "32x" to systems.getValue("32x"),
        "atari-2600" to systems.getValue("a26"), "atari-5200" to systems.getValue("a52"),
        "atari-7800" to systems.getValue("a78"), "atari-lynx" to systems.getValue("lnx"),
        "atari-jaguar" to systems.getValue("jag"), "pc-engine" to systems.getValue("pce"),
        "turbografx-16" to systems.getValue("pce"), "commodore-64" to systems.getValue("d64"),
        "amiga" to systems.getValue("adf"), "zx-spectrum" to systems.getValue("z80"),
        "playstation" to SystemInfo("PlayStation", "pcsx_rearmed"),
        "psx" to SystemInfo("PlayStation", "pcsx_rearmed"),
        "playstation-2" to SystemInfo("PlayStation 2", "pcsx2"),
        "ps2" to SystemInfo("PlayStation 2", "pcsx2"),
        "psp" to SystemInfo("PlayStation Portable", "ppsspp"),
        "dreamcast" to SystemInfo("Sega Dreamcast", "flycast"),
        "saturn" to SystemInfo("Sega Saturn", "yabasanshiro")
    )

    /** Resolve stale library metadata against the selected console and ROM extension. */
    fun defaultCoreFor(system: String, romPath: String, fallback: String): String {
        val name = system.lowercase()
        return when {
            "nintendo ds" in name || name == "nds" -> "melonds"
            "nintendo entertainment" in name || "famicom" in name || name == "nes" -> "fceumm"
            "super nintendo" in name || "super famicom" in name -> "snes9x"
            "game boy advance" in name -> "mgba"
            "game boy color" in name || "game boy" in name -> "gambatte"
            "nintendo 64" in name -> "mupen64plus_next"
            "mega drive" in name || "genesis" in name || "master system" in name || "game gear" in name -> "genesis_plus_gx"
            "32x" in name || "sega cd" in name -> "picodrive"
            "playstation portable" in name -> "ppsspp"
            "playstation 2" in name -> "pcsx2"
            "playstation" in name -> "pcsx_rearmed"
            "dreamcast" in name -> "flycast"
            "atari 2600" in name -> "stella"
            "atari 5200" in name -> "atari800"
            "atari 7800" in name -> "prosystem"
            "atari lynx" in name -> "handy"
            "atari jaguar" in name -> "virtualjaguar"
            "virtual boy" in name -> "mednafen_vb"
            "pc engine" in name || "turbografx" in name || "supergrafx" in name -> "beetle_pce_fast"
            "commodore 64" in name -> "vice_x64"
            "amiga" in name -> "puae"
            "spectrum" in name -> "fuse"
            else -> if (system.isNotBlank()) fallback
                else systems[romPath.substringAfterLast('.', "").lowercase()]?.core ?: fallback
        }
    }

    fun fromRomM(entry: RomMEntry): Game? {
        val extension = entry.fileName.substringAfterLast('.', "").lowercase()
        // A CUE sheet references companion track files; downloading it alone is not playable.
        if (extension == "cue") return null
        val platform = entry.platform.lowercase().replace('_', '-').trim()
        val info = rommPlatforms[platform] ?: systems[extension] ?: return null
        return Game(entry.title, info.label, "romm://\${entry.id}/\${entry.fileName}",
            info.core, entry.id, entry.fileName)
    }

    fun fromRemotePaths(paths: List<String>): List<Game> = paths.mapNotNull { rawPath ->
        val path = rawPath.replace('\\', '/')
        val fileName = path.substringAfterLast('/')
        val extension = fileName.substringAfterLast('.', "").lowercase()
        val folderInfo = folderSystem(path)
        val info = folderInfo ?: systems[extension] ?: return@mapNotNull null
        // Accept ambiguous extensions only when a recognized platform folder disambiguates them.
        val allowed = extension in systems.keys || (folderInfo != null && extension in setOf("bin", "rom", "img", "ccd", "zip", "rar", "7z"))
        if (!allowed) return@mapNotNull null
        Game(fileName.substringBeforeLast('.'), info.label, path, info.core)
    }.distinctBy { it.remoteRomPath.lowercase() }
        .sortedBy { it.title.lowercase() }
}
