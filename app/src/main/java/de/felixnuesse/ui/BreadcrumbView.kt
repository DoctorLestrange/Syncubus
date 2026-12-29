package de.felixnuesse.ui

import android.content.Context
import android.content.res.Resources.NotFoundException
import android.util.AttributeSet
import android.view.LayoutInflater
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import ca.pkay.rcloneexplorer.databinding.CustomuiBreadcrumbviewBinding

class BreadcrumbView : HorizontalScrollView {


    private lateinit var crumbHolder: LinearLayout
    private var crumbStack = java.util.ArrayDeque(listOf<CrumbView>())
    private var onClickListener: OnClickListener? = null

    private var binding = CustomuiBreadcrumbviewBinding.inflate(LayoutInflater.from(context), this, true)

    private lateinit var mContext: Context

    interface OnClickListener {
        fun onBreadCrumbClicked(path: String?)
    }


    constructor(context: Context, attrs: AttributeSet, defStyle: Int) : super(context, attrs, defStyle)  {
        init(context)
    }
    constructor(context: Context, attrs: AttributeSet) : super(context, attrs)  {
        init(context)
    }
    constructor(context: Context) : super(context)  {
        init(context)
    }

    private fun init(context: Context) {
        mContext = context
        crumbHolder = binding.crumbHolder
        crumbHolder.removeAllViews()
    }

    fun setOnClickListener(listener: OnClickListener?) {
        onClickListener = listener
    }

    fun buildBreadCrumbsFromPath(path: String) {
        if (path.isEmpty()) return
        val trimmed = path.trimEnd('/')
        if (trimmed.isEmpty()) {
            addCrumb("/", "/")
            return
        }
        val existingRootPath = crumbStack.firstOrNull()?.getPath()
        var index = if (trimmed.startsWith("//")) 2 else if (trimmed.startsWith("/")) 1 else 0
        while (index < trimmed.length) {
            val slash = trimmed.indexOf("/", index)
            if (slash < 0) break
            val fullPath = trimmed.substring(0, slash)
            if (fullPath != existingRootPath) {
                val prevSlash = fullPath.lastIndexOf("/")
                val displayPath = if (prevSlash >= 0) fullPath.substring(prevSlash + 1) else fullPath
                if (displayPath.isNotEmpty()) {
                    addCrumb(displayPath, fullPath)
                }
            }
            index = slash + 1
        }
        if (trimmed != existingRootPath) {
            val lastSlash = trimmed.lastIndexOf("/")
            val displayName = if (lastSlash >= 0) trimmed.substring(lastSlash + 1) else trimmed
            if (displayName.isNotEmpty()) {
                addCrumb(displayName, trimmed)
            }
        }
    }

    fun clearCrumbs() {
        crumbHolder.removeAllViews()
        crumbStack.clear()
    }

    fun addCrumb(crumbTitle: String, path: String) {
        val crumb = CrumbView(context)
        crumb.bind(
            title = crumbTitle,
            path = path,
            isActive = true,
            showArrow = false,
            showHome = crumbStack.isEmpty()
        )

        crumb.setOnClickListener {
            onClickListener?.onBreadCrumbClicked(path)
            removeCrumbsUpTo(path)
        }


        if (crumbStack.size >= 1) {
            val previousCrumb = crumbStack.last()
            previousCrumb.setActive(false)
            previousCrumb.showArrow(true)

        }

        crumbStack.add(crumb)
        crumbHolder.addView(crumb)
        crumbHolder.post { smoothScrollTo(crumb.left - 50, 0) }
    }

    fun removeCrumbsUpTo(path: String) {
        if (crumbStack.isEmpty()) return
        if (crumbStack.none { it.getPath() == path }) return
        try {
            var currentTop = crumbStack.lastOrNull()
            while (currentTop != null) {
                if (currentTop.getPath() == path) {
                    setLastCrumbSelected()
                    return
                }
                crumbHolder.removeView(currentTop)
                crumbStack.removeLastOccurrence(currentTop)
                currentTop = crumbStack.lastOrNull()
            }
        } catch (e: NotFoundException) {
            setLastCrumbSelected()
        }
    }

    fun removeLastCrumb() {
        if(crumbStack.size >= 1) {
            val crumb = crumbStack.removeLast()
            crumbHolder.removeView(crumb)
        }
        setLastCrumbSelected()
    }

    private fun setLastCrumbSelected() {
        if(crumbStack.size >= 1) {
            crumbStack.last().setActive(true)
            crumbStack.last().showArrow(false)

        }
    }
}