package ca.pkay.rcloneexplorer.Fragments

import android.os.Bundle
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

class LogFragment : Fragment() {
    private var fragmentView: View? = null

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
        populateLogs(view)
        return view
    }

    override fun onResume() {
        super.onResume()
        fragmentView?.let { populateLogs(it) }
    }

    override fun onDestroyView() {
        fragmentView = null
        super.onDestroyView()
    }

    private fun populateLogs(v: View) {
        val c = v.context
        val recyclerView = v.findViewById<RecyclerView>(R.id.log_list)
        recyclerView.layoutManager = LinearLayoutManager(c)
        recyclerView.itemAnimator = LandingAnimator()
        recyclerView.adapter = LogRecyclerViewAdapter(SyncLog.getLog(c))
    }

    companion object {
        @JvmStatic
        fun newInstance(): LogFragment = LogFragment()
    }
}
