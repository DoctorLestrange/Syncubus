package ca.pkay.rcloneexplorer

import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import androidx.preference.PreferenceManager
import ca.pkay.rcloneexplorer.Activities.MainActivity
import ca.pkay.rcloneexplorer.Items.RemoteItem

object AppShortcutsHelper {
    const val APP_SHORTCUT_REMOTE_NAME = "arg_remote_name"

    @JvmStatic
    fun populateAppShortcuts(context: Context, remotes: MutableList<RemoteItem>) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N_MR1) return
        val shortcutManager = context.getSystemService(ShortcutManager::class.java) ?: return

        val sharedPreferences = PreferenceManager.getDefaultSharedPreferences(context)
        val shortcutSet = HashSet<String>()
        val shortcutInfoList = ArrayList<ShortcutInfo>()

        RemoteItem.prepareDisplay(context, remotes)
        for (remoteItem in remotes) {
            if (remoteItem.name.isBlank()) continue
            val label = remoteItem.displayName.ifBlank { remoteItem.name }
            val id = getUniqueIdFromString(remoteItem.name)

            val intent = Intent(Intent.ACTION_MAIN, Uri.EMPTY, context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_CLEAR_TASK
                putExtra(APP_SHORTCUT_REMOTE_NAME, remoteItem.name)
            }

            @Suppress("DEPRECATION")
            val shortcut = ShortcutInfo.Builder(context, id)
                .setShortLabel(label)
                .setIcon(Icon.createWithResource(context, getRemoteIcon(remoteItem.type, remoteItem.isCrypt)))
                .setIntent(intent)
                .build()

            shortcutInfoList.add(shortcut)
            shortcutSet.add(id)
            if (shortcutInfoList.size >= 4) break
        }

        try {
            shortcutManager.setDynamicShortcuts(shortcutInfoList)
            sharedPreferences.edit()
                .putStringSet(context.getString(R.string.shared_preferences_app_shortcuts), shortcutSet)
                .apply()
        } catch (ignored: Exception) {
        }
    }

    @JvmStatic
    fun removeAllAppShortcuts(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N_MR1) return
        val shortcutManager = context.getSystemService(ShortcutManager::class.java) ?: return
        try {
            shortcutManager.removeAllDynamicShortcuts()
        } catch (ignored: Exception) {
        }
        PreferenceManager.getDefaultSharedPreferences(context)
            .edit()
            .remove(context.getString(R.string.shared_preferences_app_shortcuts))
            .apply()
    }

    @JvmStatic
    fun removeAppShortcut(context: Context, remoteName: String) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N_MR1) return
        val sharedPreferences = PreferenceManager.getDefaultSharedPreferences(context)
        val appShortcutIds = sharedPreferences.getStringSet(
            context.getString(R.string.shared_preferences_app_shortcuts),
            emptySet()
        ).orEmpty()
        val id = getUniqueIdFromString(remoteName)
        if (!appShortcutIds.contains(id)) return

        val shortcutManager = context.getSystemService(ShortcutManager::class.java) ?: return
        for (shortcutInfo in shortcutManager.dynamicShortcuts) {
            if (shortcutInfo.id == id) {
                shortcutManager.removeDynamicShortcuts(listOf(shortcutInfo.id))
                return
            }
        }

        val updated = HashSet(appShortcutIds).apply { remove(id) }
        sharedPreferences.edit()
            .putStringSet(context.getString(R.string.shared_preferences_app_shortcuts), updated)
            .apply()
    }

    @JvmStatic
    fun removeAppShortcutIds(context: Context, ids: List<String>) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N_MR1) return
        context.getSystemService(ShortcutManager::class.java)?.removeDynamicShortcuts(ids)
    }

    @JvmStatic
    fun reportAppShortcutUsage(context: Context, remoteName: String?) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N_MR1 || remoteName == null) return
        val appShortcutIds = PreferenceManager.getDefaultSharedPreferences(context)
            .getStringSet(context.getString(R.string.shared_preferences_app_shortcuts), emptySet())
        val id = getUniqueIdFromString(remoteName)
        if (appShortcutIds != null && appShortcutIds.contains(id)) {
            val shortcutManager = context.getSystemService(ShortcutManager::class.java) ?: return
            try {
                shortcutManager.reportShortcutUsed(id)
            } catch (ignored: Exception) {
            }
        }
    }

    @JvmStatic
    @RequiresApi(api = Build.VERSION_CODES.N_MR1)
    fun addRemoteToAppShortcuts(context: Context, remoteItem: RemoteItem, id: String) {
        val shortcutManager = context.getSystemService(ShortcutManager::class.java) ?: return
        val intent = Intent(Intent.ACTION_MAIN, Uri.EMPTY, context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_CLEAR_TASK
            putExtra(APP_SHORTCUT_REMOTE_NAME, remoteItem.name)
        }
        @Suppress("DEPRECATION")
        val shortcut = ShortcutInfo.Builder(context, id)
            .setShortLabel(remoteItem.displayName)
            .setIcon(Icon.createWithResource(context, getRemoteIcon(remoteItem.type, remoteItem.isCrypt)))
            .setIntent(intent)
            .build()
        shortcutManager.addDynamicShortcuts(listOf(shortcut))
    }

    @JvmStatic
    fun isRequestPinShortcutSupported(context: Context): Boolean =
        ShortcutManagerCompat.isRequestPinShortcutSupported(context)

    @JvmStatic
    fun addRemoteToHomeScreen(context: Context, remoteItem: RemoteItem) {
        val id = getUniqueIdFromString(remoteItem.name)
        val intent = Intent(Intent.ACTION_MAIN, Uri.EMPTY, context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_CLEAR_TASK
            putExtra(APP_SHORTCUT_REMOTE_NAME, remoteItem.name)
        }
        @Suppress("DEPRECATION")
        val shortcutInfo = ShortcutInfoCompat.Builder(context, id)
            .setShortLabel(remoteItem.displayName)
            .setIcon(IconCompat.createWithResource(context, getRemoteIcon(remoteItem.type, remoteItem.isCrypt)))
            .setIntent(intent)
            .build()
        ShortcutManagerCompat.requestPinShortcut(context, shortcutInfo, null)
    }

    @JvmStatic
    fun getUniqueIdFromString(s: String): String {
        val hash = StringBuilder()
        for (c in s) {
            hash.append(c.code).append('.')
        }
        return hash.toString()
    }

    private fun getRemoteIcon(remoteType: Int, isCrypt: Boolean): Int {
        if (isCrypt) return R.mipmap.ic_shortcut_lock
        return when (remoteType) {
            RemoteItem.AMAZON_DRIVE, RemoteItem.S3 -> R.mipmap.ic_shortcut_amazon
            RemoteItem.GOOGLE_DRIVE -> R.mipmap.ic_shortcut_drive
            RemoteItem.DROPBOX -> R.mipmap.ic_shortcut_dropbox
            RemoteItem.GOOGLE_CLOUD_STORAGE -> R.mipmap.ic_shortcut_google
            RemoteItem.ONEDRIVE -> R.mipmap.ic_shortcut_onedrive
            RemoteItem.BOX -> R.mipmap.ic_shortcut_box
            RemoteItem.SFTP -> R.mipmap.ic_shortcut_terminal
            RemoteItem.LOCAL -> R.mipmap.ic_shortcut_local
            else -> R.mipmap.ic_shortcut_cloud
        }
    }
}
