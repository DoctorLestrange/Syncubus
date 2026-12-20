package ca.pkay.rcloneexplorer.Dialogs

import android.app.Dialog
import android.content.ActivityNotFoundException
import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.format.Formatter
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.FragmentActivity
import ca.pkay.rcloneexplorer.InteractiveRunner
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.RemoteConfig.OauthHelper
import ca.pkay.rcloneexplorer.security.VaultManager
import ca.pkay.rcloneexplorer.util.FLog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import es.dmoral.toasty.Toasty
import java.util.concurrent.Executors

class RemotePropertiesDialog : DialogFragment() {
    private var remote: RemoteItem? = null
    private var storageUsed: Long = 0L
    private var storageTotal: Long = 0L
    private var storageFree: Long = 0L
    private var storageTrashed: Long = 0L

    private lateinit var rclone: Rclone
    private var remoteStorageStats: TextView? = null
    private lateinit var hostContext: Context
    private val mainHandler = Handler(Looper.getMainLooper())

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        arguments?.let {
            @Suppress("DEPRECATION")
            remote = it.getParcelable(ARG_REMOTE)
        }

        if (savedInstanceState != null) {
            @Suppress("DEPRECATION")
            remote = savedInstanceState.getParcelable(SAVED_REMOTE)
            storageUsed = savedInstanceState.getLong(SAVED_STORAGE_BYTES_USED)
            storageTotal = savedInstanceState.getLong(SAVED_STORAGE_BYTES_TOTAL)
            storageFree = savedInstanceState.getLong(SAVED_STORAGE_BYTES_FREE)
            storageTrashed = savedInstanceState.getLong(SAVED_STORAGE_BYTES_TRASHED)
        }

        rclone = Rclone(hostContext)
        val builder = MaterialAlertDialogBuilder(hostContext, R.style.RoundedCornersDialog)
        val inflater = (hostContext as FragmentActivity).layoutInflater
        val view = inflater.inflate(R.layout.dialog_remote_properties, null)

        val currentRemote = remote
        if (currentRemote != null) {
            view.findViewById<TextView>(R.id.remote_name).text = currentRemote.displayName
        }

        val storageContainer = view.findViewById<View>(R.id.remote_storage_container)
        remoteStorageStats = view.findViewById(R.id.remote_storage_stats)
        @Suppress("DEPRECATION")
        if (currentRemote != null && RemoteItem.LOCAL == currentRemote.type) {
            updateStorageUsage()
        }
        storageContainer.setOnClickListener { updateStorageUsage() }

        val authorizeContainer = view.findViewById<View>(R.id.remote_authorization_container)
        if (currentRemote != null && currentRemote.isOAuth) {
            authorizeContainer.setOnClickListener { reconnectRemote(currentRemote) }
        } else {
            authorizeContainer.visibility = View.GONE
        }

