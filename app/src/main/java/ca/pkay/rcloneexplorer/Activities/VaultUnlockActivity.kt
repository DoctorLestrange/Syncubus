package ca.pkay.rcloneexplorer.Activities

import android.content.Context
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.RuntimeConfiguration
import ca.pkay.rcloneexplorer.security.BiometricVaultHelper
import ca.pkay.rcloneexplorer.security.VaultCrypto
import ca.pkay.rcloneexplorer.security.VaultManager
import ca.pkay.rcloneexplorer.util.ThemeEngine
import com.google.android.material.button.MaterialButton
import com.google.android.material.textfield.TextInputEditText
import java.util.concurrent.Executors

class VaultUnlockActivity : AppCompatActivity() {

    companion object {
        private const val STATE_AUTO_PROMPTED = "state_bio_auto_prompted"
    }

    private lateinit var scrollView: ScrollView
    private lateinit var passwordInput: TextInputEditText
    private lateinit var unlockButton: MaterialButton
    private lateinit var biometricButton: MaterialButton
    private lateinit var errorText: TextView
    private lateinit var progressBar: ProgressBar
    private lateinit var biometricPrompt: BiometricPrompt
    private val executor = Executors.newSingleThreadExecutor()
    private var isBusy = false
    private var isBiometricPromptShowing = false
    private var hasAutoPrompted = false

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(RuntimeConfiguration.attach(this, newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        val themeConfig = ThemeEngine.applyThemeOverlays(this)
        super.onCreate(savedInstanceState)
        ThemeEngine.applySystemBars(this, themeConfig)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        setContentView(R.layout.activity_vault_unlock)

        if (!VaultManager.isLocked(this)) {
            finish()
            return
        }

        hasAutoPrompted = savedInstanceState?.getBoolean(STATE_AUTO_PROMPTED, false) ?: false

        scrollView = findViewById(R.id.vault_unlock_scroll)
        passwordInput = findViewById(R.id.vault_password_input)
        unlockButton = findViewById(R.id.vault_unlock_button)
        biometricButton = findViewById(R.id.vault_biometric_button)
        errorText = findViewById(R.id.vault_unlock_error)
        progressBar = findViewById(R.id.vault_unlock_progress)

        ca.pkay.rcloneexplorer.security.SecurityUtils.applyOverlayProtection(
            window,
            scrollView,
            passwordInput,
            unlockButton,
            biometricButton
        )
        ca.pkay.rcloneexplorer.security.SecurityUtils.hardenPasswordEditText(passwordInput)
        if (VaultManager.didLastLockSyncFail()) {
            showError(getString(R.string.vault_lock_sync_warning))
        }

        biometricPrompt = BiometricPrompt(
            this,
            ContextCompat.getMainExecutor(this),
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(authResult: BiometricPrompt.AuthenticationResult) {
                    isBiometricPromptShowing = false
                    val cipher = authResult.cryptoObject?.cipher
                    if (cipher == null) {
                        showError(getString(R.string.vault_biometric_unavailable))
                        passwordInput.requestFocus()
                        return
                    }
                    attemptBiometricUnlock(cipher)
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    isBiometricPromptShowing = false
                    if (isFinishing || isDestroyed) {
                        return
                    }
                    when (errorCode) {
                        BiometricPrompt.ERROR_USER_CANCELED,
                        BiometricPrompt.ERROR_NEGATIVE_BUTTON,
                        BiometricPrompt.ERROR_CANCELED -> {
                            passwordInput.requestFocus()
                        }
                        BiometricPrompt.ERROR_LOCKOUT,
                        BiometricPrompt.ERROR_LOCKOUT_PERMANENT -> {
                            showError(getString(R.string.vault_biometric_lockout))
                            passwordInput.requestFocus()
                        }
                        BiometricPrompt.ERROR_NO_BIOMETRICS,
                        BiometricPrompt.ERROR_HW_NOT_PRESENT -> {
                            biometricButton.visibility = View.GONE
                            showError(getString(R.string.vault_biometric_unavailable))
                            passwordInput.requestFocus()
                        }
                        BiometricPrompt.ERROR_HW_UNAVAILABLE -> {
                            showError(getString(R.string.vault_biometric_unavailable))
                            passwordInput.requestFocus()
                        }
                        else -> {
                            showError(getString(R.string.vault_biometric_error, errString))
                            passwordInput.requestFocus()
                        }
                    }
                }

                override fun onAuthenticationFailed() {
                    // Sensor did not recognize biometric; prompt stays open for retry or password fallback.
                }
            }
        )

        // Push content above the soft keyboard and system bars on all Android versions
        ViewCompat.setOnApplyWindowInsetsListener(scrollView) { view, insets ->
            val sysBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            val bottomInset = maxOf(sysBars.bottom, ime.bottom)
            view.setPadding(sysBars.left, sysBars.top, sysBars.right, bottomInset)
            if (ime.bottom > 0) {
                view.post {
                    val child = scrollView.getChildAt(0)
                    if (child != null) {
                        scrollView.smoothScrollTo(0, child.bottom)
                    }
                }
            }
            insets
        }

        passwordInput.setOnFocusChangeListener { _, hasFocus ->
            if (hasFocus) {
                scrollView.postDelayed({
                    val child = scrollView.getChildAt(0)
                    if (child != null) {
                        scrollView.smoothScrollTo(0, child.bottom)
                    }
                }, 150)
            }
        }

        unlockButton.setOnClickListener { attemptUnlock() }
        biometricButton.setOnClickListener { showBiometricPrompt() }
        passwordInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                attemptUnlock()
                true
            } else {
                false
            }
        }

        // Prevent bypassing the lock screen via the Back button; go Home cleanly without
        // looping against secondary activities.
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val homeIntent = android.content.Intent(android.content.Intent.ACTION_MAIN).apply {
                    addCategory(android.content.Intent.CATEGORY_HOME)
                    flags = android.content.Intent.FLAG_ACTIVITY_NEW_TASK
                }
                startActivity(homeIntent)
                finishAffinity()
            }
        })

        val shouldAutoPrompt = !hasAutoPrompted
        if (shouldAutoPrompt) {
            hasAutoPrompted = true
        }
        updateBiometricButtonVisibility(autoPromptIfActive = shouldAutoPrompt)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_AUTO_PROMPTED, hasAutoPrompted)
    }

    override fun onResume() {
        super.onResume()
        if (!VaultManager.isLocked(this)) {
            finish()
            return
        }
        if (::biometricButton.isInitialized) {
            updateBiometricButtonVisibility(autoPromptIfActive = false)
        }
        if (VaultManager.didLastLockSyncFail()) {
            showError(getString(R.string.vault_lock_sync_warning))
        }
    }

    private fun updateBiometricButtonVisibility(autoPromptIfActive: Boolean) {
        if (executor.isShutdown) return
        val appCtx = applicationContext
        executor.execute {
            val active = VaultManager.isBiometricUnlockActive(appCtx)
            val canAutoPrompt = autoPromptIfActive && active && VaultManager.getRemainingBackoffSeconds(appCtx) == 0
            runOnUiThread {
                if (isFinishing || isDestroyed || !::biometricButton.isInitialized) {
                    return@runOnUiThread
                }
                biometricButton.visibility = if (active) View.VISIBLE else View.GONE
                if (canAutoPrompt && !isBusy && lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                    showBiometricPrompt()
                }
            }
        }
    }

    private fun showBiometricPrompt() {
        if (isFinishing || isDestroyed || isBusy || isBiometricPromptShowing || executor.isShutdown) {
            return
        }
        val waitSec = VaultManager.getRemainingBackoffSeconds(this)
        if (waitSec > 0) {
            showError(getString(R.string.vault_backoff_wait, waitSec))
            return
        }
        isBiometricPromptShowing = true
        val appCtx = applicationContext
        executor.execute {
            val result = BiometricVaultHelper.createDecryptCipher(appCtx)
            if (result is BiometricVaultHelper.DecryptCipherResult.Invalidated) {
                VaultManager.disableBiometricUnlock(appCtx)
            }
            runOnUiThread {
                if (isFinishing || isDestroyed || !lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                    isBiometricPromptShowing = false
                    return@runOnUiThread
                }
                when (result) {
                    is BiometricVaultHelper.DecryptCipherResult.Invalidated -> {
                        isBiometricPromptShowing = false
                        biometricButton.visibility = View.GONE
                        showError(getString(R.string.vault_biometric_invalidated))
                        passwordInput.requestFocus()
                    }
                    is BiometricVaultHelper.DecryptCipherResult.Unavailable -> {
                        isBiometricPromptShowing = false
                        showError(getString(R.string.vault_biometric_unavailable))
                        passwordInput.requestFocus()
                    }
                    is BiometricVaultHelper.DecryptCipherResult.Ready -> {
                        val promptInfo = BiometricPrompt.PromptInfo.Builder()
                            .setTitle(getString(R.string.vault_biometric_prompt_unlock_title))
                            .setSubtitle(getString(R.string.vault_biometric_prompt_unlock_subtitle))
                            .setNegativeButtonText(getString(R.string.vault_use_password))
                            .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
                            .build()

                        try {
                            biometricPrompt.authenticate(promptInfo, BiometricPrompt.CryptoObject(result.cipher))
                        } catch (e: Exception) {
                            isBiometricPromptShowing = false
                            showError(getString(R.string.vault_biometric_unavailable))
                            passwordInput.requestFocus()
                        }
                    }
                }
            }
        }
    }

    private fun attemptBiometricUnlock(cipher: javax.crypto.Cipher) {
        if (executor.isShutdown || isBusy) {
            return
        }
        setBusy(true)
        errorText.visibility = View.GONE
        val appCtx = applicationContext
        executor.execute {
            val unlockResult = VaultManager.unlockWithBiometric(appCtx, cipher)
            runOnUiThread {
                if (isFinishing || isDestroyed) {
                    return@runOnUiThread
                }
                setBusy(false)
                when (unlockResult) {
                    VaultManager.BiometricUnlockResult.SUCCESS -> finish()
                    VaultManager.BiometricUnlockResult.BACKOFF -> {
                        val backoff = VaultManager.getRemainingBackoffSeconds(this)
                        showError(getString(R.string.vault_backoff_wait, maxOf(1, backoff)))
                        passwordInput.requestFocus()
                    }
                    VaultManager.BiometricUnlockResult.INVALIDATED -> {
                        biometricButton.visibility = View.GONE
                        showError(getString(R.string.vault_biometric_invalidated))
                        passwordInput.requestFocus()
                    }
                    VaultManager.BiometricUnlockResult.ERROR -> {
                        showError(getString(R.string.vault_biometric_unavailable))
                        passwordInput.requestFocus()
                    }
                }
            }
        }
    }

    private fun attemptUnlock() {
        if (isBusy || isBiometricPromptShowing || executor.isShutdown) {
            return
        }
        val waitSec = VaultManager.getRemainingBackoffSeconds(this)
        if (waitSec > 0) {
            showError(getString(R.string.vault_backoff_wait, waitSec))
            return
        }

        val editable = passwordInput.text ?: return
        if (editable.isEmpty()) {
            showError(getString(R.string.vault_wrong_password))
            return
        }

        val passwordChars = CharArray(editable.length)
        editable.getChars(0, editable.length, passwordChars, 0)
        editable.clear()

        setBusy(true)
        errorText.visibility = View.GONE

        val appCtx = applicationContext
        executor.execute {
            val result = try {
                VaultManager.unlockWithResult(appCtx, passwordChars)
            } finally {
                VaultCrypto.zero(passwordChars)
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) {
                    return@runOnUiThread
                }
                setBusy(false)
                when (result) {
                    VaultManager.UnlockResult.SUCCESS -> finish()
                    VaultManager.UnlockResult.OUT_OF_MEMORY -> {
                        showError(getString(R.string.vault_unlock_oom))
                        passwordInput.requestFocus()
                    }
                    VaultManager.UnlockResult.BUSY -> {
                        showError(getString(R.string.vault_operation_busy))
                        passwordInput.requestFocus()
                    }
                    VaultManager.UnlockResult.BACKOFF -> {
                        val backoff = VaultManager.getRemainingBackoffSeconds(this)
                        showError(getString(R.string.vault_backoff_wait, maxOf(1, backoff)))
                        passwordInput.requestFocus()
                    }
                    VaultManager.UnlockResult.WRONG_PASSWORD,
                    VaultManager.UnlockResult.ERROR -> {
                        val backoff = VaultManager.getRemainingBackoffSeconds(this)
                        val msg = if (backoff > 1) {
                            getString(R.string.vault_backoff_wait, backoff)
                        } else {
                            getString(R.string.vault_wrong_password)
                        }
                        showError(msg)
                        passwordInput.requestFocus()
                    }
                }
            }
        }
    }

    private fun showError(message: String) {
        errorText.text = message
        errorText.visibility = View.VISIBLE
    }

    private fun setBusy(busy: Boolean) {
        isBusy = busy
        unlockButton.isEnabled = !busy
        biometricButton.isEnabled = !busy
        passwordInput.isEnabled = !busy
        progressBar.visibility = if (busy) View.VISIBLE else View.GONE
    }

    override fun onDestroy() {
        executor.shutdown()
        super.onDestroy()
    }
}
