package ca.pkay.rcloneexplorer.Dialogs

import android.app.Dialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.widget.TextView
import android.widget.Toast
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.FragmentActivity
import ca.pkay.rcloneexplorer.R
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import es.dmoral.toasty.Toasty

class LinkDialog : DialogFragment() {
    private lateinit var hostContext: Context
    private var linkUrl: String? = null

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        if (savedInstanceState != null) {
            linkUrl = savedInstanceState.getString(SAVED_LINK_URL)
        }

        val builder = MaterialAlertDialogBuilder(hostContext, R.style.RoundedCornersDialog)
        val inflater = (hostContext as FragmentActivity).layoutInflater
        val view = inflater.inflate(R.layout.dialog_link, null)

        val textView = view.findViewById<TextView>(R.id.text_view)
        textView.text = linkUrl
        textView.setOnClickListener {
            val clipboardManager = hostContext.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                ?: return@setOnClickListener
            val clip = ClipData.newPlainText("Copied link", linkUrl)
            ca.pkay.rcloneexplorer.security.SecurityUtils.markClipSensitive(clip)
            clipboardManager.setPrimaryClip(clip)
            Toasty.info(hostContext, getString(R.string.link_copied_to_clipboard), Toast.LENGTH_SHORT, true).show()
        }

        builder.setView(view).setPositiveButton(R.string.ok, null)
        return builder.create()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(SAVED_LINK_URL, linkUrl)
    }

    override fun onAttach(context: Context) {
        super.onAttach(context)
        hostContext = context
    }

    fun setLinkUrl(url: String?): LinkDialog {
        linkUrl = url
        return this
    }

    companion object {
        private const val SAVED_LINK_URL = "ca.pkay.rcexplorer.LinkDialog.LINK_URL"
    }
}
