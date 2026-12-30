package ca.pkay.rcloneexplorer.Fragments

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.DefaultItemAnimator
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import ca.pkay.rcloneexplorer.Activities.MainActivity
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.RecyclerViewAdapters.LogRecyclerViewAdapter
import ca.pkay.rcloneexplorer.ui.TopRowActions
import ca.pkay.rcloneexplorer.util.SyncLog
import com.google.android.material.chip.ChipGroup
import org.json.JSONObject
import java.util.concurrent.Executors

class LogFragment : Fragment() {
    private var fragmentView: View? = null
    private var adapter: LogRecyclerViewAdapter? = null
    private var emptyState: View? = null
    private var allEntries: List<JSONObject> = emptyList()
    private var activeFilter: Int = FILTER_ALL
    private val mainHandler = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        @Suppress("DEPRECATION")
        setHasOptionsMenu(false)
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View? {
        val view = inflater.inflate(R.layout.fragment_logs, container, false)
        fragmentView = view
        TopRowActions.bind(view, activity as? MainActivity)
        emptyState = view.findViewById(R.id.logs_empty_state)
        val recyclerView = view.findViewById<RecyclerView>(R.id.log_list)
        recyclerView.setHasFixedSize(true)
        recyclerView.layoutManager = LinearLayoutManager(view.context)
        recyclerView.itemAnimator = DefaultItemAnimator()
        val logAdapter = LogRecyclerViewAdapter(ArrayList())
        recyclerView.adapter = logAdapter
        adapter = logAdapter

        view.findViewById<ChipGroup>(R.id.logs_filter_chips)?.setOnCheckedStateChangeListener { _, checkedIds ->
            activeFilter = when (checkedIds.firstOrNull()) {
                R.id.logs_chip_errors -> FILTER_ERRORS
                R.id.logs_chip_info -> FILTER_INFO
                else -> FILTER_ALL
            }
            applyFilter()
        }
        return view
    }

    override fun onResume() {
        super.onResume()
        if (!isHidden) {
            activity?.setTitle(R.string.logFragment)
            loadLogsAsync()
        }
    }

    override fun onHiddenChanged(hidden: Boolean) {
        super.onHiddenChanged(hidden)
        if (!hidden && view != null) {
            activity?.setTitle(R.string.logFragment)
            loadLogsAsync()
        }
    }

    override fun onDestroyView() {
        mainHandler.removeCallbacksAndMessages(null)
        adapter = null
        emptyState = null
        fragmentView = null
        super.onDestroyView()
    }

    private fun loadLogsAsync() {
        val appCtx = context?.applicationContext ?: return
        ioExecutor.execute {
            val entries = SyncLog.getLog(appCtx)
            mainHandler.post {
                if (fragmentView == null) return@post
                allEntries = entries
                applyFilter()
            }
        }
    }

    private fun applyFilter() {
        val filtered = when (activeFilter) {
            FILTER_ERRORS -> allEntries.filter { it.optInt(SyncLog.TYPE, SyncLog.TYPE_INFO) == SyncLog.TYPE_ERROR }
            FILTER_INFO -> allEntries.filter { it.optInt(SyncLog.TYPE, SyncLog.TYPE_INFO) != SyncLog.TYPE_ERROR }
            else -> allEntries
        }
        adapter?.setList(filtered)
        emptyState?.visibility = if (filtered.isEmpty()) View.VISIBLE else View.GONE
    }

    companion object {
        private const val FILTER_ALL = 0
        private const val FILTER_ERRORS = 1
        private const val FILTER_INFO = 2

        private val ioExecutor = Executors.newSingleThreadExecutor { r ->
            Thread(r, "syncubus-log-loader").apply { isDaemon = true }
        }

        @JvmStatic
        fun newInstance(): LogFragment = LogFragment()
    }
}
