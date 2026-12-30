package ca.pkay.rcloneexplorer.Activities

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.ImageButton
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.preference.PreferenceManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import ca.pkay.rcloneexplorer.Dialogs.InputDialog
import ca.pkay.rcloneexplorer.Dialogs.OpenAsDialog
import ca.pkay.rcloneexplorer.FilePicker
import ca.pkay.rcloneexplorer.Items.FavoriteItem
import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.Items.SyncDirectionObject
import ca.pkay.rcloneexplorer.Items.Task
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.RuntimeConfiguration
import ca.pkay.rcloneexplorer.search.GlobalSearchAdapter
import ca.pkay.rcloneexplorer.search.RemoteSearchEngine
import ca.pkay.rcloneexplorer.security.VaultManager
import ca.pkay.rcloneexplorer.util.FavoritesRepository
import ca.pkay.rcloneexplorer.util.RemoteFileActions
import ca.pkay.rcloneexplorer.util.ThemeEngine
import ca.pkay.rcloneexplorer.workmanager.EphemeralTaskManager
import ca.pkay.rcloneexplorer.workmanager.SyncManager
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.progressindicator.LinearProgressIndicator
import es.dmoral.toasty.Toasty
import java.util.concurrent.Executors

class GlobalSearchActivity : AppCompatActivity(),
    OpenAsDialog.OnClickListener,
    InputDialog.OnPositive {

    companion object {
        const val EXTRA_OPEN_REMOTE_NAME = "ca.pkay.rcloneexplorer.GLOBAL_SEARCH_OPEN_REMOTE"
        const val EXTRA_OPEN_REMOTE_PATH = "ca.pkay.rcloneexplorer.GLOBAL_SEARCH_OPEN_PATH"
        const val EXTRA_MOVE_FILE_ITEM = "ca.pkay.rcloneexplorer.GLOBAL_SEARCH_MOVE_ITEM"
        private const val FILE_PICKER_DOWNLOAD_RESULT = 204
        private const val FILE_PICKER_SYNC_RESULT = 45
        private const val SAVED_FILTER = "saved_search_filter"
        private const val SAVED_REMOTE = "saved_search_remote"
        private const val SAVED_RENAME_ITEM = "saved_rename_item"
        private const val SAVED_RENAME_PARENT = "saved_rename_parent"
        private const val SAVED_ACTION_ITEM = "saved_action_item"
        private const val SAVED_ACTION_PARENT = "saved_action_parent"
        private const val SAVED_SYNC_DIRECTION = "saved_sync_direction"
        private const val RENAME_DIALOG_TAG = "rename file"
        private const val DEBOUNCE_MS = 450L
    }

    private lateinit var searchInput: EditText
    private lateinit var clearButton: ImageButton
    private lateinit var typeChipGroup: ChipGroup
    private lateinit var remoteChipGroup: ChipGroup
    private lateinit var progressBar: LinearProgressIndicator
    private lateinit var statusText: TextView
    private lateinit var emptyText: TextView
    private lateinit var adapter: GlobalSearchAdapter

    private val mainHandler = Handler(Looper.getMainLooper())
    private val actionExecutor = Executors.newCachedThreadPool()
    private var pendingSearch: Runnable? = null
    private lateinit var searchEngine: RemoteSearchEngine

    @Volatile
    private var isActivityActive = false

    @Volatile
    private var allRemotes: List<RemoteItem> = emptyList()
    private var selectedRemoteName: String? = null // null = all non-hidden remotes
    private var currentFilter = RemoteSearchEngine.ItemFilter.BOTH
    private var activeQuery = ""
    @Volatile
    private var searchGeneration = 0L
    private var completedRemotes = 0
    private var targetedRemotesCount = 0
    private var errorCount = 0
    private var liveMatchCount = 0
    private val pendingMatches = ArrayList<GlobalSearchAdapter.SearchEntry>()
    private var flushMatchesRunnable: Runnable? = null

    private var pendingRenameEntry: GlobalSearchAdapter.SearchEntry? = null
    private var pendingActionEntry: GlobalSearchAdapter.SearchEntry? = null
    private var pendingSyncDirection: Int = SyncDirectionObject.SYNC_LOCAL_TO_REMOTE
    private var favoriteKeys: Set<Pair<String, String>> = emptySet()

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(RuntimeConfiguration.attach(this, newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        val themeConfig = ThemeEngine.applyThemeOverlays(this)
        super.onCreate(savedInstanceState)
        if (ca.pkay.rcloneexplorer.security.VaultManager.isLocked(this)) {
            startActivity(Intent(this, VaultUnlockActivity::class.java))
            finish()
            return
        }
        ThemeEngine.applySystemBars(this, themeConfig)
        isActivityActive = true
        setContentView(R.layout.activity_global_search)

        searchEngine = RemoteSearchEngine(applicationContext)

        searchInput = findViewById(R.id.global_search_input)
        clearButton = findViewById(R.id.global_search_clear)
        typeChipGroup = findViewById(R.id.global_search_type_chips)
        remoteChipGroup = findViewById(R.id.global_search_remote_chips)
        progressBar = findViewById(R.id.global_search_progress)
        statusText = findViewById(R.id.global_search_status)
        emptyText = findViewById(R.id.global_search_empty)

        findViewById<ImageButton>(R.id.global_search_back).setOnClickListener {
            finish()
        }

        clearButton.setOnClickListener {
            searchInput.setText("")
            cancelSearch()
            adapter.clear()
            emptyText.visibility = View.GONE
            statusText.setText(R.string.global_search_empty_prompt)
        }

        adapter = GlobalSearchAdapter(
            onItemClick = { entry -> handleEntryClick(entry) },
            onOptionsClick = { anchor, entry -> showEntryOptions(anchor, entry) }
        )

        val recyclerView = findViewById<RecyclerView>(R.id.global_search_results)
        recyclerView.setHasFixedSize(true)
        recyclerView.layoutManager = LinearLayoutManager(this)
        recyclerView.adapter = adapter

        if (savedInstanceState != null) {
            val savedFilterName = savedInstanceState.getString(SAVED_FILTER)
            if (savedFilterName != null) {
                currentFilter = try {
                    RemoteSearchEngine.ItemFilter.valueOf(savedFilterName)
                } catch (_: IllegalArgumentException) {
                    RemoteSearchEngine.ItemFilter.BOTH
                }
            }
            selectedRemoteName = savedInstanceState.getString(SAVED_REMOTE)
            @Suppress("DEPRECATION")
            val savedRenameItem = savedInstanceState.getParcelable<FileItem>(SAVED_RENAME_ITEM)
            if (savedRenameItem != null) {
                pendingRenameEntry = GlobalSearchAdapter.SearchEntry(
                    item = savedRenameItem,
                    relativeParentPath = savedInstanceState.getString(SAVED_RENAME_PARENT).orEmpty()
                )
            }
            @Suppress("DEPRECATION")
            val savedActionItem = savedInstanceState.getParcelable<FileItem>(SAVED_ACTION_ITEM)
            if (savedActionItem != null) {
                pendingActionEntry = GlobalSearchAdapter.SearchEntry(
                    item = savedActionItem,
                    relativeParentPath = savedInstanceState.getString(SAVED_ACTION_PARENT).orEmpty()
                )
            }
            pendingSyncDirection = savedInstanceState.getInt(
                SAVED_SYNC_DIRECTION,
                SyncDirectionObject.SYNC_LOCAL_TO_REMOTE
            )
            when (currentFilter) {
                RemoteSearchEngine.ItemFilter.FILES_ONLY -> typeChipGroup.check(R.id.chip_filter_files)
                RemoteSearchEngine.ItemFilter.FOLDERS_ONLY -> typeChipGroup.check(R.id.chip_filter_folders)
                RemoteSearchEngine.ItemFilter.BOTH -> typeChipGroup.check(R.id.chip_filter_both)
            }
        }

        loadRemotes()
        setupListeners()

        if (savedInstanceState == null) {
            searchInput.requestFocus()
            val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            imm?.showSoftInput(searchInput, InputMethodManager.SHOW_IMPLICIT)
        }
    }

    override fun onResume() {
        super.onResume()
        refreshFavoriteKeys()
    }

    private fun refreshFavoriteKeys() {
        if (actionExecutor.isShutdown || VaultManager.isLocked(this)) return
        val appCtx = applicationContext
        actionExecutor.execute {
            val keys = FavoritesRepository.getAllFavoriteKeys(appCtx)
            mainHandler.post {
                if (!isActivityActive || isFinishing || isDestroyed) return@post
                favoriteKeys = keys
                adapter.setFavoriteKeys(keys)
            }
        }
    }

    private fun loadRemotes() {
        val appContext = applicationContext
        val hidden = PreferenceManager.getDefaultSharedPreferences(appContext)
            .getStringSet(getString(R.string.shared_preferences_hidden_remotes), emptySet())
            ?.toSet() ?: emptySet()
        if (actionExecutor.isShutdown) return
        actionExecutor.execute {
            val loaded = Rclone(appContext).getRemotes()
                .filter { it.name !in hidden }
                .toMutableList()
            RemoteItem.prepareDisplay(appContext, loaded)
            val sorted = loaded.sorted()
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                allRemotes = sorted
                remoteChipGroup.removeAllViews()
                val allChip = Chip(this).apply {
                    id = View.generateViewId()
                    text = getString(R.string.global_search_filter_all)
                    isCheckable = true
                    isChecked = selectedRemoteName == null
                    tag = null
                }
                remoteChipGroup.addView(allChip)

                var matchedSavedRemote = false
                allRemotes.forEach { remote ->
                    val isSelected = remote.name == selectedRemoteName
                    if (isSelected) matchedSavedRemote = true
                    val chip = Chip(this).apply {
                        id = View.generateViewId()
                        text = remote.displayName
                        isCheckable = true
                        isChecked = isSelected
                        tag = remote.name
                    }
                    remoteChipGroup.addView(chip)
                }
                if (selectedRemoteName != null && !matchedSavedRemote) {
                    selectedRemoteName = null
                    allChip.isChecked = true
                }

                if (allRemotes.isEmpty()) {
                    statusText.setText(R.string.global_search_no_remotes)
                } else if (searchInput.text.toString().trim().isNotEmpty()) {
                    triggerSearchNow(searchInput.text.toString())
                }
            }
        }
    }

    private fun setupListeners() {
        searchInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                triggerSearchNow(searchInput.text.toString())
                true
            } else {
                false
            }
        }

        searchInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun afterTextChanged(s: Editable?) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                val query = s?.toString().orEmpty()
                clearButton.visibility = if (query.isEmpty()) View.GONE else View.VISIBLE
                scheduleSearch(query)
            }
        })

        typeChipGroup.setOnCheckedStateChangeListener { _, checkedIds ->
            val id = checkedIds.firstOrNull() ?: R.id.chip_filter_both
            currentFilter = when (id) {
                R.id.chip_filter_files -> RemoteSearchEngine.ItemFilter.FILES_ONLY
                R.id.chip_filter_folders -> RemoteSearchEngine.ItemFilter.FOLDERS_ONLY
                else -> RemoteSearchEngine.ItemFilter.BOTH
            }
            if (searchInput.text.toString().trim().isNotEmpty()) {
                triggerSearchNow(searchInput.text.toString())
            }
        }

        remoteChipGroup.setOnCheckedStateChangeListener { group, checkedIds ->
            val id = checkedIds.firstOrNull()
            selectedRemoteName = id?.let { group.findViewById<Chip>(it)?.tag as? String }
            if (searchInput.text.toString().trim().isNotEmpty()) {
                triggerSearchNow(searchInput.text.toString())
            }
        }
    }

    private fun scheduleSearch(query: String) {
        cancelSearch()
        val trimmed = query.trim()
        if (trimmed.isEmpty()) {
            adapter.clear()
            emptyText.visibility = View.GONE
            statusText.setText(if (allRemotes.isEmpty()) R.string.global_search_no_remotes else R.string.global_search_empty_prompt)
            return
        }
        val task = Runnable { triggerSearchNow(trimmed) }
        pendingSearch = task
        mainHandler.postDelayed(task, DEBOUNCE_MS)
    }

    private fun triggerSearchNow(rawQuery: String) {
        cancelSearch()
        val query = rawQuery.trim()
        if (query.isEmpty()) {
            return
        }
        val targets = allRemotes
            .filter { selectedRemoteName == null || it.name == selectedRemoteName }
            .map { Triple(it, "//${it.name}", false) }

        if (targets.isEmpty()) {
            statusText.setText(R.string.global_search_no_remotes)
            return
        }

        activeQuery = query
        val generation = synchronized(pendingMatches) { ++searchGeneration }
        completedRemotes = 0
        targetedRemotesCount = targets.size
        errorCount = 0
        liveMatchCount = 0
        adapter.clear()
        emptyText.visibility = View.GONE
        progressBar.visibility = View.VISIBLE
        statusText.text = getString(R.string.global_search_progress, 0, targetedRemotesCount, 0)

        val options = RemoteSearchEngine.SearchOptions(
            query = query,
            filter = currentFilter,
            maxResultsPerRemote = RemoteSearchEngine.DEFAULT_MAX_PER_REMOTE,
            maxTotalResults = RemoteSearchEngine.DEFAULT_MAX_TOTAL,
            timeoutSeconds = RemoteSearchEngine.DEFAULT_TIMEOUT_SECONDS
        )

        searchEngine.searchRemotes(targets, options, object : RemoteSearchEngine.SearchCallback {
            override fun onMatch(item: FileItem, relativeParentPath: String) {
                synchronized(pendingMatches) {
                    if (generation != searchGeneration) return
                    pendingMatches.add(GlobalSearchAdapter.SearchEntry(item, relativeParentPath))
                }
                mainHandler.post {
                    if (isFinishing || isDestroyed || generation != searchGeneration) {
                        return@post
                    }
                    if (flushMatchesRunnable == null) {
                        val flush = Runnable { flushPendingMatches(generation) }
                        flushMatchesRunnable = flush
                        mainHandler.postDelayed(flush, 100L)
                    }
                }
            }

            override fun onRemoteComplete(outcome: RemoteSearchEngine.RemoteSearchOutcome) {
                mainHandler.post {
                    if (isFinishing || isDestroyed || generation != searchGeneration) {
                        return@post
                    }
                    flushPendingMatches(generation)
                    completedRemotes++
                    if (outcome.errorMessage != null || outcome.timedOut) {
                        errorCount++
                    }
                    statusText.text = getString(
                        R.string.global_search_progress,
                        completedRemotes,
                        targetedRemotesCount,
                        liveMatchCount
                    )
                }
            }

            override fun onAllComplete(totalMatches: Int, cancelled: Boolean) {
                mainHandler.post {
                    if (isFinishing || isDestroyed || cancelled || generation != searchGeneration) {
                        return@post
                    }
                    flushPendingMatches(generation)
                    progressBar.visibility = View.INVISIBLE
                    emptyText.visibility = if (totalMatches == 0) View.VISIBLE else View.GONE
                    statusText.text = if (errorCount > 0) {
                        getString(R.string.global_search_done_with_errors, targetedRemotesCount, totalMatches, errorCount)
                    } else {
                        getString(R.string.global_search_done, targetedRemotesCount, totalMatches)
                    }
                }
            }
        })
    }

    private fun flushPendingMatches(generation: Long) {
        flushMatchesRunnable?.let { mainHandler.removeCallbacks(it) }
        flushMatchesRunnable = null
        val batch: List<GlobalSearchAdapter.SearchEntry>
        synchronized(pendingMatches) {
            if (pendingMatches.isEmpty()) return
            batch = ArrayList(pendingMatches)
            pendingMatches.clear()
        }
        if (isFinishing || isDestroyed || generation != searchGeneration) return
        liveMatchCount += batch.size
        adapter.appendEntries(batch)
        statusText.text = getString(
            R.string.global_search_progress,
            completedRemotes,
            targetedRemotesCount,
            liveMatchCount
        )
    }

    private fun handleEntryClick(entry: GlobalSearchAdapter.SearchEntry) {
        hideKeyboard()
        val item = entry.item
        if (item.isDir) {
            openEntryLocation(entry)
            return
        }
        if (VaultManager.isLocked(this)) {
            return
        }
        val remote = item.remote ?: return
        if (RemoteFileActions.isStreamable(item.mimeType, item.isDir)) {
            streamItem(remote, item, RemoteFileActions.STREAM_OPEN_AS_DEFAULT)
        } else {
            downloadAndOpenItem(remote, item, RemoteFileActions.OPEN_AS_DEFAULT)
        }
    }

    private fun showEntryOptions(anchor: View, entry: GlobalSearchAdapter.SearchEntry) {
        hideKeyboard()
        if (VaultManager.isLocked(this)) {
            return
        }
        val item = entry.item
        val remote = item.remote ?: return
        val isFav = favoriteKeys.contains(remote.name to FavoriteItem.normalizePath(remote.name, item.path))
        RemoteFileActions.showFilePopupMenu(
            context = this,
            anchor = anchor,
            remote = remote,
            fileItem = item,
            showOpenContainingFolder = !item.isDir,
            isFavorite = isFav
        ) { menuId ->
            when (menuId) {
                R.id.action_file_properties -> {
                    RemoteFileActions.showFileProperties(supportFragmentManager, remote, item)
                }
                R.id.action_open_as -> {
                    RemoteFileActions.showOpenAsDialog(supportFragmentManager, item)
                }
                R.id.action_download -> {
                    pendingActionEntry = entry
                    val intent = Intent(this, FilePicker::class.java).apply {
                        putExtra(FilePicker.FILE_PICKER_PICK_DESTINATION_TYPE, true)
                    }
                    @Suppress("DEPRECATION")
                    startActivityForResult(intent, FILE_PICKER_DOWNLOAD_RESULT)
                }
                R.id.action_move -> {
                    openEntryLocation(entry, moveItem = item)
                }
                R.id.action_rename -> {
                    pendingRenameEntry = entry
                    if (!supportFragmentManager.isStateSaved) {
                        InputDialog()
                            .setTitle(R.string.rename_file)
                            .setMessage(R.string.type_new_file_name)
                            .setNegativeButton(R.string.cancel)
                            .setPositiveButton(R.string.okay_confirmation)
                            .setFilledText(item.name)
                            .setTag(RENAME_DIALOG_TAG)
                            .show(supportFragmentManager, "input dialog")
                    }
                }
                R.id.action_delete -> {
                    val parentPath = RemoteFileActions.normalizeOpenTargetPath(
                        remote.name,
                        entry.relativeParentPath
                    )
                    RemoteFileActions.showDeleteConfirmDialog(
                        context = this,
                        remote = remote,
                        deleteList = listOf(item),
                        currentPath = parentPath
                    ) {
                        val remaining = adapter.removeEntry(entry)
                        if (remaining == 0 && searchInput.text.toString().trim().isNotEmpty() &&
                            progressBar.visibility != View.VISIBLE
                        ) {
                            emptyText.visibility = View.VISIBLE
                        }
                    }
                }
                R.id.action_link -> {
                    RemoteFileActions.generateAndShowLink(
                        contextProvider = { if (isActivityActive && !isFinishing && !isDestroyed) this else null },
                        appContext = applicationContext,
                        fragmentManager = supportFragmentManager,
                        lifecycle = lifecycle,
                        isActive = { isActivityActive && !isFinishing && !isDestroyed },
                        executor = actionExecutor,
                        mainHandler = mainHandler,
                        remote = remote,
                        linkPath = item.path
                    )
                }
                R.id.action_serve -> {
                    RemoteFileActions.showServeProtocolDialog(this, remote, item)
                }
                R.id.action_sync -> {
                    RemoteFileActions.showSyncDirectionDialog(this) { direction ->
                        pendingActionEntry = entry
                        pendingSyncDirection = direction
                        val intent = Intent(this, FilePicker::class.java).apply {
                            putExtra(FilePicker.FILE_PICKER_PICK_DESTINATION_TYPE, true)
                        }
                        @Suppress("DEPRECATION")
                        startActivityForResult(intent, FILE_PICKER_SYNC_RESULT)
                    }
                }
                R.id.action_open_folder -> {
                    openEntryLocation(entry, forceParent = true)
                }
                R.id.action_toggle_favorite -> {
                    toggleEntryFavorite(remote, item)
                }
                else -> return@showFilePopupMenu false
            }
            true
        }
    }

    private fun toggleEntryFavorite(remote: RemoteItem, item: FileItem) {
        if (actionExecutor.isShutdown || VaultManager.isLocked(this)) return
        val appCtx = applicationContext
        val favItem = FavoritesRepository.buildFavoriteItem(remote, item)
        actionExecutor.execute {
            val added = FavoritesRepository.toggle(appCtx, favItem)
            val keys = FavoritesRepository.getAllFavoriteKeys(appCtx)
            mainHandler.post {
                if (!isActivityActive || isFinishing || isDestroyed) return@post
                favoriteKeys = keys
                adapter.setFavoriteKeys(keys)
                val msg = if (added) R.string.added_to_favorites else R.string.removed_from_favorites
                Toasty.info(this, getString(msg), Toast.LENGTH_SHORT, true).show()
            }
        }
    }

    private fun downloadAndOpenItem(remote: RemoteItem, item: FileItem, openAs: Int) {
        RemoteFileActions.downloadAndOpen(
            hostContextProvider = { if (isActivityActive && !isFinishing && !isDestroyed) this else null },
            appContext = applicationContext,
            fragmentManager = supportFragmentManager,
            lifecycle = lifecycle,
            isActive = { isActivityActive && !isFinishing && !isDestroyed },
            executor = actionExecutor,
            mainHandler = mainHandler,
            remote = remote,
            fileItem = item,
            openAs = openAs
        )
    }

    private fun streamItem(remote: RemoteItem, item: FileItem, openAs: Int) {
        RemoteFileActions.streamFile(
            hostActivityProvider = { if (isActivityActive && !isFinishing && !isDestroyed) this else null },
            hostContextProvider = { if (isActivityActive && !isFinishing && !isDestroyed) this else null },
            appContext = applicationContext,
            fragmentManager = supportFragmentManager,
            lifecycle = lifecycle,
            isActive = { isActivityActive && !isFinishing && !isDestroyed },
            executor = actionExecutor,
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

    override fun onPositive(tag: String?, input: String) {
        if (tag != RENAME_DIALOG_TAG) return
        val entry = pendingRenameEntry ?: return
        pendingRenameEntry = null
        if (VaultManager.isLocked(this)) return
        val trimmed = input.trim()
        if (trimmed.isEmpty() || entry.item.name == trimmed) return
        val newPath = RemoteFileActions.buildRenameTargetPath(entry.item.path, trimmed)
        if (newPath == null) {
            Toasty.error(this, getString(R.string.error_moving_file), Toast.LENGTH_SHORT, true).show()
            return
        }
        val remote = entry.item.remote ?: return
        if (actionExecutor.isShutdown) return
        val appCtx = applicationContext
        actionExecutor.execute {
            val success = Rclone(appCtx).moveTo(remote, entry.item.path, newPath)
            val updatedKeys = if (success) {
                FavoritesRepository.handleItemRenamed(
                    appCtx,
                    remote.name,
                    entry.item.path,
                    newPath,
                    trimmed,
                    entry.item.isDir
                )
                FavoritesRepository.getAllFavoriteKeys(appCtx)
            } else {
                null
            }
            mainHandler.post {
                if (!isActivityActive || isFinishing || isDestroyed) return@post
                if (success) {
                    if (updatedKeys != null) {
                        favoriteKeys = updatedKeys
                        adapter.setFavoriteKeys(updatedKeys)
                    }
                    val updatedEntry = entry.copy(item = entry.item.renamed(newPath, trimmed))
                    adapter.updateRenamedEntry(entry, updatedEntry)
                    Toasty.success(this, getString(R.string.file_renamed_success), Toast.LENGTH_SHORT, true).show()
                } else {
                    Toasty.error(this, getString(R.string.error_moving_file), Toast.LENGTH_SHORT, true).show()
                }
            }
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        when (requestCode) {
            RemoteFileActions.STREAMING_INTENT_RESULT -> {
                RemoteFileActions.stopStreaming(this)
            }
            FILE_PICKER_DOWNLOAD_RESULT -> {
                val entry = pendingActionEntry
                pendingActionEntry = null
                if (resultCode != RESULT_OK || data == null || entry == null || VaultManager.isLocked(this)) {
                    return
                }
                val remote = entry.item.remote ?: return
                val selectedPath = data.getStringExtra(FilePicker.FILE_PICKER_RESULT) ?: return
                EphemeralTaskManager.queueDownload(this, remote, entry.item, selectedPath)
            }
            FILE_PICKER_SYNC_RESULT -> {
                val entry = pendingActionEntry
                pendingActionEntry = null
                if (resultCode != RESULT_OK || data == null || entry == null || VaultManager.isLocked(this)) {
                    return
                }
                val remote = entry.item.remote ?: return
                val selectedPath = data.getStringExtra(FilePicker.FILE_PICKER_RESULT) ?: return
                val ephemeralTask = Task(-1).apply {
                    remoteId = remote.name
                    localPath = selectedPath
                    direction = pendingSyncDirection
                    remotePath = entry.item.path
                }
                SyncManager(this).queueEphemeral(ephemeralTask)
            }
        }
    }

    private fun openEntryLocation(
        entry: GlobalSearchAdapter.SearchEntry,
        forceParent: Boolean = false,
        moveItem: FileItem? = null
    ) {
        val remoteName = entry.item.remote?.name ?: return
        val targetPath = if (entry.item.isDir && !forceParent && moveItem == null) {
            entry.item.path
        } else {
            RemoteFileActions.normalizeOpenTargetPath(remoteName, entry.relativeParentPath)
        }
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(EXTRA_OPEN_REMOTE_NAME, remoteName)
            putExtra(EXTRA_OPEN_REMOTE_PATH, targetPath)
            if (moveItem != null) {
                putExtra(EXTRA_MOVE_FILE_ITEM, moveItem)
            }
            ca.pkay.rcloneexplorer.security.InternalIntentGuard.attach(this)
        }
        startActivity(intent)
        finish()
    }

    private fun hideKeyboard() {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        val focused = currentFocus ?: searchInput
        imm?.hideSoftInputFromWindow(focused.windowToken, 0)
    }

    private fun cancelSearch() {
        activeQuery = ""
        pendingSearch?.let { mainHandler.removeCallbacks(it) }
        pendingSearch = null
        flushMatchesRunnable?.let { mainHandler.removeCallbacks(it) }
        flushMatchesRunnable = null
        synchronized(pendingMatches) {
            searchGeneration++
            pendingMatches.clear()
        }
        searchEngine.cancel()
        progressBar.visibility = View.INVISIBLE
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(SAVED_FILTER, currentFilter.name)
        selectedRemoteName?.let { outState.putString(SAVED_REMOTE, it) }
        pendingRenameEntry?.let {
            outState.putParcelable(SAVED_RENAME_ITEM, it.item)
            outState.putString(SAVED_RENAME_PARENT, it.relativeParentPath)
        }
        pendingActionEntry?.let {
            outState.putParcelable(SAVED_ACTION_ITEM, it.item)
            outState.putString(SAVED_ACTION_PARENT, it.relativeParentPath)
        }
        outState.putInt(SAVED_SYNC_DIRECTION, pendingSyncDirection)
    }

    override fun onDestroy() {
        isActivityActive = false
        cancelSearch()
        mainHandler.removeCallbacksAndMessages(null)
        actionExecutor.shutdown()
        super.onDestroy()
    }
}
