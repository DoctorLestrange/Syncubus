package ca.pkay.rcloneexplorer.RecyclerViewAdapters

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.content.res.AppCompatResources
import androidx.recyclerview.widget.RecyclerView
import ca.pkay.rcloneexplorer.Fragments.RemotesFragment
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.R

class RemotesRecyclerViewAdapter(
    remotes: MutableList<RemoteItem>,
    private val clickListener: RemotesFragment.OnRemoteClickListener?,
    private val optionsListener: OnRemoteOptionsClick?
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    interface OnRemoteOptionsClick {
        fun onRemoteOptionsClicked(view: View, remoteItem: RemoteItem)
    }

    sealed class Row {
        data class Header(val titleRes: Int) : Row()
        data class Remote(val item: RemoteItem) : Row()
    }

    private var rows: List<Row> = buildRows(remotes)

    override fun getItemViewType(position: Int): Int = when (rows[position]) {
        is Row.Header -> VIEW_TYPE_HEADER
        is Row.Remote -> VIEW_TYPE_REMOTE
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return if (viewType == VIEW_TYPE_HEADER) {
            HeaderViewHolder(inflater.inflate(R.layout.item_remotes_header, parent, false))
        } else {
            RemoteViewHolder(inflater.inflate(R.layout.fragment_remotes_item, parent, false))
        }
    }

    private val iconCache = HashMap<Int, android.graphics.drawable.Drawable?>()

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val row = rows[position]) {
            is Row.Header -> {
                (holder as HeaderViewHolder).title.setText(row.titleRes)
            }
            is Row.Remote -> {
                val h = holder as RemoteViewHolder
                val item = row.item
                val ctx = h.itemView.context
                h.remoteName = item.name
                h.tvName.text = item.displayName
                h.tvType.text = item.typeReadable
                h.ivIcon.setImageDrawable(iconCache.getOrPut(item.remoteIcon) {
                    AppCompatResources.getDrawable(ctx, item.remoteIcon)
                })
                h.pinIcon.visibility = if (isEffectivelyPinned(item)) View.VISIBLE else View.GONE

                h.options.setOnClickListener {
                    val adapterPos = h.bindingAdapterPosition
                    val current = rows.getOrNull(adapterPos) as? Row.Remote ?: return@setOnClickListener
                    optionsListener?.onRemoteOptionsClicked(h.options, current.item)
                }

                h.itemView.setOnClickListener {
                    val adapterPos = h.bindingAdapterPosition
                    val current = rows.getOrNull(adapterPos) as? Row.Remote ?: return@setOnClickListener
                    clickListener?.onRemoteClick(current.item)
                }
            }
        }
    }

    fun newData(data: List<RemoteItem>) {
        val next = buildRows(data)
        val old = rows
        val diff = androidx.recyclerview.widget.DiffUtil.calculateDiff(object : androidx.recyclerview.widget.DiffUtil.Callback() {
            override fun getOldListSize(): Int = old.size
            override fun getNewListSize(): Int = next.size
            override fun areItemsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean {
                val a = old[oldItemPosition]
                val b = next[newItemPosition]
                return when {
                    a is Row.Header && b is Row.Header -> a.titleRes == b.titleRes
                    a is Row.Remote && b is Row.Remote -> a.item.name == b.item.name
                    else -> false
                }
            }
            override fun areContentsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean {
                val a = old[oldItemPosition]
                val b = next[newItemPosition]
                return when {
                    a is Row.Header && b is Row.Header -> a.titleRes == b.titleRes
                    a is Row.Remote && b is Row.Remote ->
                        a.item.displayName == b.item.displayName &&
                            a.item.typeReadable == b.item.typeReadable &&
                            a.item.remoteIcon == b.item.remoteIcon &&
                            isEffectivelyPinned(a.item) == isEffectivelyPinned(b.item)
                    else -> false
                }
            }
        })
        rows = next
        diff.dispatchUpdatesTo(this)
    }

    fun removeItem(remoteItem: RemoteItem) {
        val remaining = rows.mapNotNull { (it as? Row.Remote)?.item }.filter { it.name != remoteItem.name }
        newData(remaining)
    }

    override fun getItemCount(): Int = rows.size

    class HeaderViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val title: TextView = view.findViewById(R.id.remotes_section_title)
    }

    class RemoteViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val ivIcon: ImageView = view.findViewById(R.id.remoteIcon)
        val tvName: TextView = view.findViewById(R.id.remoteName)
        val tvType: TextView = view.findViewById(R.id.remoteType)
        val options: ImageButton = view.findViewById(R.id.remote_options)
        val pinIcon: ImageView = view.findViewById(R.id.pin_icon)
        @JvmField var remoteName: String? = null
    }

    companion object {
        private const val VIEW_TYPE_HEADER = 0
        private const val VIEW_TYPE_REMOTE = 1

        fun isEffectivelyPinned(item: RemoteItem): Boolean = item.isPinned || item.isDrawerPinned

        fun sortPinnedFirst(items: Collection<RemoteItem>): List<RemoteItem> =
            items.sortedWith(
                compareByDescending<RemoteItem> { isEffectivelyPinned(it) }
                    .thenBy { it.displayName.lowercase() }
            )

        fun buildRows(items: Collection<RemoteItem>): List<Row> {
            val sorted = sortPinnedFirst(items)
            val pinned = sorted.filter { isEffectivelyPinned(it) }
            val unpinned = sorted.filterNot { isEffectivelyPinned(it) }
            if (pinned.isEmpty()) {
                return unpinned.map { Row.Remote(it) }
            }
            val result = ArrayList<Row>(sorted.size + 2)
            result.add(Row.Header(R.string.pinned_section_header))
            pinned.forEach { result.add(Row.Remote(it)) }
            if (unpinned.isNotEmpty()) {
                result.add(Row.Header(R.string.all_remotes_section_header))
                unpinned.forEach { result.add(Row.Remote(it)) }
            }
            return result
        }
    }
}
