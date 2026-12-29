package ca.pkay.rcloneexplorer.RecyclerViewAdapters

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import ca.pkay.rcloneexplorer.Items.FavoriteItem
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.util.FavoritesRepository

class FavoritesAdapter(
    private val onItemClick: (FavoritesRepository.FavoriteDisplayEntry) -> Unit,
    private val onOptionsClick: (View, FavoritesRepository.FavoriteDisplayEntry) -> Unit
) : RecyclerView.Adapter<FavoritesAdapter.ViewHolder>() {

    private var entries: List<FavoritesRepository.FavoriteDisplayEntry> = emptyList()

    fun setEntries(newEntries: List<FavoritesRepository.FavoriteDisplayEntry>) {
        entries = newEntries
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_favorite, parent, false)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val entry = entries[position]
        val fav = entry.favorite
        val fileItem = entry.fileItem
        val context = holder.itemView.context

        holder.icon.setImageResource(if (fav.isDir) R.drawable.ic_folder else R.drawable.ic_file)
        holder.name.text = fav.name
        holder.remoteBadge.text = entry.remoteDisplayName

        val displayParent = if (FavoriteItem.isRootPath(fav.remoteName, fav.path)) {
            context.getString(R.string.favorites_root_folder)
        } else {
            FavoriteItem.displayParentPath(fav.remoteName, fav.path)
        }
        holder.path.text = displayParent

        if (!entry.isRemoteAvailable) {
            holder.itemView.alpha = 0.65f
            holder.meta.text = context.getString(R.string.favorites_remote_missing)
            holder.meta.visibility = View.VISIBLE
        } else {
            holder.itemView.alpha = 1f
            if (fav.isDir) {
                val time = fileItem?.humanReadableModTime.orEmpty()
                holder.meta.text = time
                holder.meta.visibility = if (time.isBlank()) View.GONE else View.VISIBLE
            } else {
                val size = fileItem?.humanReadableSize.orEmpty()
                val time = fileItem?.humanReadableModTime.orEmpty()
                val metaText = when {
                    size.isNotBlank() && time.isNotBlank() -> "$size • $time"
                    size.isNotBlank() -> size
                    time.isNotBlank() -> time
                    else -> ""
                }
                holder.meta.text = metaText
                holder.meta.visibility = if (metaText.isBlank()) View.GONE else View.VISIBLE
            }
        }

        holder.itemView.setOnClickListener {
            val pos = holder.bindingAdapterPosition
            if (pos != RecyclerView.NO_POSITION) {
                onItemClick(entries[pos])
            }
        }
        holder.options.setOnClickListener { v ->
            val pos = holder.bindingAdapterPosition
            if (pos != RecyclerView.NO_POSITION) {
                onOptionsClick(v, entries[pos])
            }
        }
    }

    override fun getItemCount(): Int = entries.size

    class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val icon: ImageView = view.findViewById(R.id.favorite_icon)
        val name: TextView = view.findViewById(R.id.favorite_name)
        val remoteBadge: TextView = view.findViewById(R.id.favorite_remote_badge)
        val path: TextView = view.findViewById(R.id.favorite_path)
        val meta: TextView = view.findViewById(R.id.favorite_meta)
        val options: ImageButton = view.findViewById(R.id.favorite_options)
    }
}
