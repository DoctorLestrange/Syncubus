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
import ca.pkay.rcloneexplorer.Activities.TriggerActivity
import ca.pkay.rcloneexplorer.Database.DatabaseHandler
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.RecyclerViewAdapters.TriggerRecyclerViewAdapter
import ca.pkay.rcloneexplorer.Services.TriggerService
import jp.wasabeef.recyclerview.animators.LandingAnimator
import java.util.concurrent.Executors

class TriggerFragment : Fragment() {
    private var fragmentView: View? = null
    private var adapter: TriggerRecyclerViewAdapter? = null
    private var hasTasks: Boolean = false
    private val mainHandler = Handler(Looper.getMainLooper())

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
        val c = view.context

        val recyclerView = view.findViewById<RecyclerView>(R.id.trigger_list)
        recyclerView.setHasFixedSize(true)
        recyclerView.layoutManager = LinearLayoutManager(c)
        recyclerView.itemAnimator = LandingAnimator()
        val triggerAdapter = TriggerRecyclerViewAdapter(ArrayList(), c, emptyMap())
        triggerAdapter.registerAdapterDataObserver(object : RecyclerView.AdapterDataObserver() {
            override fun onChanged() = updateVisibilities(fragmentView, hasTasks, triggerAdapter.itemCount > 0)
            override fun onItemRangeInserted(positionStart: Int, itemCount: Int) =
                updateVisibilities(fragmentView, hasTasks, triggerAdapter.itemCount > 0)
            override fun onItemRangeRemoved(positionStart: Int, itemCount: Int) =
                updateVisibilities(fragmentView, hasTasks, triggerAdapter.itemCount > 0)
        })
        recyclerView.adapter = triggerAdapter
        adapter = triggerAdapter

        val newTriggerIntent = Intent(c, TriggerActivity::class.java)
        view.findViewById<View>(R.id.newTrigger).setOnClickListener { startActivity(newTriggerIntent) }
        view.findViewById<View>(R.id.newTrigger_empty).setOnClickListener { startActivity(newTriggerIntent) }
        view.findViewById<View>(R.id.task_activity_button).setOnClickListener {
            requireActivity().supportFragmentManager.beginTransaction()
                .replace(R.id.flFragment, TasksFragment())
                .commit()
            startActivity(Intent(c, TaskActivity::class.java))
        }
        return view
    }

    override fun onResume() {
        super.onResume()
        loadTriggersAsync()
    }

    override fun onDestroyView() {
        mainHandler.removeCallbacksAndMessages(null)
        adapter = null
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

    private fun loadTriggersAsync() {
        val appCtx = context?.applicationContext ?: return
        ioExecutor.execute {
            val db = DatabaseHandler.getInstance(appCtx)
            val tasks = db.allTasks
            val triggers = ArrayList(db.allTrigger)
            val taskTitles = tasks.associate { it.id to it.title }
            if (tasks.isEmpty() && triggers.isNotEmpty()) {
                val triggerService = TriggerService(appCtx)
                for (trigger in triggers) {
                    triggerService.cancelTrigger(trigger.id)
                }
            }
            mainHandler.post {
                val targetView = fragmentView ?: return@post
                hasTasks = tasks.isNotEmpty()
                adapter?.updateData(triggers, taskTitles)
                updateVisibilities(targetView, hasTasks, triggers.isNotEmpty())
            }
        }
    }

    companion object {
        private val ioExecutor = Executors.newSingleThreadExecutor { r ->
            Thread(r, "syncubus-trigger-loader").apply { isDaemon = true }
        }

        @JvmStatic
        fun newInstance(): TriggerFragment = TriggerFragment()
    }
}
