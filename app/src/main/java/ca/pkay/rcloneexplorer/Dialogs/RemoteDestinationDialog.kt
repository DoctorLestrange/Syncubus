package ca.pkay.rcloneexplorer.Dialogs

import android.app.Dialog
import android.content.Context
import android.content.DialogInterface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.KeyEvent
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.FragmentActivity
import androidx.preference.PreferenceManager
import androidx.recyclerview.widget.DefaultItemAnimator
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import ca.pkay.rcloneexplorer.FileComparators
import ca.pkay.rcloneexplorer.Items.DirectoryObject
import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.RecyclerViewAdapters.FileExplorerRecyclerViewAdapter
import ca.pkay.rcloneexplorer.util.LargeParcel
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import es.dmoral.toasty.Toasty
import java.util.Collections
import java.util.Stack
import java.util.concurrent.Executors
import java.util.concurrent.Future

class RemoteDestinationDialog :
    DialogFragment(),
    SwipeRefreshLayout.OnRefreshListener,
    FileExplorerRecyclerViewAdapter.OnClickListener,
    InputDialog.OnPositive,
    GoToDialog.Callbacks {

    interface OnDestinationSelectedListener {
        fun onDestinationSelected(path: String)
    }

    private lateinit var hostContext: Context
    private var swipeRefreshLayout: SwipeRefreshLayout? = null
    private var remote: RemoteItem? = null
    private var recyclerViewAdapter: FileExplorerRecyclerViewAdapter? = null
    private lateinit var rclone: Rclone
    private val pathStack = Stack<String>()
    private val directoryObject = DirectoryObject()
    private var fetchDirectoryFuture: Future<*>? = null
    private var newDirFuture: Future<*>? = null
    private var sortOrder: Int = SortDialog.ALPHA_ASCENDING
    private lateinit var previousDirView: View
    private lateinit var previousDirLabel: TextView
    private var titleRes: Int = 0
    private var startAtRoot: Boolean = false
    private var listener: OnDestinationSelectedListener? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        parentFragment?.let { listener = it as? OnDestinationSelectedListener }

        if (savedInstanceState != null) {
            @Suppress("DEPRECATION")
            remote = savedInstanceState.getParcelable(SAVED_REMOTE)
            directoryObject.setPath(savedInstanceState.getString(SAVED_PATH).orEmpty())
            if (savedInstanceState.containsKey(SAVED_CONTENT)) {
                @Suppress("DEPRECATION")
                val savedContent = savedInstanceState.getParcelableArrayList<FileItem>(SAVED_CONTENT)
                if (savedContent != null) {
                    directoryObject.setContent(savedContent)
                }
            }
            remote?.let { buildStackFromPath(it.name, directoryObject.currentPath) }
            titleRes = savedInstanceState.getInt(SAVED_TITLE)
        } else {
            remote?.let { directoryObject.setPath("//${it.name}") }
        }

        rclone = Rclone(hostContext)

        val sharedPreferences = PreferenceManager.getDefaultSharedPreferences(hostContext)
        sortOrder = sharedPreferences.getInt(SHARED_PREFS_SORT_ORDER, SortDialog.ALPHA_ASCENDING)
        val goToDefaultSet = sharedPreferences.getBoolean(getString(R.string.pref_key_go_to_default_set), false)
        if (goToDefaultSet) {
            startAtRoot = sharedPreferences.getBoolean(getString(R.string.pref_key_start_at_root), false)
        }

        val layoutInflater = (hostContext as FragmentActivity).layoutInflater
        val view = layoutInflater.inflate(R.layout.dialog_remote_dest, null)

        val refreshLayout = view.findViewById<SwipeRefreshLayout>(R.id.swipe_refresh_layout)
        swipeRefreshLayout = refreshLayout
        refreshLayout.setOnRefreshListener(this)

        val recyclerView = view.findViewById<RecyclerView>(R.id.recycler_view)
        recyclerView.itemAnimator = DefaultItemAnimator()
        recyclerView.layoutManager = LinearLayoutManager(hostContext)
        val emptyFolderView = view.findViewById<View>(R.id.empty_folder_view)
        val noSearchResultsView = view.findViewById<View>(R.id.no_search_results_view)
        val adapter = FileExplorerRecyclerViewAdapter(hostContext, emptyFolderView, noSearchResultsView, this)
        recyclerViewAdapter = adapter
        adapter.disableFileOptions()
        recyclerView.adapter = adapter
        adapter.setMoveMode(true)
        adapter.setCanSelect(false)

        val currentRemote = remote
        @Suppress("DEPRECATION")
        if (currentRemote != null && currentRemote.isRemoteType(RemoteItem.SFTP) && !goToDefaultSet && savedInstanceState == null) {
            showSFTPgoToDialog()
        } else {
            if (directoryObject.isDirectoryContentEmpty) {
                fetchDirectoryContent()
                refreshLayout.isRefreshing = true
            } else {
                adapter.newData(directoryObject.getDirectoryContent())
            }
        }

        val accentColorValue = TypedValue()
        hostContext.theme.resolveAttribute(R.attr.colorAccent, accentColorValue, true)
        view.findViewById<View>(R.id.move_bar).visibility = View.VISIBLE
        view.findViewById<View>(R.id.cancel_move).setOnClickListener { dismiss() }
        view.findViewById<View>(R.id.select_move).setOnClickListener {
            listener?.onDestinationSelected(directoryObject.currentPath)
            dismiss()
        }
        view.findViewById<View>(R.id.new_folder).setOnClickListener { onCreateNewDirectory() }
        previousDirView = view.findViewById(R.id.previous_dir)
        previousDirView.setOnClickListener { goUp() }
        previousDirView.visibility = View.GONE
        previousDirLabel = view.findViewById(R.id.previous_dir_label)

        if (savedInstanceState != null) {
            val restoredPreviousDirLabel = savedInstanceState.getString(SAVED_PREVIOUS_DIR_TEXT)
            if (!restoredPreviousDirLabel.isNullOrBlank()) {
                previousDirLabel.text = restoredPreviousDirLabel
                previousDirView.visibility = View.VISIBLE
            }
        }

        val builder = MaterialAlertDialogBuilder(hostContext, R.style.DialogThemeFullScreen)
        builder.setView(view)
        builder.setOnKeyListener { _, keyCode, event ->
            if (keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
                goUp()
                true
            } else {
                false
            }
        }
        return builder.create()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putParcelable(SAVED_REMOTE, remote)
        outState.putString(SAVED_PATH, directoryObject.currentPath)
        outState.putParcelableArrayList(SAVED_CONTENT, ArrayList(directoryObject.getDirectoryContent()))
        if (::previousDirLabel.isInitialized) {
            outState.putString(SAVED_PREVIOUS_DIR_TEXT, previousDirLabel.text.toString())
        }
        outState.putInt(SAVED_TITLE, titleRes)
        if (LargeParcel.calculateBundleSize(outState) > 250 * 1024) {
            outState.remove(SAVED_CONTENT)
        }
    }

    override fun onAttach(context: Context) {
        super.onAttach(context)
        hostContext = context
        if (context is OnDestinationSelectedListener) {
            listener = context
        }
    }

    private fun buildStackFromPath(remoteName: String, path: String) {
        val root = "//$remoteName"
        if (root == path) return
        pathStack.clear()
        pathStack.push(root)
        var index = if (path.startsWith("/")) 1 else 0
        while (index < path.length) {
            index = path.indexOf("/", index)
            if (index < 0) break
            if (index > 0) {
                val seg = path.substring(0, index)
                if (seg != "/") pathStack.push(seg)
            }
            index++
        }
    }

    fun setTitle(title: Int): RemoteDestinationDialog {
        titleRes = title
        return this
    }

    fun setRemote(remote: RemoteItem?): RemoteDestinationDialog {
        this.remote = remote
        return this
    }

    override fun onRefresh() {
        fetchDirectoryFuture?.cancel(true)
        fetchDirectoryContent()
    }

    override fun onFileClicked(fileItem: FileItem) {}

    override fun onDirectoryClicked(fileItem: FileItem, position: Int) {
        swipeRefreshLayout?.isRefreshing = true
        pathStack.push(directoryObject.currentPath)
        var prev = directoryObject.currentPath
        if (prev.startsWith("//")) {
            prev = prev.substring(2)
        }
        previousDirView.visibility = View.VISIBLE
        previousDirLabel.text = prev

        fetchDirectoryFuture?.cancel(true)
        if (directoryObject.isPathInCache(fileItem.path) && directoryObject.isContentValid(fileItem.path)) {
            directoryObject.restoreFromCache(fileItem.path)
            sortDirectory()
            recyclerViewAdapter?.newData(directoryObject.getDirectoryContent())
            swipeRefreshLayout?.isRefreshing = false
            return
        }
        directoryObject.setPath(fileItem.path)
        recyclerViewAdapter?.clear()
        fetchDirectoryContent()
    }

    override fun onFilesSelected() {}
    override fun onFileDeselected() {}
    override fun onFileOptionsClicked(view: View, fileItem: FileItem) {}
    override fun getThumbnailServerParams(): Array<String> = emptyArray()

    private fun onCreateNewDirectory() {
        if (isAdded) {
            InputDialog()
                .setTitle(R.string.create_new_folder)
                .setMessage(R.string.type_new_folder_name)
                .setNegativeButton(R.string.cancel)
                .setPositiveButton(R.string.okay_confirmation)
                .show(childFragmentManager, "input dialog")
        }
    }

    override fun onPositive(tag: String?, input: String) {
        val currentRemote = remote ?: return
        if (input.isBlank()) return
        val newDir = if (directoryObject.currentPath == "//${currentRemote.name}") {
            input
        } else {
            "${directoryObject.currentPath}/$input"
        }
        makeDirectory(newDir)
    }

    override fun onRootClicked(isSetAsDefault: Boolean) {
        val currentRemote = remote ?: return
        startAtRoot = true
        pathStack.clear()
        previousDirView.visibility = View.GONE
        directoryObject.clear()
        directoryObject.setPath("//${currentRemote.name}")
        recyclerViewAdapter?.clear()
        swipeRefreshLayout?.isRefreshing = true
        fetchDirectoryContent()
        saveDefaultLocation(isSetAsDefault, true)
    }

    override fun onHomeClicked(isSetAsDefault: Boolean) {
        val currentRemote = remote ?: return
        startAtRoot = false
        pathStack.clear()
        previousDirView.visibility = View.GONE
        directoryObject.clear()
        directoryObject.setPath("//${currentRemote.name}")
        recyclerViewAdapter?.clear()
        swipeRefreshLayout?.isRefreshing = true
        fetchDirectoryContent()
        saveDefaultLocation(isSetAsDefault, false)
    }

    private fun saveDefaultLocation(isSetAsDefault: Boolean, startRoot: Boolean) {
        val editor = PreferenceManager.getDefaultSharedPreferences(hostContext).edit()
        if (isSetAsDefault) {
            editor.putBoolean(getString(R.string.pref_key_go_to_default_set), true)
            editor.putBoolean(getString(R.string.pref_key_start_at_root), startRoot)
        } else {
            editor.putBoolean(getString(R.string.pref_key_go_to_default_set), false)
        }
        editor.apply()
    }

    private fun showSFTPgoToDialog() {
        GoToDialog().show(childFragmentManager, "go to dialog")
    }

    private fun goUp() {
        if (pathStack.isEmpty()) {
            dismiss()
            return
        }
        swipeRefreshLayout?.isRefreshing = false
        fetchDirectoryFuture?.cancel(true)
        val path = pathStack.pop()
        recyclerViewAdapter?.clear()

        if (pathStack.isNotEmpty()) {
            var prev = pathStack.peek()
            if (prev.startsWith("//")) {
                prev = prev.substring(2)
            }
            previousDirView.visibility = View.VISIBLE
            previousDirLabel.text = prev
        } else {
            previousDirView.visibility = View.GONE
        }

        if (directoryObject.isPathInCache(path) && directoryObject.isContentValid(path)) {
            directoryObject.restoreFromCache(path)
            sortDirectory()
            recyclerViewAdapter?.newData(directoryObject.getDirectoryContent())
        } else {
            directoryObject.setPath(path)
            fetchDirectoryContent()
        }
    }

    private fun sortDirectory() {
        val directoryContent = ArrayList(directoryObject.getDirectoryContent())
        when (sortOrder) {
            SortDialog.MOD_TIME_DESCENDING -> Collections.sort(directoryContent, FileComparators.SortModTimeDescending())
            SortDialog.MOD_TIME_ASCENDING -> Collections.sort(directoryContent, FileComparators.SortModTimeAscending())
            SortDialog.SIZE_DESCENDING -> Collections.sort(directoryContent, FileComparators.SortSizeDescending())
            SortDialog.SIZE_ASCENDING -> Collections.sort(directoryContent, FileComparators.SortSizeAscending())
            SortDialog.ALPHA_ASCENDING -> Collections.sort(directoryContent, FileComparators.SortAlphaAscending())
            SortDialog.ALPHA_DESCENDING -> Collections.sort(directoryContent, FileComparators.SortAlphaDescending())
            else -> Collections.sort(directoryContent, FileComparators.SortAlphaDescending())
        }
        directoryObject.setContent(directoryContent)
    }

    private fun fetchDirectoryContent() {
        val currentRemote = remote ?: return
        val path = directoryObject.currentPath
        val rootFlag = startAtRoot
        swipeRefreshLayout?.isRefreshing = true
        fetchDirectoryFuture = executor.submit {
            val fileItems = rclone.getDirectoryContent(currentRemote, path, rootFlag)
            mainHandler.post {
                if (!isAdded || context == null) return@post
                val list = fileItems ?: run {
                    Toasty.error(hostContext, getString(R.string.error_getting_dir_content), Toast.LENGTH_SHORT, true).show()
                    emptyList()
                }
                directoryObject.setContent(list)
                sortDirectory()
                recyclerViewAdapter?.newData(directoryObject.getDirectoryContent())
                swipeRefreshLayout?.isRefreshing = false
            }
        }
    }

    private fun makeDirectory(newDir: String) {
        val currentRemote = remote ?: return
        val pathWhenTaskStarted = directoryObject.currentPath
        swipeRefreshLayout?.isRefreshing = true
        newDirFuture = executor.submit {
            val result = rclone.makeDirectory(currentRemote, newDir)
            mainHandler.post {
                if (!isAdded || context == null) return@post
                if (result) {
                    Toasty.success(hostContext, getString(R.string.make_directory_success), Toast.LENGTH_SHORT, true).show()
                } else {
                    Toasty.error(hostContext, getString(R.string.error_mkdir), Toast.LENGTH_SHORT, true).show()
                }
                if (pathWhenTaskStarted != directoryObject.currentPath) {
                    directoryObject.removePathFromCache(pathWhenTaskStarted)
                    return@post
                }
                swipeRefreshLayout?.isRefreshing = false
                fetchDirectoryFuture?.cancel(true)
                fetchDirectoryContent()
            }
        }
    }

    override fun onDismiss(dialog: DialogInterface) {
        super.onDismiss(dialog)
        fetchDirectoryFuture?.cancel(true)
        newDirFuture?.cancel(true)
    }

    companion object {
        private const val SHARED_PREFS_SORT_ORDER = "ca.pkay.rcexplorer.sort_order"
        private const val SAVED_REMOTE = "ca.pkay.rcexplorer.RemoteDestinationDialog.REMOTE"
        private const val SAVED_PATH = "ca.pkay.rcexplorer.RemoteDestinationDialog.PATH"
        private const val SAVED_CONTENT = "ca.pkay.rcexplorer.RemoteDestinationDialog.CONTENT"
        private const val SAVED_PREVIOUS_DIR_TEXT = "ca.pkay.rcexplorer.RemoteDestinationDialog.PREVIOUS_DIR_TEXT"
        private const val SAVED_TITLE = "ca.pkay.rcexplorer.RemoteDestinationDialog.TITLE"
        private val executor = Executors.newCachedThreadPool()
    }
}
