package ca.pkay.rcloneexplorer.Items

import android.content.Context
import ca.pkay.rcloneexplorer.R

object SyncDirectionObject {
    const val SYNC_LOCAL_TO_REMOTE = 1
    const val SYNC_REMOTE_TO_LOCAL = 2
    const val COPY_LOCAL_TO_REMOTE = 3
    const val COPY_REMOTE_TO_LOCAL = 4

    // The first time a bidirectional sync is used, it has to use --resync. https://rclone.org/bisync/
    const val SYNC_BIDIRECTIONAL_INITIAL = 5
    const val SYNC_BIDIRECTIONAL = 6

    @JvmStatic
    fun getOptionsArray(context: Context): Array<String> =
        context.resources.getStringArray(R.array.sync_direction_array)
}