        builder.setView(view).setPositiveButton(R.string.ok, null)
        return builder.create()
    }

    override fun onAttach(context: Context) {
        super.onAttach(context)
        hostContext = context
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putParcelable(SAVED_REMOTE, remote)
        outState.putLong(SAVED_STORAGE_BYTES_TOTAL, storageTotal)
        outState.putLong(SAVED_STORAGE_BYTES_USED, storageUsed)
        outState.putLong(SAVED_STORAGE_BYTES_FREE, storageFree)
        outState.putLong(SAVED_STORAGE_BYTES_TRASHED, storageTrashed)
    }

    fun setRemote(remote: RemoteItem?): RemotePropertiesDialog {
        this.remote = remote
        return this
    }

    private fun updateStorageUsage() {
        val currentRemote = remote ?: return
        remoteStorageStats?.setText(R.string.calculating)
        executor.execute {
            val result = rclone.aboutRemote(currentRemote)
            mainHandler.post {
                if (!isAdded || context == null || remoteStorageStats == null) return@post
                if (result == null || result.hasFailed()) {
                    remoteStorageStats?.setText(R.string.remote_properties_about_failed)
                    return@post
                }
                storageUsed = result.used
                storageTotal = result.total
                storageFree = result.free
                storageTrashed = result.trashed
                showStorageMetrics()
            }
        }
    }

    private fun showStorageMetrics() {
        val statsView = remoteStorageStats ?: return
        if (!isAdded) return
        val used = Formatter.formatFileSize(hostContext, storageUsed)
        val total = Formatter.formatFileSize(hostContext, storageTotal)
        val free = Formatter.formatFileSize(hostContext, storageFree)
        statsView.text = when {
            storageUsed < 0 -> getString(R.string.remote_properties_about_failed)
            storageTotal < 0 || storageFree < 0 -> getString(R.string.remote_properties_storage_used, used)
            else -> getString(R.string.remote_properties_storage_stats, used, total, free)
        }
    }

    private fun reconnectRemote(remoteItem: RemoteItem) {
        val ctx = hostContext
        val appContext = ctx.applicationContext
        executor.execute {
            val process = rclone.reconnectRemote(remoteItem) ?: return@execute
            val start = InteractiveRunner.Step("y/n> ", InteractiveRunner.StringAction("y"))
            val postOauth = start.addFollowing("y/n> ", "y")
                .addFollowing(OauthHelper.InitOauthStep(ctx))
                .addFollowing(OauthHelper.OauthFinishStep())

            @Suppress("DEPRECATION")
            if (RemoteItem.ONEDRIVE == remoteItem.type) {
                postOauth.addFollowing("OneDrive Personal or Business", "onedrive")
                    .addFollowing("Chose drive to use:> ", "0")
                    .addFollowing("y/n> ", "y")
            }

            val errorHandler = InteractiveRunner.ErrorHandler { e ->
                FLog.e(TAG, "onError: The recipe for %s is probably bad", e, remoteItem.typeReadable)
                process.destroy()
                if (e is ActivityNotFoundException) {
                    mainHandler.post {
                        Toasty.error(
                            appContext,
                            appContext.getString(R.string.no_app_found_for_this_link),
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
            }

            val interactiveRunner = InteractiveRunner(start, errorHandler, process)
            OauthHelper.registerRunner(interactiveRunner)
            interactiveRunner.runSteps()

            try {
                process.waitFor()
            } catch (e: InterruptedException) {
                FLog.e(TAG, "reconnectRemote interrupted", e)
            } finally {
                VaultManager.syncRcloneConfToVault(appContext)
            }
        }
    }

    companion object {
        private const val TAG = "RemotePropertiesDialog"
        private const val ARG_REMOTE = "remote"
        private const val ARG_IS_DARK_THEME = "dark_theme"
        private const val SAVED_REMOTE = "ca.pkay.rcexplorer.RemotePropertiesDialog.REMOTE"
        private const val SAVED_STORAGE_BYTES_USED = "ca.pkay.rcexplorer.RemotePropertiesDialog.STORAGE_BYTES_USED"
        private const val SAVED_STORAGE_BYTES_TOTAL = "ca.pkay.rcexplorer.RemotePropertiesDialog.STORAGE_BYTES_TOTAL"
        private const val SAVED_STORAGE_BYTES_FREE = "ca.pkay.rcexplorer.RemotePropertiesDialog.STORAGE_BYTES_FREE"
        private const val SAVED_STORAGE_BYTES_TRASHED = "ca.pkay.rcexplorer.RemotePropertiesDialog.STORAGE_BYTES_TRASHED"
        private val executor = Executors.newCachedThreadPool()

        @JvmStatic
        fun newInstance(remoteItem: RemoteItem, isDarkTheme: Boolean): RemotePropertiesDialog {
            return RemotePropertiesDialog().apply {
                arguments = Bundle().apply {
                    putParcelable(ARG_REMOTE, remoteItem)
                    putBoolean(ARG_IS_DARK_THEME, isDarkTheme)
                }
            }
        }
    }
}
