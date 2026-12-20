package ca.pkay.rcloneexplorer.Fragments

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import ca.pkay.rcloneexplorer.Activities.TaskActivity
import ca.pkay.rcloneexplorer.Database.DatabaseHandler
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.RecyclerViewAdapters.TasksRecyclerViewAdapter
import jp.wasabeef.recyclerview.animators.LandingAnimator

class TasksFragment : Fragment() {
    private var fragmentView: View? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        activity?.setTitle(R.string.tasks)
        @Suppress("DEPRECATION")
        setHasOptionsMenu(false)
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View? {
        val view = inflater.inflate(R.layout.fragment_tasks, container, false)
        fragmentView = view
        populateTaskList(view)

        val intent = Intent(view.context, TaskActivity::class.java)
        view.findViewById<View>(R.id.newTask).setOnClickListener { startActivity(intent) }
        view.findViewById<View>(R.id.newTask_empty).setOnClickListener { startActivity(intent) }
        return view
    }

    override fun onResume() {
        super.onResume()
        populateTaskList(fragmentView)
    }

    override fun onDestroyView() {
        fragmentView = null
        super.onDestroyView()
    }

    private fun updateVisibilities(view: View?, hasTasks: Boolean) {
        if (view == null) return
        if (hasTasks) {
            view.findViewById<View>(R.id.layout_error).visibility = View.GONE
            view.findViewById<View>(R.id.layout_tasklist).visibility = View.VISIBLE
        } else {
            view.findViewById<View>(R.id.layout_error).visibility = View.VISIBLE
            view.findViewById<View>(R.id.layout_tasklist).visibility = View.GONE
        }
    }

    private fun populateTaskList(v: View?) {
        if (v == null) return
        val c = v.context
        val dbHandler = DatabaseHandler(c)
        val tasks = try {
            dbHandler.allTasks.toMutableList()
        } finally {
            dbHandler.close()
        }
        val recyclerView = v.findViewById<RecyclerView>(R.id.task_list)
        recyclerView.layoutManager = LinearLayoutManager(c)
        recyclerView.itemAnimator = LandingAnimator()
        val adapter = TasksRecyclerViewAdapter(tasks, c)
        adapter.registerAdapterDataObserver(object : RecyclerView.AdapterDataObserver() {
            override fun onChanged() = updateVisibilities(fragmentView, adapter.itemCount > 0)
            override fun onItemRangeInserted(positionStart: Int, itemCount: Int) =
                updateVisibilities(fragmentView, adapter.itemCount > 0)
            override fun onItemRangeRemoved(positionStart: Int, itemCount: Int) =
                updateVisibilities(fragmentView, adapter.itemCount > 0)
        })
        recyclerView.adapter = adapter
        updateVisibilities(v, tasks.isNotEmpty())
    }

    companion object {
        @JvmStatic
        fun newInstance(): TasksFragment = TasksFragment()
    }
}
