package ca.pkay.rcloneexplorer.Settings

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.UriPermission
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.preference.PreferenceManager
import androidx.recyclerview.widget.RecyclerView
import ca.pkay.rcloneexplorer.BuildConfig
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.RemoteConfig.RemoteConfigHelper
import ca.pkay.rcloneexplorer.Services.RcdService
import ca.pkay.rcloneexplorer.VirtualContentProvider
import ca.pkay.rcloneexplorer.security.VaultManager
import ca.pkay.rcloneexplorer.util.ActivityHelper.tryStartActivityForResult
import es.dmoral.toasty.Toasty
import io.github.x0b.safdav.file.SafConstants

class FileAccessSettingsFragment : Fragment() {
    private var hostContext: Context? = null
    private lateinit var safEnabledView: View
    private lateinit var safEnabledSwitch: Switch
    private lateinit var vcpEnabledContainer: View
    private lateinit var vcpEnabledSwitch: Switch
    private lateinit var vcpDeclareLocalContainer: View
    private lateinit var vcpDeclareLocalSwitch: Switch
    private lateinit var permissionList: PermissionListAdapter
    private lateinit var addPermissionBtn: Button
    private lateinit var listView: RecyclerView
    private lateinit var addButtonContainer: View
    private lateinit var refreshLaContainer: View
    private lateinit var refreshLaSwitch: Switch
    private lateinit var openAllFilesPerm: View
    private lateinit var vcpGrantAllContainer: View
    private lateinit var vcpGrantAllSwitch: Switch
    private var rclone: Rclone? = null
    private var allFilesFlowToken: Long = 0L
    private var docTreeFlowToken: Long = 0L

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View? {
        val view = inflater.inflate(R.layout.settings_fragment_file_access_settings, container, false)
        val ctx = hostContext ?: requireContext()

        permissionList = PermissionListAdapter(ctx.contentResolver.persistedUriPermissions.toMutableList())
        listView = view.findViewById(R.id.file_permission_list)
        listView.adapter = permissionList
        addButtonContainer = view.findViewById(R.id.permission_add_container)

        getViews(view)
        ca.pkay.rcloneexplorer.security.SecurityUtils.applyOverlayProtection(
            activity?.window,
            safEnabledView,
            safEnabledSwitch,
            vcpEnabledContainer,
            vcpEnabledSwitch,
            vcpGrantAllContainer,
            vcpGrantAllSwitch
        )
        setDefaultStates(ctx)
        setClickListeners(ctx)

        activity?.title = getString(R.string.pref_header_file_access)
        return view
    }

    override fun onAttach(context: Context) {
        super.onAttach(context)
        hostContext = context
        rclone = Rclone(context)
    }

    override fun onDestroy() {
        if (activity?.isChangingConfigurations != true) {
            if (allFilesFlowToken != 0L) { VaultManager.endExternalFlow(allFilesFlowToken); allFilesFlowToken = 0L }
            if (docTreeFlowToken != 0L) { VaultManager.endExternalFlow(docTreeFlowToken); docTreeFlowToken = 0L }
        }
        safToggleExecutor.shutdown()
        super.onDestroy()
        hostContext = null
    }

    private fun getViews(view: View) {
        safEnabledView = view.findViewById(R.id.enable_saf_view)
        safEnabledSwitch = view.findViewById(R.id.enable_saf_switch)
        addPermissionBtn = view.findViewById(R.id.permission_add_button)
        refreshLaContainer = view.findViewById(R.id.enable_refresh_la_container)
        refreshLaSwitch = view.findViewById(R.id.enable_refresh_la_switch)
        openAllFilesPerm = view.findViewById(R.id.open_all_files_setting_container)
        vcpEnabledContainer = view.findViewById(R.id.enable_saf_vcp_view)
        vcpEnabledSwitch = view.findViewById(R.id.enable_saf_vcp_switch)
        vcpDeclareLocalContainer = view.findViewById(R.id.vcp_declare_local_container)
        vcpDeclareLocalSwitch = view.findViewById(R.id.vcp_declare_local_switch)
        vcpGrantAllContainer = view.findViewById(R.id.vcp_grant_all_container)
        vcpGrantAllSwitch = view.findViewById(R.id.vcp_grant_all_switch)
    }

