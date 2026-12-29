package de.felixnuesse.ui

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.util.AttributeSet
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.View
import android.widget.LinearLayout
import androidx.appcompat.widget.TooltipCompat
import androidx.core.content.ContextCompat
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.databinding.CustomuiCrumbviewBinding


class CrumbView : LinearLayout {

    private var binding = CustomuiCrumbviewBinding.inflate(LayoutInflater.from(context), this, true)

    private var mTitle = ""
    private var mPath = ""

    private var mShowArrow = false
    private var mIsActive = true

    private var mTextDefaultColor = binding.title.currentTextColor
    private val inactiveColor: Int by lazy { resolveThemeColor(R.attr.colorPrimary, R.color.textColorHighlight) }
    private val pillBackground: GradientDrawable by lazy { buildPillBackground() }
    private val activePaddingPx: Int by lazy { getPixelFromDp(8) }
    private val inactiveMaxWidthPx: Int by lazy { getPixelFromDp(90) }
    private val activeMaxWidthPx: Int by lazy { getPixelFromDp(99999) }


    constructor(context: Context?, attrs: AttributeSet?, defStyle: Int) : super(context, attrs, defStyle)  {}
    constructor(context: Context?, attrs: AttributeSet?) : super(context, attrs)  {}
    constructor(context: Context) : super(context) {}

    init {
        binding.icon.visibility = View.GONE
        binding.arrow.setColorFilter(mTextDefaultColor)
        binding.icon.setColorFilter(mTextDefaultColor)
    }

    fun bind(
        title: String,
        path: String,
        isActive: Boolean,
        showArrow: Boolean,
        showHome: Boolean
    ) {
        mTitle = title
        mPath = path
        mIsActive = isActive
        mShowArrow = showArrow
        binding.title.text = mTitle
        binding.arrow.visibility = if (showArrow) View.VISIBLE else View.GONE
        binding.icon.visibility = if (showHome) View.VISIBLE else View.GONE
        updateActiveState()
    }

    fun setTitle(title: String) {
        mTitle = title
        binding.title.text = mTitle
        setActive(mIsActive)
    }

    fun setPath(path: String) {
        mPath = path
        setActive(mIsActive)
    }

    fun showArrow(showArrow: Boolean) {
        mShowArrow = showArrow
        if(mShowArrow) {
            binding.arrow.visibility = View.VISIBLE
        } else {
            binding.arrow.visibility = View.GONE
        }
    }

    fun showHome() {
        binding.icon.visibility = View.VISIBLE
        updateActiveState()
    }

    fun setActive(isActive: Boolean) {
        mIsActive = isActive
        updateActiveState()
    }

    fun getPath(): String {
        return mPath
    }


    private fun updateActiveState() {

        var textFieldPadding = 0

        if (mIsActive) {
            binding.root.background = pillBackground
            binding.arrow.setColorFilter(mTextDefaultColor)
            binding.icon.setColorFilter(mTextDefaultColor)
            binding.title.setTextColor(mTextDefaultColor)
            TooltipCompat.setTooltipText(binding.root, mPath)
            binding.title.maxWidth = activeMaxWidthPx // allow it as big as possible
            textFieldPadding = activePaddingPx
        } else {
            binding.root.background = null
            binding.arrow.setColorFilter(inactiveColor)
            binding.icon.setColorFilter(inactiveColor)
            binding.title.setTextColor(inactiveColor)
            TooltipCompat.setTooltipText(binding.root, null)
            binding.title.maxWidth = inactiveMaxWidthPx
        }

        if (binding.icon.visibility == View.VISIBLE) {
            binding.title.setPadding(0, 0, textFieldPadding, 0)
        } else {
            binding.title.setPadding(textFieldPadding, 0, textFieldPadding, 0)
        }

    }

    private fun buildPillBackground(): GradientDrawable {
        val fill = resolveThemeColor(R.attr.colorSurfaceVariant, R.color.cardColor)
        val stroke = resolveThemeColor(R.attr.colorOutline, R.color.dividerColor)
        val radius = resources.getDimension(R.dimen.pillCornerRadius)
        val strokeWidth = (1 * resources.displayMetrics.density).toInt().coerceAtLeast(1)
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radius
            setColor(fill)
            setStroke(strokeWidth, stroke)
        }
    }

    private fun resolveThemeColor(attrRes: Int, fallbackColorRes: Int): Int {
        val tv = TypedValue()
        return if (context.theme.resolveAttribute(attrRes, tv, true)) {
            tv.data
        } else {
            ContextCompat.getColor(context, fallbackColorRes)
        }
    }

    private fun getPixelFromDp(dp: Int ): Int {
        return (dp * resources.displayMetrics.density).toInt()
    }
}