package ca.pkay.rcloneexplorer.Database

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import ca.pkay.rcloneexplorer.Database.DatabaseInfo.Companion.DATABASE_NAME
import ca.pkay.rcloneexplorer.Database.DatabaseInfo.Companion.DATABASE_VERSION
import ca.pkay.rcloneexplorer.Database.DatabaseInfo.Companion.SQL_CREATE_TABLES_TASKS
import ca.pkay.rcloneexplorer.Database.DatabaseInfo.Companion.SQL_CREATE_TABLE_TRIGGER
import ca.pkay.rcloneexplorer.Database.DatabaseInfo.Companion.SQL_UPDATE_TASK_ADD_MD5
import ca.pkay.rcloneexplorer.Database.DatabaseInfo.Companion.SQL_UPDATE_TASK_ADD_WIFI
import ca.pkay.rcloneexplorer.Database.DatabaseInfo.Companion.SQL_UPDATE_TRIGGER_ADD_TYPE
import ca.pkay.rcloneexplorer.Items.Task
import ca.pkay.rcloneexplorer.Items.Trigger
import java.util.ArrayList

class DatabaseHandler(context: Context?) :
    SQLiteOpenHelper(context, DATABASE_NAME, null, DATABASE_VERSION) {

    override fun onCreate(sqLiteDatabase: SQLiteDatabase) {
        sqLiteDatabase.execSQL(SQL_CREATE_TABLES_TASKS)
        sqLiteDatabase.execSQL(SQL_CREATE_TABLE_TRIGGER)
        sqLiteDatabase.execSQL(SQL_UPDATE_TASK_ADD_MD5)
        sqLiteDatabase.execSQL(SQL_UPDATE_TASK_ADD_WIFI)
        sqLiteDatabase.execSQL(SQL_UPDATE_TRIGGER_ADD_TYPE)
    }

    override fun onUpgrade(sqLiteDatabase: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            sqLiteDatabase.execSQL(SQL_CREATE_TABLE_TRIGGER)
        }
        if (oldVersion < 3) {
            sqLiteDatabase.execSQL(SQL_UPDATE_TASK_ADD_MD5)
            sqLiteDatabase.execSQL(SQL_UPDATE_TASK_ADD_WIFI)
        }
        if (oldVersion < 4) {
            sqLiteDatabase.execSQL(SQL_UPDATE_TRIGGER_ADD_TYPE)
        }
    }

    val allTasks: List<Task>
        get() {
            val db = readableDatabase
            val selection = ""
            val selectionArgs = arrayOf<String>()
            val sortOrder = Task.COLUMN_NAME_ID + " ASC"
            val results: MutableList<Task> = ArrayList()
            db.query(
                Task.TABLE_NAME,
                taskProjection,
                null,
                null,
                null,
                null,
                sortOrder
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    results.add(taskFromCursor(cursor))
                }
            }
            return results
        }

    fun getTask(id: Long): Task? {
        val db = readableDatabase
        val selection = Task.COLUMN_NAME_ID + " = ?"
        val selectionArgs = arrayOf(id.toString())
        val sortOrder = Task.COLUMN_NAME_ID + " ASC"
        db.query(
            Task.TABLE_NAME,
            taskProjection,
            selection,
            selectionArgs,
            null,
            null,
            sortOrder
        ).use { cursor ->
            return if (cursor.moveToFirst()) taskFromCursor(cursor) else null
        }
    }

    fun createTask(taskToStore: Task): Task {
        val db = writableDatabase
        val newRowId = db.insert(Task.TABLE_NAME, null, getTaskContentValues(taskToStore))
        taskToStore.id = newRowId
        return taskToStore
    }

    /**
     * Inserts a task preserving its explicit ID (used when restoring encrypted vault snapshots
     * so trigger foreign keys and external task intents remain valid).
     */
    fun createTaskWithId(taskToStore: Task): Task {
        if (taskToStore.id <= 0L) {
            return createTask(taskToStore)
        }
        val db = writableDatabase
        val newRowId = db.insertWithOnConflict(
            Task.TABLE_NAME,
            null,
            getTaskContentValuesWithID(taskToStore),
            SQLiteDatabase.CONFLICT_REPLACE
        )
        if (newRowId != -1L) {
            taskToStore.id = newRowId
        }
        return taskToStore
    }

    fun updateTask(taskToUpdate: Task) {
        val db = writableDatabase
        db.update(
            Task.TABLE_NAME,
            getTaskContentValues(taskToUpdate),
            Task.COLUMN_NAME_ID + " = ?",
            arrayOf(taskToUpdate.id.toString())
        )
    }

    private val taskProjection: Array<String>
        private get() = arrayOf(
            Task.COLUMN_NAME_ID,
            Task.COLUMN_NAME_TITLE,
            Task.COLUMN_NAME_REMOTE_ID,
            Task.COLUMN_NAME_REMOTE_TYPE,
            Task.COLUMN_NAME_REMOTE_PATH,
            Task.COLUMN_NAME_LOCAL_PATH,
            Task.COLUMN_NAME_SYNC_DIRECTION,
            Task.COLUMN_NAME_MD5SUM,
            Task.COLUMN_NAME_WIFI_ONLY
        )

    private fun taskFromCursor(cursor: Cursor): Task {
        val task = Task(cursor.getLong(0))
        task.title = cursor.getString(1).orEmpty()
        task.remoteId = cursor.getString(2).orEmpty()
        task.remoteType = cursor.getInt(3)
        task.remotePath = cursor.getString(4).orEmpty()
        task.localPath = cursor.getString(5).orEmpty()
        task.direction = cursor.getInt(6)
        task.md5sum = getBoolean(cursor, 7)
        task.wifionly = getBoolean(cursor, 8)
        return task
    }

    private fun getTaskContentValuesWithID(task: Task): ContentValues {
        val values = getTaskContentValues(task)
        values.put(Task.COLUMN_NAME_ID, task.id)
        return values
    }

    fun deleteTask(id: Long): Int {
        val db = writableDatabase
        val taskSelection = Task.COLUMN_NAME_ID + " = ?"
        val taskArgs = arrayOf(id.toString())
        val triggerSelection = Trigger.COLUMN_NAME_TARGET + " = ?"
        db.beginTransaction()
        return try {
            db.delete(Trigger.TABLE_NAME, triggerSelection, taskArgs)
            val deleted = db.delete(Task.TABLE_NAME, taskSelection, taskArgs)
            db.setTransactionSuccessful()
            deleted
        } finally {
            db.endTransaction()
        }
    }

    private fun getTaskContentValues(task: Task): ContentValues {
        val values = ContentValues()
        values.put(Task.COLUMN_NAME_TITLE, task.title)
        values.put(Task.COLUMN_NAME_LOCAL_PATH, task.localPath)
        values.put(Task.COLUMN_NAME_REMOTE_ID, task.remoteId)
        values.put(Task.COLUMN_NAME_REMOTE_PATH, task.remotePath)
        values.put(Task.COLUMN_NAME_REMOTE_TYPE, task.remoteType)
        values.put(Task.COLUMN_NAME_SYNC_DIRECTION, task.direction)
        values.put(Task.COLUMN_NAME_MD5SUM, task.md5sum)
        values.put(Task.COLUMN_NAME_WIFI_ONLY, task.wifionly)
        return values
    }

    val allTrigger: List<Trigger>
        get() {
            val db = readableDatabase
            val projection = triggerProjection
            val selection = ""
            val selectionArgs = arrayOf<String>()
            val sortOrder = Trigger.COLUMN_NAME_ID + " ASC"
            val results: MutableList<Trigger> = ArrayList()
            db.query(
                Trigger.TABLE_NAME,
                projection,
                null,
                null,
                null,
                null,
                sortOrder
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    results.add(triggerFromCursor(cursor))
                }
            }
            return results
        }

    fun getTrigger(id: Long): Trigger? {
        val db = readableDatabase
        val projection = triggerProjection
        val selection = Trigger.COLUMN_NAME_ID + " = ?"
        val selectionArgs = arrayOf(id.toString())
        val sortOrder = Trigger.COLUMN_NAME_ID + " ASC"
        db.query(
            Trigger.TABLE_NAME,
            projection,
            selection,
            selectionArgs,
            null,
            null,
            sortOrder
        ).use { cursor ->
            return if (cursor.moveToFirst()) triggerFromCursor(cursor) else null
        }
    }

    fun createTrigger(triggerToStore: Trigger): Trigger {
        val db = writableDatabase
        val newRowId = db.insert(Trigger.TABLE_NAME, null, getTriggerContentValues(triggerToStore))
        triggerToStore.id = newRowId
        return triggerToStore
    }

    /**
     * Inserts a trigger preserving its explicit ID (used when restoring encrypted vault snapshots).
     */
    fun createTriggerWithId(triggerToStore: Trigger): Trigger {
        if (triggerToStore.id <= 0L) {
            return createTrigger(triggerToStore)
        }
        val db = writableDatabase
        val newRowId = db.insertWithOnConflict(
            Trigger.TABLE_NAME,
            null,
            getTriggerContentValuesWithID(triggerToStore),
            SQLiteDatabase.CONFLICT_REPLACE
        )
        if (newRowId != -1L) {
            triggerToStore.id = newRowId
        }
        return triggerToStore
    }

    fun updateTrigger(triggerToUpdate: Trigger) {
        val db = writableDatabase
        db.update(
            Trigger.TABLE_NAME,
            getTriggerContentValuesWithID(triggerToUpdate),
            Trigger.COLUMN_NAME_ID + " = ?",
            arrayOf(triggerToUpdate.id.toString())
        )
    }

    fun deleteTrigger(id: Long): Int {
        val db = writableDatabase
        val selection = Trigger.COLUMN_NAME_ID + " = ?"
        val selectionArgs = arrayOf(id.toString())
        return db.delete(Trigger.TABLE_NAME, selection, selectionArgs)
    }

    private fun getTriggerContentValuesWithID(t: Trigger): ContentValues {
        val values = getTriggerContentValues(t)
        values.put(Trigger.COLUMN_NAME_ID, t.id)
        return values
    }

    private fun getTriggerContentValues(t: Trigger): ContentValues {
        val values = ContentValues()
        values.put(Trigger.COLUMN_NAME_TITLE, t.title)
        values.put(Trigger.COLUMN_NAME_ENABLED, t.isEnabled)
        values.put(Trigger.COLUMN_NAME_TIME, t.time)
        values.put(Trigger.COLUMN_NAME_WEEKDAY, t.getWeekdays())
        values.put(Trigger.COLUMN_NAME_TARGET, t.triggerTarget)
        values.put(Trigger.COLUMN_NAME_TYPE, t.type)
        return values
    }

    private val triggerProjection: Array<String>
        private get() = arrayOf(
            Trigger.COLUMN_NAME_ID,
            Trigger.COLUMN_NAME_TITLE,
            Trigger.COLUMN_NAME_ENABLED,
            Trigger.COLUMN_NAME_TIME,
            Trigger.COLUMN_NAME_WEEKDAY,
            Trigger.COLUMN_NAME_TARGET,
            Trigger.COLUMN_NAME_TYPE
        )

    private fun triggerFromCursor(cursor: Cursor): Trigger {
        val trigger = Trigger(cursor.getLong(0))
        trigger.title = cursor.getString(1).orEmpty()
        trigger.isEnabled = cursor.getInt(2) == 1
        trigger.time = cursor.getInt(3)
        val weekdays = cursor.getInt(4)
        trigger.setWeekdays(weekdays.toByte())
        trigger.triggerTarget = cursor.getLong(5)
        trigger.type = cursor.getInt(6)
        return trigger
    }

    fun deleteEveryting() {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete(Trigger.TABLE_NAME, null, null)
            db.delete(Task.TABLE_NAME, null, null)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun replaceAllInTransaction(tasks: List<Task>, triggers: List<Trigger>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete(Trigger.TABLE_NAME, null, null)
            db.delete(Task.TABLE_NAME, null, null)
            for (task in tasks) {
                if (task.id <= 0L) {
                    db.insert(Task.TABLE_NAME, null, getTaskContentValues(task))
                } else {
                    db.insertWithOnConflict(
                        Task.TABLE_NAME,
                        null,
                        getTaskContentValuesWithID(task),
                        SQLiteDatabase.CONFLICT_REPLACE
                    )
                }
            }
            for (trigger in triggers) {
                if (trigger.id <= 0L) {
                    db.insert(Trigger.TABLE_NAME, null, getTriggerContentValues(trigger))
                } else {
                    db.insertWithOnConflict(
                        Trigger.TABLE_NAME,
                        null,
                        getTriggerContentValuesWithID(trigger),
                        SQLiteDatabase.CONFLICT_REPLACE
                    )
                }
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun purgePlaintextFromDisk() {
        val db = try {
            writableDatabase
        } catch (e: Exception) {
            android.util.Log.w("DatabaseHandler", "Could not open DB to purge plaintext", e)
            return
        }
        try {
            db.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { cursor ->
                if (cursor.moveToFirst()) {
                    // Drain checkpoint result row so SQLite completes truncation.
                }
            }
        } catch (e: Exception) {
            android.util.Log.w("DatabaseHandler", "WAL checkpoint failed during purge", e)
        }
        try {
            db.execSQL("VACUUM")
        } catch (e: Exception) {
            android.util.Log.w("DatabaseHandler", "VACUUM failed during purge", e)
        }
    }

    private fun getBoolean(cursor: Cursor, cursorid: Int): Boolean {
        return when(cursor.getInt(cursorid)){
            0 -> false
            1 -> true
            else -> true
        }
    }
}