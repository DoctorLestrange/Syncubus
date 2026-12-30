package ca.pkay.rcloneexplorer.Activities

import android.content.Intent
import android.os.Bundle
import android.util.Log
import android.view.View
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.Toolbar
import androidx.fragment.app.Fragment
import ca.pkay.rcloneexplorer.BuildConfig
import ca.pkay.rcloneexplorer.Database.DatabaseHandler
import ca.pkay.rcloneexplorer.FilePicker
import ca.pkay.rcloneexplorer.Fragments.FolderSelectorCallback
import ca.pkay.rcloneexplorer.Fragments.RemoteFolderPickerFragment
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.Items.SyncDirectionObject
import ca.pkay.rcloneexplorer.Items.Task
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.security.VaultManager
import ca.pkay.rcloneexplorer.util.ThemeEngine
import com.google.android.material.floatingactionbutton.FloatingActionButton
import es.dmoral.toasty.Toasty
import java.io.UnsupportedEncodingException
import java.net.URLDecoder
import java.util.concurrent.Executors

class TaskActivity : AppCompatActivity(), FolderSelectorCallback {


    private lateinit var rcloneInstance: Rclone
    private lateinit var dbHandler: DatabaseHandler
    private val ioExecutor = Executors.newSingleThreadExecutor()
    private var cachedRemotes: List<RemoteItem> = emptyList()
    private var cachedRemoteNames: Array<String> = emptyArray()
    private var isSaving = false
    private var dataLoaded = false

    private lateinit var syncDescription: TextView
    private lateinit var remotePath: EditText
    private lateinit var localPath: EditText
    private lateinit var remoteDropdown: Spinner
    private lateinit var syncDirection: Spinner
    private lateinit var fab: FloatingActionButton

    private lateinit var switchWifi: Switch
    private lateinit var switchMD5sum: Switch


    private var existingTask: Task? = null
    private var remotePathHolder = ""
    private var lastSelectedRemotePos = -1
    private var isRestoringState = false


    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        when (requestCode) {
            REQUEST_CODE_FP_LOCAL -> {
                if (resultCode == RESULT_OK && data != null) {
                    localPath.setText(data.getStringExtra(FilePicker.FILE_PICKER_RESULT))
                }
                localPath.clearFocus()
            }
            REQUEST_CODE_FP_REMOTE -> if (data != null) {
                var path = data.data.toString()
                try {
                    path = URLDecoder.decode(path, "UTF-8")
                } catch (e: UnsupportedEncodingException) {
                }

                ca.pkay.rcloneexplorer.util.FLog.d("TaskActivity provider", "received VCP path")
                val provider = "content://${BuildConfig.VCP_AUTHORITY}/tree/rclone/remotes/"
                if (path.startsWith(provider)) {
                    val parts = path.substring(provider.length).split(":", limit = 2)
                    if (parts.size >= 2) {
                        remotePathHolder = parts[1]
                        remotePath.setText(parts[1])
                        val index = remoteItems.indexOf(parts[0])
                        if (index >= 0) {
                            lastSelectedRemotePos = index
                            remoteDropdown.setSelection(index)
                        }
                    } else {
                        Toasty.error(this, "Invalid Syncubus remote path.").show()
                    }
                } else {
                    Toasty.error(this, "This remote is not a Syncubus remote.").show()
                }
            }
        }
        fab.visibility = View.VISIBLE
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        val themeConfig = ThemeEngine.applyThemeOverlays(this)
        super.onCreate(savedInstanceState)
        ThemeEngine.applySystemBars(this, themeConfig)
        if (VaultManager.isLocked(this)) {
            startActivity(Intent(this, VaultUnlockActivity::class.java))
            finish()
            return
        }
        setContentView(R.layout.activity_task)
        val toolbar = findViewById<Toolbar>(R.id.toolbar)
        setSupportActionBar(toolbar)
        val actionBar = supportActionBar
        actionBar?.setDisplayHomeAsUpEnabled(true)

