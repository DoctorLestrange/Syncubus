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
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.preference.ListPreference
import androidx.preference.Preference
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.SwitchPreference
import ca.pkay.rcloneexplorer.Activities.VaultUnlockActivity
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.security.BiometricVaultHelper
import ca.pkay.rcloneexplorer.security.VaultCrypto
import ca.pkay.rcloneexplorer.security.VaultManager
import es.dmoral.toasty.Toasty
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class SecurityPreferencesFragment : PreferenceFragmentCompat() {

    companion object {
        private val isOperationInProgress = AtomicBoolean(false)
    }

    private val executor = Executors.newSingleThreadExecutor()
    private lateinit var biometricPrompt: BiometricPrompt
    private var isBiometricPromptShowing = false
    private var bioExternalFlowToken: Long = 0L

    private fun endBioExternalFlow() {
        val token = bioExternalFlowToken
        bioExternalFlowToken = 0L
        if (token > 0L) {
            VaultManager.endExternalFlow(token)
        }
    }

    private fun runVaultOperation(block: () -> Unit): Boolean {
        if (executor.isShutdown || !isOperationInProgress.compareAndSet(false, true)) {
            return false
        }
        return try {
            executor.execute {
                try {
                    block()
                } finally {
                    isOperationInProgress.set(false)
                }
            }
            true
        } catch (_: java.util.concurrent.RejectedExecutionException) {
            isOperationInProgress.set(false)
            false
        }
    }

    private fun applySecureFlagIfNeeded(dialog: AlertDialog, ctx: android.content.Context) {
        if (VaultManager.isFlagSecureEnabled(ctx) || VaultManager.isLocked(ctx)) {
            dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }

    private fun showSecuredDialog(builder: AlertDialog.Builder, ctx: android.content.Context, vararg passwordInputs: EditText) {
        val dialog = builder.create()
        applySecureFlagIfNeeded(dialog, ctx)
        dialog.setOnShowListener {
            ca.pkay.rcloneexplorer.security.SecurityUtils.applyOverlayProtection(
                dialog.window,
                dialog.window?.decorView,
                dialog.getButton(AlertDialog.BUTTON_POSITIVE),
                dialog.getButton(AlertDialog.BUTTON_NEGATIVE)
            )
        }
        if (passwordInputs.isNotEmpty()) {
            dialog.setOnDismissListener {
                passwordInputs.forEach { it.text?.clear() }
            }
        }
        dialog.show()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        biometricPrompt = BiometricPrompt(
            this,
            ContextCompat.getMainExecutor(requireContext()),
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    isBiometricPromptShowing = false
                    endBioExternalFlow()
                    if (!isAdded) {
                        BiometricVaultHelper.cleanupPendingEnrollmentKey()
                        return
                    }
                    val currentCtx = requireContext()
                    val appCtx = currentCtx.applicationContext
                    val authedCipher = result.cryptoObject?.cipher
                    if (authedCipher == null) {
                        BiometricVaultHelper.cleanupPendingEnrollmentKey()
                        Toasty.error(currentCtx, getString(R.string.vault_biometric_enable_failed), Toast.LENGTH_LONG, true).show()
                        updatePreferenceStates()
                        return
                    }
                    val started = runVaultOperation {
                        val saved = VaultManager.enableBiometricUnlock(appCtx, authedCipher)
                        if (!saved) {
                            BiometricVaultHelper.cleanupPendingEnrollmentKey()
                        }
                        activity?.runOnUiThread {
                            if (!isAdded) return@runOnUiThread
                            val uiCtx = requireContext()
                            if (saved) {
                                Toasty.success(uiCtx, getString(R.string.vault_biometric_enabled), Toast.LENGTH_SHORT, true).show()
                            } else {
                                Toasty.error(uiCtx, getString(R.string.vault_biometric_enable_failed), Toast.LENGTH_LONG, true).show()
                            }
                            updatePreferenceStates()
                        }
                    }
                    if (!started) {
                        BiometricVaultHelper.cleanupPendingEnrollmentKey()
                    }
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    isBiometricPromptShowing = false
                    endBioExternalFlow()
                    BiometricVaultHelper.cleanupPendingEnrollmentKey()
                    if (!isAdded) {
                        return
                    }
                    if (errorCode != BiometricPrompt.ERROR_USER_CANCELED
                        && errorCode != BiometricPrompt.ERROR_NEGATIVE_BUTTON
                        && errorCode != BiometricPrompt.ERROR_CANCELED
                    ) {
                        Toasty.error(
                            requireContext(),
                            getString(R.string.vault_biometric_error, errString),
                            Toast.LENGTH_LONG,
                            true
                        ).show()
                    }
                    updatePreferenceStates()
                }

                override fun onAuthenticationFailed() {
                    // Sensor did not recognize biometric; prompt stays open for retry or cancel.
                }
            }
        )
    }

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

        findPreference<SwitchPreference>(VaultManager.PREF_BIOMETRIC_UNLOCK)?.setOnPreferenceChangeListener { _, newValue ->
            val enable = newValue as? Boolean ?: false
            val ctx = requireContext()
            val appCtx = ctx.applicationContext
            if (!enable) {
                if (executor.isShutdown) return@setOnPreferenceChangeListener false
                executor.execute {
                    VaultManager.disableBiometricUnlock(appCtx)
                    activity?.runOnUiThread {
                        if (!isAdded) return@runOnUiThread
                        updatePreferenceStates()
                        Toasty.info(requireContext(), getString(R.string.vault_biometric_disabled), Toast.LENGTH_SHORT, true).show()
                    }
                }
                false
            } else {
                if (!VaultManager.isVaultEnabled(ctx) || !VaultManager.isUnlocked()) {
                    Toasty.warning(ctx, getString(R.string.vault_biometric_unlock_required), Toast.LENGTH_SHORT, true).show()
                    false
                } else {
                    if (executor.isShutdown) return@setOnPreferenceChangeListener false
                    executor.execute {
                        val availability = BiometricVaultHelper.checkAvailability(appCtx)
                        activity?.runOnUiThread {
                            if (!isAdded) return@runOnUiThread
                            when (availability) {
                                BiometricVaultHelper.Availability.AVAILABLE -> startEnableBiometricFlow()
                                BiometricVaultHelper.Availability.NONE_ENROLLED -> {
                                    Toasty.warning(requireContext(), getString(R.string.vault_biometric_summary_none_enrolled), Toast.LENGTH_LONG, true).show()
                                }
                                else -> {
                                    Toasty.error(requireContext(), getString(R.string.vault_biometric_summary_unavailable), Toast.LENGTH_LONG, true).show()
                                }
                            }
                        }
                    }
                    false // Switch flips ON only after biometric confirmation succeeds.
                }
            }
        }

        findPreference<Preference>("pref_vault_lock_now")?.setOnPreferenceClickListener {
            val appCtx = requireContext().applicationContext
            runVaultOperation {
                VaultManager.lock(appCtx)
                activity?.runOnUiThread {
                    if (!isAdded) return@runOnUiThread
                    startActivity(Intent(requireContext(), VaultUnlockActivity::class.java))
                }
            }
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
        val ctx = requireContext()
        val enabled = VaultManager.isVaultEnabled(ctx)
        findPreference<Preference>("pref_vault_toggle")?.apply {
            title = getString(if (enabled) R.string.vault_disable_title else R.string.vault_enable_title)
            summary = getString(if (enabled) R.string.vault_enabled_summary else R.string.vault_enable_summary)
        }
        findPreference<Preference>("pref_vault_change_password")?.isVisible = enabled
        findPreference<Preference>("pref_vault_lock_now")?.isVisible = enabled
        findPreference<ListPreference>(VaultManager.PREF_AUTOLOCK_TIMEOUT_MS)?.isVisible = enabled

        findPreference<SwitchPreference>(VaultManager.PREF_FLAG_SECURE)?.let { pref ->
            pref.isChecked = VaultManager.isFlagSecureEnabled(ctx)
        }
        findPreference<SwitchPreference>(VaultManager.PREF_BIOMETRIC_UNLOCK)?.apply {
            isVisible = enabled
            if (enabled) {
                // Disable until the async check completes so tapping early cannot wipe an active enrollment.
                isEnabled = false
                if (!executor.isShutdown) {
                    val appCtx = ctx.applicationContext
                    try {
                        executor.execute {
                            val active = VaultManager.isBiometricUnlockActive(appCtx)
                            val availability = BiometricVaultHelper.checkAvailability(appCtx)
                            activity?.runOnUiThread {
                                if (!isAdded) return@runOnUiThread
                                findPreference<SwitchPreference>(VaultManager.PREF_BIOMETRIC_UNLOCK)?.let { pref ->
                                    pref.isChecked = active
                                    pref.isEnabled = active || availability == BiometricVaultHelper.Availability.AVAILABLE
                                    pref.summary = getString(
                                        when {
                                            active -> R.string.vault_biometric_summary_on
                                            availability == BiometricVaultHelper.Availability.AVAILABLE -> R.string.vault_biometric_summary_off
                                            availability == BiometricVaultHelper.Availability.NONE_ENROLLED -> R.string.vault_biometric_summary_none_enrolled
                                            else -> R.string.vault_biometric_summary_unavailable
                                        }
                                    )
                                }
                            }
                        }
                    } catch (_: java.util.concurrent.RejectedExecutionException) {
                    }
                }
            }
        }
    }

    private fun startEnableBiometricFlow() {
        if (!isAdded || isBiometricPromptShowing || executor.isShutdown) {
            return
        }
        val appCtx = requireContext().applicationContext
        isBiometricPromptShowing = true
        bioExternalFlowToken = VaultManager.beginExternalFlow()
        try {
            executor.execute {
                if (VaultManager.isBiometricUnlockActive(appCtx)) {
                    isBiometricPromptShowing = false
                    endBioExternalFlow()
                    activity?.runOnUiThread {
                        if (isAdded) updatePreferenceStates()
                    }
                    return@execute
                }
                val cipher = BiometricVaultHelper.createEncryptCipher()
                val hostActivity = activity
                if (hostActivity == null || hostActivity.isFinishing || hostActivity.isDestroyed) {
                    isBiometricPromptShowing = false
                    endBioExternalFlow()
                    if (cipher != null) BiometricVaultHelper.cleanupPendingEnrollmentKey()
                    return@execute
                }
                hostActivity.runOnUiThread {
                    if (!isAdded ||
                        !lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED) ||
                        cipher == null
                    ) {
                        isBiometricPromptShowing = false
                        endBioExternalFlow()
                        BiometricVaultHelper.cleanupPendingEnrollmentKey()
                        if (isAdded && cipher == null) {
                            Toasty.error(requireContext(), getString(R.string.vault_biometric_enable_failed), Toast.LENGTH_LONG, true).show()
                            updatePreferenceStates()
                        }
                        return@runOnUiThread
                    }

                    val promptInfo = BiometricPrompt.PromptInfo.Builder()
                        .setTitle(getString(R.string.vault_biometric_prompt_enable_title))
                        .setSubtitle(getString(R.string.vault_biometric_prompt_enable_subtitle))
                        .setNegativeButtonText(getString(R.string.cancel))
                        .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
                        .build()

                    try {
                        biometricPrompt.authenticate(promptInfo, BiometricPrompt.CryptoObject(cipher))
                    } catch (_: Exception) {
                        isBiometricPromptShowing = false
                        endBioExternalFlow()
                        BiometricVaultHelper.cleanupPendingEnrollmentKey()
                        Toasty.error(appCtx, getString(R.string.vault_biometric_enable_failed), Toast.LENGTH_LONG, true).show()
                        updatePreferenceStates()
                    }
                }
            }
        } catch (_: java.util.concurrent.RejectedExecutionException) {
            isBiometricPromptShowing = false
            endBioExternalFlow()
        }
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
            ca.pkay.rcloneexplorer.security.SecurityUtils.hardenPasswordEditText(this)
        }
        val strengthLabel = TextView(ctx).apply {
            textSize = 12f
            setPadding(0, 4, 0, (8 * resources.displayMetrics.density).toInt())
        }
        val confirmInput = EditText(ctx).apply {
            hint = getString(R.string.vault_password_confirm_hint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            ca.pkay.rcloneexplorer.security.SecurityUtils.hardenPasswordEditText(this)
        }
        passInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun afterTextChanged(s: Editable?) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                val len = s?.length ?: 0
                val chars = CharArray(len) { idx -> s!![idx] }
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

        val enableBuilder = AlertDialog.Builder(ctx)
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
                        val appCtx = ctx.applicationContext
                        val started = runVaultOperation {
                            val errMsg: Int? = try {
                                VaultManager.setupVault(appCtx, p1)
                                null
                            } catch (_: OutOfMemoryError) {
                                R.string.vault_unlock_oom
                            } catch (_: Exception) {
                                R.string.error_unlocking_config
                            } finally {
                                VaultCrypto.zero(p1)
                            }
                            activity?.runOnUiThread {
                                if (!isAdded) return@runOnUiThread
                                if (errMsg == null) {
                                    Toasty.success(requireContext(), getString(R.string.vault_setup_success), Toast.LENGTH_SHORT, true).show()
                                    updatePreferenceStates()
                                } else {
                                    Toasty.error(requireContext(), getString(errMsg), Toast.LENGTH_LONG, true).show()
                                }
                            }
                        }
                        if (!started) {
                            VaultCrypto.zero(p1)
                        }
                    }
                }
            }
        showSecuredDialog(enableBuilder, ctx, passInput, confirmInput)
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
            ca.pkay.rcloneexplorer.security.SecurityUtils.hardenPasswordEditText(this)
        }
        val newInput = EditText(ctx).apply {
            hint = getString(R.string.vault_password_new_hint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            ca.pkay.rcloneexplorer.security.SecurityUtils.hardenPasswordEditText(this)
        }
        val confirmInput = EditText(ctx).apply {
            hint = getString(R.string.vault_password_confirm_hint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            ca.pkay.rcloneexplorer.security.SecurityUtils.hardenPasswordEditText(this)
        }
        container.addView(currentInput)
        container.addView(newInput)
        container.addView(confirmInput)

        val changeBuilder = AlertDialog.Builder(ctx)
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
                        val waitSec = VaultManager.getRemainingBackoffSeconds(ctx)
                        if (waitSec > 0) {
                            VaultCrypto.zero(cur)
                            VaultCrypto.zero(p1)
                            Toasty.error(ctx, getString(R.string.vault_backoff_wait, waitSec), Toast.LENGTH_SHORT, true).show()
                            return@setPositiveButton
                        }
                        val appCtx = ctx.applicationContext
                        val bioWasEnabled = BiometricVaultHelper.isPreferenceEnabled(appCtx)
                        val started = runVaultOperation {
                            val result = try {
                                VaultManager.changePasswordWithResult(appCtx, cur, p1)
                            } finally {
                                VaultCrypto.zero(cur)
                                VaultCrypto.zero(p1)
                            }
                            activity?.runOnUiThread {
                                if (!isAdded) return@runOnUiThread
                                when (result) {
                                    VaultManager.VaultOperationResult.SUCCESS -> {
                                        val msgRes = if (bioWasEnabled) {
                                            R.string.vault_change_success_biometric_reset
                                        } else {
                                            R.string.vault_change_success
                                        }
                                        Toasty.success(requireContext(), getString(msgRes), Toast.LENGTH_LONG, true).show()
                                        updatePreferenceStates()
                                    }
                                    VaultManager.VaultOperationResult.BACKOFF -> {
                                        val backoff = VaultManager.getRemainingBackoffSeconds(requireContext())
                                        Toasty.error(requireContext(), getString(R.string.vault_backoff_wait, maxOf(1, backoff)), Toast.LENGTH_SHORT, true).show()
                                    }
                                    VaultManager.VaultOperationResult.BUSY ->
                                        Toasty.error(requireContext(), getString(R.string.vault_operation_busy), Toast.LENGTH_SHORT, true).show()
                                    VaultManager.VaultOperationResult.OUT_OF_MEMORY ->
                                        Toasty.error(requireContext(), getString(R.string.vault_unlock_oom), Toast.LENGTH_LONG, true).show()
                                    VaultManager.VaultOperationResult.SYNC_FAILED ->
                                        Toasty.error(requireContext(), getString(R.string.vault_lock_sync_warning), Toast.LENGTH_LONG, true).show()
                                    VaultManager.VaultOperationResult.WRONG_PASSWORD -> {
                                        val backoff = VaultManager.getRemainingBackoffSeconds(requireContext())
                                        val msg = if (backoff > 1) {
                                            getString(R.string.vault_backoff_wait, backoff)
                                        } else {
                                            getString(R.string.vault_wrong_password)
                                        }
                                        Toasty.error(requireContext(), msg, Toast.LENGTH_SHORT, true).show()
                                    }
                                    VaultManager.VaultOperationResult.ERROR ->
                                        Toasty.error(requireContext(), getString(R.string.error_unlocking_config), Toast.LENGTH_LONG, true).show()
                                }
                            }
                        }
                        if (!started) {
                            VaultCrypto.zero(cur)
                            VaultCrypto.zero(p1)
                        }
                    }
                }
            }
        showSecuredDialog(changeBuilder, ctx, currentInput, newInput, confirmInput)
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
            ca.pkay.rcloneexplorer.security.SecurityUtils.hardenPasswordEditText(this)
        }
        container.addView(currentInput)

        val disableBuilder = AlertDialog.Builder(ctx)
            .setTitle(R.string.vault_disable_title)
            .setMessage(R.string.vault_disable_summary)
            .setView(container)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.ok) { _, _ ->
                val cur = extractAndClear(currentInput)
                val waitSec = VaultManager.getRemainingBackoffSeconds(ctx)
                if (waitSec > 0) {
                    VaultCrypto.zero(cur)
                    Toasty.error(ctx, getString(R.string.vault_backoff_wait, waitSec), Toast.LENGTH_SHORT, true).show()
                    return@setPositiveButton
                }
                val appCtx = ctx.applicationContext
                val started = runVaultOperation {
                    val result = try {
                        VaultManager.disableVaultWithResult(appCtx, cur)
                    } finally {
                        VaultCrypto.zero(cur)
                    }
                    activity?.runOnUiThread {
                        if (!isAdded) return@runOnUiThread
                        when (result) {
                            VaultManager.VaultOperationResult.SUCCESS -> {
                                Toasty.success(requireContext(), getString(R.string.vault_disable_success), Toast.LENGTH_SHORT, true).show()
                                updatePreferenceStates()
                            }
                            VaultManager.VaultOperationResult.BACKOFF -> {
                                val backoff = VaultManager.getRemainingBackoffSeconds(requireContext())
                                Toasty.error(requireContext(), getString(R.string.vault_backoff_wait, maxOf(1, backoff)), Toast.LENGTH_SHORT, true).show()
                            }
                            VaultManager.VaultOperationResult.BUSY ->
                                Toasty.error(requireContext(), getString(R.string.vault_operation_busy), Toast.LENGTH_SHORT, true).show()
                            VaultManager.VaultOperationResult.OUT_OF_MEMORY ->
                                Toasty.error(requireContext(), getString(R.string.vault_unlock_oom), Toast.LENGTH_LONG, true).show()
                            VaultManager.VaultOperationResult.WRONG_PASSWORD -> {
                                val backoff = VaultManager.getRemainingBackoffSeconds(requireContext())
                                val msg = if (backoff > 1) {
                                    getString(R.string.vault_backoff_wait, backoff)
                                } else {
                                    getString(R.string.vault_wrong_password)
                                }
                                Toasty.error(requireContext(), msg, Toast.LENGTH_SHORT, true).show()
                            }
                            VaultManager.VaultOperationResult.SYNC_FAILED,
                            VaultManager.VaultOperationResult.ERROR ->
                                Toasty.error(requireContext(), getString(R.string.error_unlocking_config), Toast.LENGTH_LONG, true).show()
                        }
                    }
                }
                if (!started) {
                    VaultCrypto.zero(cur)
                }
            }
        showSecuredDialog(disableBuilder, ctx, currentInput)
    }

    private fun extractAndClear(editText: EditText): CharArray {
        val editable = editText.text ?: return CharArray(0)
        val chars = CharArray(editable.length)
        editable.getChars(0, editable.length, chars, 0)
        editable.clear()
        return chars
    }

    override fun onDestroy() {
        val changing = activity?.isChangingConfigurations == true
        if (!changing && isBiometricPromptShowing) {
            endBioExternalFlow()
            isBiometricPromptShowing = false
        }
        val ctx = context?.applicationContext
        if (!changing && ctx != null && !BiometricVaultHelper.hasEnrollmentFile(ctx)) {
            BiometricVaultHelper.cleanupPendingEnrollmentKey()
        }
        executor.shutdown()
        super.onDestroy()
    }
}