    private fun setDefaultStates(ctx: Context) {
        val sharedPreferences = PreferenceManager.getDefaultSharedPreferences(ctx)
        val safEnabled = sharedPreferences.getBoolean(getString(R.string.pref_key_enable_saf), false)
        safEnabledSwitch.isChecked = safEnabled
        refreshLaSwitch.isChecked = sharedPreferences.getBoolean(getString(R.string.pref_key_refresh_local_aliases), true)
        if (!safEnabled) {
            listView.visibility = View.GONE
            addButtonContainer.visibility = View.GONE
        }
        vcpEnabledSwitch.isChecked = sharedPreferences.getBoolean(getString(R.string.pref_key_enable_vcp), false)
        vcpDeclareLocalSwitch.isChecked = sharedPreferences.getBoolean(getString(R.string.pref_key_vcp_declare_local), true)
        vcpGrantAllSwitch.isChecked = sharedPreferences.getBoolean(getString(R.string.pref_key_vcp_grant_all), false)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            openAllFilesPerm.visibility = View.GONE
        }
    }

    private fun setClickListeners(ctx: Context) {
        safEnabledView.setOnClickListener { safEnabledSwitch.isChecked = !safEnabledSwitch.isChecked }
        safEnabledSwitch.setOnCheckedChangeListener { _, isChecked -> setSafEnabled(ctx, isChecked) }
        addPermissionBtn.setOnClickListener { addRoot() }
        refreshLaContainer.setOnClickListener { refreshLaSwitch.isChecked = !refreshLaSwitch.isChecked }
        refreshLaSwitch.setOnCheckedChangeListener { _, isChecked -> setRefreshLa(ctx, isChecked) }
        openAllFilesPerm.setOnClickListener { openAndroidRAllFilesSettings() }
        vcpEnabledContainer.setOnClickListener { vcpEnabledSwitch.isChecked = !vcpEnabledSwitch.isChecked }
        vcpEnabledSwitch.setOnCheckedChangeListener { _, isChecked -> setVcpEnabled(ctx, isChecked) }
        vcpDeclareLocalContainer.setOnClickListener { vcpDeclareLocalSwitch.isChecked = !vcpDeclareLocalSwitch.isChecked }
        vcpDeclareLocalSwitch.setOnCheckedChangeListener { _, isChecked -> setDeclareLocalEnabled(ctx, isChecked) }
        vcpGrantAllContainer.setOnClickListener { vcpGrantAllSwitch.isChecked = !vcpGrantAllSwitch.isChecked }
        vcpGrantAllSwitch.setOnCheckedChangeListener { _, isChecked -> setGrantAllEnabled(ctx, isChecked) }
    }

    private val safToggleExecutor = java.util.concurrent.Executors.newSingleThreadExecutor()

    private fun setSafEnabled(ctx: Context, isChecked: Boolean) {
        val appContext = ctx.applicationContext
        val key = getString(R.string.pref_key_enable_saf)
        PreferenceManager.getDefaultSharedPreferences(appContext)
            .edit()
            .putBoolean(key, isChecked)
            .apply()
        if (isChecked) {
            listView.visibility = View.VISIBLE
            addButtonContainer.visibility = View.VISIBLE
        } else {
            listView.visibility = View.GONE
            addButtonContainer.visibility = View.GONE
        }
        safToggleExecutor.execute {
            val stillEnabled = PreferenceManager.getDefaultSharedPreferences(appContext)
                .getBoolean(key, false)
            if (stillEnabled) {
                RemoteConfigHelper.enableSaf(appContext)
            } else {
                rclone?.deleteRemote(SafConstants.SAF_REMOTE_NAME)
                ca.pkay.rcloneexplorer.util.FavoritesRepository.handleRemoteDeleted(appContext, SafConstants.SAF_REMOTE_NAME)
                VaultManager.syncRcloneConfToVault(appContext)
            }
        }
    }

    private fun setRefreshLa(ctx: Context, isChecked: Boolean) {
        PreferenceManager.getDefaultSharedPreferences(ctx)
            .edit()
            .putBoolean(getString(R.string.pref_key_refresh_local_aliases), isChecked)
            .remove(getString(R.string.pref_key_accessible_storage_locations))
            .apply()
    }

    private fun openAndroidRAllFilesSettings() {
        @SuppressLint("InlinedApi")
        val intent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
            data = Uri.fromParts("package", BuildConfig.APPLICATION_ID, null)
        }
        if (allFilesFlowToken != 0L) VaultManager.endExternalFlow(allFilesFlowToken)
        allFilesFlowToken = VaultManager.beginExternalFlow()
        val launched = tryStartActivityForResult(this, intent, onAllFilesSettingOpened)
        if (!launched) {
            VaultManager.endExternalFlow(allFilesFlowToken)
            allFilesFlowToken = 0L
        }
    }

    private fun setVcpEnabled(ctx: Context, isChecked: Boolean) {
        if (!isChecked) {
            val stopIntent = Intent(ctx, RcdService::class.java).apply {
                action = RcdService.ACTION_STOP_FOREGROUND
            }
            ctx.startService(stopIntent)
        }
        PreferenceManager.getDefaultSharedPreferences(ctx)
            .edit()
            .putBoolean(getString(R.string.pref_key_enable_vcp), isChecked)
            .apply()
        ctx.contentResolver.notifyChange(VirtualContentProvider.getRootUri(), null)
    }

    private fun setDeclareLocalEnabled(ctx: Context, isChecked: Boolean) {
        PreferenceManager.getDefaultSharedPreferences(ctx)
            .edit()
            .putBoolean(getString(R.string.pref_key_vcp_declare_local), isChecked)
            .apply()
    }

    private fun setGrantAllEnabled(ctx: Context, isChecked: Boolean) {
        PreferenceManager.getDefaultSharedPreferences(ctx)
            .edit()
            .putBoolean(getString(R.string.pref_key_vcp_grant_all), isChecked)
            .apply()
    }

    fun addRoot() {
        val treeOpenIntent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
            addFlags(Intent.FLAG_GRANT_PREFIX_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        }
        if (docTreeFlowToken != 0L) VaultManager.endExternalFlow(docTreeFlowToken)
        docTreeFlowToken = VaultManager.beginExternalFlow()
        val launched = tryStartActivityForResult(this, treeOpenIntent, onDocumentTreeOpened)
        if (!launched) {
            VaultManager.endExternalFlow(docTreeFlowToken)
            docTreeFlowToken = 0L
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        val ctx = hostContext ?: return
        when (requestCode) {
            onDocumentTreeOpened -> {
                if (docTreeFlowToken != 0L) {
                    VaultManager.endExternalFlow(docTreeFlowToken)
                    docTreeFlowToken = 0L
                }
                onTreeResult(ctx, resultCode, data)
            }
            onAllFilesSettingOpened -> {
                if (allFilesFlowToken != 0L) {
                    VaultManager.endExternalFlow(allFilesFlowToken)
                    allFilesFlowToken = 0L
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && Environment.isExternalStorageManager()) {
                    Toasty.success(ctx, "You can now access all local storage", Toast.LENGTH_LONG, true).show()
                } else {
                    Toasty.info(ctx, "Manage files not granted", Toast.LENGTH_LONG, true).show()
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putLong("allFilesFlowToken", allFilesFlowToken)
        outState.putLong("docTreeFlowToken", docTreeFlowToken)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) {
            allFilesFlowToken = savedInstanceState.getLong("allFilesFlowToken", 0L)
            docTreeFlowToken = savedInstanceState.getLong("docTreeFlowToken", 0L)
        }
    }

    @SuppressLint("WrongConstant")
    private fun onTreeResult(ctx: Context, resultCode: Int, data: Intent?) {
        if (Activity.RESULT_OK == resultCode) {
            val uri = data?.data
            if (uri == null) {
                Toasty.error(ctx, getString(R.string.saf_uri_permission_error), Toast.LENGTH_LONG, true).show()
                return
            }
            if (BuildConfig.VCP_AUTHORITY == uri.authority) {
                Toasty.error(ctx, getString(R.string.saf_uri_permission_error), Toast.LENGTH_LONG, true).show()
                return
            }
            val takeFlags = data.flags
            val contentResolver = ctx.contentResolver
            val uriStr = uri.toString()
            for (uriPermission in contentResolver.persistedUriPermissions) {
                val existing = uriPermission.uri.toString()
                if (uriStr == existing || uriStr.startsWith("$existing/") || uriStr.startsWith("$existing%2F")) {
                    Toasty.error(ctx, getString(R.string.saf_uri_permission_already_added), Toast.LENGTH_LONG, true).show()
                    return
                }
            }
            if (ANDROID_AUTHORITY != uri.authority) {
                Toasty.warning(ctx, "Third party providers are not tested well, proceed with caution.", Toast.LENGTH_LONG, true).show()
            }
            try {
                contentResolver.takePersistableUriPermission(
                    uri,
                    (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) and takeFlags
                )
            } catch (e: SecurityException) {
                Toasty.error(ctx, getString(R.string.saf_uri_permission_error), Toast.LENGTH_LONG, true).show()
                return
            }
            permissionList.updatePermissions(contentResolver.persistedUriPermissions.toMutableList())
            Toasty.normal(ctx, getString(R.string.saf_uri_permission_added), Toast.LENGTH_SHORT).show()
        } else if (Activity.RESULT_CANCELED == resultCode) {
            Toasty.normal(ctx, getString(R.string.saf_uri_permission_cancelled), Toast.LENGTH_SHORT).show()
        }
    }

    private class PermissionsViewHolder(
        itemView: View,
        adapter: PermissionListAdapter
    ) : RecyclerView.ViewHolder(itemView) {
        val text: TextView = itemView.findViewById(R.id.permission_path)
        var permission: UriPermission? = null

        init {
            itemView.findViewById<View>(R.id.permission_remove).setOnClickListener {
                val pos = bindingAdapterPosition
                if (pos != RecyclerView.NO_POSITION) {
                    adapter.remove(pos)
                }
            }
        }
    }

    private inner class PermissionListAdapter(
        private var permissions: MutableList<UriPermission>
    ) : RecyclerView.Adapter<PermissionsViewHolder>() {

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): PermissionsViewHolder {
            val v = LayoutInflater.from(parent.context).inflate(R.layout.fragment_permission_item, parent, false)
            return PermissionsViewHolder(v, this)
        }

        override fun onBindViewHolder(holder: PermissionsViewHolder, position: Int) {
            val perm = permissions[position]
            holder.permission = perm
            val authority = perm.uri.authority
            var permissionLabel = perm.uri.path.orEmpty()
            if (permissionLabel.startsWith("/tree/")) {
                permissionLabel = permissionLabel.substring(6)
            }
            permissionLabel = when {
                ANDROID_AUTHORITY != authority -> "$authority ($permissionLabel)"
                permissionLabel == "primary:" -> getString(R.string.pref_saf_permission_label_primary, permissionLabel)
                else -> getString(R.string.pref_saf_permission_label_external, permissionLabel)
            }
            holder.text.text = permissionLabel
        }

        override fun getItemCount(): Int = permissions.size

        fun remove(index: Int) {
            if (index !in permissions.indices) return
            val permission = permissions[index]
            try {
                hostContext?.contentResolver?.releasePersistableUriPermission(
                    permission.uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            } catch (_: SecurityException) {
            }
            permissions.removeAt(index)
            notifyDataSetChanged()
        }

        fun updatePermissions(newPermissions: MutableList<UriPermission>) {
            permissions = newPermissions
            notifyDataSetChanged()
        }
    }

    companion object {
        const val onDocumentTreeOpened = 1001
        private const val onAllFilesSettingOpened = 1002
        private const val ANDROID_AUTHORITY = "com.android.externalstorage.documents"

        @JvmStatic
        fun newInstance(): FileAccessSettingsFragment = FileAccessSettingsFragment()
    }
}
