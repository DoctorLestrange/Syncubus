package ca.pkay.rcloneexplorer.Fragments

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentActivity
import androidx.localbroadcastmanager.content.LocalBroadcastManager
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
import ca.pkay.rcloneexplorer.Services.ThumbnailsLoadingService
import ca.pkay.rcloneexplorer.util.ActivityHelper.tryStartService
import ca.pkay.rcloneexplorer.util.FLog
import ca.pkay.rcloneexplorer.util.LargeParcel
import com.google.android.material.floatingactionbutton.FloatingActionButton
import de.felixnuesse.ui.BreadcrumbView
import es.dmoral.toasty.Toasty
import java.io.IOException
import java.net.ServerSocket
import java.security.SecureRandom
import java.util.Collections
import java.util.Stack
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.atomic.AtomicInteger

class RemoteFolderPickerFragment :
    Fragment(),
    FileExplorerRecyclerViewAdapter.OnClickListener,
    SwipeRefreshLayout.OnRefreshListener,
    BreadcrumbView.OnClickListener,
    SortDialog.OnClickListener,
    InputDialog.OnPositive,
    GoToDialog.Callbacks {

    private val pathStack = Stack<String>()
    private val directoryPosition = HashMap<String, Int>()
    private val directoryObject = DirectoryObject()

    private var breadcrumbView: BreadcrumbView? = null
    private lateinit var rclone: Rclone
    private var remote: RemoteItem? = null
    private var remoteName: String = ""
    private var recyclerViewAdapter: FileExplorerRecyclerViewAdapter? = null
    private var recyclerViewLinearLayoutManager: LinearLayoutManager? = null
    private var swipeRefreshLayout: SwipeRefreshLayout? = null
    private var fetchDirectoryFuture: Future<*>? = null

    private var originalToolbarTitle: String = ""
    private var sortOrder: Int = SortDialog.ALPHA_ASCENDING
    private var isSearchMode: Boolean = false
    private var searchString: String? = null
    private var showThumbnails: Boolean = false
    private var isThumbnailsServiceRunning: Boolean = false
    private var isReceiverRegistered: Boolean = false
    private var startAtRoot: Boolean = false
    private var goToDefaultSet: Boolean = false
    private var hostContext: Context? = null
    private var thumbnailServerAuth: String = ""
    private var thumbnailServerPort: Int = 29179
    private var wrapFilenames: Boolean = true
    private var prefChangeListener: SharedPreferences.OnSharedPreferenceChangeListener? = null

    private var mSelectedFolderCallback: FolderSelectorCallback? = null
    private var mInitialPath: String = ""
    private val fetchGeneration = AtomicInteger(0)
    private val mainHandler = Handler(Looper.getMainLooper())

    private val backgroundTaskBroadcastReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val broadcastRemote = intent.getStringExtra(getString(R.string.background_service_broadcast_data_remote))
            val broadcastPath = intent.getStringExtra(getString(R.string.background_service_broadcast_data_path))
            val broadcastPath2 = intent.getStringExtra(getString(R.string.background_service_broadcast_data_path2))
            val path = directoryObject.currentPath
            if (remoteName != broadcastRemote) return

            if (path == broadcastPath) {
                fetchDirectoryFuture?.cancel(true)
                if (broadcastPath != null && directoryObject.isPathInCache(broadcastPath)) {
                    directoryObject.removePathFromCache(broadcastPath)
                }
                fetchDirectoryContent(true)
            } else if (broadcastPath != null && directoryObject.isPathInCache(broadcastPath)) {
                directoryObject.removePathFromCache(broadcastPath)
            }

            if (broadcastPath2 == null) return

            if (path == broadcastPath2) {
                fetchDirectoryFuture?.cancel(true)
                swipeRefreshLayout?.isRefreshing = false
                if (directoryObject.isPathInCache(broadcastPath2)) {
                    directoryObject.removePathFromCache(broadcastPath2)
                }
                fetchDirectoryContent(true)
            } else if (directoryObject.isPathInCache(broadcastPath2)) {
                directoryObject.removePathFromCache(broadcastPath2)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val ctx = context ?: return
        @Suppress("DEPRECATION")
        val argsRemote = arguments?.getParcelable<RemoteItem>(ARG_REMOTE) ?: return
        @Suppress("DEPRECATION")
        setHasOptionsMenu(true)

        remote = argsRemote
        remoteName = argsRemote.name
        mInitialPath = arguments?.getString(ARG_INITIAL_PATH).orEmpty()

        if (savedInstanceState == null) {
            directoryObject.setPath(if (mInitialPath.isNotEmpty() && mInitialPath != "/") mInitialPath else "//$remoteName")
        } else {
            val path = savedInstanceState.getString(SAVED_PATH) ?: return
            directoryObject.setPath(path)
            @Suppress("DEPRECATION")
            val savedContent = savedInstanceState.getParcelableArrayList<FileItem>(SAVED_CONTENT)
            if (savedContent == null) {
                directoryObject.clear()
            } else {
                directoryObject.setContent(savedContent)
            }
            buildStackFromPath(remoteName, path)
        }

        val sharedPreferences = PreferenceManager.getDefaultSharedPreferences(ctx)
        sortOrder = sharedPreferences.getInt(SHARED_PREFS_SORT_ORDER, SortDialog.ALPHA_ASCENDING)
        showThumbnails = sharedPreferences.getBoolean(getString(R.string.pref_key_show_thumbnails), false)
        goToDefaultSet = sharedPreferences.getBoolean(getString(R.string.pref_key_go_to_default_set), false)
        val wrapFilenamesKey = getString(R.string.pref_key_wrap_filenames)
        prefChangeListener = SharedPreferences.OnSharedPreferenceChangeListener { pref, key ->
            if (key == wrapFilenamesKey) {
                recyclerViewAdapter?.setWrapFileNames(pref.getBoolean(wrapFilenamesKey, true))
            }
        }
        sharedPreferences.registerOnSharedPreferenceChangeListener(prefChangeListener)
        wrapFilenames = sharedPreferences.getBoolean(wrapFilenamesKey, true)
        if (goToDefaultSet) {
            startAtRoot = sharedPreferences.getBoolean(getString(R.string.pref_key_start_at_root), false)
        }

        rclone = Rclone(ctx)
        isSearchMode = false
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View? {
        val view = inflater.inflate(R.layout.fragment_remote_folder_picker_list, container, false)
        val currentRemote = remote ?: return view
        if (savedInstanceState != null) {
            startAtRoot = savedInstanceState.getBoolean(SAVED_START_AT_BOOT)
        }

        if (showThumbnails) {
            try {
                initializeThumbnailParams()
                if (!isThumbnailsServiceRunning) {
                    startThumbnailService()
                }
            } catch (e: IllegalStateException) {
                FLog.e(TAG, "onCreateView: disabling thumbnails, no port available", e)
                showThumbnails = false
            }
        }

        val refreshLayout = view.findViewById<SwipeRefreshLayout>(R.id.file_explorer_srl)
        swipeRefreshLayout = refreshLayout
        refreshLayout.setOnRefreshListener(this)

        val ctx = view.context
        val recyclerView = view.findViewById<RecyclerView>(R.id.file_explorer_list)
        val layoutManager = LinearLayoutManager(ctx)
        recyclerViewLinearLayoutManager = layoutManager
        recyclerView.setHasFixedSize(true)
        recyclerView.itemAnimator = DefaultItemAnimator()
        recyclerView.layoutManager = layoutManager
        val adapter = FileExplorerRecyclerViewAdapter(
            ctx,
            view.findViewById(R.id.empty_folder_view),
            view.findViewById(R.id.no_search_results_view),
            this
        )
        recyclerViewAdapter = adapter
        adapter.showThumbnails(showThumbnails)
        adapter.setWrapFileNames(wrapFilenames)
        adapter.disableFileOptions()
        recyclerView.adapter = adapter

        @Suppress("DEPRECATION")
        if (currentRemote.isRemoteType(RemoteItem.SFTP) && !goToDefaultSet && savedInstanceState == null) {
            showSFTPgoToDialog()
        } else if (directoryObject.isDirectoryContentEmpty) {
            fetchDirectoryContent(false)
        } else {
            adapter.newData(directoryObject.getDirectoryContent())
        }

        val fab = view.findViewById<FloatingActionButton>(R.id.selectFloatingButton)
        val activityRef = activity
        originalToolbarTitle = activityRef?.title?.toString().orEmpty()
        setTitle()
        breadcrumbView = activityRef?.findViewById<BreadcrumbView>(R.id.breadcrumb_view)?.apply {
            setOnClickListener(this@RemoteFolderPickerFragment)
            visibility = View.VISIBLE
            clearCrumbs()
            if (mInitialPath.isNotEmpty() && mInitialPath != "/") {
                if (savedInstanceState == null) {
                    directoryObject.setPath(mInitialPath)
                }
                addCrumb(currentRemote.displayName, "//$remoteName")
                if (directoryObject.currentPath != "//$remoteName") {
                    buildBreadCrumbsFromPath(directoryObject.currentPath)
                }
            } else {
                addCrumb(currentRemote.displayName, "//$remoteName")
                if (savedInstanceState != null && directoryObject.currentPath != "//$remoteName") {
                    buildBreadCrumbsFromPath(directoryObject.currentPath)
                }
            }
        }

        if (savedInstanceState != null && savedInstanceState.getBoolean(SAVED_SEARCH_MODE, false)) {
            searchString = savedInstanceState.getString(SAVED_SEARCH_STRING)
            searchClicked()
        }

        fab.setOnClickListener {
            val rootPrefix = "//$remoteName"
            val cur = directoryObject.currentPath
            val target = when {
                cur.isEmpty() || cur == rootPrefix -> "/"
                cur.startsWith("$rootPrefix/") -> "/${cur.removePrefix("$rootPrefix/")}"
                else -> "/${cur.trimStart('/')}"
            }
            val result = Bundle().apply { putString(RESULT_PATH, target) }
            parentFragmentManager.setFragmentResult(REQUEST_KEY_PICK_FOLDER, result)
            mSelectedFolderCallback?.selectFolder(target)
            exitFragment()
        }
        return view
    }

    override fun onStart() {
        super.onStart()
        registerReceivers()
        if (showThumbnails && !isThumbnailsServiceRunning) {
            try {
                if (thumbnailServerAuth.isEmpty() || thumbnailServerPort <= 0) {
                    initializeThumbnailParams()
                }
                startThumbnailService()
            } catch (e: IllegalStateException) {
                FLog.e(TAG, "onStart: disabling thumbnails, no port available", e)
                showThumbnails = false
            }
        }
        if (directoryObject.isContentValid || fetchDirectoryFuture?.isDone == false) return
        fetchDirectoryFuture?.cancel(true)
        fetchDirectoryContent(true)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(SAVED_PATH, directoryObject.currentPath)
        outState.putParcelableArrayList(SAVED_CONTENT, ArrayList(directoryObject.getDirectoryContent()))
        outState.putBoolean(SAVED_START_AT_BOOT, startAtRoot)
        if (isSearchMode) {
            outState.putString(SAVED_SEARCH_STRING, searchString)
        }
        recyclerViewAdapter?.let { adapter ->
            if (adapter.isInSelectMode()) {
                outState.putParcelableArrayList(SAVED_SELECTED_ITEMS, ArrayList(adapter.getSelectedItems()))
            }
        }
        if (LargeParcel.calculateBundleSize(outState) > 250 * 1024) {
            outState.remove(SAVED_CONTENT)
        }
        if (LargeParcel.calculateBundleSize(outState) > 250 * 1024) {
            outState.remove(SAVED_SELECTED_ITEMS)
        }
    }

    private fun setTitle() {
        (hostContext as? FragmentActivity)?.setTitle(getString(R.string.remote_folder_picker_title))
    }

    private fun buildStackFromPath(remoteName: String, path: String) {
        val root = "//$remoteName"
        if (root == path) return
        pathStack.clear()
        pathStack.push(root)
        val trimmed = path.trimEnd('/')
        var index = when {
            trimmed.startsWith("$root/") -> root.length + 1
            trimmed.startsWith("//") -> 2
            trimmed.startsWith("/") -> 1
            else -> 0
        }
        while (index < trimmed.length) {
            val slash = trimmed.indexOf("/", index)
            if (slash < 0) break
            val segment = trimmed.substring(0, slash)
            if (segment != "/" && segment != "//" && segment != root) {
                pathStack.push(segment)
            }
            index = slash + 1
        }
    }

    private fun registerReceivers() {
        val ctx = hostContext ?: return
        if (isReceiverRegistered) return
        val intentFilter = IntentFilter().apply {
            addAction(getString(R.string.background_service_broadcast))
        }
        LocalBroadcastManager.getInstance(ctx).registerReceiver(backgroundTaskBroadcastReceiver, intentFilter)
        isReceiverRegistered = true
    }

    @Deprecated("Deprecated in Java")
    override fun onCreateOptionsMenu(menu: Menu, inflater: MenuInflater) {
        @Suppress("DEPRECATION")
        super.onCreateOptionsMenu(menu, inflater)
        inflater.inflate(R.menu.remote_folder_picker_menu, menu)
    }

    @Deprecated("Deprecated in Java")
    override fun onOptionsItemSelected(item: MenuItem): Boolean = when (item.itemId) {
        R.id.action_search -> {
            searchClicked()
            true
        }
        R.id.action_sort -> {
            showSortMenu()
            true
        }
        R.id.action_go_to -> {
            showSFTPgoToDialog()
            true
        }
        R.id.action_new_folder -> {
            onCreateNewDirectory()
            true
        }
        android.R.id.home -> {
            exitFragment()
            true
        }
        else -> {
            @Suppress("DEPRECATION")
            super.onOptionsItemSelected(item)
        }
    }

    private fun exitFragment() {
        breadcrumbView?.clearCrumbs()
        breadcrumbView?.visibility = View.GONE
        (hostContext as? FragmentActivity)?.title = originalToolbarTitle
        if (!parentFragmentManager.isStateSaved) {
            parentFragmentManager.popBackStack()
        }
    }

    private fun showSFTPgoToDialog() {
        if (isAdded && !childFragmentManager.isStateSaved) {
            GoToDialog().show(childFragmentManager, "go to dialog")
        }
    }

    override fun onRefresh() {
        fetchDirectoryFuture?.cancel(true)
        fetchDirectoryContent(true)
    }

    private fun startThumbnailService() {
        val currentRemote = remote ?: return
        val ctx = hostContext ?: return
        @Suppress("DEPRECATION")
        if (RemoteItem.SAFW == currentRemote.type) return
        val serveIntent = Intent(ctx, ThumbnailsLoadingService::class.java).apply {
            putExtra(ThumbnailsLoadingService.REMOTE_ARG, currentRemote)
            putExtra(ThumbnailsLoadingService.HIDDEN_PATH, thumbnailServerAuth)
            putExtra(ThumbnailsLoadingService.SERVER_PORT, thumbnailServerPort)
        }
        tryStartService(ctx, serveIntent)
        isThumbnailsServiceRunning = true
    }

    private fun initializeThumbnailParams() {
        val values = ByteArray(16)
        SecureRandom().nextBytes(values)
        thumbnailServerAuth = Base64.encodeToString(values, Base64.NO_PADDING or Base64.NO_WRAP or Base64.URL_SAFE)
        thumbnailServerPort = allocatePort(29179, true)
    }

    private fun searchClicked() {
        if (isSearchMode) {
            searchDirContent("")
            recyclerViewAdapter?.setSearchMode(false)
            isSearchMode = false
        } else {
            recyclerViewAdapter?.setSearchMode(true)
            isSearchMode = true
        }
    }

    private fun searchDirContent(search: String) {
        val adapter = recyclerViewAdapter ?: return
        val content = directoryObject.getDirectoryContent()
        val currentShown = adapter.getCurrentContent()
        searchString = search

        if (search.isEmpty()) {
            if (currentShown == content) return
            adapter.newData(content)
            return
        }

        val needle = search.lowercase()
        val results = content.filter { it.name.lowercase().contains(needle) }
        if (currentShown == results) return
        adapter.newData(results)
    }

    private fun showSortMenu() {
        if (isAdded && !childFragmentManager.isStateSaved) {
            SortDialog()
                .setTitle(R.string.sort)
                .setNegativeButton(R.string.cancel)
                .setPositiveButton(R.string.ok)
                .setSortOrder(sortOrder)
                .show(childFragmentManager, "sort dialog")
        }
    }

    private fun onCreateNewDirectory() {
        if (isAdded && !childFragmentManager.isStateSaved) {
            InputDialog()
                .setTitle(R.string.create_new_folder)
                .setMessage(R.string.type_new_folder_name)
                .setNegativeButton(R.string.cancel)
                .setPositiveButton(R.string.okay_confirmation)
                .setHint(R.string.hint_new_folder)
                .show(childFragmentManager, "input dialog")
        }
    }

    override fun onPositive(tag: String?, input: String) {
        val currentRemote = remote ?: return
        if (!::rclone.isInitialized) return
        val trimmed = input.trim()
        if (trimmed.isEmpty() || trimmed == "." || trimmed == "..") return
        val newDir = if (directoryObject.currentPath == "//${currentRemote.name}") {
            trimmed
        } else {
            "${directoryObject.currentPath}/$trimmed"
        }
        executor.execute {
            val ok = rclone.makeDirectory(currentRemote, newDir)
            mainHandler.post {
                val ctx = context ?: return@post
                if (ok) {
                    Toasty.success(ctx, getString(R.string.make_directory_success), Toast.LENGTH_SHORT, true).show()
                    fetchDirectoryFuture?.cancel(true)
                    fetchDirectoryContent(true)
                } else {
                    Toasty.error(ctx, getString(R.string.error_mkdir), Toast.LENGTH_SHORT, true).show()
                }
            }
        }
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

        val adapter = recyclerViewAdapter
        if (isSearchMode && adapter != null) {
            val searchResult = adapter.getCurrentContent().toSet()
            adapter.updateSortedData(directoryContent.filter { searchResult.contains(it) })
        } else {
            adapter?.updateSortedData(directoryContent)
        }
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
            SortDialog.MOD_TIME_DESCENDING -> {
                Collections.sort(directoryContent, FileComparators.SortModTimeDescending())
            }
            SortDialog.MOD_TIME_ASCENDING -> {
                Collections.sort(directoryContent, FileComparators.SortModTimeAscending())
            }
            SortDialog.SIZE_DESCENDING -> {
                Collections.sort(directoryContent, FileComparators.SortSizeDescending())
            }
            SortDialog.SIZE_ASCENDING -> {
                Collections.sort(directoryContent, FileComparators.SortSizeAscending())
            }
            SortDialog.ALPHA_DESCENDING -> {
                Collections.sort(directoryContent, FileComparators.SortAlphaDescending())
            }
            else -> {
                Collections.sort(directoryContent, FileComparators.SortAlphaAscending())
                sortOrder = SortDialog.ALPHA_ASCENDING
            }
        }
        directoryObject.setContent(directoryContent)
    }

    override fun onAttach(context: Context) {
        super.onAttach(context)
        hostContext = context
    }

    override fun onStop() {
        super.onStop()
        val ctx = hostContext ?: return
        if (isThumbnailsServiceRunning) {
            ctx.stopService(Intent(ctx, ThumbnailsLoadingService::class.java))
            isThumbnailsServiceRunning = false
        }
        if (isReceiverRegistered) {
            try {
                LocalBroadcastManager.getInstance(ctx).unregisterReceiver(backgroundTaskBroadcastReceiver)
            } catch (_: IllegalArgumentException) {
            }
            isReceiverRegistered = false
        }
    }

    override fun onDestroyView() {
        mainHandler.removeCallbacksAndMessages(null)
        recyclerViewAdapter = null
        recyclerViewLinearLayoutManager = null
        swipeRefreshLayout = null
        super.onDestroyView()
    }

    override fun onDetach() {
        super.onDetach()
        fetchGeneration.incrementAndGet()
        fetchDirectoryFuture?.cancel(true)
        (hostContext as? FragmentActivity)?.title = originalToolbarTitle
        breadcrumbView?.clearCrumbs()
        breadcrumbView?.visibility = View.GONE
        val ctx = hostContext
        val listener = prefChangeListener
        if (listener != null && ctx != null) {
            PreferenceManager.getDefaultSharedPreferences(ctx)
                .unregisterOnSharedPreferenceChangeListener(listener)
        }
        prefChangeListener = null
        hostContext = null
    }

    override fun onFileClicked(fileItem: FileItem) {}

    override fun onDirectoryClicked(fileItem: FileItem, position: Int) {
        directoryPosition[directoryObject.currentPath] = position
        breadcrumbView?.addCrumb(fileItem.name, fileItem.path)
        swipeRefreshLayout?.isRefreshing = true
        pathStack.push(directoryObject.currentPath)
        if (isSearchMode) searchClicked()
        fetchDirectoryFuture?.cancel(true)

        when {
            !directoryObject.isContentValid(fileItem.path) -> {
                directoryObject.restoreFromCache(fileItem.path)
                sortDirectory()
                recyclerViewAdapter?.newData(directoryObject.getDirectoryContent())
                fetchDirectoryContent(true)
            }
            directoryObject.isPathInCache(fileItem.path) -> {
                directoryObject.restoreFromCache(fileItem.path)
                sortDirectory()
                recyclerViewAdapter?.newData(directoryObject.getDirectoryContent())
                swipeRefreshLayout?.isRefreshing = false
            }
            else -> {
                directoryObject.setPath(fileItem.path)
                recyclerViewAdapter?.clear()
                fetchDirectoryContent(false)
            }
        }
    }

    override fun onFilesSelected() {}
    override fun onFileDeselected() {}
    override fun onFileOptionsClicked(view: View, fileItem: FileItem) {}

    override fun getThumbnailServerParams(): Array<String> =
        arrayOf("$thumbnailServerAuth/${remote?.name.orEmpty()}", thumbnailServerPort.toString())

    override fun onBreadCrumbClicked(path: String?) {
        if (path == null) return
        if (isSearchMode) searchClicked()
        if (directoryObject.currentPath == path) return
        swipeRefreshLayout?.isRefreshing = false
        fetchDirectoryFuture?.cancel(true)
        directoryObject.setPath(path)
        while (!pathStack.empty() && pathStack.pop() != path) {
            // pop stack until path
        }
        breadcrumbView?.removeCrumbsUpTo(path)
        recyclerViewAdapter?.clear()

        when {
            !directoryObject.isContentValid(path) -> {
                swipeRefreshLayout?.isRefreshing = true
                directoryObject.restoreFromCache(path)
                sortDirectory()
                recyclerViewAdapter?.newData(directoryObject.getDirectoryContent())
                directoryPosition[directoryObject.currentPath]?.let {
                    recyclerViewLinearLayoutManager?.scrollToPositionWithOffset(it, 10)
                }
                fetchDirectoryContent(true)
            }
            directoryObject.isPathInCache(path) -> {
                directoryObject.restoreFromCache(path)
                sortDirectory()
                recyclerViewAdapter?.newData(directoryObject.getDirectoryContent())
                directoryPosition[directoryObject.currentPath]?.let {
                    recyclerViewLinearLayoutManager?.scrollToPositionWithOffset(it, 10)
                }
            }
            else -> fetchDirectoryContent(false)
        }
    }

    override fun onRootClicked(isSetAsDefault: Boolean) {
        startAtRoot = true
        directoryObject.clear()
        directoryObject.setPath("//$remoteName")
        fetchDirectoryContent(false)
        saveDefaultLocation(isSetAsDefault, true)
    }

    override fun onHomeClicked(isSetAsDefault: Boolean) {
        startAtRoot = false
        directoryObject.clear()
        directoryObject.setPath("//$remoteName")
        fetchDirectoryContent(false)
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

    fun setInitialPath(initialPath: String) {
        mInitialPath = initialPath
    }

    fun setSelectedFolderCallback(fsc: FolderSelectorCallback?) {
        mSelectedFolderCallback = fsc
    }

    private fun fetchDirectoryContent(silentFetch: Boolean) {
        val currentRemote = remote ?: return
        if (!::rclone.isInitialized) return
        val path = directoryObject.currentPath
        val rootFlag = startAtRoot
        val gen = fetchGeneration.incrementAndGet()
        swipeRefreshLayout?.isRefreshing = true
        fetchDirectoryFuture = executor.submit {
            val fileItems = rclone.getDirectoryContent(currentRemote, path, rootFlag)
            mainHandler.post {
                if (gen != fetchGeneration.get() || !isAdded || view == null) {
                    return@post
                }
                swipeRefreshLayout?.isRefreshing = false
                val ctx = context ?: run {
                    FLog.w(TAG, "FetchDirectoryContent/onPostExecute: discarding refresh")
                    return@post
                }
                val list = fileItems ?: run {
                    if (!silentFetch) {
                        FLog.w(TAG, "FetchDirectoryContent/onPostExecute: ${getString(R.string.error_getting_dir_content)}")
                        Toasty.error(ctx, getString(R.string.error_getting_dir_content), Toast.LENGTH_SHORT, true).show()
                    }
                    return@post
                }
                directoryObject.setContent(list)
                sortDirectory()

                val currentSearch = searchString
                if (isSearchMode && currentSearch != null) {
                    searchDirContent(currentSearch)
                } else {
                    recyclerViewAdapter?.let { adapter ->
                        if (silentFetch) {
                            adapter.updateData(directoryObject.getDirectoryContent())
                        } else {
                            adapter.newData(directoryObject.getDirectoryContent())
                        }
                    }
                }
            }
        }
    }

    companion object {
        private const val TAG = "FileExplorerFragment"
        private const val ARG_REMOTE = "remote_param"
        private const val ARG_INITIAL_PATH = "initial_path_param"
        const val REQUEST_KEY_PICK_FOLDER = "syncubus_pick_folder"
        const val RESULT_PATH = "picked_path"
        private const val SHARED_PREFS_SORT_ORDER = "ca.pkay.rcexplorer.sort_order"
        private const val SAVED_PATH = "ca.pkay.rcexplorer.FILE_EXPLORER_FRAG_SAVED_PATH"
        private const val SAVED_CONTENT = "ca.pkay.rcexplorer.FILE_EXPLORER_FRAG_SAVED_CONTENT"
        private const val SAVED_SEARCH_MODE = "ca.pkay.rcexplorer.FILE_EXPLORER_FRAG_SEARCH_MODE"
        private const val SAVED_SEARCH_STRING = "ca.pkay.rcexplorer.FILE_EXPLORER_FRAG_SEARCH_STRING"
        private const val SAVED_SELECTED_ITEMS = "ca.pkay.rcexplorer.FILE_EXPLORER_FRAG_SELECTED_ITEMS"
        private const val SAVED_START_AT_BOOT = "ca.pkay.rcexplorer.FILE_EXPLORER_FRAG_START_AT_BOOT"
        private val executor = Executors.newCachedThreadPool()

        @JvmStatic
        fun newInstance(
            remoteItem: RemoteItem,
            fsc: FolderSelectorCallback?,
            initialPath: String
        ): RemoteFolderPickerFragment =
            RemoteFolderPickerFragment().apply {
                arguments = Bundle().apply {
                    putParcelable(ARG_REMOTE, remoteItem)
                    putString(ARG_INITIAL_PATH, initialPath)
                }
                setSelectedFolderCallback(fsc)
                setInitialPath(initialPath)
            }

        private fun allocatePort(port: Int, allocateFallback: Boolean): Int {
            try {
                ServerSocket(port).use { serverSocket ->
                    serverSocket.reuseAddress = true
                    return serverSocket.localPort
                }
            } catch (e: IOException) {
                if (allocateFallback) {
                    return allocatePort(0, false)
                }
            }
            throw IllegalStateException("No port available")
        }
    }
}
