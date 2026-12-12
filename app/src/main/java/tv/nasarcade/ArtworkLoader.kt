package tv.nasarcade

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.widget.ImageView
import android.widget.TextView
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

object ArtworkLoader {
    enum class Kind { SNAP, BOX }
    private val executor = Executors.newFixedThreadPool(4)
    private val cache = object : android.util.LruCache<String, Bitmap>(24 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount / 1024
    }
    private val repositories = mapOf(
        "fceumm" to "Nintendo_-_Nintendo_Entertainment_System",
        "snes9x" to "Nintendo_-_Super_Nintendo_Entertainment_System",
        "gambatte" to "Nintendo_-_Game_Boy",
        "mgba" to "Nintendo_-_Game_Boy_Advance",
        "genesis_plus_gx" to "Sega_-_Mega_Drive_-_Genesis",
        "pcsx_rearmed" to "Sony_-_PlayStation",
        "melonds" to "Nintendo_-_Nintendo_DS"
    )

    fun load(context: Context, game: Game, view: ImageView, kind: Kind = Kind.SNAP, placeholder: TextView? = null) {
        val key = game.remoteRomPath + kind.name
        view.tag = key
        cache.get(key)?.let { view.setImageBitmap(it); placeholder?.visibility = android.view.View.GONE; return }
        view.setImageDrawable(null)
        placeholder?.visibility = android.view.View.VISIBLE
        executor.execute {
            val bitmap = fetch(game, kind)
            if (bitmap != null) cache.put(key, bitmap)
            view.post {
                if (view.tag == key && bitmap != null) {
                    view.setImageBitmap(bitmap)
                    placeholder?.visibility = android.view.View.GONE
                }
            }
        }
    }

    private fun fetch(game: Game, kind: Kind): Bitmap? {
        val repo = repositories[game.coreId] ?: return null
        val clean = game.title.replace(Regex("[&*/:<>?\\\\|\\\" ]"), "_").trim()
        val names = linkedSetOf(clean, game.title, "${game.title} (USA)", "${game.title} (Europe)")
        val folders = if (kind == Kind.SNAP) listOf("Named_Snaps", "Named_Boxarts") else listOf("Named_Boxarts", "Named_Snaps")
        for (folder in folders) for (name in names) {
            val encoded = Uri.encode(name, "!$&'()*+,;=:@-._~")
            val url = "https://raw.githubusercontent.com/libretro-thumbnails/$repo/master/$folder/$encoded.png"
            val bitmap = runCatching {
                val connection = URL(url).openConnection() as HttpURLConnection
                connection.connectTimeout = 3000
                connection.readTimeout = 4000
                connection.setRequestProperty("User-Agent", "NAS-Arcade")
                connection.connect()
                if (connection.responseCode != 200) {
                    connection.disconnect()
                    null
                } else {
                    connection.inputStream.use { BitmapFactory.decodeStream(it) }.also { connection.disconnect() }
                }
            }.getOrNull()
            if (bitmap != null) return bitmap
        }
        return null
    }
}
