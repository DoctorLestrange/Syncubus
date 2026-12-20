package ca.pkay.rcloneexplorer.Activities

import android.content.Context
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.RuntimeConfiguration
import ca.pkay.rcloneexplorer.security.VaultCrypto
import ca.pkay.rcloneexplorer.security.VaultManager
import ca.pkay.rcloneexplorer.util.ActivityHelper
import com.google.android.material.button.MaterialButton
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.google.android.material.textfield.TextInputEditText
import java.util.concurrent.Executors

class VaultUnlockActivity : AppCompatActivity() {

    private lateinit var scrollView: ScrollView
    private lateinit var passwordInput: TextInputEditText
    private lateinit var unlockButton: MaterialButton
    private lateinit var errorText: TextView
    private lateinit var progressBar: LinearProgressIndicator
    private val executor = Executors.newSingleThreadExecutor()

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(RuntimeConfiguration.attach(this, newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        ActivityHelper.applyTheme(this)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        setContentView(R.layout.activity_vault_unlock)

        if (!VaultManager.isLocked(this)) {
            finish()
            return
        }

        scrollView = findViewById(R.id.vault_unlock_scroll)
        passwordInput = findViewById(R.id.vault_password_input)
        unlockButton = findViewById(R.id.vault_unlock_button)
        errorText = findViewById(R.id.vault_unlock_error)
        progressBar = findViewById(R.id.vault_unlock_progress)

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
        passwordInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                attemptUnlock()
                true
            } else {
                false
            }
        }

        // Prevent bypassing the lock screen via the Back button
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                finishAffinity()
            }
        })
    }

    override fun onResume() {
        super.onResume()
        if (!VaultManager.isLocked(this)) {
            finish()
        }
    }

    private fun attemptUnlock() {
        val waitSec = VaultManager.getRemainingBackoffSeconds()
        if (waitSec > 0) {
            errorText.text = getString(R.string.vault_backoff_wait, waitSec)
            errorText.visibility = View.VISIBLE
            return
        }

        val editable = passwordInput.text ?: return
        if (editable.isEmpty()) {
            errorText.setText(R.string.vault_wrong_password)
            errorText.visibility = View.VISIBLE
            return
        }

        val passwordChars = CharArray(editable.length)
        editable.getChars(0, editable.length, passwordChars, 0)
        editable.clear()

        setBusy(true)
        errorText.visibility = View.GONE

        val appCtx = applicationContext
        executor.execute {
            val ok = try {
                VaultManager.unlock(appCtx, passwordChars)
            } finally {
                VaultCrypto.zero(passwordChars)
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) {
                    return@runOnUiThread
                }
                setBusy(false)
                if (ok) {
                    finish()
                } else {
                    val backoff = VaultManager.getRemainingBackoffSeconds()
                    errorText.text = if (backoff > 1) {
                        getString(R.string.vault_backoff_wait, backoff)
                    } else {
                        getString(R.string.vault_wrong_password)
                    }
                    errorText.visibility = View.VISIBLE
                    passwordInput.requestFocus()
                }
            }
        }
    }

    private fun setBusy(busy: Boolean) {
        unlockButton.isEnabled = !busy
        passwordInput.isEnabled = !busy
        progressBar.visibility = if (busy) View.VISIBLE else View.INVISIBLE
    }

    override fun onDestroy() {
        executor.shutdownNow()
        super.onDestroy()
    }
}
