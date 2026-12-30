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
                    loadDataWithBaseURL(null, html, "text/html", "UTF-8", null)
                }
            }
        }
    }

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
