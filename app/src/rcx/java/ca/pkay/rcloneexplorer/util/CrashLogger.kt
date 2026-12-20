package ca.pkay.rcloneexplorer.util

import android.app.Application
import android.content.Context
import android.os.Build
import android.text.TextUtils
import ca.pkay.rcloneexplorer.BuildConfig
import com.microsoft.appcenter.AppCenter
import com.microsoft.appcenter.analytics.Analytics
import com.microsoft.appcenter.crashes.Crashes
import com.microsoft.appcenter.crashes.ingestion.models.ErrorAttachmentLog
import java.io.IOException
import java.util.Random
import java.util.UUID

object CrashLogger {
    private const val PROP_BOARD = "board"
    private const val PROP_ABI = "abi"
    private const val PROP_DEVICE = "device"
    private const val PROP_NLD = "native_dir"
    private const val PROP_PACK_LENGTH = 64
    private var nativeLibraryDir: String = ""
    private val k: Int = BuildConfig.VERSION_NAME.hashCode()
    private val s: String = BuildConfig.CLI

    private fun m(s: String): Long = UUID.fromString(s).mostSignificantBits
    private fun l(s: String): Long = UUID.fromString(s).leastSignificantBits

    @JvmStatic
    fun initCrashLogging(context: Context) {
        val appCtx = context.applicationContext
        if (appCtx is Application) {
            AppCenter.start(appCtx, generateReportId(s), Analytics::class.java, Crashes::class.java)
            nativeLibraryDir = appCtx.applicationInfo.nativeLibraryDir
        }
    }

    @JvmStatic
    fun logNonFatal(tag: String, message: String, e: Throwable) {
        val properties = HashMap<String, String>()
        val attachments = ArrayList<ErrorAttachmentLog>()
        properties["tag"] = tag
        if (message.length >= PROP_PACK_LENGTH) {
            properties["message"] = "see attachment message.txt"
            attachments.add(ErrorAttachmentLog.attachmentWithText(message, "message.txt"))
        } else {
            properties["message"] = message
        }
        if (e is IOException && e.message?.contains("librclone.so") == true) {
            attachHwStats(properties)
        }
        Crashes.trackError(e, properties, attachments)
    }

    private fun attachHwStats(properties: MutableMap<String, String>) {
        properties[PROP_ABI] = TextUtils.join("; ", Build.SUPPORTED_ABIS)
        properties[PROP_NLD] = nativeLibraryDir
        properties[PROP_BOARD] = Build.BOARD
        properties[PROP_DEVICE] = Build.DEVICE
    }

    private fun generateReportId(sourceId: String): String {
        val r = Random(k.toLong())
        return UUID(m(sourceId) xor r.nextLong(), r.nextLong() xor l(sourceId)).toString()
    }
}
