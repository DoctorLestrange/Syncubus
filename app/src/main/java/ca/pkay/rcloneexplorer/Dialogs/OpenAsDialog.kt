package ca.pkay.rcloneexplorer.Dialogs

import android.app.Dialog
import android.content.Context
import android.os.Bundle
import android.view.View
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.FragmentActivity
import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.R
import com.google.android.material.dialog.MaterialAlertDialogBuilder

class OpenAsDialog : DialogFragment() {
    interface OnClickListener {
        fun onClickText(fileItem: FileItem?)
        fun onClickAudio(fileItem: FileItem?)
        fun onClickVideo(fileItem: FileItem?)
        fun onClickImage(fileItem: FileItem?)
    }

    private lateinit var hostContext: Context
    private var fileItem: FileItem? = null
    private var listener: OnClickListener? = null

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        if (savedInstanceState != null) {
            @Suppress("DEPRECATION")
            fileItem = savedInstanceState.getParcelable(SAVED_FILE_ITEM)
        }

        listener = (parentFragment as? OnClickListener) ?: (hostContext as? OnClickListener)

        val builder = MaterialAlertDialogBuilder(hostContext, R.style.RoundedCornersDialog)
        val inflater = (hostContext as FragmentActivity).layoutInflater
        val view = inflater.inflate(R.layout.dialog_open_as, null)
        setListeners(view)
        builder.setView(view)
        return builder.create()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putParcelable(SAVED_FILE_ITEM, fileItem)
    }

    override fun onAttach(context: Context) {
        super.onAttach(context)
        hostContext = context
    }

    private fun setListeners(view: View) {
        view.findViewById<View>(R.id.open_as_text).setOnClickListener {
            listener?.onClickText(fileItem)
            dismiss()
        }
        view.findViewById<View>(R.id.open_as_audio).setOnClickListener {
            listener?.onClickAudio(fileItem)
            dismiss()
        }
        view.findViewById<View>(R.id.open_as_video).setOnClickListener {
            listener?.onClickVideo(fileItem)
            dismiss()
        }
        view.findViewById<View>(R.id.open_as_image).setOnClickListener {
            listener?.onClickImage(fileItem)
            dismiss()
        }
    }

    fun setFileItem(fileItem: FileItem?): OpenAsDialog {
        this.fileItem = fileItem
        return this
    }

    companion object {
        private const val SAVED_FILE_ITEM = "ca.pkay.rcexplorer.OpenAsDialog.FILE_ITEM"
    }
}
