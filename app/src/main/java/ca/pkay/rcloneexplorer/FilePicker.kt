package ca.pkay.rcloneexplorer

import android.content.Intent
import android.os.Bundle
import android.os.Environment
import android.text.TextUtils
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.ActionBar
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.Toolbar
import androidx.preference.PreferenceManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import ca.pkay.rcloneexplorer.Dialogs.InputDialog
import ca.pkay.rcloneexplorer.Dialogs.SortDialog
import ca.pkay.rcloneexplorer.RecyclerViewAdapters.FilePickerAdapter
import ca.pkay.rcloneexplorer.util.FLog
import ca.pkay.rcloneexplorer.util.ThemeEngine
import com.google.android.material.floatingactionbutton.FloatingActionButton
import de.felixnuesse.ui.BreadcrumbView
import es.dmoral.toasty.Toasty
import java.io.File
import java.io.IOException
import java.util.Collections
import java.util.regex.Pattern

class FilePicker :
    AppCompatActivity(),
    FilePickerAdapter.OnClickListener,
    InputDialog.OnPositive,
    BreadcrumbView.OnClickListener,
    SortDialog.OnClickListener {

    private lateinit var filePickerAdapter: FilePickerAdapter
    private var actionBar: ActionBar? = null
    private lateinit var availableStorage: ArrayList<String>
    private var root: File? = null
    private lateinit var current: File
    private var fileList: ArrayList<File> = ArrayList()
    private var sortOrder: Int = SortDialog.ALPHA_ASCENDING
    private lateinit var fab: FloatingActionButton
    private var destinationPickerType: Boolean = false
    private lateinit var breadcrumbView: BreadcrumbView

    override fun onCreate(savedInstanceState: Bundle?) {
        val themeConfig = ThemeEngine.applyThemeOverlays(this)
        super.onCreate(savedInstanceState)
        if (ca.pkay.rcloneexplorer.security.VaultManager.isLocked(this)) {
            startActivity(Intent(this, ca.pkay.rcloneexplorer.Activities.VaultUnlockActivity::class.java))
            finish()
            return
        }
        ThemeEngine.applySystemBars(this, themeConfig)
        setContentView(R.layout.activity_file_picker)
        val toolbar = findViewById<Toolbar>(R.id.toolbar)
        setSupportActionBar(toolbar)
        actionBar = supportActionBar?.apply {
            setDisplayHomeAsUpEnabled(true)
            setDisplayShowHomeEnabled(true)
            setTitle(R.string.file_picker_root_title)
        }

        val sharedPreferences = PreferenceManager.getDefaultSharedPreferences(this)
        sortOrder = sharedPreferences.getInt(SHARED_PREFS_SORT_ORDER, SortDialog.ALPHA_ASCENDING)

        if (savedInstanceState != null) {
            destinationPickerType = savedInstanceState.getBoolean(SAVED_DESTINATION_PICKER_TYPE)
            availableStorage = getStorageDirectories()
            if (availableStorage.isEmpty()) {
                availableStorage.add(filesDir.absolutePath)
            }
            val path = savedInstanceState.getString(SAVED_PATH)
            if (path == null) {
                val defaultRoot = File(availableStorage[0])
                root = defaultRoot
                current = defaultRoot
            } else {
                current = File(path)
                for (s in availableStorage) {
                    if (path.startsWith(s) || path == s) {
                        root = File(s)
                        break
                    }
                }
                if (root == null) {
                    root = File(availableStorage[0])
                }
                actionBar?.title = current.name
            }
        } else {
            destinationPickerType = intent.getBooleanExtra(FILE_PICKER_PICK_DESTINATION_TYPE, false)
            availableStorage = getStorageDirectories()
            if (availableStorage.isEmpty()) {
                availableStorage.add(filesDir.absolutePath)
            }
            val defaultRoot = File(availableStorage[0])
            root = defaultRoot
            current = defaultRoot
        }

        current.listFiles()?.let { fileList.addAll(it) }
        sortDirectory()

        val recyclerView = findViewById<RecyclerView>(R.id.file_picker_list)
        recyclerView.setHasFixedSize(true)
        recyclerView.layoutManager = LinearLayoutManager(this)
        filePickerAdapter = FilePickerAdapter(this, fileList, destinationPickerType, findViewById(R.id.empty_folder_view))
        recyclerView.adapter = filePickerAdapter

        fab = findViewById(R.id.fab_activity_file_picker)
        if (!destinationPickerType) {
            fab.visibility = View.INVISIBLE
        }
        fab.setOnClickListener { fabClicked() }

        breadcrumbView = findViewById(R.id.breadcrumb_view)
        breadcrumbView.setOnClickListener(this)
        breadcrumbView.visibility = View.VISIBLE
        buildCrumbsFromCurrent()

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                navigateUpOrFinish(this)
            }
        })
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(SAVED_PATH, current.path)
        outState.putBoolean(SAVED_DESTINATION_PICKER_TYPE, destinationPickerType)
        if (filePickerAdapter.isDataSelected) {
            val savedSelectedPaths = ArrayList<String>()
            for (file in filePickerAdapter.getSelectedFiles()) {
                savedSelectedPaths.add(file.absolutePath)
            }
            outState.putStringArrayList(SAVED_SELECTED_ITEMS, savedSelectedPaths)
        }
    }

    override fun onRestoreInstanceState(savedInstanceState: Bundle) {
        super.onRestoreInstanceState(savedInstanceState)
        val savedSelectedFilePaths = savedInstanceState.getStringArrayList(SAVED_SELECTED_ITEMS)
        if (!savedSelectedFilePaths.isNullOrEmpty()) {
            val selectedFiles = savedSelectedFilePaths.mapTo(ArrayList()) { File(it) }
            filePickerAdapter.setSelectedFiles(selectedFiles)
            buildCrumbsFromCurrent()
        }
    }

    private fun fabClicked() {
        when {
            destinationPickerType -> setResultData()
            filePickerAdapter.isDataSelected -> setResultData(filePickerAdapter.getSelectedFiles())
            else -> {
                Toasty.info(this, getString(R.string.nothing_selected), Toast.LENGTH_SHORT, true).show()
                finish()
            }
        }
    }

    private fun setResultData(result: ArrayList<File>) {
        val paths = ArrayList<String>(result.size)
        for (file in result) {
            paths.add(file.path)
        }
        val intent = Intent().apply { putStringArrayListExtra(FILE_PICKER_RESULT, paths) }
        setResult(RESULT_OK, intent)
        finish()
    }

    private fun setResultData() {
        val intent = Intent().apply { putExtra(FILE_PICKER_RESULT, current.path) }
        setResult(RESULT_OK, intent)
        finish()
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.file_picker_menu, menu)
        if (destinationPickerType) {
            menu.removeItem(R.id.action_select_all)
        } else {
            menu.removeItem(R.id.action_new_folder)
        }
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean = when (item.itemId) {
        R.id.action_select_all -> {
            filePickerAdapter.toggleSelectAll()
            true
        }
        R.id.action_sort -> {
            showSortMenu()
            true
        }
        R.id.action_new_folder -> {
            newFolderDialog()
            true
        }
        R.id.action_storage -> {
            showStorageMenu()
            true
        }
        else -> super.onOptionsItemSelected(item)
    }

    override fun onSupportNavigateUp(): Boolean {
        onBackPressedDispatcher.onBackPressed()
        return true
    }

    private fun navigateUpOrFinish(callback: OnBackPressedCallback) {
        val parent = current.parentFile
        if (root == null || current == root || parent == null) {
            callback.isEnabled = false
            if (filePickerAdapter.isDataSelected) {
                setResultData(filePickerAdapter.getSelectedFiles())
            } else {
                finish()
            }
        } else {
            current = parent
            if (current == root) {
                actionBar?.setTitle(R.string.file_picker_root_title)
            } else {
                actionBar?.title = current.name
            }
            fileList.clear()
            current.listFiles()?.let { fileList.addAll(it) }
            sortDirectory()
            filePickerAdapter.setNewData(fileList)
            if (destinationPickerType) {
                fab.show()
            }
            breadcrumbView.removeLastCrumb()
        }
    }

    override fun onDirectoryClicked(file: File) {
        actionBar?.title = file.name
        current = file
        fileList.clear()
        file.listFiles()?.let { fileList.addAll(it) }
        sortDirectory()
        filePickerAdapter.setNewData(fileList)
        if (destinationPickerType) {
            fab.show()
        }
        buildCrumbsFromCurrent()
    }

    override fun onFileClicked(file: File) {
        setResultData(arrayListOf(file))
    }

    override fun onSelectionChanged(isSelected: Boolean) {
        if (isSelected && fab.visibility == View.INVISIBLE) {
            fab.visibility = View.VISIBLE
            fab.show()
        } else if (!isSelected && fab.visibility == View.VISIBLE) {
            fab.hide()
            fab.visibility = View.INVISIBLE
        }
    }

    private fun newFolderDialog() {
        InputDialog()
            .setTitle(R.string.create_new_folder)
            .setMessage(R.string.type_new_folder_name)
            .setNegativeButton(R.string.cancel)
            .setPositiveButton(R.string.okay_confirmation)
            .setHint(R.string.hint_new_folder)
            .show(supportFragmentManager, "input dialog")
    }

    override fun onPositive(tag: String?, input: String) {
        val trimmed = input.trim()
        if (!ca.pkay.rcloneexplorer.security.SecurityUtils.isSafeSingleName(trimmed)) {
            Toasty.error(this, getString(R.string.error_invalid_name), Toast.LENGTH_SHORT, true).show()
            return
        }
        val newDir = File(current, trimmed)
        if (!ca.pkay.rcloneexplorer.security.SecurityUtils.isPathInside(newDir, current)) {
            Toasty.error(this, getString(R.string.error_invalid_name), Toast.LENGTH_SHORT, true).show()
            return
        }
        if (newDir.mkdir()) {
            fileList.clear()
            current.listFiles()?.let { fileList.addAll(it) }
            sortDirectory()
            filePickerAdapter.setNewData(fileList)
        } else {
            Toasty.error(this, getString(R.string.error_mkdir), Toast.LENGTH_SHORT, true).show()
        }
    }

    private fun showStorageMenu() {
        val builder = AlertDialog.Builder(this)
        builder.setTitle(R.string.select_storage)

        val userSelected = IntArray(1)
        var selected = root?.let { availableStorage.indexOf(it.absolutePath) } ?: 0
        if (selected < 0) selected = 0
        userSelected[0] = selected
        val options = availableStorage.toTypedArray<CharSequence>()
        builder.setSingleChoiceItems(options, selected) { _, which -> userSelected[0] = which }
        builder.setNegativeButton(R.string.cancel, null)
        builder.setPositiveButton(R.string.select) { _, _ ->
            if (userSelected[0] !in availableStorage.indices) return@setPositiveButton
            try {
                switchStorage(userSelected[0])
            } catch (e: IOException) {
                FLog.e(TAG, "Path not accessible", e)
            }
        }
        builder.show()
    }

    @Throws(IOException::class)
    private fun switchStorage(which: Int) {
        val newStorage = File(availableStorage[which])
        if (!newStorage.canRead()) {
            throw IOException("Location not accessible")
        }
        root = newStorage
        current = newStorage
        fileList = ArrayList()
        current.listFiles()?.let { fileList.addAll(it) }
        sortDirectory()
        filePickerAdapter.setNewData(fileList)
        supportActionBar?.setTitle(R.string.file_picker_root_title)
        breadcrumbView.clearCrumbs()
        buildCrumbsFromCurrent()
    }

    private fun showSortMenu() {
        SortDialog()
            .setTitle(R.string.sort)
            .setNegativeButton(R.string.cancel)
            .setPositiveButton(R.string.ok)
            .setSortOrder(sortOrder)
            .show(supportFragmentManager, "sort dialog")
    }

    override fun onPositiveButtonClick(sortById: Int, sortOrderId: Int) {
        sortSelected(sortById, sortOrderId)
    }

    private fun sortDirectory() {
        when (sortOrder) {
            SortDialog.MOD_TIME_DESCENDING -> {
                Collections.sort(fileList, FileComparators.SortFileModTimeDescending())
                sortOrder = SortDialog.MOD_TIME_DESCENDING
            }
            SortDialog.MOD_TIME_ASCENDING -> {
                Collections.sort(fileList, FileComparators.SortFileModTimeAscending())
                sortOrder = SortDialog.MOD_TIME_ASCENDING
            }
            SortDialog.SIZE_DESCENDING -> {
                Collections.sort(fileList, FileComparators.SortFileSizeDescending())
                sortOrder = SortDialog.SIZE_DESCENDING
            }
            SortDialog.SIZE_ASCENDING -> {
                Collections.sort(fileList, FileComparators.SortFileSizeAscending())
                sortOrder = SortDialog.SIZE_ASCENDING
            }
            SortDialog.ALPHA_ASCENDING -> {
                Collections.sort(fileList, FileComparators.SortFileAlphaAscending())
                sortOrder = SortDialog.ALPHA_ASCENDING
            }
            else -> {
                Collections.sort(fileList, FileComparators.SortFileAlphaDescending())
                sortOrder = SortDialog.ALPHA_DESCENDING
            }
        }
    }

    private fun sortSelected(sortById: Int, sortOrderId: Int) {
        when (sortById) {
            R.id.radio_sort_name -> {
                if (sortOrderId == R.id.radio_sort_ascending) {
                    Collections.sort(fileList, FileComparators.SortFileAlphaAscending())
                    sortOrder = SortDialog.ALPHA_ASCENDING
                } else {
                    Collections.sort(fileList, FileComparators.SortFileAlphaDescending())
                    sortOrder = SortDialog.ALPHA_DESCENDING
                }
            }
            R.id.radio_sort_date -> {
                if (sortOrderId == R.id.radio_sort_ascending) {
                    Collections.sort(fileList, FileComparators.SortFileModTimeAscending())
                    sortOrder = SortDialog.MOD_TIME_ASCENDING
                } else {
                    Collections.sort(fileList, FileComparators.SortFileModTimeDescending())
                    sortOrder = SortDialog.MOD_TIME_DESCENDING
                }
            }
            R.id.radio_sort_size -> {
                if (sortOrderId == R.id.radio_sort_ascending) {
                    Collections.sort(fileList, FileComparators.SortFileSizeAscending())
                    sortOrder = SortDialog.SIZE_ASCENDING
                } else {
                    Collections.sort(fileList, FileComparators.SortFileSizeDescending())
                    sortOrder = SortDialog.SIZE_DESCENDING
                }
            }
        }
        filePickerAdapter.updateData(fileList)
        if (sortOrder > 0) {
            PreferenceManager.getDefaultSharedPreferences(this)
                .edit()
                .putInt(SHARED_PREFS_SORT_ORDER, sortOrder)
                .apply()
        }
    }

    @Suppress("DEPRECATION")
    private fun getStorageDirectories(): ArrayList<String> {
        val storageDirectories = ArrayList<String>()
        val rawExternalStorage = System.getenv("EXTERNAL_STORAGE")
        val rawSecondaryStoragesStr = System.getenv("SECONDARY_STORAGE")
        val rawEmulatedStorageTarget = System.getenv("EMULATED_STORAGE_TARGET")
        if (TextUtils.isEmpty(rawEmulatedStorageTarget)) {
            if (TextUtils.isEmpty(rawExternalStorage)) {
                if (File("/storage/sdcard0").exists()) {
                    storageDirectories.add("/storage/sdcard0")
                } else {
                    storageDirectories.add(Environment.getExternalStorageDirectory().absolutePath)
                }
            } else {
                storageDirectories.add(canonicalizePath(rawExternalStorage!!))
            }
        } else {
            val path = Environment.getExternalStorageDirectory().absolutePath
            val folders = Pattern.compile("/").split(path)
            val lastFolder = folders[folders.size - 1]
            val rawUserId = if (lastFolder.toIntOrNull() != null) lastFolder else ""
            if (TextUtils.isEmpty(rawUserId)) {
                storageDirectories.add(rawEmulatedStorageTarget!!)
            } else {
                storageDirectories.add(rawEmulatedStorageTarget + File.separator + rawUserId)
            }
        }

        if (destinationPickerType && storageDirectories.isNotEmpty()) {
            val internalStorage = storageDirectories[0]
            for (f in externalMediaDirs) {
                if (f != null && !f.absolutePath.startsWith(internalStorage) && !storageDirectories.contains(f.absolutePath)) {
                    storageDirectories.add(f.absolutePath)
                }
            }
        }

        if (!destinationPickerType && !TextUtils.isEmpty(rawSecondaryStoragesStr)) {
            for (p in rawSecondaryStoragesStr!!.split(File.pathSeparator)) {
                if (p.isNotBlank() && !storageDirectories.contains(p)) {
                    storageDirectories.add(p)
                }
            }
        }

        for (directory in getExternalFilesDirs(null)) {
            try {
                val target = directory?.parentFile?.parentFile?.parentFile?.parentFile
                if (target != null && target.canRead()) {
                    val targetPath = target.canonicalPath
                    if (!storageDirectories.contains(targetPath)) {
                        storageDirectories.add(targetPath)
                    }
                } else if (directory != null && directory.canRead()) {
                    storageDirectories.add(directory.canonicalPath)
                }
            } catch (e: IOException) {
                FLog.i(TAG, "File discovery exception ", e)
            } catch (e: SecurityException) {
                FLog.i(TAG, "File discovery exception ", e)
            }
        }

        storageDirectories.removeAll { !File(it).canRead() }
        return storageDirectories
    }

    private fun canonicalizePath(path: String): String = try {
        File(path).canonicalPath
    } catch (e: IOException) {
        path
    }

    private fun buildCrumbsFromCurrent() {
        breadcrumbView.buildBreadCrumbsFromPath(current.path)
    }

    override fun onBreadCrumbClicked(path: String?) {}

    companion object {
        const val FILE_PICKER_PICK_DESTINATION_TYPE = "ca.pkay.rcexplorer.FILE_PICKER_PICK_DEST_TYPE"
        const val FILE_PICKER_RESULT = "ca.pkay.rcexplorer.FILE_PICKER_RESULT"
        private const val TAG = "FilePicker"
        private const val SHARED_PREFS_SORT_ORDER = "ca.pkay.rcexplorer.sort_order"
        private const val SAVED_PATH = "ca.pkay.rcexplorer.FilePicker.PATH"
        private const val SAVED_DESTINATION_PICKER_TYPE = "ca.pkay.rcexplorer.FilePicker.DESTINATION_PICKER_TYPE"
        private const val SAVED_SELECTED_ITEMS = "ca.pkay.rcexplorer.FilePicker.SELECTED_ITEMS"
    }
}
