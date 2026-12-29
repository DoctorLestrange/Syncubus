package ca.pkay.rcloneexplorer.Fragments

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.widget.PopupMenu
import androidx.fragment.app.Fragment
import androidx.preference.PreferenceManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import ca.pkay.rcloneexplorer.Activities.GlobalSearchActivity
import ca.pkay.rcloneexplorer.Activities.MainActivity
import ca.pkay.rcloneexplorer.AppShortcutsHelper
import ca.pkay.rcloneexplorer.Dialogs.RemotePropertiesDialog
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.RecyclerViewAdapters.RemotesRecyclerViewAdapter
import ca.pkay.rcloneexplorer.RemoteConfig.RemoteConfig
import ca.pkay.rcloneexplorer.security.VaultManager
import ca.pkay.rcloneexplorer.util.ActivityHelper
import ca.pkay.rcloneexplorer.util.FavoritesRepository
import com.leinardi.android.speeddial.SpeedDialView
import jp.wasabeef.recyclerview.animators.LandingAnimator
import java.util.concurrent.Executors

class RemotesFragment : Fragment(), RemotesRecyclerViewAdapter.OnRemoteOptionsClick {

    interface OnRemoteClickListener {
        fun onRemoteClick(remote: RemoteItem)
    }

    interface AddRemoteToNavDrawer {
        fun addRemoteToNavDrawer()
        fun removeRemoteFromNavDrawer()
    }

    private lateinit var rclone: Rclone
    private var recyclerViewAdapter: RemotesRecyclerViewAdapter? = null
    private var remotes: MutableList<RemoteItem> = ArrayList()
    private var hasAnyRemotes: Boolean = false
    private var remoteClickListener: OnRemoteClickListener? = null
    private var pinToDrawerListener: AddRemoteToNavDrawer? = null
    private var hostContext: Context? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val ctx = context ?: return
        @Suppress("DEPRECATION")
        setHasOptionsMenu(true)
        rclone = Rclone(ctx)
        remotes = filterRemotes(ctx)
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View? {
        if (!rclone.isCompatible()) {
            return getSpecialView(inflater, true)
        }
        if (!rclone.isConfigFileCreated() || !hasAnyRemotes) {
            return getSpecialView(inflater, false)
        }

        val view = inflater.inflate(R.layout.fragment_remotes_list, container, false)
        val ctx = view.context
        val recyclerView = view.findViewById<RecyclerView>(R.id.remotes_list)
        recyclerView.itemAnimator = LandingAnimator()
        recyclerView.layoutManager = LinearLayoutManager(ctx)
        val adapter = RemotesRecyclerViewAdapter(remotes, remoteClickListener, this)
        recyclerViewAdapter = adapter
        recyclerView.adapter = adapter

        val speedDialView = view.findViewById<SpeedDialView>(R.id.fab_fragment_remote_list)
        speedDialView.setOnChangeListener(object : SpeedDialView.OnChangeListener {
            override fun onMainActionSelected(): Boolean {
                @Suppress("DEPRECATION")
                startActivityForResult(Intent(ctx, RemoteConfig::class.java), CONFIG_REQ_CODE)
                return false
            }

            override fun onToggleChanged(isOpen: Boolean) {}
        })
        return view
    }

