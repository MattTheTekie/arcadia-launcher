package tv.nasarcade

data class Game(
    val title: String,
    val system: String,
    val remoteRomPath: String,
    val coreId: String,
    val rommId: Long? = null,
    val rommFileName: String? = null,
    val flashpointZipUrl: String? = null,
    val flashpointLaunchCommand: String? = null,
    val flashpointDeveloper: String? = null,
    val flashpointDescription: String? = null,
    val flashpointTags: String? = null
) {
    val isFlashpoint: Boolean get() = system.equals("Flashpoint", true) && remoteRomPath.startsWith("flashpoint://")
}
