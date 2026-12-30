package ca.pkay.rcloneexplorer.util

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.util.AttributeSet
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import es.dmoral.toasty.Toasty
import org.markdownj.MarkdownProcessor
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader
import java.util.concurrent.Executors

class MarkdownView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : WebView(patchContext(context), attrs) {

    init {
        settings.apply {
            javaScriptEnabled = false
            allowFileAccess = false
            allowContentAccess = false
            @Suppress("DEPRECATION")
            allowFileAccessFromFileURLs = false
            @Suppress("DEPRECATION")
            allowUniversalAccessFromFileURLs = false
            domStorageEnabled = false
            blockNetworkLoads = true
        }
        webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val url = request?.url ?: return true
                openSafeExternalUrl(url)
                return true
            }

            @Deprecated("Deprecated in Java")
            override fun shouldOverrideUrlLoading(view: WebView?, url: String?): Boolean {
                if (url.isNullOrBlank()) return true
                openSafeExternalUrl(Uri.parse(url))
                return true
            }
        }
    }

    private fun openSafeExternalUrl(uri: Uri) {
        val scheme = uri.scheme?.lowercase() ?: return
        if (scheme != "http" && scheme != "https") return
        try {
            val intent = Intent(Intent.ACTION_VIEW, uri).apply {
                addCategory(Intent.CATEGORY_BROWSABLE)
                if (context !is Activity) {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            }
            context.startActivity(intent)
        } catch (_: ActivityNotFoundException) {
        } catch (_: SecurityException) {
        }
    }

    fun loadAsset(path: String) {
        val appContext = context.applicationContext
        executor.execute {
            val html = try {
                BufferedReader(InputStreamReader(appContext.assets.open(path))).use { br ->
                    val markdown = StringBuilder(4096)
                    var line: String?
                    while (br.readLine().also { line = it } != null) {
                        markdown.append(line).append('\n')
                    }
                    MarkdownProcessor().markdown(markdown.toString())
                }
            } catch (e: IOException) {
                FLog.e(TAG, "Could not load asset", e)
                null
            }
            post {
                if (html == null) {
                    loadUrl("about:blank")
                } else {
                    val bgColor = resolveThemeColor(android.R.attr.colorBackground, android.graphics.Color.WHITE)
                    val fgColor = resolveThemeColor(com.google.android.material.R.attr.colorOnSurface, android.graphics.Color.BLACK)
                    val linkColor = resolveThemeColor(com.google.android.material.R.attr.colorPrimary, android.graphics.Color.BLUE)
                    val borderColor = resolveThemeColor(com.google.android.material.R.attr.colorOutlineVariant, android.graphics.Color.GRAY)
                    setBackgroundColor(bgColor)
                    val bgHex = toCssHex(bgColor)
                    val fgHex = toCssHex(fgColor)
                    val linkHex = toCssHex(linkColor)
                    val borderHex = toCssHex(borderColor)
                    val themedHtml = """
                        <!DOCTYPE html>
                        <html>
                        <head>
                        <meta name="viewport" content="width=device-width, initial-scale=1.0">
                        <style>
                          body { background-color: $bgHex; color: $fgHex; font-family: sans-serif; padding: 12px 16px; line-height: 1.5; word-wrap: break-word; }
                          a { color: $linkHex; }
                          hr { border: none; border-top: 1px solid $borderHex; }
                          code, pre { background-color: rgba(128,128,128,0.15); border-radius: 4px; padding: 1px 4px; overflow-x: auto; }
                          pre { padding: 8px; }
                          blockquote { border-left: 3px solid $borderHex; margin-left: 0; padding-left: 12px; opacity: 0.9; }
                          h1, h2, h3 { line-height: 1.25; }
                        </style>
                        </head>
                        <body>$html</body>
                        </html>
                    """.trimIndent()
                    loadDataWithBaseURL(null, themedHtml, "text/html", "UTF-8", null)
                }
            }
        }
    }

    private fun resolveThemeColor(attr: Int, fallback: Int): Int {
        val tv = android.util.TypedValue()
        return if (context.theme.resolveAttribute(attr, tv, true)) {
            if (tv.resourceId != 0) androidx.core.content.ContextCompat.getColor(context, tv.resourceId) else tv.data
        } else {
            fallback
        }
    }

    private fun toCssHex(color: Int): String = String.format(java.util.Locale.US, "#%06X", 0xFFFFFF and color)

    companion object {
        private const val TAG = "MarkdownView"
        private val executor = Executors.newSingleThreadExecutor()

        @JvmStatic
        fun closeOnMissingWebView(host: Activity, exception: Exception) {
            if (exception.message?.contains("Failed to load WebView provider: No WebView installed") == true) {
                FLog.e(TAG, "onCreate: Failed to load WebView", exception)
                Toasty.error(host.applicationContext, "Install WebView and try again", Toast.LENGTH_LONG, true).show()
                host.finish()
            } else {
                throw RuntimeException(exception)
            }
        }

        private fun patchContext(context: Context): Context =
            if (Build.VERSION.SDK_INT == Build.VERSION_CODES.M) {
                context.createConfigurationContext(Configuration())
            } else {
                context
            }
    }
}