    private fun getSpecialView(inflater: LayoutInflater, wrongAbi: Boolean): View {
        val view = inflater.inflate(R.layout.empty_state_config_file, null, false)
        if (wrongAbi) {
            view.findViewById<SpeedDialView>(R.id.fab_empty_config).visibility = View.GONE
            view.findViewById<Button>(R.id.empty_state_btn).visibility = View.GONE
            val textView = view.findViewById<TextView>(R.id.empty_state_message)
            val abis = Build.SUPPORTED_ABIS
            if (abis.size >= 2 && (abis[0] == "arm64-v8a" || abis[0] == "x86" || abis[0] == "x86_64")) {
                for (i in 1 until abis.size) {
                    if (abis[i] == "armeabi-v7a" || abis[i] == "armeabi") {
                        textView.setText(R.string.abi_not_supported_arm_downgrade)
                        return view
                    }
                }
            }
            textView.setText(R.string.abi_not_supported)
            return view
        }

        view.findViewById<View>(R.id.empty_state_btn).setOnClickListener {
            val externalConfig = rclone.searchExternalConfig()
            val main = activity as? MainActivity ?: return@setOnClickListener
            if (externalConfig != null) {
                main.askUseExternalConfig(externalConfig)
            } else {
                main.importConfigFile()
            }
        }

        val speedDialView = view.findViewById<SpeedDialView>(R.id.fab_empty_config)
        speedDialView.setOnChangeListener(object : SpeedDialView.OnChangeListener {
            override fun onMainActionSelected(): Boolean {
                val ctx = hostContext ?: return false
                @Suppress("DEPRECATION")
                startActivityForResult(Intent(ctx, RemoteConfig::class.java), CONFIG_RECREATE_REQ_CODE)
                return false
            }

            override fun onToggleChanged(isOpen: Boolean) {}
        })
        return view
    }

    @Deprecated("Deprecated in Java")
    override fun onCreateOptionsMenu(menu: Menu, inflater: MenuInflater) {
        @Suppress("DEPRECATION")
        super.onCreateOptionsMenu(menu, inflater)
        inflater.inflate(R.menu.remote_fragment_menu, menu)
    }

