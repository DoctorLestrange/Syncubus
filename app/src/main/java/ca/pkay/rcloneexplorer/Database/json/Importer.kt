package ca.pkay.rcloneexplorer.Database.json

import android.content.Context
import ca.pkay.rcloneexplorer.Database.DatabaseHandler
import ca.pkay.rcloneexplorer.Items.FavoriteItem
import ca.pkay.rcloneexplorer.Items.Task
import ca.pkay.rcloneexplorer.Items.Trigger
import kotlinx.serialization.SerializationException
import org.json.JSONException
import org.json.JSONObject

object Importer {
    @JvmStatic
    @JvmOverloads
    @Throws(JSONException::class)
    fun importJson(json: String, context: Context, fromExternalBackup: Boolean = false) {
        val appCtx = context.applicationContext
        val rawTasks = createTasklist(json)
        val tasks = if (fromExternalBackup) {
            val privateDirs = listOfNotNull(
                appCtx.filesDir,
                appCtx.cacheDir,
                appCtx.noBackupFilesDir,
                java.io.File(appCtx.applicationInfo.dataDir)
            )
            ArrayList(rawTasks.filter { task ->
                val lp = task.localPath
                if (lp.isNullOrBlank()) {
                    true
                } else {
                    val f = java.io.File(lp)
                    privateDirs.none { dir -> ca.pkay.rcloneexplorer.security.SecurityUtils.isPathInside(f, dir) }
                }
            })
        } else {
            rawTasks
        }
        val validTaskIds = tasks.map { it.id }.toSet()
        val triggers = createTriggerlist(json).let { list ->
            if (fromExternalBackup) {
                // Require users to re-enable triggers explicitly and drop triggers targeting filtered tasks.
                ArrayList(list.filter { it.triggerTarget in validTaskIds }.onEach { it.isEnabled = false })
            } else {
                list
            }
        }
        val favorites = createFavoritesList(json)

        DatabaseHandler.getInstance(appCtx)
            .replaceAllInTransaction(tasks, triggers, favorites)
    }

    @JvmStatic
    @Throws(JSONException::class)
    fun createTriggerlist(content: String): ArrayList<Trigger> {
        val result = ArrayList<Trigger>()
        val reader = JSONObject(content)
        val array = reader.getJSONArray("trigger")
        for (i in 0 until array.length()) {
            val triggerObject = array.getJSONObject(i)
            try {
                result.add(Trigger.fromString(triggerObject.toString()))
            } catch (e: SerializationException) {
                throw JSONException("Invalid trigger entry: ${e.message}")
            }
        }
        return result
    }

    @JvmStatic
    @Throws(JSONException::class)
    fun createTasklist(content: String): ArrayList<Task> {
        val result = ArrayList<Task>()
        val reader = JSONObject(content)
        val array = reader.getJSONArray("tasks")
        for (i in 0 until array.length()) {
            val taskObject = array.getJSONObject(i)
            try {
                result.add(Task.fromString(taskObject.toString()))
            } catch (e: SerializationException) {
                throw JSONException("Invalid task entry: ${e.message}")
            }
        }
        return result
    }

    @JvmStatic
    @Throws(JSONException::class)
    fun createFavoritesList(content: String): ArrayList<FavoriteItem> {
        val result = ArrayList<FavoriteItem>()
        val reader = JSONObject(content)
        if (!reader.has("favorites") || reader.isNull("favorites")) {
            return result
        }
        val array = reader.getJSONArray("favorites")
        for (i in 0 until array.length()) {
            val favObject = array.getJSONObject(i)
            try {
                result.add(FavoriteItem.fromString(favObject.toString()))
            } catch (e: SerializationException) {
                throw JSONException("Invalid favorite entry: ${e.message}")
            }
        }
        return result
    }
}
