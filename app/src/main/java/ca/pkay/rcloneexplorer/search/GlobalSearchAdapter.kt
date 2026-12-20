package ca.pkay.rcloneexplorer.search

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.R

class GlobalSearchAdapter(
    private val onItemClick: (SearchEntry) -> Unit
) : RecyclerView.Adapter<GlobalSearchAdapter.ViewHolder>() {

    data class SearchEntry(
        val item: FileItem,
        val relativeParentPath: String
    )

    private val entries = mutableListOf<SearchEntry>()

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
            holder.meta.visibility = if (item.humanReadableModTime.isNullOrBlank()) View.GONE else View.VISIBLE
        } else {
            val size = item.humanReadableSize ?: ""
            val time = item.humanReadableModTime ?: ""
            holder.meta.text = if (time.isNotBlank()) "$size • $time" else size
            holder.meta.visibility = View.VISIBLE
        }

        holder.itemView.setOnClickListener { onItemClick(entry) }
    }

    override fun getItemCount(): Int = entries.size

    class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val icon: ImageView = view.findViewById(R.id.result_icon)
        val name: TextView = view.findViewById(R.id.result_name)
        val remoteBadge: TextView = view.findViewById(R.id.result_remote_badge)
        val path: TextView = view.findViewById(R.id.result_path)
        val meta: TextView = view.findViewById(R.id.result_meta)
    }
}
