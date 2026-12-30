package ca.pkay.rcloneexplorer.ui

import android.app.Activity
import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import ca.pkay.rcloneexplorer.R
import com.google.android.material.bottomsheet.BottomSheetDialog

/**
 * Reusable stock Material 3 modal bottom sheet for primary action menus.
 */
object ActionBottomSheet {

    data class Item(
        @DrawableRes val iconRes: Int,
        @StringRes val titleRes: Int,
        @StringRes val subtitleRes: Int? = null,
        val onClick: () -> Unit
    )

    fun show(
        context: Context,
        @StringRes titleRes: Int? = null,
        items: List<Item>
    ) {
        if (context is Activity && (context.isFinishing || context.isDestroyed)) {
            return
        }
        val dialog = BottomSheetDialog(context, R.style.ThemeOverlay_Syncubus_BottomSheetDialog)
        val inflater = LayoutInflater.from(dialog.context)
        val root = inflater.inflate(R.layout.sheet_actions, null, false)

        if (titleRes != null) {
            root.findViewById<TextView>(R.id.action_sheet_title).apply {
                setText(titleRes)
                visibility = View.VISIBLE
            }
        }

        val container = root.findViewById<LinearLayout>(R.id.action_sheet_items)
        for (item in items) {
            val row = inflater.inflate(R.layout.item_sheet_action, container, false)
            row.findViewById<ImageView>(R.id.sheet_action_icon).setImageResource(item.iconRes)
            row.findViewById<TextView>(R.id.sheet_action_title).setText(item.titleRes)
            val subtitleView = row.findViewById<TextView>(R.id.sheet_action_subtitle)
            if (item.subtitleRes != null) {
                subtitleView.setText(item.subtitleRes)
                subtitleView.visibility = View.VISIBLE
            }
            row.setOnClickListener {
                dialog.dismiss()
                item.onClick()
            }
            container.addView(row)
        }

        dialog.setContentView(root)
        dialog.show()
    }
}
