package ca.pkay.rcloneexplorer.Dialogs

import android.app.Dialog
import android.content.Context
import android.os.Bundle
import android.widget.TextView
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.FragmentActivity
import ca.pkay.rcloneexplorer.R
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout

class InputDialog : DialogFragment() {
    interface OnPositive {
        fun onPositive(tag: String?, input: String)
    }

    private lateinit var hostContext: Context
    private lateinit var editText: TextInputEditText
    private var titleText: String? = null
    private var titleId: Int = 0
    private var messageText: String? = null
    private var messageId: Int = 0
    private var positiveTextId: Int = 0
    private var negativeTextId: Int = 0
    private var filledText: String? = null
    private var inputType: Int = 0
    private var inputHint: String? = null
    private var inputHintId: Int = 0
    private var dialogTag: String? = null
    private var onPositiveListener: OnPositive? = null

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        if (savedInstanceState != null) {
            titleText = savedInstanceState.getString(SAVED_TITLE)
            titleId = savedInstanceState.getInt(SAVED_TITLE_ID)
            messageText = savedInstanceState.getString(SAVED_MESSAGE)
            messageId = savedInstanceState.getInt(SAVED_MESSAGE_ID)
            positiveTextId = savedInstanceState.getInt(SAVED_POSITIVE_TEXT_ID)
            negativeTextId = savedInstanceState.getInt(SAVED_NEGATIVE_TEXT_ID)
            filledText = savedInstanceState.getString(SAVED_FILLED_TEXT)
            inputType = savedInstanceState.getInt(SAVED_INPUT_TYPE)
            inputHint = savedInstanceState.getString(SAVED_INPUT_HINT)
            inputHintId = savedInstanceState.getInt(SAVED_INPUT_HINT_ID)
            dialogTag = savedInstanceState.getString(SAVED_TAG)
        }

        (parentFragment as? OnPositive)?.let { onPositiveListener = it }

        val builder = MaterialAlertDialogBuilder(hostContext, R.style.RoundedCornersDialog)
        val inflater = (hostContext as FragmentActivity).layoutInflater
        val view = inflater.inflate(R.layout.dialog_input, null)
        editText = view.findViewById(R.id.dialog_input)
        builder.setView(view)

        if (titleText != null) {
            builder.setTitle(titleText)
        } else if (titleId > 1) {
            builder.setTitle(titleId)
        }
        if (messageText != null) {
            builder.setMessage(messageText)
        } else if (messageId > 1) {
            builder.setMessage(messageId)
        }
        if (positiveTextId > 1) {
            builder.setPositiveButton(positiveTextId) { _, _ ->
                val input = editText.text?.toString() ?: ""
                onPositiveListener?.onPositive(dialogTag, input)
            }
        }
        if (negativeTextId > 1) {
            builder.setNegativeButton(negativeTextId) { _, _ -> }
        }
        filledText?.let {
            editText.setText(it, TextView.BufferType.EDITABLE)
            editText.setSelection(editText.text?.length ?: 0)
        }
        var isPasswordField = false
        if (inputType > 0) {
            editText.inputType = inputType
            val inputClass = inputType and android.text.InputType.TYPE_MASK_CLASS
            val variation = inputType and android.text.InputType.TYPE_MASK_VARIATION
            isPasswordField = (inputClass == android.text.InputType.TYPE_CLASS_TEXT && (
                variation == android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD ||
                    variation == android.text.InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD ||
                    variation == android.text.InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
                )) || (inputClass == android.text.InputType.TYPE_CLASS_NUMBER &&
                variation == android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD)
            if (isPasswordField) {
                ca.pkay.rcloneexplorer.security.SecurityUtils.hardenPasswordEditText(editText)
            }
        }

        val textContainer = view.findViewById<TextInputLayout>(R.id.dialog_input_layout)
        if (inputHint != null) {
            textContainer.hint = inputHint
        } else if (inputHintId > 1) {
            textContainer.setHint(inputHintId)
        }

