package ca.pkay.rcloneexplorer.Settings

import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.WindowManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.preference.ListPreference
import androidx.preference.Preference
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.SwitchPreference
import ca.pkay.rcloneexplorer.Activities.VaultUnlockActivity
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.security.VaultCrypto
import ca.pkay.rcloneexplorer.security.VaultManager
import es.dmoral.toasty.Toasty
import java.util.concurrent.Executors

class SecurityPreferencesFragment : PreferenceFragmentCompat() {

    private val executor = Executors.newSingleThreadExecutor()
    @Volatile
    private var isOperationInProgress = false

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        setPreferencesFromResource(R.xml.settings_security_preferences, rootKey)
        requireActivity().title = getString(R.string.security_settings_header)

        findPreference<Preference>("pref_vault_toggle")?.setOnPreferenceClickListener {
            if (VaultManager.isVaultEnabled(requireContext())) {
                showDisableVaultDialog()
            } else {
                showEnableVaultDialog()
            }
            true
        }

        findPreference<Preference>("pref_vault_change_password")?.setOnPreferenceClickListener {
            showChangePasswordDialog()
            true
        }

        findPreference<Preference>("pref_vault_lock_now")?.setOnPreferenceClickListener {
            val ctx = requireContext()
            VaultManager.lock(ctx)
            startActivity(Intent(ctx, VaultUnlockActivity::class.java))
            true
        }

        findPreference<SwitchPreference>(VaultManager.PREF_FLAG_SECURE)?.setOnPreferenceChangeListener { _, newValue ->
            val enabled = newValue as? Boolean ?: false
            val window = activity?.window
            if (enabled || VaultManager.isLocked(requireContext())) {
                window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            } else {
                window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            }
            true
        }

