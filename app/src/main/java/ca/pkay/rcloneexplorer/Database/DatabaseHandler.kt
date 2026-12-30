package ca.pkay.rcloneexplorer.Database

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import ca.pkay.rcloneexplorer.Database.DatabaseInfo.Companion.DATABASE_NAME
import ca.pkay.rcloneexplorer.Database.DatabaseInfo.Companion.DATABASE_VERSION
import ca.pkay.rcloneexplorer.Database.DatabaseInfo.Companion.SQL_CREATE_INDEX_FAVORITES_ADDED_AT
import ca.pkay.rcloneexplorer.Database.DatabaseInfo.Companion.SQL_CREATE_INDEX_TRIGGER_TARGET
import ca.pkay.rcloneexplorer.Database.DatabaseInfo.Companion.SQL_CREATE_TABLES_TASKS
import ca.pkay.rcloneexplorer.Database.DatabaseInfo.Companion.SQL_CREATE_TABLE_FAVORITES
import ca.pkay.rcloneexplorer.Database.DatabaseInfo.Companion.SQL_CREATE_TABLE_TRIGGER
import ca.pkay.rcloneexplorer.Database.DatabaseInfo.Companion.SQL_UPDATE_TASK_ADD_MD5
import ca.pkay.rcloneexplorer.Database.DatabaseInfo.Companion.SQL_UPDATE_TASK_ADD_WIFI
import ca.pkay.rcloneexplorer.Database.DatabaseInfo.Companion.SQL_UPDATE_TRIGGER_ADD_TYPE
import ca.pkay.rcloneexplorer.Items.FavoriteItem
import ca.pkay.rcloneexplorer.Items.Task
import ca.pkay.rcloneexplorer.Items.Trigger
import ca.pkay.rcloneexplorer.util.RemoteFileActions
import java.util.ArrayList

