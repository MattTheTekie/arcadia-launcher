package tv.nasarcade

data class Game(
    val title: String,
    val system: String,
    val remoteRomPath: String,
    val coreId: String,
    val rommId: Long? = null,
    val rommFileName: String? = null
)
