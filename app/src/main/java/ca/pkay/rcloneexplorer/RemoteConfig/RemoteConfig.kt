package ca.pkay.rcloneexplorer.RemoteConfig

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.widget.SearchView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.Toolbar
import androidx.fragment.app.Fragment
import ca.pkay.rcloneexplorer.Activities.VaultUnlockActivity
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Rclone
import ca.pkay.rcloneexplorer.RemoteConfig.ProviderListFragment.Companion.newProviderListConfig
import ca.pkay.rcloneexplorer.RemoteConfig.ProviderListFragment.ProviderSelectedListener
import ca.pkay.rcloneexplorer.RuntimeConfiguration
import ca.pkay.rcloneexplorer.rclone.Provider
import ca.pkay.rcloneexplorer.security.VaultManager
import ca.pkay.rcloneexplorer.util.ThemeEngine
import es.dmoral.toasty.Toasty
import org.json.JSONException


class RemoteConfig : AppCompatActivity(), ProviderSelectedListener {

    private val OUTSTATE_TITLE = "ca.pkay.rcexplorer.remoteConfig.TITLE"
    private val OUTSTATE_PROVIDER = "ca.pkay.rcexplorer.remoteConfig.PROVIDER"
    private var mFragment: Fragment? = null
    private var mCurrentProviderName: String? = null
    private lateinit var mSearchBar: SearchView
    private var mSearchIcon: MenuItem? = null

