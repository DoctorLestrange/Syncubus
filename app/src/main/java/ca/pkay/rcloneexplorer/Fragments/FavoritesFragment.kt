package ca.pkay.rcloneexplorer.Fragments

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.ImageButton
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import androidx.preference.PreferenceManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import ca.pkay.rcloneexplorer.Activities.MainActivity
import ca.pkay.rcloneexplorer.Dialogs.OpenAsDialog
import ca.pkay.rcloneexplorer.FilePicker
import ca.pkay.rcloneexplorer.Items.FavoriteItem
import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.Items.SyncDirectionObject
import ca.pkay.rcloneexplorer.Items.Task
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.RecyclerViewAdapters.FavoritesAdapter
import ca.pkay.rcloneexplorer.security.VaultManager
import ca.pkay.rcloneexplorer.util.FavoritesRepository
import ca.pkay.rcloneexplorer.util.RemoteFileActions
import ca.pkay.rcloneexplorer.workmanager.EphemeralTaskManager
import ca.pkay.rcloneexplorer.ui.TopRowActions
import ca.pkay.rcloneexplorer.workmanager.SyncManager
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.snackbar.Snackbar
import es.dmoral.toasty.Toasty
import java.util.concurrent.Executors

class FavoritesFragment : Fragment(), OpenAsDialog.OnClickListener {

    companion object {
        private const val FILE_PICKER_DOWNLOAD_RESULT = 204
        private const val FILE_PICKER_SYNC_RESULT = 45
        private const val SAVED_FILTER = "saved_fav_filter"
        private const val SAVED_REMOTE = "saved_fav_remote"
        private const val SAVED_PENDING_FILE = "saved_fav_pending_file"
        private const val SAVED_PENDING_REMOTE = "saved_fav_pending_remote"
        private const val SAVED_SYNC_DIRECTION = "saved_fav_sync_direction"

        @JvmStatic
        fun newInstance(): FavoritesFragment = FavoritesFragment()
    }

    private lateinit var searchInput: EditText
    private lateinit var clearButton: ImageButton
    private lateinit var typeChipGroup: ChipGroup
    private lateinit var remoteChipsScroll: View
    private lateinit var remoteChipGroup: ChipGroup
    private lateinit var statusText: TextView
    private lateinit var emptyView: View
    private lateinit var emptyTitle: TextView
    private lateinit var emptyMessage: TextView
    private lateinit var adapter: FavoritesAdapter

    private val mainHandler = Handler(Looper.getMainLooper())
    private val backgroundExecutor = Executors.newCachedThreadPool()

    private var allEntries: List<FavoritesRepository.FavoriteDisplayEntry> = emptyList()
    private var validRemoteNames: Set<String> = emptySet()
    private var unavailableCount: Int = 0
    private var itemFilter = FavoritesRepository.ItemFilter.BOTH
    private var selectedRemoteName: String? = null
    private var sortOrder = FavoritesRepository.SortOrder.ADDED_DESC
    private var cleanupMenuItem: MenuItem? = null
    private var clearMenuItem: MenuItem? = null

    private var pendingActionFile: FileItem? = null
    private var pendingActionRemote: RemoteItem? = null
    private var pendingSyncDirection: Int = SyncDirectionObject.SYNC_LOCAL_TO_REMOTE

    private var isPopulatingRemoteChips = false
    private var lastDistinctRemotes: List<Pair<String, String>> = emptyList()
    private var searchDebounceRunnable: Runnable? = null
    private val loadSeq = java.util.concurrent.atomic.AtomicLong(0L)
    private var remotesLoadSucceeded: Boolean = false
    private var hostContext: Context? = null

    override fun onAttach(context: Context) {
        super.onAttach(context)
        hostContext = context
    }

    override fun onDetach() {
        super.onDetach()
        hostContext = null
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!isHidden) {
            activity?.setTitle(R.string.favorites)
        }

