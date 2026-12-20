package ca.pkay.rcloneexplorer.RecyclerViewAdapters

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import ca.pkay.rcloneexplorer.R

class AboutLibrariesAdapter(
    private val libraryNames: List<String>?,
    private val libraryUrls: Map<String, String>,
    private val libraryLicences: Map<String, String>,
    private val libraryLicenceUrls: Map<String, String>,
    private val listener: OnClickListener
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    interface OnClickListener {
        fun onLibraryClick(url: String)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return if (viewType == CONTENT_TYPE) {
            ContentViewHolder(inflater.inflate(R.layout.about_libraries_item, parent, false))
        } else {
            FooterViewHolder(inflater.inflate(R.layout.about_icon_item, parent, false))
        }
    }

    override fun getItemViewType(position: Int): Int =
        if (libraryNames != null && position == libraryNames.size) FOOTER_TYPE else CONTENT_TYPE

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (holder) {
            is ContentViewHolder -> setContent(holder, position)
            is FooterViewHolder -> setFooter(holder)
        }
    }

    private fun setContent(holder: ContentViewHolder, position: Int) {
        val libraryName = libraryNames?.get(position) ?: return
        val libraryUrl = libraryUrls[libraryName]
        val libraryLicence = libraryLicences[libraryName]
        val libraryLicenceUrl = libraryLicenceUrls[libraryName]

        holder.libraryName.text = libraryName
        if (libraryLicence != null) {
            holder.libraryLicence.text = libraryLicence
        }
        if (libraryUrl != null) {
            holder.libraryName.setOnClickListener { listener.onLibraryClick(libraryUrl) }
        }
        if (libraryLicenceUrl != null) {
            holder.libraryLicence.setOnClickListener { listener.onLibraryClick(libraryLicenceUrl) }
        }
    }

    private fun setFooter(holder: FooterViewHolder) {
        holder.smashIcons.setOnClickListener { listener.onLibraryClick("https://www.flaticon.com/authors/smashicons") }
        holder.flatIcon.setOnClickListener { listener.onLibraryClick("https://www.flaticon.com/") }
    }

    override fun getItemCount(): Int = (libraryNames?.size ?: 0) + 1

    internal class ContentViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        val libraryName: TextView = itemView.findViewById(R.id.library_name)
        val libraryLicence: TextView = itemView.findViewById(R.id.library_licence)
    }

    internal class FooterViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        val smashIcons: TextView = itemView.findViewById(R.id.smashicons)
        val flatIcon: TextView = itemView.findViewById(R.id.flaticon)
    }

    companion object {
        private const val CONTENT_TYPE = 0
        private const val FOOTER_TYPE = 1
    }
}
