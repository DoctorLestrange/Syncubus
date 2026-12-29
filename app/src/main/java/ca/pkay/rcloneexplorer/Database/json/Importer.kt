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
    @Throws(JSONException::class)
    fun importJson(json: String, context: Context) {
        val triggers = createTriggerlist(json)
        val tasks = createTasklist(json)
        val favorites = createFavoritesList(json)

        val dbHandler = DatabaseHandler(context)
        try {
            dbHandler.replaceAllInTransaction(tasks, triggers, favorites)
        } finally {
            dbHandler.close()
        }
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
