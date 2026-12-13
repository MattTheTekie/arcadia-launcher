package tv.nasarcade

import org.junit.Assert.assertEquals
import org.junit.Test

class RomScannerTest {
    @Test fun detectsSupportedExtensions() {
        val games = RomScanner.fromRemotePaths(listOf(
            "ROMs/Mario.nes",
            "ROMs/Handheld/Pokemon.gba",
            "ROMs/unknown.txt"
        ))
        assertEquals(2, games.size)
        assertEquals("Nintendo Entertainment System", games.first { it.title == "Mario" }.system)
        assertEquals("mgba", games.first { it.title == "Pokemon" }.coreId)
        assertEquals("ROMs/Handheld/Pokemon.gba", games.first { it.title == "Pokemon" }.remoteRomPath)
    }

    @Test fun normalizesSeparatorsAndSorts() {
        val games = RomScanner.fromRemotePaths(listOf(
            "SNES\\Zelda.sfc",
            "NES/Mario.nes"
        ))
        assertEquals(listOf("Mario", "Zelda"), games.map { it.title })
        assertEquals("SNES/Zelda.sfc", games.last().remoteRomPath)
    }

    @Test fun ignoresUnknownFilesAndDuplicatePaths() {
        val games = RomScanner.fromRemotePaths(listOf(
            "ROMs/game.nes",
            "ROMs/game.nes",
            "ROMs/readme.txt"
        ))
        assertEquals(1, games.size)
    }

    @Test fun excludesCueFilesButRecognizesNintendo64Roms() {
        val games = RomScanner.fromRemotePaths(listOf("disc.cue", "game.n64"))
        assertEquals(1, games.size)
        assertEquals("Nintendo 64", games.single().system)
        assertEquals("mupen64plus_next", games.single().coreId)
    }

    @Test fun mapsStandalonePlayStationImagesToInstalledCore() {
        val game = RomScanner.fromRemotePaths(listOf("PSX/game.chd")).single()
        assertEquals("pcsx_rearmed", game.coreId)
    }

}
