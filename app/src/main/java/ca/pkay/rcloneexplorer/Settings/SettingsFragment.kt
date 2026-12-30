package ca.pkay.rcloneexplorer.Settings

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.Fragment
import ca.pkay.rcloneexplorer.Activities.AboutActivity
import ca.pkay.rcloneexplorer.Activities.MainActivity
import ca.pkay.rcloneexplorer.R

class SettingsFragment : Fragment() {
    interface OnSettingCategorySelectedListener {
        fun onSettingCategoryClicked(category: Int)
    }

    private var clickListener: OnSettingCategorySelectedListener? = null

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View? {
        val view = inflater.inflate(R.layout.settings_fragment, container, false)
        setClickListeners(view)
        activity?.title = getString(R.string.settings)
        return view
    }

    override fun onAttach(context: Context) {
        super.onAttach(context)
        if (context is OnSettingCategorySelectedListener) {
            clickListener = context
        } else {
            throw RuntimeException("$context must implement listener")
        }
    }

    private fun setClickListeners(view: View) {
        view.findViewById<View>(R.id.general_settings)
            .setOnClickListener { clickListener?.onSettingCategoryClicked(GENERAL_SETTINGS) }
        view.findViewById<View>(R.id.logging_settings)
            .setOnClickListener { clickListener?.onSettingCategoryClicked(LOGGING_SETTINGS) }
        view.findViewById<View>(R.id.security_settings)
            .setOnClickListener { clickListener?.onSettingCategoryClicked(SECURITY_SETTINGS) }
        view.findViewById<View>(R.id.look_and_feel_settings)
            .setOnClickListener { clickListener?.onSettingCategoryClicked(LOOK_AND_FEEL_SETTINGS) }
        view.findViewById<View>(R.id.notification_settings)
            .setOnClickListener { clickListener?.onSettingCategoryClicked(NOTIFICATION_SETTINGS) }
        view.findViewById<View>(R.id.file_access_settings)
            .setOnClickListener { clickListener?.onSettingCategoryClicked(FILE_ACCESS_SETTINGS) }
        view.findViewById<View>(R.id.importSettings)
            .setOnClickListener { startActivity(getImportIntent()) }
        view.findViewById<View>(R.id.exportSettings)
            .setOnClickListener { startActivity(getExportIntent()) }
        view.findViewById<View>(R.id.about_settings)
            .setOnClickListener { startActivity(Intent(requireContext(), AboutActivity::class.java)) }
    }

    private fun getImportIntent(): Intent =
        Intent(context, MainActivity::class.java).apply {
            action = MainActivity.MAIN_ACTIVITY_START_IMPORT
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            ca.pkay.rcloneexplorer.security.InternalIntentGuard.attach(this)
        }

    private fun getExportIntent(): Intent =
        Intent(context, MainActivity::class.java).apply {
            action = MainActivity.MAIN_ACTIVITY_START_EXPORT
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            ca.pkay.rcloneexplorer.security.InternalIntentGuard.attach(this)
        }

    companion object {
        const val GENERAL_SETTINGS = 1
        const val FILE_ACCESS_SETTINGS = 2
        const val LOOK_AND_FEEL_SETTINGS = 3
        const val LOGGING_SETTINGS = 4
        const val NOTIFICATION_SETTINGS = 5
        const val SECURITY_SETTINGS = 6

        @JvmStatic
        fun newInstance(): SettingsFragment = SettingsFragment()
    }
}