        val ctx = context ?: return
        val prefs = PreferenceManager.getDefaultSharedPreferences(ctx)
        sortOrder = prefs.getString(FavoritesRepository.PREF_SORT_ORDER, null)?.let { name ->
            try {
                FavoritesRepository.SortOrder.valueOf(name)
            } catch (_: IllegalArgumentException) {
                FavoritesRepository.SortOrder.ADDED_DESC
            }
        } ?: FavoritesRepository.SortOrder.ADDED_DESC

        if (savedInstanceState != null) {
            savedInstanceState.getString(SAVED_FILTER)?.let { name ->
                itemFilter = try {
                    FavoritesRepository.ItemFilter.valueOf(name)
                } catch (_: IllegalArgumentException) {
                    FavoritesRepository.ItemFilter.BOTH
                }
            }
            selectedRemoteName = savedInstanceState.getString(SAVED_REMOTE)
            @Suppress("DEPRECATION")
            pendingActionFile = savedInstanceState.getParcelable(SAVED_PENDING_FILE)
            @Suppress("DEPRECATION")
            pendingActionRemote = savedInstanceState.getParcelable(SAVED_PENDING_REMOTE)
            pendingSyncDirection = savedInstanceState.getInt(
                SAVED_SYNC_DIRECTION,
                SyncDirectionObject.SYNC_LOCAL_TO_REMOTE
            )
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        val view = inflater.inflate(R.layout.fragment_favorites, container, false)
        TopRowActions.bind(
            root = view,
            activity = activity as? MainActivity,
            extraMenuRes = R.menu.favorites_menu,
            onPrepareExtra = { menu ->
                menu.findItem(R.id.action_favorites_cleanup)?.isVisible =
                    remotesLoadSucceeded && unavailableCount > 0
                menu.findItem(R.id.action_favorites_clear)?.isVisible = allEntries.isNotEmpty()
            },
            onExtraSelected = { item ->
                when (item.itemId) {
                    R.id.action_favorites_sort -> {
                        showSortDialog()
                        true
                    }
                    R.id.action_favorites_refresh -> {
                        loadFavorites()
                        true
                    }
                    R.id.action_favorites_cleanup -> {
                        confirmRemoveUnavailable()
                        true
                    }
                    R.id.action_favorites_clear -> {
                        confirmClearAll()
                        true
                    }
                    else -> false
                }
            }
        )
        searchInput = view.findViewById(R.id.favorites_search_input)
        clearButton = view.findViewById(R.id.favorites_search_clear)
        typeChipGroup = view.findViewById(R.id.favorites_type_chips)
        remoteChipsScroll = view.findViewById(R.id.favorites_remote_chips_scroll)
        remoteChipGroup = view.findViewById(R.id.favorites_remote_chips)
        statusText = view.findViewById(R.id.favorites_status)
        emptyView = view.findViewById(R.id.favorites_empty_view)
        emptyTitle = view.findViewById(R.id.favorites_empty_title)
        emptyMessage = view.findViewById(R.id.favorites_empty_message)

        adapter = FavoritesAdapter(
            onItemClick = { entry -> handleEntryClick(entry) },
            onOptionsClick = { anchor, entry -> showEntryOptions(anchor, entry) }
        )

        val recyclerView = view.findViewById<RecyclerView>(R.id.favorites_list)
        recyclerView.setHasFixedSize(true)
        recyclerView.layoutManager = LinearLayoutManager(view.context)
        recyclerView.adapter = adapter

        when (itemFilter) {
            FavoritesRepository.ItemFilter.FILES_ONLY -> typeChipGroup.check(R.id.favorites_chip_files)
            FavoritesRepository.ItemFilter.FOLDERS_ONLY -> typeChipGroup.check(R.id.favorites_chip_folders)
            FavoritesRepository.ItemFilter.BOTH -> typeChipGroup.check(R.id.favorites_chip_all)
        }

        setupListeners()
        return view
    }

    override fun onResume() {
        super.onResume()
        if (!isHidden) {
            activity?.setTitle(R.string.favorites)
            loadFavorites()
        }
    }

