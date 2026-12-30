package ca.pkay.rcloneexplorer.notifications.support

import android.content.Context
import android.text.format.Formatter
import android.util.Log
import ca.pkay.rcloneexplorer.R
import org.json.JSONObject
import java.util.concurrent.TimeUnit

class StatusObject(var mContext: Context){

    private val TAG = "StatusObject"
    private val MAX_ERROR_LIST_SIZE = 50
    private val MAX_ERROR_TEXT_CHARS = 4096

    @Volatile
    var notificationPercent: Int = 0
    @Volatile
    var notificationContent: String = ""
    @Volatile
    var notificationBigText = ArrayList<String>()
    var mErrorList = ArrayList<ErrorObject>()
    var mStats = JSONObject()
    var mLogline = JSONObject()

    @Volatile
    var estimatedAverageSpeed = 0L
    @Volatile
    var lastItemAverageSpeed = 0L

    fun getSpeed(): String {
        return Formatter.formatFileSize(mContext, mStats.optLong("speed", 0)) + "/s"
    }

    /**
     * This function is off by a bit. Afaik rclone calculates the average speed per file,
     * while we calculate the average speed overall. This means this estimate is likely a bit lower
     * than the real world speeds.
     * It also includes the time rclone requires to check the file after transfer, so it does not
     * reflect actual network speeds.
     */
    fun getEstimatedAverageSpeed(): String {
        return Formatter.formatFileSize(mContext, estimatedAverageSpeed) + "/s"
    }

    fun getLastItemAverageSpeed(): String {
        return Formatter.formatFileSize(mContext, lastItemAverageSpeed) + "/s"
    }

    fun getSize(): String {
        return Formatter.formatFileSize(mContext, mStats.optLong("bytes", 0))
    }

    fun getTotalSize(): String {
        return Formatter.formatFileSize(mContext, mStats.optLong("totalBytes", 0))
    }

    fun getPercentage(): Double {
        val total = mStats.optLong("totalBytes", 0)
        if (total <= 0L) return 0.0
        return (mStats.optLong("bytes", 0).toDouble() / total * 100.0).coerceIn(0.0, 100.0)
    }

    fun getTransfers(): Int {
        return mStats.optInt("transfers", 0)
    }

    fun getTotalTransfers(): Int {
        return mStats.optInt("totalTransfers", 0)
    }

    fun getDeletions(): Int {
        return mStats.optInt("deletes", 0) + mStats.optInt("deletedDirs", 0)
    }

    fun getErrorMessage(): String {
        val level = mLogline.optString("level")
        if (mLogline.has("msg") && (level == "error" || level == "critical")) {
            return mLogline.optString("msg", "")
        }
        return ""
    }

    fun getErrorObject(): String {
        val level = mLogline.optString("level")
        if (mLogline.has("msg") && (level == "error" || level == "critical")) {
            return mLogline.optString("object", "")
        }
        return ""
    }

    @Synchronized
    fun parseLoglineToStatusObject(logLine: JSONObject) {
        if (logLine.optString("level") == "error" || logLine.optString("level") == "critical") {
            mLogline = logLine

            val error = ErrorObject(getErrorObject(), getErrorMessage())
            ca.pkay.rcloneexplorer.util.FLog.e(
                TAG,
                "Transfer error: %s",
                ca.pkay.rcloneexplorer.security.SecurityUtils.redactSensitiveText(error.mErrorMessage)
            )
            if (mErrorList.size < MAX_ERROR_LIST_SIZE) {
                mErrorList.add(error)
            }
        }

        if(logLine.has("stats")) {
            val prevPercent = notificationPercent
            val prevContent = notificationContent
            clearObject()
            mLogline = logLine
            mStats = mLogline.getJSONObject("stats")

            val transferringArr = mStats.optJSONArray("transferring")
            val hasActiveTransfers = (transferringArr != null && transferringArr.length() > 0) ||
                mStats.optLong("bytes", 0L) > 0L

            // Only show "checking" mode when nothing is actively transferring yet.
            val checks = mStats.optJSONArray("checking")
            if (!hasActiveTransfers && checks != null && checks.length() > 0) {
                val filename = checks.optString(0, "")
                if (filename.isNotEmpty()) {
                    notificationBigText.add(
                        String.format(
                            mContext.getString(R.string.sync_notification_elapsed),
                            prettyPrintDuration(mStats.optInt("elapsedTime", 0))
                        )
                    )
                    notificationBigText.add(
                        String.format(
                            mContext.getString(R.string.sync_notification_file_checking),
                            filename
                        )
                    )
                    notificationContent = filename
                    return
                } else {
                    notificationContent = prevContent
                    notificationPercent = prevPercent
                }
            }

            if (transferringArr != null && transferringArr.length() > 0) {
                val transferring = transferringArr.optJSONObject(0)
                if (transferring != null) {
                    lastItemAverageSpeed = transferring.optLong("speedAvg", 0)
                }

                val divisor = mStats.optInt("elapsedTime", 0)
                estimatedAverageSpeed = if(divisor != 0) {
                    mStats.optLong("bytes", 0) / divisor
                } else {
                    0
                }
            }

            val speed = getSpeed()
            val size = getSize()
            val allsize = getTotalSize()
            val percent: Double = getPercentage()

        val etaSeconds = if (mStats.isNull("eta")) -1 else mStats.optInt("eta", -1)
            notificationContent = String.format(
                mContext.getString(R.string.sync_notification_short),
                size,
                allsize,
                prettyPrintDuration(etaSeconds)
            )
            notificationBigText.clear()
            notificationBigText.add(
                String.format(
                    mContext.getString(R.string.sync_notification_transferred),
                    size,
                    allsize
                )
            )

            if (getDeletions() > 0) {
                notificationBigText.add(
                        String.format(
                                mContext.getString(R.string.sync_notification_deletions),
                                getDeletions().toString()
                        )
                )
            }

            notificationBigText.add(
                String.format(
                    mContext.getString(R.string.sync_notification_speed),
                    speed
                )
            )

            notificationBigText.add(
                String.format(
                    mContext.getString(R.string.sync_notification_remaining),
                    prettyPrintDuration(etaSeconds)
                )
            )
            if (mStats.optInt("errors", 0) > 0) {
                notificationBigText.add(
                    String.format(
                        mContext.getString(R.string.sync_notification_errors),
                        mStats.optInt("errors", 0).toString()
                    )
                )
            }

            notificationBigText.add(
                String.format(
                    mContext.getString(R.string.sync_notification_elapsed),
                    prettyPrintDuration(mStats.optInt("elapsedTime", 0))
                )
            )

            val transfers = mStats.optJSONArray("transferring")
            if (transfers != null && transfers.length() > 0) {
                val transferObject = transfers.optJSONObject(0)
                val filename = transferObject?.optString("name", "") ?: ""
                if (filename.isNotEmpty()) {
                    notificationBigText.add(String.format(
                        mContext.getString(R.string.sync_notification_file_syncing),
                        filename
                    ))
                }
            }

            notificationPercent = percent.toInt()
        }
    }

