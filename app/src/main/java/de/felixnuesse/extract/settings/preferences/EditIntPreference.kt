package de.felixnuesse.extract.settings.preferences

import android.content.Context
import android.content.res.TypedArray
import android.util.AttributeSet
import androidx.preference.EditTextPreference
import java.lang.NumberFormatException

class EditIntPreference(context: Context, attrs: AttributeSet): EditTextPreference(context, attrs) {
    override fun setText(text: String?) {
        val trimmed = text?.trim()
        if (!trimmed.isNullOrEmpty() && trimmed.toIntOrNull() == null) {
            return
        }
        super.setText(trimmed)
    }

    override fun persistString(value: String?): Boolean {
        val parsed = value?.trim()?.toIntOrNull() ?: return false
        return persistInt(parsed)
    }

    override fun onSetInitialValue(defaultValue: Any?) {
        text = getPersistedInt(this.defaultValue).toString()
    }

    private var defaultValue = 0

    override fun onGetDefaultValue(a: TypedArray, index: Int): Any {
        val defaultValueString = a.getString(index)?: ""

        if(defaultValueString.toIntOrNull() == null) {
            throw NumberFormatException("The provided default value is not valid: $defaultValueString")
        }

        defaultValue = Integer.valueOf(defaultValueString)
        return defaultValueString
    }


}