package tv.nasarcade

import android.graphics.Color
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView

class GameAdapter(
    private var games: List<Game>,
    private val onClick: (Game) -> Unit,
    private val onFocus: (Game) -> Unit = {}
) : RecyclerView.Adapter<GameAdapter.Holder>() {
    class Holder(v: View) : RecyclerView.ViewHolder(v) {
        val title: TextView = v.findViewById(R.id.gameTitle)
        val system: TextView = v.findViewById(R.id.gameSystem)
        val art: ImageView = v.findViewById(R.id.gameArtwork)
        val placeholder: TextView = v.findViewById(R.id.artPlaceholder)
    }
    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
        Holder(LayoutInflater.from(parent.context).inflate(R.layout.item_game, parent, false))
    override fun getItemCount() = games.size
    override fun onBindViewHolder(holder: Holder, position: Int) {
        val game = games[position]
        holder.title.text = game.title
        holder.system.text = game.system.uppercase()
        holder.placeholder.text = game.title.take(1).uppercase()
        ArtworkLoader.load(holder.itemView.context, game, holder.art, ArtworkLoader.Kind.SNAP, holder.placeholder)
        holder.itemView.setOnClickListener { ArcadeAudio.uiSound(true); onClick(game) }
        holder.itemView.setOnKeyListener { view, keyCode, event ->
            if (event.action == android.view.KeyEvent.ACTION_UP &&
                (keyCode == android.view.KeyEvent.KEYCODE_BUTTON_A ||
                 keyCode == android.view.KeyEvent.KEYCODE_BUTTON_1)) {
                view.performClick()
                true
            } else false
        }
        holder.itemView.setOnFocusChangeListener { view, focused ->
            view.isSelected = focused
            view.animate().cancel()
            view.animate().scaleX(if (focused) 1.035f else 1f)
                .scaleY(if (focused) 1.035f else 1f)
                .setDuration(130L).start()
            view.elevation = if (focused) 12f * view.resources.displayMetrics.density else 2f * view.resources.displayMetrics.density
            if (focused) onFocus(game)
        }
    }
    fun submit(items: List<Game>) { games = items; notifyDataSetChanged() }
}
