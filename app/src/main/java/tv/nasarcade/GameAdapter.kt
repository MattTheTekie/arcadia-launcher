package tv.nasarcade

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView

class GameAdapter(
    private var games: List<Game>,
    private val onClick: (Game) -> Unit
) : RecyclerView.Adapter<GameAdapter.Holder>() {
    class Holder(v: View) : RecyclerView.ViewHolder(v) {
        val title: TextView = v.findViewById(R.id.gameTitle)
        val system: TextView = v.findViewById(R.id.gameSystem)
    }
    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
        Holder(LayoutInflater.from(parent.context).inflate(R.layout.item_game, parent, false))
    override fun getItemCount() = games.size
    override fun onBindViewHolder(holder: Holder, position: Int) {
        val game = games[position]
        holder.title.text = game.title
        holder.system.text = game.system
        holder.itemView.setOnClickListener { onClick(game) }
    }
    fun submit(items: List<Game>) { games = items; notifyDataSetChanged() }
}
