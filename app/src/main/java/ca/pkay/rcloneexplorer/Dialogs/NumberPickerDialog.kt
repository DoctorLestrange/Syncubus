package ca.pkay.rcloneexplorer.Dialogs

import android.app.Dialog
import android.content.Context
import android.os.Bundle
import android.widget.ArrayAdapter
import android.widget.NumberPicker
import android.widget.Spinner
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.FragmentActivity
import ca.pkay.rcloneexplorer.R
import com.google.android.material.dialog.MaterialAlertDialogBuilder

class NumberPickerDialog : DialogFragment() {
    interface OnValueSelected {
        fun onValueSelected(tag: String?, number: Int, units: Int)
    }

    private lateinit var hostContext: Context
    private lateinit var spinner: Spinner
    private lateinit var numberPicker: NumberPicker
    private var titleId: Int = 0
    private var optionUnits: Int = 0
    private var defaultValue: Int = 1
    private var listener: OnValueSelected? = null

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        if (savedInstanceState != null) {
            titleId = savedInstanceState.getInt(SAVED_TITLE)
            optionUnits = savedInstanceState.getInt(SAVED_OPTION_UNITS)
            defaultValue = savedInstanceState.getInt(SAVED_SET_VALUE)
        }

        listener = parentFragment as? OnValueSelected

        val builder = MaterialAlertDialogBuilder(hostContext, R.style.RoundedCornersDialog)
        val inflater = (hostContext as FragmentActivity).layoutInflater
        val view = inflater.inflate(R.layout.dialog_number_picker, null)

        numberPicker = view.findViewById(R.id.number_picker)
        numberPicker.minValue = 1
        numberPicker.maxValue = 1000
        numberPicker.value = defaultValue.coerceIn(1, 1000)

        spinner = view.findViewById(R.id.spinner)
        val options = when (optionUnits) {
            UNITS_STORAGE -> arrayOf("MB", "GB")
            UNITS_TIME -> arrayOf("seconds", "minutes", "hours")
            else -> arrayOf("")
        }
        val adapter = ArrayAdapter(hostContext, R.layout.spinner_dropdown_item, options)
        adapter.setDropDownViewResource(R.layout.spinner_dropdown_item)
        spinner.adapter = adapter
        if (savedInstanceState != null) {
            val savedPos = savedInstanceState.getInt(SAVED_UNIT_POS, 0)
            if (savedPos in options.indices) {
                spinner.setSelection(savedPos)
            }
        }

        builder.setPositiveButton(R.string.select) { _, _ -> valueSelected() }
        builder.setTitle(titleId)
        builder.setView(view)
        return builder.create()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(SAVED_TITLE, titleId)
        outState.putInt(SAVED_OPTION_UNITS, optionUnits)
        if (::numberPicker.isInitialized) {
            outState.putInt(SAVED_SET_VALUE, numberPicker.value)
        }
        if (::spinner.isInitialized) {
            outState.putInt(SAVED_UNIT_POS, spinner.selectedItemPosition)
        }
    }

    override fun onAttach(context: Context) {
        super.onAttach(context)
        hostContext = context
    }

    private fun valueSelected() {
        numberPicker.clearFocus()
        val number = numberPicker.value
        val unitString = spinner.selectedItem?.toString() ?: ""
        val unit = when (unitString) {
            "MB" -> UNITS_MB
            "GB" -> UNITS_GB
            "seconds" -> UNITS_S
            "minutes" -> UNITS_M
            "hours" -> UNITS_H
            else -> -1
        }
        listener?.onValueSelected(tag, number, unit)
    }

    fun setTitle(title: Int): NumberPickerDialog {
        titleId = title
        return this
    }

    fun setNumberUnits(units: Int): NumberPickerDialog {
        optionUnits = units
        return this
    }

    fun setDefaultValue(defaultValue: Int): NumberPickerDialog {
        this.defaultValue = defaultValue
        return this
    }

    companion object {
        const val UNITS_STORAGE = 0
        const val UNITS_TIME = 1
        const val UNITS_MB = 10
        const val UNITS_GB = 11
        const val UNITS_S = 20
        const val UNITS_M = 21
        const val UNITS_H = 22
        private const val SAVED_TITLE = "ca.pkay.rcexplorer.NumberPickerDialog.TITLE"
        private const val SAVED_OPTION_UNITS = "ca.pkay.rcexplorer.NumberPickerDialog.OPTION_UNITS"
        private const val SAVED_SET_VALUE = "ca.pkay.rcexplorer.NumberPickerDialog.SET_VALUE"
        private const val SAVED_UNIT_POS = "ca.pkay.rcexplorer.NumberPickerDialog.UNIT_POS"
    }
}
