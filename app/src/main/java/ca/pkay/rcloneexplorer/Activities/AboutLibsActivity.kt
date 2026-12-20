package ca.pkay.rcloneexplorer.Activities

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.Toolbar
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.RecyclerViewAdapters.AboutLibrariesAdapter
import ca.pkay.rcloneexplorer.util.ActivityHelper
import ca.pkay.rcloneexplorer.util.ActivityHelper.tryStartActivity

class AboutLibsActivity : AppCompatActivity(), AboutLibrariesAdapter.OnClickListener {
    private val libraryNames = ArrayList<String>()
    private val libraryUrls = HashMap<String, String>()
    private val libraryLicences = HashMap<String, String>()
    private val libraryLicenceUrls = HashMap<String, String>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ActivityHelper.applyTheme(this)
        setContentView(R.layout.activity_about_libs)
        val toolbar = findViewById<Toolbar>(R.id.toolbar)
        setSupportActionBar(toolbar)
        supportActionBar?.apply {
            setDisplayHomeAsUpEnabled(true)
            setDisplayShowHomeEnabled(true)
        }

        createData()
        val recyclerView = findViewById<RecyclerView>(R.id.about_libs_list)
        recyclerView.setHasFixedSize(true)
        recyclerView.layoutManager = LinearLayoutManager(this)
        recyclerView.adapter = AboutLibrariesAdapter(
            libraryNames,
            libraryUrls,
            libraryLicences,
            libraryLicenceUrls,
            this
        )
    }

    override fun onSupportNavigateUp(): Boolean {
        onBackPressedDispatcher.onBackPressed()
        return true
    }

    private fun addLibrary(name: String, url: String, licence: String, licenceUrl: String) {
        libraryNames.add(name)
        libraryUrls[name] = url
        libraryLicences[name] = licence
        libraryLicenceUrls[name] = licenceUrl
    }

    private fun createData() {
        addLibrary(
            "Android Support Libraries",
            "https://developer.android.com/topic/libraries/support-library/",
            "Licensed under Apache-2.0",
            "http://www.apache.org/licenses/LICENSE-2.0"
        )
        addLibrary(
            "Floating Action Button Speed Dial",
            "https://github.com/leinardi/FloatingActionButtonSpeedDial",
            "Licensed under Apache-2.0",
            "https://github.com/leinardi/FloatingActionButtonSpeedDial/blob/master/LICENSE"
        )
        addLibrary(
            "Glide",
            "https://github.com/bumptech/glide",
            "BSD, part MIT and Apache 2.0",
            "https://github.com/bumptech/glide/blob/master/LICENSE"
        )
        addLibrary(
            "MarkDown View",
            "https://github.com/falnatsheh/MarkdownView",
            "Licensed under Apache-2.0",
            "https://github.com/falnatsheh/MarkdownView/blob/master/license.txt"
        )
        addLibrary(
            "Material Design",
            "https://github.com/Templarian/MaterialDesign",
            "Licensed under SIL Open Font 1.1",
            "http://scripts.sil.org/cms/scripts/page.php?item_id=OFL_web"
        )
        addLibrary(
            "Rclone",
            "https://github.com/ncw/rclone",
            "Licensed under MIT",
            "https://github.com/ncw/rclone/blob/master/COPYING"
        )
        addLibrary(
            "Recyclerview Animators",
            "https://github.com/wasabeef/recyclerview-animators",
            "Licensed under Apache 2.0",
            "https://github.com/wasabeef/recyclerview-animators/blob/master/LICENSE"
        )
        addLibrary(
            "Toasty",
            "https://github.com/GrenderG/Toasty",
            "Licensed under LGPL-3.0",
            "https://github.com/GrenderG/Toasty/blob/master/LICENSE"
        )
        addLibrary(
            "rcloneExplorer",
            "https://github.com/kaczmarkiewiczp/rcloneExplorer",
            "Licensed under MIT",
            "https://github.com/kaczmarkiewiczp/rcloneExplorer/blob/e5afbfda50c747bc088543dab9576d80bf99ec63/LICENSE"
        )
        addLibrary(
            "OkHttp",
            "https://square.github.io/okhttp",
            "Licensed under Apache 2.0",
            "https://square.github.io/okhttp/#license"
        )
        addLibrary(
            "RFC 3339 Date Parser",
            "https://github.com/x0b/rfc3339parser",
            "Licensed under MIT",
            "https://github.com/x0b/rfc3339parser/blob/master/LICENSE"
        )
        addLibrary(
            "unDraw - Open Source Illustrations",
            "https://undraw.co/",
            "Licensed under Custom License",
            "https://undraw.co/license"
        )
    }

    override fun onLibraryClick(url: String) {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
        if (intent.resolveActivity(packageManager) != null) {
            tryStartActivity(this, intent)
        }
    }
}
