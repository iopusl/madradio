package com.radiostream.service

import android.content.Context
import android.util.Log
import java.io.File
import java.io.FileWriter
import java.io.PrintWriter
import java.io.RandomAccessFile
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Simple append-only file logger so we can debug issues that happen when the
 * device isn't tethered to a PC (e.g. Android Auto failures in the car).
 *
 * Log file location:
 *   /sdcard/Android/data/com.radiostream/files/madradio.log
 */
object FileLogger {
    private const val TAG = "MadRadio"
    private const val LOG_FILENAME = "madradio.log"
    private const val MAX_BYTES = 512 * 1024L
    private const val TAIL_BYTES = 64 * 1024L
    private val timeFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)

    @Volatile
    private var logFile: File? = null

    fun init(context: Context) {
        if (logFile != null) return
        try {
            val dir = context.getExternalFilesDir(null) ?: context.filesDir
            val file = File(dir, LOG_FILENAME)
            logFile = file
            log("---- MadRadio log opened ----")
            log("Log file path: ${file.absolutePath}")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to init file logger", e)
        }
    }

    fun log(message: String) {
        Log.d(TAG, message)
        write("INFO", message)
    }

    fun warn(message: String) {
        Log.w(TAG, message)
        write("WARN", message)
    }

    fun error(message: String, throwable: Throwable? = null) {
        Log.e(TAG, message, throwable)
        val full = if (throwable != null) {
            val sw = StringWriter()
            throwable.printStackTrace(PrintWriter(sw))
            "$message\n$sw"
        } else {
            message
        }
        write("ERROR", full)
    }

    /** The last [maxLines] log lines, reading only the end of the file. */
    @Synchronized
    fun tail(maxLines: Int): List<String> {
        val file = logFile?.takeIf { it.exists() } ?: return emptyList()
        return try {
            RandomAccessFile(file, "r").use { raf ->
                val start = maxOf(0L, raf.length() - TAIL_BYTES)
                raf.seek(start)
                val bytes = ByteArray((raf.length() - start).toInt())
                raf.readFully(bytes)
                val lines = String(bytes, Charsets.UTF_8).trimEnd().lines()
                // Starting mid-file means the first line is probably cut off.
                (if (start > 0) lines.drop(1) else lines).takeLast(maxLines)
            }
        } catch (e: Exception) {
            Log.e(TAG, "FileLogger tail failed", e)
            emptyList()
        }
    }

    @Synchronized
    private fun write(level: String, message: String) {
        val file = logFile ?: return
        try {
            if (file.exists() && file.length() > MAX_BYTES) {
                val backup = File(file.parentFile, "$LOG_FILENAME.1")
                if (backup.exists()) backup.delete()
                file.renameTo(backup)
            }
            FileWriter(file, true).use { fw ->
                val ts = timeFormat.format(Date())
                fw.append("[$ts] $level: $message\n")
            }
        } catch (e: Exception) {
            Log.e(TAG, "FileLogger write failed", e)
        }
    }
}
