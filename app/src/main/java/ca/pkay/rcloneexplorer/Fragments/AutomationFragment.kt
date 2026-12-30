package ca.pkay.rcloneexplorer.Fragments

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.Fragment
import androidx.viewpager2.adapter.FragmentStateAdapter
import androidx.viewpager2.widget.ViewPager2
import ca.pkay.rcloneexplorer.Activities.MainActivity
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.ui.TopRowActions
import com.google.android.material.tabs.TabLayout
import com.google.android.material.tabs.TabLayoutMediator

/**
 * Container tab combining Tasks and Triggers under a Material 3 TabLayout + ViewPager2.
 */
class AutomationFragment : Fragment() {

    private var viewPager: ViewPager2? = null
    private var tabMediator: TabLayoutMediator? = null

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View = inflater.inflate(R.layout.fragment_automation, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        activity?.setTitle(R.string.automation)

        TopRowActions.bind(view, activity as? MainActivity)

        val tabs = view.findViewById<TabLayout>(R.id.automation_tabs)
        val pager = view.findViewById<ViewPager2>(R.id.automation_pager)
        viewPager = pager

        pager.adapter = object : FragmentStateAdapter(this) {
            override fun getItemCount(): Int = 2
            override fun createFragment(position: Int): Fragment = when (position) {
                TAB_TRIGGERS -> TriggerFragment.newInstance()
                else -> TasksFragment.newInstance()
            }
        }
        pager.offscreenPageLimit = 1

        tabMediator = TabLayoutMediator(tabs, pager) { tab, position ->
            tab.setText(if (position == TAB_TRIGGERS) R.string.trigger else R.string.tasks)
        }.also { it.attach() }

        val initialTab = savedInstanceState?.getInt(SAVED_TAB, TAB_TASKS)
            ?: arguments?.getInt(ARG_INITIAL_TAB, TAB_TASKS)
            ?: TAB_TASKS
        pager.setCurrentItem(initialTab.coerceIn(0, 1), false)
    }

    override fun onResume() {
        super.onResume()
        if (!isHidden) {
            activity?.setTitle(R.string.automation)
        }
    }

    override fun onHiddenChanged(hidden: Boolean) {
        super.onHiddenChanged(hidden)
        if (!hidden) {
            activity?.setTitle(R.string.automation)
        }
    }

    fun selectTab(index: Int) {
        viewPager?.setCurrentItem(index.coerceIn(0, 1), true)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        viewPager?.let { outState.putInt(SAVED_TAB, it.currentItem) }
    }

    override fun onDestroyView() {
        tabMediator?.detach()
        tabMediator = null
        viewPager = null
        super.onDestroyView()
    }

    companion object {
        const val TAB_TASKS = 0
        const val TAB_TRIGGERS = 1
        private const val ARG_INITIAL_TAB = "arg_initial_tab"
        private const val SAVED_TAB = "saved_automation_tab"

        @JvmStatic
        fun newInstance(initialTab: Int = TAB_TASKS): AutomationFragment = AutomationFragment().apply {
            arguments = Bundle().apply {
                putInt(ARG_INITIAL_TAB, initialTab)
            }
        }
    }
}
