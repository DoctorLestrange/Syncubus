package ca.pkay.rcloneexplorer.RemoteConfig

import android.content.Context
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.RecyclerViewAdapters.RemoteConfigListItemAdapter
import ca.pkay.rcloneexplorer.RemoteConfig.ProviderListFragment.SelectionChangedListener
import ca.pkay.rcloneexplorer.rclone.Provider
import com.google.android.material.floatingactionbutton.FloatingActionButton


class ProviderListFragment() : Fragment() {
    private var mPreselection: String? = null

    constructor(preselection: String?) : this() {
        arguments = Bundle().apply {
            if (preselection != null) {
                putString(ARG_PRESELECTION, preselection)
            }
        }
    }
    interface ProviderSelectedListener {
        fun onProviderSelected(provider: Provider)
    }

    fun interface SelectionChangedListener {
        fun onProviderChanged(provider: Provider)
    }

    private var mRclone: Rclone? = null

    private var mProviders: List<Provider> = listOf()
    private var mProviderFilter = ""
    private var mSelectedProvider: Provider? = null
    private var mProviderSelectedListener: ProviderSelectedListener? = null

    private var mSelectionChangeListener = SelectionChangedListener {
        mSelectedProvider = it
        mFab?.visibility = View.VISIBLE
    }

    private var mRootView: View? = null
    private var mFab: FloatingActionButton? = null
    private var mAdapter: RemoteConfigListItemAdapter? = null


    companion object {
        private const val ARG_PRESELECTION = "arg_preselection"
        private const val STATE_SELECTED_PROVIDER = "state_selected_provider"

        @JvmStatic
        fun newProviderListConfig(): ProviderListFragment = ProviderListFragment(null)

        @JvmStatic
        fun newProviderListConfig(preselection: String?): ProviderListFragment = ProviderListFragment(preselection)
    }


    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        mPreselection = savedInstanceState?.getString(STATE_SELECTED_PROVIDER)
            ?: arguments?.getString(ARG_PRESELECTION)
        mRclone = Rclone(requireContext())
        mProviders = mRclone?.getProviders() ?: listOf()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        (mSelectedProvider?.name ?: mPreselection)?.let {
            outState.putString(STATE_SELECTED_PROVIDER, it)
        }
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View? {
        val view = inflater.inflate(R.layout.fragment_config_list, container, false)
        mRootView = view
        mFab = view.findViewById(R.id.next)
        setClickListeners(view)
        return view
    }

    override fun onAttach(context: Context) {
        super.onAttach(context)
        mProviderSelectedListener = if (context is ProviderSelectedListener) {
            context
        } else {
            throw RuntimeException("$context must implement ProviderSelectedListener")
        }
    }

    override fun onDestroyView() {
        mRootView = null
        mFab = null
        mAdapter = null
        super.onDestroyView()
    }

    override fun onDetach() {
        super.onDetach()
        mProviderSelectedListener = null
    }

    private fun setClickListeners(view: View) {
        mFab?.setOnClickListener {
            if(mSelectedProvider != null) {
                mProviderSelectedListener?.onProviderSelected(mSelectedProvider!!)
            }
        }

        val recyclerView: RecyclerView = view.findViewById(R.id.config_content)
        recyclerView.setHasFixedSize(true)
        recyclerView.layoutManager = LinearLayoutManager(context)
        val adapter = updateList()
        mAdapter = adapter
        recyclerView.adapter = adapter
    }

    private fun filteredSortedProviders(): List<Provider> {
        var filteredProvider = mProviders
        if (mProviderFilter.isNotBlank()) {
            filteredProvider = filteredProvider.filter {
                it.name.contains(mProviderFilter, true) ||
                    it.description.contains(mProviderFilter, true)
            }
        }
        return filteredProvider.sortedWith(compareBy { it.name })
    }

    fun updateList(): RemoteConfigListItemAdapter {
        return RemoteConfigListItemAdapter(
            ArrayList(filteredSortedProviders()),
            requireContext(),
            mSelectionChangeListener,
            mPreselection
        )
    }

    fun setSearchterm (term: String) {
        mProviderFilter = term
        val adapter = mAdapter
        if (adapter != null) {
            adapter.updateProviders(filteredSortedProviders())
        } else if (mRootView != null) {
            val recyclerView: RecyclerView = (mRootView as View).findViewById(R.id.config_content)
            recyclerView.layoutManager = LinearLayoutManager(context)
            val created = updateList()
            mAdapter = created
            recyclerView.adapter = created
        }
    }
}