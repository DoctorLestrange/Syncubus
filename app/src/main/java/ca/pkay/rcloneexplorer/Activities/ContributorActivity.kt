package ca.pkay.rcloneexplorer.Activities

import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.Toolbar
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.util.MarkdownView
import ca.pkay.rcloneexplorer.util.ThemeEngine

class ContributorActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        val themeConfig = ThemeEngine.applyThemeOverlays(this)
        super.onCreate(savedInstanceState)
        ThemeEngine.applySystemBars(this, themeConfig)
        try {
            setContentView(R.layout.activity_contributors)
        } catch (e: Exception) {
            MarkdownView.closeOnMissingWebView(this, e)
            return
        }
        val toolbar = findViewById<Toolbar>(R.id.toolbar)
        setSupportActionBar(toolbar)
        supportActionBar?.apply {
            setDisplayHomeAsUpEnabled(true)
            setDisplayShowHomeEnabled(true)
        }
        findViewById<MarkdownView>(R.id.markdownView).loadAsset("contributors.md")
    }

    override fun onSupportNavigateUp(): Boolean {
        onBackPressedDispatcher.onBackPressed()
        return true
    }
}
