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
import ca.pkay.rcloneexplorer.Activities.TriggerActivity
import ca.pkay.rcloneexplorer.Database.DatabaseHandler
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.RecyclerViewAdapters.TriggerRecyclerViewAdapter
import ca.pkay.rcloneexplorer.Services.TriggerService
import jp.wasabeef.recyclerview.animators.LandingAnimator

class TriggerFragment : Fragment() {
    private var fragmentView: View? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        activity?.setTitle(R.string.trigger)
        @Suppress("DEPRECATION")
        setHasOptionsMenu(false)
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View? {
        val view = inflater.inflate(R.layout.fragment_trigger, container, false)
        fragmentView = view

        populateTriggerList(view)

        val newTriggerIntent = Intent(view.context, TriggerActivity::class.java)
        view.findViewById<View>(R.id.newTrigger).setOnClickListener { startActivity(newTriggerIntent) }
        view.findViewById<View>(R.id.newTrigger_empty).setOnClickListener { startActivity(newTriggerIntent) }
        view.findViewById<View>(R.id.task_activity_button).setOnClickListener {
            requireActivity().supportFragmentManager.beginTransaction()
                .replace(R.id.flFragment, TasksFragment())
                .commit()
            startActivity(Intent(view.context, TaskActivity::class.java))
        }
        return view
    }

    override fun onResume() {
        super.onResume()
        populateTriggerList(fragmentView)
    }

    override fun onDestroyView() {
        fragmentView = null
        super.onDestroyView()
    }

    private fun updateVisibilities(view: View?, hasTasks: Boolean, hasTriggers: Boolean) {
        if (view == null) return
        view.findViewById<View>(R.id.layout_empty).visibility = View.GONE
        view.findViewById<View>(R.id.layout_error).visibility = View.GONE
        view.findViewById<View>(R.id.layout_triggerlist).visibility = View.GONE

        when {
            !hasTasks -> view.findViewById<View>(R.id.layout_error).visibility = View.VISIBLE
            !hasTriggers -> view.findViewById<View>(R.id.layout_empty).visibility = View.VISIBLE
            else -> view.findViewById<View>(R.id.layout_triggerlist).visibility = View.VISIBLE
        }
    }

    private fun populateTriggerList(v: View?) {
        if (v == null) return
        val c = v.context
        val db = DatabaseHandler(c)
        val (tasks, triggers) = try {
            db.allTasks to db.allTrigger.toMutableList()
        } finally {
            db.close()
        }
        val taskTitles = tasks.associate { it.id to it.title }
        if (tasks.isEmpty() && triggers.isNotEmpty()) {
            val triggerService = TriggerService(c)
            for (trigger in triggers) {
                triggerService.cancelTrigger(trigger.id)
            }
        }
        val recyclerView = v.findViewById<RecyclerView>(R.id.trigger_list)
        recyclerView.layoutManager = LinearLayoutManager(c)
        recyclerView.itemAnimator = LandingAnimator()
        val adapter = TriggerRecyclerViewAdapter(triggers, c, taskTitles)
        adapter.registerAdapterDataObserver(object : RecyclerView.AdapterDataObserver() {
            override fun onChanged() = updateVisibilities(fragmentView, tasks.isNotEmpty(), adapter.itemCount > 0)
            override fun onItemRangeInserted(positionStart: Int, itemCount: Int) =
                updateVisibilities(fragmentView, tasks.isNotEmpty(), adapter.itemCount > 0)
            override fun onItemRangeRemoved(positionStart: Int, itemCount: Int) =
                updateVisibilities(fragmentView, tasks.isNotEmpty(), adapter.itemCount > 0)
        })
        recyclerView.adapter = adapter
        updateVisibilities(v, tasks.isNotEmpty(), triggers.isNotEmpty())
    }

    companion object {
        @JvmStatic
        fun newInstance(): TriggerFragment = TriggerFragment()
    }
}
