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
import androidx.appcompat.app.AppCompatActivity
import androidx.preference.PreferenceManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.RuntimeConfiguration
import ca.pkay.rcloneexplorer.search.GlobalSearchAdapter
import ca.pkay.rcloneexplorer.search.RemoteSearchEngine
import ca.pkay.rcloneexplorer.util.ActivityHelper
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.progressindicator.LinearProgressIndicator

class GlobalSearchActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_OPEN_REMOTE_NAME = "ca.pkay.rcloneexplorer.GLOBAL_SEARCH_OPEN_REMOTE"
        const val EXTRA_OPEN_REMOTE_PATH = "ca.pkay.rcloneexplorer.GLOBAL_SEARCH_OPEN_PATH"
        private const val SAVED_FILTER = "saved_search_filter"
        private const val SAVED_REMOTE = "saved_search_remote"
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
    private var pendingSearch: Runnable? = null
    private lateinit var searchEngine: RemoteSearchEngine

    @Volatile
    private var allRemotes: List<RemoteItem> = emptyList()
    private var selectedRemoteName: String? = null // null = all non-hidden remotes
    private var currentFilter = RemoteSearchEngine.ItemFilter.BOTH
    private var activeQuery = ""
    private var searchGeneration = 0L
    private var completedRemotes = 0
    private var targetedRemotesCount = 0
    private var errorCount = 0
    private var liveMatchCount = 0

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(RuntimeConfiguration.attach(this, newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ActivityHelper.applyTheme(this)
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

        adapter = GlobalSearchAdapter { entry ->
            openEntryLocation(entry)
        }

        val recyclerView = findViewById<RecyclerView>(R.id.global_search_results)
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
            when (currentFilter) {
                RemoteSearchEngine.ItemFilter.FILES_ONLY -> typeChipGroup.check(R.id.chip_filter_files)
                RemoteSearchEngine.ItemFilter.FOLDERS_ONLY -> typeChipGroup.check(R.id.chip_filter_folders)
                RemoteSearchEngine.ItemFilter.BOTH -> typeChipGroup.check(R.id.chip_filter_both)
            }
        }

        loadRemotes()
        setupListeners()

        searchInput.requestFocus()
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.showSoftInput(searchInput, InputMethodManager.SHOW_IMPLICIT)
    }

    private fun loadRemotes() {
        val appContext = applicationContext
        val hidden = PreferenceManager.getDefaultSharedPreferences(appContext)
            .getStringSet(getString(R.string.shared_preferences_hidden_remotes), emptySet())
            ?.toSet() ?: emptySet()
        Thread {
            val loaded = Rclone(appContext).getRemotes()
                .filter { it.name !in hidden }
                .sorted()
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                allRemotes = loaded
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
        }.start()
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
        val generation = ++searchGeneration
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
                mainHandler.post {
                    if (isFinishing || isDestroyed || generation != searchGeneration) {
                        return@post
                    }
                    liveMatchCount++
                    adapter.addEntry(GlobalSearchAdapter.SearchEntry(item, relativeParentPath))
                    statusText.text = getString(
                        R.string.global_search_progress,
                        completedRemotes,
                        targetedRemotesCount,
                        liveMatchCount
                    )
                }
            }

            override fun onRemoteComplete(outcome: RemoteSearchEngine.RemoteSearchOutcome) {
                mainHandler.post {
                    if (isFinishing || isDestroyed || generation != searchGeneration) {
                        return@post
                    }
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

    private fun openEntryLocation(entry: GlobalSearchAdapter.SearchEntry) {
        val targetPath = if (entry.item.isDir) {
            entry.item.path
        } else {
            entry.relativeParentPath
        }
        val remoteName = entry.item.remote?.name ?: return
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(EXTRA_OPEN_REMOTE_NAME, remoteName)
            putExtra(EXTRA_OPEN_REMOTE_PATH, targetPath)
        }
        startActivity(intent)
        finish()
    }

    private fun cancelSearch() {
        searchGeneration++
        activeQuery = ""
        pendingSearch?.let { mainHandler.removeCallbacks(it) }
        pendingSearch = null
        searchEngine.cancel()
        progressBar.visibility = View.INVISIBLE
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(SAVED_FILTER, currentFilter.name)
        selectedRemoteName?.let { outState.putString(SAVED_REMOTE, it) }
    }

    override fun onDestroy() {
        cancelSearch()
        super.onDestroy()
    }
}
