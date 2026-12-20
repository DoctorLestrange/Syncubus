package ca.pkay.rcloneexplorer.RecyclerViewAdapters

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.content.res.AppCompatResources
import androidx.recyclerview.widget.RecyclerView
import ca.pkay.rcloneexplorer.Fragments.ShareRemotesFragment
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.R

class ShareRemotesRecyclerViewAdapter(
    remotes: MutableList<RemoteItem>,
    private val clickListener: ShareRemotesFragment.OnRemoteClickListener?
) : RecyclerView.Adapter<ShareRemotesRecyclerViewAdapter.ViewHolder>() {

    private val remotes: MutableList<RemoteItem> = remotes.also { it.sort() }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.fragment_share_remotes_item, parent, false)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val item = remotes[position]
        holder.remoteName = item.name
        holder.tvName.text = item.displayName

        val icon = item.remoteIcon
        holder.ivIcon.setImageDrawable(AppCompatResources.getDrawable(holder.itemView.context, icon))
        holder.pinIcon.visibility = if (item.isPinned) View.VISIBLE else View.INVISIBLE

        holder.view.setOnClickListener {
            val adapterPos = holder.bindingAdapterPosition
            if (clickListener != null && adapterPos != RecyclerView.NO_POSITION && adapterPos < remotes.size) {
                clickListener.onRemoteClick(remotes[adapterPos])
            }
        }
    }

    override fun getItemCount(): Int = remotes.size

    inner class ViewHolder(val view: View) : RecyclerView.ViewHolder(view) {
        val ivIcon: ImageView = view.findViewById(R.id.remoteIcon)
        val tvName: TextView = view.findViewById(R.id.remoteName)
        val pinIcon: ImageView = view.findViewById(R.id.pin_icon)
        @JvmField var remoteName: String? = null
    }
}
