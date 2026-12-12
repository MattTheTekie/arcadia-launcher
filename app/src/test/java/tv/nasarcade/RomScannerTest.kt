package tv.nasarcade

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RomScannerTest {
    @Test fun recognizesSupportedRomExtensionsAndIgnoresUnknownFiles() {
        val games = RomScanner.fromRemotePaths(listOf(
            "ROMs/Super Mario World.sfc",
            "ROMs/Pokemon.gba",
            "ROMs/readme.txt"
        ))
        assertEquals(2, games.size)
        val snes = games.first { it.title == "Super Mario World" }
        val gba = games.first { it.title == "Pokemon" }
        assertEquals("snes9x", snes.coreId)
        assertEquals("mgba", gba.coreId)
        assertTrue(games.all { it.remoteRomPath.startsWith("ROMs/") })
    }
}
