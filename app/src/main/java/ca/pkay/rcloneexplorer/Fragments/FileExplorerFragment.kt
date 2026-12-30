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
import androidx.recyclerview.widget.DefaultItemAnimator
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
import ca.pkay.rcloneexplorer.Items.FavoriteItem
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
import ca.pkay.rcloneexplorer.util.FavoritesRepository
import ca.pkay.rcloneexplorer.ui.ActionBottomSheet
import ca.pkay.rcloneexplorer.util.LargeParcel
import ca.pkay.rcloneexplorer.util.RemoteFileActions
import ca.pkay.rcloneexplorer.workmanager.EphemeralTaskManager
import ca.pkay.rcloneexplorer.workmanager.SyncManager
import com.google.android.material.chip.Chip
import com.google.android.material.floatingactionbutton.FloatingActionButton
import de.felixnuesse.ui.BreadcrumbView
import es.dmoral.toasty.Toasty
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
        const val STREAMING_INTENT_RESULT = RemoteFileActions.STREAMING_INTENT_RESULT
        private const val TAG = "FileExplorerFragment"
        private const val ARG_REMOTE = "remote_param"
        private const val ARG_INITIAL_PATH = "initial_path_param"
        private const val ARG_MOVE_ITEM = "move_item_param"
        private const val SHARED_PREFS_SORT_ORDER = "ca.pkay.rcexplorer.sort_order"
        private const val FILE_PICKER_UPLOAD_RESULT = 186
        private const val FILE_PICKER_DOWNLOAD_RESULT = 204
        private const val FILE_PICKER_SYNC_RESULT = 45

        @JvmStatic
        @JvmOverloads
        fun newInstance(
            remoteItem: RemoteItem,
            initialPath: String? = null,
            moveItem: FileItem? = null
        ): FileExplorerFragment {
            val fragment = FileExplorerFragment()
            val args = Bundle()
            args.putParcelable(ARG_REMOTE, remoteItem)
            if (!initialPath.isNullOrEmpty()) {
                args.putString(ARG_INITIAL_PATH, initialPath)
            }
            if (moveItem != null) {
                args.putParcelable(ARG_MOVE_ITEM, moveItem)
            }
            fragment.arguments = args
            return fragment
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
    @Volatile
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
    private var fab: FloatingActionButton? = null
    private var menuSelectAll: MenuItem? = null
    private var menuGoTo: MenuItem? = null
    private var menuLink: MenuItem? = null
    private var menuHttpServe: MenuItem? = null
    private var menuEmptyTrash: MenuItem? = null
    private var menuFavoriteFolder: MenuItem? = null
    private var favoritedPaths: Set<String> = emptySet()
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
        recyclerView.setHasFixedSize(true)
        recyclerView.itemAnimator = DefaultItemAnimator()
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

        val actionFab = view.findViewById<FloatingActionButton>(R.id.fab_fragment_file_explorer_list)
        fab = actionFab
        actionFab.setOnClickListener {
            val host = activity ?: return@setOnClickListener
            ActionBottomSheet.show(
                context = host,
                titleRes = R.string.action_add,
                items = listOf(
                    ActionBottomSheet.Item(
                        iconRes = R.drawable.ic_file_upload,
                        titleRes = R.string.fab_upload_files,
                        subtitleRes = R.string.upload_files_subtitle
                    ) { onUploadFiles() },
                    ActionBottomSheet.Item(
                        iconRes = R.drawable.ic_create_new_folder,
                        titleRes = R.string.fab_new_folder,
                        subtitleRes = R.string.new_folder_subtitle
                    ) { onCreateNewDirectory() }
                )
            )
        }

        val fragmentActivity = activity
        breadcrumbView = fragmentActivity?.findViewById(R.id.breadcrumb_view)
        breadcrumbView?.apply {
            setOnClickListener(this@FileExplorerFragment)
            visibility = View.VISIBLE
            clearCrumbs()
            val crumbTitle = currentRemote.displayName ?: remoteName
            addCrumb(crumbTitle, "//$remoteName")
            if (dir.currentPath != "//$remoteName") {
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
            val savedQuery = savedInstanceState.getString(savedSearchStringKey).orEmpty()
            searchString = savedQuery
            searchClicked()
            if (savedQuery.isNotEmpty()) {
                val field = searchBar?.findViewById<EditText>(R.id.search_field)
                val watcher = searchTextWatcher
                if (watcher != null) field?.removeTextChangedListener(watcher)
                field?.setText(savedQuery)
                if (watcher != null) field?.addTextChangedListener(watcher)
                searchDirContent(savedQuery)
            }
        }

        if (savedInstanceState == null) {
            @Suppress("DEPRECATION")
            val initialMoveItem = arguments?.getParcelable<FileItem>(ARG_MOVE_ITEM)
            if (initialMoveItem != null) {
                view.post {
                    if (isAdded && this@FileExplorerFragment.view != null) {
                        moveFiles(listOf(initialMoveItem))
                    }
                }
            }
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
                initializeThumbnailParams()
                startThumbnailService()
            } catch (e: IllegalStateException) {
                FLog.e(TAG, "onStart: disabling thumbnails, no port available", e)
                showThumbnails = false
            }
        }

        if (dir.isContentValid || fetchDirectoryFuture?.isDone == false) {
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
            searchButton?.visibility = View.GONE
        } else {
            searchBar?.visibility = View.GONE
            searchButton?.visibility = View.VISIBLE
        }
        refreshFavoriteState()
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
        if (LargeParcel.calculateBundleSize(outState) > 250 * 1024) {
            outState.remove(savedDownloadListKey)
        }
        if (LargeParcel.calculateBundleSize(outState) > 250 * 1024) {
            outState.remove(savedSelectedItemsKey)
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
        val actionFab = fab ?: return
        val params = actionFab.layoutParams as CoordinatorLayout.LayoutParams
        params.behavior = if (enableSnackBarBehaviour) {
            FloatingActionButton.Behavior()
        } else {
            null
        }
        actionFab.requestLayout()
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
                val resultPaths = data.getStringArrayListExtra(FilePicker.FILE_PICKER_RESULT) ?: return
                for (path in resultPaths) {
                    if (path.isNotBlank()) {
                        EphemeralTaskManager.queueUpload(ctx, currentRemote, path, dir.currentPath)
                    }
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
                RemoteFileActions.stopStreaming(ctx)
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
        menuFavoriteFolder = menu.findItem(R.id.action_favorite_current_folder)
        updateCurrentFolderFavoriteIcon()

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
        menuFavoriteFolder?.isVisible = setVisible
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
            R.id.action_favorite_current_folder -> {
                toggleCurrentFolderFavorite()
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
                    (hostContext as? MainActivity)?.onBackPressedDispatcher?.onBackPressed()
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

        val allocatedPort = try {
            RemoteFileActions.allocatePort(0, false)
        } catch (_: IllegalStateException) {
            Toasty.error(ctx, ctx.getString(R.string.streaming_task_failed), Toast.LENGTH_LONG, true).show()
            return
        }
        val intent = Intent(context ?: ctx, StreamingService::class.java).apply {
            putExtra(StreamingService.SERVE_PATH_ARG, dir.currentPath)
            putExtra(StreamingService.REMOTE_ARG, currentRemote)
            putExtra(StreamingService.SHOW_NOTIFICATION_TEXT, true)
            putExtra(StreamingService.ALLOW_REMOTE_ACCESS, allowRemoteAccess)
            putExtra(StreamingService.AUTHENTICATION_USERNAME, user)
            putExtra(StreamingService.AUTHENTICATION_PASSWORD, password)
            putExtra(StreamingService.SERVE_PORT, allocatedPort)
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
        recyclerViewAdapter?.invalidateThumbnailServerParams()
        tryStartService(ctx, serveIntent)
        isThumbnailsServiceRunning = true
    }

    private fun initializeThumbnailParams() {
        val random = SecureRandom()
        val values = ByteArray(16)
        random.nextBytes(values)
        thumbnailServerAuth = Base64.encodeToString(values, Base64.NO_PADDING or Base64.NO_WRAP or Base64.URL_SAFE)
        thumbnailServerPort = RemoteFileActions.allocatePort(0, false)
    }

    private fun searchClicked() {
        val keyboard = activity?.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        val bar = searchBar ?: return
        val button = searchButton ?: return

        if (isSearchMode) {
            cancelRecursiveSearch()
            bar.visibility = View.GONE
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
            button.visibility = View.GONE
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
        if (isAdded) {
            RemoteFileActions.showOpenAsDialog(childFragmentManager, fileItem)
        }
    }

    /*
     * Open As dialog callbacks
     */
    override fun onClickText(fileItem: FileItem?) {
        fileItem?.let { runDownloadAndOpen(it, RemoteFileActions.OPEN_AS_TEXT) }
    }

    override fun onClickAudio(fileItem: FileItem?) {
        fileItem?.let { runStreamTask(it, RemoteFileActions.STREAM_OPEN_AS_AUDIO) }
    }

    override fun onClickVideo(fileItem: FileItem?) {
        fileItem?.let { runStreamTask(it, RemoteFileActions.STREAM_OPEN_AS_VIDEO) }
    }

    override fun onClickImage(fileItem: FileItem?) {
        fileItem?.let { runDownloadAndOpen(it, RemoteFileActions.OPEN_AS_IMAGE) }
    }

    private fun showFileProperties(fileItem: FileItem) {
        val currentRemote = remote ?: return
        if (isAdded) {
            RemoteFileActions.showFileProperties(childFragmentManager, currentRemote, fileItem)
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
        synchronized(pendingSearchMatches) {
            searchGeneration++
            pendingSearchMatches.clear()
        }
        pendingSearchRunnable?.let { searchDebounceHandler?.removeCallbacks(it) }
        pendingSearchRunnable = null
        searchFlushRunnable?.let { searchDebounceHandler?.removeCallbacks(it) }
        searchFlushRunnable = null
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
        val generation = synchronized(pendingSearchMatches) {
            pendingSearchMatches.clear()
            ++searchGeneration
        }
        hasFlushedRecursiveBatch = false
        var hadRemoteError = false
        var hadRemoteTimeout = false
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
                        if (generation != searchGeneration) return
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
                        if (outcome.timedOut) hadRemoteTimeout = true
                        if (outcome.errorMessage != null) hadRemoteError = true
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
                        if (isSearchMode && totalMatches == 0 && !hadRemoteError && !hadRemoteTimeout) {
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
            val oldParent = RemoteFileActions.resolveParentPathForMove(remoteName, moveItem.path)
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
            setHomeAsUpIndicator(0)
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
        cancelFetchDirectory()
        searchDebounceHandler?.removeCallbacksAndMessages(null)
        mainHandler.removeCallbacksAndMessages(null)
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
        val activeFragment = currentActivity?.supportFragmentManager?.fragments
            ?.lastOrNull { it.id == R.id.flFragment && it.isAdded && !it.isHidden }
            ?: currentActivity?.supportFragmentManager?.findFragmentById(R.id.flFragment)
        // Only clear shared Activity toolbar views if no replacement FileExplorerFragment is now active
        if (activeFragment == null || activeFragment === this || activeFragment !is FileExplorerFragment) {
            breadcrumbView?.clearCrumbs()
            breadcrumbView?.visibility = View.GONE
            searchBar?.visibility = View.GONE
            searchButton?.visibility = View.GONE
            (hostContext as? AppCompatActivity)?.supportActionBar?.apply {
                setHomeAsUpIndicator(0)
                setDisplayHomeAsUpEnabled(false)
            }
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
        updateCurrentFolderFavoriteIcon()
        return true
    }

    override fun onFileClicked(fileItem: FileItem) {
        if (RemoteFileActions.isStreamable(fileItem.mimeType, fileItem.isDir)) {
            runStreamTask(fileItem, RemoteFileActions.STREAM_OPEN_AS_DEFAULT)
        } else {
            runDownloadAndOpen(fileItem, RemoteFileActions.OPEN_AS_DEFAULT)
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
        updateCurrentFolderFavoriteIcon()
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
        val normalizedPath = FavoriteItem.normalizePath(currentRemote.name, fileItem.path)
        val isFav = favoritedPaths.contains(normalizedPath)
        RemoteFileActions.showFilePopupMenu(
            context = ctx,
            anchor = view,
            remote = currentRemote,
            fileItem = fileItem,
            isFavorite = isFav
        ) { menuId ->
            when (menuId) {
                R.id.action_file_properties -> showFileProperties(fileItem)
                R.id.action_open_as -> showOpenAsDialog(fileItem)
                R.id.action_serve -> RemoteFileActions.showServeProtocolDialog(context ?: ctx, currentRemote, fileItem)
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
                R.id.action_toggle_favorite -> toggleItemFavorite(currentRemote, fileItem)
                else -> return@showFilePopupMenu false
            }
            true
        }
    }

    private fun refreshFavoriteState() {
        val ctx = hostContext ?: return
        val name = remoteName.ifEmpty { return }
        if (backgroundExecutor.isShutdown || VaultManager.isLocked(ctx)) return
        val appCtx = ctx.applicationContext
        backgroundExecutor.execute {
            val paths = FavoritesRepository.getFavoritePathsForRemote(appCtx, name)
            mainHandler.post {
                if (!isAdded || view == null) return@post
                favoritedPaths = paths
                recyclerViewAdapter?.setFavoritedPaths(paths)
                updateCurrentFolderFavoriteIcon()
            }
        }
    }

    private fun updateCurrentFolderFavoriteIcon() {
        val item = menuFavoriteFolder ?: return
        val dir = directoryObject ?: return
        val name = remoteName.ifEmpty { return }
        val normalized = FavoriteItem.normalizePath(name, dir.currentPath)
        val isFav = favoritedPaths.contains(normalized)
        item.setIcon(if (isFav) R.drawable.ic_star_filled else R.drawable.ic_star_outline)
        item.setTitle(if (isFav) R.string.remove_from_favorites else R.string.add_to_favorites)
    }

    private fun toggleCurrentFolderFavorite() {
        val ctx = hostContext ?: return
        val currentRemote = remote ?: return
        val dir = directoryObject ?: return
        if (backgroundExecutor.isShutdown || VaultManager.isLocked(ctx)) return
        val appCtx = ctx.applicationContext
        val favItem = FavoritesRepository.buildFolderFavorite(currentRemote, dir.currentPath, startAtRoot)
        backgroundExecutor.execute {
            val added = FavoritesRepository.toggle(appCtx, favItem)
            val updatedPaths = FavoritesRepository.getFavoritePathsForRemote(appCtx, currentRemote.name)
            mainHandler.post {
                val activeCtx = hostContext
                if (!isAdded || activeCtx == null) return@post
                favoritedPaths = updatedPaths
                recyclerViewAdapter?.setFavoritedPaths(updatedPaths)
                updateCurrentFolderFavoriteIcon()
                val msg = if (added) R.string.added_to_favorites else R.string.removed_from_favorites
                Toasty.info(activeCtx, getString(msg), Toast.LENGTH_SHORT, true).show()
            }
        }
    }

    private fun toggleItemFavorite(currentRemote: RemoteItem, fileItem: FileItem) {
        val ctx = hostContext ?: return
        if (backgroundExecutor.isShutdown || VaultManager.isLocked(ctx)) return
        val appCtx = ctx.applicationContext
        val favItem = FavoritesRepository.buildFavoriteItem(currentRemote, fileItem)
        backgroundExecutor.execute {
            val added = FavoritesRepository.toggle(appCtx, favItem)
            val updatedPaths = FavoritesRepository.getFavoritePathsForRemote(appCtx, currentRemote.name)
            mainHandler.post {
                val activeCtx = hostContext
                if (!isAdded || activeCtx == null) return@post
                favoritedPaths = updatedPaths
                recyclerViewAdapter?.setFavoritedPaths(updatedPaths)
                updateCurrentFolderFavoriteIcon()
                val msg = if (added) R.string.added_to_favorites else R.string.removed_from_favorites
                Toasty.info(activeCtx, getString(msg), Toast.LENGTH_SHORT, true).show()
            }
        }
    }

    override fun onBreadCrumbClicked(path: String?) {
        if (path == null) return
        val dir = directoryObject ?: return
        val adapter = recyclerViewAdapter ?: return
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
        updateCurrentFolderFavoriteIcon()
    }

    private fun showSyncDialog(path: String) {
        val ctx = hostContext ?: return
        syncRemotePath = path
        RemoteFileActions.showSyncDirectionDialog(ctx) { direction ->
            syncDirection = direction
            val intent = Intent(ctx, FilePicker::class.java).apply {
                putExtra(FilePicker.FILE_PICKER_PICK_DESTINATION_TYPE, true)
            }
            startActivityForResult(intent, FILE_PICKER_SYNC_RESULT)
        }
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
        RemoteFileActions.showDeleteConfirmDialog(ctx, currentRemote, deleteList, dir.currentPath) {
            recyclerViewAdapter?.cancelSelection()
        }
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
            (this@FileExplorerFragment.view?.findViewById<View>(R.id.move_bar)
                ?: findViewById(R.id.move_bar))?.visibility = View.VISIBLE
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
                val trimmed = value.trim()
                if (!ca.pkay.rcloneexplorer.security.SecurityUtils.isSafeSingleName(trimmed)) {
                    context?.let { Toasty.error(it, getString(R.string.error_invalid_name), Toast.LENGTH_SHORT, true).show() }
                    return
                }
                val newDir = if (dir.currentPath == "//$remoteName") trimmed else "${dir.currentPath}/$trimmed"
                runMakeDirectoryTask(newDir)
            }
            "rename file" -> {
                val item = renameItem ?: return
                val trimmed = value.trim()
                if (item.name == trimmed) return
                val newFilePath = RemoteFileActions.buildRenameTargetPath(item.path, trimmed)
                if (newFilePath == null) {
                    context?.let { Toasty.error(it, getString(R.string.error_invalid_name), Toast.LENGTH_SHORT, true).show() }
                    renameItem = null
                    return
                }
                recyclerViewAdapter?.cancelSelection()
                runRenameFileTask(item.path, newFilePath, trimmed, item.isDir)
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
                if (fileItems == null) {
                    if (!silentFetch) {
                        Toasty.error(ctx, getString(R.string.error_getting_dir_content), Toast.LENGTH_SHORT, true).show()
                    }
                    return@post
                }

                dir.setContent(fileItems)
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

    private fun runRenameFileTask(
        oldFileName: String,
        newFileName: String,
        newDisplayName: String,
        isDir: Boolean
    ) {
        val currentRemote = remote ?: return
        val dir = directoryObject ?: return
        val rc = rclone ?: return
        val pathWhenTaskStarted = dir.currentPath
        if (backgroundExecutor.isShutdown) return
        val appCtx = hostContext?.applicationContext
        swipeRefreshLayout?.isRefreshing = true

        backgroundExecutor.execute {
            val result = rc.moveTo(currentRemote, oldFileName, newFileName)
            val updatedFavPaths = if (result && appCtx != null) {
                FavoritesRepository.handleItemRenamed(
                    appCtx,
                    currentRemote.name,
                    oldFileName,
                    newFileName,
                    newDisplayName,
                    isDir
                )
                FavoritesRepository.getFavoritePathsForRemote(appCtx, currentRemote.name)
            } else {
                null
            }
            mainHandler.post {
                val ctx = hostContext
                if (!isRunning || ctx == null) return@post
                if (result) {
                    if (updatedFavPaths != null) {
                        favoritedPaths = updatedFavPaths
                        recyclerViewAdapter?.setFavoritedPaths(updatedFavPaths)
                        updateCurrentFolderFavoriteIcon()
                    }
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
        val initialCtx = hostContext ?: return
        RemoteFileActions.downloadAndOpen(
            hostContextProvider = { hostContext },
            appContext = initialCtx.applicationContext,
            fragmentManager = childFragmentManager,
            lifecycle = lifecycle,
            isActive = { isAdded },
            executor = backgroundExecutor,
            mainHandler = mainHandler,
            remote = currentRemote,
            fileItem = fileItem,
            openAs = openAs
        )
    }

    private fun runStreamTask(fileItem: FileItem, openAs: Int) {
        val currentRemote = remote ?: return
        val initialCtx = hostContext
        if (initialCtx == null) {
            FLog.w(TAG, "StreamTask: could not start stream, context is invalid")
            return
        }
        RemoteFileActions.streamFile(
            hostActivityProvider = { activity },
            hostContextProvider = { hostContext },
            appContext = initialCtx.applicationContext,
            fragmentManager = childFragmentManager,
            lifecycle = lifecycle,
            isActive = { isRunning && isAdded },
            executor = backgroundExecutor,
            mainHandler = mainHandler,
            remote = currentRemote,
            fileItem = fileItem,
            openAs = openAs
        )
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
        val initialCtx = hostContext ?: return
        RemoteFileActions.generateAndShowLink(
            contextProvider = { context },
            appContext = initialCtx.applicationContext,
            fragmentManager = childFragmentManager,
            lifecycle = lifecycle,
            isActive = { isAdded },
            executor = backgroundExecutor,
            mainHandler = mainHandler,
            remote = currentRemote,
            linkPath = linkPath
        )
    }
}