    override fun onHiddenChanged(hidden: Boolean) {
        super.onHiddenChanged(hidden)
        if (!hidden && view != null) {
            activity?.setTitle(R.string.favorites)
            loadFavorites()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onCreateOptionsMenu(menu: Menu, inflater: MenuInflater) {
        @Suppress("DEPRECATION")
        super.onCreateOptionsMenu(menu, inflater)
        inflater.inflate(R.menu.favorites_menu, menu)
        cleanupMenuItem = menu.findItem(R.id.action_favorites_cleanup)
        clearMenuItem = menu.findItem(R.id.action_favorites_clear)
        updateMenuItemVisibility()
    }

    private fun updateMenuItemVisibility() {
        cleanupMenuItem?.isVisible = remotesLoadSucceeded && unavailableCount > 0
        clearMenuItem?.isVisible = allEntries.isNotEmpty()
    }

    @Deprecated("Deprecated in Java")
    override fun onOptionsItemSelected(item: MenuItem): Boolean = when (item.itemId) {
        R.id.action_favorites_sort -> {
            showSortDialog()
            true
        }
        R.id.action_favorites_refresh -> {
            loadFavorites()
            true
        }
        R.id.action_favorites_cleanup -> {
            confirmRemoveUnavailable()
            true
        }
        R.id.action_favorites_clear -> {
            confirmClearAll()
            true
        }
        else -> {
            @Suppress("DEPRECATION")
            super.onOptionsItemSelected(item)
        }
    }

    private fun setupListeners() {
        clearButton.setOnClickListener {
            searchDebounceRunnable?.let { mainHandler.removeCallbacks(it) }
            searchDebounceRunnable = null
            searchInput.setText("")
            applyFilterAndSort()
        }

        searchInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun afterTextChanged(s: Editable?) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                clearButton.visibility = if (s.isNullOrEmpty()) View.GONE else View.VISIBLE
                searchDebounceRunnable?.let { mainHandler.removeCallbacks(it) }
                val runnable = Runnable {
                    if (isAdded && view != null) {
                        applyFilterAndSort()
                    }
                }
                searchDebounceRunnable = runnable
                mainHandler.postDelayed(runnable, 120L)
            }
        })

        typeChipGroup.setOnCheckedStateChangeListener { _, checkedIds ->
            val id = checkedIds.firstOrNull() ?: R.id.favorites_chip_all
            itemFilter = when (id) {
                R.id.favorites_chip_files -> FavoritesRepository.ItemFilter.FILES_ONLY
                R.id.favorites_chip_folders -> FavoritesRepository.ItemFilter.FOLDERS_ONLY
                else -> FavoritesRepository.ItemFilter.BOTH
            }
            applyFilterAndSort()
        }

