package ca.pkay.rcloneexplorer.Fragments

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.util.Base64
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.view.animation.AnimationUtils
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.PopupMenu
import androidx.coordinatorlayout.widget.CoordinatorLayout
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import androidx.preference.PreferenceManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import ca.pkay.rcloneexplorer.Activities.MainActivity
import ca.pkay.rcloneexplorer.BuildConfig
import ca.pkay.rcloneexplorer.Dialogs.Dialogs
import ca.pkay.rcloneexplorer.Dialogs.FilePropertiesDialog
import ca.pkay.rcloneexplorer.Dialogs.GoToDialog
import ca.pkay.rcloneexplorer.Dialogs.InputDialog
import ca.pkay.rcloneexplorer.Dialogs.LinkDialog
import ca.pkay.rcloneexplorer.Dialogs.LoadingDialog
import ca.pkay.rcloneexplorer.Dialogs.OpenAsDialog
import ca.pkay.rcloneexplorer.Dialogs.ServeDialog
import ca.pkay.rcloneexplorer.Dialogs.SortDialog
import ca.pkay.rcloneexplorer.FileComparators
import ca.pkay.rcloneexplorer.FilePicker
import ca.pkay.rcloneexplorer.Items.DirectoryObject
import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.Items.SyncDirectionObject
import ca.pkay.rcloneexplorer.Items.Task
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.RecyclerViewAdapters.FileExplorerRecyclerViewAdapter
import ca.pkay.rcloneexplorer.Services.StreamingService
import ca.pkay.rcloneexplorer.Services.ThumbnailsLoadingService
import ca.pkay.rcloneexplorer.search.RemoteSearchEngine
import ca.pkay.rcloneexplorer.security.VaultManager
import ca.pkay.rcloneexplorer.util.ActivityHelper
import ca.pkay.rcloneexplorer.util.ActivityHelper.tryStartActivity
import ca.pkay.rcloneexplorer.util.ActivityHelper.tryStartActivityForResult
import ca.pkay.rcloneexplorer.util.ActivityHelper.tryStartService
import ca.pkay.rcloneexplorer.util.FLog
import ca.pkay.rcloneexplorer.util.LargeParcel
import ca.pkay.rcloneexplorer.workmanager.EphemeralTaskManager
import ca.pkay.rcloneexplorer.workmanager.SyncManager
import com.google.android.material.chip.Chip
import com.leinardi.android.speeddial.SpeedDialActionItem
import com.leinardi.android.speeddial.SpeedDialOverlayLayout
import com.leinardi.android.speeddial.SpeedDialView
import de.felixnuesse.ui.BreadcrumbView
import es.dmoral.toasty.Toasty
import jp.wasabeef.recyclerview.animators.LandingAnimator
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.net.ServerSocket
import java.security.SecureRandom
import java.util.Collections
import java.util.Stack
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

