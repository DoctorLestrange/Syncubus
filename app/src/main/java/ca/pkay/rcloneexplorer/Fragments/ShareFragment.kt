package ca.pkay.rcloneexplorer.Fragments

import android.content.Context
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentActivity
import androidx.preference.PreferenceManager
import androidx.recyclerview.widget.DefaultItemAnimator
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import ca.pkay.rcloneexplorer.Dialogs.GoToDialog
import ca.pkay.rcloneexplorer.Dialogs.InputDialog
import ca.pkay.rcloneexplorer.Dialogs.SortDialog
import ca.pkay.rcloneexplorer.FileComparators
import ca.pkay.rcloneexplorer.Items.DirectoryObject
import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.RecyclerViewAdapters.FileExplorerRecyclerViewAdapter
import de.felixnuesse.ui.BreadcrumbView
import es.dmoral.toasty.Toasty
import java.util.Collections
import java.util.Stack
import java.util.concurrent.Executors
import java.util.concurrent.Future

class ShareFragment :
    Fragment(),
    SwipeRefreshLayout.OnRefreshListener,
    FileExplorerRecyclerViewAdapter.OnClickListener,
    BreadcrumbView.OnClickListener,
    InputDialog.OnPositive,
    GoToDialog.Callbacks,
    SortDialog.OnClickListener {

    interface OnShareDestinationSelected {
        fun onShareDestinationSelected(remote: RemoteItem, path: String)
    }

    private var listener: OnShareDestinationSelected? = null
    private var hostContext: Context? = null
    private var remote: RemoteItem? = null
    private var originalToolbarTitle: String = ""
    private var sortOrder: Int = SortDialog.ALPHA_ASCENDING
    private lateinit var rclone: Rclone
    private val pathStack = Stack<String>()
    private val directoryObject = DirectoryObject()
    private var swipeRefreshLayout: SwipeRefreshLayout? = null
    private var fetchDirectoryFuture: Future<*>? = null
    private var recyclerViewAdapter: FileExplorerRecyclerViewAdapter? = null
    private var breadcrumbView: BreadcrumbView? = null
    private var isRunning: Boolean = false
    private var startAtRoot: Boolean = false
    private var goToDefaultSet: Boolean = false
    private val mainHandler = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        @Suppress("DEPRECATION")
        val argsRemote = arguments?.getParcelable<RemoteItem>(ARG_REMOTE) ?: return
        val ctx = context ?: return
        remote = argsRemote
        hostContext = ctx

        val activityRef = ctx as FragmentActivity
        originalToolbarTitle = activityRef.title.toString()
        activityRef.setTitle(R.string.select_destination)
        @Suppress("DEPRECATION")
        setHasOptionsMenu(true)

        val sharedPreferences = PreferenceManager.getDefaultSharedPreferences(ctx)
        sortOrder = sharedPreferences.getInt(SHARED_PREFS_SORT_ORDER, SortDialog.ALPHA_ASCENDING)
        goToDefaultSet = sharedPreferences.getBoolean(getString(R.string.pref_key_go_to_default_set), false)
        if (goToDefaultSet) {
            startAtRoot = sharedPreferences.getBoolean(getString(R.string.pref_key_start_at_root), false)
        }

        rclone = Rclone(ctx)
        directoryObject.setPath("//${argsRemote.name}")
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View? {
        val view = inflater.inflate(R.layout.fragment_share_list, container, false)
        val ctx = hostContext ?: view.context
        val currentRemote = remote ?: return view

        val refreshLayout = view.findViewById<SwipeRefreshLayout>(R.id.swipe_refresh_layout)
        swipeRefreshLayout = refreshLayout
        refreshLayout.setOnRefreshListener(this)

        val recyclerView = view.findViewById<RecyclerView>(R.id.recycler_view)
        recyclerView.itemAnimator = DefaultItemAnimator()
        recyclerView.layoutManager = LinearLayoutManager(ctx)
        val emptyFolderView = view.findViewById<View>(R.id.empty_folder_view)
        val noSearchResultsView = view.findViewById<View>(R.id.no_search_results_view)
        val adapter = FileExplorerRecyclerViewAdapter(ctx, emptyFolderView, noSearchResultsView, this)
        recyclerViewAdapter = adapter
        adapter.disableFileOptions()
        recyclerView.adapter = adapter
        adapter.setMoveMode(true)
        adapter.setCanSelect(false)

        @Suppress("DEPRECATION")
        if (currentRemote.isRemoteType(RemoteItem.SFTP) && !goToDefaultSet && savedInstanceState == null) {
            showSFTPgoToDialog()
        } else if (directoryObject.isDirectoryContentEmpty) {
            fetchDirectoryContent()
        } else {
            adapter.newData(directoryObject.getDirectoryContent())
        }

        val activityRef = ctx as FragmentActivity
        breadcrumbView = activityRef.findViewById<BreadcrumbView>(R.id.breadcrumb_view)?.apply {
            setOnClickListener(this@ShareFragment)
            visibility = View.VISIBLE
            addCrumb(currentRemote.name, "//${currentRemote.name}")
        }

        view.findViewById<View>(R.id.move_bar).visibility = View.VISIBLE
        view.findViewById<View>(R.id.cancel_move).setOnClickListener { activityRef.finish() }
        view.findViewById<View>(R.id.select_move).setOnClickListener {
            listener?.onShareDestinationSelected(currentRemote, directoryObject.currentPath)
        }
        view.findViewById<View>(R.id.new_folder).setOnClickListener { onCreateNewDirectory() }

        activityRef.requestedOrientation = if (resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE) {
            ActivityInfo.SCREEN_ORIENTATION_USER_LANDSCAPE
        } else {
            ActivityInfo.SCREEN_ORIENTATION_USER_PORTRAIT
        }

        isRunning = true
        return view
    }

    @Deprecated("Deprecated in Java")
    override fun onCreateOptionsMenu(menu: Menu, inflater: MenuInflater) {
        @Suppress("DEPRECATION")
        super.onCreateOptionsMenu(menu, inflater)
        inflater.inflate(R.menu.fragment_share_menu, menu)
    }

    @Deprecated("Deprecated in Java")
    override fun onOptionsItemSelected(item: MenuItem): Boolean = when (item.itemId) {
        R.id.action_sort -> {
            showSortMenu()
            true
        }
        else -> {
            @Suppress("DEPRECATION")
            super.onOptionsItemSelected(item)
        }
    }

    override fun onAttach(context: Context) {
        super.onAttach(context)
        hostContext = context
        listener = context as? OnShareDestinationSelected
            ?: throw RuntimeException("$context must implement OnShareDestinationSelected")
    }

    override fun onDetach() {
        super.onDetach()
        if (isRunning) {
            fetchDirectoryFuture?.cancel(true)
            breadcrumbView?.clearCrumbs()
            breadcrumbView?.visibility = View.GONE
            (hostContext as? FragmentActivity)?.title = originalToolbarTitle
            isRunning = false
        }
        hostContext = null
    }

    override fun onRefresh() {
        fetchDirectoryFuture?.cancel(true)
        fetchDirectoryContent()
    }

    override fun onFileClicked(fileItem: FileItem) {}

    override fun onDirectoryClicked(fileItem: FileItem, position: Int) {
        breadcrumbView?.addCrumb(fileItem.name, fileItem.path)
        swipeRefreshLayout?.isRefreshing = true
        pathStack.push(directoryObject.currentPath)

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

    override fun onBreadCrumbClicked(path: String?) {
        if (path == null || directoryObject.currentPath == path) return
        swipeRefreshLayout?.isRefreshing = false
        fetchDirectoryFuture?.cancel(true)
        directoryObject.setPath(path)
        while (!pathStack.empty() && pathStack.pop() != path) {
            // pop stack until path
        }
        breadcrumbView?.removeCrumbsUpTo(path)
        recyclerViewAdapter?.clear()
        if (directoryObject.isPathInCache(path) && directoryObject.isContentValid(path)) {
            directoryObject.restoreFromCache(path)
            sortDirectory()
            recyclerViewAdapter?.newData(directoryObject.getDirectoryContent())
        } else {
            fetchDirectoryContent()
        }
    }

    override fun onRootClicked(isSetAsDefault: Boolean) {
        val currentRemote = remote ?: return
        startAtRoot = true
        directoryObject.clear()
        directoryObject.setPath("//${currentRemote.name}")
        fetchDirectoryContent()
        saveDefaultLocation(isSetAsDefault, true)
    }

    override fun onHomeClicked(isSetAsDefault: Boolean) {
        val currentRemote = remote ?: return
        startAtRoot = false
        directoryObject.clear()
        directoryObject.setPath("//${currentRemote.name}")
        fetchDirectoryContent()
        saveDefaultLocation(isSetAsDefault, false)
    }

    private fun saveDefaultLocation(isSetAsDefault: Boolean, rootDefault: Boolean) {
        val ctx = hostContext ?: return
        val editor = PreferenceManager.getDefaultSharedPreferences(ctx).edit()
        if (isSetAsDefault) {
            editor.putBoolean(getString(R.string.pref_key_go_to_default_set), true)
            editor.putBoolean(getString(R.string.pref_key_start_at_root), rootDefault)
        } else {
            editor.putBoolean(getString(R.string.pref_key_go_to_default_set), false)
        }
        editor.apply()
    }

    private fun showSFTPgoToDialog() {
        if (isAdded && !childFragmentManager.isStateSaved) {
            GoToDialog().show(childFragmentManager, "go to dialog")
        }
    }

    private fun showSortMenu() {
        if (!isAdded || childFragmentManager.isStateSaved) return
        SortDialog()
            .setTitle(R.string.sort)
            .setNegativeButton(R.string.cancel)
            .setPositiveButton(R.string.ok)
            .setSortOrder(sortOrder)
            .show(childFragmentManager, "sort dialog")
    }

    override fun onPositiveButtonClick(sortById: Int, sortOrderId: Int) {
        if (!directoryObject.isDirectoryContentEmpty) {
            sortSelected(sortById, sortOrderId)
        }
    }

    private fun sortSelected(sortById: Int, sortOrderId: Int) {
        val directoryContent = ArrayList(directoryObject.getDirectoryContent())
        when (sortById) {
            R.id.radio_sort_name -> {
                if (sortOrderId == R.id.radio_sort_ascending) {
                    Collections.sort(directoryContent, FileComparators.SortAlphaAscending())
                    sortOrder = SortDialog.ALPHA_ASCENDING
                } else {
                    Collections.sort(directoryContent, FileComparators.SortAlphaDescending())
                    sortOrder = SortDialog.ALPHA_DESCENDING
                }
            }
            R.id.radio_sort_date -> {
                if (sortOrderId == R.id.radio_sort_ascending) {
                    Collections.sort(directoryContent, FileComparators.SortModTimeAscending())
                    sortOrder = SortDialog.MOD_TIME_ASCENDING
                } else {
                    Collections.sort(directoryContent, FileComparators.SortModTimeDescending())
                    sortOrder = SortDialog.MOD_TIME_DESCENDING
                }
            }
            R.id.radio_sort_size -> {
                if (sortOrderId == R.id.radio_sort_ascending) {
                    Collections.sort(directoryContent, FileComparators.SortSizeAscending())
                    sortOrder = SortDialog.SIZE_ASCENDING
                } else {
                    Collections.sort(directoryContent, FileComparators.SortSizeDescending())
                    sortOrder = SortDialog.SIZE_DESCENDING
                }
            }
        }
        directoryObject.setContent(directoryContent)
        recyclerViewAdapter?.updateSortedData(directoryContent)
        if (sortOrder > 0) {
            hostContext?.let {
                PreferenceManager.getDefaultSharedPreferences(it)
                    .edit()
                    .putInt(SHARED_PREFS_SORT_ORDER, sortOrder)
                    .apply()
            }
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
            else -> {
                Collections.sort(directoryContent, FileComparators.SortAlphaDescending())
                sortOrder = SortDialog.ALPHA_DESCENDING
            }
        }
        directoryObject.setContent(directoryContent)
    }

    fun onBackButtonPressed(): Boolean {
        if (pathStack.isEmpty()) return false
        swipeRefreshLayout?.isRefreshing = false
        fetchDirectoryFuture?.cancel(true)
        breadcrumbView?.removeLastCrumb()
        val path = pathStack.pop()
        recyclerViewAdapter?.clear()

        if (directoryObject.isPathInCache(path) && directoryObject.isContentValid(path)) {
            directoryObject.restoreFromCache(path)
            sortDirectory()
            recyclerViewAdapter?.newData(directoryObject.getDirectoryContent())
        } else {
            directoryObject.setPath(path)
            fetchDirectoryContent()
        }
        return true
    }

    private fun onCreateNewDirectory() {
        if (isAdded && !childFragmentManager.isStateSaved) {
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
        val trimmed = input.trim()
        if (!ca.pkay.rcloneexplorer.security.SecurityUtils.isSafeSingleName(trimmed)) {
            hostContext?.let { Toasty.error(it, getString(R.string.error_invalid_name), Toast.LENGTH_SHORT, true).show() }
            return
        }
        val newDir = if (directoryObject.currentPath == "//${currentRemote.name}") {
            trimmed
        } else {
            "${directoryObject.currentPath}/$trimmed"
        }
        val pathWhenStarted = directoryObject.currentPath
        swipeRefreshLayout?.isRefreshing = true
        executor.execute {
            val result = rclone.makeDirectory(currentRemote, newDir)
            mainHandler.post {
                val ctx = hostContext ?: return@post
                if (!isRunning) return@post
                if (result) {
                    Toasty.success(ctx, getString(R.string.make_directory_success), Toast.LENGTH_SHORT, true).show()
                } else {
                    Toasty.error(ctx, getString(R.string.error_mkdir), Toast.LENGTH_SHORT, true).show()
                }
                if (pathWhenStarted != directoryObject.currentPath) {
                    directoryObject.removePathFromCache(pathWhenStarted)
                    return@post
                }
                swipeRefreshLayout?.isRefreshing = false
                fetchDirectoryFuture?.cancel(true)
                fetchDirectoryContent()
            }
        }
    }

    private fun fetchDirectoryContent() {
        val currentRemote = remote ?: return
        val path = directoryObject.currentPath
        val rootFlag = startAtRoot
        swipeRefreshLayout?.isRefreshing = true
        fetchDirectoryFuture = executor.submit {
            val fileItems = rclone.getDirectoryContent(currentRemote, path, rootFlag)
            mainHandler.post {
                val ctx = hostContext ?: return@post
                if (!isRunning || !isAdded) return@post
                val list = fileItems ?: run {
                    Toasty.error(ctx, getString(R.string.error_getting_dir_content), Toast.LENGTH_SHORT, true).show()
                    emptyList()
                }
                directoryObject.setContent(list)
                sortDirectory()
                recyclerViewAdapter?.newData(directoryObject.getDirectoryContent())
                swipeRefreshLayout?.isRefreshing = false
            }
        }
    }

    companion object {
        private const val ARG_REMOTE = "remote_param"
        private const val SHARED_PREFS_SORT_ORDER = "ca.pkay.rcexplorer.sort_order"
        private val executor = Executors.newCachedThreadPool()

        @JvmStatic
        fun newInstance(remoteItem: RemoteItem): ShareFragment =
            ShareFragment().apply {
                arguments = Bundle().apply { putParcelable(ARG_REMOTE, remoteItem) }
            }
    }
}
