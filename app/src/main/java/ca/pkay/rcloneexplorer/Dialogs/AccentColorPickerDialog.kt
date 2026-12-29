package ca.pkay.rcloneexplorer.Dialogs

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.fragment.app.DialogFragment
import androidx.preference.PreferenceManager
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.util.ThemeEngine
import com.google.android.material.dialog.MaterialAlertDialogBuilder

class AccentColorPickerDialog : DialogFragment() {

    private lateinit var hostContext: Context

    override fun onAttach(context: Context) {
        super.onAttach(context)
        hostContext = context
    }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val prefs = PreferenceManager.getDefaultSharedPreferences(hostContext)
        val currentAccent = ThemeEngine.AccentPalette.fromPref(
            prefs.getString(ThemeEngine.PREF_ACCENT_COLOR, ThemeEngine.AccentPalette.DEFAULT.prefValue)
        )
        val isDark = ThemeEngine.isDarkTheme(hostContext)

        val view = LayoutInflater.from(hostContext).inflate(R.layout.dialog_accent_picker, null)
        val grid = view.findViewById<RecyclerView>(R.id.accent_swatch_grid)
        grid.layoutManager = GridLayoutManager(hostContext, 3)
        grid.adapter = SwatchAdapter(
            palettes = ThemeEngine.AccentPalette.entries,
            selected = currentAccent,
            isDark = isDark
        ) { palette ->
            if (palette != currentAccent) {
                prefs.edit()
                    .putString(ThemeEngine.PREF_ACCENT_COLOR, palette.prefValue)
                    .apply()
            }
            dismiss()
        }

        return MaterialAlertDialogBuilder(hostContext, R.style.RoundedCornersDialog)
            .setTitle(R.string.pref_accent_picker_title)
            .setView(view)
            .setNeutralButton(R.string.pref_accent_reset) { _, _ ->
                if (currentAccent != ThemeEngine.AccentPalette.DEFAULT) {
                    prefs.edit()
                        .putString(ThemeEngine.PREF_ACCENT_COLOR, ThemeEngine.AccentPalette.DEFAULT.prefValue)
                        .apply()
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .create()
    }

    private class SwatchAdapter(
        private val palettes: List<ThemeEngine.AccentPalette>,
        private val selected: ThemeEngine.AccentPalette,
        private val isDark: Boolean,
        private val onPicked: (ThemeEngine.AccentPalette) -> Unit
    ) : RecyclerView.Adapter<SwatchAdapter.ViewHolder>() {

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
            val view = LayoutInflater.from(parent.context)
                .inflate(R.layout.item_accent_swatch, parent, false)
            return ViewHolder(view)
        }

        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            val palette = palettes[position]
            val fillColor = if (isDark) palette.darkPreviewColor else palette.lightPreviewColor
            val isSelected = palette == selected

            val strokeColor = if (isSelected) {
                if (isDark) Color.WHITE else Color.BLACK
            } else {
                ColorUtils.setAlphaComponent(if (isDark) Color.WHITE else Color.BLACK, 45)
            }
            val strokePx = if (isSelected) {
                (2.5f * holder.itemView.resources.displayMetrics.density).toInt()
            } else {
                (1f * holder.itemView.resources.displayMetrics.density).toInt()
            }

            holder.circle.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(fillColor)
                setStroke(strokePx, strokeColor)
            }

            if (isSelected) {
                val lum = ColorUtils.calculateLuminance(fillColor)
                holder.check.setColorFilter(if (lum > 0.45) Color.BLACK else Color.WHITE)
                holder.check.visibility = View.VISIBLE
            } else {
                holder.check.visibility = View.GONE
            }

            holder.label.setText(palette.labelRes)
            holder.itemView.setOnClickListener { onPicked(palette) }
        }

        override fun getItemCount(): Int = palettes.size

        class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
            val circle: View = view.findViewById(R.id.swatch_circle)
            val check: ImageView = view.findViewById(R.id.swatch_check)
            val label: TextView = view.findViewById(R.id.swatch_label)
        }
    }
}
