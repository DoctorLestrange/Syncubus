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
) : RecyclerView.Adapter<RemotesRecyclerViewAdapter.ViewHolder>() {

    interface OnRemoteOptionsClick {
        fun onRemoteOptionsClicked(view: View, remoteItem: RemoteItem)
    }

    private var remotes: MutableList<RemoteItem> = remotes.also { it.sort() }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.fragment_remotes_item, parent, false)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val item = remotes[position]
        holder.remoteName = item.name
        holder.tvName.text = item.displayName

        val icon = item.remoteIcon
        holder.ivIcon.setImageDrawable(AppCompatResources.getDrawable(holder.itemView.context, icon))
        holder.pinIcon.visibility = if (item.isPinned) View.VISIBLE else View.INVISIBLE

        holder.options.setOnClickListener {
            val adapterPos = holder.bindingAdapterPosition
            if (adapterPos != RecyclerView.NO_POSITION && adapterPos < remotes.size) {
                optionsListener?.onRemoteOptionsClicked(holder.options, remotes[adapterPos])
            }
        }

        holder.view.setOnClickListener {
            val adapterPos = holder.bindingAdapterPosition
            if (clickListener != null && adapterPos != RecyclerView.NO_POSITION && adapterPos < remotes.size) {
                clickListener.onRemoteClick(remotes[adapterPos])
            }
        }
    }

    fun newData(data: List<RemoteItem>) {
        remotes = ArrayList(data)
        notifyDataSetChanged()
    }

    fun removeItem(remoteItem: RemoteItem) {
        val index = remotes.indexOf(remoteItem)
        if (index >= 0) {
            remotes.removeAt(index)
            notifyItemRemoved(index)
        }
    }

    fun moveDataItem(data: List<RemoteItem>, from: Int, to: Int) {
        remotes = ArrayList(data)
        if (from !in remotes.indices || to !in remotes.indices) {
            notifyDataSetChanged()
            return
        }
        if (from != to) {
            notifyItemMoved(from, to)
        }
        notifyItemChanged(to)
    }

    override fun getItemCount(): Int = remotes.size

    inner class ViewHolder(val view: View) : RecyclerView.ViewHolder(view) {
        val ivIcon: ImageView = view.findViewById(R.id.remoteIcon)
        val tvName: TextView = view.findViewById(R.id.remoteName)
        val options: ImageButton = view.findViewById(R.id.remote_options)
        val pinIcon: ImageView = view.findViewById(R.id.pin_icon)
        @JvmField var remoteName: String? = null
    }
}