        remotePath = findViewById(R.id.task_remote_path_textfield)
        localPath = findViewById(R.id.task_local_path_textfield)
        remoteDropdown = findViewById(R.id.task_remote_spinner)
        syncDirection = findViewById(R.id.task_direction_spinner)
        syncDescription = findViewById(R.id.descriptionSyncDirection)
        fab = findViewById(R.id.saveButton)
        switchWifi = findViewById(R.id.task_wifionly)
        switchMD5sum = findViewById(R.id.task_md5sum)

        rcloneInstance = Rclone(this)
        dbHandler = DatabaseHandler.getInstance(applicationContext)
        val taskId = intent.extras?.getLong(ID_EXTRA) ?: 0L
        val saveFab = findViewById<FloatingActionButton>(R.id.saveButton)
        saveFab.isEnabled = false
        saveFab.setOnClickListener {
            if (!dataLoaded || isSaving) return@setOnClickListener
            if (existingTask == null) {
                saveTask()
            } else {
                persistTaskChanges()
            }
        }

        isRestoringState = savedInstanceState != null
        supportFragmentManager.setFragmentResultListener(
            RemoteFolderPickerFragment.REQUEST_KEY_PICK_FOLDER,
            this
        ) { _, bundle ->
            bundle.getString(RemoteFolderPickerFragment.RESULT_PATH)?.let { picked ->
                selectFolder(picked)
            }
        }
        supportFragmentManager.addOnBackStackChangedListener {
            val pickerOpen = supportFragmentManager.findFragmentByTag("FILE_EXPLORER_FRAGMENT_TAG") != null
            saveFab.visibility = if (pickerOpen) View.GONE else View.VISIBLE
        }
        if (supportFragmentManager.findFragmentByTag("FILE_EXPLORER_FRAGMENT_TAG") != null) {
            saveFab.visibility = View.GONE
        }

        prepareSyncDirectionDropdown()
        prepareLocal()
        prepareRemote(savedInstanceState)
        localPath.isEnabled = false
        remotePath.isEnabled = false

