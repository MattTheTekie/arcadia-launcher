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
    private val onFocus: (Game) -> Unit = {},
    private val onFavoriteToggle: (Game, Boolean) -> Unit = { _, _ -> },
    private val isFavorite: (Game) -> Boolean = { false },
    private val onRecentLongPress: ((Game) -> Unit)? = null
) : RecyclerView.Adapter<GameAdapter.Holder>() {
    class Holder(v: View) : RecyclerView.ViewHolder(v) {
        val title: TextView = v.findViewById(R.id.gameTitle)
        val system: TextView = v.findViewById(R.id.gameSystem)
        val art: ImageView = v.findViewById(R.id.gameArtwork)
        val placeholder: TextView = v.findViewById(R.id.artPlaceholder)
        val favorite: TextView = v.findViewById(R.id.favoriteToggle)
    }
    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
        Holder(LayoutInflater.from(parent.context).inflate(R.layout.item_game, parent, false).also { disableSoundEffects(it) })
    private fun disableSoundEffects(view: View) {
        view.isSoundEffectsEnabled = false
        if (view is ViewGroup) for (index in 0 until view.childCount) disableSoundEffects(view.getChildAt(index))
    }

    override fun getItemCount() = games.size
    override fun onBindViewHolder(holder: Holder, position: Int) {
        val game = games[position]
        holder.title.text = game.title
        holder.system.text = game.system.uppercase()
        holder.placeholder.text = game.title.take(1).uppercase()
        val favorite = isFavorite(game)
        holder.favorite.text = if (favorite) "★" else "☆"
        holder.favorite.contentDescription = if (favorite) "Remove from favorites" else "Add to favorites"
        holder.favorite.setOnClickListener {
            ArcadeAudio.confirmSound()
            onFavoriteToggle(game, !favorite)
        }
        ArtworkLoader.load(holder.itemView.context, game, holder.art, ArtworkLoader.Kind.SNAP, holder.placeholder)
        holder.itemView.setOnClickListener { ArcadeAudio.uiSound(true); onClick(game) }
        holder.itemView.setOnLongClickListener {
            if (onRecentLongPress != null) {
                ArcadeAudio.confirmSound()
                onRecentLongPress.invoke(game)
            } else {
                val nowFavorite = !isFavorite(game)
                ArcadeAudio.confirmSound()
                onFavoriteToggle(game, nowFavorite)
                android.widget.Toast.makeText(
                    holder.itemView.context,
                    if (nowFavorite) "Added to favorites" else "Removed from favorites",
                    android.widget.Toast.LENGTH_SHORT
                ).show()
            }
            true
        }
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
    fun submit(items: List<Game>) {
        val next = items.toList()
        val diff = androidx.recyclerview.widget.DiffUtil.calculateDiff(object : androidx.recyclerview.widget.DiffUtil.Callback() {
            override fun getOldListSize() = games.size
            override fun getNewListSize() = next.size
            override fun areItemsTheSame(oldItemPosition: Int, newItemPosition: Int) =
                games[oldItemPosition].remoteRomPath == next[newItemPosition].remoteRomPath
            override fun areContentsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean {
                val old = games[oldItemPosition]
                val new = next[newItemPosition]
                return old.title == new.title && old.system == new.system &&
                    isFavorite(old) == isFavorite(new)
            }
        })
        games = next
        diff.dispatchUpdatesTo(this)
    }
}
