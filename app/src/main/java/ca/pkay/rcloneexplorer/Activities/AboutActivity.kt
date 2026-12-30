package ca.pkay.rcloneexplorer.Activities

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.Toolbar
import ca.pkay.rcloneexplorer.BuildConfig
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.RuntimeConfiguration
import ca.pkay.rcloneexplorer.util.ActivityHelper.tryStartActivity
import ca.pkay.rcloneexplorer.util.ThemeEngine
import es.dmoral.toasty.Toasty
import java.util.concurrent.Executors

class AboutActivity : AppCompatActivity() {

    private val ioExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "about-rclone-version").apply { isDaemon = true }
    }
    @Volatile
    private var resolvedRcloneVersion: String? = null

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(RuntimeConfiguration.attach(this, newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        val themeConfig = ThemeEngine.applyThemeOverlays(this)
        super.onCreate(savedInstanceState)
        ThemeEngine.applySystemBars(this, themeConfig)
        setContentView(R.layout.activity_about)
        val toolbar = findViewById<Toolbar>(R.id.toolbar)
        setSupportActionBar(toolbar)
        supportActionBar?.apply {
            setDisplayHomeAsUpEnabled(true)
            setDisplayShowHomeEnabled(true)
        }

        val versionLabel = "v${BuildConfig.VERSION_NAME}"
        findViewById<TextView>(R.id.version_number).text = versionLabel
        val rcloneVersionView = findViewById<TextView>(R.id.rclone_version)
        rcloneVersionView.text = "rclone …"

        val appCtx = applicationContext
        ioExecutor.execute {
            val raw = try {
                Rclone(appCtx).getRcloneVersion().trim()
            } catch (_: Exception) {
                ""
            }
            val display = when {
                raw.isEmpty() -> "rclone"
                raw.startsWith("rclone", ignoreCase = true) -> raw
                else -> "rclone $raw"
            }
            resolvedRcloneVersion = display
            runOnUiThread {
                if (!isFinishing && !isDestroyed) {
                    rcloneVersionView.text = display
                }
            }
        }

        findViewById<View>(R.id.about_version_chip).setOnClickListener {
            val info = buildString {
                append("Syncubus ")
                append(versionLabel)
                resolvedRcloneVersion?.let {
                    append(" (")
                    append(it)
                    append(")")
                }
            }
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            cm?.setPrimaryClip(ClipData.newPlainText("Syncubus version", info))
            Toasty.info(this, getString(R.string.about_version_copied), Toast.LENGTH_SHORT, true).show()
        }

        findViewById<View>(R.id.changelog).setOnClickListener {
            startActivity(Intent(this, ChangelogActivity::class.java))
        }
        findViewById<View>(R.id.contributors).setOnClickListener {
            startActivity(Intent(this, ContributorActivity::class.java))
        }
        findViewById<View>(R.id.open_source_libraries).setOnClickListener {
            startActivity(Intent(this, AboutLibsActivity::class.java))
        }
        findViewById<View>(R.id.star_on_github).setOnClickListener { openUrl(R.string.github_app_url) }
        findViewById<View>(R.id.report_bug).setOnClickListener { openUrl(R.string.github_issue_url) }
        findViewById<View>(R.id.author_github_link).setOnClickListener { openUrl(R.string.github_author_url) }
        findViewById<View>(R.id.maintainer_github_link).setOnClickListener { openUrl(R.string.github_maintainer_url) }
        findViewById<View>(R.id.old_maintainer_github_link).setOnClickListener { openUrl(R.string.github_old_maintainer_url) }
        findViewById<View>(R.id.rcx_maintainer_github_link).setOnClickListener { openUrl(R.string.github_rcx_maintainer_url) }
    }

    override fun onDestroy() {
        ioExecutor.shutdownNow()
        super.onDestroy()
    }

    override fun onSupportNavigateUp(): Boolean {
        onBackPressedDispatcher.onBackPressed()
        return true
    }

    private fun openUrl(urlRes: Int) {
        tryStartActivity(this, Intent(Intent.ACTION_VIEW, Uri.parse(getString(urlRes))))
    }
}
