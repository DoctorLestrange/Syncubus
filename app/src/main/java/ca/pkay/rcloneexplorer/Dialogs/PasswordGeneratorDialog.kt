package ca.pkay.rcloneexplorer.Dialogs

import android.app.Dialog
import android.content.Context
import android.os.Bundle
import android.view.View
import android.widget.CheckBox
import android.widget.SeekBar
import android.widget.TextView
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.FragmentActivity
import ca.pkay.rcloneexplorer.R
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.security.SecureRandom

class PasswordGeneratorDialog : DialogFragment() {
    interface Callbacks {
        fun onPasswordSelected(tag: String?, password: String?)
    }

    private lateinit var hostContext: Context
    private var callback: Callbacks? = null
    private val secureRandom = SecureRandom()
    private var generatedPassword: String = ""
    private lateinit var passwordDisplay: TextView
    private lateinit var passwordLength: TextView
    private lateinit var seekBar: SeekBar
    private lateinit var checkBoxLowerCase: CheckBox
    private lateinit var checkBoxUpperCase: CheckBox
    private lateinit var checkBoxNumbers: CheckBox
    private lateinit var checkBoxSpecialChars: CheckBox

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        callback = parentFragment as? Callbacks

        val builder = MaterialAlertDialogBuilder(hostContext, R.style.RoundedCornersDialog)
        builder.setPositiveButton(R.string.set_password_button) { _, _ ->
            callback?.onPasswordSelected(tag, generatedPassword)
        }
        builder.setNegativeButton(R.string.cancel, null)

        val inflater = (hostContext as FragmentActivity).layoutInflater
        val view = inflater.inflate(R.layout.dialog_password_generator, null)

        passwordDisplay = view.findViewById(R.id.password)
        seekBar = view.findViewById(R.id.password_length_seekbar)
        passwordLength = view.findViewById(R.id.password_length)
        checkBoxLowerCase = view.findViewById(R.id.checkbox_lower_case)
        checkBoxUpperCase = view.findViewById(R.id.checkbox_upper_case)
        checkBoxNumbers = view.findViewById(R.id.checkbox_numbers)
        checkBoxSpecialChars = view.findViewById(R.id.checkbox_special_chars)

        passwordLength.text = DEFAULT_PASSWORD_LENGTH.toString()
        seekBar.progress = DEFAULT_PASSWORD_LENGTH
        seekBar.max = MAX_PASSWORD_LENGTH

        if (savedInstanceState != null) {
            checkBoxLowerCase.isChecked = savedInstanceState.getBoolean(SAVED_CHECKBOX_LOWERCASE)
            checkBoxUpperCase.isChecked = savedInstanceState.getBoolean(SAVED_CHECKBOX_UPPERCASE)
            checkBoxNumbers.isChecked = savedInstanceState.getBoolean(SAVED_CHECKBOX_NUMBERS)
            checkBoxSpecialChars.isChecked = savedInstanceState.getBoolean(SAVED_CHECKBOX_SPECIAL_CHARS)
            val savedLen = savedInstanceState.getInt(SAVED_PASSWORD_LENGTH, DEFAULT_PASSWORD_LENGTH)
                .coerceIn(MIN_PASSWORD_LENGTH, MAX_PASSWORD_LENGTH)
            seekBar.progress = savedLen
            passwordLength.text = savedLen.toString()
        }

        seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                if (progress < MIN_PASSWORD_LENGTH) {
                    seekBar.progress = MIN_PASSWORD_LENGTH
                    passwordLength.text = MIN_PASSWORD_LENGTH.toString()
                } else {
                    passwordLength.text = progress.toString()
                }
                generatePassword()
            }

            override fun onStartTrackingTouch(seekBar: SeekBar) {}
            override fun onStopTrackingTouch(seekBar: SeekBar) {}
        })

        checkBoxLowerCase.setOnCheckedChangeListener { _, _ -> generatePassword() }
        checkBoxUpperCase.setOnCheckedChangeListener { _, _ -> generatePassword() }
        checkBoxNumbers.setOnCheckedChangeListener { _, _ -> generatePassword() }
        checkBoxSpecialChars.setOnCheckedChangeListener { _, _ -> generatePassword() }

        view.findViewById<View>(R.id.lower_case).setOnClickListener {
            checkBoxLowerCase.isChecked = !checkBoxLowerCase.isChecked
        }
        view.findViewById<View>(R.id.upper_case).setOnClickListener {
            checkBoxUpperCase.isChecked = !checkBoxUpperCase.isChecked
        }
        view.findViewById<View>(R.id.numbers).setOnClickListener {
            checkBoxNumbers.isChecked = !checkBoxNumbers.isChecked
        }
        view.findViewById<View>(R.id.special_chars).setOnClickListener {
            checkBoxSpecialChars.isChecked = !checkBoxSpecialChars.isChecked
        }
        view.findViewById<View>(R.id.refresh_password).setOnClickListener { generatePassword() }

        generatePassword()

        builder.setView(view)
        val dialog = builder.create()
        dialog.setOnShowListener {
            dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE)?.isEnabled =
                generatedPassword.isNotEmpty()
        }
        return dialog
    }

    override fun onAttach(context: Context) {
        super.onAttach(context)
        hostContext = context
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(SAVED_CHECKBOX_LOWERCASE, checkBoxLowerCase.isChecked)
        outState.putBoolean(SAVED_CHECKBOX_UPPERCASE, checkBoxUpperCase.isChecked)
        outState.putBoolean(SAVED_CHECKBOX_NUMBERS, checkBoxNumbers.isChecked)
        outState.putBoolean(SAVED_CHECKBOX_SPECIAL_CHARS, checkBoxSpecialChars.isChecked)
        outState.putInt(SAVED_PASSWORD_LENGTH, seekBar.progress)
    }

    private fun generatePassword() {
        val groups = ArrayList<String>(4)
        val pool = StringBuilder()
        if (checkBoxLowerCase.isChecked) { groups.add(LOWER_CASE); pool.append(LOWER_CASE) }
        if (checkBoxUpperCase.isChecked) { groups.add(UPPER_CASE); pool.append(UPPER_CASE) }
        if (checkBoxNumbers.isChecked) { groups.add(NUMBERS); pool.append(NUMBERS) }
        if (checkBoxSpecialChars.isChecked) { groups.add(SPECIAL_CHARS); pool.append(SPECIAL_CHARS) }
        if (pool.isEmpty()) {
            generatedPassword = ""
            passwordDisplay.text = ""
            (dialog as? androidx.appcompat.app.AlertDialog)
                ?.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE)?.isEnabled = false
            return
        }

        val length = passwordLength.text.toString().toIntOrNull() ?: DEFAULT_PASSWORD_LENGTH
        val chars = CharArray(length)
        var idx = 0
        for (group in groups) {
            if (idx < length) {
                chars[idx++] = group[secureRandom.nextInt(group.length)]
            }
        }
        while (idx < length) {
            chars[idx++] = pool[secureRandom.nextInt(pool.length)]
        }
        // Fisher-Yates shuffle using SecureRandom
        for (i in length - 1 downTo 1) {
            val j = secureRandom.nextInt(i + 1)
            val tmp = chars[i]
            chars[i] = chars[j]
            chars[j] = tmp
        }
        generatedPassword = String(chars)
        chars.fill('\u0000')
        passwordDisplay.text = generatedPassword
        (dialog as? androidx.appcompat.app.AlertDialog)
            ?.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE)?.isEnabled = true
    }

    companion object {
        private const val MIN_PASSWORD_LENGTH = 4
        private const val DEFAULT_PASSWORD_LENGTH = 16
        private const val MAX_PASSWORD_LENGTH = 128
        private const val SAVED_PASSWORD_LENGTH = "ca.pkay.rcexplorer.PasswordGeneratorDialog.PASSWORD_LENGTH"
        private const val SAVED_CHECKBOX_LOWERCASE = "ca.pkay.rcexplorer.PasswordGeneratorDialog.CHECKBOX_LOWERCASE"
        private const val SAVED_CHECKBOX_UPPERCASE = "ca.pkay.rcexplorer.PasswordGeneratorDialog.CHECKBOX_UPPERCASE"
        private const val SAVED_CHECKBOX_NUMBERS = "ca.pkay.rcexplorer.PasswordGeneratorDialog.CHECKBOX_NUMBERS"
        private const val SAVED_CHECKBOX_SPECIAL_CHARS = "ca.pkay.rcexplorer.PasswordGeneratorDialog.CHECKBOX_SPECIAL_CHARS"
        private const val LOWER_CASE = "abcdefghijklmnopqrstuvwxyz"
        private const val UPPER_CASE = "ABCDEFGHIJKLMNOPQRSTUVWXYZ"
        private const val NUMBERS = "0123456789"
        private const val SPECIAL_CHARS = "!@#\$%^&*()_-+{[}]:;,.?<>"
    }
}
