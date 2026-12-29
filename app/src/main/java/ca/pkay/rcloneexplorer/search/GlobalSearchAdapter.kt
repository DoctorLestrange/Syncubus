package ca.pkay.rcloneexplorer.search

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import ca.pkay.rcloneexplorer.Items.FavoriteItem
import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.util.RemoteFileActions

class GlobalSearchAdapter(
    private val onItemClick: (SearchEntry) -> Unit,
    private val onOptionsClick: (View, SearchEntry) -> Unit
) : RecyclerView.Adapter<GlobalSearchAdapter.ViewHolder>() {

    data class SearchEntry(
        val item: FileItem,
        val relativeParentPath: String
    )

    private val entries = mutableListOf<SearchEntry>()
    private var favoriteKeys: Set<Pair<String, String>> = emptySet()

    fun setFavoriteKeys(keys: Set<Pair<String, String>>) {
        if (favoriteKeys == keys) return
        favoriteKeys = keys
        notifyDataSetChanged()
    }

    fun clear() {
        val count = entries.size
        if (count > 0) {
            entries.clear()
            notifyItemRangeRemoved(0, count)
        }
    }

    fun addEntry(entry: SearchEntry) {
        val pos = entries.size
        entries.add(entry)
        notifyItemInserted(pos)
    }

    fun appendEntries(newEntries: List<SearchEntry>) {
        if (newEntries.isEmpty()) return
        val start = entries.size
        entries.addAll(newEntries)
        notifyItemRangeInserted(start, newEntries.size)
    }

    fun updateRenamedEntry(oldEntry: SearchEntry, newEntry: SearchEntry) {
        val oldDirPath = oldEntry.item.path.trimEnd('/')
        val newDirPath = newEntry.item.path.trimEnd('/')
        val oldRelDir = oldDirPath.trimStart('/')
        val newRelDir = newDirPath.trimStart('/')

        for (i in entries.indices) {
            val current = entries[i]
            if (current.item == oldEntry.item && current.relativeParentPath == oldEntry.relativeParentPath) {
                entries[i] = newEntry
                notifyItemChanged(i)
            } else if (oldEntry.item.isDir && current.item.remote == oldEntry.item.remote) {
                val remappedPath = RemoteFileActions.remapDescendantPath(current.item.path, oldDirPath, newDirPath)
                if (remappedPath != null) {
                    val remappedParent = if (current.relativeParentPath == oldRelDir) {
                        newRelDir
                    } else {
                        RemoteFileActions.remapDescendantPath(current.relativeParentPath, oldRelDir, newRelDir)
                            ?: current.relativeParentPath
                    }
                    entries[i] = SearchEntry(
                        item = current.item.renamed(remappedPath, current.item.name),
                        relativeParentPath = remappedParent
                    )
                    notifyItemChanged(i)
                }
            }
        }
    }

    fun removeEntry(target: SearchEntry): Int {
        for (i in entries.indices.reversed()) {
            val current = entries[i]
            val isExactMatch = current.item == target.item && current.relativeParentPath == target.relativeParentPath
            val isDescendant = target.item.isDir &&
                current.item.remote == target.item.remote &&
                RemoteFileActions.isDescendantPath(current.item.path, target.item.path)
            if (isExactMatch || isDescendant) {
                entries.removeAt(i)
                notifyItemRemoved(i)
            }
        }
        return entries.size
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_global_search_result, parent, false)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val entry = entries[position]
        val item = entry.item
        holder.icon.setImageResource(if (item.isDir) R.drawable.ic_folder else R.drawable.ic_file)
        holder.name.text = item.name
        val remoteName = item.remote?.name
        val isFav = remoteName != null && favoriteKeys.contains(
            remoteName to FavoriteItem.normalizePath(remoteName, item.path)
        )
        holder.favoriteBadge.visibility = if (isFav) View.VISIBLE else View.GONE
        holder.remoteBadge.text = item.remote?.displayName.orEmpty()

        if (entry.relativeParentPath.isNotEmpty()) {
            holder.path.text = entry.relativeParentPath
            holder.path.visibility = View.VISIBLE
        } else {
            holder.path.text = "/"
            holder.path.visibility = View.VISIBLE
        }

        if (item.isDir) {
            holder.meta.text = item.humanReadableModTime
            holder.meta.visibility = if (item.humanReadableModTime.isBlank()) View.GONE else View.VISIBLE
        } else {
            val size = item.humanReadableSize
            val time = item.humanReadableModTime
            holder.meta.text = if (time.isNotBlank()) "$size • $time" else size
            holder.meta.visibility = View.VISIBLE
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
        val icon: ImageView = view.findViewById(R.id.result_icon)
        val name: TextView = view.findViewById(R.id.result_name)
        val favoriteBadge: ImageView = view.findViewById(R.id.result_favorite_badge)
        val remoteBadge: TextView = view.findViewById(R.id.result_remote_badge)
        val path: TextView = view.findViewById(R.id.result_path)
        val meta: TextView = view.findViewById(R.id.result_meta)
        val options: ImageButton = view.findViewById(R.id.result_options)
    }
}