        val isFreshCreate = savedInstanceState == null
        ioExecutor.execute {
            val loadedTask = if (taskId != 0L) dbHandler.getTask(taskId) else null
            val loadedRemotes = rcloneInstance.getRemotes()
            val names = Array(loadedRemotes.size) { loadedRemotes[it].name }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (taskId != 0L && loadedTask == null) {
                    Toasty.error(
                        this,
                        this.resources.getString(R.string.taskactivity_task_not_found)
                    ).show()
                    finish()
                    return@runOnUiThread
                }
                existingTask = loadedTask
                cachedRemotes = loadedRemotes
                cachedRemoteNames = names
                dataLoaded = true
                localPath.isEnabled = true
                remotePath.isEnabled = true
                if (isFreshCreate) {
                    findViewById<TextView>(R.id.task_title_textfield).text = loadedTask?.title
                    switchWifi.isChecked = loadedTask?.wifionly ?: false
                    switchMD5sum.isChecked = loadedTask?.md5sum ?: false
                    if (loadedTask != null) {
                        localPath.setText(loadedTask.localPath)
                        syncDirection.setSelection((loadedTask.direction - 1).coerceAtLeast(0))
                    }
                }
                bindRemoteDropdown(savedInstanceState)
                saveFab.isEnabled = true
            }
        }

    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(SAVED_REMOTE_PATH_HOLDER, remotePathHolder)
        outState.putInt(SAVED_REMOTE_SPINNER_POS, remoteDropdown.selectedItemPosition)
    }

    override fun onDestroy() {
        ioExecutor.shutdown()
        super.onDestroy()
    }

    private val remoteItems: Array<String>
        get() = cachedRemoteNames


    override fun onSupportNavigateUp(): Boolean {
        finish()
        return true
    }

    private fun persistTaskChanges() {
        val current = existingTask ?: return
        val updatedTask = getTaskValues(current.id) ?: return
        isSaving = true
        fab.isEnabled = false
        val appCtx = applicationContext
        ioExecutor.execute {
            dbHandler.updateTask(updatedTask)
            VaultManager.syncTasksToVault(appCtx)
            runOnUiThread {
                if (!isFinishing && !isDestroyed) {
                    finish()
                }
            }
        }
    }

    private fun saveTask() {
        val newTask = getTaskValues(0) ?: return
        isSaving = true
        fab.isEnabled = false
        val appCtx = applicationContext
        ioExecutor.execute {
            dbHandler.createTask(newTask)
            VaultManager.syncTasksToVault(appCtx)
            runOnUiThread {
                if (!isFinishing && !isDestroyed) {
                    finish()
                }
            }
        }
    }

    private fun getTaskValues(id: Long): Task? {
        val selectedRemote = remoteDropdown.selectedItem?.toString()
        if (selectedRemote.isNullOrEmpty()) {
            Toasty.error(this, getString(R.string.remote_not_found)).show()
            return null
        }
        val taskToPopulate = Task(id)
        taskToPopulate.title = findViewById<EditText>(R.id.task_title_textfield).text.toString()
        taskToPopulate.remoteId = selectedRemote
        val direction = syncDirection.selectedItemPosition + 1
        for (ri in cachedRemotes) {
            if (ri.name == taskToPopulate.remoteId) {
                taskToPopulate.remoteType = ri.type
                break
            }
        }
        taskToPopulate.remotePath = remotePath.text.toString()
        taskToPopulate.localPath = localPath.text.toString()
        taskToPopulate.direction = direction

        taskToPopulate.wifionly = switchWifi.isChecked
        taskToPopulate.md5sum = switchMD5sum.isChecked

        // Verify if data is completed
        if (localPath.text.toString() == "") {
            Toasty.error(
                this.applicationContext,
                getString(R.string.task_data_validation_error_no_local_path),
                Toast.LENGTH_SHORT,
                true
            ).show()
            return null
        }
        if (remotePath.text.toString() == "") {
            Toasty.error(
                this.applicationContext,
                getString(R.string.task_data_validation_error_no_remote_path),
                Toast.LENGTH_SHORT,
                true
            ).show()
            return null
        }
        return taskToPopulate
    }

    private fun startRemotePicker(remote: RemoteItem, initialPath: String) {
        val fragment: Fragment = RemoteFolderPickerFragment.newInstance(remote, this, initialPath)
        val transaction = supportFragmentManager.beginTransaction()
        transaction.replace(R.id.create_task_layout, fragment, "FILE_EXPLORER_FRAGMENT_TAG")
        transaction.addToBackStack("FILE_EXPLORER_FRAGMENT_TAG")
        transaction.commit()
        fab.visibility = View.GONE
    }

    override fun selectFolder(path: String) {
        remotePathHolder = path
        remotePath.setText(remotePathHolder)
        fab.visibility = View.VISIBLE
    }

    private fun prepareLocal() {
        existingTask.let {
            localPath.setText(it?.localPath ?: "")
        }
        localPath.onFocusChangeListener =
            View.OnFocusChangeListener { v: View?, hasFocus: Boolean ->
                if (hasFocus) {
                    val intent = Intent(this.applicationContext, FilePicker::class.java)
                    intent.putExtra(FilePicker.FILE_PICKER_PICK_DESTINATION_TYPE, true)
                    startActivityForResult(intent, REQUEST_CODE_FP_LOCAL)
                }
            }
    }
    private fun prepareRemote(savedInstanceState: Bundle?) {
        remotePathHolder = savedInstanceState?.getString(SAVED_REMOTE_PATH_HOLDER).orEmpty()

        remoteDropdown.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parentView: AdapterView<*>?, selectedItemView: View?, position: Int, id: Long) {
                if (isRestoringState && position == lastSelectedRemotePos) {
                    isRestoringState = false
                    if (remotePathHolder.isNotEmpty() && remotePath.text.isEmpty()) {
                        remotePath.setText(remotePathHolder)
                    }
                    return
                }
                isRestoringState = false
                if (lastSelectedRemotePos == -1 || position != lastSelectedRemotePos) {
                    val userChanged = lastSelectedRemotePos != -1
                    lastSelectedRemotePos = position
                    val remotename = remoteDropdown.selectedItem?.toString() ?: return
                    if (userChanged && existingTask?.remoteId != remotename) {
                        remotePathHolder = ""
                        remotePath.setText("")
                    } else if (existingTask?.remoteId == remotename && remotePathHolder.isNotEmpty()) {
                        remotePath.setText(remotePathHolder)
                    } else if (userChanged) {
                        remotePathHolder = ""
                        remotePath.setText("")
                    }
                }
            }

            override fun onNothingSelected(parentView: AdapterView<*>?) {}
        }

        // Todo: This will break if the remote changed, but the path did not.
        //       Catch this issue by forcing the path to be emtpy
        remotePath.onFocusChangeListener = View.OnFocusChangeListener { _, hasFocus ->
            if (!hasFocus) {
                return@OnFocusChangeListener
            }
            val selectedName = remoteDropdown.selectedItem?.toString()
            val remoteItem = selectedName?.let { name -> cachedRemotes.firstOrNull { it.name == name } }
            if (remoteItem != null) {
                startRemotePicker(remoteItem, "//${remoteItem.name}")
            } else {
                Toasty.error(this, getString(R.string.remote_not_found)).show()
            }
            remotePath.clearFocus()
        }
    }

    private fun bindRemoteDropdown(savedInstanceState: Bundle?) {
        val savedPath = savedInstanceState?.getString(SAVED_REMOTE_PATH_HOLDER)
        remotePathHolder = if (!savedPath.isNullOrEmpty()) {
            savedPath
        } else {
            existingTask?.remotePath.orEmpty()
        }
        remoteDropdown.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, cachedRemoteNames)

        val savedPos = savedInstanceState?.getInt(SAVED_REMOTE_SPINNER_POS, -1) ?: -1
        if (savedPos in cachedRemoteNames.indices) {
            lastSelectedRemotePos = savedPos
            remoteDropdown.setSelection(savedPos)
        } else if (existingTask != null) {
            val idx = cachedRemoteNames.indexOf(existingTask?.remoteId)
            if (idx >= 0) {
                lastSelectedRemotePos = idx
                remoteDropdown.setSelection(idx)
            }
        }
        if (remotePathHolder.isNotEmpty() && remotePath.text.isEmpty()) {
            remotePath.setText(remotePathHolder)
        }
    }

    private fun prepareSyncDirectionDropdown() {
        val options = SyncDirectionObject.getOptionsArray(this)
        val directionAdapter =
            ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, options)
        syncDirection.adapter = directionAdapter
        syncDirection.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(
                parentView: AdapterView<*>?,
                selectedItemView: View?,
                position: Int,
                id: Long
            ) {
                updateSpinnerDescription(position + 1)
            }

            override fun onNothingSelected(adapterView: AdapterView<*>?) {}
        }
        syncDirection.setSelection(((existingTask?.direction?.minus(1)) ?: 0).coerceAtLeast(0))
    }

    private fun updateSpinnerDescription(value: Int) {
        var text = getString(R.string.description_sync_direction_sync_toremote)
        when (value) {
            SyncDirectionObject.SYNC_LOCAL_TO_REMOTE -> text =
                getString(R.string.description_sync_direction_sync_toremote)
            SyncDirectionObject.SYNC_REMOTE_TO_LOCAL -> text =
                getString(R.string.description_sync_direction_sync_tolocal)
            SyncDirectionObject.COPY_LOCAL_TO_REMOTE -> text =
                getString(R.string.description_sync_direction_copy_toremote)
            SyncDirectionObject.COPY_REMOTE_TO_LOCAL -> text =
                getString(R.string.description_sync_direction_copy_tolocal)
            SyncDirectionObject.SYNC_BIDIRECTIONAL -> text =
                getString(R.string.description_sync_direction_sync_bidirectional)
        }
        syncDescription.text = text
    }

    companion object {
        const val ID_EXTRA = "TASK_EDIT_ID"
        const val REQUEST_CODE_FP_LOCAL = 500
        const val REQUEST_CODE_FP_REMOTE = 444
        private const val SAVED_REMOTE_PATH_HOLDER = "saved_remote_path_holder"
        private const val SAVED_REMOTE_SPINNER_POS = "saved_remote_spinner_pos"
    }
}