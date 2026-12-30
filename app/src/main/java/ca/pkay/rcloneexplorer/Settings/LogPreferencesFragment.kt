package ca.pkay.rcloneexplorer.Settings

import android.content.SharedPreferences
import android.os.Bundle
import android.os.Process
import android.widget.Toast
import androidx.preference.Preference
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.PreferenceManager
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.util.FLog
import de.felixnuesse.extract.extensions.tag
import de.felixnuesse.extract.settings.preferences.ButtonPreference
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader
import java.util.regex.Pattern


class LogPreferencesFragment : PreferenceFragmentCompat() {

    private lateinit var sharedPreferences: SharedPreferences

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        setPreferencesFromResource(R.xml.settings_logging_preferences, rootKey)
        sharedPreferences = PreferenceManager.getDefaultSharedPreferences(requireContext())
        requireActivity().title = getString(R.string.logging_settings_header)

        val sigkill = findPreference<Preference>("TempKeySigquit") as ButtonPreference
        sigkill.setButtonText(getString(R.string.pref_send_sigquit_button))
        sigkill.setButtonOnClick {
            sigquitAll()
        }

    }


    private fun sigquitAll() {
        val ctx = context ?: return
        Toast.makeText(ctx, "Syncubus: Stopping everything", Toast.LENGTH_LONG).show()
        Thread({
            var process: java.lang.Process? = null
            try {
                process = Runtime.getRuntime().exec("ps")
                val errDrainer = Thread {
                    try {
                        process.errorStream.use { s ->
                            val buf = ByteArray(1024)
                            while (s.read(buf) != -1) {
                            }
                        }
                    } catch (_: IOException) {
                    }
                }.apply { isDaemon = true; start() }
                val output = StringBuilder()
                BufferedReader(InputStreamReader(process.inputStream)).use { reader ->
                    var line: String?
                    while (reader.readLine().also { line = it } != null) {
                        output.append('\n').append(line)
                    }
                }
                process.waitFor()
                errDrainer.join(500)

                val regex = "^\\S+\\s+(\\d+)\\s+.*librclone.*$"
                val pattern = Pattern.compile(regex, Pattern.MULTILINE)
                val matcher = pattern.matcher(output.toString())

                while (matcher.find()) {
                    val pid = matcher.group(1)?.toIntOrNull() ?: continue
                    FLog.i(tag(), "SIGQUIT to process pid=%s", pid)
                    Process.sendSignal(pid, Process.SIGNAL_QUIT)
                }
                Thread.sleep(300)
                Process.killProcess(Process.myPid())
            } catch (e: IOException) {
                FLog.e(tag(), "Error executing shell commands", e)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                FLog.e(tag(), "Error executing shell commands", e)
            } finally {
                process?.destroy()
            }
        }, "syncubus-sigquit").start()
    }
}