        remoteChipGroup.setOnCheckedStateChangeListener { group, checkedIds ->
            if (isPopulatingRemoteChips) return@setOnCheckedStateChangeListener
            val id = checkedIds.firstOrNull()
            selectedRemoteName = id?.let { group.findViewById<Chip>(it)?.tag as? String }
            applyFilterAndSort()
        }
    }

    private fun loadFavorites() {
        val ctx = hostContext ?: context ?: return
        val appCtx = ctx.applicationContext
        if (backgroundExecutor.isShutdown || VaultManager.isLocked(appCtx)) return
        val seq = loadSeq.incrementAndGet()
        backgroundExecutor.execute {
            val loadedRemotes = Rclone(appCtx).getRemotesOrNull()
            val loadOk = loadedRemotes != null
            val remoteList = loadedRemotes?.toMutableList() ?: mutableListOf()
            RemoteItem.prepareDisplay(appCtx, remoteList)
            val remoteMap = remoteList.associateBy { it.name }
            val favorites = FavoritesRepository.getAllFavorites(appCtx)
            val entries = favorites.map { fav ->
                val remote = remoteMap[fav.remoteName]
                val fileItem = remote?.let { fav.toFileItem(it) }
                FavoritesRepository.FavoriteDisplayEntry(fav, remote, fileItem)
            }
            val missingCount = if (loadOk) entries.count { !it.isRemoteAvailable } else 0
            val remoteKeys = remoteMap.keys

            mainHandler.post {
                if (!isAdded || view == null || seq != loadSeq.get()) return@post
                remotesLoadSucceeded = loadOk
                allEntries = entries
                validRemoteNames = if (loadOk) remoteKeys else emptySet()
                unavailableCount = missingCount
                rebuildRemoteChips(entries)
                updateMenuItemVisibility()
                applyFilterAndSort()
            }
        }
    }

    private fun rebuildRemoteChips(entries: List<FavoritesRepository.FavoriteDisplayEntry>) {
        val distinctRemotes = entries
            .map { it.favorite.remoteName to it.remoteDisplayName }
            .distinctBy { it.first }
            .sortedBy { it.second.lowercase() }

        if (distinctRemotes.size < 2) {
            selectedRemoteName = null
            remoteChipsScroll.visibility = View.GONE
            isPopulatingRemoteChips = true
            remoteChipGroup.removeAllViews()
            isPopulatingRemoteChips = false
            lastDistinctRemotes = emptyList()
            return
        }

        if (distinctRemotes == lastDistinctRemotes && remoteChipGroup.childCount > 0) {
            remoteChipsScroll.visibility = View.VISIBLE
            return
        }
        lastDistinctRemotes = distinctRemotes

        val ctx = context ?: return
        isPopulatingRemoteChips = true
        remoteChipGroup.removeAllViews()
        val allChip = Chip(ctx).apply {
            id = View.generateViewId()
            text = getString(R.string.global_search_filter_all)
            isCheckable = true
            isChecked = selectedRemoteName == null
            tag = null
        }
        remoteChipGroup.addView(allChip)

        var matchedSelected = false
        for ((remoteId, displayName) in distinctRemotes) {
            val selected = remoteId == selectedRemoteName
            if (selected) matchedSelected = true
            val chip = Chip(ctx).apply {
                id = View.generateViewId()
                text = displayName
                isCheckable = true
                isChecked = selected
                tag = remoteId
            }
            remoteChipGroup.addView(chip)
        }
        if (selectedRemoteName != null && !matchedSelected) {
            selectedRemoteName = null
            allChip.isChecked = true
        }
        isPopulatingRemoteChips = false
        remoteChipsScroll.visibility = View.VISIBLE
    }

    private fun applyFilterAndSort() {
        val query = searchInput.text?.toString().orEmpty()
        val result = FavoritesRepository.filterAndSort(
            entries = allEntries,
            query = query,
            itemFilter = itemFilter,
            selectedRemoteName = selectedRemoteName,
            sortOrder = sortOrder
        )
        adapter.setEntries(result)

        if (allEntries.isEmpty()) {
            statusText.visibility = View.GONE
            emptyTitle.setText(R.string.favorites_empty_title)
            emptyMessage.setText(R.string.favorites_empty_message)
            emptyView.visibility = View.VISIBLE
        } else if (result.isEmpty()) {
            statusText.visibility = View.VISIBLE
            statusText.text = resources.getQuantityString(R.plurals.favorites_count, 0, 0)
            emptyTitle.setText(R.string.favorites_no_matches_title)
            emptyMessage.setText(R.string.favorites_no_matches_message)
            emptyView.visibility = View.VISIBLE
        } else {
            statusText.visibility = View.VISIBLE
            val baseText = resources.getQuantityString(R.plurals.favorites_count, result.size, result.size)
            statusText.text = if (unavailableCount > 0) {
                getString(R.string.favorites_status_with_missing, baseText, unavailableCount)
            } else {
                baseText
            }
            emptyView.visibility = View.GONE
        }
    }

    private fun handleEntryClick(entry: FavoritesRepository.FavoriteDisplayEntry) {
        hideKeyboard()
        val ctx = hostContext ?: context ?: return
        if (VaultManager.isLocked(ctx)) return
        val remote = entry.remote
        val fileItem = entry.fileItem
        if (remote == null || fileItem == null) {
            Toasty.error(ctx, getString(R.string.remote_not_found), Toast.LENGTH_SHORT, true).show()
            return
        }
        if (fileItem.isDir) {
            openLocation(remote.name, fileItem.path)
        } else if (RemoteFileActions.isStreamable(fileItem.mimeType, fileItem.isDir)) {
            streamItem(remote, fileItem, RemoteFileActions.STREAM_OPEN_AS_DEFAULT)
        } else {
            downloadAndOpenItem(remote, fileItem, RemoteFileActions.OPEN_AS_DEFAULT)
        }
    }

    private fun showEntryOptions(anchor: View, entry: FavoritesRepository.FavoriteDisplayEntry) {
        hideKeyboard()
        val ctx = hostContext ?: context ?: return
        if (VaultManager.isLocked(ctx)) return
        val remote = entry.remote
        val fileItem = entry.fileItem
        RemoteFileActions.showFilePopupMenu(
            context = ctx,
            anchor = anchor,
            remote = remote,
            fileItem = fileItem,
            showOpenContainingFolder = true,
            isFavorite = true,
            favoritesMode = true,
            remoteAvailable = entry.isRemoteAvailable,
            isDir = entry.favorite.isDir
        ) { menuId ->
            when (menuId) {
                R.id.action_file_properties -> {
                    if (remote != null && fileItem != null && isAdded) {
                        RemoteFileActions.showFileProperties(childFragmentManager, remote, fileItem)
                    }
                }
                R.id.action_open_as -> {
                    if (fileItem != null && isAdded) {
                        RemoteFileActions.showOpenAsDialog(childFragmentManager, fileItem)
                    }
                }
                R.id.action_download -> {
                    if (remote != null && fileItem != null) {
                        pendingActionRemote = remote
                        pendingActionFile = fileItem
                        val intent = Intent(ctx, FilePicker::class.java).apply {
                            putExtra(FilePicker.FILE_PICKER_PICK_DESTINATION_TYPE, true)
                        }
                        @Suppress("DEPRECATION")
                        startActivityForResult(intent, FILE_PICKER_DOWNLOAD_RESULT)
                    }
                }
                R.id.action_link -> {
                    if (remote != null && fileItem != null) {
                        RemoteFileActions.generateAndShowLink(
                            contextProvider = { context },
                            appContext = ctx.applicationContext,
                            fragmentManager = childFragmentManager,
                            lifecycle = lifecycle,
                            isActive = { isAdded },
                            executor = backgroundExecutor,
                            mainHandler = mainHandler,
                            remote = remote,
                            linkPath = fileItem.path
                        )
                    }
                }
                R.id.action_serve -> {
                    if (remote != null && fileItem != null) {
                        RemoteFileActions.showServeProtocolDialog(ctx, remote, fileItem)
                    }
                }
                R.id.action_sync -> {
                    if (remote != null && fileItem != null) {
                        RemoteFileActions.showSyncDirectionDialog(ctx) { direction ->
                            pendingActionRemote = remote
                            pendingActionFile = fileItem
                            pendingSyncDirection = direction
                            val intent = Intent(ctx, FilePicker::class.java).apply {
                                putExtra(FilePicker.FILE_PICKER_PICK_DESTINATION_TYPE, true)
                            }
                            @Suppress("DEPRECATION")
                            startActivityForResult(intent, FILE_PICKER_SYNC_RESULT)
                        }
                    }
                }
                R.id.action_open_folder -> {
                    if (remote != null) {
                        val parentPath = FavoriteItem.extractParentPath(remote.name, entry.favorite.path)
                        openLocation(remote.name, parentPath)
                    }
                }
                R.id.action_toggle_favorite -> removeFavoriteWithUndo(entry)
                else -> return@showFilePopupMenu false
            }
            true
        }
    }

    private fun removeFavoriteWithUndo(entry: FavoritesRepository.FavoriteDisplayEntry) {
        val ctx = hostContext ?: context ?: return
        val appCtx = ctx.applicationContext
        val fav = entry.favorite
        if (backgroundExecutor.isShutdown) return
        backgroundExecutor.execute {
            FavoritesRepository.remove(appCtx, fav.remoteName, fav.path)
            mainHandler.post {
                if (!isAdded || view == null) return@post
                loadFavorites()
                val snackAnchor = view ?: return@post
                Snackbar.make(
                    snackAnchor,
                    getString(R.string.favorite_removed_named, fav.name),
                    Snackbar.LENGTH_LONG
                ).setAction(R.string.undo) {
                    if (backgroundExecutor.isShutdown) return@setAction
                    backgroundExecutor.execute {
                        FavoritesRepository.addOrUpdate(appCtx, fav.copy(id = 0L))
                        mainHandler.post {
                            if (isAdded && view != null) {
                                loadFavorites()
                            }
                        }
                    }
                }.show()
            }
        }
    }

    private fun showSortDialog() {
        val ctx = hostContext ?: context ?: return
        val orders = arrayOf(
            FavoritesRepository.SortOrder.ADDED_DESC,
            FavoritesRepository.SortOrder.ADDED_ASC,
            FavoritesRepository.SortOrder.NAME_ASC,
            FavoritesRepository.SortOrder.NAME_DESC,
            FavoritesRepository.SortOrder.REMOTE_ASC
        )
        val labels = arrayOf(
            getString(R.string.favorites_sort_added_newest),
            getString(R.string.favorites_sort_added_oldest),
            getString(R.string.favorites_sort_name_asc),
            getString(R.string.favorites_sort_name_desc),
            getString(R.string.favorites_sort_remote)
        )
        val checked = orders.indexOf(sortOrder).coerceAtLeast(0)
        AlertDialog.Builder(ctx)
            .setTitle(R.string.sort)
            .setSingleChoiceItems(labels, checked) { dialog, which ->
                sortOrder = orders[which]
                PreferenceManager.getDefaultSharedPreferences(ctx)
                    .edit()
                    .putString(FavoritesRepository.PREF_SORT_ORDER, sortOrder.name)
                    .apply()
                applyFilterAndSort()
                dialog.dismiss()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun confirmRemoveUnavailable() {
        val ctx = hostContext ?: context ?: return
        val appCtx = ctx.applicationContext
        val snapshotValid = validRemoteNames
        AlertDialog.Builder(ctx)
            .setTitle(R.string.favorites_remove_unavailable)
            .setMessage(
                resources.getQuantityString(
                    R.plurals.favorites_remove_unavailable_message,
                    unavailableCount,
                    unavailableCount
                )
            )
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.remove) { _, _ ->
                if (backgroundExecutor.isShutdown) return@setPositiveButton
                backgroundExecutor.execute {
                    val removed = FavoritesRepository.removeUnavailable(appCtx, snapshotValid)
                    mainHandler.post {
                        if (!isAdded || view == null) return@post
                        val activeCtx = hostContext ?: context ?: return@post
                        Toasty.info(
                            activeCtx,
                            resources.getQuantityString(R.plurals.favorites_removed_count, removed, removed),
                            Toast.LENGTH_SHORT,
                            true
                        ).show()
                        loadFavorites()
                    }
                }
            }
            .show()
    }

    private fun confirmClearAll() {
        val ctx = hostContext ?: context ?: return
        val appCtx = ctx.applicationContext
        AlertDialog.Builder(ctx)
            .setTitle(R.string.favorites_clear_all)
            .setMessage(R.string.favorites_clear_all_message)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.clear) { _, _ ->
                if (backgroundExecutor.isShutdown) return@setPositiveButton
                backgroundExecutor.execute {
                    FavoritesRepository.clearAll(appCtx)
                    mainHandler.post {
                        if (!isAdded || view == null) return@post
                        loadFavorites()
                    }
                }
            }
            .show()
    }

    private fun openLocation(remoteName: String, path: String) {
        (activity as? MainActivity)?.openRemoteLocation(remoteName, path, addToBackStack = true)
    }

    private fun downloadAndOpenItem(remote: RemoteItem, item: FileItem, openAs: Int) {
        val initialCtx = hostContext ?: context ?: return
        RemoteFileActions.downloadAndOpen(
            hostContextProvider = { hostContext ?: context },
            appContext = initialCtx.applicationContext,
            fragmentManager = childFragmentManager,
            lifecycle = lifecycle,
            isActive = { isAdded },
            executor = backgroundExecutor,
            mainHandler = mainHandler,
            remote = remote,
            fileItem = item,
            openAs = openAs
        )
    }

    private fun streamItem(remote: RemoteItem, item: FileItem, openAs: Int) {
        val initialCtx = hostContext ?: context ?: return
        RemoteFileActions.streamFile(
            hostActivityProvider = { activity },
            hostContextProvider = { hostContext ?: context },
            appContext = initialCtx.applicationContext,
            fragmentManager = childFragmentManager,
            lifecycle = lifecycle,
            isActive = { isAdded },
            executor = backgroundExecutor,
            mainHandler = mainHandler,
            remote = remote,
            fileItem = item,
            openAs = openAs
        )
    }

    override fun onClickText(fileItem: FileItem?) {
        val item = fileItem ?: return
        val remote = item.remote ?: return
        downloadAndOpenItem(remote, item, RemoteFileActions.OPEN_AS_TEXT)
    }

    override fun onClickImage(fileItem: FileItem?) {
        val item = fileItem ?: return
        val remote = item.remote ?: return
        downloadAndOpenItem(remote, item, RemoteFileActions.OPEN_AS_IMAGE)
    }

    override fun onClickAudio(fileItem: FileItem?) {
        val item = fileItem ?: return
        val remote = item.remote ?: return
        streamItem(remote, item, RemoteFileActions.STREAM_OPEN_AS_AUDIO)
    }

    override fun onClickVideo(fileItem: FileItem?) {
        val item = fileItem ?: return
        val remote = item.remote ?: return
        streamItem(remote, item, RemoteFileActions.STREAM_OPEN_AS_VIDEO)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        val ctx = hostContext ?: context ?: return
        when (requestCode) {
            RemoteFileActions.STREAMING_INTENT_RESULT -> RemoteFileActions.stopStreaming(ctx)
            FILE_PICKER_DOWNLOAD_RESULT -> {
                val item = pendingActionFile
                val remote = pendingActionRemote
                pendingActionFile = null
                pendingActionRemote = null
                if (resultCode != Activity.RESULT_OK || data == null || item == null || remote == null ||
                    VaultManager.isLocked(ctx)
                ) {
                    return
                }
                val selectedPath = data.getStringExtra(FilePicker.FILE_PICKER_RESULT) ?: return
                EphemeralTaskManager.queueDownload(ctx, remote, item, selectedPath)
            }
            FILE_PICKER_SYNC_RESULT -> {
                val item = pendingActionFile
                val remote = pendingActionRemote
                pendingActionFile = null
                pendingActionRemote = null
                if (resultCode != Activity.RESULT_OK || data == null || item == null || remote == null ||
                    VaultManager.isLocked(ctx)
                ) {
                    return
                }
                val selectedPath = data.getStringExtra(FilePicker.FILE_PICKER_RESULT) ?: return
                val ephemeralTask = Task(-1).apply {
                    remoteId = remote.name
                    localPath = selectedPath
                    direction = pendingSyncDirection
                    remotePath = item.path
                }
                SyncManager(ctx).queueEphemeral(ephemeralTask)
            }
        }
    }

    private fun hideKeyboard() {
        val act = activity ?: return
        val imm = act.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        val focused = act.currentFocus ?: searchInput
        imm?.hideSoftInputFromWindow(focused.windowToken, 0)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(SAVED_FILTER, itemFilter.name)
        selectedRemoteName?.let { outState.putString(SAVED_REMOTE, it) }
        pendingActionFile?.let { outState.putParcelable(SAVED_PENDING_FILE, it) }
        pendingActionRemote?.let { outState.putParcelable(SAVED_PENDING_REMOTE, it) }
        outState.putInt(SAVED_SYNC_DIRECTION, pendingSyncDirection)
    }

    override fun onDestroyView() {
        searchDebounceRunnable?.let { mainHandler.removeCallbacks(it) }
        searchDebounceRunnable = null
        lastDistinctRemotes = emptyList()
        super.onDestroyView()
    }

    override fun onDestroy() {
        super.onDestroy()
        backgroundExecutor.shutdown()
    }
}
