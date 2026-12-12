package tv.nasarcade

import org.junit.Assert.assertEquals
import org.junit.Test

class RomScannerTest {
    @Test fun recognizesSupportedRomExtensionsAndIgnoresUnknownFiles() {
        val games = RomScanner.fromRemotePaths(listOf(
            "ROMs/Super Mario World.sfc",
            "ROMs/Pokemon.gba",
            "ROMs/readme.txt"
        ))
        assertEquals(2, games.size)
        assertEquals("Super Mario World", games[0].title)
        assertEquals("snes9x", games[0].coreId)
        assertEquals("mgba", games[1].coreId)
    }
}
