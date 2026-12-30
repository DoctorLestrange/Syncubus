package ca.pkay.rcloneexplorer.RecyclerViewAdapters

import android.content.Context
import android.content.Intent
import android.graphics.Paint
import android.os.Handler
import android.os.Looper
import android.text.format.DateFormat
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.TextView
import androidx.appcompat.widget.PopupMenu
import androidx.core.content.res.ResourcesCompat
import androidx.recyclerview.widget.RecyclerView
import ca.pkay.rcloneexplorer.Activities.TriggerActivity
import ca.pkay.rcloneexplorer.Database.DatabaseHandler
import ca.pkay.rcloneexplorer.Items.Trigger
import ca.pkay.rcloneexplorer.Items.Trigger.Companion.TRIGGER_DAY_FRI
import ca.pkay.rcloneexplorer.Items.Trigger.Companion.TRIGGER_DAY_MON
import ca.pkay.rcloneexplorer.Items.Trigger.Companion.TRIGGER_DAY_SAT
import ca.pkay.rcloneexplorer.Items.Trigger.Companion.TRIGGER_DAY_SUN
import ca.pkay.rcloneexplorer.Items.Trigger.Companion.TRIGGER_DAY_THU
import ca.pkay.rcloneexplorer.Items.Trigger.Companion.TRIGGER_DAY_TUE
import ca.pkay.rcloneexplorer.Items.Trigger.Companion.TRIGGER_DAY_WED
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Services.TriggerService
import ca.pkay.rcloneexplorer.security.VaultManager
import es.dmoral.toasty.Toasty
import java.util.Calendar
import java.util.Date
import java.util.concurrent.Executors

