package ca.pkay.rcloneexplorer.Fragments

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.DefaultItemAnimator
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.RecyclerViewAdapters.ShareRemotesRecyclerViewAdapter

class ShareRemotesFragment : Fragment() {
    interface OnRemoteClickListener {
        fun onRemoteClick(remote: RemoteItem)
    }

    private var remotes: MutableList<RemoteItem> = ArrayList()
    private var remoteClickListener: OnRemoteClickListener? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val ctx = context ?: return
        activity?.title = getString(R.string.remotes_toolbar_title)
        val rclone = Rclone(ctx)
        remotes = rclone.getRemotes().toMutableList()
        RemoteItem.prepareDisplay(ctx, remotes)
        remotes.sort()
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View? {
        val view = inflater.inflate(R.layout.fragment_share_remotes_list, container, false)
        val recyclerView = view.findViewById<RecyclerView>(R.id.share_remotes_list)
        recyclerView.itemAnimator = DefaultItemAnimator()
        recyclerView.layoutManager = LinearLayoutManager(view.context)
        recyclerView.adapter = ShareRemotesRecyclerViewAdapter(remotes, remoteClickListener)
        return view
    }

    override fun onAttach(context: android.content.Context) {
        super.onAttach(context)
        if (context is OnRemoteClickListener) {
            remoteClickListener = context
        } else {
            throw RuntimeException("$context must implement OnRemoteClickListener")
        }
    }

    override fun onDetach() {
        super.onDetach()
        remoteClickListener = null
    }

    companion object {
        @JvmStatic
        fun newInstance(): ShareRemotesFragment = ShareRemotesFragment()
    }
}