    companion object {
        const val CONFIG_EDIT_CODE = 139
        const val CONFIG_EDIT_TARGET = "CONFIG_EDIT_TARGET"
    }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(RuntimeConfiguration.attach(this, newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        val themeConfig = ThemeEngine.applyThemeOverlays(this)
        super.onCreate(savedInstanceState)
        ThemeEngine.applySystemBars(this, themeConfig)
        if (VaultManager.isLocked(this)) {
            startActivity(Intent(this, VaultUnlockActivity::class.java))
            finish()
            return
        }
        setContentView(R.layout.activity_remote_config)
        val toolbar = findViewById<Toolbar>(R.id.toolbar)
        setSupportActionBar(toolbar)
        val actionBar = supportActionBar
        if (actionBar != null) {
            actionBar.setDisplayHomeAsUpEnabled(true)
            actionBar.setDisplayShowHomeEnabled(true)
        }

        mSearchBar = findViewById(R.id.search)
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                handleBackAction()
            }
        })
        val fragmentTransaction = supportFragmentManager.beginTransaction()
        if (savedInstanceState != null) {
            mFragment = supportFragmentManager.findFragmentByTag("new config")
                ?: supportFragmentManager.findFragmentByTag("config list")
                ?: newProviderListConfig().also {
                    fragmentTransaction.replace(R.id.flFragment, it, "config list")
                    fragmentTransaction.commit()
                }
            val title = savedInstanceState.getString(OUTSTATE_TITLE)
            if (title != null) {
                supportActionBar?.title = title
            }
            mCurrentProviderName = savedInstanceState.getString(OUTSTATE_PROVIDER)
        } else {
            val shouldEdit = intent.getStringExtra(CONFIG_EDIT_TARGET)
            var startedEdit = false
            if (!shouldEdit.isNullOrEmpty()) {
                val rclone = Rclone(this)
                val config = rclone.getConfig(shouldEdit)
                if (config != null) {
                    try {
                        val type = config["type"]
                        val provider = if (type != null) rclone.getProvider(type) else null
                        if (provider != null) {
                            mCurrentProviderName = provider.name
                            mFragment = DynamicRemoteConfigFragment.newInstance(provider.name, config)
                            fragmentTransaction.replace(R.id.flFragment, getCurrentFragment(), "new config")
                            fragmentTransaction.commit()
                            supportActionBar?.title = provider.getNameCapitalized()
                            startedEdit = true
                        } else {
                            Toasty.error(this, getString(R.string.dynamic_config_unknown_error), Toast.LENGTH_LONG, true).show()
                        }
                    } catch (e: JSONException) {
                        Toasty.error(this, getString(R.string.dynamic_config_unknown_error), Toast.LENGTH_LONG, true).show()
                    }
                } else {
                    Toasty.error(this, getString(R.string.remote_not_found), Toast.LENGTH_LONG, true).show()
                    finish()
                    return
                }
            }
            if (!startedEdit) {
                mFragment = newProviderListConfig()
                fragmentTransaction.replace(R.id.flFragment, getCurrentFragment(), "config list")
                fragmentTransaction.commit()
            }
        }

        mSearchBar.setOnCloseListener {
            toggleSearch(false)
            return@setOnCloseListener true
        }

        mSearchBar.setOnQueryTextListener(object : SearchView.OnQueryTextListener {
            override fun onQueryTextChange(newText: String): Boolean {
                if (isProviderlist()) {
                    (getCurrentFragment() as ProviderListFragment).setSearchterm(newText)
                }
                if (isDynamicRemoteConfigFragment()) {
                    (getCurrentFragment() as DynamicRemoteConfigFragment).setSearchterm(newText)
                }
                return true
            }

            override fun onQueryTextSubmit(query: String): Boolean {
                return true
            }
        })

    }

    override fun onCreateOptionsMenu(menu: Menu?): Boolean {
        menuInflater.inflate(R.menu.remote_config_menu, menu)
        mSearchIcon = menu?.findItem(R.id.app_bar_search);
        return true
    }

    private fun toggleSearch(show: Boolean) {
        if(show) {
            mSearchBar.visibility = View.VISIBLE
            mSearchBar.requestFocus()
            mSearchBar.isFocusable = true
            mSearchBar.isIconified = false
            mSearchBar.requestFocusFromTouch()
            mSearchIcon?.isVisible = false
        } else {
            mSearchBar.setQuery("", false)
            mSearchBar.clearFocus()
            mSearchBar.visibility = View.GONE
            mSearchIcon?.isVisible = true
        }
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        return when (item.itemId) {
            R.id.app_bar_search -> {
                toggleSearch(true)
                true
            }

            else -> super.onOptionsItemSelected(item)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (supportActionBar != null) {
            val title = supportActionBar!!.title
            if (title != null) {
                outState.putString(OUTSTATE_TITLE, title.toString())
            }
        }
        mCurrentProviderName?.let { outState.putString(OUTSTATE_PROVIDER, it) }
    }
    override fun onSupportNavigateUp(): Boolean {
        handleBackAction()
        return true
    }

    private fun handleBackAction() {
        if(mSearchBar.visibility == View.VISIBLE) {
            toggleSearch(false)
            return
        }

        if (mFragment is ProviderListFragment) {
            finish()
        } else if (mFragment is DynamicRemoteConfigFragment) {
            if ((mFragment as DynamicRemoteConfigFragment).isEditConfig()) {
                finish()
            } else {
                startProviderlist(mCurrentProviderName)
            }
        } else {
            startProviderlist()
        }
    }

    override fun onProviderSelected(provider: Provider) {
        toggleSearch(false)
        mCurrentProviderName = provider.name
        mFragment = DynamicRemoteConfigFragment.newInstance(provider.name)
        startConfig(provider)
    }

    private fun startConfig(provider: Provider) {
        val transaction = supportFragmentManager.beginTransaction()
        transaction.replace(R.id.flFragment, getCurrentFragment(), "new config")
        transaction.commit()
        if (supportActionBar != null) {
            supportActionBar!!.title = provider.getNameCapitalized()
        }
    }

    private fun startProviderlist() {
        startProviderlist(null)
    }
    private fun startProviderlist(preselection: String?) {
        mFragment = newProviderListConfig(preselection)
        val fragmentTransaction = supportFragmentManager.beginTransaction()
        fragmentTransaction.replace(R.id.flFragment, getCurrentFragment(), "config list")
        fragmentTransaction.commit()
        if (supportActionBar != null) {
            supportActionBar!!.setTitle(R.string.title_activity_remote_config)
        }
    }

    private fun isProviderlist(): Boolean {
        if (mFragment is ProviderListFragment) {
            return true
        }
        return false
    }
    private fun isDynamicRemoteConfigFragment(): Boolean {
        if (mFragment is DynamicRemoteConfigFragment) {
            return true
        }
        return false
    }


    /**
     * This defauls to the provider list
     */
    private fun getCurrentFragment(): Fragment {
        if(mFragment == null) {
            return newProviderListConfig()
        }
        return mFragment!!
    }
}