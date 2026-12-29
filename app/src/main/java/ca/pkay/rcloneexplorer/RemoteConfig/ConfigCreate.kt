package ca.pkay.rcloneexplorer.RemoteConfig

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.AsyncTask
import android.view.View
import android.widget.Toast
import ca.pkay.rcloneexplorer.Activities.MainActivity
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.security.VaultManager
import es.dmoral.toasty.Toasty
import java.lang.ref.WeakReference

@Suppress("DEPRECATION")
class ConfigCreate internal constructor(
    options: ArrayList<String>,
    formView: View,
    authView: View,
    context: Context,
    rclone: Rclone
) : AsyncTask<Void?, Void?, Boolean>() {
    val options: ArrayList<String> = ArrayList(options)
    private val appContext: Context = context.applicationContext
    private val activityRef: WeakReference<Activity> = WeakReference(context as? Activity)
    private val mRclone: Rclone = rclone
    private val mFormViewRef: WeakReference<View> = WeakReference(formView)
    private val mAuthViewRef: WeakReference<View> = WeakReference(authView)
    @Volatile
    private var cancelledByUser = false

    fun cancelByUser() {
        cancelledByUser = true
        cancel(true)
    }

    override fun onPreExecute() {
        super.onPreExecute()
        mAuthViewRef.get()?.visibility = View.VISIBLE
        mFormViewRef.get()?.visibility = View.GONE
    }

    override fun doInBackground(vararg params: Void?): Boolean {
        return OauthHelper.createOptionsWithOauth(options, mRclone, appContext)
    }

    override fun onCancelled() {
        super.onCancelled()
        if (cancelledByUser) {
            Thread({ OauthHelper.cancelPending() }, "rclone-oauth-cancel").start()
        }
    }

    override fun onPostExecute(success: Boolean) {
        super.onPostExecute(success)
        val act = activityRef.get()
        if (act != null && (act.isFinishing || act.isDestroyed)) {
            if (success) {
                VaultManager.syncRcloneConfToVault(appContext)
            }
            return
        }
        if (!success) {
            mAuthViewRef.get()?.visibility = View.GONE
            mFormViewRef.get()?.visibility = View.VISIBLE
            Toasty.error(
                appContext,
                appContext.getString(R.string.error_creating_remote),
                Toast.LENGTH_SHORT,
                true
            ).show()
            return
        }
        VaultManager.syncRcloneConfToVault(appContext)
        Toasty.success(
            appContext,
            appContext.getString(R.string.remote_creation_success),
            Toast.LENGTH_SHORT,
            true
        ).show()
        if (act != null) {
            act.setResult(Activity.RESULT_OK)
            act.finish()
        } else {
            val intent = Intent(appContext, MainActivity::class.java)
            intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NEW_TASK)
            appContext.startActivity(intent)
        }
    }
}
