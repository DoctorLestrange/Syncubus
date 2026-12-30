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
import ca.pkay.rcloneexplorer.Items.FavoriteItem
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
    private var favoritedPaths: Set<String> = emptySet()
    private var isInSelectMode: Boolean = false
    private var selectedItems: LinkedHashSet<FileItem> = LinkedHashSet()
    private var isInMoveMode: Boolean = false
    private var isInSearchMode: Boolean = false
    private var canSelect: Boolean = true
    private var showThumbnails: Boolean = false
    private var optionsDisabled: Boolean = false
    private var wrapFileNames: Boolean = true
    private val glideOption: RequestOptions = RequestOptions()
        .centerCrop()
        .diskCacheStrategy(DiskCacheStrategy.ALL)
        .placeholder(R.drawable.ic_file)
    private var cachedSelectionBgColor: Int? = null
    private var cachedServerParams: Array<String>? = null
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
            if (showThumbnails) {
                Glide.with(context.applicationContext).clear(holder.fileIcon)
            }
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
                val glideAppCtx = context.applicationContext
                if (localLoad) {
                    bindSafFile(holder, item, glideOption)
                } else if (listener != null) {
                    val serverParams = cachedServerParams ?: listener.getThumbnailServerParams().also {
                        if (it.size >= 2) cachedServerParams = it
                    }
                    if (serverParams.size >= 2) {
                        val serverPort = serverParams[1].toIntOrNull() ?: 29179
                        val encodedRemote = android.net.Uri.encode(item.remote?.name.orEmpty())
                        val tokenSegment = serverParams[0].substringBefore('/')
                        val encodedPath = item.path.split("/").joinToString("/") { seg ->
                            android.net.Uri.encode(seg)
                        }
                        val url = "http://127.0.0.1:$serverPort/$tokenSegment/$encodedRemote/$encodedPath"
                        Glide.with(glideAppCtx)
                            .load(PersistentGlideUrl(url))
                            .apply(glideOption)
                            .thumbnail(0.1f)
                            .into(holder.fileIcon)
                    }
                }
            } else {
                Glide.with(context.applicationContext).clear(holder.fileIcon)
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
        holder.favoriteBadge?.let { badge ->
            val remoteName = item.remote?.name
            val isFav = remoteName != null &&
                favoritedPaths.contains(FavoriteItem.normalizePath(remoteName, item.path))
            badge.visibility = if (isFav) View.VISIBLE else View.GONE
        }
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
            Glide.with(context.applicationContext)
                .load(contentUri)
                .apply(glideOption)
                .thumbnail(0.1f)
                .into(holder.fileIcon)
        } catch (e: FileAccessError) {
            FLog.e(TAG, "onBindViewHolder: SAF error", e)
            Glide.with(context.applicationContext).clear(holder.fileIcon)
            holder.fileIcon.setImageResource(R.drawable.ic_file)
        }
    }

    private class PersistentGlideUrl(url: String) : GlideUrl(url) {
        override fun getCacheKey(): String {
            return try {
                val path = super.toURL().path
                val slashIdx = path.indexOf('/', 1)
                if (slashIdx >= 0) {
                    path.substring(slashIdx)
                } else {
                    "thumb_invalid_${path.length}"
                }
            } catch (e: MalformedURLException) {
                "thumb_invalid"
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

    fun invalidateThumbnailServerParams() {
        cachedServerParams = null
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
        if (count > 0) {
            notifyItemRangeRemoved(0, count)
        }
    }

    fun newData(data: List<FileItem>) {
        val hadSelection = selectedItems.isNotEmpty()
        files = ArrayList(data)
        selectedItems.clear()
        isInSelectMode = false
        if (hadSelection) {
            listener?.onFileDeselected()
        }
        showEmptyState(files.isEmpty())
        notifyDataSetChanged()
    }

    fun appendData(items: List<FileItem>) {
        if (items.isEmpty()) return
        val startPos = files.size
        files.addAll(items)
        showEmptyState(false)
        notifyItemRangeInserted(startPos, items.size)
    }

    fun updateData(data: List<FileItem>) {
        val newList = ArrayList(data)
        val newSet = newList.toSet()
        val hadSelection = selectedItems.isNotEmpty()
        if (hadSelection) {
            selectedItems.retainAll(newSet)
            isInSelectMode = selectedItems.isNotEmpty()
            if (!isInSelectMode) {
                listener?.onFileDeselected()
            }
        }
        files = newList
        showEmptyState(files.isEmpty())
        notifyDataSetChanged()
    }

    fun updateSortedData(data: List<FileItem>) {
        files = ArrayList(data)
        showEmptyState(files.isEmpty())
        notifyDataSetChanged()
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
        this.selectedItems = LinkedHashSet(selectedItems)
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
            emptyView.visibility = View.INVISIBLE
            noSearchResultsView.visibility = if (show) View.VISIBLE else View.INVISIBLE
        } else {
            noSearchResultsView.visibility = View.INVISIBLE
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

    fun setFavoritedPaths(paths: Set<String>) {
        if (favoritedPaths == paths) return
        favoritedPaths = paths
        notifyDataSetChanged()
    }

    fun setCanSelect(canSelect: Boolean) {
        this.canSelect = canSelect
    }

    private fun getSelectionBackgroundColor(): Int {
        cachedSelectionBgColor?.let { return it }
        val tv = android.util.TypedValue()
        val color = if (context.theme.resolveAttribute(androidx.appcompat.R.attr.colorPrimary, tv, true)) {
            androidx.core.graphics.ColorUtils.setAlphaComponent(tv.data, 44)
        } else {
            context.getColor(R.color.selectedItem)
        }
        cachedSelectionBgColor = color
        return color
    }

    private fun onLongClickAction(item: FileItem, holder: ViewHolder) {
        val wasInSelectMode = isInSelectMode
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
        if (wasInSelectMode == isInSelectMode) {
            val pos = holder.bindingAdapterPosition
            if (pos != RecyclerView.NO_POSITION) {
                notifyItemChanged(pos)
            } else {
                notifyDataSetChanged()
            }
        } else {
            notifyDataSetChanged()
        }
    }

    inner class ViewHolder(val view: View) : RecyclerView.ViewHolder(view) {
        @JvmField val icons: View = view.findViewById(R.id.icons)
        @JvmField val fileIcon: ImageView = view.findViewById(R.id.file_icon)
        @JvmField val dirIcon: ImageView = view.findViewById(R.id.dir_icon)
        @JvmField val fileName: TextView = view.findViewById(R.id.file_name)
        @JvmField val favoriteBadge: ImageView? = view.findViewById(R.id.file_favorite_badge)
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
