package ca.pkay.rcloneexplorer.RecyclerViewAdapters

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.drawable.Drawable
import android.icu.text.DateFormat
import android.os.Build
import android.text.format.DateUtils
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.content.res.AppCompatResources
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.RecyclerView
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.util.SyncLog
import es.dmoral.toasty.Toasty
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date

class LogRecyclerViewAdapter(
    private var entries: List<JSONObject> = emptyList()
) : RecyclerView.Adapter<LogRecyclerViewAdapter.ViewHolder>() {

    private var cachedErrorIcon: Drawable? = null
    private var cachedInfoIcon: Drawable? = null
    private var cachedErrorColor: Int = android.graphics.Color.RED
    private var cachedInfoColor: Int = android.graphics.Color.GRAY
    private var themeCached = false

    private fun ensureThemeCache(context: Context) {
        if (themeCached) return
        themeCached = true
        val tv = android.util.TypedValue()
        cachedErrorColor = if (context.theme.resolveAttribute(androidx.appcompat.R.attr.colorError, tv, true)) {
            tv.data
        } else {
            android.graphics.Color.RED
        }
        cachedInfoColor = if (context.theme.resolveAttribute(com.google.android.material.R.attr.colorOnSurfaceVariant, tv, true)) {
            tv.data
        } else {
            android.graphics.Color.GRAY
        }
        cachedErrorIcon = AppCompatResources.getDrawable(context, R.drawable.ic_twotone_error_24)?.mutate()?.apply {
            setTint(cachedErrorColor)
        }
        cachedInfoIcon = AppCompatResources.getDrawable(context, R.drawable.ic_twotone_info_24)?.mutate()?.apply {
            setTint(cachedInfoColor)
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        ensureThemeCache(parent.context)
        val view = LayoutInflater.from(parent.context).inflate(R.layout.fragment_log_item, parent, false)
        return ViewHolder(view)
    }

    @SuppressLint("SimpleDateFormat")
    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val entry = entries.getOrNull(position) ?: return
        try {
            val timestamp = entry.optString(SyncLog.TIMESTAMP).toLongOrNull()
            if (timestamp == null) {
                holder.logtitle.text = ""
                holder.logdetails.text = ""
                holder.logdate.text = ""
                holder.logtitle.setOnClickListener(null)
                holder.logItemFrame.setOnClickListener(null)
                holder.logIcon.setImageDrawable(null)
                return
            }

            val text = entry.optString(SyncLog.TITLE, "")
            holder.logtitle.text = text
            holder.logtitle.setOnClickListener { v -> Toasty.info(v.context, text).show() }
            holder.logdetails.text = entry.optString(SyncLog.CONTENT, "")
            holder.logdate.text = DateUtils.getRelativeTimeSpanString(timestamp)
            holder.logItemFrame.setOnClickListener { v ->
                val df = Date(timestamp)
                val full = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                    DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.MEDIUM).format(df)
                } else {
                    SimpleDateFormat("dd.MM.yyyy - HH:mm:ss").format(df)
                }
                Toasty.info(v.context, full).show()
            }

            ensureThemeCache(holder.view.context)
            when (entry.optInt(SyncLog.TYPE, SyncLog.TYPE_INFO)) {
                SyncLog.TYPE_ERROR -> holder.logIcon.setImageDrawable(cachedErrorIcon)
                else -> holder.logIcon.setImageDrawable(cachedInfoIcon)
            }
        } catch (_: Exception) {
        }
    }

    fun setList(newEntries: List<JSONObject>?) {
        val next = newEntries ?: emptyList()
        val old = entries
        val diff = DiffUtil.calculateDiff(object : DiffUtil.Callback() {
            override fun getOldListSize(): Int = old.size
            override fun getNewListSize(): Int = next.size
            override fun areItemsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean {
                val a = old[oldItemPosition]
                val b = next[newItemPosition]
                return a.optString(SyncLog.TIMESTAMP) == b.optString(SyncLog.TIMESTAMP) &&
                    a.optString(SyncLog.TITLE) == b.optString(SyncLog.TITLE)
            }
            override fun areContentsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean {
                val a = old[oldItemPosition]
                val b = next[newItemPosition]
                return a.optInt(SyncLog.TYPE) == b.optInt(SyncLog.TYPE) &&
                    a.optString(SyncLog.CONTENT) == b.optString(SyncLog.CONTENT)
            }
        })
        entries = next
        diff.dispatchUpdatesTo(this)
    }

    override fun getItemCount(): Int = entries.size

    class ViewHolder(val view: View) : RecyclerView.ViewHolder(view) {
        val logtitle: TextView = view.findViewById(R.id.logtitle)
        val logdate: TextView = view.findViewById(R.id.logdate)
        val logdetails: TextView = view.findViewById(R.id.logDetails)
        val logItemFrame: ConstraintLayout = view.findViewById(R.id.log_item_frame)
        val logIcon: ImageView = view.findViewById(R.id.log_icon)
    }
}
