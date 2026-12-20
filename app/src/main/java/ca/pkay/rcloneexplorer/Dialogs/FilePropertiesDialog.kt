package ca.pkay.rcloneexplorer.Dialogs

import android.app.Dialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.DialogInterface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.FragmentActivity
import ca.pkay.rcloneexplorer.Items.FileItem
import ca.pkay.rcloneexplorer.Items.RemoteItem
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Rclone
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import es.dmoral.toasty.Toasty
import java.util.concurrent.Executors
import java.util.concurrent.Future

class FilePropertiesDialog : DialogFragment() {
    private var fileItem: FileItem? = null
    private var remote: RemoteItem? = null
    private var rootView: View? = null
    private var rclone: Rclone? = null
    private var md5Future: Future<*>? = null
    private var sha1Future: Future<*>? = null
    private var md5String: String? = null
    private var sha1String: String? = null
    private var showHash: Boolean = true
    private lateinit var hostContext: Context
    private val mainHandler = Handler(Looper.getMainLooper())

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        if (savedInstanceState != null) {
            @Suppress("DEPRECATION")
            fileItem = savedInstanceState.getParcelable(SAVED_FILEITEM)
            @Suppress("DEPRECATION")
            remote = savedInstanceState.getParcelable(SAVED_REMOTE)
            md5String = savedInstanceState.getString(SAVED_MD5)
            sha1String = savedInstanceState.getString(SAVED_SHA1)
            showHash = savedInstanceState.getBoolean(SAVED_SHOW_HASH, true)
        }

        val item = fileItem ?: return MaterialAlertDialogBuilder(hostContext, R.style.RoundedCornersDialog)
            .setPositiveButton(R.string.ok, null)
            .create()

        rclone = Rclone(hostContext)
        val builder = MaterialAlertDialogBuilder(hostContext, R.style.RoundedCornersDialog)
        val inflater = (hostContext as FragmentActivity).layoutInflater
        val v = inflater.inflate(R.layout.dialog_file_properties, null)
        rootView = v

        v.findViewById<TextView>(R.id.filename).text = item.name

        val itemRemote = item.remote
        if (itemRemote != null && !itemRemote.isDirectoryModifiedTimeSupported && item.isDir) {
            v.findViewById<View>(R.id.file_modtime_label).visibility = View.GONE
            v.findViewById<View>(R.id.file_modtime).visibility = View.GONE
        } else {
            v.findViewById<View>(R.id.file_modtime_label).visibility = View.VISIBLE
            v.findViewById<View>(R.id.file_modtime).visibility = View.VISIBLE
            v.findViewById<TextView>(R.id.file_modtime).text = item.formattedModTime
        }

        if (item.isDir) {
            v.findViewById<View>(R.id.file_size).visibility = View.GONE
            v.findViewById<View>(R.id.file_size_label).visibility = View.GONE
        } else {
            v.findViewById<View>(R.id.file_size).visibility = View.VISIBLE
            v.findViewById<View>(R.id.file_size_label).visibility = View.VISIBLE
            v.findViewById<TextView>(R.id.file_size).text = item.humanReadableSize
        }

        val md5Container = v.findViewById<View>(R.id.file_md5_container)
        val sha1Container = v.findViewById<View>(R.id.file_sha1_container)
        val hashSeparator = v.findViewById<View>(R.id.hash_separator)
        if (showHash && !item.isDir) {
            md5Container.visibility = View.VISIBLE
            sha1Container.visibility = View.VISIBLE
            hashSeparator.visibility = View.VISIBLE

            md5Container.setOnClickListener { calculateMD5() }
            sha1Container.setOnClickListener { calculateSHA1() }

            md5String?.let { v.findViewById<TextView>(R.id.file_md5).text = it }
            sha1String?.let { v.findViewById<TextView>(R.id.file_sha1).text = it }
        } else {
            md5Container.visibility = View.GONE
            sha1Container.visibility = View.GONE
            hashSeparator.visibility = View.GONE
        }

