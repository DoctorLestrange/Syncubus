package ca.pkay.rcloneexplorer

import androidx.annotation.IntDef
import ca.pkay.rcloneexplorer.util.FLog
import java.io.EOFException
import java.io.IOException
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.io.PrintWriter
import java.util.Collections
import java.util.LinkedList
import java.util.concurrent.TimeoutException

/**
 * Run a process using interactive interfaces
 */
class InteractiveRunner(
    startingStep: Step,
    errorHandler: ErrorHandler,
    private val process: Process
) {
    private val runner: Thread = StepRunner(process, startingStep, errorHandler)

    fun runSteps() {
        runner.start()
    }

    fun forceStop() {
        runner.interrupt()
        process.destroy()
    }

    open class Step(
        val trigger: String,
        @TriggerType val matchType: Int,
        @StreamType val streamType: Int,
        val action: Action
    ) {
        private val followingSteps = LinkedList<Step>()

        constructor(trigger: String, action: Action) : this(trigger, ENDS_WITH, INTERLEAVED, action)

        constructor(trigger: String, action: String) : this(trigger, ENDS_WITH, INTERLEAVED, StringAction(action))

        fun addFollowing(step: Step): Step {
            followingSteps.add(step)
            return step
        }

        fun addFollowing(trigger: String, action: String): Step =
            addFollowing(Step(trigger, StringAction(action)))

        fun addFollowing(trigger: String, action: String, @StreamType streamType: Int): Step =
            addFollowing(Step(trigger, ENDS_WITH, streamType, StringAction(action)))

        val following: List<Step>
            get() = Collections.unmodifiableList(followingSteps)

        open fun getTimeout(): Long = 10_000L

        @Retention(AnnotationRetention.SOURCE)
        @IntDef(CONTAINS, ENDS_WITH)
        annotation class TriggerType

        @Retention(AnnotationRetention.SOURCE)
        @IntDef(STDOUT, STDERR, INTERLEAVED)
        annotation class StreamType

        companion object {
            const val CONTAINS = 0
            const val ENDS_WITH = 1
            const val STDOUT = 1
            const val STDERR = 2
            const val INTERLEAVED = 3
        }
    }

    interface Action {
        fun onTrigger(cliBuffer: String)
        fun getInput(): String
    }

    class StringAction(private val action: String) : Action {
        override fun onTrigger(cliBuffer: String) {}
        override fun getInput(): String = action
    }

    fun interface ErrorHandler {
        fun onError(exception: Exception)
    }

    internal class StepRunner(
        private val process: Process,
        private val firstStep: Step,
        private val errorHandler: ErrorHandler
    ) : Thread() {

        override fun run() {
            var bufferContent: String? = null
            var currentSteps: List<Step> = listOf(firstStep)

            try {
                InputStreamReader(process.inputStream).use { stdout ->
                    InputStreamReader(process.errorStream).use { stderr ->
                        PrintWriter(OutputStreamWriter(process.outputStream)).use { stdin ->
                            val buffer = CharArray(256)
                            var bufPos = 0

                            while (!isInterrupted) {
                                var streamType = currentSteps[0].streamType
                                for (step in currentSteps) {
                                    if (step.streamType != streamType) {
                                        streamType = Step.INTERLEAVED
                                        break
                                    }
                                }

                                val timeout = currentSteps[0].getTimeout()
                                readChar(buffer, bufPos, streamType, timeout, stdout, stderr)
                                bufPos++
                                bufferContent = if (bufPos != buffer.size) {
                                    String(buffer, bufPos, buffer.size - bufPos) + String(buffer, 0, bufPos)
                                } else {
                                    String(buffer)
                                }

                                val content = bufferContent!!
                                if (content.endsWith("\n")) {
                                    val index = content.lastIndexOf('\n', content.length - 2).coerceAtLeast(0)
                                    FLog.d(TAG, "rclone: %s", content.substring(index))
                                }

                                val matchedStep = matchToTriggers(content, currentSteps)
                                if (matchedStep != null) {
                                    FLog.d(TAG, "run: Match for Step on '%s'", matchedStep.trigger)
                                    val action = matchedStep.action
                                    action.onTrigger(content)
                                    val inputStr = action.getInput()
                                    FLog.d(TAG, "run: entering <redacted>")
                                    stdin.println(inputStr)
                                    stdin.flush()
                                    // Clear ring buffer so sent input is never re-matched as CLI output.
                                    buffer.fill('\u0000')
                                    bufPos = 0
                                    currentSteps = matchedStep.following
                                    if (currentSteps.isEmpty()) {
                                        FLog.d(TAG, "Run script finished")
                                        break
                                    }
                                    continue
                                }
                                if (bufPos >= buffer.size) {
                                    bufPos = 0
                                }
                            }
                        }
                    }
                }
            } catch (e: IOException) {
                process.destroy()
                makeDebugReport(bufferContent, currentSteps, e)
                errorHandler.onError(e)
            } catch (e: TimeoutException) {
                process.destroy()
                makeDebugReport(bufferContent, currentSteps, e)
                errorHandler.onError(e)
            } catch (e: RuntimeException) {
                process.destroy()
                makeDebugReport(bufferContent, currentSteps, e)
                errorHandler.onError(e)
            }
        }

        fun matchToTriggers(bufferContent: String, currentSteps: List<Step>): Step? {
            for (step in currentSteps) {
                val isMatch = when (step.matchType) {
                    Step.ENDS_WITH -> bufferContent.endsWith(step.trigger)
                    Step.CONTAINS -> bufferContent.contains(step.trigger)
                    else -> false
                }
                if (isMatch) return step
            }
            return null
        }

        private fun makeDebugReport(bufferContent: String?, currentSteps: List<Step>?, e: Exception) {
            if (bufferContent != null) {
                val sb = StringBuilder()
                if (currentSteps != null) {
                    for (step in currentSteps) {
                        sb.append(" - '").append(step.trigger).append('\'')
                    }
                } else {
                    sb.append("(none)")
                }
                FLog.e(TAG, "run: transcript: \n%s\n active triggers:\n%s", e, bufferContent, sb)
            } else {
                FLog.e(TAG, "run: (no transcript)", e)
            }
        }

        @Throws(IOException::class, TimeoutException::class)
        private fun readChar(
            buffer: CharArray,
            pos: Int,
            @Step.StreamType streamType: Int,
            timeout: Long,
            stdout: InputStreamReader,
            stderr: InputStreamReader
        ) {
            when (streamType) {
                Step.STDOUT -> buffer[pos] = readWithTimeout(stdout, timeout)
                Step.STDERR -> buffer[pos] = readWithTimeout(stderr, timeout)
                Step.INTERLEAVED -> buffer[pos] = readInterleavedWithTimeout(stdout, stderr, timeout)
            }
        }

        @Throws(IOException::class, TimeoutException::class)
        private fun readInterleavedWithTimeout(
            stdout: InputStreamReader,
            stderr: InputStreamReader,
            initialTimeout: Long
        ): Char {
            // Alternate priority so noisy stderr cannot starve stdout prompts.
            var preferStdout = true
            var timeout = initialTimeout
            while (timeout > 0L) {
                val first = if (preferStdout) stdout else stderr
                val second = if (preferStdout) stderr else stdout
                preferStdout = !preferStdout
                if (first.ready()) return readNonEofChar(first)
                if (second.ready()) return readNonEofChar(second)
                if (!isProcessAlive()) {
                    throw EOFException("CLI process exited unexpectedly")
                }
                val startedAt = System.currentTimeMillis()
                try {
                    sleep(50L)
                } catch (e: InterruptedException) {
                    Thread.currentThread().interrupt()
                    throw IOException("Interactive runner interrupted", e)
                }
                timeout -= System.currentTimeMillis() - startedAt
            }
            throw TimeoutException("Could not read char from CLI")
        }

        private fun isProcessAlive(): Boolean = try {
            process.exitValue()
            false
        } catch (_: IllegalThreadStateException) {
            true
        }

        @Throws(IOException::class)
        private fun readNonEofChar(reader: InputStreamReader): Char {
            val ch = reader.read()
            if (ch == -1) throw EOFException("Unexpected EOF from CLI process")
            return ch.toChar()
        }

        @Throws(IOException::class, TimeoutException::class)
        private fun readWithTimeout(reader: InputStreamReader, initialTimeout: Long): Char {
            var timeout = initialTimeout
            while (timeout > 0L) {
                if (reader.ready()) {
                    return readNonEofChar(reader)
                }
                if (!isProcessAlive()) {
                    throw EOFException("CLI process exited unexpectedly")
                }
                val startedAt = System.currentTimeMillis()
                try {
                    sleep(50L)
                } catch (e: InterruptedException) {
                    Thread.currentThread().interrupt()
                    throw IOException("Interactive runner interrupted", e)
                }
                timeout -= System.currentTimeMillis() - startedAt
            }
            throw TimeoutException("Could not read char from CLI")
        }
    }

    companion object {
        private const val TAG = "InteractiveRunner"
    }
}
