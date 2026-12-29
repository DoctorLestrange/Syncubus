package ca.pkay.rcloneexplorer.Fragments

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.RecyclerViewAdapters.LogRecyclerViewAdapter
import ca.pkay.rcloneexplorer.util.SyncLog
import jp.wasabeef.recyclerview.animators.LandingAnimator
import java.util.concurrent.Executors

class LogFragment : Fragment() {
    private var fragmentView: View? = null
    private var adapter: LogRecyclerViewAdapter? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        activity?.setTitle(R.string.logFragment)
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
        val recyclerView = view.findViewById<RecyclerView>(R.id.log_list)
        recyclerView.setHasFixedSize(true)
        recyclerView.layoutManager = LinearLayoutManager(view.context)
        recyclerView.itemAnimator = LandingAnimator()
        val logAdapter = LogRecyclerViewAdapter(ArrayList())
        recyclerView.adapter = logAdapter
        adapter = logAdapter
        return view
    }

    override fun onResume() {
        super.onResume()
        loadLogsAsync()
    }

    override fun onDestroyView() {
        mainHandler.removeCallbacksAndMessages(null)
        adapter = null
        fragmentView = null
        super.onDestroyView()
    }

    private fun loadLogsAsync() {
        val appCtx = context?.applicationContext ?: return
        ioExecutor.execute {
            val entries = SyncLog.getLog(appCtx)
            mainHandler.post {
                if (fragmentView == null) return@post
                adapter?.setList(entries)
            }
        }
    }

    companion object {
        private val ioExecutor = Executors.newSingleThreadExecutor { r ->
            Thread(r, "syncubus-log-loader").apply { isDaemon = true }
        }

        @JvmStatic
        fun newInstance(): LogFragment = LogFragment()
    }
}