        builder.setView(v).setPositiveButton(R.string.ok, null)
        return builder.create()
    }

    override fun onAttach(context: Context) {
        super.onAttach(context)
        hostContext = context
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putParcelable(SAVED_FILEITEM, fileItem)
        outState.putParcelable(SAVED_REMOTE, remote)
        outState.putBoolean(SAVED_SHOW_HASH, showHash)
        md5String?.let { outState.putString(SAVED_MD5, it) }
        sha1String?.let { outState.putString(SAVED_SHA1, it) }
        cancelTasks()
    }

    fun setFile(fileItem: FileItem?): FilePropertiesDialog {
        this.fileItem = fileItem
        return this
    }

    fun setRemote(remote: RemoteItem?): FilePropertiesDialog {
        this.remote = remote
        return this
    }

    fun withHashCalculations(showHash: Boolean): FilePropertiesDialog {
        this.showHash = showHash
        return this
    }

    private fun calculateMD5() {
        val v = rootView ?: return
        val existing = md5String
        if (!existing.isNullOrEmpty()) {
            copyHash(v.findViewById(R.id.file_md5), existing)
            return
        }
        val rc = rclone ?: return
        val rm = remote ?: return
        val item = fileItem ?: return
        md5Future?.cancel(true)
        v.findViewById<TextView>(R.id.file_md5).setText(R.string.calculating)
        md5Future = executor.submit {
            val md5 = rc.calculateMD5(rm, item) ?: ""
            mainHandler.post {
                if (!isAdded || context == null || rootView == null) return@post
                rootView?.findViewById<TextView>(R.id.file_md5)?.text = md5
                md5String = if (md5 != getString(R.string.hash_error) && md5 != getString(R.string.hash_unsupported)) {
                    md5
                } else {
                    null
                }
            }
        }
    }

    private fun calculateSHA1() {
        val v = rootView ?: return
        val existing = sha1String
        if (!existing.isNullOrEmpty()) {
            copyHash(v.findViewById(R.id.file_sha1), existing)
            return
        }
        val rc = rclone ?: return
        val rm = remote ?: return
        val item = fileItem ?: return
        sha1Future?.cancel(true)
        v.findViewById<TextView>(R.id.file_sha1).setText(R.string.calculating)
        sha1Future = executor.submit {
            val sha1 = rc.calculateSHA1(rm, item) ?: ""
            mainHandler.post {
                if (!isAdded || context == null || rootView == null) return@post
                rootView?.findViewById<TextView>(R.id.file_sha1)?.text = sha1
                sha1String = if (sha1 != getString(R.string.hash_error) && sha1 != getString(R.string.hash_unsupported)) {
                    sha1
                } else {
                    null
                }
            }
        }
    }

    private fun copyHash(textView: TextView, hash: String) {
        textView.setTextIsSelectable(true)
        val clipboardManager = hostContext.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        clipboardManager.setPrimaryClip(ClipData.newPlainText("Copied hash", hash))
        Toasty.info(hostContext, getString(R.string.hash_copied_confirmation), Toast.LENGTH_SHORT, true).show()
    }

    private fun cancelTasks() {
        md5Future?.cancel(true)
        sha1Future?.cancel(true)
    }

    override fun onDismiss(dialog: DialogInterface) {
        super.onDismiss(dialog)
        cancelTasks()
    }

    companion object {
        private const val SAVED_FILEITEM = "ca.pkay.rcexplorer.FilePropertiesDialog.FILE_ITEM"
        private const val SAVED_REMOTE = "ca.pkay.rcexplorer.FilePropertiesDialog.REMOTE"
        private const val SAVED_MD5 = "ca.pkay.rcexplorer.FilePropertiesDialog.MD5"
        private const val SAVED_SHA1 = "ca.pkay.rcexplorer.FilePropertiesDialog.SHA1"
        private const val SAVED_SHOW_HASH = "ca.pkay.rcexplorer.FilePropertiesDialog.SHOW_HASH"
        private val executor = Executors.newCachedThreadPool()
    }
}
