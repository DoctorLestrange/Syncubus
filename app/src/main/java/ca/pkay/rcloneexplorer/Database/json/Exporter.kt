package ca.pkay.rcloneexplorer.Database.json

import android.content.Context
import ca.pkay.rcloneexplorer.Database.DatabaseHandler
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

object Exporter {
    @JvmStatic
    @Throws(JSONException::class)
    fun create(context: Context): String {
        val dbHandler = DatabaseHandler(context)
        try {
            val main = JSONObject()

            val tasks = JSONArray()
            for (task in dbHandler.allTasks) {
                tasks.put(task.asJSON())
            }
            main.put("tasks", tasks)

            val triggers = JSONArray()
            for (trigger in dbHandler.allTrigger) {
                triggers.put(trigger.asJSON())
            }
            main.put("trigger", triggers)

            val favorites = JSONArray()
            for (favorite in dbHandler.allFavorites) {
                favorites.put(favorite.asJSON())
            }
            main.put("favorites", favorites)
            return main.toString()
        } finally {
            dbHandler.close()
        }
    }
}