class TriggerRecyclerViewAdapter(
    private var triggers: MutableList<Trigger>,
    private val context: Context,
    private var taskTitles: Map<Long, String> = emptyMap()
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    override fun getItemCount(): Int = triggers.size

    override fun getItemViewType(position: Int): Int = triggers[position].type

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return when (viewType) {
            VIEW_TYPE_INTERVAL -> IntervalViewHolder(
                inflater.inflate(R.layout.fragment_trigger_item_interval, parent, false)
            )
            else -> ScheduleViewHolder(
                inflater.inflate(R.layout.fragment_trigger_item_schedule, parent, false)
            )
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        val selectedTrigger = triggers[position]
        val targetTaskTitle = taskTitles[selectedTrigger.triggerTarget] ?: "ERR: NOTFOUND"

        when (holder.itemViewType) {
            VIEW_TYPE_SCHEDULE -> {
                val scheduleView = holder as ScheduleViewHolder
                scheduleView.mName.text = selectedTrigger.title
                scheduleView.mTarget.text = targetTaskTitle
                updateStatusIcon(selectedTrigger, scheduleView.mIcon)
                scheduleView.mIcon.setOnClickListener { setIconListener(selectedTrigger, scheduleView.mIcon) }
                scheduleView.mOptions.setOnClickListener { v -> showFileMenu(v, selectedTrigger) }
                scheduleView.setWeekdays(selectedTrigger)
                scheduleView.setTime(selectedTrigger, context)
            }
            VIEW_TYPE_INTERVAL -> {
                val intervalView = holder as IntervalViewHolder
                intervalView.mName.text = selectedTrigger.title
                intervalView.mTarget.text = targetTaskTitle
                updateStatusIcon(selectedTrigger, intervalView.mIcon)
                intervalView.mIcon.setOnClickListener { setIconListener(selectedTrigger, intervalView.mIcon) }
                intervalView.mOptions.setOnClickListener { v -> showFileMenu(v, selectedTrigger) }
                intervalView.setTime(selectedTrigger, context)
            }
        }
    }

    private var cachedEnabledIcon: android.graphics.drawable.Drawable? = null
    private var cachedDisabledIcon: android.graphics.drawable.Drawable? = null

    private fun updateStatusIcon(trigger: Trigger, button: ImageButton) {
        val drawable = if (trigger.isEnabled) {
            cachedEnabledIcon ?: ResourcesCompat.getDrawable(
                context.resources,
                R.drawable.ic_twotone_check_circle_24,
                context.theme
            ).also { cachedEnabledIcon = it }
        } else {
            cachedDisabledIcon ?: ResourcesCompat.getDrawable(
                context.resources,
                R.drawable.ic_twotone_cancel_24,
                context.theme
            ).also { cachedDisabledIcon = it }
        }
        button.setImageDrawable(drawable)
    }

    private fun setIconListener(trigger: Trigger, button: ImageButton) {
        val newEnabled = !trigger.isEnabled
        trigger.isEnabled = newEnabled
        updateStatusIcon(trigger, button)
        val snapshot = Trigger(trigger.id).apply {
            title = trigger.title
            isEnabled = newEnabled
            setWeekdays(trigger.getWeekdays().toByte())
            time = trigger.time
            triggerTarget = trigger.triggerTarget
            type = trigger.type
        }
        val appCtx = context.applicationContext
        ioExecutor.execute {
            DatabaseHandler.getInstance(appCtx).updateTrigger(snapshot)
            VaultManager.syncTasksToVault(appCtx)
            if (newEnabled) {
                TriggerService(appCtx).queueSingleTrigger(snapshot)
            } else {
                TriggerService(appCtx).cancelTrigger(snapshot.id)
            }
            mainHandler.post {
                val messageRes = if (newEnabled) R.string.message_trigger_enabled else R.string.message_trigger_disabled
                Toasty.info(appCtx, appCtx.resources.getString(messageRes)).show()
            }
        }
    }

    fun setList(data: ArrayList<Trigger>) {
        triggers = data
        notifyDataSetChanged()
    }

    fun updateData(newTriggers: List<Trigger>, newTaskTitles: Map<Long, String>) {
        triggers = ArrayList(newTriggers)
        taskTitles = newTaskTitles
        notifyDataSetChanged()
    }

    private fun editTrigger(trigger: Trigger) {
        val intent = Intent(context, TriggerActivity::class.java).apply {
            putExtra(TriggerActivity.ID_EXTRA, trigger.id)
        }
        context.startActivity(intent)
    }

    private fun copyTrigger(trigger: Trigger) {
        val copy = trigger.copy(id = 0L).apply {
            title = trigger.title + context.getString(R.string.trigger_copy_suffix)
            isEnabled = trigger.isEnabled
            setWeekdays(trigger.getWeekdays().toByte())
            time = trigger.time
            triggerTarget = trigger.triggerTarget
            type = trigger.type
        }
        val appCtx = context.applicationContext
        ioExecutor.execute {
            val newTrigger = DatabaseHandler.getInstance(appCtx).createTrigger(copy)
            VaultManager.syncTasksToVault(appCtx)
            mainHandler.post {
                if (triggers.none { it.id == newTrigger.id }) {
                    triggers.add(newTrigger)
                    notifyItemInserted(triggers.size - 1)
                }
            }
        }
    }

    fun deleteTrigger(trigger: Trigger) {
        val appCtx = context.applicationContext
        val triggerId = trigger.id
        ioExecutor.execute {
            TriggerService(appCtx).cancelTrigger(triggerId)
            DatabaseHandler.getInstance(appCtx).deleteTrigger(triggerId)
            VaultManager.syncTasksToVault(appCtx)
            mainHandler.post {
                val index = triggers.indexOf(trigger)
                if (index >= 0) {
                    triggers.removeAt(index)
                    notifyItemRemoved(index)
                }
            }
        }
    }

    private fun showFileMenu(anchor: View, trigger: Trigger) {
        val popupMenu = PopupMenu(context, anchor)
        popupMenu.menuInflater.inflate(R.menu.trigger_item_menu, popupMenu.menu)
        popupMenu.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                R.id.action_edit_trigger -> editTrigger(trigger)
                R.id.action_copy_trigger -> copyTrigger(trigger)
                R.id.action_delete_trigger -> deleteTrigger(trigger)
                else -> return@setOnMenuItemClickListener false
            }
            true
        }
        popupMenu.show()
    }

    class ScheduleViewHolder(val mView: View) : RecyclerView.ViewHolder(mView) {
        val mIcon: ImageButton = mView.findViewById(R.id.triggerIcon)
        val mName: TextView = mView.findViewById(R.id.triggerName)
        val mOptions: ImageButton = mView.findViewById(R.id.triggerOptions)
        val mTarget: TextView = mView.findViewById(R.id.trigger_target)
        val mTime: TextView = mView.findViewById(R.id.intervalLabel)

        val mon: TextView = mView.findViewById(R.id.trigger_enabled_mon)
        val tue: TextView = mView.findViewById(R.id.trigger_enabled_tue)
        val wed: TextView = mView.findViewById(R.id.trigger_enabled_wed)
        val thu: TextView = mView.findViewById(R.id.trigger_enabled_thu)
        val fri: TextView = mView.findViewById(R.id.trigger_enabled_fri)
        val sat: TextView = mView.findViewById(R.id.trigger_enabled_sat)
        val sun: TextView = mView.findViewById(R.id.trigger_enabled_sun)

        private fun setTextViewValue(view: TextView, enabled: Boolean) {
            view.paintFlags = if (!enabled) {
                view.paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
            } else {
                view.paintFlags and Paint.STRIKE_THRU_TEXT_FLAG.inv()
            }
        }

        fun setWeekdays(trigger: Trigger) {
            setTextViewValue(mon, trigger.isEnabledAtDay(TRIGGER_DAY_MON))
            setTextViewValue(tue, trigger.isEnabledAtDay(TRIGGER_DAY_TUE))
            setTextViewValue(wed, trigger.isEnabledAtDay(TRIGGER_DAY_WED))
            setTextViewValue(thu, trigger.isEnabledAtDay(TRIGGER_DAY_THU))
            setTextViewValue(fri, trigger.isEnabledAtDay(TRIGGER_DAY_FRI))
            setTextViewValue(sat, trigger.isEnabledAtDay(TRIGGER_DAY_SAT))
            setTextViewValue(sun, trigger.isEnabledAtDay(TRIGGER_DAY_SUN))
        }

        fun setTime(trigger: Trigger, context: Context) {
            val calendar = Calendar.getInstance().apply {
                set(Calendar.HOUR_OF_DAY, trigger.time / 60)
                set(Calendar.MINUTE, trigger.time % 60)
            }
            val dateFormat = DateFormat.getTimeFormat(context)
            mTime.text = dateFormat.format(Date(calendar.timeInMillis))
        }
    }

    class IntervalViewHolder(val mView: View) : RecyclerView.ViewHolder(mView) {
        val mIcon: ImageButton = mView.findViewById(R.id.triggerIcon)
        val mName: TextView = mView.findViewById(R.id.triggerName)
        val mOptions: ImageButton = mView.findViewById(R.id.triggerOptions)
        val mTarget: TextView = mView.findViewById(R.id.trigger_target)
        val mInterval: TextView = mView.findViewById(R.id.intervalLabel)

        fun setTime(trigger: Trigger, context: Context) {
            val textRes = when (trigger.time) {
                15 -> R.string.trigger_interval_15_min
                30 -> R.string.trigger_interval_30_min
                120 -> R.string.trigger_interval_120_min
                else -> R.string.trigger_interval_60_min
            }
            mInterval.text = context.getString(textRes)
        }
    }

    companion object {
        private const val VIEW_TYPE_SCHEDULE = 0
        private const val VIEW_TYPE_INTERVAL = 1
        private val mainHandler = Handler(Looper.getMainLooper())
        private val ioExecutor = Executors.newSingleThreadExecutor { r ->
            Thread(r, "syncubus-trigger-adapter").apply { isDaemon = true }
        }
    }
}
