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
    private var dbHandler: DatabaseHandler? = null
    private var childAttachListener: RecyclerView.OnChildAttachStateChangeListener? = null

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
        updateVisibilities(view)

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
        updateVisibilities(fragmentView)
        populateTriggerList(fragmentView)
    }

    private fun updateVisibilities(view: View?) {
        if (view == null) return
        val db = dbHandler ?: DatabaseHandler(view.context).also { dbHandler = it }

        view.findViewById<View>(R.id.layout_empty).visibility = View.GONE
        view.findViewById<View>(R.id.layout_error).visibility = View.GONE
        view.findViewById<View>(R.id.layout_triggerlist).visibility = View.GONE

        val doTasksExist = db.allTasks.isNotEmpty()
        if (!doTasksExist) {
            view.findViewById<View>(R.id.layout_error).visibility = View.VISIBLE
            val triggerService = TriggerService(view.context)
            for (trigger in db.allTrigger) {
                triggerService.cancelTrigger(trigger.id)
            }
        } else {
            if (db.allTrigger.isEmpty()) {
                view.findViewById<View>(R.id.layout_empty).visibility = View.VISIBLE
            } else {
                view.findViewById<View>(R.id.layout_triggerlist).visibility = View.VISIBLE
            }
        }
    }

    private fun populateTriggerList(v: View?) {
        if (v == null) return
        val c = v.context
        val db = dbHandler ?: DatabaseHandler(c).also { dbHandler = it }
        val recyclerView = v.findViewById<RecyclerView>(R.id.trigger_list)
        recyclerView.layoutManager = LinearLayoutManager(c)
        recyclerView.itemAnimator = LandingAnimator()
        recyclerView.adapter = TriggerRecyclerViewAdapter(db.allTrigger.toMutableList(), c)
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
        fun newInstance(): TriggerFragment = TriggerFragment()
    }
}
