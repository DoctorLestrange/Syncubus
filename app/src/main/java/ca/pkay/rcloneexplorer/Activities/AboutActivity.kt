package ca.pkay.rcloneexplorer.Activities

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.Toolbar
import ca.pkay.rcloneexplorer.BuildConfig
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.RuntimeConfiguration
import ca.pkay.rcloneexplorer.util.ActivityHelper.tryStartActivity
import ca.pkay.rcloneexplorer.util.ThemeEngine

class AboutActivity : AppCompatActivity() {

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

        val rclone = Rclone(this)
        findViewById<TextView>(R.id.version_number).text = BuildConfig.VERSION_NAME
        findViewById<TextView>(R.id.rclone_version).text = rclone.getRcloneVersion()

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

    override fun onSupportNavigateUp(): Boolean {
        onBackPressedDispatcher.onBackPressed()
        return true
    }

    private fun openUrl(urlRes: Int) {
        tryStartActivity(this, Intent(Intent.ACTION_VIEW, Uri.parse(getString(urlRes))))
    }
}
