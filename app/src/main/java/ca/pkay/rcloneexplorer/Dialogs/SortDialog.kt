package ca.pkay.rcloneexplorer.Dialogs

import android.app.Dialog
import android.content.Context
import android.os.Bundle
import android.view.View
import android.widget.RadioButton
import android.widget.RadioGroup
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.FragmentActivity
import ca.pkay.rcloneexplorer.R
import com.google.android.material.dialog.MaterialAlertDialogBuilder

class SortDialog : DialogFragment() {
    interface OnClickListener {
        fun onPositiveButtonClick(sortById: Int, sortOrderId: Int)
    }

    private lateinit var hostContext: Context
    private var titleRes: Int = 0
    private var positiveText: Int = 0
    private var negativeText: Int = 0
    private var sortOrder: Int = ALPHA_ASCENDING
    private var listener: OnClickListener? = null

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        parentFragment?.let { listener = it as? OnClickListener }

        if (savedInstanceState != null) {
            titleRes = savedInstanceState.getInt("title")
            positiveText = savedInstanceState.getInt("positiveText")
            negativeText = savedInstanceState.getInt("negativeText")
            sortOrder = savedInstanceState.getInt("sortOrder")
        }

        val builder = MaterialAlertDialogBuilder(hostContext, R.style.RoundedCornersDialog)
        val layoutInflater = (hostContext as FragmentActivity).layoutInflater
        val view = layoutInflater.inflate(R.layout.dialog_sort, null)

        if (titleRes > 0) {
            builder.setTitle(titleRes)
        }
        if (positiveText > 0) {
            builder.setPositiveButton(positiveText) { _, _ ->
                val sortById = view.findViewById<RadioGroup>(R.id.radio_group_sort_by).checkedRadioButtonId
                val sortOrderId = view.findViewById<RadioGroup>(R.id.radio_group_sort_order).checkedRadioButtonId
                listener?.onPositiveButtonClick(sortById, sortOrderId)
            }
        }
        if (negativeText > 0) {
            builder.setNeutralButton(negativeText, null)
        }

        setRadioButtons(view)
        builder.setView(view)
        return builder.create()
    }

    override fun onAttach(context: Context) {
        super.onAttach(context)
        hostContext = context
        if (context is OnClickListener) {
            listener = context
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("title", titleRes)
        outState.putInt("positiveText", positiveText)
        outState.putInt("negativeText", negativeText)
        outState.putInt("sortOrder", sortOrder)
    }

    fun setTitle(title: Int): SortDialog {
        titleRes = title
        return this
    }

    fun setPositiveButton(text: Int): SortDialog {
        positiveText = text
        return this
    }

    fun setNegativeButton(text: Int): SortDialog {
        negativeText = text
        return this
    }

    fun setSortOrder(sortOrder: Int): SortDialog {
        this.sortOrder = sortOrder
        return this
    }

    private fun setRadioButtons(view: View) {
        when (sortOrder) {
            MOD_TIME_DESCENDING -> {
                view.findViewById<RadioButton>(R.id.radio_sort_date).isChecked = true
                view.findViewById<RadioButton>(R.id.radio_sort_descending).isChecked = true
            }
            MOD_TIME_ASCENDING -> {
                view.findViewById<RadioButton>(R.id.radio_sort_date).isChecked = true
                view.findViewById<RadioButton>(R.id.radio_sort_ascending).isChecked = true
            }
            SIZE_DESCENDING -> {
                view.findViewById<RadioButton>(R.id.radio_sort_size).isChecked = true
                view.findViewById<RadioButton>(R.id.radio_sort_descending).isChecked = true
            }
            SIZE_ASCENDING -> {
                view.findViewById<RadioButton>(R.id.radio_sort_size).isChecked = true
                view.findViewById<RadioButton>(R.id.radio_sort_ascending).isChecked = true
            }
            ALPHA_DESCENDING -> {
                view.findViewById<RadioButton>(R.id.radio_sort_name).isChecked = true
                view.findViewById<RadioButton>(R.id.radio_sort_descending).isChecked = true
            }
            else -> {
                view.findViewById<RadioButton>(R.id.radio_sort_name).isChecked = true
                view.findViewById<RadioButton>(R.id.radio_sort_ascending).isChecked = true
            }
        }
    }

    companion object {
        const val ALPHA_DESCENDING = 1
        const val ALPHA_ASCENDING = 2
        const val MOD_TIME_DESCENDING = 3
        const val MOD_TIME_ASCENDING = 4
        const val SIZE_DESCENDING = 5
        const val SIZE_ASCENDING = 6
    }
}
