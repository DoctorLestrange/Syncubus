package ca.pkay.rcloneexplorer.ui

import android.view.Menu
import android.view.MenuItem
import android.view.View
import androidx.annotation.MenuRes
import androidx.appcompat.widget.PopupMenu
import ca.pkay.rcloneexplorer.Activities.MainActivity
import ca.pkay.rcloneexplorer.R

/**
 * Binds the compact inline Settings and overflow menu buttons placed to the right
 * of each top-level tab's topmost header control (Settings on the left, overflow on the right).
 */
object TopRowActions {

    fun bind(
        root: View,
        activity: MainActivity?,
        @MenuRes extraMenuRes: Int? = null,
        onPrepareExtra: ((Menu) -> Unit)? = null,
        onExtraSelected: ((MenuItem) -> Boolean)? = null
    ) {
        val settingsBtn = root.findViewById<View>(R.id.top_row_settings)
        val menuBtn = root.findViewById<View>(R.id.top_row_menu)
        if (activity == null) {
            settingsBtn?.visibility = View.GONE
            menuBtn?.visibility = View.GONE
            return
        }
        settingsBtn?.visibility = View.VISIBLE
        menuBtn?.visibility = View.VISIBLE
        settingsBtn?.setOnClickListener {
            activity.openSettings()
        }
        menuBtn?.setOnClickListener { anchor ->
            val popup = PopupMenu(anchor.context, anchor)
            if (extraMenuRes != null) {
                popup.menuInflater.inflate(extraMenuRes, popup.menu)
                onPrepareExtra?.invoke(popup.menu)
            }
            popup.menuInflater.inflate(R.menu.main_top_menu, popup.menu)
            popup.menu.removeItem(R.id.action_settings)
            popup.setOnMenuItemClickListener { item ->
                if (onExtraSelected != null && onExtraSelected(item)) {
                    true
                } else {
                    activity.handleCommonMenuAction(item.itemId)
                }
            }
            popup.show()
        }
    }
}
