package ca.pkay.rcloneexplorer.RecyclerViewAdapters

import android.annotation.SuppressLint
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
import androidx.recyclerview.widget.RecyclerView
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.util.SyncLog
import es.dmoral.toasty.Toasty
import org.json.JSONException
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date

class LogRecyclerViewAdapter(
    private var entries: ArrayList<JSONObject>?
) : RecyclerView.Adapter<LogRecyclerViewAdapter.ViewHolder>() {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context).inflate(R.layout.fragment_log_item, parent, false)
        return ViewHolder(view)
    }

    @SuppressLint("SimpleDateFormat")
    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val selectedTrigger = entries?.get(position) ?: return
        try {
            val timestamp = selectedTrigger.optString(SyncLog.TIMESTAMP).toLongOrNull()
            if (timestamp == null) {
                holder.logtitle.text = ""
                holder.logdetails.text = ""
                holder.logdate.text = ""
                holder.logtitle.setOnClickListener(null)
                holder.logItemFrame.setOnClickListener(null)
                holder.logIcon.setImageDrawable(null)
                return
            }
            val df = Date(timestamp)
            val timeFormattedFull = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.MEDIUM).format(df)
            } else {
                SimpleDateFormat("dd.MM.yyyy - HH:mm:ss").format(df)
            }
            val timeFormattedHuman = DateUtils.getRelativeTimeSpanString(timestamp).toString()

            val text = selectedTrigger.optString(SyncLog.TITLE, "")
            holder.logtitle.text = text
            holder.logtitle.setOnClickListener { v -> Toasty.info(v.context, text).show() }
            holder.logdetails.text = selectedTrigger.optString(SyncLog.CONTENT, "")
            holder.logdate.text = timeFormattedHuman
            holder.logItemFrame.setOnClickListener { v -> Toasty.info(v.context, timeFormattedFull).show() }

            val c = holder.view.context
            val tv = android.util.TypedValue()
            when (selectedTrigger.optInt(SyncLog.TYPE, SyncLog.TYPE_INFO)) {
                SyncLog.TYPE_ERROR -> {
                    holder.logIcon.setImageDrawable(AppCompatResources.getDrawable(c, R.drawable.ic_twotone_error_24))
                    val errColor = if (c.theme.resolveAttribute(androidx.appcompat.R.attr.colorError, tv, true)) {
                        tv.data
                    } else {
                        android.graphics.Color.RED
                    }
                    holder.logIcon.setColorFilter(errColor)
                }
                SyncLog.TYPE_INFO -> {
                    holder.logIcon.setImageDrawable(AppCompatResources.getDrawable(c, R.drawable.ic_twotone_info_24))
                    val infoColor = if (c.theme.resolveAttribute(com.google.android.material.R.attr.colorOnSurfaceVariant, tv, true)) {
                        tv.data
                    } else {
                        android.graphics.Color.GRAY
                    }
                    holder.logIcon.setColorFilter(infoColor)
                }
            }
        } catch (_: Exception) {
        }
    }

    fun setList(entries: ArrayList<JSONObject>?) {
        this.entries = entries
        notifyDataSetChanged()
    }

    override fun getItemCount(): Int = entries?.size ?: 0

    class ViewHolder(val view: View) : RecyclerView.ViewHolder(view) {
        val logtitle: TextView = view.findViewById(R.id.logtitle)
        val logdate: TextView = view.findViewById(R.id.logdate)
        val logdetails: TextView = view.findViewById(R.id.logDetails)
        val logItemFrame: ConstraintLayout = view.findViewById(R.id.log_item_frame)
        val logIcon: ImageView = view.findViewById(R.id.log_icon)
    }
}
