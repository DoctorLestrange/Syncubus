package ca.pkay.rcloneexplorer.Dialogs

import androidx.fragment.app.DialogFragment

object Dialogs {
    /**
     * Dismiss a dialog, but only if it is still attached to a host activity.
     */
    @JvmStatic
    fun dismissSilently(dialog: DialogFragment?) {
        if (dialog != null) {
            if (dialog.isStateSaved) {
                dialog.dismissAllowingStateLoss()
            } else if (dialog.isAdded) {
                dialog.dismiss()
            }
        }
    }
}
