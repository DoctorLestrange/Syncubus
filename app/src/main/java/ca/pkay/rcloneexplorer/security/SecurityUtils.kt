package ca.pkay.rcloneexplorer.security

import android.content.ClipData
import android.content.ClipDescription
import android.os.Build
import android.os.PersistableBundle
import android.view.View
import android.view.Window
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import java.io.File
import java.util.Locale

/**
 * Shared input validation, redaction, clipboard, and overlay-protection helpers.
 */
object SecurityUtils {
    private val REMOTE_NAME_REGEX = Regex("^[A-Za-z0-9][A-Za-z0-9._-]{0,63}$")
    private val ALLOWED_PROXY_PROTOCOLS = setOf("http", "https", "socks5", "socks5h")

    private val REDACT_AUTH_HEADER = Regex(
        "(?i)([\"']?(?:Authorization|Proxy-Authorization|Cookie|Set-Cookie)[\"']?)\\s*[:=]\\s*[^\\r\\n]+"
    )
    private val REDACT_BEARER = Regex("(?i)(Bearer\\s+)[A-Za-z0-9._~+/=-]+")
    private val REDACT_KV = Regex(
        "(?i)([\"']?\\b(?:token|access_token|refresh_token|client_secret|password|pass|rc-pass|secret|sig|x-amz-signature|state|code)[\"']?)\\s*([=:])\\s*(?:\"[^\"]*\"|'[^']*'|[^\\s&,;\"']+)"
    )
    private val REDACT_URL_USERINFO = Regex(
        "(https?|socks5h?|sftp|ftps?|webdavs?)://[^/\\s]+@",
        RegexOption.IGNORE_CASE
    )

    /**
     * Validates rclone remote names to prevent CLI flag injection (leading '-'),
     * INI section injection (']', newlines), or path/delimiter confusion (':', '/').
     */
    @JvmStatic
    fun isValidRemoteName(name: String): Boolean = REMOTE_NAME_REGEX.matches(name)

    /**
     * Runtime-safe check for existing remote names (allows spaces in legacy configs,
     * while blocking leading '-', delimiters, and control characters).
     */
    @JvmStatic
    fun isSafeRemoteNameForExec(name: String): Boolean {
        if (name.isBlank() || name.startsWith("-")) return false
        return name.none { ch ->
            ch.code < 0x20 || ch.code == 0x7F || ch == ':' || ch == '/' || ch == '\\' || ch == ']' || ch == '['
        }
    }

    /**
     * Validates a relative remote path (rejects null bytes, backslashes, double slashes,
     * and "." / ".." traversal segments).
     */
    @JvmStatic
    fun isSafeRelativePath(path: String): Boolean {
        if (path.isEmpty()) return true
        if (path.contains('\u0000') || path.contains('\\') || path.contains("//")) return false
        return path.split('/').none { it == "." || it == ".." }
    }

    /**
     * Validates a single directory or file entry name (rejects blank, ".", "..", slashes, and NUL).
     */
    @JvmStatic
    fun isSafeSingleName(name: String): Boolean {
        if (name.isBlank() || name == "." || name == "..") return false
        if (name.contains('/') || name.contains('\\') || name.contains('\u0000')) return false
        return name.none { it.code < 0x20 || it.code == 0x7F }
    }

    /**
     * Strips control characters and Unicode bidi override/isolate characters from display filenames.
     */
    @JvmStatic
    fun stripControlAndBidiChars(input: String): String {
        val sb = StringBuilder(input.length)
        for (ch in input) {
            val code = ch.code
            val isControl = code < 0x20 || code == 0x7F
            val isBidi = code in 0x202A..0x202E || code in 0x2066..0x2069 || code == 0x200E || code == 0x200F || code == 0x061C
            if (!isControl && !isBidi) {
                sb.append(ch)
            }
        }
        return sb.toString()
    }

    @JvmStatic
    fun isValidProxyProtocol(protocol: String?): Boolean {
        if (protocol.isNullOrBlank()) return false
        return protocol.lowercase(Locale.ROOT) in ALLOWED_PROXY_PROTOCOLS
    }

    @JvmStatic
    fun isValidProxyHost(host: String?): Boolean {
        if (host.isNullOrBlank()) return false
        if (host.length > 255) return false
        if (host.any { ch ->
                ch.isWhitespace() ||
                    ch.code < 0x20 || ch.code == 0x7F ||
                    ch == '@' || ch == '/' || ch == '?' || ch == '#' || ch == '\\'
            }
        ) {
            return false
        }
        val hasOpen = host.contains('[')
        val hasClose = host.contains(']')
        if (hasOpen || hasClose) {
            if (!(host.startsWith('[') && host.endsWith(']') && host.indexOf('[', 1) == -1 && host.indexOf(']') == host.length - 1)) {
                return false
            }
            return host.length > 2
        }
        // Reject unbracketed host:port (colons are only valid inside bracketed IPv6 literals).
        if (host.contains(':')) return false
        return true
    }

    @JvmStatic
    fun isValidProxyConfig(protocol: String?, host: String?, port: Int): Boolean {
        return isValidProxyProtocol(protocol) && isValidProxyHost(host) && port in 1..65535
    }

    /**
     * Returns true if [candidate] resolves inside (or equals) [baseDir] using canonical paths.
     */
    @JvmStatic
    fun isPathInside(candidate: File, baseDir: File): Boolean {
        return try {
            val baseCanonical = baseDir.canonicalPath
            val candCanonical = candidate.canonicalPath
            candCanonical == baseCanonical || candCanonical.startsWith(baseCanonical + File.separator)
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Best-effort redaction of credentials, tokens, cookies, and URL userinfo before writing logs.
     */
    @JvmStatic
    fun redactSensitiveText(input: String): String {
        if (input.isEmpty()) return input
        var out = REDACT_URL_USERINFO.replace(input) { m -> "${m.groupValues[1]}://***@" }
        out = REDACT_AUTH_HEADER.replace(out) { m -> "${m.groupValues[1]}: ***REDACTED***" }
        out = REDACT_BEARER.replace(out) { m -> "${m.groupValues[1]}***REDACTED***" }
        out = REDACT_KV.replace(out) { m -> "${m.groupValues[1]}${m.groupValues[2]}***REDACTED***" }
        return out
    }

    /**
     * Marks clipboard entries as sensitive on Android 13+ (API 33+) so previews stay masked.
     */
    @JvmStatic
    fun markClipSensitive(clip: ClipData) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val extras = PersistableBundle().apply {
                putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
            }
            clip.description.extras = extras
        }
    }

    /**
     * Applies Android 12+ non-system overlay hiding and touch-obscured filtering on sensitive views.
     */
    @JvmStatic
    fun applyOverlayProtection(window: Window?, vararg views: View?) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try {
                window?.setHideOverlayWindows(true)
            } catch (_: SecurityException) {
            }
        }
        views.forEach { it?.filterTouchesWhenObscured = true }
    }

    /**
     * Hardens password inputs against personalized keyboard learning and autofill leakage.
     */
    @JvmStatic
    fun hardenPasswordEditText(editText: EditText) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            editText.imeOptions = editText.imeOptions or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            editText.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
        }
    }
}
