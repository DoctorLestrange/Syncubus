package ca.pkay.rcloneexplorer.security

import android.content.Intent
import android.os.BadParcelableException
import android.os.Build
import android.os.Parcelable
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import android.util.Base64

/**
 * Guards internal-only intent actions and extras on exported activities (e.g. MainActivity,
 * SettingsActivity) using an in-process CSPRNG session token that external apps cannot forge.
 *
 * Also provides crash-safe extra readers that catch [BadParcelableException] and other
 * [RuntimeException]s thrown when unparcelling attacker-crafted extras.
 */
object InternalIntentGuard {
    private const val EXTRA_INTERNAL_TOKEN = "ca.pkay.rcloneexplorer.EXTRA_INTERNAL_TOKEN"

    private val sessionTokenBytes: ByteArray = ByteArray(16).also { SecureRandom().nextBytes(it) }
    private val sessionToken: String = Base64.encodeToString(
        sessionTokenBytes,
        Base64.NO_WRAP or Base64.URL_SAFE or Base64.NO_PADDING
    )

    @JvmStatic
    fun attach(intent: Intent): Intent {
        intent.putExtra(EXTRA_INTERNAL_TOKEN, sessionToken)
        return intent
    }

    @JvmStatic
    fun isInternal(intent: Intent?): Boolean {
        if (intent == null) return false
        val supplied = getStringExtraSafe(intent, EXTRA_INTERNAL_TOKEN) ?: return false
        return MessageDigest.isEqual(
            sessionToken.toByteArray(StandardCharsets.UTF_8),
            supplied.toByteArray(StandardCharsets.UTF_8)
        )
    }

    @JvmStatic
    fun hasExtraSafe(intent: Intent?, key: String): Boolean {
        if (intent == null) return false
        return try {
            intent.hasExtra(key)
        } catch (_: BadParcelableException) {
            false
        } catch (_: RuntimeException) {
            false
        }
    }

    @JvmStatic
    fun getStringExtraSafe(intent: Intent?, key: String): String? {
        if (intent == null) return null
        return try {
            intent.getStringExtra(key)
        } catch (_: BadParcelableException) {
            null
        } catch (_: RuntimeException) {
            null
        }
    }

    @JvmStatic
    fun getBooleanExtraSafe(intent: Intent?, key: String, defaultValue: Boolean = false): Boolean {
        if (intent == null) return defaultValue
        return try {
            intent.getBooleanExtra(key, defaultValue)
        } catch (_: BadParcelableException) {
            defaultValue
        } catch (_: RuntimeException) {
            defaultValue
        }
    }

    @JvmStatic
    fun getLongExtraSafe(intent: Intent?, key: String, defaultValue: Long = -1L): Long {
        if (intent == null) return defaultValue
        return try {
            intent.getLongExtra(key, defaultValue)
        } catch (_: BadParcelableException) {
            defaultValue
        } catch (_: RuntimeException) {
            defaultValue
        }
    }

    @JvmStatic
    fun <T : Parcelable> getParcelableExtraSafe(
        intent: Intent?,
        key: String,
        clazz: Class<T>
    ): T? {
        if (intent == null) return null
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableExtra(key, clazz)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(key)
            }
        } catch (_: BadParcelableException) {
            null
        } catch (_: RuntimeException) {
            null
        }
    }
}
