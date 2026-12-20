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
    private var childAttachListener: RecyclerView.OnChildAttachStateChangeListener? = null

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
        updateVisibilities(view)

        val intent = Intent(view.context, TaskActivity::class.java)
        view.findViewById<View>(R.id.newTask).setOnClickListener { startActivity(intent) }
        view.findViewById<View>(R.id.newTask_empty).setOnClickListener { startActivity(intent) }
        return view
    }

    override fun onResume() {
        super.onResume()
        populateTaskList(fragmentView)
        updateVisibilities(fragmentView)
    }

    private fun updateVisibilities(view: View?) {
        if (view == null) return
        val dbHandler = DatabaseHandler(view.context)
        if (dbHandler.allTasks.isNotEmpty()) {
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
        val recyclerView = v.findViewById<RecyclerView>(R.id.task_list)
        recyclerView.layoutManager = LinearLayoutManager(c)
        recyclerView.itemAnimator = LandingAnimator()
        recyclerView.adapter = TasksRecyclerViewAdapter(dbHandler.allTasks.toMutableList(), c)
        childAttachListener?.let { recyclerView.removeOnChildAttachStateChangeListener(it) }
        val listener = object : RecyclerView.OnChildAttachStateChangeListener {
            override fun onChildViewAttachedToWindow(view: View) = updateVisibilities(fragmentView)
            override fun onChildViewDetachedFromWindow(view: View) = updateVisibilities(fragmentView)
        }
        childAttachListener = listener
        recyclerView.addOnChildAttachStateChangeListener(listener)
    }

    companion object {
        @JvmStatic
        fun newInstance(): TasksFragment = TasksFragment()
    }
}