class FileExplorerFragment : Fragment(),
    FileExplorerRecyclerViewAdapter.OnClickListener,
    SwipeRefreshLayout.OnRefreshListener,
    BreadcrumbView.OnClickListener,
    OpenAsDialog.OnClickListener,
    InputDialog.OnPositive,
    GoToDialog.Callbacks,
    SortDialog.OnClickListener,
    ServeDialog.Callback {

    companion object {
        const val STREAMING_INTENT_RESULT = 468
        private const val TAG = "FileExplorerFragment"
        private const val ARG_REMOTE = "remote_param"
        private const val ARG_INITIAL_PATH = "initial_path_param"
        private const val SHARED_PREFS_SORT_ORDER = "ca.pkay.rcexplorer.sort_order"
        private const val FILE_PICKER_UPLOAD_RESULT = 186
        private const val FILE_PICKER_DOWNLOAD_RESULT = 204
        private const val FILE_PICKER_SYNC_RESULT = 45

        private const val OPEN_AS_TEXT = 1
        private const val OPEN_AS_IMAGE = 2
        private const val STREAM_OPEN_AS_VIDEO = 0
        private const val STREAM_OPEN_AS_AUDIO = 1

        @JvmStatic
        @JvmOverloads
        fun newInstance(remoteItem: RemoteItem, initialPath: String? = null): FileExplorerFragment {
            val fragment = FileExplorerFragment()
            val args = Bundle()
            args.putParcelable(ARG_REMOTE, remoteItem)
            if (!initialPath.isNullOrEmpty()) {
                args.putString(ARG_INITIAL_PATH, initialPath)
            }
            fragment.arguments = args
            return fragment
        }

        private val streamHttpClient: OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(5, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(10, java.util.concurrent.TimeUnit.SECONDS)
            .writeTimeout(5, java.util.concurrent.TimeUnit.SECONDS)
            .build()
        private val streamSessionCounter = java.util.concurrent.atomic.AtomicLong(1L)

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

    private val savedPathKey = "ca.pkay.rcexplorer.FILE_EXPLORER_FRAG_SAVED_PATH"
    private val savedContentKey = "ca.pkay.rcexplorer.FILE_EXPLORER_FRAG_SAVED_CONTENT"
    private val savedSearchModeKey = "ca.pkay.rcexplorer.FILE_EXPLORER_FRAG_SEARCH_MODE"
    private val savedSearchStringKey = "ca.pkay.rcexplorer.FILE_EXPLORER_FRAG_SEARCH_STRING"
    private val savedRenameItemKey = "ca.pkay.rcexplorer.FILE_EXPLORER_FRAG_RENAME_ITEM"
    private val savedSelectedItemsKey = "ca.pkay.rcexplorer.FILE_EXPLORER_FRAG_SELECTED_ITEMS"
    private val savedIsInMoveModeKey = "ca.pkay.rcexplorer.FILE_EXPLORER_FRAG_IS_IN_MOVE_MODE"
    private val savedStartAtBootKey = "ca.pkay.rcexplorer.FILE_EXPLORER_FRAG_START_AT_BOOT"
    private val savedDownloadListKey = "ca.pkay.rcexplorer.FILE_EXPLORER_FRAG_DOWNLOAD_LIST"
    private val savedMoveStartPathKey = "ca.pkay.rcexplorer.FILE_EXPLORER_FRAG_MOVE_START_PATH"
    private val savedSyncDirectionKey = "ca.pkay.rcexplorer.FILE_EXPLORER_FRAG_SYNC_DIRECTION"
    private val savedSyncRemotePathKey = "ca.pkay.rcexplorer.FILE_EXPLORER_FRAG_SYNC_REMOTE_PATH"

    private var originalToolbarTitle: String? = null
    private lateinit var pathStack: Stack<String>
    private lateinit var directoryPosition: MutableMap<String, Int>
    private var directoryObject: DirectoryObject? = null
    private var moveList: MutableList<FileItem>? = null
    private var moveStartPath: String? = null
    private var downloadList: MutableList<FileItem>? = null
    private var renameItem: FileItem? = null
    private var breadcrumbView: BreadcrumbView? = null
    private var rclone: Rclone? = null
    private var remote: RemoteItem? = null
    private var remoteName: String = ""
    private var recyclerViewAdapter: FileExplorerRecyclerViewAdapter? = null
    private var recyclerViewLinearLayoutManager: LinearLayoutManager? = null
    private var swipeRefreshLayout: SwipeRefreshLayout? = null
    private var searchBar: View? = null
    private var searchButton: View? = null
    private var searchClear: View? = null
    private var searchOptionsBar: View? = null
    private var chipRecursiveSearch: Chip? = null
    private var searchProgress: ProgressBar? = null
    private var searchStatusText: TextView? = null
    private var searchDebounceHandler: Handler? = null
    private var pendingSearchRunnable: Runnable? = null
    private var searchTextWatcher: TextWatcher? = null
    private var remoteSearchEngine: RemoteSearchEngine? = null
    private var searchRecursive = true
    private var searchGeneration = 0L
    private val recursiveSearchResults = ArrayList<FileItem>()
    private val recursiveParentPaths = HashMap<String, String>()
    private val pendingSearchMatches = ArrayList<Pair<FileItem, String>>()
    private var hasFlushedRecursiveBatch = false
    private var searchFlushRunnable: Runnable? = null

    private val mainHandler = Handler(Looper.getMainLooper())
    private val backgroundExecutor = Executors.newCachedThreadPool()
    private var fetchDirectoryFuture: Future<*>? = null
    private var fetchDirectoryCancelled: AtomicBoolean? = null

    private var isRunning = false
    private var sortOrder = 0
    private var isInMoveMode = false
    private var fab: SpeedDialView? = null
    private var menuSelectAll: MenuItem? = null
    private var menuGoTo: MenuItem? = null
    private var menuLink: MenuItem? = null
    private var menuHttpServe: MenuItem? = null
    private var menuEmptyTrash: MenuItem? = null
    private var isDarkTheme: Boolean = false
    private var isSearchMode: Boolean = false
    private var searchString: String? = null
    private var syncRemotePath: String? = null
    private var syncDirection = 0
    private var is720dp = false
    private var showThumbnails = false
    private var isThumbnailsServiceRunning = false
    private var isReceiverRegistered = false
    private var startAtRoot = false
    private var goToDefaultSet = false
    private var hostContext: Context? = null
    private var thumbnailServerAuth: String? = null
    private var thumbnailServerPort = 0
    private var wrapFilenames = false
    private var prefChangeListener: SharedPreferences.OnSharedPreferenceChangeListener? = null

    private val backgroundTaskBroadcastReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val dir = directoryObject ?: return
            val broadcastRemote = intent.getStringExtra(getString(R.string.background_service_broadcast_data_remote))
            val broadcastPath = intent.getStringExtra(getString(R.string.background_service_broadcast_data_path))
            val broadcastPath2 = intent.getStringExtra(getString(R.string.background_service_broadcast_data_path2))
            val path = dir.currentPath
            if (remoteName != broadcastRemote) {
                return
            }

            if (path == broadcastPath) {
                cancelFetchDirectory()
                if (dir.isPathInCache(broadcastPath)) {
                    dir.removePathFromCache(broadcastPath)
                }
                startFetchDirectory(true)
            } else if (broadcastPath != null && dir.isPathInCache(broadcastPath)) {
                dir.removePathFromCache(broadcastPath)
            }

            if (broadcastPath2 == null) {
                return
            }

            if (path == broadcastPath2) {
                cancelFetchDirectory()
                swipeRefreshLayout?.isRefreshing = false
                if (dir.isPathInCache(broadcastPath2)) {
                    dir.removePathFromCache(broadcastPath2)
                }
                startFetchDirectory(true)
            } else if (dir.isPathInCache(broadcastPath2)) {
                dir.removePathFromCache(broadcastPath2)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val args = arguments ?: return
        val ctx = context ?: return
        setHasOptionsMenu(true)

        val remoteArg = args.getParcelable<RemoteItem>(ARG_REMOTE) ?: return
        remote = remoteArg
        remoteName = remoteArg.name ?: return
        pathStack = Stack()
        directoryPosition = HashMap()
        val dir = DirectoryObject()
        directoryObject = dir

        if (savedInstanceState == null) {
            val initialPath = args.getString(ARG_INITIAL_PATH)
            if (!initialPath.isNullOrEmpty()) {
                dir.setPath(initialPath)
                buildStackFromPath(remoteName, initialPath)
            } else {
                dir.setPath("//$remoteName")
            }
        } else {
            val path = savedInstanceState.getString(savedPathKey) ?: return
            dir.setPath(path)
            val savedContent = savedInstanceState.getParcelableArrayList<FileItem>(savedContentKey)
            if (savedContent == null) {
                dir.clear()
            } else {
                dir.setContent(savedContent)
            }

            buildStackFromPath(remoteName, path)
            renameItem = savedInstanceState.getParcelable(savedRenameItemKey)
        }

        val currentTitle = (hostContext as? FragmentActivity)?.title
        originalToolbarTitle = currentTitle?.toString() ?: ""
        setTitle()

        val sharedPreferences = PreferenceManager.getDefaultSharedPreferences(ctx)
        sortOrder = sharedPreferences.getInt(SHARED_PREFS_SORT_ORDER, SortDialog.ALPHA_ASCENDING)
        showThumbnails = sharedPreferences.getBoolean(getString(R.string.pref_key_show_thumbnails), false)
        isDarkTheme = ActivityHelper.isDarkTheme(requireActivity())
        goToDefaultSet = sharedPreferences.getBoolean(getString(R.string.pref_key_go_to_default_set), false)
        val wrapFilenamesKey = getString(R.string.pref_key_wrap_filenames)
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { pref, key ->
            if (wrapFilenamesKey == key) {
                recyclerViewAdapter?.setWrapFileNames(pref.getBoolean(wrapFilenamesKey, true))
            }
        }
        prefChangeListener = listener
        sharedPreferences.registerOnSharedPreferenceChangeListener(listener)
        wrapFilenames = sharedPreferences.getBoolean(getString(R.string.pref_key_wrap_filenames), true)

        if (goToDefaultSet) {
            startAtRoot = sharedPreferences.getBoolean(getString(R.string.pref_key_start_at_root), false)
        }

        rclone = Rclone(ctx)

        isSearchMode = false
        isInMoveMode = false
        is720dp = resources.getBoolean(R.bool.is720dp)
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View? {
        val view = inflater.inflate(R.layout.fragment_file_explorer_list, container, false)
        val currentRemote = remote ?: return view
        val dir = directoryObject ?: return view
        val ctx = hostContext ?: view.context

        if (savedInstanceState != null) {
            startAtRoot = savedInstanceState.getBoolean(savedStartAtBootKey)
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

        searchOptionsBar = view.findViewById(R.id.search_options_bar)
        chipRecursiveSearch = view.findViewById(R.id.chip_recursive_search)
        searchProgress = view.findViewById(R.id.search_progress)
        searchStatusText = view.findViewById(R.id.search_status_text)
        searchDebounceHandler = Handler(Looper.getMainLooper())
        remoteSearchEngine = RemoteSearchEngine(ctx.applicationContext)
        chipRecursiveSearch?.apply {
            isChecked = searchRecursive
            setOnCheckedChangeListener { _, isChecked ->
                searchRecursive = isChecked
                val field = searchBar?.findViewById<EditText>(R.id.search_field)
                val q = field?.text?.toString() ?: ""
                if (isSearchMode) {
                    searchDirContent(q)
                }
            }
        }

        swipeRefreshLayout = view.findViewById(R.id.file_explorer_srl)
        swipeRefreshLayout?.setOnRefreshListener(this)

        val viewContext = view.context

        val recyclerView = view.findViewById<RecyclerView>(R.id.file_explorer_list)
        val layoutManager = LinearLayoutManager(viewContext)
        recyclerViewLinearLayoutManager = layoutManager
        recyclerView.itemAnimator = LandingAnimator()
        recyclerView.layoutManager = layoutManager
        val emptyFolderView = view.findViewById<View>(R.id.empty_folder_view)
        val noSearchResultsView = view.findViewById<View>(R.id.no_search_results_view)
        val adapter = FileExplorerRecyclerViewAdapter(viewContext, emptyFolderView, noSearchResultsView, this)
        recyclerViewAdapter = adapter
        adapter.showThumbnails(showThumbnails)
        adapter.setWrapFileNames(wrapFilenames)
        recyclerView.adapter = adapter

        if (currentRemote.isRemoteType(RemoteItem.SFTP) && !goToDefaultSet && savedInstanceState == null) {
            showSFTPgoToDialog()
        } else {
            if (dir.isDirectoryContentEmpty) {
                startFetchDirectory(false)
                swipeRefreshLayout?.isRefreshing = true
            } else {
                adapter.newData(dir.getDirectoryContent())
            }
        }

        val speedDial = view.findViewById<SpeedDialView>(R.id.fab_fragment_file_explorer_list)
        fab = speedDial
        speedDial.setOverlayLayout(view.findViewById<SpeedDialOverlayLayout>(R.id.fab_overlay))
        speedDial.setOnActionSelectedListener { actionItem ->
            when (actionItem.id) {
                R.id.fab_add_folder -> onCreateNewDirectory()
                R.id.fab_upload -> onUploadFiles()
            }
            false
        }
        val accentColorValue = TypedValue()
        val fabIconTint = if (ctx.theme.resolveAttribute(R.attr.colorPrimary, accentColorValue, true)) {
            accentColorValue.data
        } else {
            ContextCompat.getColor(ctx, R.color.colorAccent)
        }
        speedDial.addActionItem(
            SpeedDialActionItem.Builder(R.id.fab_upload, R.drawable.ic_file_upload)
                .setFabImageTintColor(fabIconTint)
                .setLabel(getString(R.string.fab_upload_files))
                .create()
        )
        speedDial.addActionItem(
            SpeedDialActionItem.Builder(R.id.fab_add_folder, R.drawable.ic_create_new_folder)
                .setFabImageTintColor(fabIconTint)
                .setLabel(getString(R.string.fab_new_folder))
                .create()
        )

        val fragmentActivity = activity
        breadcrumbView = fragmentActivity?.findViewById(R.id.breadcrumb_view)
        breadcrumbView?.apply {
            setOnClickListener(this@FileExplorerFragment)
            visibility = View.VISIBLE
            clearCrumbs()
            val crumbTitle = currentRemote.displayName ?: remoteName
            addCrumb(crumbTitle, "//$remoteName")
            if (savedInstanceState != null && dir.currentPath != "//$remoteName") {
                buildBreadCrumbsFromPath(dir.currentPath)
            }
        }

        searchBar = fragmentActivity?.findViewById(R.id.search_bar)
        searchButton = fragmentActivity?.findViewById(R.id.searchButton)
        searchButton?.apply {
            setOnClickListener { searchClicked() }
            visibility = View.VISIBLE
        }

        searchClear = fragmentActivity?.findViewById(R.id.search_clear)
        searchClear?.setOnClickListener {
            val searchField = searchBar?.findViewById<EditText>(R.id.search_field) ?: return@setOnClickListener
            if (searchField.text.toString().isEmpty()) {
                searchClicked()
            } else {
                searchDirContent("")
                searchField.setText("")
                activity?.let { act ->
                    val keyboard = act.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                    val focused = act.currentFocus
                    if (keyboard != null && focused != null) {
                        keyboard.hideSoftInputFromWindow(focused.windowToken, InputMethodManager.HIDE_IMPLICIT_ONLY)
                    }
                }
            }
        }

        view.findViewById<View>(R.id.background)?.setOnClickListener { onClickOutsideOfView() }

        setBottomBarClickListeners(view)

        if (savedInstanceState != null && savedInstanceState.getBoolean(savedSearchModeKey, false)) {
            searchString = savedInstanceState.getString(savedSearchStringKey)
            searchClicked()
        }

        isRunning = true
        return view
    }

    override fun onStart() {
        super.onStart()
        val dir = directoryObject ?: return
        if (remote == null) return
        registerReceivers()

        if (showThumbnails && !isThumbnailsServiceRunning) {
            try {
                if (thumbnailServerAuth == null || thumbnailServerPort <= 0) {
                    initializeThumbnailParams()
                }
                startThumbnailService()
            } catch (e: IllegalStateException) {
                FLog.e(TAG, "onStart: disabling thumbnails, no port available", e)
                showThumbnails = false
            }
        }

        if (dir.isContentValid) {
            return
        }
        cancelFetchDirectory()
        swipeRefreshLayout?.isRefreshing = true
        startFetchDirectory(true)
    }

    override fun onResume() {
        super.onResume()
        if (remote == null || directoryObject == null) return
        // Ensure top-bar search button stays in sync after Back presses or Activity resumes
        if (isSearchMode) {
            searchBar?.visibility = View.VISIBLE
            searchButton?.visibility = View.INVISIBLE
        } else {
            searchBar?.visibility = View.INVISIBLE
            searchButton?.visibility = View.VISIBLE
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        val dir = directoryObject ?: return
        val adapter = recyclerViewAdapter
        outState.putString(savedPathKey, dir.currentPath)
        outState.putParcelableArrayList(savedContentKey, ArrayList(dir.getDirectoryContent()))
        outState.putBoolean(savedSearchModeKey, isSearchMode)
        outState.putParcelable(savedRenameItemKey, renameItem)
        outState.putBoolean(savedStartAtBootKey, startAtRoot)
        outState.putInt(savedSyncDirectionKey, syncDirection)
        if (isSearchMode) {
            outState.putString(savedSearchStringKey, searchString)
        }
        if (adapter != null && adapter.isInSelectMode()) {
            outState.putParcelableArrayList(savedSelectedItemsKey, ArrayList(adapter.getSelectedItems()))
        }
        if (isInMoveMode) {
            moveList?.let {
                outState.putBoolean(savedIsInMoveModeKey, true)
                outState.putParcelableArrayList(savedSelectedItemsKey, ArrayList(it))
            }
        }
        downloadList?.takeIf { it.isNotEmpty() }?.let {
            outState.putParcelableArrayList(savedDownloadListKey, ArrayList(it))
        }
        moveStartPath?.let {
            outState.putString(savedMoveStartPathKey, it)
        }
        syncRemotePath?.let {
            outState.putString(savedSyncRemotePathKey, it)
        }
        if (LargeParcel.calculateBundleSize(outState) > 250 * 1024) {
            outState.remove(savedContentKey)
        }
    }

    override fun onViewStateRestored(savedInstanceState: Bundle?) {
        super.onViewStateRestored(savedInstanceState)
        if (savedInstanceState == null) return

        val selectedItems = savedInstanceState.getParcelableArrayList<FileItem>(savedSelectedItemsKey)
        val moveMode = savedInstanceState.getBoolean(savedIsInMoveModeKey, false)
        if (!selectedItems.isNullOrEmpty() && !moveMode) {
            recyclerViewAdapter?.setSelectedItems(selectedItems)
            handleFilesSelected()
        }

        if (moveMode) {
            isInMoveMode = true
            moveList = savedInstanceState.getParcelableArrayList(savedSelectedItemsKey)
            recyclerViewAdapter?.setMoveMode(true)
            (hostContext as? FragmentActivity)?.apply {
                title = getString(R.string.select_destination)
                findViewById<View>(R.id.move_bar)?.visibility = View.VISIBLE
            }
            showCancelButtonInToolbar()
            setOptionsMenuVisibility(false)
            fab?.hide()
            fab?.visibility = View.INVISIBLE
            setFabBehaviour(false)
        }
        downloadList = savedInstanceState.getParcelableArrayList(savedDownloadListKey)
        moveStartPath = savedInstanceState.getString(savedMoveStartPathKey)
        syncDirection = savedInstanceState.getInt(savedSyncDirectionKey, -1)
        syncRemotePath = savedInstanceState.getString(savedSyncRemotePathKey)
    }

    private fun setFabBehaviour(enableSnackBarBehaviour: Boolean) {
        val speedDial = fab ?: return
        val params = speedDial.layoutParams as CoordinatorLayout.LayoutParams
        params.behavior = if (enableSnackBarBehaviour) {
            SpeedDialView.ScrollingViewSnackbarBehavior()
        } else {
            SpeedDialView.NoBehavior()
        }
        speedDial.requestLayout()
    }

    private fun setTitle() {
        val currentRemote = remote ?: return
        val title = if (currentRemote.isCrypt) {
            "crypt (${currentRemote.typeReadable})"
        } else {
            currentRemote.typeReadable
        }
        (hostContext as? FragmentActivity)?.title = title
    }

    private fun buildStackFromPath(remoteName: String, path: String) {
        val root = "//$remoteName"
        if (root == path) {
            return
        }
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
            if (slash > 0) {
                val segment = trimmed.substring(0, slash)
                if (segment != "/" && segment != "//" && segment != root) {
                    pathStack.push(segment)
                }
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
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val ctx = hostContext ?: return
        val currentRemote = remote ?: return
        val dir = directoryObject ?: return

        when (requestCode) {
            FILE_PICKER_UPLOAD_RESULT -> if (resultCode == FragmentActivity.RESULT_OK && data != null) {
                @Suppress("UNCHECKED_CAST")
                val result = data.getSerializableExtra(FilePicker.FILE_PICKER_RESULT) as? ArrayList<File> ?: return
                for (file in result) {
                    EphemeralTaskManager.queueUpload(ctx, currentRemote, file.path, dir.currentPath)
                }
            }
            FILE_PICKER_DOWNLOAD_RESULT -> {
                val list = downloadList ?: ArrayList<FileItem>().also { downloadList = it }
                if (resultCode != FragmentActivity.RESULT_OK || data == null) {
                    list.clear()
                    return
                }
                val selectedPath = data.getStringExtra(FilePicker.FILE_PICKER_RESULT) ?: return
                recyclerViewAdapter?.cancelSelection()
                for (downloadItem in list) {
                    EphemeralTaskManager.queueDownload(ctx, currentRemote, downloadItem, selectedPath)
                }
                list.clear()
            }
            FILE_PICKER_SYNC_RESULT -> if (resultCode == FragmentActivity.RESULT_OK && data != null) {
                val path = data.getStringExtra(FilePicker.FILE_PICKER_RESULT) ?: return
                val ephemeralTask = Task(-1).apply {
                    remoteId = currentRemote.name
                    localPath = path
                    direction = syncDirection
                    remotePath = syncRemotePath.orEmpty()
                }
                SyncManager(ctx).queueEphemeral(ephemeralTask)
            }
            STREAMING_INTENT_RESULT -> {
                StreamingService.stopActiveProcess()
                val serveIntent = Intent(context ?: ctx, StreamingService::class.java)
                ctx.stopService(serveIntent)
            }
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onCreateOptionsMenu(menu: Menu, inflater: MenuInflater) {
        super.onCreateOptionsMenu(menu, inflater)
        val currentRemote = remote ?: return
        inflater.inflate(R.menu.file_explorer_folder_menu, menu)
        menuSelectAll = menu.findItem(R.id.action_select_all)
        menuGoTo = menu.findItem(R.id.action_go_to)
        menuLink = menu.findItem(R.id.action_link)
        menuHttpServe = menu.findItem(R.id.action_serve)
        menuEmptyTrash = menu.findItem(R.id.action_empty_trash)

        if (!currentRemote.hasTrashCan()) {
            menu.findItem(R.id.action_empty_trash).isVisible = false
        }
        if (!currentRemote.hasLinkSupport()) {
            menu.findItem(R.id.action_link).isVisible = false
        }
        if (!currentRemote.isRemoteType(RemoteItem.SFTP)) {
            menu.findItem(R.id.action_go_to).isVisible = false
        }
        if (!currentRemote.hasSyncSupport()) {
            menu.findItem(R.id.action_sync).isVisible = false
        }

        if (isInMoveMode || recyclerViewAdapter?.isInSelectMode() == true) {
            setOptionsMenuVisibility(false)
        }
    }

    private fun setOptionsMenuVisibility(setVisible: Boolean) {
        val currentRemote = remote ?: return
        val selectAll = menuSelectAll ?: return
        val goTo = menuGoTo ?: return
        val link = menuLink ?: return
        val httpServe = menuHttpServe ?: return
        val emptyTrash = menuEmptyTrash ?: return

        httpServe.isVisible = setVisible
        selectAll.isVisible = setVisible || !isInMoveMode
        if (currentRemote.hasLinkSupport()) {
            link.isVisible = setVisible
        }
        if (currentRemote.hasTrashCan()) {
            emptyTrash.isVisible = setVisible
        }
        if (currentRemote.isRemoteType(RemoteItem.SFTP)) {
            goTo.isVisible = setVisible
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        val dir = directoryObject ?: return super.onOptionsItemSelected(item)
        return when (item.itemId) {
            R.id.action_sort -> {
                showSortMenu()
                true
            }
            R.id.action_select_all -> {
                recyclerViewAdapter?.toggleSelectAll()
                true
            }
            R.id.action_serve -> {
                serve()
                true
            }
            R.id.action_empty_trash -> {
                emptyTrash()
                true
            }
            R.id.action_link -> {
                runLinkTask(dir.currentPath)
                true
            }
            R.id.action_sync -> {
                showSyncDialog(dir.currentPath)
                true
            }
            R.id.action_go_to -> {
                showSFTPgoToDialog()
                true
            }
            android.R.id.home -> {
                if (isInMoveMode) {
                    cancelMoveClicked()
                } else if (recyclerViewAdapter?.isInSelectMode() == true) {
                    recyclerViewAdapter?.cancelSelection()
                } else {
                    (hostContext as? MainActivity)?.openNavigationDrawer()
                }
                true
            }
            else -> super.onOptionsItemSelected(item)
        }
    }

    private fun serve() {
        if (isAdded && !childFragmentManager.isStateSaved) {
            ServeDialog().show(childFragmentManager, "serve dialog")
        }
    }

    // serve callback
    override fun onServeOptionsSelected(protocol: Int, allowRemoteAccess: Boolean, user: String, password: String) {
        val ctx = hostContext ?: return
        val currentRemote = remote ?: return
        val dir = directoryObject ?: return

        // GH-87: Release old stream
        ctx.stopService(Intent(ctx, StreamingService::class.java))

        val intent = Intent(context ?: ctx, StreamingService::class.java).apply {
            putExtra(StreamingService.SERVE_PATH_ARG, dir.currentPath)
            putExtra(StreamingService.REMOTE_ARG, currentRemote)
            putExtra(StreamingService.SHOW_NOTIFICATION_TEXT, true)
            putExtra(StreamingService.ALLOW_REMOTE_ACCESS, allowRemoteAccess)
            putExtra(StreamingService.AUTHENTICATION_USERNAME, user)
            putExtra(StreamingService.AUTHENTICATION_PASSWORD, password)
        }

        val serveProtocol = when (protocol) {
            Rclone.SERVE_PROTOCOL_HTTP -> StreamingService.SERVE_HTTP
            Rclone.SERVE_PROTOCOL_FTP -> StreamingService.SERVE_FTP
            Rclone.SERVE_PROTOCOL_DLNA -> StreamingService.SERVE_DLNA
            Rclone.SERVE_PROTOCOL_WEBDAV -> StreamingService.SERVE_WEBDAV
            else -> return
        }
        intent.putExtra(StreamingService.SERVE_PROTOCOL, serveProtocol)
        tryStartService(ctx, intent)
    }

    private fun emptyTrash() {
        val ctx = hostContext ?: return
        AlertDialog.Builder(ctx)
            .setMessage(R.string.empty_trash_confirmation)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.ok) { _, _ -> runEmptyTrashTask() }
            .show()
    }

    private fun showSFTPgoToDialog() {
        if (isAdded && !childFragmentManager.isStateSaved) {
            GoToDialog().show(childFragmentManager, "go to dialog")
        }
    }

    /*
     * Swipe to refresh
     */
    override fun onRefresh() {
        cancelFetchDirectory()
        startFetchDirectory(true)
    }

    private fun startThumbnailService() {
        val ctx = hostContext ?: return
        val currentRemote = remote ?: return
        if (RemoteItem.SAFW == currentRemote.type) {
            // safdav also serves files for thumbnails
            return
        }
        val serveIntent = Intent(context ?: ctx, ThumbnailsLoadingService::class.java).apply {
            putExtra(ThumbnailsLoadingService.REMOTE_ARG, currentRemote)
            putExtra(ThumbnailsLoadingService.HIDDEN_PATH, thumbnailServerAuth)
            putExtra(ThumbnailsLoadingService.SERVER_PORT, thumbnailServerPort)
        }
        tryStartService(ctx, serveIntent)
        isThumbnailsServiceRunning = true
    }

    private fun initializeThumbnailParams() {
        val random = SecureRandom()
        val values = ByteArray(16)
        random.nextBytes(values)
        thumbnailServerAuth = Base64.encodeToString(values, Base64.NO_PADDING or Base64.NO_WRAP or Base64.URL_SAFE)
        thumbnailServerPort = allocatePort(29179, true)
    }

    private fun searchClicked() {
        val keyboard = activity?.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        val bar = searchBar ?: return
        val button = searchButton ?: return

        if (isSearchMode) {
            cancelRecursiveSearch()
            bar.visibility = View.INVISIBLE
            button.visibility = View.VISIBLE
            searchOptionsBar?.visibility = View.GONE
            recursiveSearchResults.clear()
            recursiveParentPaths.clear()
            recyclerViewAdapter?.clearRelativeParentPaths()
            searchDirContent("")
            bar.findViewById<EditText>(R.id.search_field)?.setText("")
            recyclerViewAdapter?.setSearchMode(false)
            isSearchMode = false
        } else {
            bar.visibility = View.VISIBLE
            button.visibility = View.INVISIBLE
            searchOptionsBar?.visibility = View.VISIBLE
            searchStatusText?.text = ""
            recyclerViewAdapter?.setSearchMode(true)
            isSearchMode = true
            val search = bar.findViewById<EditText>(R.id.search_field)
            search?.requestFocus()
            if (search != null) {
                keyboard?.showSoftInput(search, InputMethodManager.SHOW_IMPLICIT)
            }
        }
    }

    private fun showOpenAsDialog(fileItem: FileItem) {
        if (isAdded && !childFragmentManager.isStateSaved) {
            OpenAsDialog()
                .setFileItem(fileItem)
                .show(childFragmentManager, "open as")
        }
    }

    /*
     * Open As dialog callbacks
     */
    override fun onClickText(fileItem: FileItem?) {
        fileItem?.let { runDownloadAndOpen(it, OPEN_AS_TEXT) }
    }

    override fun onClickAudio(fileItem: FileItem?) {
        fileItem?.let { runStreamTask(it, STREAM_OPEN_AS_AUDIO) }
    }

    override fun onClickVideo(fileItem: FileItem?) {
        fileItem?.let { runStreamTask(it, STREAM_OPEN_AS_VIDEO) }
    }

    override fun onClickImage(fileItem: FileItem?) {
        fileItem?.let { runDownloadAndOpen(it, OPEN_AS_IMAGE) }
    }

    private fun showFileProperties(fileItem: FileItem) {
        val currentRemote = remote ?: return
        val dialog = FilePropertiesDialog()
            .setFile(fileItem)
            .setRemote(currentRemote)
        if (currentRemote.isCrypt) {
            dialog.withHashCalculations(false)
        }
        if (isAdded && !childFragmentManager.isStateSaved) {
            dialog.show(childFragmentManager, "file properties")
        }
    }

    private fun setBottomBarClickListeners(view: View) {
        view.findViewById<View>(R.id.file_download).setOnClickListener {
            downloadList = ArrayList(recyclerViewAdapter?.getSelectedItems() ?: emptyList())
            downloadFiles()
        }

        view.findViewById<View>(R.id.file_move).setOnClickListener {
            moveFiles(recyclerViewAdapter?.getSelectedItems() ?: emptyList())
        }

        view.findViewById<View>(R.id.file_rename).setOnClickListener {
            val selected = recyclerViewAdapter?.getSelectedItems() ?: emptyList()
            if (selected.isNotEmpty()) {
                renameItem = selected[0]
                renameFiles()
            }
        }

        view.findViewById<View>(R.id.file_delete).setOnClickListener {
            deleteFiles(recyclerViewAdapter?.getSelectedItems() ?: emptyList())
        }
        view.findViewById<View>(R.id.cancel_move).setOnClickListener { cancelMoveClicked() }
        view.findViewById<View>(R.id.select_move).setOnClickListener { moveLocationSelected() }
        view.findViewById<View>(R.id.new_folder).setOnClickListener { onCreateNewDirectory() }

        val searchField = searchBar?.findViewById<EditText>(R.id.search_field) ?: return
        searchField.setOnEditorActionListener { v, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                val q = v.text.toString()
                if (searchRecursive && q.trim().isNotEmpty()) {
                    startRecursiveSearch(q)
                }
                true
            } else {
                false
            }
        }
        searchTextWatcher?.let { searchField.removeTextChangedListener(it) }
        val watcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                searchDirContent(s?.toString() ?: "")
            }
            override fun afterTextChanged(s: Editable?) {}
        }
        searchTextWatcher = watcher
        searchField.addTextChangedListener(watcher)
    }

    private fun cancelRecursiveSearch() {
        searchGeneration++
        pendingSearchRunnable?.let { searchDebounceHandler?.removeCallbacks(it) }
        pendingSearchRunnable = null
        searchFlushRunnable?.let { searchDebounceHandler?.removeCallbacks(it) }
        searchFlushRunnable = null
        synchronized(pendingSearchMatches) {
            pendingSearchMatches.clear()
        }
        hasFlushedRecursiveBatch = false
        remoteSearchEngine?.cancel()
        searchProgress?.visibility = View.GONE
    }

    private fun flushPendingSearchMatches(generation: Long) {
        val handler = searchDebounceHandler ?: return
        searchFlushRunnable?.let { handler.removeCallbacks(it) }
        searchFlushRunnable = null

        val batch: List<Pair<FileItem, String>>
        synchronized(pendingSearchMatches) {
            if (pendingSearchMatches.isEmpty()) return
            batch = ArrayList(pendingSearchMatches)
            pendingSearchMatches.clear()
        }
        if (!isAdded || !isSearchMode || generation != searchGeneration) {
            return
        }
        val newItems = ArrayList<FileItem>(batch.size)
        for ((item, parentPath) in batch) {
            recursiveSearchResults.add(item)
            newItems.add(item)
            if (parentPath.isNotEmpty()) {
                recursiveParentPaths[item.path] = parentPath
            }
        }
        val adapter = recyclerViewAdapter
        adapter?.setRelativeParentPaths(recursiveParentPaths)
        if (!hasFlushedRecursiveBatch) {
            hasFlushedRecursiveBatch = true
            adapter?.newData(ArrayList(recursiveSearchResults))
        } else {
            adapter?.appendData(newItems)
        }
        searchStatusText?.text = getString(R.string.search_match_count, recursiveSearchResults.size)
    }

    private fun searchDirContent(search: String) {
        val dir = directoryObject ?: return
        val adapter = recyclerViewAdapter ?: return
        val content = dir.getDirectoryContent()
        val currentShown = adapter.getCurrentContent()

        searchString = search
        cancelRecursiveSearch()

        if (search.trim().isEmpty()) {
            recursiveSearchResults.clear()
            recursiveParentPaths.clear()
            adapter.clearRelativeParentPaths()
            searchStatusText?.text = ""
            if (currentShown != content) {
                adapter.newData(content)
            }
            return
        }

        // 1. Instant local match for current folder
        val lowerSearch = search.lowercase()
        val results = content.filter { item ->
            item.name.lowercase().contains(lowerSearch)
        }
        adapter.clearRelativeParentPaths()
        if (currentShown != results) {
            adapter.newData(results)
        }

        // 2. Debounced recursive search via rclone lsjson --recursive
        if (searchRecursive && isSearchMode) {
            searchStatusText?.setText(R.string.search_recursive_pending)
            val runnable = Runnable { startRecursiveSearch(search) }
            pendingSearchRunnable = runnable
            searchDebounceHandler?.postDelayed(runnable, 400)
        } else {
            searchStatusText?.text = getString(R.string.search_match_count, results.size)
        }
    }

    private fun startRecursiveSearch(query: String) {
        val engine = remoteSearchEngine ?: return
        val currentRemote = remote ?: return
        val dir = directoryObject ?: return
        if (hostContext == null || !isAdded || query.trim().isEmpty()) {
            return
        }
        pendingSearchRunnable?.let { searchDebounceHandler?.removeCallbacks(it) }
        pendingSearchRunnable = null

        recursiveSearchResults.clear()
        recursiveParentPaths.clear()
        synchronized(pendingSearchMatches) {
            pendingSearchMatches.clear()
        }
        hasFlushedRecursiveBatch = false
        val generation = ++searchGeneration
        searchProgress?.visibility = View.VISIBLE
        searchStatusText?.setText(R.string.search_recursive_running)

        val options = RemoteSearchEngine.SearchOptions(
            query,
            RemoteSearchEngine.ItemFilter.BOTH,
            RemoteSearchEngine.DEFAULT_MAX_TOTAL,
            RemoteSearchEngine.DEFAULT_MAX_TOTAL,
            RemoteSearchEngine.DEFAULT_TIMEOUT_SECONDS
        )

        engine.searchDirectory(
            currentRemote,
            dir.currentPath,
            startAtRoot,
            options,
            object : RemoteSearchEngine.SearchCallback {
                override fun onMatch(item: FileItem, relativeParentPath: String) {
                    val handler = searchDebounceHandler ?: return
                    synchronized(pendingSearchMatches) {
                        pendingSearchMatches.add(item to relativeParentPath)
                    }
                    handler.post {
                        if (!isAdded || !isSearchMode || generation != searchGeneration) {
                            return@post
                        }
                        if (searchFlushRunnable == null) {
                            val flush = Runnable { flushPendingSearchMatches(generation) }
                            searchFlushRunnable = flush
                            handler.postDelayed(flush, 120L)
                        }
                    }
                }

                override fun onRemoteComplete(outcome: RemoteSearchEngine.RemoteSearchOutcome) {
                    val handler = searchDebounceHandler ?: return
                    handler.post {
                        if (!isAdded || !isSearchMode || generation != searchGeneration) {
                            return@post
                        }
                        flushPendingSearchMatches(generation)
                        searchProgress?.visibility = View.GONE
                        searchStatusText?.text = when {
                            outcome.timedOut -> getString(R.string.search_timed_out_partial, outcome.matchCount)
                            outcome.truncated -> getString(R.string.search_capped_results, outcome.matchCount)
                            outcome.errorMessage != null && outcome.matchCount == 0 -> outcome.errorMessage
                            else -> getString(R.string.search_match_count, outcome.matchCount)
                        }
                    }
                }

                override fun onAllComplete(totalMatches: Int, cancelled: Boolean) {
                    val handler = searchDebounceHandler ?: return
                    handler.post {
                        if (!isAdded || cancelled || generation != searchGeneration) {
                            return@post
                        }
                        flushPendingSearchMatches(generation)
                        searchProgress?.visibility = View.GONE
                        if (isSearchMode && totalMatches == 0) {
                            recyclerViewAdapter?.clearRelativeParentPaths()
                            recyclerViewAdapter?.newData(ArrayList())
                            searchStatusText?.setText(R.string.no_search_results)
                        }
                    }
                }
            }
        )
    }

    private fun cancelMoveClicked() {
        val dir = directoryObject ?: return
        val currentRemote = remote ?: return
        setTitle()
        recyclerViewAdapter?.setMoveMode(false)
        isInMoveMode = false
        hideMoveBar()
        fab?.show()
        fab?.visibility = View.VISIBLE
        setFabBehaviour(true)
        showNavDrawerButtonInToolbar()
        setOptionsMenuVisibility(true)
        recyclerViewAdapter?.refreshData()

        val startPath = moveStartPath
        if (startPath != null && startPath != dir.currentPath) {
            cancelFetchDirectory()
            if (dir.isPathInCache(startPath)) {
                dir.restoreFromCache(startPath)
                recyclerViewAdapter?.newData(dir.getDirectoryContent())
            } else {
                dir.setPath(startPath)
                recyclerViewAdapter?.clear()
                startFetchDirectory(true)
            }
            buildStackFromPath(remoteName, startPath)
            breadcrumbView?.apply {
                clearCrumbs()
                addCrumb(currentRemote.displayName ?: remoteName, "//$remoteName")
                if (startPath != "//$remoteName") {
                    buildBreadCrumbsFromPath(dir.currentPath)
                }
            }
            moveStartPath = null
        }
    }

    private fun moveLocationSelected() {
        val ctx = hostContext ?: return
        val currentRemote = remote ?: return
        val dir = directoryObject ?: return
        setTitle()
        hideMoveBar()
        fab?.show()
        fab?.visibility = View.VISIBLE
        setFabBehaviour(true)
        setOptionsMenuVisibility(true)
        recyclerViewAdapter?.setMoveMode(false)
        recyclerViewAdapter?.refreshData()
        isInMoveMode = false
        showNavDrawerButtonInToolbar()
        val list = moveList
        if (list.isNullOrEmpty()) {
            Toasty.error(ctx, getString(R.string.error_moving_file), Toast.LENGTH_SHORT, true).show()
            list?.clear()
            moveStartPath = null
            return
        }
        for (moveItem in list) {
            val oldPath = moveItem.path
            val slash = oldPath.lastIndexOf('/')
            val oldParent = if (slash > 0) oldPath.substring(0, slash) else "//$remoteName"
            EphemeralTaskManager.queueMove(ctx, currentRemote, dir.currentPath, moveItem, oldParent)
        }
        Toasty.info(ctx, getString(R.string.moving_info), Toast.LENGTH_SHORT, true).show()
        list.clear()
        moveStartPath = null
    }

    private fun showCancelButtonInToolbar() {
        (hostContext as? AppCompatActivity)?.supportActionBar?.apply {
            setDisplayHomeAsUpEnabled(true)
            setHomeAsUpIndicator(R.drawable.ic_cancel)
        }
    }

    private fun showNavDrawerButtonInToolbar() {
        (hostContext as? AppCompatActivity)?.supportActionBar?.apply {
            setDisplayHomeAsUpEnabled(true)
            setHomeAsUpIndicator(R.drawable.ic_menu)
        }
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

    /*
     * Sort Dialog callback
     */
    override fun onPositiveButtonClick(sortById: Int, sortOrderId: Int) {
        if (directoryObject?.isDirectoryContentEmpty == false) {
            sortSelected(sortById, sortOrderId)
        }
    }

    private fun sortSelected(sortById: Int, sortOrderId: Int) {
        val dir = directoryObject ?: return
        val adapter = recyclerViewAdapter ?: return
        val ctx = hostContext ?: return
        val directoryContent = dir.getDirectoryContent().toMutableList()

        when (sortById) {
            R.id.radio_sort_name -> if (sortOrderId == R.id.radio_sort_ascending) {
                Collections.sort(directoryContent, FileComparators.SortAlphaAscending())
                sortOrder = SortDialog.ALPHA_ASCENDING
            } else {
                Collections.sort(directoryContent, FileComparators.SortAlphaDescending())
                sortOrder = SortDialog.ALPHA_DESCENDING
            }
            R.id.radio_sort_date -> if (sortOrderId == R.id.radio_sort_ascending) {
                Collections.sort(directoryContent, FileComparators.SortModTimeAscending())
                sortOrder = SortDialog.MOD_TIME_ASCENDING
            } else {
                Collections.sort(directoryContent, FileComparators.SortModTimeDescending())
                sortOrder = SortDialog.MOD_TIME_DESCENDING
            }
            R.id.radio_sort_size -> if (sortOrderId == R.id.radio_sort_ascending) {
                Collections.sort(directoryContent, FileComparators.SortSizeAscending())
                sortOrder = SortDialog.SIZE_ASCENDING
            } else {
                Collections.sort(directoryContent, FileComparators.SortSizeDescending())
                sortOrder = SortDialog.SIZE_DESCENDING
            }
        }
        dir.setContent(directoryContent)

        if (isSearchMode) {
            val searchResult = adapter.getCurrentContent()
            val sortedSearch = if (searchRecursive) {
                val comparator = when (sortOrder) {
                    SortDialog.MOD_TIME_DESCENDING -> FileComparators.SortModTimeDescending()
                    SortDialog.MOD_TIME_ASCENDING -> FileComparators.SortModTimeAscending()
                    SortDialog.SIZE_DESCENDING -> FileComparators.SortSizeDescending()
                    SortDialog.SIZE_ASCENDING -> FileComparators.SortSizeAscending()
                    SortDialog.ALPHA_DESCENDING -> FileComparators.SortAlphaDescending()
                    else -> FileComparators.SortAlphaAscending()
                }
                searchResult.toMutableList().also { Collections.sort(it, comparator) }
            } else {
                val searchSet = searchResult.toSet()
                directoryContent.filter { searchSet.contains(it) }
            }
            adapter.updateSortedData(sortedSearch)
        } else {
            adapter.updateSortedData(directoryContent)
        }
        if (sortOrder > 0) {
            PreferenceManager.getDefaultSharedPreferences(ctx)
                .edit()
                .putInt(SHARED_PREFS_SORT_ORDER, sortOrder)
                .apply()
        }
    }

    private fun sortDirectory() {
        val dir = directoryObject ?: return
        val directoryContent = dir.getDirectoryContent().toMutableList()
        when (sortOrder) {
            SortDialog.MOD_TIME_DESCENDING -> {
                Collections.sort(directoryContent, FileComparators.SortModTimeDescending())
                sortOrder = SortDialog.MOD_TIME_DESCENDING
            }
            SortDialog.MOD_TIME_ASCENDING -> {
                Collections.sort(directoryContent, FileComparators.SortModTimeAscending())
                sortOrder = SortDialog.MOD_TIME_ASCENDING
            }
            SortDialog.SIZE_DESCENDING -> {
                Collections.sort(directoryContent, FileComparators.SortSizeDescending())
                sortOrder = SortDialog.SIZE_DESCENDING
            }
            SortDialog.SIZE_ASCENDING -> {
                Collections.sort(directoryContent, FileComparators.SortSizeAscending())
                sortOrder = SortDialog.SIZE_ASCENDING
            }
            SortDialog.ALPHA_DESCENDING -> {
                Collections.sort(directoryContent, FileComparators.SortAlphaDescending())
                sortOrder = SortDialog.ALPHA_DESCENDING
            }
            else -> {
                Collections.sort(directoryContent, FileComparators.SortAlphaAscending())
                sortOrder = SortDialog.ALPHA_ASCENDING
            }
        }
        dir.setContent(directoryContent)
    }

    private fun onClickOutsideOfView() {
        val adapter = recyclerViewAdapter ?: return
        if (adapter.isInSelectMode()) {
            adapter.cancelSelection()
        } else if (adapter.isInMoveMode()) {
            cancelMoveClicked()
        }
    }

    override fun onAttach(context: Context) {
        super.onAttach(context)
        hostContext = context
        isRunning = true
    }

    override fun onStop() {
        super.onStop()
        val ctx = hostContext
        if (ctx != null) {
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
    }

    override fun onDestroyView() {
        searchTextWatcher?.let { watcher ->
            searchBar?.findViewById<EditText>(R.id.search_field)?.removeTextChangedListener(watcher)
        }
        searchTextWatcher = null
        cancelRecursiveSearch()
        recyclerViewAdapter = null
        recyclerViewLinearLayoutManager = null
        swipeRefreshLayout = null
        fab = null
        searchOptionsBar = null
        chipRecursiveSearch = null
        searchProgress = null
        searchStatusText = null
        searchClear = null
        super.onDestroyView()
    }

    override fun onDetach() {
        super.onDetach()
        cancelRecursiveSearch()
        cancelFetchDirectory()
        val currentActivity = hostContext as? FragmentActivity
        val activeFragment = currentActivity?.supportFragmentManager?.findFragmentById(R.id.flFragment)
        // Only clear shared Activity toolbar views if no replacement FileExplorerFragment is now active
        if (activeFragment == null || activeFragment === this || activeFragment !is FileExplorerFragment) {
            breadcrumbView?.clearCrumbs()
            breadcrumbView?.visibility = View.GONE
            searchBar?.visibility = View.INVISIBLE
            searchButton?.visibility = View.INVISIBLE
            currentActivity?.title = originalToolbarTitle
            showNavDrawerButtonInToolbar()
        }
        val ctx = hostContext
        val listener = prefChangeListener
        if (listener != null && ctx != null) {
            PreferenceManager.getDefaultSharedPreferences(ctx)
                .unregisterOnSharedPreferenceChangeListener(listener)
        }
        prefChangeListener = null
        isRunning = false
        hostContext = null
    }

    override fun onDestroy() {
        super.onDestroy()
        backgroundExecutor.shutdown()
    }

    fun onBackButtonPressed(): Boolean {
        val adapter = recyclerViewAdapter ?: return false
        val dir = directoryObject ?: return false
        val speedDial = fab
        if (adapter.isInSelectMode()) {
            adapter.cancelSelection()
            showNavDrawerButtonInToolbar()
            return true
        } else if (isSearchMode) {
            searchClicked()
            return true
        } else if (speedDial?.isOpen == true) {
            speedDial.close(true)
            return true
        } else if (pathStack.isEmpty()) {
            return false
        }
        if (!isSearchMode) {
            searchButton?.visibility = View.VISIBLE
        }
        if (!isInMoveMode && !adapter.isInSelectMode()) {
            speedDial?.show()
        }
        cancelFetchDirectory()
        swipeRefreshLayout?.isRefreshing = false
        breadcrumbView?.removeLastCrumb()
        val path = pathStack.pop()
        adapter.clear()
        if (!dir.isContentValid(path)) {
            swipeRefreshLayout?.isRefreshing = true
            dir.restoreFromCache(path)
            sortDirectory()
            adapter.newData(dir.getDirectoryContent())
            directoryPosition[dir.currentPath]?.let { pos ->
                recyclerViewLinearLayoutManager?.scrollToPositionWithOffset(pos, 10)
            }
            startFetchDirectory(true)
        } else if (dir.isPathInCache(path)) {
            dir.restoreFromCache(path)
            sortDirectory()
            adapter.newData(dir.getDirectoryContent())
            directoryPosition[dir.currentPath]?.let { pos ->
                recyclerViewLinearLayoutManager?.scrollToPositionWithOffset(pos, 10)
            }
        } else {
            dir.setPath(path)
            startFetchDirectory(false)
        }
        return true
    }

    override fun onFileClicked(fileItem: FileItem) {
        val type = fileItem.mimeType
        if (type != null && (type.startsWith("video/") || type.startsWith("audio/"))) {
            runStreamTask(fileItem, -1)
        } else {
            runDownloadAndOpen(fileItem, -1)
        }
    }

    override fun onDirectoryClicked(fileItem: FileItem, position: Int) {
        val dir = directoryObject ?: return
        val currentRemote = remote ?: return
        directoryPosition[dir.currentPath] = position
        val wasRecursiveSearch = isSearchMode && searchRecursive
        if (wasRecursiveSearch) {
            buildStackFromPath(remoteName, fileItem.path)
            breadcrumbView?.apply {
                clearCrumbs()
                addCrumb(currentRemote.displayName ?: remoteName, "//$remoteName")
                val hasLeadingSlash = fileItem.path.startsWith("/") && !fileItem.path.startsWith("//")
                val segments = fileItem.path.split("/")
                val built = StringBuilder(if (hasLeadingSlash) "/" else "")
                for (segment in segments) {
                    if (segment.isEmpty()) continue
                    if (built.isNotEmpty() && !built.endsWith("/")) built.append("/")
                    built.append(segment)
                    addCrumb(segment, built.toString())
                }
            }
        } else {
            breadcrumbView?.addCrumb(fileItem.name, fileItem.path)
            pathStack.push(dir.currentPath)
        }
        swipeRefreshLayout?.isRefreshing = true
        if (!isInMoveMode && recyclerViewAdapter?.isInSelectMode() != true) {
            fab?.show()
        }

        if (isSearchMode) {
            searchClicked()
        }

        cancelFetchDirectory()

        if (!dir.isContentValid(fileItem.path)) {
            swipeRefreshLayout?.isRefreshing = true
            dir.restoreFromCache(fileItem.path)
            sortDirectory()
            recyclerViewAdapter?.newData(dir.getDirectoryContent())
            startFetchDirectory(true)
        } else if (dir.isPathInCache(fileItem.path)) {
            dir.restoreFromCache(fileItem.path)
            sortDirectory()
            recyclerViewAdapter?.newData(dir.getDirectoryContent())
            swipeRefreshLayout?.isRefreshing = false
        } else {
            dir.setPath(fileItem.path)
            recyclerViewAdapter?.clear()
            startFetchDirectory(false)
        }
    }

    override fun onFilesSelected() {
        handleFilesSelected()
    }

    private fun handleFilesSelected() {
        val adapter = recyclerViewAdapter ?: return
        val numOfSelected = adapter.getNumberOfSelectedItems()
        val act = hostContext as? FragmentActivity ?: return

        if (numOfSelected > 0) {
            act.title = "$numOfSelected ${getString(R.string.selected)}"
            showBottomBar()
            fab?.hide()
            fab?.visibility = View.INVISIBLE
            setFabBehaviour(false)
            setOptionsMenuVisibility(false)
            showCancelButtonInToolbar()
            val renameBtn = act.findViewById<View>(R.id.file_rename)
            if (numOfSelected > 1) {
                renameBtn?.alpha = .5f
                renameBtn?.isClickable = false
            } else {
                renameBtn?.alpha = 1f
                renameBtn?.isClickable = true
            }
        }
    }

    override fun onFileDeselected() {
        if (!isInMoveMode && recyclerViewAdapter?.isInSelectMode() != true) {
            setTitle()
            hideBottomBar()
            fab?.show()
            fab?.visibility = View.VISIBLE
            setFabBehaviour(true)
            setOptionsMenuVisibility(true)
            showNavDrawerButtonInToolbar()
        } else {
            handleFilesSelected()
        }
    }

    override fun onFileOptionsClicked(view: View, fileItem: FileItem) {
        showFileMenu(view, fileItem)
    }

    override fun getThumbnailServerParams(): Array<String> {
        return arrayOf("$thumbnailServerAuth/${remote?.name.orEmpty()}", thumbnailServerPort.toString())
    }

    private fun showFileMenu(view: View, fileItem: FileItem) {
        val ctx = hostContext ?: return
        val currentRemote = remote ?: return
        val popupMenu = PopupMenu(ctx, view)
        popupMenu.menuInflater.inflate(R.menu.file_explorer_menu, popupMenu.menu)
        popupMenu.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                R.id.action_file_properties -> showFileProperties(fileItem)
                R.id.action_open_as -> showOpenAsDialog(fileItem)
                R.id.action_serve -> {
                    val serveOptions = resources.getStringArray(R.array.serve_options)
                    AlertDialog.Builder(ctx)
                        .setItems(serveOptions) { _, which ->
                            val intent = Intent(context ?: ctx, StreamingService::class.java)
                            when (which) {
                                0 -> {
                                    intent.putExtra(StreamingService.SERVE_PATH_ARG, fileItem.path)
                                    intent.putExtra(StreamingService.REMOTE_ARG, currentRemote)
                                    intent.putExtra(StreamingService.SERVE_PROTOCOL, StreamingService.SERVE_HTTP)
                                    intent.putExtra(StreamingService.SHOW_NOTIFICATION_TEXT, true)
                                }
                                1 -> {
                                    intent.putExtra(StreamingService.SERVE_PATH_ARG, fileItem.path)
                                    intent.putExtra(StreamingService.REMOTE_ARG, currentRemote)
                                    intent.putExtra(StreamingService.SERVE_PROTOCOL, StreamingService.SERVE_WEBDAV)
                                    intent.putExtra(StreamingService.SHOW_NOTIFICATION_TEXT, true)
                                }
                                else -> return@setItems
                            }
                            // GH-87: Release old server
                            ctx.stopService(Intent(ctx, StreamingService::class.java))
                            tryStartService(ctx, intent)
                        }
                        .setTitle(R.string.pick_a_protocol)
                        .show()
                }
                R.id.action_download -> {
                    downloadList = arrayListOf(fileItem)
                    downloadFiles()
                }
                R.id.action_move -> moveFiles(listOf(fileItem))
                R.id.action_rename -> {
                    renameItem = fileItem
                    renameFiles()
                }
                R.id.action_delete -> deleteFiles(listOf(fileItem))
                R.id.action_link -> runLinkTask(fileItem.path)
                R.id.action_sync -> showSyncDialog(fileItem.path)
                else -> return@setOnMenuItemClickListener false
            }
            true
        }
        if (fileItem.isDir) {
            popupMenu.menu.findItem(R.id.action_open_as).isVisible = false
        } else {
            popupMenu.menu.findItem(R.id.action_sync).isVisible = false
        }
        if (!currentRemote.hasSyncSupport()) {
            // TODO: remove once destination sync is added.
            popupMenu.menu.findItem(R.id.action_sync).isVisible = false
        }
        if (!currentRemote.hasLinkSupport()) {
            popupMenu.menu.findItem(R.id.action_link).isVisible = false
        }
        if (currentRemote.isRemoteType(RemoteItem.LOCAL, RemoteItem.SAFW) || currentRemote.isPathAlias) {
            // TODO: replace with .setTitle(copy) once destination copy is added
            popupMenu.menu.findItem(R.id.action_download).isVisible = false
        }
        popupMenu.show()
    }

    override fun onBreadCrumbClicked(path: String?) {
        if (path == null) return
        val dir = directoryObject ?: return
        val adapter = recyclerViewAdapter ?: return
        if (fab?.isOpen == true) {
            fab?.close(true)
        }
        if (isSearchMode) {
            searchClicked()
        }
        if (!isInMoveMode && !adapter.isInSelectMode()) {
            fab?.show()
        }
        if (dir.currentPath == path) {
            return
        }
        swipeRefreshLayout?.isRefreshing = false
        cancelFetchDirectory()
        dir.setPath(path)
        while (!pathStack.empty() && pathStack.pop() != path) {
            // pop stack until we find path
        }
        breadcrumbView?.removeCrumbsUpTo(path)
        adapter.clear()

        if (!dir.isContentValid(path)) {
            swipeRefreshLayout?.isRefreshing = true
            dir.restoreFromCache(path)
            sortDirectory()
            adapter.newData(dir.getDirectoryContent())
            directoryPosition[dir.currentPath]?.let { pos ->
                recyclerViewLinearLayoutManager?.scrollToPositionWithOffset(pos, 10)
            }
            startFetchDirectory(true)
        } else if (dir.isPathInCache(path)) {
            dir.restoreFromCache(path)
            sortDirectory()
            adapter.newData(dir.getDirectoryContent())
            directoryPosition[dir.currentPath]?.let { pos ->
                recyclerViewLinearLayoutManager?.scrollToPositionWithOffset(pos, 10)
            }
        } else {
            startFetchDirectory(false)
        }
    }

    private fun showSyncDialog(path: String) {
        val ctx = hostContext ?: return
        syncRemotePath = path
        val options = resources.getStringArray(R.array.sync_direction_options)
        AlertDialog.Builder(ctx)
            .setTitle(R.string.select_sync_direction)
            .setItems(options) { _, which ->
                syncDirection = when (which + 1) {
                    SyncDirectionObject.SYNC_REMOTE_TO_LOCAL -> SyncDirectionObject.SYNC_REMOTE_TO_LOCAL
                    SyncDirectionObject.COPY_LOCAL_TO_REMOTE -> SyncDirectionObject.COPY_LOCAL_TO_REMOTE
                    SyncDirectionObject.COPY_REMOTE_TO_LOCAL -> SyncDirectionObject.COPY_REMOTE_TO_LOCAL
                    else -> SyncDirectionObject.SYNC_LOCAL_TO_REMOTE
                }
                val intent = Intent(ctx, FilePicker::class.java).apply {
                    putExtra(FilePicker.FILE_PICKER_PICK_DESTINATION_TYPE, true)
                }
                startActivityForResult(intent, FILE_PICKER_SYNC_RESULT)
            }
            .show()
    }

    private fun showBottomBar() {
        val bottomBar = (hostContext as? FragmentActivity)?.findViewById<View>(R.id.bottom_bar) ?: return
        if (bottomBar.visibility == View.VISIBLE) return
        bottomBar.visibility = View.VISIBLE
        val animation = AnimationUtils.loadAnimation(context, R.anim.fade_in_animation)
        bottomBar.startAnimation(animation)
    }

    private fun hideBottomBar() {
        val bottomBar = (hostContext as? FragmentActivity)?.findViewById<View>(R.id.bottom_bar) ?: return
        if (bottomBar.visibility != View.VISIBLE) return
        val animation = AnimationUtils.loadAnimation(context, R.anim.fade_out_animation)
        bottomBar.startAnimation(animation)
        bottomBar.visibility = View.GONE
    }

    private fun hideMoveBar() {
        val moveBar = (hostContext as? FragmentActivity)?.findViewById<View>(R.id.move_bar) ?: return
        val animation = AnimationUtils.loadAnimation(context, R.anim.fade_out_animation)
        moveBar.startAnimation(animation)
        moveBar.visibility = View.GONE
    }

    private fun deleteFiles(deleteList: List<FileItem>) {
        val ctx = hostContext ?: return
        val currentRemote = remote ?: return
        val dir = directoryObject ?: return
        val title = resources.getQuantityString(R.plurals.delete_x_items, deleteList.size, deleteList.size)
        val builder = AlertDialog.Builder(ctx)
            .setTitle(title)
            .setNegativeButton(resources.getString(R.string.cancel), null)
            .setPositiveButton(resources.getString(R.string.delete)) { _, _ ->
                recyclerViewAdapter?.cancelSelection()
                for (deleteItem in deleteList) {
                    EphemeralTaskManager.queueDelete(ctx, currentRemote, deleteItem, dir.currentPath)
                }
                Toasty.info(ctx, getString(R.string.deleting_info), Toast.LENGTH_SHORT, true).show()
            }
        if (deleteList.size == 1) {
            builder.setMessage(getString(R.string.name_will_be_deleted, deleteList[0].name))
        }
        builder.create().show()
    }

    private fun renameFiles() {
        val item = renameItem ?: return
        if (isAdded && !childFragmentManager.isStateSaved) {
            InputDialog()
                .setTitle(R.string.rename_file)
                .setMessage(R.string.type_new_file_name)
                .setNegativeButton(R.string.cancel)
                .setPositiveButton(R.string.okay_confirmation)
                .setFilledText(item.name)
                .setTag("rename file")
                .show(childFragmentManager, "input dialog")
        }
    }

    private fun downloadFiles() {
        val ctx = hostContext ?: return
        val intent = Intent(ctx, FilePicker::class.java).apply {
            putExtra(FilePicker.FILE_PICKER_PICK_DESTINATION_TYPE, true)
        }
        startActivityForResult(intent, FILE_PICKER_DOWNLOAD_RESULT)
    }

    private fun moveFiles(moveItems: List<FileItem>) {
        val dir = directoryObject ?: return
        if (moveItems.isEmpty()) return
        moveStartPath = dir.currentPath
        moveList = ArrayList(moveItems)
        recyclerViewAdapter?.cancelSelection()
        recyclerViewAdapter?.setMoveMode(true)
        isInMoveMode = true
        showCancelButtonInToolbar()
        (hostContext as? FragmentActivity)?.apply {
            title = getString(R.string.select_destination)
            findViewById<View>(R.id.move_bar)?.visibility = View.VISIBLE
        }
        setOptionsMenuVisibility(false)
        fab?.hide()
        fab?.visibility = View.INVISIBLE
        setFabBehaviour(false)
    }

    private fun onCreateNewDirectory() {
        if (isAdded && !childFragmentManager.isStateSaved) {
            InputDialog()
                .setTitle(R.string.create_new_folder)
                .setMessage(R.string.type_new_folder_name)
                .setNegativeButton(R.string.cancel)
                .setPositiveButton(R.string.okay_confirmation)
                .setTag("new dir")
                .setHint(R.string.hint_new_folder)
                .show(childFragmentManager, "input dialog")
        }
    }

    /*
     * Input Dialog callback
     */
    override fun onPositive(tag: String?, input: String) {
        val dir = directoryObject ?: return
        val value = input
        when (tag) {
            "new dir" -> {
                if (value.trim().isEmpty()) return
                val newDir = if (dir.currentPath == "//$remoteName") value else "${dir.currentPath}/$value"
                runMakeDirectoryTask(newDir)
            }
            "rename file" -> {
                val item = renameItem ?: return
                val trimmed = value.trim()
                if (trimmed.isEmpty() || trimmed == "." || trimmed == ".." || trimmed.contains('/') || trimmed.contains('\\')) {
                    renameItem = null
                    return
                }
                if (item.name == trimmed) return
                recyclerViewAdapter?.cancelSelection()
                val parent = item.path.substringBeforeLast('/', "")
                val newFilePath = if (parent.isEmpty()) trimmed else "$parent/$trimmed"
                runRenameFileTask(item.path, newFilePath)
                renameItem = null
            }
        }
    }

    private fun onUploadFiles() {
        val ctx = hostContext ?: return
        startActivityForResult(Intent(ctx, FilePicker::class.java), FILE_PICKER_UPLOAD_RESULT)
    }

    /*
     * Go To Dialog Callback
     */
    override fun onRootClicked(isSetAsDefault: Boolean) {
        val ctx = hostContext ?: return
        val dir = directoryObject ?: return
        startAtRoot = true
        dir.clear()
        dir.setPath("//$remoteName")
        swipeRefreshLayout?.isRefreshing = true
        startFetchDirectory(false)

        val editor = PreferenceManager.getDefaultSharedPreferences(ctx).edit()
        if (isSetAsDefault) {
            editor.putBoolean(getString(R.string.pref_key_go_to_default_set), true)
            editor.putBoolean(getString(R.string.pref_key_start_at_root), true)
        } else {
            editor.putBoolean(getString(R.string.pref_key_go_to_default_set), false)
        }
        editor.apply()
    }

    /*
     * Go To Dialog Callback
     */
    override fun onHomeClicked(isSetAsDefault: Boolean) {
        val ctx = hostContext ?: return
        val dir = directoryObject ?: return
        startAtRoot = false
        dir.clear()
        dir.setPath("//$remoteName")
        swipeRefreshLayout?.isRefreshing = true
        startFetchDirectory(false)

        val editor = PreferenceManager.getDefaultSharedPreferences(ctx).edit()
        if (isSetAsDefault) {
            editor.putBoolean(getString(R.string.pref_key_go_to_default_set), true)
            editor.putBoolean(getString(R.string.pref_key_start_at_root), false)
        } else {
            editor.putBoolean(getString(R.string.pref_key_go_to_default_set), false)
        }
        editor.apply()
    }

    /***********************************************************************************************
     * Background task methods
     ***********************************************************************************************/

    private fun cancelFetchDirectory() {
        fetchDirectoryCancelled?.set(true)
        fetchDirectoryFuture?.cancel(true)
        fetchDirectoryFuture = null
        fetchDirectoryCancelled = null
        swipeRefreshLayout?.isRefreshing = false
    }

    private fun startFetchDirectory(silentFetch: Boolean) {
        val currentRemote = remote ?: return
        val dir = directoryObject ?: return
        val rc = rclone ?: return
        if (backgroundExecutor.isShutdown) return
        val cancelled = AtomicBoolean(false)
        fetchDirectoryCancelled = cancelled
        swipeRefreshLayout?.isRefreshing = true
        val targetPath = dir.currentPath
        val useStartAtRoot = startAtRoot

        fetchDirectoryFuture = backgroundExecutor.submit {
            val fileItems = rc.getDirectoryContent(currentRemote, targetPath, useStartAtRoot)
            mainHandler.post {
                if (cancelled.get() || !isAdded || view == null) {
                    swipeRefreshLayout?.isRefreshing = false
                    return@post
                }
                swipeRefreshLayout?.isRefreshing = false
                val ctx = context ?: return@post
                val resolvedItems = if (fileItems == null) {
                    if (silentFetch) {
                        return@post
                    }
                    Toasty.error(ctx, getString(R.string.error_getting_dir_content), Toast.LENGTH_SHORT, true).show()
                    ArrayList()
                } else {
                    fileItems
                }

                dir.setContent(resolvedItems)
                sortDirectory()

                val currentQuery = searchString
                if (isSearchMode && currentQuery != null) {
                    searchDirContent(currentQuery)
                } else {
                    val adapter = recyclerViewAdapter
                    if (adapter != null) {
                        if (silentFetch) {
                            adapter.updateData(dir.getDirectoryContent())
                        } else {
                            adapter.newData(dir.getDirectoryContent())
                        }
                    }
                }
            }
        }
    }

    private fun runRenameFileTask(oldFileName: String, newFileName: String) {
        val currentRemote = remote ?: return
        val dir = directoryObject ?: return
        val rc = rclone ?: return
        val pathWhenTaskStarted = dir.currentPath
        if (backgroundExecutor.isShutdown) return
        swipeRefreshLayout?.isRefreshing = true

        backgroundExecutor.execute {
            val result = rc.moveTo(currentRemote, oldFileName, newFileName)
            mainHandler.post {
                val ctx = hostContext
                if (!isRunning || ctx == null) return@post
                if (result) {
                    Toasty.success(ctx, getString(R.string.file_renamed_success), Toast.LENGTH_SHORT, true).show()
                } else {
                    Toasty.error(ctx, getString(R.string.error_moving_file), Toast.LENGTH_SHORT, true).show()
                }
                if (pathWhenTaskStarted != dir.currentPath) {
                    dir.removePathFromCache(pathWhenTaskStarted)
                    return@post
                }
                cancelFetchDirectory()
                swipeRefreshLayout?.isRefreshing = false
                startFetchDirectory(true)
            }
        }
    }

    private fun runMakeDirectoryTask(newDir: String) {
        val currentRemote = remote ?: return
        val dir = directoryObject ?: return
        val rc = rclone ?: return
        val pathWhenTaskStarted = dir.currentPath
        if (backgroundExecutor.isShutdown) return
        swipeRefreshLayout?.isRefreshing = true

        backgroundExecutor.execute {
            val result = rc.makeDirectory(currentRemote, newDir)
            mainHandler.post {
                val ctx = hostContext
                if (!isRunning || ctx == null) return@post
                if (result) {
                    Toasty.success(ctx, getString(R.string.make_directory_success), Toast.LENGTH_SHORT, true).show()
                } else {
                    Toasty.error(ctx, getString(R.string.error_mkdir), Toast.LENGTH_SHORT, true).show()
                }
                if (pathWhenTaskStarted != dir.currentPath) {
                    dir.removePathFromCache(pathWhenTaskStarted)
                    return@post
                }
                swipeRefreshLayout?.isRefreshing = false
                cancelFetchDirectory()
                startFetchDirectory(true)
            }
        }
    }

    private fun runDownloadAndOpen(fileItem: FileItem, openAs: Int) {
        val currentRemote = remote ?: return
        val rc = rclone ?: return
        val cancelled = AtomicBoolean(false)
        val processRef = AtomicReference<Process?>(null)

        val loadingDialog = LoadingDialog()
            .setCanCancel(false)
            .setTitle(getString(R.string.loading_file))
            .setNegativeButton(resources.getString(R.string.cancel))
            .setOnNegativeListener(object : LoadingDialog.OnNegative {
                override fun onNegative() {
                    cancelled.set(true)
                    processRef.get()?.destroy()
                }
            })
        if (backgroundExecutor.isShutdown) return
        if (isAdded && !childFragmentManager.isStateSaved) {
            loadingDialog.show(childFragmentManager, "loading dialog")
        }

        val initialCtx = hostContext ?: return
        val appCtx = initialCtx.applicationContext
        backgroundExecutor.execute {
            val mimeType = fileItem.mimeType
            val extCacheDirs = ContextCompat.getExternalCacheDirs(appCtx)
            if (extCacheDirs.isEmpty() || extCacheDirs[0] == null) {
                mainHandler.post { Dialogs.dismissSilently(loadingDialog) }
                return@execute
            }
            val saveLocation = extCacheDirs[0].absolutePath
            val fileLocation = "$saveLocation/${fileItem.name}"

            val p = rc.downloadFile(currentRemote, fileItem, saveLocation)
            processRef.set(p)
            if (cancelled.get()) {
                p?.destroy()
                mainHandler.post { Dialogs.dismissSilently(loadingDialog) }
                return@execute
            }
            val success = if (p != null) {
                // Drain stdout & stderr concurrently so rclone --stats JSON output never deadlocks waitFor().
                val outDrainer = Thread({
                    try {
                        p.inputStream.use { s ->
                            val buf = ByteArray(4096)
                            while (s.read(buf) != -1) {
                            }
                        }
                    } catch (_: IOException) {
                    }
                }, "rclone-dl-out").apply { isDaemon = true; start() }
                val errDrainer = Thread({
                    try {
                        rc.logErrorOutput(p)
                        p.errorStream.use { s ->
                            val buf = ByteArray(4096)
                            while (s.read(buf) != -1) {
                            }
                        }
                    } catch (_: IOException) {
                    }
                }, "rclone-dl-err").apply { isDaemon = true; start() }
                try {
                    p.waitFor()
                    outDrainer.join(500)
                    errDrainer.join(500)
                    val exit = p.exitValue()
                    exit == 0 && !cancelled.get()
                } catch (e: InterruptedException) {
                    p.destroy()
                    Thread.currentThread().interrupt()
                    if (!cancelled.get()) {
                        FLog.e(TAG, "DownloadAndOpen: error waiting for process", e)
                    }
                    false
                }
            } else {
                false
            }

            mainHandler.post {
                Dialogs.dismissSilently(loadingDialog)
                if (cancelled.get()) return@post
                val activeCtx = hostContext
                if (!success) {
                    File(fileLocation).delete()
                    if (activeCtx != null && isAdded) {
                        Toasty.error(activeCtx, getString(R.string.worker_download_failed), Toast.LENGTH_LONG, true).show()
                    }
                    return@post
                }
                if (activeCtx == null) {
                    FLog.e(TAG, "Cannot provide file %s using dead context", fileLocation)
                    return@post
                }
                if (!isAdded || !lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) || VaultManager.isLocked(activeCtx)) {
                    return@post
                }
                val sharedFileUri = try {
                    FileProvider.getUriForFile(
                        activeCtx,
                        "${BuildConfig.APPLICATION_ID}.fileprovider",
                        File(fileLocation)
                    )
                } catch (e: IllegalArgumentException) {
                    FLog.e(TAG, "FileProvider failed for %s", e, fileLocation)
                    Toasty.error(activeCtx, getString(R.string.worker_download_failed), Toast.LENGTH_SHORT, true).show()
                    return@post
                }
                val intent = Intent(Intent.ACTION_VIEW, sharedFileUri)
                when (openAs) {
                    OPEN_AS_TEXT -> intent.setDataAndType(sharedFileUri, "text/*")
                    OPEN_AS_IMAGE -> intent.setDataAndType(sharedFileUri, "image/*")
                    else -> if (mimeType != null && mimeType != "application/octet-stream") {
                        intent.setDataAndTypeAndNormalize(sharedFileUri, mimeType)
                    } else {
                        intent.setDataAndType(sharedFileUri, "*/*")
                    }
                }
                intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                tryStartActivity(activeCtx, intent)
            }
        }
    }

    private fun runStreamTask(fileItem: FileItem, openAs: Int) {
        val currentRemote = remote ?: return
        val cancelled = AtomicBoolean(false)
        val loadingDialog = LoadingDialog()
            .setCanCancel(false)
            .setTitle(R.string.loading)
            .setNegativeButton(getString(R.string.cancel))
            .setOnNegativeListener(object : LoadingDialog.OnNegative {
                override fun onNegative() {
                    cancelled.set(true)
                    StreamingService.stopActiveProcess()
                    hostContext?.let { it.stopService(Intent(it, StreamingService::class.java)) }
                }
            })
        if (backgroundExecutor.isShutdown) return
        if (isAdded && !childFragmentManager.isStateSaved) {
            loadingDialog.show(childFragmentManager, "loading dialog")
        }

        val initialCtx = hostContext
        if (initialCtx == null) {
            FLog.w(TAG, "StreamTask: could not start stream, context is invalid")
            Dialogs.dismissSilently(loadingDialog)
            return
        }
        val appCtx = initialCtx.applicationContext
        backgroundExecutor.execute {
            val sessionId = streamSessionCounter.getAndIncrement()
            val port = allocatePort(8080, true)
            val serveIntent = Intent(appCtx, StreamingService::class.java).apply {
                putExtra(StreamingService.SERVE_PATH_ARG, fileItem.path)
                putExtra(StreamingService.REMOTE_ARG, currentRemote)
                putExtra(StreamingService.SHOW_NOTIFICATION_TEXT, false)
                putExtra(StreamingService.EXTRA_OPTIMIZE_STREAMING, true)
                putExtra(StreamingService.EXTRA_SESSION_ID, sessionId)
                putExtra(StreamingService.SERVE_PORT, port)
            }
            // GH-87: Release old stream immediately
            StreamingService.stopActiveProcess()
            appCtx.stopService(Intent(appCtx, StreamingService::class.java))
            if (cancelled.get()) {
                mainHandler.post { Dialogs.dismissSilently(loadingDialog) }
                return@execute
            }
            tryStartService(appCtx, serveIntent)
            if (cancelled.get()) {
                StreamingService.stopActiveProcess()
                appCtx.stopService(serveIntent)
                mainHandler.post { Dialogs.dismissSilently(loadingDialog) }
                return@execute
            }

            val uri = Uri.parse("http://127.0.0.1:$port")
                .buildUpon()
                .appendPath(fileItem.name)
                .build()

            val intent = Intent(Intent.ACTION_VIEW)
            when (openAs) {
                STREAM_OPEN_AS_VIDEO -> intent.setDataAndType(uri, "video/*")
                STREAM_OPEN_AS_AUDIO -> intent.setDataAndType(uri, "audio/*")
                else -> {
                    val type = fileItem.mimeType
                    when {
                        type != null && type.startsWith("audio/") -> intent.setDataAndType(uri, "audio/*")
                        type != null && type.startsWith("video/") -> intent.setDataAndType(uri, "video/*")
                        else -> intent.data = uri
                    }
                }
            }

            val request = Request.Builder().url(uri.toString()).head().build()
            var waitTime = 30L * 1000L
            var available = false
            var serveError: String? = null

            while (waitTime > 0 && !cancelled.get() && isRunning && !Thread.currentThread().isInterrupted) {
                StreamingService.getFailureForSession(sessionId)?.let { err ->
                    serveError = err
                    break
                }
                val waitStart = System.nanoTime()
                try {
                    FLog.v(TAG, "StreamTask: HEAD %s", uri.toString())
                    streamHttpClient.newCall(request).execute().use { response ->
                        if (BuildConfig.DEBUG) {
                            val headerFields = response.headers.toMultimap()
                            val headers = headerFields.entries.joinToString(",", "{", "}") { (k, v) -> "$k=$v" }
                            FLog.v(TAG, "StreamTask: Response %s", headers)
                        }
                        if (response.isSuccessful) {
                            available = true
                        }
                    }
                } catch (_: IOException) {
                    FLog.v(TAG, "StreamTask: Server not (yet) online")
                }

                if (available || cancelled.get() || !isRunning) {
                    break
                }
                StreamingService.getFailureForSession(sessionId)?.let { err ->
                    serveError = err
                }
                if (serveError != null) break
                try {
                    Thread.sleep(150)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    break
                }
                val waitEnd = System.nanoTime()
                waitTime -= (waitEnd - waitStart) / 1_000_000L
            }

            mainHandler.post {
                Dialogs.dismissSilently(loadingDialog)
                if (cancelled.get()) {
                    StreamingService.stopActiveProcess()
                    appCtx.stopService(serveIntent)
                    return@post
                }
                val activeCtx = hostContext
                val act = activity
                if (!isRunning || !isAdded || activeCtx == null || act == null ||
                    !lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) ||
                    VaultManager.isLocked(activeCtx)
                ) {
                    FLog.w(TAG, "Streaming failed: user navigated away or vault locked before stream could load")
                    StreamingService.stopActiveProcess()
                    appCtx.stopService(serveIntent)
                    return@post
                }
                if (available) {
                    tryStartActivityForResult(act, intent, STREAMING_INTENT_RESULT)
                } else {
                    val baseMsg = getString(R.string.streaming_task_failed)
                    val msg = if (!serveError.isNullOrBlank()) "$baseMsg\n$serveError" else baseMsg
                    Toasty.error(activeCtx, msg, Toast.LENGTH_LONG, true).show()
                    StreamingService.stopActiveProcess()
                    appCtx.stopService(serveIntent)
                }
            }
        }
    }

    private fun runEmptyTrashTask() {
        val rc = rclone ?: return
        val name = remoteName
        if (backgroundExecutor.isShutdown) return
        backgroundExecutor.execute {
            val result = rc.emptyTrashCan(name)
            mainHandler.post {
                val ctx = hostContext
                if (isRunning && ctx != null) {
                    if (result) {
                        Toasty.success(ctx, getString(R.string.trash_emptied), Toast.LENGTH_SHORT, true).show()
                    } else {
                        Toasty.error(ctx, getString(R.string.error_emptying_trash), Toast.LENGTH_SHORT, true).show()
                    }
                }
            }
        }
    }

    private fun runLinkTask(linkPath: String) {
        val currentRemote = remote ?: return
        val rc = rclone ?: return
        val loadingDialog = LoadingDialog().setTitle(R.string.generating_public_link)
        if (backgroundExecutor.isShutdown) return
        if (isAdded && !childFragmentManager.isStateSaved) {
            loadingDialog.show(childFragmentManager, "loading dialog")
        }

        backgroundExecutor.execute {
            val link = rc.link(currentRemote, linkPath)
            mainHandler.post {
                Dialogs.dismissSilently(loadingDialog)
                val ctx = context ?: return@post

                if (link == null) {
                    Toasty.error(ctx, getString(R.string.error_generating_link), Toast.LENGTH_SHORT, true).show()
                    return@post
                }

                if (!isAdded || !lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) || VaultManager.isLocked(ctx)) {
                    return@post
                }

                if (!childFragmentManager.isStateSaved) {
                    LinkDialog().setLinkUrl(link).show(childFragmentManager, "link dialog")
                }

                val clipboardManager = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return@post
                clipboardManager.setPrimaryClip(ClipData.newPlainText("Copied link", link))
                Toasty.info(ctx, getString(R.string.link_copied_to_clipboard), Toast.LENGTH_SHORT, true).show()
            }
        }
    }
}
