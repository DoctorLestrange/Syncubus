package ca.pkay.rcloneexplorer.Fragments

import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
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
import java.util.concurrent.Executors

class TasksFragment : Fragment() {
    private var fragmentView: View? = null
    private var adapter: TasksRecyclerViewAdapter? = null
    private val mainHandler = Handler(Looper.getMainLooper())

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
        val c = view.context
        val recyclerView = view.findViewById<RecyclerView>(R.id.task_list)
        recyclerView.setHasFixedSize(true)
        recyclerView.layoutManager = LinearLayoutManager(c)
        recyclerView.itemAnimator = LandingAnimator()
        val tasksAdapter = TasksRecyclerViewAdapter(ArrayList(), c)
        tasksAdapter.registerAdapterDataObserver(object : RecyclerView.AdapterDataObserver() {
            override fun onChanged() = updateVisibilities(fragmentView, tasksAdapter.itemCount > 0)
            override fun onItemRangeInserted(positionStart: Int, itemCount: Int) =
                updateVisibilities(fragmentView, tasksAdapter.itemCount > 0)
            override fun onItemRangeRemoved(positionStart: Int, itemCount: Int) =
                updateVisibilities(fragmentView, tasksAdapter.itemCount > 0)
        })
        recyclerView.adapter = tasksAdapter
        adapter = tasksAdapter

        val intent = Intent(c, TaskActivity::class.java)
        view.findViewById<View>(R.id.newTask).setOnClickListener { startActivity(intent) }
        view.findViewById<View>(R.id.newTask_empty).setOnClickListener { startActivity(intent) }
        return view
    }

    override fun onResume() {
        super.onResume()
        loadTasksAsync()
    }

    override fun onDestroyView() {
        mainHandler.removeCallbacksAndMessages(null)
        adapter = null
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

    private fun loadTasksAsync() {
        val appCtx = context?.applicationContext ?: return
        ioExecutor.execute {
            val tasks = ArrayList(DatabaseHandler.getInstance(appCtx).allTasks)
            mainHandler.post {
                val targetView = fragmentView ?: return@post
                adapter?.setList(tasks)
                updateVisibilities(targetView, tasks.isNotEmpty())
            }
        }
    }

    companion object {
        private val ioExecutor = Executors.newSingleThreadExecutor { r ->
            Thread(r, "syncubus-tasks-loader").apply { isDaemon = true }
        }

        @JvmStatic
        fun newInstance(): TasksFragment = TasksFragment()
    }
}
