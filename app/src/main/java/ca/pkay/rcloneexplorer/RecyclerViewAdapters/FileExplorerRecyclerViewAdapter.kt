package ca.pkay.rcloneexplorer.RecyclerViewAdapters

import android.content.Context
import android.graphics.Color
import android.text.TextUtils
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import androidx.preference.PreferenceManager
import androidx.recyclerview.widget.RecyclerView
import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.util.FLog
import com.bumptech.glide.Glide
import com.bumptech.glide.load.engine.DiskCacheStrategy
import com.bumptech.glide.load.model.GlideUrl
import com.bumptech.glide.request.RequestOptions
import io.github.x0b.safdav.SafAccessProvider
import io.github.x0b.safdav.file.FileAccessError
import java.net.MalformedURLException
import kotlin.math.max
import kotlin.math.min

class FileExplorerRecyclerViewAdapter(
    private val context: Context,
    private val emptyView: View,
    private val noSearchResultsView: View,
    private val listener: OnClickListener?
) : RecyclerView.Adapter<FileExplorerRecyclerViewAdapter.ViewHolder>() {

    interface OnClickListener {
        fun onFileClicked(fileItem: FileItem)
        fun onDirectoryClicked(fileItem: FileItem, position: Int)
        fun onFilesSelected()
        fun onFileDeselected()
        fun onFileOptionsClicked(view: View, fileItem: FileItem)
        fun getThumbnailServerParams(): Array<String>
    }

    private var files: MutableList<FileItem> = ArrayList()
    private var relativeParentPaths: MutableMap<String, String> = HashMap()
    private var isInSelectMode: Boolean = false
    private var selectedItems: MutableList<FileItem> = ArrayList()
    private var isInMoveMode: Boolean = false
    private var isInSearchMode: Boolean = false
    private var canSelect: Boolean = true
    private var showThumbnails: Boolean = false
    private var optionsDisabled: Boolean = false
    private var wrapFileNames: Boolean = true
    private val sizeLimit: Long = PreferenceManager.getDefaultSharedPreferences(context)
        .getLong(
            context.getString(R.string.pref_key_thumbnail_size_limit),
            context.resources.getInteger(R.integer.default_thumbnail_size_limit).toLong()
        )

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.fragment_file_explorer_item, parent, false)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val item = files[position]
        holder.fileItem = item

        if (item.isDir) {
            holder.dirIcon.visibility = View.VISIBLE
            holder.fileIcon.visibility = View.GONE
            holder.fileSize.visibility = View.GONE
            holder.interpunct.visibility = View.GONE
        } else {
            holder.fileIcon.visibility = View.VISIBLE
            holder.dirIcon.visibility = View.GONE
            holder.fileSize.text = item.humanReadableSize
            holder.fileSize.visibility = View.VISIBLE
            holder.interpunct.visibility = View.VISIBLE
        }

        if (showThumbnails && !item.isDir) {
            @Suppress("DEPRECATION")
            val localLoad = item.remote?.type == RemoteItem.SAFW
            val mimeType = item.mimeType
            if (mimeType != null &&
                (mimeType.startsWith("image/") || mimeType.startsWith("video/")) &&
                item.size <= sizeLimit
            ) {
                val glideOption = RequestOptions()
                    .centerCrop()
                    .diskCacheStrategy(DiskCacheStrategy.ALL)
                    .placeholder(R.drawable.ic_file)
                if (localLoad) {
                    bindSafFile(holder, item, glideOption)
                } else if (listener != null) {
                    val serverParams = listener.getThumbnailServerParams()
                    if (serverParams.size >= 2) {
                        val hiddenPath = serverParams[0]
                        val serverPort = serverParams[1].toIntOrNull() ?: 29179
                        val url = "http://127.0.0.1:$serverPort/$hiddenPath/${item.path}"
                        Glide.with(context)
                            .load(PersistentGlideUrl(url))
                            .apply(glideOption)
                            .thumbnail(0.1f)
                            .into(holder.fileIcon)
                    }
                }
            } else {
                holder.fileIcon.setImageResource(R.drawable.ic_file)
            }
        }

        val itemRemote = item.remote
        if (itemRemote != null && !itemRemote.isDirectoryModifiedTimeSupported && item.isDir) {
            holder.fileModTime.visibility = View.GONE
        } else {
            holder.fileModTime.visibility = View.VISIBLE
            holder.fileModTime.text = item.humanReadableModTime
        }

        holder.fileName.text = item.name
        holder.fileSubPath?.let { subPathView ->
            val subPath = if (isInSearchMode) relativeParentPaths[item.path] else null
            if (!subPath.isNullOrEmpty()) {
                subPathView.text = subPath
                subPathView.visibility = View.VISIBLE
            } else {
                subPathView.visibility = View.GONE
            }
        }

        if (isInSelectMode && selectedItems.contains(item)) {
            holder.view.setBackgroundColor(getSelectionBackgroundColor())
        } else {
            holder.view.setBackgroundColor(Color.TRANSPARENT)
        }

        if (isInMoveMode) {
            holder.view.alpha = if (item.isDir) 1f else 0.5f
        } else if (holder.view.alpha == 0.5f) {
            holder.view.alpha = 1f
        }

        when {
            (isInSelectMode || isInMoveMode) && !optionsDisabled -> {
                holder.fileOptions.visibility = View.INVISIBLE
            }
            optionsDisabled -> {
                holder.fileOptions.visibility = View.GONE
            }
            else -> {
                holder.fileOptions.visibility = View.VISIBLE
                holder.fileOptions.setOnClickListener { v -> listener?.onFileOptionsClicked(v, item) }
            }
        }

        if (wrapFileNames) {
            holder.fileName.ellipsize = TextUtils.TruncateAt.MIDDLE
            holder.fileName.isSingleLine = true
        } else {
            holder.fileName.ellipsize = null
            holder.fileName.isSingleLine = false
        }

        holder.view.setOnClickListener {
            if (isInSelectMode) {
                onLongClickAction(item, holder)
            } else {
                val pos = holder.bindingAdapterPosition
                if (pos != RecyclerView.NO_POSITION) {
                    onClickAction(item, pos)
                }
            }
        }

        holder.view.setOnLongClickListener {
            if (!isInMoveMode && canSelect) {
                onLongClickAction(item, holder)
            }
            true
        }

        holder.icons.setOnClickListener {
            if (!isInMoveMode && canSelect) {
                onLongClickAction(item, holder)
            }
        }
    }

    private fun bindSafFile(holder: ViewHolder, item: FileItem, glideOption: RequestOptions) {
        try {
            val contentUri = SafAccessProvider.getDirectServer(context).getDocumentUri("/${item.path}")
            Glide.with(context)
                .load(contentUri)
                .apply(glideOption)
                .thumbnail(0.1f)
                .into(holder.fileIcon)
        } catch (e: FileAccessError) {
            FLog.e(TAG, "onBindViewHolder: SAF error", e)
            holder.fileIcon.setImageResource(R.drawable.ic_file)
        }
    }

    private class PersistentGlideUrl(url: String) : GlideUrl(url) {
        override fun getCacheKey(): String {
            return try {
                val path = super.toURL().path
                val slashIdx = path.indexOf('/', 1)
                if (slashIdx >= 0) path.substring(slashIdx) else super.getCacheKey()
            } catch (e: MalformedURLException) {
                super.getCacheKey()
            }
        }
    }

    override fun getItemCount(): Int = files.size

    fun disableFileOptions() {
        optionsDisabled = true
    }

    fun showThumbnails(showThumbnails: Boolean) {
        this.showThumbnails = showThumbnails
    }

    fun getCurrentContent(): List<FileItem> = ArrayList(files)

    fun clear() {
        val count = files.size
        files.clear()
        isInSelectMode = false
        if (selectedItems.isNotEmpty()) {
            selectedItems.clear()
            listener?.onFileDeselected()
        }
        notifyItemRangeRemoved(0, count)
    }

    fun newData(data: List<FileItem>) {
        clear()
        files = ArrayList(data)
        isInSelectMode = false
        showEmptyState(files.isEmpty())
        if (isInMoveMode) {
            notifyDataSetChanged()
        } else {
            notifyItemRangeInserted(0, files.size)
        }
    }

    fun appendData(items: List<FileItem>) {
        if (items.isEmpty()) return
        val startPos = files.size
        files.addAll(items)
        showEmptyState(false)
        notifyItemRangeInserted(startPos, items.size)
    }

    fun updateData(data: List<FileItem>) {
        if (data.isEmpty()) {
            val count = files.size
            files.clear()
            notifyItemRangeRemoved(0, count)
            showEmptyState(true)
            return
        }
        showEmptyState(false)
        val newData = ArrayList(data)
        var diff = ArrayList(files)
        diff.removeAll(newData.toSet())
        for (fileItem in diff) {
            val index = files.indexOf(fileItem)
            if (index in files.indices) {
                files.removeAt(index)
                if (selectedItems.remove(fileItem)) {
                    isInSelectMode = selectedItems.isNotEmpty()
                    listener?.onFileDeselected()
                }
                notifyItemRemoved(index)
            }
        }

        diff = ArrayList(data)
        diff.removeAll(files.toSet())
        for (fileItem in diff) {
            val index = newData.indexOf(fileItem)
            val insertAt = min(max(index, 0), files.size)
            files.add(insertAt, fileItem)
            notifyItemInserted(insertAt)
        }
    }

    fun updateSortedData(data: List<FileItem>) {
        val count = files.size
        files.clear()
        notifyItemRangeRemoved(0, count)
        files = ArrayList(data)
        showEmptyState(files.isEmpty())
        if (isInMoveMode) {
            notifyDataSetChanged()
        } else {
            notifyItemRangeInserted(0, files.size)
        }
    }

    fun refreshData() {
        notifyDataSetChanged()
    }

    fun setMoveMode(mode: Boolean) {
        isInMoveMode = mode
    }

    fun setSearchMode(mode: Boolean) {
        isInSearchMode = mode
    }

    fun setSelectedItems(selectedItems: List<FileItem>) {
        this.selectedItems = ArrayList(selectedItems)
        isInSelectMode = true
        notifyDataSetChanged()
    }

    fun isInSelectMode(): Boolean = isInSelectMode

    fun getSelectedItems(): List<FileItem> = ArrayList(selectedItems)

    fun getNumberOfSelectedItems(): Int = selectedItems.size

    fun isInMoveMode(): Boolean = isInMoveMode

    fun setWrapFileNames(wrapFileNames: Boolean) {
        this.wrapFileNames = wrapFileNames
        refreshData()
    }

    private fun showEmptyState(show: Boolean) {
        if (isInSearchMode) {
            noSearchResultsView.visibility = if (show) View.VISIBLE else View.INVISIBLE
        } else {
            emptyView.visibility = if (show) View.VISIBLE else View.INVISIBLE
        }
    }

    private fun onClickAction(item: FileItem, position: Int) {
        if (item.isDir && listener != null) {
            listener.onDirectoryClicked(item, position)
        } else if (!item.isDir && !isInMoveMode && listener != null) {
            listener.onFileClicked(item)
        }
    }

    fun toggleSelectAll() {
        if (selectedItems.size == files.size) {
            isInSelectMode = false
            selectedItems.clear()
            listener?.onFileDeselected()
        } else {
            isInSelectMode = true
            selectedItems.clear()
            selectedItems.addAll(files)
            listener?.onFilesSelected()
        }
        notifyDataSetChanged()
    }

    fun cancelSelection() {
        isInSelectMode = false
        selectedItems.clear()
        listener?.onFileDeselected()
        notifyDataSetChanged()
    }

    fun setRelativeParentPaths(paths: Map<String, String>?) {
        relativeParentPaths = if (paths != null) HashMap(paths) else HashMap()
    }

    fun clearRelativeParentPaths() {
        relativeParentPaths.clear()
    }

    fun setCanSelect(canSelect: Boolean) {
        this.canSelect = canSelect
    }

    private fun getSelectionBackgroundColor(): Int = context.getColor(R.color.selectedItem)

    private fun onLongClickAction(item: FileItem, holder: ViewHolder) {
        if (selectedItems.remove(item)) {
            holder.view.setBackgroundColor(Color.TRANSPARENT)
            if (selectedItems.isEmpty()) {
                isInSelectMode = false
            }
            listener?.onFileDeselected()
        } else {
            selectedItems.add(item)
            isInSelectMode = true
            holder.view.setBackgroundColor(getSelectionBackgroundColor())
            listener?.onFilesSelected()
        }
        notifyDataSetChanged()
    }

    inner class ViewHolder(val view: View) : RecyclerView.ViewHolder(view) {
        @JvmField val icons: View = view.findViewById(R.id.icons)
        @JvmField val fileIcon: ImageView = view.findViewById(R.id.file_icon)
        @JvmField val dirIcon: ImageView = view.findViewById(R.id.dir_icon)
        @JvmField val fileName: TextView = view.findViewById(R.id.file_name)
        @JvmField val fileSubPath: TextView? = view.findViewById(R.id.file_subpath)
        @JvmField val fileModTime: TextView = view.findViewById(R.id.file_modtime)
        @JvmField val fileSize: TextView = view.findViewById(R.id.file_size)
        @JvmField val interpunct: TextView = view.findViewById(R.id.interpunct)
        @JvmField val fileOptions: ImageButton = view.findViewById(R.id.file_options)
        @JvmField var fileItem: FileItem? = null
    }

    companion object {
        private const val TAG = "FileExplorerRVA"
    }
}
