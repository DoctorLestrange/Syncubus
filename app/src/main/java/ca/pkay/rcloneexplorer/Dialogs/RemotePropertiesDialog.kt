package ca.pkay.rcloneexplorer.Dialogs

import android.app.Dialog
import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.text.format.Formatter
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.FragmentActivity
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.RemoteConfig.OauthHelper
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
    private var remoteAuthStatus: TextView? = null
    private lateinit var hostContext: Context
    private val mainHandler = Handler(Looper.getMainLooper())
    private var authProgressDialog: AlertDialog? = null
    private var authOptionsDialog: AlertDialog? = null
    private var manualTokenDialog: AlertDialog? = null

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
        if (savedInstanceState != null && (storageUsed > 0L || storageTotal > 0L || storageFree > 0L)) {
            showStorageMetrics()
        } else {
            @Suppress("DEPRECATION")
            if (currentRemote != null && RemoteItem.LOCAL == currentRemote.type) {
                updateStorageUsage()
            }
        }
        storageContainer.setOnClickListener { updateStorageUsage() }

        val authorizeContainer = view.findViewById<View>(R.id.remote_authorization_container)
        remoteAuthStatus = view.findViewById(R.id.remote_authorization)
        if (currentRemote != null && currentRemote.isOAuth) {
            authorizeContainer.setOnClickListener { showRenewAuthOptions(currentRemote) }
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

    private fun showRenewAuthOptions(remoteItem: RemoteItem) {
        val ctx = context ?: return
        val options = arrayOf(
            getString(R.string.remote_auth_option_browser),
            getString(R.string.remote_auth_option_manual)
        )
        authOptionsDialog?.dismiss()
        authOptionsDialog = MaterialAlertDialogBuilder(ctx, R.style.RoundedCornersDialog)
            .setTitle(R.string.remote_auth_dialog_title)
            .setItems(options) { _, which ->
                when (which) {
                    0 -> startReconnectFlow(remoteItem, useBrowser = true, manualToken = null)
                    1 -> showManualTokenDialog(remoteItem)
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun showManualTokenDialog(remoteItem: RemoteItem) {
        val ctx = context ?: return
        val pad = (20 * resources.displayMetrics.density).toInt()
        val container = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad / 2, pad, 0)
        }
        val input = EditText(ctx).apply {
            hint = getString(R.string.remote_auth_manual_hint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            maxLines = 5
            ca.pkay.rcloneexplorer.security.SecurityUtils.hardenPasswordEditText(this)
        }
        container.addView(input)

        manualTokenDialog?.dismiss()
        val tokenDialog = MaterialAlertDialogBuilder(ctx, R.style.RoundedCornersDialog)
            .setTitle(R.string.remote_auth_manual_title)
            .setMessage(R.string.remote_auth_manual_message)
            .setView(container)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.ok) { _, _ ->
                val token = input.text?.toString()?.replace("\r", "")?.replace("\n", "")?.replace("\u0000", "")?.trim().orEmpty()
                input.text?.clear()
                if (token.isEmpty()) {
                    Toasty.error(ctx.applicationContext, getString(R.string.remote_auth_manual_empty), Toast.LENGTH_SHORT, true).show()
                } else {
                    startReconnectFlow(remoteItem, useBrowser = false, manualToken = token)
                }
            }
            .create()
        tokenDialog.setOnShowListener {
            if (ca.pkay.rcloneexplorer.security.VaultManager.isFlagSecureEnabled(ctx)) {
                tokenDialog.window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
            }
            ca.pkay.rcloneexplorer.security.SecurityUtils.applyOverlayProtection(tokenDialog.window, input)
        }
        tokenDialog.setOnDismissListener {
            input.text?.clear()
        }
        tokenDialog.show()
        manualTokenDialog = tokenDialog
    }

    private fun startReconnectFlow(remoteItem: RemoteItem, useBrowser: Boolean, manualToken: String?) {
        val ctx = context ?: hostContext
        val appContext = ctx.applicationContext
        val authUrlRef = java.util.concurrent.atomic.AtomicReference<String?>(null)
        val userCancelled = java.util.concurrent.atomic.AtomicBoolean(false)

        remoteAuthStatus?.setText(R.string.remote_auth_starting)
        val progress = MaterialAlertDialogBuilder(ctx, R.style.RoundedCornersDialog)
            .setTitle(R.string.remote_auth_dialog_title)
            .setMessage(if (useBrowser) R.string.remote_auth_starting else R.string.working)
            .setCancelable(false)
            .setNegativeButton(R.string.cancel) { _, _ ->
                userCancelled.set(true)
                OauthHelper.cancelPending()
                remoteAuthStatus?.setText(R.string.remote_properties_authorize_tap)
            }
            .apply {
                if (useBrowser) {
                    setPositiveButton(R.string.remote_auth_open_browser, null)
                    setNeutralButton(R.string.remote_auth_copy_link, null)
                }
            }
            .show()

        if (useBrowser) {
            progress.getButton(AlertDialog.BUTTON_POSITIVE)?.apply {
                isEnabled = false
                setOnClickListener {
                    val url = authUrlRef.get() ?: return@setOnClickListener
                    OauthHelper.launchBrowser(ctx, url)
                }
            }
            progress.getButton(AlertDialog.BUTTON_NEUTRAL)?.apply {
                isEnabled = false
                setOnClickListener {
                    val url = authUrlRef.get() ?: return@setOnClickListener
                    OauthHelper.copyAuthUrlToClipboard(ctx, url)
                }
            }
        }
        authProgressDialog = progress

        executor.execute {
            OauthHelper.reconnectWithOauth(
                rclone = Rclone(appContext),
                remoteItem = remoteItem,
                context = appContext,
                useBrowser = useBrowser,
                manualToken = manualToken,
                callback = object : OauthHelper.ReconnectCallback {
                    override fun onAuthUrl(url: String) {
                        authUrlRef.set(url)
                        mainHandler.post {
                            if (progress.isShowing) {
                                progress.setMessage(appContext.getString(R.string.remote_auth_waiting))
                                progress.getButton(AlertDialog.BUTTON_POSITIVE)?.isEnabled = true
                                progress.getButton(AlertDialog.BUTTON_NEUTRAL)?.isEnabled = true
                            }
                            if (isAdded) {
                                remoteAuthStatus?.setText(R.string.remote_auth_waiting)
                            }
                        }
                    }

                    override fun onComplete(success: Boolean, errorMessage: String?) {
                        mainHandler.post {
                            try {
                                if (progress.isShowing) {
                                    progress.dismiss()
                                }
                            } catch (e: Exception) {
                                FLog.w(TAG, "Failed dismissing auth progress dialog", e)
                            }
                            authProgressDialog = null
                            if (success) {
                                if (isAdded) {
                                    remoteAuthStatus?.setText(R.string.remote_auth_renewed)
                                }
                                Toasty.success(
                                    appContext,
                                    appContext.getString(R.string.remote_auth_success),
                                    Toast.LENGTH_SHORT,
                                    true
                                ).show()
                            } else if (userCancelled.get()) {
                                if (isAdded) {
                                    remoteAuthStatus?.setText(R.string.remote_properties_authorize_tap)
                                }
                            } else {
                                if (isAdded) {
                                    remoteAuthStatus?.setText(R.string.remote_properties_authorize_tap)
                                }
                                val msg = if (!errorMessage.isNullOrBlank()) {
                                    appContext.getString(R.string.remote_auth_failed, errorMessage)
                                } else {
                                    appContext.getString(R.string.remote_auth_failed_generic)
                                }
                                Toasty.error(appContext, msg, Toast.LENGTH_LONG, true).show()
                            }
                        }
                    }
                }
            )
        }
    }

    override fun onDestroyView() {
        if (activity?.isChangingConfigurations != true && authProgressDialog?.isShowing == true) {
            ca.pkay.rcloneexplorer.RemoteConfig.OauthHelper.cancelPending()
        }
        try {
            if (authOptionsDialog?.isShowing == true) authOptionsDialog?.dismiss()
        } catch (_: Exception) {
        }
        try {
            if (manualTokenDialog?.isShowing == true) manualTokenDialog?.dismiss()
        } catch (_: Exception) {
        }
        try {
            if (authProgressDialog?.isShowing == true) authProgressDialog?.dismiss()
        } catch (_: Exception) {
        }
        authOptionsDialog = null
        manualTokenDialog = null
        authProgressDialog = null
        super.onDestroyView()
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