class DatabaseHandler(context: Context?) :
    SQLiteOpenHelper(context, DATABASE_NAME, null, DATABASE_VERSION) {

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.enableWriteAheadLogging()
        try {
            db.rawQuery("PRAGMA busy_timeout=5000", null).use { cursor ->
                cursor.moveToFirst()
            }
        } catch (_: Exception) {
        }
        try {
            db.execSQL("PRAGMA secure_delete = ON")
            db.execSQL("PRAGMA temp_store = MEMORY")
        } catch (_: Exception) {
        }
    }

    override fun onCreate(sqLiteDatabase: SQLiteDatabase) {
        sqLiteDatabase.execSQL(SQL_CREATE_TABLES_TASKS)
        sqLiteDatabase.execSQL(SQL_CREATE_TABLE_TRIGGER)
        sqLiteDatabase.execSQL(SQL_UPDATE_TASK_ADD_MD5)
        sqLiteDatabase.execSQL(SQL_UPDATE_TASK_ADD_WIFI)
        sqLiteDatabase.execSQL(SQL_UPDATE_TRIGGER_ADD_TYPE)
        sqLiteDatabase.execSQL(SQL_CREATE_TABLE_FAVORITES)
        sqLiteDatabase.execSQL(SQL_CREATE_INDEX_TRIGGER_TARGET)
        sqLiteDatabase.execSQL(SQL_CREATE_INDEX_FAVORITES_ADDED_AT)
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
        if (oldVersion < 5) {
            sqLiteDatabase.execSQL(SQL_CREATE_TABLE_FAVORITES)
        }
        if (oldVersion < 6) {
            sqLiteDatabase.execSQL(SQL_CREATE_INDEX_TRIGGER_TARGET)
            sqLiteDatabase.execSQL(SQL_CREATE_INDEX_FAVORITES_ADDED_AT)
        }
    }

    companion object {
        @Volatile
        private var instance: DatabaseHandler? = null

        @JvmStatic
        fun getInstance(context: Context): DatabaseHandler {
            return instance ?: synchronized(this) {
                instance ?: DatabaseHandler(context.applicationContext).also { instance = it }
            }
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

    val allFavorites: List<FavoriteItem>
        get() {
            val db = readableDatabase
            val results: MutableList<FavoriteItem> = ArrayList()
            db.query(
                FavoriteItem.TABLE_NAME,
                favoriteProjection,
                null,
                null,
                null,
                null,
                FavoriteItem.COLUMN_NAME_ADDED_AT + " DESC"
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    results.add(favoriteFromCursor(cursor))
                }
            }
            return results
        }

    fun getFavoritePathsForRemote(remoteName: String): Set<String> {
        val db = readableDatabase
        val paths = HashSet<String>()
        db.query(
            FavoriteItem.TABLE_NAME,
            arrayOf(FavoriteItem.COLUMN_NAME_PATH),
            FavoriteItem.COLUMN_NAME_REMOTE_NAME + " = ?",
            arrayOf(remoteName),
            null,
            null,
            null
        ).use { cursor ->
            while (cursor.moveToNext()) {
                paths.add(cursor.getString(0).orEmpty())
            }
        }
        return paths
    }

    fun getAllFavoriteKeys(): Set<Pair<String, String>> {
        val db = readableDatabase
        val keys = HashSet<Pair<String, String>>()
        db.query(
            FavoriteItem.TABLE_NAME,
            arrayOf(FavoriteItem.COLUMN_NAME_REMOTE_NAME, FavoriteItem.COLUMN_NAME_PATH),
            null,
            null,
            null,
            null,
            null
        ).use { cursor ->
            while (cursor.moveToNext()) {
                keys.add(cursor.getString(0).orEmpty() to cursor.getString(1).orEmpty())
            }
        }
        return keys
    }

    fun isFavorite(remoteName: String, rawPath: String): Boolean {
        val normalized = FavoriteItem.normalizePath(remoteName, rawPath)
        val db = readableDatabase
        db.query(
            FavoriteItem.TABLE_NAME,
            arrayOf(FavoriteItem.COLUMN_NAME_ID),
            FavoriteItem.COLUMN_NAME_REMOTE_NAME + " = ? AND " + FavoriteItem.COLUMN_NAME_PATH + " = ?",
            arrayOf(remoteName, normalized),
            null,
            null,
            null,
            "1"
        ).use { cursor ->
            return cursor.moveToFirst()
        }
    }

    fun upsertFavorite(item: FavoriteItem): FavoriteItem {
        val db = writableDatabase
        val normalized = item.copy(path = FavoriteItem.normalizePath(item.remoteName, item.path))
        val values = getFavoriteContentValues(normalized)
        val rowId = db.insertWithOnConflict(
            FavoriteItem.TABLE_NAME,
            null,
            values,
            SQLiteDatabase.CONFLICT_REPLACE
        )
        if (rowId != -1L) {
            normalized.id = rowId
        }
        return normalized
    }

    fun deleteFavorite(remoteName: String, rawPath: String): Int {
        val normalized = FavoriteItem.normalizePath(remoteName, rawPath)
        val db = writableDatabase
        return db.delete(
            FavoriteItem.TABLE_NAME,
            FavoriteItem.COLUMN_NAME_REMOTE_NAME + " = ? AND " + FavoriteItem.COLUMN_NAME_PATH + " = ?",
            arrayOf(remoteName, normalized)
        )
    }

    fun deleteFavoritesForRemote(remoteName: String): Int {
        val db = writableDatabase
        return db.delete(
            FavoriteItem.TABLE_NAME,
            FavoriteItem.COLUMN_NAME_REMOTE_NAME + " = ?",
            arrayOf(remoteName)
        )
    }

    fun deleteFavoritesByRemoteNamesNotIn(validRemoteNames: Set<String>): Int {
        val db = writableDatabase
        if (validRemoteNames.isEmpty()) {
            return db.delete(FavoriteItem.TABLE_NAME, null, null)
        }
        if (validRemoteNames.size <= 900) {
            val placeholders = validRemoteNames.joinToString(",") { "?" }
            return db.delete(
                FavoriteItem.TABLE_NAME,
                FavoriteItem.COLUMN_NAME_REMOTE_NAME + " NOT IN ($placeholders)",
                validRemoteNames.toTypedArray()
            )
        }
        var deleted = 0
        db.beginTransaction()
        try {
            val idsToDelete = ArrayList<Long>()
            db.query(
                FavoriteItem.TABLE_NAME,
                arrayOf(FavoriteItem.COLUMN_NAME_ID, FavoriteItem.COLUMN_NAME_REMOTE_NAME),
                null, null, null, null, null
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    val id = cursor.getLong(0)
                    val remoteName = cursor.getString(1)
                    if (remoteName !in validRemoteNames) {
                        idsToDelete.add(id)
                    }
                }
            }
            for (chunk in idsToDelete.chunked(900)) {
                val ph = chunk.joinToString(",") { "?" }
                deleted += db.delete(
                    FavoriteItem.TABLE_NAME,
                    FavoriteItem.COLUMN_NAME_ID + " IN ($ph)",
                    chunk.map { it.toString() }.toTypedArray()
                )
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        return deleted
    }

    fun toggleFavorite(item: FavoriteItem): Boolean {
        val db = writableDatabase
        val normalized = item.copy(path = FavoriteItem.normalizePath(item.remoteName, item.path))
        db.beginTransaction()
        return try {
            val exists = db.query(
                FavoriteItem.TABLE_NAME,
                arrayOf(FavoriteItem.COLUMN_NAME_ID),
                FavoriteItem.COLUMN_NAME_REMOTE_NAME + " = ? AND " + FavoriteItem.COLUMN_NAME_PATH + " = ?",
                arrayOf(normalized.remoteName, normalized.path),
                null,
                null,
                null,
                "1"
            ).use { it.moveToFirst() }
            val nowFavorited = if (exists) {
                db.delete(
                    FavoriteItem.TABLE_NAME,
                    FavoriteItem.COLUMN_NAME_REMOTE_NAME + " = ? AND " + FavoriteItem.COLUMN_NAME_PATH + " = ?",
                    arrayOf(normalized.remoteName, normalized.path)
                )
                false
            } else {
                db.insertWithOnConflict(
                    FavoriteItem.TABLE_NAME,
                    null,
                    getFavoriteContentValues(normalized),
                    SQLiteDatabase.CONFLICT_REPLACE
                )
                true
            }
            db.setTransactionSuccessful()
            nowFavorited
        } finally {
            db.endTransaction()
        }
    }

    fun hasPlaintextOrWalData(context: Context): Boolean {
        val walFile = java.io.File(context.getDatabasePath(DATABASE_NAME).path + "-wal")
        if (walFile.exists() && walFile.length() > 0L) return true
        val db = try {
            readableDatabase
        } catch (_: Exception) {
            return true
        }
        val tables = arrayOf(Task.TABLE_NAME, Trigger.TABLE_NAME, FavoriteItem.TABLE_NAME)
        for (table in tables) {
            try {
                db.query(table, arrayOf("1"), null, null, null, null, null, "1").use { c ->
                    if (c.moveToFirst()) return true
                }
            } catch (_: Exception) {
                return true
            }
        }
        return false
    }

    fun deleteFavoritesByPath(remoteName: String, rawPath: String, isDir: Boolean): Int {
        val normalized = FavoriteItem.normalizePath(remoteName, rawPath)
        val db = writableDatabase
        if (!isDir) {
            return db.delete(
                FavoriteItem.TABLE_NAME,
                FavoriteItem.COLUMN_NAME_REMOTE_NAME + " = ? AND " + FavoriteItem.COLUMN_NAME_PATH + " = ?",
                arrayOf(remoteName, normalized)
            )
        }
        if (normalized == "/" || normalized == "//$remoteName") {
            return deleteFavoritesForRemote(remoteName)
        }
        var deleted = 0
        db.beginTransaction()
        try {
            val matchingIds = ArrayList<String>()
            db.query(
                FavoriteItem.TABLE_NAME,
                arrayOf(FavoriteItem.COLUMN_NAME_ID, FavoriteItem.COLUMN_NAME_PATH),
                FavoriteItem.COLUMN_NAME_REMOTE_NAME + " = ?",
                arrayOf(remoteName),
                null,
                null,
                null
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    val rowPath = cursor.getString(1).orEmpty()
                    if (rowPath == normalized || RemoteFileActions.isDescendantPath(rowPath, normalized)) {
                        matchingIds.add(cursor.getLong(0).toString())
                    }
                }
            }
            for (id in matchingIds) {
                deleted += db.delete(
                    FavoriteItem.TABLE_NAME,
                    FavoriteItem.COLUMN_NAME_ID + " = ?",
                    arrayOf(id)
                )
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        return deleted
    }

    fun renameOrMoveFavorite(
        remoteName: String,
        oldRawPath: String,
        newRawPath: String,
        newName: String,
        isDir: Boolean
    ): Boolean {
        val oldNorm = FavoriteItem.normalizePath(remoteName, oldRawPath)
        val newNorm = FavoriteItem.normalizePath(remoteName, newRawPath)
        if (oldNorm == newNorm) return false
        val db = writableDatabase
        var changed = false
        db.beginTransaction()
        try {
            val rows = ArrayList<Pair<Long, String>>()
            db.query(
                FavoriteItem.TABLE_NAME,
                arrayOf(FavoriteItem.COLUMN_NAME_ID, FavoriteItem.COLUMN_NAME_PATH),
                FavoriteItem.COLUMN_NAME_REMOTE_NAME + " = ?",
                arrayOf(remoteName),
                null,
                null,
                null
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    rows.add(cursor.getLong(0) to cursor.getString(1).orEmpty())
                }
            }
            for ((rowId, rowPath) in rows) {
                if (rowPath == oldNorm) {
                    val values = ContentValues().apply {
                        put(FavoriteItem.COLUMN_NAME_PATH, newNorm)
                        put(FavoriteItem.COLUMN_NAME_NAME, newName)
                        if (!isDir) {
                            val updatedMime = ca.pkay.rcloneexplorer.Items.FileItem.getMimeType(null, newNorm)
                            if (updatedMime != null) {
                                put(FavoriteItem.COLUMN_NAME_MIME_TYPE, updatedMime)
                            }
                        }
                    }
                    db.updateWithOnConflict(
                        FavoriteItem.TABLE_NAME,
                        values,
                        FavoriteItem.COLUMN_NAME_ID + " = ?",
                        arrayOf(rowId.toString()),
                        SQLiteDatabase.CONFLICT_REPLACE
                    )
                    changed = true
                } else if (isDir) {
                    val remapped = RemoteFileActions.remapDescendantPath(rowPath, oldNorm, newNorm)
                    if (remapped != null) {
                        val values = ContentValues().apply {
                            put(FavoriteItem.COLUMN_NAME_PATH, remapped)
                        }
                        db.updateWithOnConflict(
                            FavoriteItem.TABLE_NAME,
                            values,
                            FavoriteItem.COLUMN_NAME_ID + " = ?",
                            arrayOf(rowId.toString()),
                            SQLiteDatabase.CONFLICT_REPLACE
                        )
                        changed = true
                    }
                }
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        return changed
    }

    fun clearAllFavorites(): Int {
        val db = writableDatabase
        return db.delete(FavoriteItem.TABLE_NAME, null, null)
    }

    private val favoriteProjection: Array<String>
        get() = arrayOf(
            FavoriteItem.COLUMN_NAME_ID,
            FavoriteItem.COLUMN_NAME_REMOTE_NAME,
            FavoriteItem.COLUMN_NAME_PATH,
            FavoriteItem.COLUMN_NAME_NAME,
            FavoriteItem.COLUMN_NAME_SIZE,
            FavoriteItem.COLUMN_NAME_MOD_TIME,
            FavoriteItem.COLUMN_NAME_MIME_TYPE,
            FavoriteItem.COLUMN_NAME_IS_DIR,
            FavoriteItem.COLUMN_NAME_START_AT_ROOT,
            FavoriteItem.COLUMN_NAME_ADDED_AT
        )

    private fun favoriteFromCursor(cursor: Cursor): FavoriteItem = FavoriteItem(
        id = cursor.getLong(0),
        remoteName = cursor.getString(1).orEmpty(),
        path = cursor.getString(2).orEmpty(),
        name = cursor.getString(3).orEmpty(),
        size = cursor.getLong(4),
        modTime = cursor.getLong(5),
        mimeType = if (cursor.isNull(6)) null else cursor.getString(6),
        isDir = cursor.getInt(7) == 1,
        startAtRoot = cursor.getInt(8) == 1,
        addedAt = cursor.getLong(9)
    )

    private fun getFavoriteContentValues(item: FavoriteItem): ContentValues = ContentValues().apply {
        put(FavoriteItem.COLUMN_NAME_REMOTE_NAME, item.remoteName)
        put(FavoriteItem.COLUMN_NAME_PATH, item.path)
        put(FavoriteItem.COLUMN_NAME_NAME, item.name)
        put(FavoriteItem.COLUMN_NAME_SIZE, item.size)
        put(FavoriteItem.COLUMN_NAME_MOD_TIME, item.modTime)
        if (item.mimeType != null) {
            put(FavoriteItem.COLUMN_NAME_MIME_TYPE, item.mimeType)
        } else {
            putNull(FavoriteItem.COLUMN_NAME_MIME_TYPE)
        }
        put(FavoriteItem.COLUMN_NAME_IS_DIR, if (item.isDir) 1 else 0)
        put(FavoriteItem.COLUMN_NAME_START_AT_ROOT, if (item.startAtRoot) 1 else 0)
        put(FavoriteItem.COLUMN_NAME_ADDED_AT, item.addedAt)
    }

    private fun getFavoriteContentValuesWithId(item: FavoriteItem): ContentValues {
        val values = getFavoriteContentValues(item)
        values.put(FavoriteItem.COLUMN_NAME_ID, item.id)
        return values
    }

    fun deleteEveryting() {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete(Trigger.TABLE_NAME, null, null)
            db.delete(Task.TABLE_NAME, null, null)
            db.delete(FavoriteItem.TABLE_NAME, null, null)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun replaceAllInTransaction(
        tasks: List<Task>,
        triggers: List<Trigger>,
        favorites: List<FavoriteItem> = emptyList()
    ) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete(Trigger.TABLE_NAME, null, null)
            db.delete(Task.TABLE_NAME, null, null)
            db.delete(FavoriteItem.TABLE_NAME, null, null)
            // Insert explicit-ID rows before auto-ID rows so auto-assigned rowids never collide
            // with CONFLICT_REPLACE on later explicit IDs.
            for (task in tasks.filter { it.id > 0L }) {
                db.insertWithOnConflict(
                    Task.TABLE_NAME,
                    null,
                    getTaskContentValuesWithID(task),
                    SQLiteDatabase.CONFLICT_REPLACE
                )
            }
            for (task in tasks.filter { it.id <= 0L }) {
                db.insert(Task.TABLE_NAME, null, getTaskContentValues(task))
            }
            for (trigger in triggers.filter { it.id > 0L }) {
                db.insertWithOnConflict(
                    Trigger.TABLE_NAME,
                    null,
                    getTriggerContentValuesWithID(trigger),
                    SQLiteDatabase.CONFLICT_REPLACE
                )
            }
            for (trigger in triggers.filter { it.id <= 0L }) {
                db.insert(Trigger.TABLE_NAME, null, getTriggerContentValues(trigger))
            }
            val normalizedFavorites = favorites.map { it.copy(path = FavoriteItem.normalizePath(it.remoteName, it.path)) }
            for (fav in normalizedFavorites.filter { it.id > 0L }) {
                db.insertWithOnConflict(
                    FavoriteItem.TABLE_NAME,
                    null,
                    getFavoriteContentValuesWithId(fav),
                    SQLiteDatabase.CONFLICT_REPLACE
                )
            }
            for (fav in normalizedFavorites.filter { it.id <= 0L }) {
                db.insertWithOnConflict(
                    FavoriteItem.TABLE_NAME,
                    null,
                    getFavoriteContentValues(fav),
                    SQLiteDatabase.CONFLICT_REPLACE
                )
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun purgePlaintextFromDisk(): Boolean {
        val db = try {
            writableDatabase
        } catch (e: Exception) {
            android.util.Log.w("DatabaseHandler", "Could not open DB to purge plaintext", e)
            return false
        }
        var vacuumSucceeded = true
        try {
            db.execSQL("VACUUM")
        } catch (e: Exception) {
            vacuumSucceeded = false
            android.util.Log.w("DatabaseHandler", "VACUUM failed during purge", e)
        }
        // Run TRUNCATE checkpoint AFTER VACUUM so rebuilt WAL pages are wiped too.
        for (attempt in 0 until 6) {
            var busy = 0
            try {
                db.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { cursor ->
                    if (cursor.moveToFirst()) {
                        busy = cursor.getInt(0)
                    }
                }
            } catch (e: Exception) {
                android.util.Log.w("DatabaseHandler", "WAL checkpoint failed during purge", e)
                return false
            }
            if (busy == 0) {
                return vacuumSucceeded
            }
            if (attempt < 5) {
                try {
                    Thread.sleep(50L * (attempt + 1))
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    return false
                }
            } else {
                android.util.Log.w("DatabaseHandler", "WAL checkpoint remained busy after retries")
            }
        }
        return false
    }

    private fun getBoolean(cursor: Cursor, cursorid: Int): Boolean {
        return when(cursor.getInt(cursorid)){
            0 -> false
            1 -> true
            else -> false
        }
    }
}