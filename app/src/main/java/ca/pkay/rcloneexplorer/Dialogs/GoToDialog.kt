package ca.pkay.rcloneexplorer.Dialogs

import android.app.Dialog
import android.content.Context
import android.os.Bundle
import android.view.View
import android.widget.CheckBox
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.FragmentActivity
import ca.pkay.rcloneexplorer.R
import com.google.android.material.dialog.MaterialAlertDialogBuilder

class GoToDialog : DialogFragment() {
    interface Callbacks {
        fun onRootClicked(isSetAsDefault: Boolean)
        fun onHomeClicked(isSetAsDefault: Boolean)
    }

    private lateinit var hostContext: Context
    private var listener: Callbacks? = null
    private lateinit var checkBox: CheckBox
    private var isDefaultSet: Boolean = false

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        (parentFragment as? Callbacks)?.let { listener = it }

        val builder = MaterialAlertDialogBuilder(hostContext, R.style.RoundedCornersDialog)
        val inflater = (hostContext as FragmentActivity).layoutInflater
        val view = inflater.inflate(R.layout.dialog_go_to, null)
        builder.setTitle(R.string.dialog_go_to_title)
        checkBox = view.findViewById(R.id.checkbox)
        view.findViewById<View>(R.id.linearLayout_root).setOnClickListener {
            dismiss()
            listener?.onRootClicked(isDefaultSet)
        }
        view.findViewById<View>(R.id.linearLayout_home).setOnClickListener {
            dismiss()
            listener?.onHomeClicked(isDefaultSet)
        }
        view.findViewById<View>(R.id.linearLayout_checkbox).setOnClickListener {
            checkBox.isChecked = !checkBox.isChecked
        }
        checkBox.setOnCheckedChangeListener { _, isChecked -> isDefaultSet = isChecked }
        builder.setView(view)
        return builder.create()
    }

    override fun onAttach(context: Context) {
        super.onAttach(context)
        hostContext = context
    }
}
