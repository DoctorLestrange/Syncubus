package ca.pkay.rcloneexplorer.RecyclerViewAdapters

import android.content.Context
import android.text.format.DateUtils
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.R
import com.bumptech.glide.Glide
import com.bumptech.glide.request.RequestOptions
import java.io.File
import java.util.Locale
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

class FilePickerAdapter(
    private val context: Context,
    fileList: ArrayList<File>,
    private val destinationPickerType: Boolean,
    private val emptyView: View
) : RecyclerView.Adapter<FilePickerAdapter.ViewHolder>() {

    interface OnClickListener {
        fun onDirectoryClicked(file: File)
        fun onFileClicked(file: File)
        fun onSelectionChanged(isSelected: Boolean)
    }

    private var fileList: ArrayList<File> = ArrayList(fileList)
    private var selectedFiles: LinkedHashSet<File> = LinkedHashSet()
    private val listener: OnClickListener = context as OnClickListener
    private val glideOption: RequestOptions = RequestOptions()
        .centerCrop()
        .placeholder(R.drawable.ic_file)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context).inflate(R.layout.file_picker_item, parent, false)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val file = fileList[position]

        if (file.isDirectory) {
            Glide.with(context).clear(holder.fileIcon)
            holder.fileIcon.visibility = View.INVISIBLE
            holder.dirIcon.visibility = View.VISIBLE
            holder.interpunct.visibility = View.INVISIBLE
            holder.fileSize.visibility = View.INVISIBLE
        } else {
            holder.fileIcon.visibility = View.VISIBLE
            holder.dirIcon.visibility = View.INVISIBLE
            holder.interpunct.visibility = View.VISIBLE
            holder.fileSize.visibility = View.VISIBLE
            holder.fileSize.text = sizeToHumanReadable(file.length())

            val mimeType = FileItem.getMimeType("application/octet-stream", file.path)
            if (mimeType != null && (mimeType.startsWith("image") || mimeType.startsWith("video"))) {
                Glide.with(context)
                    .load(file)
                    .apply(glideOption)
                    .into(holder.fileIcon)
            } else {
                Glide.with(context).clear(holder.fileIcon)
                holder.fileIcon.setImageResource(R.drawable.ic_file)
            }
        }

        val humanReadable = DateUtils.getRelativeTimeSpanString(
            file.lastModified(),
            System.currentTimeMillis(),
            DateUtils.MINUTE_IN_MILLIS
        )
        holder.fileModTime.text = humanReadable.toString()
        holder.fileName.text = file.name

        if (destinationPickerType) {
            holder.checkBox.visibility = View.GONE
            holder.view.alpha = if (file.isDirectory) 1f else 0.5f
            holder.view.setOnLongClickListener(null)
        } else {
            if (holder.view.alpha == 0.5f) {
                holder.view.alpha = 1f
            }
            if (file.isDirectory) {
                holder.checkBox.visibility = View.GONE
                holder.checkBox.setOnClickListener(null)
                holder.view.setOnLongClickListener(null)
            } else {
                holder.checkBox.visibility = View.VISIBLE
                holder.checkBox.isChecked = selectedFiles.contains(file)
                holder.checkBox.setOnClickListener { toggleSelection(file) }
                holder.view.setOnLongClickListener {
                    toggleSelection(file)
                    true
                }
            }
        }

        holder.view.setOnClickListener {
            if (file.isDirectory) {
                listener.onDirectoryClicked(file)
            } else if (!destinationPickerType) {
                toggleSelection(file)
            }
        }
    }

    private fun toggleSelection(file: File) {
        if (!selectedFiles.remove(file)) {
            selectedFiles.add(file)
        }
        val idx = fileList.indexOf(file)
        if (idx >= 0) {
            notifyItemChanged(idx)
        }
        listener.onSelectionChanged(selectedFiles.isNotEmpty())
    }

    fun setNewData(data: ArrayList<File>) {
        emptyView.visibility = if (data.isEmpty()) View.VISIBLE else View.GONE
        fileList = ArrayList(data)
        selectedFiles.clear()
        listener.onSelectionChanged(false)
        notifyDataSetChanged()
    }

    fun updateData(data: ArrayList<File>) {
        fileList = ArrayList(data)
        notifyDataSetChanged()
    }

    fun toggleSelectAll() {
        if (selectedFiles.isEmpty()) {
            selectedFiles.addAll(fileList.filter { it.isFile })
        } else {
            selectedFiles.clear()
        }
        notifyDataSetChanged()
        listener.onSelectionChanged(selectedFiles.isNotEmpty())
    }

    fun setSelectedFiles(data: ArrayList<File>) {
        selectedFiles = LinkedHashSet(data)
        notifyDataSetChanged()
        listener.onSelectionChanged(selectedFiles.isNotEmpty())
    }

    fun getSelectedFiles(): ArrayList<File> = ArrayList(selectedFiles)

    val isDataSelected: Boolean
        get() = selectedFiles.isNotEmpty()

    override fun getItemCount(): Int = fileList.size

    private fun sizeToHumanReadable(size: Long): String {
        val unit = 1000
        if (size < unit) return "$size B"
        val prefixes = "kMGTPE"
        val exp = max(1, min((ln(size.toDouble()) / ln(unit.toDouble())).toInt(), prefixes.length))
        val pre = prefixes[exp - 1]
        return String.format(Locale.US, "%.1f %sB", size / unit.toDouble().pow(exp.toDouble()), pre)
    }

    class ViewHolder(val view: View) : RecyclerView.ViewHolder(view) {
        @JvmField val fileIcon: ImageView = view.findViewById(R.id.file_icon)
        @JvmField val dirIcon: ImageView = view.findViewById(R.id.folder_icon)
        @JvmField val fileName: TextView = view.findViewById(R.id.file_name)
        @JvmField val fileModTime: TextView = view.findViewById(R.id.file_modtime)
        @JvmField val fileSize: TextView = view.findViewById(R.id.file_size)
        @JvmField val interpunct: TextView = view.findViewById(R.id.interpunct)
        @JvmField val checkBox: CheckBox = view.findViewById(R.id.file_checkbox)
    }
}