        val createdDialog = builder.create()
        if (isPasswordField) {
            createdDialog.setOnShowListener {
                if (ca.pkay.rcloneexplorer.security.VaultManager.isFlagSecureEnabled(hostContext)) {
                    createdDialog.window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
                }
                ca.pkay.rcloneexplorer.security.SecurityUtils.applyOverlayProtection(createdDialog.window, editText)
            }
            createdDialog.setOnDismissListener {
                editText.text?.clear()
            }
        }
        return createdDialog
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(SAVED_TITLE, titleText)
        outState.putInt(SAVED_TITLE_ID, titleId)
        outState.putString(SAVED_MESSAGE, messageText)
        outState.putInt(SAVED_MESSAGE_ID, messageId)
        outState.putInt(SAVED_POSITIVE_TEXT_ID, positiveTextId)
        outState.putInt(SAVED_NEGATIVE_TEXT_ID, negativeTextId)
        val inputClass = inputType and android.text.InputType.TYPE_MASK_CLASS
        val variation = inputType and android.text.InputType.TYPE_MASK_VARIATION
        val isPassword = (inputClass == android.text.InputType.TYPE_CLASS_TEXT && (
            variation == android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD ||
                variation == android.text.InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD ||
                variation == android.text.InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
            )) || (inputClass == android.text.InputType.TYPE_CLASS_NUMBER &&
            variation == android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD)
        if (!isPassword) {
            outState.putString(SAVED_FILLED_TEXT, filledText)
        }
        outState.putInt(SAVED_INPUT_TYPE, inputType)
        outState.putString(SAVED_INPUT_HINT, inputHint)
        outState.putInt(SAVED_INPUT_HINT_ID, inputHintId)
        outState.putString(SAVED_TAG, dialogTag)
    }

    override fun onAttach(context: Context) {
        super.onAttach(context)
        hostContext = context
        if (context is OnPositive) {
            onPositiveListener = context
        }
    }

    fun setFilledText(text: String?): InputDialog {
        filledText = text
        return this
    }

    fun setInputType(type: Int): InputDialog {
        inputType = type
        return this
    }

    fun setTitle(title: String?): InputDialog {
        titleText = title
        return this
    }

    fun setTitle(id: Int): InputDialog {
        titleId = id
        return this
    }

    fun setMessage(message: String?): InputDialog {
        messageText = message
        return this
    }

    fun setMessage(id: Int): InputDialog {
        messageId = id
        return this
    }

    fun setHint(hint: String?): InputDialog {
        inputHint = hint
        return this
    }

    fun setHint(hint: Int): InputDialog {
        inputHintId = hint
        return this
    }

    fun setPositiveButton(id: Int): InputDialog {
        positiveTextId = id
        return this
    }

    fun setNegativeButton(id: Int): InputDialog {
        negativeTextId = id
        return this
    }

    fun setTag(tag: String?): InputDialog {
        dialogTag = tag
        return this
    }

    companion object {
        private const val SAVED_TITLE = "ca.pkay.rcexplorer.InputDialog.TITLE"
        private const val SAVED_TITLE_ID = "ca.pkay.rcexplorer.InputDialog.TITLE_ID"
        private const val SAVED_MESSAGE = "ca.pkay.rcexplorer.InputDialog.MESSAGE"
        private const val SAVED_MESSAGE_ID = "ca.pkay.rcexplorer.InputDialog.MESSAGE_ID"
        private const val SAVED_POSITIVE_TEXT_ID = "ca.pkay.rcexplorer.InputDialog.POSITIVE_TEXT_ID"
        private const val SAVED_NEGATIVE_TEXT_ID = "ca.pkay.rcexplorer.InputDialog.NEGATIVE_TEXT_ID"
        private const val SAVED_FILLED_TEXT = "ca.pkay.rcexplorer.InputDialog.FILLED_TEXT"
        private const val SAVED_INPUT_TYPE = "ca.pkay.rcexplorer.InputDialog.INPUT_TYPE"
        private const val SAVED_INPUT_HINT = "ca.pkay.rcexplorer.InputDialog.INPUT_HINT"
        private const val SAVED_INPUT_HINT_ID = "ca.pkay.rcexplorer.InputDialog.INPUT_HINT_ID"
        private const val SAVED_TAG = "ca.pkay.rcexplorer.InputDialog.TAG"
    }
}