    @Deprecated("Deprecated in Java")
    override fun onOptionsItemSelected(item: MenuItem): Boolean = when (item.itemId) {
        R.id.action_global_search -> {
            context?.let { startActivity(Intent(it, GlobalSearchActivity::class.java)) }
            true
        }
        R.id.action_hidden_remotes -> {
            showHiddenRemotesDialog()
            true
        }
        else -> {
            @Suppress("DEPRECATION")
            super.onOptionsItemSelected(item)
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        val ctx = hostContext ?: return
        when (requestCode) {
            CONFIG_REQ_CODE -> {
                VaultManager.syncRcloneConfToVault(ctx)
                remotes = filterRemotes(ctx)
                val adapter = recyclerViewAdapter
                if (adapter != null) {
                    adapter.newData(remotes)
                } else {
                    refreshFragment()
                }
                if (remotes.size == 1) {
                    AppShortcutsHelper.populateAppShortcuts(ctx, remotes)
                }
            }
            CONFIG_RECREATE_REQ_CODE -> {
                VaultManager.syncRcloneConfToVault(ctx)
                remotes = filterRemotes(ctx)
                recyclerViewAdapter = RemotesRecyclerViewAdapter(remotes, remoteClickListener, this)
                refreshFragment()
                if (remotes.size == 1) {
                    AppShortcutsHelper.populateAppShortcuts(ctx, remotes)
                }
            }
            RemoteConfig.CONFIG_EDIT_CODE -> {
                VaultManager.syncRcloneConfToVault(ctx)
                remotes = filterRemotes(ctx)
                val adapter = recyclerViewAdapter
                if (adapter != null) {
                    adapter.newData(remotes)
                } else {
                    refreshFragment()
                }
            }
        }
    }

    private fun refreshFragment() {
        if (!isAdded || isStateSaved) return
        val fm = parentFragmentManager
        fm.beginTransaction()
            .detach(this)
            .attach(this)
            .commit()
    }

    override fun onAttach(context: Context) {
        super.onAttach(context)
        hostContext = context
        remoteClickListener = context as? OnRemoteClickListener
            ?: throw RuntimeException("$context must implement OnRemoteClickListener")
        pinToDrawerListener = context as? AddRemoteToNavDrawer
            ?: throw RuntimeException("$context must implement AddRemoteToNavDrawer")
    }

    override fun onDetach() {
        super.onDetach()
        hostContext = null
        remoteClickListener = null
        pinToDrawerListener = null
    }

    override fun onRemoteOptionsClicked(view: View, remoteItem: RemoteItem) {
        showRemoteMenu(view, remoteItem)
    }

    private fun showRemoteMenu(anchor: View, remoteItem: RemoteItem) {
        val ctx = hostContext ?: return
        val popupMenu = PopupMenu(ctx, anchor)
        popupMenu.menuInflater.inflate(R.menu.remote_options, popupMenu.menu)
        popupMenu.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                R.id.action_remote_properties -> showRemotePropertiesDialog(remoteItem)
                R.id.action_edit_remote -> {
                    val intent = Intent(ctx, RemoteConfig::class.java).apply {
                        putExtra(RemoteConfig.CONFIG_EDIT_TARGET, remoteItem.name)
                    }
                    @Suppress("DEPRECATION")
                    startActivityForResult(intent, RemoteConfig.CONFIG_EDIT_CODE)
                }
                R.id.action_delete -> deleteRemote(remoteItem)
                R.id.action_remote_rename -> renameRemote(remoteItem)
                R.id.action_pin -> if (remoteItem.isPinned) unPinRemote(remoteItem) else pinRemote(remoteItem)
                R.id.action_favorite -> if (remoteItem.isDrawerPinned) unpinFromDrawer(remoteItem) else pinToDrawer(remoteItem)
                R.id.action_add_to_home_screen -> AppShortcutsHelper.addRemoteToHomeScreen(ctx, remoteItem)
                else -> return@setOnMenuItemClickListener false
            }
            true
        }
        popupMenu.menu.findItem(R.id.action_pin).setTitle(
            if (remoteItem.isPinned) R.string.unpin_from_the_top else R.string.pin_to_the_top
        )
        if (!AppShortcutsHelper.isRequestPinShortcutSupported(ctx)) {
            popupMenu.menu.findItem(R.id.action_add_to_home_screen).isVisible = false
        }
        popupMenu.menu.findItem(R.id.action_favorite).setTitle(
            if (remoteItem.isDrawerPinned) R.string.unpin_from_drawer else R.string.pin_to_drawer
        )
        popupMenu.show()
    }

    private fun refreshRemotes() {
        val ctx = hostContext ?: return
        remotes = filterRemotes(ctx)
        recyclerViewAdapter?.newData(remotes)
    }

    private fun filterRemotes(ctx: Context): MutableList<RemoteItem> {
        val sharedPreferences = PreferenceManager.getDefaultSharedPreferences(ctx)
        val hiddenRemotes = sharedPreferences.getStringSet(
            getString(R.string.shared_preferences_hidden_remotes),
            emptySet()
        ).orEmpty()
        val list = rclone.getRemotes().toMutableList()
        hasAnyRemotes = list.isNotEmpty()
        if (hiddenRemotes.isNotEmpty()) {
            list.removeAll { hiddenRemotes.contains(it.name) }
        }
        RemoteItem.prepareDisplay(ctx, list)
        list.sort()
        return list
    }

    private fun showRemotePropertiesDialog(remoteItem: RemoteItem) {
        val ctx = activity ?: return
        if (!isAdded || childFragmentManager.isStateSaved) return
        val dialog = RemotePropertiesDialog.newInstance(remoteItem, ActivityHelper.isDarkTheme(ctx))
        dialog.show(childFragmentManager, "remote properties")
    }

    private fun showHiddenRemotesDialog() {
        val ctx = hostContext ?: return
        val sharedPreferences = PreferenceManager.getDefaultSharedPreferences(ctx)
        val hiddenRemotes = sharedPreferences.getStringSet(
            getString(R.string.shared_preferences_hidden_remotes),
            emptySet()
        ).orEmpty()

        val allRemotes = ArrayList(rclone.getRemotes())
        RemoteItem.prepareDisplay(ctx, allRemotes)
        allRemotes.sort()
        val remoteDisplayNames = Array<CharSequence>(allRemotes.size) { allRemotes[it].displayName }
        val remoteIds = Array(allRemotes.size) { allRemotes[it].name }

        val userSelected = ArrayList<String>()
        val checkedItems = BooleanArray(remoteDisplayNames.size) { i ->
            val selected = hiddenRemotes.contains(remoteIds[i])
            if (selected) userSelected.add(remoteIds[i])
            selected
        }

        AlertDialog.Builder(ctx)
            .setTitle(R.string.select_remotes_to_hide)
            .setMultiChoiceItems(remoteDisplayNames, checkedItems) { _, which, isChecked ->
                if (isChecked) userSelected.add(remoteIds[which]) else userSelected.remove(remoteIds[which])
            }
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.select) { _, _ ->
                val editor = PreferenceManager.getDefaultSharedPreferences(ctx).edit()
                editor.remove(getString(R.string.shared_preferences_hidden_remotes))
                if (userSelected.isNotEmpty()) {
                    editor.putStringSet(getString(R.string.shared_preferences_hidden_remotes), HashSet(userSelected))
                }
                editor.apply()
                refreshRemotes()
            }
            .show()
    }

    private fun pinRemote(remoteItem: RemoteItem) {
        val ctx = hostContext ?: return
        val sharedPreferences = PreferenceManager.getDefaultSharedPreferences(ctx)
        val pinnedRemotes = HashSet(
            sharedPreferences.getStringSet(getString(R.string.shared_preferences_pinned_remotes), emptySet()).orEmpty()
        )
        pinnedRemotes.add(remoteItem.name)
        remoteItem.pin(true)
        sharedPreferences.edit()
            .putStringSet(getString(R.string.shared_preferences_pinned_remotes), pinnedRemotes)
            .apply()

        val from = remotes.indexOf(remoteItem)
        remotes.sort()
        val to = remotes.indexOf(remoteItem)
        recyclerViewAdapter?.moveDataItem(remotes, from, to)
    }

    private fun unPinRemote(remoteItem: RemoteItem) {
        val ctx = hostContext ?: return
        val sharedPreferences = PreferenceManager.getDefaultSharedPreferences(ctx)
        val pinnedRemotes = HashSet(
            sharedPreferences.getStringSet(getString(R.string.shared_preferences_pinned_remotes), emptySet()).orEmpty()
        )
        pinnedRemotes.remove(remoteItem.name)
        remoteItem.pin(false)
        sharedPreferences.edit()
            .putStringSet(getString(R.string.shared_preferences_pinned_remotes), pinnedRemotes)
            .apply()

        val from = remotes.indexOf(remoteItem)
        remotes.sort()
        val to = remotes.indexOf(remoteItem)
        recyclerViewAdapter?.moveDataItem(remotes, from, to)
    }

    private fun pinToDrawer(remoteItem: RemoteItem) {
        val ctx = hostContext ?: return
        val sharedPreferences = PreferenceManager.getDefaultSharedPreferences(ctx)
        val pinnedRemotes = HashSet(
            sharedPreferences.getStringSet(getString(R.string.shared_preferences_drawer_pinned_remotes), emptySet()).orEmpty()
        )
        pinnedRemotes.add(remoteItem.name)
        remoteItem.setDrawerPinned(true)
        sharedPreferences.edit()
            .putStringSet(getString(R.string.shared_preferences_drawer_pinned_remotes), pinnedRemotes)
            .apply()
        pinToDrawerListener?.addRemoteToNavDrawer()
    }

    private fun unpinFromDrawer(remoteItem: RemoteItem) {
        val ctx = hostContext ?: return
        val sharedPreferences = PreferenceManager.getDefaultSharedPreferences(ctx)
        val pinnedRemotes = HashSet(
            sharedPreferences.getStringSet(getString(R.string.shared_preferences_drawer_pinned_remotes), emptySet()).orEmpty()
        )
        pinnedRemotes.remove(remoteItem.name)
        remoteItem.setDrawerPinned(false)
        sharedPreferences.edit()
            .putStringSet(getString(R.string.shared_preferences_drawer_pinned_remotes), pinnedRemotes)
            .apply()
        pinToDrawerListener?.removeRemoteFromNavDrawer()
    }

    private fun renameRemote(remoteItem: RemoteItem) {
        val ctx = hostContext ?: return
        val pref = PreferenceManager.getDefaultSharedPreferences(ctx)
        val remoteNameEdit = EditText(ctx).apply { setText(remoteItem.displayName) }
        AlertDialog.Builder(ctx)
            .setTitle(R.string.rename_remote)
            .setView(remoteNameEdit)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.select) { _, _ ->
                val displayName = remoteNameEdit.text.toString().trim()
                if (displayName.isEmpty()) return@setPositiveButton
                val renamedRemotes = HashSet(
                    pref.getStringSet(getString(R.string.pref_key_renamed_remotes), emptySet()).orEmpty()
                )
                renamedRemotes.add(remoteItem.name)
                pref.edit()
                    .putString(getString(R.string.pref_key_renamed_remote_prefix, remoteItem.name), displayName)
                    .putStringSet(getString(R.string.pref_key_renamed_remotes), renamedRemotes)
                    .apply()
                remoteItem.displayName = displayName
                if (remoteItem.isDrawerPinned) {
                    pinToDrawerListener?.addRemoteToNavDrawer()
                }
                remotes.sort()
                recyclerViewAdapter?.newData(remotes)
            }
            .show()
    }

    private fun deleteRemote(remoteItem: RemoteItem) {
        val ctx = hostContext ?: return
        AlertDialog.Builder(ctx)
            .setTitle(R.string.delete_remote_title)
            .setMessage(remoteItem.displayName)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.delete) { _, _ ->
                val appContext = ctx.applicationContext
                executor.execute {
                    rclone.deleteRemote(remoteItem.name)
                    FavoritesRepository.handleRemoteDeleted(appContext, remoteItem.name)
                    val remainingEmpty = rclone.getRemotes().isEmpty()
                    mainHandler.post {
                        val sharedPreferences = PreferenceManager.getDefaultSharedPreferences(appContext)
                        val editor = sharedPreferences.edit()

                        val pinnedKey = appContext.getString(R.string.shared_preferences_pinned_remotes)
                        val pinnedRemotes = HashSet(sharedPreferences.getStringSet(pinnedKey, emptySet()).orEmpty())
                        if (pinnedRemotes.remove(remoteItem.name)) {
                            editor.putStringSet(pinnedKey, pinnedRemotes).apply()
                        }

                        val hiddenKey = appContext.getString(R.string.shared_preferences_hidden_remotes)
                        val hiddenRemotes = HashSet(sharedPreferences.getStringSet(hiddenKey, emptySet()).orEmpty())
                        if (hiddenRemotes.remove(remoteItem.name)) {
                            editor.putStringSet(hiddenKey, hiddenRemotes).apply()
                        }

                        AppShortcutsHelper.removeAppShortcut(appContext, remoteItem.name)

                        val drawerKey = appContext.getString(R.string.shared_preferences_drawer_pinned_remotes)
                        val drawerPinned = HashSet(sharedPreferences.getStringSet(drawerKey, emptySet()).orEmpty())
                        if (drawerPinned.remove(remoteItem.name)) {
                            editor.putStringSet(drawerKey, drawerPinned).apply()
                            pinToDrawerListener?.removeRemoteFromNavDrawer()
                        }

                        remotes.remove(remoteItem)
                        recyclerViewAdapter?.removeItem(remoteItem)
                        if (isAdded && remainingEmpty) {
                            refreshFragment()
                        }
                    }
                }
            }
            .show()
    }

    companion object {
        private const val CONFIG_REQ_CODE = 171
        private const val CONFIG_RECREATE_REQ_CODE = 156
        private val executor = Executors.newSingleThreadExecutor()

        @JvmStatic
        fun newInstance(): RemotesFragment = RemotesFragment()
    }
}