        updatePreferenceStates()
    }

    override fun onResume() {
        super.onResume()
        updatePreferenceStates()
    }

    private fun updatePreferenceStates() {
        val enabled = VaultManager.isVaultEnabled(requireContext())
        findPreference<Preference>("pref_vault_toggle")?.apply {
            title = getString(if (enabled) R.string.vault_disable_title else R.string.vault_enable_title)
            summary = getString(if (enabled) R.string.vault_enabled_summary else R.string.vault_enable_summary)
        }
        findPreference<Preference>("pref_vault_change_password")?.isVisible = enabled
        findPreference<Preference>("pref_vault_lock_now")?.isVisible = enabled
        findPreference<ListPreference>(VaultManager.PREF_AUTOLOCK_TIMEOUT_MS)?.isVisible = enabled
    }

    private fun showEnableVaultDialog() {
        val ctx = requireContext()
        val container = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (20 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad / 2, pad, 0)
        }
        val warning = TextView(ctx).apply {
            text = getString(R.string.vault_setup_warning)
            textSize = 13f
            setPadding(0, 0, 0, (12 * resources.displayMetrics.density).toInt())
        }
        val passInput = EditText(ctx).apply {
            hint = getString(R.string.vault_password_hint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        val strengthLabel = TextView(ctx).apply {
            textSize = 12f
            setPadding(0, 4, 0, (8 * resources.displayMetrics.density).toInt())
        }
        val confirmInput = EditText(ctx).apply {
            hint = getString(R.string.vault_password_confirm_hint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        passInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun afterTextChanged(s: Editable?) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                val chars = s?.toString()?.toCharArray() ?: CharArray(0)
                val score = VaultCrypto.estimatePasswordStrength(chars)
                VaultCrypto.zero(chars)
                strengthLabel.setText(
                    when (score) {
                        3 -> R.string.vault_strength_excellent
                        2 -> R.string.vault_strength_strong
                        1 -> R.string.vault_strength_fair
                        else -> R.string.vault_strength_weak
                    }
                )
            }
        })
        container.addView(warning)
        container.addView(passInput)
        container.addView(strengthLabel)
        container.addView(confirmInput)

        AlertDialog.Builder(ctx)
            .setTitle(R.string.vault_enable_title)
            .setView(container)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.ok) { _, _ ->
                val p1 = extractAndClear(passInput)
                val p2 = extractAndClear(confirmInput)
                when {
                    p1.size < 8 -> {
                        VaultCrypto.zero(p1)
                        VaultCrypto.zero(p2)
                        Toasty.error(ctx, getString(R.string.vault_password_too_short), Toast.LENGTH_SHORT, true).show()
                    }
                    !p1.contentEquals(p2) -> {
                        VaultCrypto.zero(p1)
                        VaultCrypto.zero(p2)
                        Toasty.error(ctx, getString(R.string.vault_password_mismatch), Toast.LENGTH_SHORT, true).show()
                    }
                    else -> {
                        VaultCrypto.zero(p2)
                        if (isOperationInProgress) {
                            VaultCrypto.zero(p1)
                            return@setPositiveButton
                        }
                        isOperationInProgress = true
                        val appCtx = ctx.applicationContext
                        executor.execute {
                            val ok = try {
                                VaultManager.setupVault(appCtx, p1)
                                true
                            } catch (e: OutOfMemoryError) {
                                false
                            } catch (e: Exception) {
                                false
                            } finally {
                                VaultCrypto.zero(p1)
                                isOperationInProgress = false
                            }
                            activity?.runOnUiThread {
                                if (!isAdded) return@runOnUiThread
                                if (ok) {
                                    Toasty.success(requireContext(), getString(R.string.vault_setup_success), Toast.LENGTH_SHORT, true).show()
                                    updatePreferenceStates()
                                } else {
                                    Toasty.error(requireContext(), getString(R.string.error_unlocking_config), Toast.LENGTH_LONG, true).show()
                                }
                            }
                        }
                    }
                }
            }
            .show()
    }

    private fun showChangePasswordDialog() {
        val ctx = requireContext()
        val container = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (20 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad / 2, pad, 0)
        }
        val currentInput = EditText(ctx).apply {
            hint = getString(R.string.vault_password_current_hint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        val newInput = EditText(ctx).apply {
            hint = getString(R.string.vault_password_new_hint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        val confirmInput = EditText(ctx).apply {
            hint = getString(R.string.vault_password_confirm_hint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        container.addView(currentInput)
        container.addView(newInput)
        container.addView(confirmInput)

        AlertDialog.Builder(ctx)
            .setTitle(R.string.vault_change_password_title)
            .setView(container)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.ok) { _, _ ->
                val cur = extractAndClear(currentInput)
                val p1 = extractAndClear(newInput)
                val p2 = extractAndClear(confirmInput)
                when {
                    p1.size < 8 -> {
                        VaultCrypto.zero(cur); VaultCrypto.zero(p1); VaultCrypto.zero(p2)
                        Toasty.error(ctx, getString(R.string.vault_password_too_short), Toast.LENGTH_SHORT, true).show()
                    }
                    !p1.contentEquals(p2) -> {
                        VaultCrypto.zero(cur); VaultCrypto.zero(p1); VaultCrypto.zero(p2)
                        Toasty.error(ctx, getString(R.string.vault_password_mismatch), Toast.LENGTH_SHORT, true).show()
                    }
                    else -> {
                        VaultCrypto.zero(p2)
                        if (isOperationInProgress) {
                            VaultCrypto.zero(cur)
                            VaultCrypto.zero(p1)
                            return@setPositiveButton
                        }
                        val waitSec = VaultManager.getRemainingBackoffSeconds()
                        if (waitSec > 0) {
                            VaultCrypto.zero(cur)
                            VaultCrypto.zero(p1)
                            Toasty.error(ctx, getString(R.string.vault_backoff_wait, waitSec), Toast.LENGTH_SHORT, true).show()
                            return@setPositiveButton
                        }
                        isOperationInProgress = true
                        val appCtx = ctx.applicationContext
                        executor.execute {
                            val ok = try {
                                VaultManager.changePassword(appCtx, cur, p1)
                            } catch (e: OutOfMemoryError) {
                                false
                            } finally {
                                VaultCrypto.zero(cur)
                                VaultCrypto.zero(p1)
                                isOperationInProgress = false
                            }
                            activity?.runOnUiThread {
                                if (!isAdded) return@runOnUiThread
                                if (ok) {
                                    Toasty.success(requireContext(), getString(R.string.vault_change_success), Toast.LENGTH_SHORT, true).show()
                                } else {
                                    val backoff = VaultManager.getRemainingBackoffSeconds()
                                    val msg = if (backoff > 1) {
                                        getString(R.string.vault_backoff_wait, backoff)
                                    } else {
                                        getString(R.string.vault_wrong_password)
                                    }
                                    Toasty.error(requireContext(), msg, Toast.LENGTH_SHORT, true).show()
                                }
                            }
                        }
                    }
                }
            }
            .show()
    }

    private fun showDisableVaultDialog() {
        val ctx = requireContext()
        val container = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (20 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad / 2, pad, 0)
        }
        val currentInput = EditText(ctx).apply {
            hint = getString(R.string.vault_password_current_hint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        container.addView(currentInput)

        AlertDialog.Builder(ctx)
            .setTitle(R.string.vault_disable_title)
            .setMessage(R.string.vault_disable_summary)
            .setView(container)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.ok) { _, _ ->
                val cur = extractAndClear(currentInput)
                if (isOperationInProgress) {
                    VaultCrypto.zero(cur)
                    return@setPositiveButton
                }
                val waitSec = VaultManager.getRemainingBackoffSeconds()
                if (waitSec > 0) {
                    VaultCrypto.zero(cur)
                    Toasty.error(ctx, getString(R.string.vault_backoff_wait, waitSec), Toast.LENGTH_SHORT, true).show()
                    return@setPositiveButton
                }
                isOperationInProgress = true
                val appCtx = ctx.applicationContext
                executor.execute {
                    val ok = try {
                        VaultManager.disableVault(appCtx, cur)
                    } catch (e: OutOfMemoryError) {
                        false
                    } finally {
                        VaultCrypto.zero(cur)
                        isOperationInProgress = false
                    }
                    activity?.runOnUiThread {
                        if (!isAdded) return@runOnUiThread
                        if (ok) {
                            Toasty.success(requireContext(), getString(R.string.vault_disable_success), Toast.LENGTH_SHORT, true).show()
                            updatePreferenceStates()
                        } else {
                            val backoff = VaultManager.getRemainingBackoffSeconds()
                            val msg = if (backoff > 1) {
                                getString(R.string.vault_backoff_wait, backoff)
                            } else {
                                getString(R.string.vault_wrong_password)
                            }
                            Toasty.error(requireContext(), msg, Toast.LENGTH_SHORT, true).show()
                        }
                    }
                }
            }
            .show()
    }

    private fun extractAndClear(editText: EditText): CharArray {
        val editable = editText.text ?: return CharArray(0)
        val chars = CharArray(editable.length)
        editable.getChars(0, editable.length, chars, 0)
        editable.clear()
        return chars
    }

    override fun onDestroy() {
        executor.shutdownNow()
        super.onDestroy()
    }
}