    @Synchronized
    fun clearObject() {
        notificationPercent = 0
        notificationContent = ""
        notificationBigText = ArrayList<String>()
        mLogline = JSONObject()
    }

    @Synchronized
    fun printErrors(){
        mErrorList.forEach {
            ca.pkay.rcloneexplorer.util.FLog.e(
                TAG,
                "Transfer error: %s",
                ca.pkay.rcloneexplorer.security.SecurityUtils.redactSensitiveText(it.mErrorMessage)
            )
        }
    }

    @Synchronized
    fun getAllErrorMessages(): String {
        val sb = StringBuilder()
        val prefix = mContext.getString(R.string.status_offendingfile)
        for (it in mErrorList) {
            if (sb.length >= MAX_ERROR_TEXT_CHARS) break
            sb.append(it.mErrorMessage).append('\n')
                .append(prefix).append(it.mErrorObject).append('\n')
        }
        return if (sb.length > MAX_ERROR_TEXT_CHARS) sb.substring(0, MAX_ERROR_TEXT_CHARS) else sb.toString()
    }

    @Synchronized
    override fun toString(): String {
        return "StatusObject(getPercentage=${getPercentage()}, getSpeed=${getSpeed()}, getEstimatedAverageSpeed=${getEstimatedAverageSpeed()}, getLastItemAverageSpeed=${getLastItemAverageSpeed()}, getSize=${getSize()}, getTotalSize=${getTotalSize()}, getTransfers=${getTransfers()}, getTotalTransfers=${getTotalTransfers()}, getErrorMessage=${getErrorMessage()}, getDeletions=${getDeletions()})"
    }


    private fun prettyPrintDuration(secondDuration: Int): String {
        if (secondDuration < 0) return "-"
        var duration = secondDuration.toLong()
        val days = TimeUnit.SECONDS.toDays(duration).toInt()
        duration -= (days * 60 * 60 * 24)
        val hours = TimeUnit.SECONDS.toHours(duration).toInt()
        duration -= (hours * 60 * 60)
        val minutes = TimeUnit.SECONDS.toMinutes(duration).toInt()
        duration -= (minutes * 60)
        val seconds = TimeUnit.SECONDS.toSeconds(duration).toInt()

        var daysText = mContext.resources.getQuantityString(R.plurals.modern_prettyprint_duration_d, days, days)
        var hoursText = mContext.resources.getQuantityString(R.plurals.modern_prettyprint_duration_h, hours, hours)
        var minutesText = mContext.resources.getQuantityString(R.plurals.modern_prettyprint_duration_m, minutes, minutes)
        val secondsText = mContext.resources.getQuantityString(R.plurals.modern_prettyprint_duration_s, seconds, seconds)

        if (days > 0) {
            daysText = "$daysText, "
        } else {
            daysText = ""
        }

        if (hours > 0) {
            hoursText = "$hoursText, "
        } else {
            hoursText = ""
        }

        if (minutes > 0) {
            minutesText = "$minutesText, "
        } else {
            minutesText = ""
        }

        //if the time is longer than an hour, dont show seconds
        return if (60*60 < secondDuration) {
            "$daysText$hoursText$minutesText".trimEnd(',', ' ')
        } else {
            "$daysText$hoursText$minutesText$secondsText".trimEnd(',', ' ')
        }
    }
}