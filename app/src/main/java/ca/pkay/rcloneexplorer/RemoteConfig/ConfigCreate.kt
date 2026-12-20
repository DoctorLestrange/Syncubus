package ca.pkay.rcloneexplorer.RemoteConfig

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.os.AsyncTask
import android.view.View
import android.widget.Toast
import ca.pkay.rcloneexplorer.Activities.MainActivity
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Rclone
import es.dmoral.toasty.Toasty

@SuppressLint("StaticFieldLeak")
@Suppress("DEPRECATION")
class ConfigCreate internal constructor(
    options: ArrayList<String>,
    formView: View,
    authView: View,
    context: Context,
    rclone: Rclone
) : AsyncTask<Void?, Void?, Boolean>() {
    private val options: ArrayList<String> = ArrayList(options)
    private val mContext: Context = context
    private val mRclone: Rclone = rclone
    private val mFormView: View = formView
    private val mAuthView: View = authView

    override fun onPreExecute() {
        super.onPreExecute()
        mAuthView.visibility = View.VISIBLE
        mFormView.visibility = View.GONE
    }

    override fun doInBackground(vararg params: Void?): Boolean {
        return OauthHelper.createOptionsWithOauth(options, mRclone, mContext)
    }

    override fun onCancelled() {
        super.onCancelled()
        Thread({ OauthHelper.cancelPending() }, "rclone-oauth-cancel").start()
    }

    override fun onPostExecute(success: Boolean) {
        super.onPostExecute(success)
        if (!success) {
            mAuthView.visibility = View.GONE
            mFormView.visibility = View.VISIBLE
            Toasty.error(
                mContext,
                mContext.getString(R.string.error_creating_remote),
                Toast.LENGTH_SHORT,
                true
            ).show()
            return
        }
        ca.pkay.rcloneexplorer.security.VaultManager.syncRcloneConfToVault(mContext)
        Toasty.success(
            mContext,
            mContext.getString(R.string.remote_creation_success),
            Toast.LENGTH_SHORT,
            true
        ).show()
        val intent = Intent(mContext, MainActivity::class.java)
        intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NEW_TASK)
        mContext.startActivity(intent)
    }
}
