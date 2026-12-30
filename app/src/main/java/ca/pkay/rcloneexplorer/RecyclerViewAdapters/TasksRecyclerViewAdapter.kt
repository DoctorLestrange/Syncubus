package ca.pkay.rcloneexplorer.RecyclerViewAdapters

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.content.res.AppCompatResources
import androidx.appcompat.widget.PopupMenu
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import androidx.recyclerview.widget.RecyclerView
import ca.pkay.rcloneexplorer.Activities.ShortcutServiceActivity
import ca.pkay.rcloneexplorer.Activities.TaskActivity
import ca.pkay.rcloneexplorer.Database.DatabaseHandler
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.Items.SyncDirectionObject
import ca.pkay.rcloneexplorer.Items.Task
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Services.TriggerService
import ca.pkay.rcloneexplorer.security.VaultManager
import ca.pkay.rcloneexplorer.workmanager.SyncManager
import ca.pkay.rcloneexplorer.workmanager.SyncWorker.Companion.EXTRA_TASK_ID
import ca.pkay.rcloneexplorer.workmanager.SyncWorker.Companion.TASK_SYNC_ACTION
import es.dmoral.toasty.Toasty
import java.util.concurrent.Executors

class TasksRecyclerViewAdapter(
    private var tasks: MutableList<Task>,
    private val context: Context
) : RecyclerView.Adapter<TasksRecyclerViewAdapter.ViewHolder>() {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.fragment_tasks_item, parent, false)
        return ViewHolder(view)
    }

    private val iconCache = HashMap<Int, android.graphics.drawable.Drawable?>()

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val selectedTask = tasks[position]
        holder.taskName.text = selectedTask.title

        holder.taskIcon.setImageDrawable(
            iconCache.getOrPut(selectedTask.remoteType) {
                val remote = RemoteItem(selectedTask.remoteId, selectedTask.remoteType.toString())
                AppCompatResources.getDrawable(context, remote.getRemoteIcon(selectedTask.remoteType))
            }
        )

        val direction = selectedTask.direction

        // Reset recycled ViewHolder state before configuring direction-specific labels/visibility
        holder.fromID.visibility = View.VISIBLE
        holder.toID.visibility = View.VISIBLE
        holder.from.text = context.getString(R.string.task_item_label_from)
        holder.to.text = context.getString(R.string.task_item_label_to)

        if (direction == SyncDirectionObject.SYNC_LOCAL_TO_REMOTE ||
            direction == SyncDirectionObject.COPY_LOCAL_TO_REMOTE
        ) {
            holder.fromID.visibility = View.GONE
            holder.fromPath.text = selectedTask.localPath
            holder.toID.text = "${selectedTask.remoteId}:"
            holder.toPath.text = selectedTask.remotePath
        }

        if (direction == SyncDirectionObject.SYNC_REMOTE_TO_LOCAL ||
            direction == SyncDirectionObject.COPY_REMOTE_TO_LOCAL
        ) {
            holder.fromID.text = "${selectedTask.remoteId}:"
            holder.fromPath.text = selectedTask.remotePath
            holder.toID.visibility = View.GONE
            holder.toPath.text = selectedTask.localPath
        }

        if (direction == SyncDirectionObject.SYNC_BIDIRECTIONAL ||
            direction == SyncDirectionObject.SYNC_BIDIRECTIONAL_INITIAL
        ) {
            holder.fromID.text = "${selectedTask.remoteId}:"
            holder.fromPath.text = selectedTask.remotePath
            holder.toID.visibility = View.GONE
            holder.toPath.text = selectedTask.localPath
            holder.to.text = context.getString(R.string.task_item_label_to_bisync)
            holder.from.text = context.getString(R.string.task_item_label_from_bisync)
        }

        val directionRes = when (direction) {
            SyncDirectionObject.COPY_LOCAL_TO_REMOTE,
            SyncDirectionObject.COPY_REMOTE_TO_LOCAL -> R.string.copy
            SyncDirectionObject.SYNC_BIDIRECTIONAL_INITIAL,
            SyncDirectionObject.SYNC_BIDIRECTIONAL -> R.string.bisync
            else -> R.string.sync
        }
        holder.taskSyncDirection.text = holder.view.resources.getString(directionRes)

        holder.fileOptions.setOnClickListener { v -> showFileMenu(v, selectedTask) }
    }

    fun addTask(data: Task) {
        tasks.add(data)
        notifyItemInserted(tasks.size - 1)
    }

    fun setList(data: ArrayList<Task>) {
        tasks = data
        notifyDataSetChanged()
    }

    private fun startTask(task: Task) {
        SyncManager(context).queue(task)
    }

    private fun editTask(task: Task) {
        val intent = Intent(context, TaskActivity::class.java).apply {
            putExtra(TaskActivity.ID_EXTRA, task.id)
        }
        context.startActivity(intent)
    }

    private fun copyTask(task: Task) {
        val copy = task.copy(id = 0L).apply {
            title = task.title + context.getString(R.string.task_copy_suffix)
            remoteId = task.remoteId
            remoteType = task.remoteType
            remotePath = task.remotePath
            localPath = task.localPath
            direction = task.direction
            md5sum = task.md5sum
            wifionly = task.wifionly
        }
        val appCtx = context.applicationContext
        ioExecutor.execute {
            val newTask = DatabaseHandler.getInstance(appCtx).createTask(copy)
            VaultManager.syncTasksToVault(appCtx)
            mainHandler.post {
                if (tasks.none { it.id == newTask.id }) {
                    tasks.add(newTask)
                    notifyItemInserted(tasks.size - 1)
                }
            }
        }
    }

    fun removeItem(task: Task) {
        val index = tasks.indexOf(task)
        if (index >= 0) {
            tasks.removeAt(index)
            notifyItemRemoved(index)
        }
    }

    override fun getItemCount(): Int = tasks.size

    private fun showFileMenu(anchor: View, task: Task) {
        val popupMenu = PopupMenu(context, anchor)
        popupMenu.menuInflater.inflate(R.menu.task_item_menu, popupMenu.menu)
        popupMenu.menu.findItem(R.id.action_add_to_home_screen)?.isVisible =
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
                ShortcutManagerCompat.isRequestPinShortcutSupported(context)
        popupMenu.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                R.id.action_start_task -> startTask(task)
                R.id.action_edit_task -> editTask(task)
                R.id.action_copy_task -> copyTask(task)
                R.id.action_delete_task -> {
                    val appCtx = context.applicationContext
                    val taskId = task.id
                    ioExecutor.execute {
                        val db = DatabaseHandler.getInstance(appCtx)
                        val triggerIds = db.allTrigger.filter { it.triggerTarget == taskId }.map { it.id }
                        db.deleteTask(taskId)
                        val triggerService = TriggerService(appCtx)
                        for (tid in triggerIds) {
                            triggerService.cancelTrigger(tid)
                        }
                        VaultManager.syncTasksToVault(appCtx)
                        mainHandler.post { removeItem(task) }
                    }
                }
                R.id.action_copy_id_task -> {
                    val id = task.id.toString()
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    if (clipboard != null) {
                        clipboard.setPrimaryClip(ClipData.newPlainText(CLIPBOARD_ID, id))
                        Toasty.info(
                            context,
                            context.resources.getString(R.string.task_copied_id_to_clipboard, id),
                            Toast.LENGTH_SHORT,
                            true
                        ).show()
                    }
                }
                R.id.action_add_to_home_screen -> {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        createShortcut(context, task)
                    }
                }
                else -> return@setOnMenuItemClickListener false
            }
            true
        }
        popupMenu.show()
    }

    class ViewHolder(val view: View) : RecyclerView.ViewHolder(view) {
        val taskIcon: ImageView = view.findViewById(R.id.taskIcon)
        val taskName: TextView = view.findViewById(R.id.taskName)
        val to: TextView = view.findViewById(R.id.toLabel)
        val from: TextView = view.findViewById(R.id.fromLabel)
        val toID: TextView = view.findViewById(R.id.toID)
        val fromID: TextView = view.findViewById(R.id.fromID)
        val toPath: TextView = view.findViewById(R.id.toPath)
        val fromPath: TextView = view.findViewById(R.id.fromPath)
        val taskSyncDirection: TextView = view.findViewById(R.id.task_sync_direction)
        val fileOptions: ImageButton = view.findViewById(R.id.file_options)
    }

    companion object {
        private const val CLIPBOARD_ID = "rclone_explorer_task_id"
        private val mainHandler = Handler(Looper.getMainLooper())
        private val ioExecutor = Executors.newSingleThreadExecutor { r ->
            Thread(r, "syncubus-tasks-adapter").apply { isDaemon = true }
        }

        private fun createShortcut(c: Context, task: Task) {
            if (!ShortcutManagerCompat.isRequestPinShortcutSupported(c)) return
            val intent = Intent(TASK_SYNC_ACTION, Uri.EMPTY, c, ShortcutServiceActivity::class.java).apply {
                action = TASK_SYNC_ACTION
                flags = Intent.FLAG_ACTIVITY_CLEAR_TASK
                putExtra(EXTRA_TASK_ID, task.id)
                putExtra(
                    ca.pkay.rcloneexplorer.Activities.ShortcutServiceActivity.EXTRA_SHORTCUT_TOKEN,
                    ca.pkay.rcloneexplorer.Activities.ShortcutServiceActivity.getOrCreateShortcutToken(c)
                )
            }
            val shortLabel = task.title.ifBlank { task.remoteId }.ifBlank { "Task ${task.id}" }
            val longLabel = task.remotePath.ifBlank { shortLabel }
            val id = "${task.id}:${shortLabel}:${task.localPath}:${task.remotePath}:${task.direction}"
            val shortcut = ShortcutInfoCompat.Builder(c, id)
                .setShortLabel(shortLabel)
                .setLongLabel(longLabel)
                .setIcon(IconCompat.createWithResource(c, R.drawable.ic_twotone_rounded_cloud_sync_24))
                .setIntent(intent)
                .build()
            ShortcutManagerCompat.requestPinShortcut(c, shortcut, null)
        }
    }
}
