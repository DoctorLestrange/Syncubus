package ca.pkay.rcloneexplorer.Fragments

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.Fragment
import ca.pkay.rcloneexplorer.Activities.MainActivity
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.databinding.FragmentPermissionsBinding
import ca.pkay.rcloneexplorer.util.PermissionManager


class PermissionFragment : Fragment() {

    private var _binding: FragmentPermissionsBinding? = null
    private val binding get() = _binding!!
    private lateinit var mPermissionManager: PermissionManager

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentPermissionsBinding.inflate(inflater, container, false)
        mPermissionManager = PermissionManager(requireContext())
        return binding.root
    }


    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        updateVisibilities()
        binding.buttonAlarms.setOnClickListener {
            mPermissionManager.requestAlarms()
        }
        binding.buttonStorage.setOnClickListener {
            mPermissionManager.requestStorage(this.requireActivity())
        }
        binding.buttonNotifications.setOnClickListener {
            ca.pkay.rcloneexplorer.util.ActivityHelper.tryStartActivity(
                requireContext(),
                PermissionManager.getNotificationSettingsIntent(requireContext())
            )
        }
        binding.buttonBatteryOptimizations.setOnClickListener {
            mPermissionManager.requestBatteryOptimizationException()
        }
    }

    override fun onResume() {
        super.onResume()
        activity?.setTitle(R.string.permissionFragment)
        updateVisibilities()
    }

    override fun onDestroyView() {
        _binding = null
        super.onDestroyView()
    }

    fun updateVisibilities() {
        binding.cardStorage.visibility = if (mPermissionManager.grantedStorage()) View.GONE else View.VISIBLE
        binding.cardAlarms.visibility = if (mPermissionManager.grantedAlarms()) View.GONE else View.VISIBLE
        binding.cardNotifications.visibility = if (mPermissionManager.grantedNotifications()) View.GONE else View.VISIBLE
        binding.cardBatteryOptimizations.visibility = if (mPermissionManager.grantedBatteryOptimizationExemption()) View.GONE else View.VISIBLE

        if (mPermissionManager.grantedStorage() &&
            mPermissionManager.grantedNotifications() &&
            mPermissionManager.grantedBatteryOptimizationExemption() &&
            mPermissionManager.grantedAlarms()
        ) {
            (requireActivity() as MainActivity).startRemotesFragment()
        }
    }

    companion object {
        fun newInstance(): PermissionFragment {
            return PermissionFragment()
        }
    }
}