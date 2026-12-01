package com.radixtrator.wall_e

import android.content.Context
import android.util.Log
import java.io.File
import java.io.FileWriter
import java.io.RandomAccessFile
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Logger that writes to logcat and to a persistent file for the in-app log viewer.
 *
 * File writes happen on a single background thread, so a log call never touches the disk on the
 * caller's thread (usually the main thread). The file is capped by size on every write, not just
 * at start-up: the wallpaper process can live for weeks.
 */
object AppLogger {

    private const val TAG = "WallE"
    private const val LOG_FILE_NAME = "wall_e_debug.log"

    /** When the file grows past this, it is cut back to its newest [KEEP_AFTER_TRIM] bytes. */
    private const val MAX_LOG_SIZE = 2L * 1024 * 1024
    private const val KEEP_AFTER_TRIM = 1L * 1024 * 1024

    /** How long an error line may hold up its caller so it survives an imminent crash. */
    private const val ERROR_FLUSH_TIMEOUT_MS = 250L

    @Volatile private var logFile: File? = null

    /** Approximate file size, tracked so a write does not need a stat. Writer thread only. */
    private var approxSize = -1L

    private val writer: ExecutorService = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "walley-log").apply {
            isDaemon = true
            priority = Thread.MIN_PRIORITY
        }
    }

    // SimpleDateFormat is not thread-safe; only the writer thread formats with it.
    private val timestampFormat = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US)

    fun init(context: Context) {
        if (logFile != null) return
        synchronized(this) {
            if (logFile != null) return
            try {
                logFile = File(context.cacheDir, LOG_FILE_NAME)
                d("AppLogger initialized")
            } catch (e: Exception) {
                Log.e(TAG, "Failed to initialize AppLogger", e)
            }
        }
    }

    /**
     * A stable, short stand-in for an image URI, so the log shows which picture without saying
     * where it lives or what it is called.
     */
    fun redact(uri: String?): String =
        if (uri == null) "null" else "img#" + Integer.toHexString(uri.hashCode())

    fun d(message: String) {
        // Debug logs only go to logcat, not to file (to reduce spam)
        Log.d(TAG, message)
    }

    fun i(message: String) {
        log("I", message)
    }

    fun w(message: String) {
        log("W", message)
    }

    fun e(message: String, throwable: Throwable? = null) {
        log("E", message, throwable)
    }

    private fun log(level: String, message: String, throwable: Throwable? = null) {
        when (level) {
            "I" -> Log.i(TAG, message)
            "W" -> Log.w(TAG, message)
            "E" -> if (throwable != null) Log.e(TAG, message, throwable) else Log.e(TAG, message)
        }

        val file = logFile ?: return
        val now = System.currentTimeMillis()
        val trace = throwable?.let { Log.getStackTraceString(it) }

        val future = try {
            writer.submit {
                val line = buildString {
                    append('[').append(timestampFormat.format(Date(now))).append("] ")
                    append(level).append('/').append(TAG).append(": ").append(message).append('\n')
                    if (trace != null) append(trace).append('\n')
                }
                append(file, line)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to queue log line", e)
            return
        }

        // Errors are often the last thing logged before the process dies (the crash handler
        // logs through here), so give them a brief chance to reach the disk.
        if (level == "E") {
            try {
                future.get(ERROR_FLUSH_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            } catch (_: Exception) {
                // Timed out or failed; the line is still queued.
            }
        }
    }

    /** Writer thread only. */
    private fun append(file: File, line: String) {
        try {
            if (approxSize < 0) approxSize = if (file.exists()) file.length() else 0L
            if (approxSize > MAX_LOG_SIZE) trim(file)
            FileWriter(file, true).use { it.append(line) }
            approxSize += line.length
        } catch (e: Exception) {
            Log.e(TAG, "Failed to write to log file", e)
            approxSize = -1L
        }
    }

    /** Cuts the file back to its newest [KEEP_AFTER_TRIM] bytes. Writer thread only. */
    private fun trim(file: File) {
        try {
            val length = file.length()
            if (length <= KEEP_AFTER_TRIM) {
                approxSize = length
                return
            }
            val tail = ByteArray(KEEP_AFTER_TRIM.toInt())
            RandomAccessFile(file, "r").use { raf ->
                raf.seek(length - KEEP_AFTER_TRIM)
                raf.readFully(tail)
            }
            // Start on a line boundary so the viewer never shows half a line.
            val firstNewline = tail.indexOf('\n'.code.toByte())
            val start = if (firstNewline in 0 until tail.size - 1) firstNewline + 1 else 0
            file.outputStream().use { it.write(tail, start, tail.size - start) }
            approxSize = (tail.size - start).toLong()
        } catch (e: Exception) {
            Log.e(TAG, "Failed to trim log file", e)
            file.delete()
            approxSize = 0L
        }
    }

    fun getLogFile(): File? = logFile

    fun clearLogs() {
        val file = logFile ?: return
        writer.execute {
            try {
                file.delete()
                file.createNewFile()
                approxSize = 0L
            } catch (e: Exception) {
                Log.e(TAG, "Failed to clear logs", e)
            }
        }
        d("Logs cleared")
    }
}
