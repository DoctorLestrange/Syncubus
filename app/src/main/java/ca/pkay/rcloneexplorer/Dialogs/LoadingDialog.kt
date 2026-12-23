package ca.pkay.rcloneexplorer.Dialogs

import android.app.Dialog
import android.content.Context
import android.os.Bundle
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.FragmentActivity
import ca.pkay.rcloneexplorer.R
import com.google.android.material.dialog.MaterialAlertDialogBuilder

class LoadingDialog : DialogFragment() {
    interface OnNegative {
        fun onNegative()
    }

    private lateinit var hostContext: Context
    private var onNegativeListener: OnNegative? = null
    private var canCancel: Boolean = false
    private var titleText: String? = null
    private var titleId: Int = 0
    private var negativeText: String? = null
    private var negativeTextId: Int = 0

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        if (savedInstanceState != null) {
            canCancel = savedInstanceState.getBoolean(SAVED_CANCELABLE, false)
            titleText = savedInstanceState.getString(SAVED_TITLE)
            titleId = savedInstanceState.getInt(SAVED_TITLE_ID)
            negativeText = savedInstanceState.getString(SAVED_NEGATIVE_TEXT)
            negativeTextId = savedInstanceState.getInt(SAVED_NEGATIVE_TEXT_ID)
        }

        val builder = MaterialAlertDialogBuilder(hostContext, R.style.RoundedCornersDialog)
        val inflater = (hostContext as FragmentActivity).layoutInflater
        val view = inflater.inflate(R.layout.dialog_loading_indicator, null)
        builder.setCancelable(canCancel)
        isCancelable = canCancel
        if (titleText != null) {
            builder.setTitle(titleText)
        } else if (titleId > 0) {
            builder.setTitle(titleId)
        }
        if (negativeText != null) {
            builder.setNegativeButton(negativeText) { _, _ ->
                onNegativeListener?.onNegative()
            }
        } else if (negativeTextId > 0) {
            builder.setNegativeButton(negativeTextId) { _, _ ->
                onNegativeListener?.onNegative()
            }
        }
        builder.setView(view)
        return builder.create()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(SAVED_CANCELABLE, canCancel)
        outState.putString(SAVED_TITLE, titleText)
        outState.putInt(SAVED_TITLE_ID, titleId)
        outState.putString(SAVED_NEGATIVE_TEXT, negativeText)
        outState.putInt(SAVED_NEGATIVE_TEXT_ID, negativeTextId)
    }

    override fun onAttach(context: Context) {
        super.onAttach(context)
        hostContext = context
    }

    fun setTitle(title: String?): LoadingDialog {
        titleText = title
        return this
    }

    fun setTitle(id: Int): LoadingDialog {
        titleId = id
        return this
    }

    fun setNegativeButton(text: String?): LoadingDialog {
        negativeText = text
        return this
    }

    fun setNegativeButton(text: Int): LoadingDialog {
        negativeTextId = text
        return this
    }

    fun setCanCancel(cancelable: Boolean): LoadingDialog {
        canCancel = cancelable
        return this
    }

    fun setOnNegativeListener(l: OnNegative?): LoadingDialog {
        onNegativeListener = l
        return this
    }

    companion object {
        private const val SAVED_CANCELABLE = "ca.pkay.rcexplorer.LoadingDialog.CANCELABLE"
        private const val SAVED_TITLE = "ca.pkay.rcexplorer.LoadingDialog.TITLE"
        private const val SAVED_TITLE_ID = "ca.pkay.rcexplorer.LoadingDialog.TITLE_ID"
        private const val SAVED_NEGATIVE_TEXT = "ca.pkay.rcexplorer.NEGATIVE_TEXT"
        private const val SAVED_NEGATIVE_TEXT_ID = "ca.pkay.rcexplorer.NEGATIVE_TEXT_ID"
    }
}
