package io.github.x0b.safdav.provider

import android.database.Cursor
import android.database.MatrixCursor
import android.provider.DocumentsContract
import android.provider.DocumentsProvider
import androidx.annotation.AnyRes
import androidx.annotation.IntDef
import androidx.annotation.StringRes

abstract class SingleRootProvider(
    private val rootId: String,
    private val rootDocId: String
) : DocumentsProvider() {

    protected fun buildRoot(
        @AnyRes icon: Int,
        @StringRes title: Int,
        summary: String?,
        @RootFlags flags: Int
    ): Cursor {
        val result = MatrixCursor(DEFAULT_ROOT_PROJECTION)
        val row = result.newRow()
        row.add(DocumentsContract.Root.COLUMN_ROOT_ID, rootId)
        row.add(DocumentsContract.Root.COLUMN_ICON, icon)
        row.add(DocumentsContract.Root.COLUMN_TITLE, context?.getString(title))
        row.add(DocumentsContract.Root.COLUMN_FLAGS, flags)
        row.add(DocumentsContract.Root.COLUMN_DOCUMENT_ID, rootDocId)
        row.add(DocumentsContract.Root.COLUMN_SUMMARY, summary)
        return result
    }

    fun createSingleRow(columnNames: Array<String>?, vararg values: Any?): Cursor {
        val cols = columnNames ?: DEFAULT_DOCUMENT_PROJECTION
        require(cols.size == values.size) {
            "Document row value length must match column name length"
        }
        val result = MatrixCursor(cols)
        result.addRow(values)
        return result
    }

    override fun onCreate(): Boolean = true

    @IntDef(
        flag = true,
        value = [
            DocumentsContract.Root.FLAG_LOCAL_ONLY,
            DocumentsContract.Root.FLAG_SUPPORTS_SEARCH,
            DocumentsContract.Root.FLAG_SUPPORTS_CREATE,
            DocumentsContract.Root.FLAG_SUPPORTS_IS_CHILD,
            DocumentsContract.Root.FLAG_SUPPORTS_RECENTS
        ]
    )
    @Retention(AnnotationRetention.SOURCE)
    annotation class RootFlags

    companion object {
        @JvmField
        protected val DEFAULT_ROOT_PROJECTION: Array<String> = arrayOf(
            DocumentsContract.Root.COLUMN_ROOT_ID,
            DocumentsContract.Root.COLUMN_ICON,
            DocumentsContract.Root.COLUMN_TITLE,
            DocumentsContract.Root.COLUMN_FLAGS,
            DocumentsContract.Root.COLUMN_DOCUMENT_ID,
            DocumentsContract.Root.COLUMN_SUMMARY
        )

        @JvmField
        protected val DEFAULT_DOCUMENT_PROJECTION: Array<String> = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_FLAGS,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED
        )

        @JvmField
        protected val DEFAULT_REMOTE_PROJECTION: Array<String> = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_FLAGS,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
            DocumentsContract.Document.COLUMN_ICON
        )
    }
}
