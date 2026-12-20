package ca.pkay.rcloneexplorer.Database.json

import android.content.Context
import ca.pkay.rcloneexplorer.Database.DatabaseHandler
import ca.pkay.rcloneexplorer.Items.Task
import ca.pkay.rcloneexplorer.Items.Trigger
import org.json.JSONException
import org.json.JSONObject

object Importer {
    @JvmStatic
    @Throws(JSONException::class)
    fun importJson(json: String, context: Context) {
        val triggers = createTriggerlist(json)
        val tasks = createTasklist(json)

        val dbHandler = DatabaseHandler(context)
        dbHandler.deleteEveryting()
        for (task in tasks) {
            dbHandler.createTaskWithId(task)
        }
        for (trigger in triggers) {
            dbHandler.createTriggerWithId(trigger)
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
            result.add(Trigger.fromString(triggerObject.toString()))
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
            result.add(Task.fromString(taskObject.toString()))
        }
        return result
    }
}
