package ca.pkay.rcloneexplorer.Dialogs

import android.app.Dialog
import android.content.Context
import android.os.Bundle
import android.widget.CheckBox
import android.widget.EditText
import android.widget.RadioGroup
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.FragmentActivity
import androidx.preference.PreferenceManager
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Rclone
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import com.google.android.material.textfield.TextInputLayout

class ServeDialog : DialogFragment() {
    interface Callback {
        fun onServeOptionsSelected(protocol: Int, allowRemoteAccess: Boolean, user: String, password: String)
    }

    private lateinit var hostContext: Context
    private var callback: Callback? = null
    private lateinit var protocol: RadioGroup
    private lateinit var allowRemoteAccess: CheckBox
    private lateinit var user: EditText
    private lateinit var password: EditText

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        (parentFragment as? Callback)?.let { callback = it }

        val builder = MaterialAlertDialogBuilder(hostContext, R.style.RoundedCornersDialog)
        val layoutInflater = (hostContext as FragmentActivity).layoutInflater
        val view = layoutInflater.inflate(R.layout.dialog_serve, null)

        protocol = view.findViewById(R.id.radio_group_protocol)
        allowRemoteAccess = view.findViewById(R.id.checkbox_allow_remote_access)
        user = view.findViewById(R.id.edit_text_user)
        password = view.findViewById(R.id.edit_text_password)

        // Do not persist allowRemoteAccess across sessions so LAN exposure is always explicit.
        allowRemoteAccess.isChecked = false

        if (savedInstanceState != null) {
            allowRemoteAccess.isChecked = savedInstanceState.getBoolean("allowRemoteAccess", false)
            savedInstanceState.getString("user")?.let { user.setText(it) }
            val savedProtocol = savedInstanceState.getInt("protocol", -1)
            if (savedProtocol == R.id.radio_http ||
                savedProtocol == R.id.radio_dlna ||
                savedProtocol == R.id.radio_webdav ||
                savedProtocol == R.id.radio_ftp
            ) {
                protocol.check(savedProtocol)
            }
        }

        val userLayout = view.findViewById<TextInputLayout>(R.id.text_input_layout_user)
        val passLayout = view.findViewById<TextInputLayout>(R.id.text_input_layout_password)
        userLayout.hint = "Username"
        passLayout.hint = "Password"
        ca.pkay.rcloneexplorer.security.SecurityUtils.hardenPasswordEditText(password)

        fun updateAuthVisibility(checkedId: Int) {
            val isDlna = checkedId == R.id.radio_dlna
            userLayout.isEnabled = !isDlna
            passLayout.isEnabled = !isDlna
            user.isEnabled = !isDlna
            password.isEnabled = !isDlna
            if (isDlna) {
                user.setText("")
                password.setText("")
            }
        }
        updateAuthVisibility(protocol.checkedRadioButtonId)
        protocol.setOnCheckedChangeListener { _, checkedId ->
            updateAuthVisibility(checkedId)
            if (checkedId == R.id.radio_dlna) {
                Snackbar.make(protocol, R.string.serve_dlna_no_auth_warning, Snackbar.LENGTH_LONG).show()
            }
        }

        builder.setTitle(R.string.serve_dialog_title)
        builder.setPositiveButton(R.string.ok, null)
        builder.setNegativeButton(R.string.cancel, null)
        builder.setView(view)

        allowRemoteAccess.setOnCheckedChangeListener { btn, isChecked ->
            val msgRes = if (isChecked) {
                R.string.serve_remote_access_warning
            } else {
                R.string.serve_dialog_remote_notice_disabled
            }
            Snackbar.make(btn, msgRes, Snackbar.LENGTH_LONG).show()
        }

        val dialog = builder.create()
        dialog.setOnShowListener {
            if (ca.pkay.rcloneexplorer.security.VaultManager.isFlagSecureEnabled(hostContext)) {
                dialog.window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
            }
            ca.pkay.rcloneexplorer.security.SecurityUtils.applyOverlayProtection(dialog.window, user, password)
            dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE)?.setOnClickListener {
                val isDlna = protocol.checkedRadioButtonId == R.id.radio_dlna
                val u = user.text.toString()
                val p = password.text.toString()
                if (!isDlna) {
                    val hasUser = u.isNotBlank()
                    val hasPass = p.isNotEmpty()
                    if (hasUser != hasPass) {
                        Snackbar.make(view, R.string.serve_auth_both_required, Snackbar.LENGTH_LONG).show()
                        return@setOnClickListener
                    }
                    if (allowRemoteAccess.isChecked && (!hasUser || !hasPass)) {
                        Snackbar.make(view, R.string.serve_remote_auth_required, Snackbar.LENGTH_LONG).show()
                        return@setOnClickListener
                    }
                }
                sendCallback()
                dialog.dismiss()
            }
        }
        dialog.setOnDismissListener {
            password.text?.clear()
        }
        return dialog
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (::protocol.isInitialized) {
            outState.putInt("protocol", protocol.checkedRadioButtonId)
            outState.putBoolean("allowRemoteAccess", allowRemoteAccess.isChecked)
            val u = user.text.toString()
            if (u.isNotBlank()) outState.putString("user", u)
        }
    }

    override fun onAttach(context: Context) {
        super.onAttach(context)
        hostContext = context
        if (context is Callback) {
            callback = context
        }
    }

    private fun sendCallback() {
        val selectedProtocol = when (protocol.checkedRadioButtonId) {
            R.id.radio_ftp -> Rclone.SERVE_PROTOCOL_FTP
            R.id.radio_dlna -> Rclone.SERVE_PROTOCOL_DLNA
            R.id.radio_webdav -> Rclone.SERVE_PROTOCOL_WEBDAV
            else -> Rclone.SERVE_PROTOCOL_HTTP
        }

        // Clear persisted flag so LAN access never silently survives across sessions.
        PreferenceManager.getDefaultSharedPreferences(hostContext)
            .edit()
            .putBoolean(getString(R.string.pref_choice_serve_dialog_allow_ext), false)
            .apply()

        val passText = password.text.toString()
        password.text?.clear()
        callback?.onServeOptionsSelected(
            selectedProtocol,
            allowRemoteAccess.isChecked,
            user.text.toString(),
            passText
        )
    }
}
