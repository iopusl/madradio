package com.radiostream.service

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Records a radio stream to disk: the whole session goes to a single file named by
 * date/time. (Song-by-song splitting was removed deliberately — it amounts to stream
 * ripping, which the stations can't condone.)
 *
 * The recorder opens its OWN connection (separate from playback) and requests ICY
 * metadata (`Icy-MetaData: 1`) so it can strip the interleaved metadata out of the
 * saved audio, leaving a clean stream.
 */
class StreamRecorder(private val outputDir: File) {

    @Volatile
    var isRecording: Boolean = false
        private set

    @Volatile
    var lastError: String? = null
        private set

    private var job: Job? = null

    private var currentOut: FileOutputStream? = null
    private var currentFile: File? = null
    private val savedFiles = mutableListOf<File>()

    fun start(url: String, userAgent: String, scope: CoroutineScope) {
        if (isRecording) return
        isRecording = true
        lastError = null
        savedFiles.clear()

        job = scope.launch(Dispatchers.IO) {
            var connection: HttpURLConnection? = null
            try {
                connection = (URL(url).openConnection() as HttpURLConnection).apply {
                    setRequestProperty("User-Agent", userAgent)
                    setRequestProperty("Icy-MetaData", "1")
                    setRequestProperty("Accept", "*/*")
                    connectTimeout = 15000
                    readTimeout = 15000
                }
                val code = connection.responseCode
                if (code !in 200..299) {
                    lastError = "HTTP $code"
                    FileLogger.warn("Recorder: HTTP $code, aborting")
                    return@launch
                }

                val ext = extensionFor(connection.contentType)
                val metaInt = connection.getHeaderField("icy-metaint")?.toIntOrNull() ?: 0
                val input = connection.inputStream
                FileLogger.log("Recorder: started metaInt=$metaInt ext=$ext")

                openFile("rec_${timestamp()}", ext)
                if (metaInt > 0) {
                    readWithIcy(input, metaInt, this)
                } else {
                    val buf = ByteArray(BUFFER)
                    while (isRecording && isActive) {
                        val n = input.read(buf)
                        if (n == -1) break
                        currentOut?.write(buf, 0, n)
                    }
                }
            } catch (e: Exception) {
                lastError = e.message
                FileLogger.error("Recorder failed", e)
            } finally {
                closeCurrent()
                try { connection?.disconnect() } catch (_: Exception) {}
                isRecording = false
                FileLogger.log("Recorder: stopped, ${savedFiles.size} file(s) saved")
            }
        }
    }

    fun stop() {
        isRecording = false
        job?.cancel()
        job = null
    }

    fun savedFileCount(): Int = savedFiles.size

    // --- internals ---

    private fun readWithIcy(
        input: InputStream,
        metaInt: Int,
        scope: CoroutineScope
    ) {
        val buf = ByteArray(BUFFER)
        var until = metaInt

        while (isRecording && scope.isActive) {
            val toRead = minOf(buf.size, until)
            val n = input.read(buf, 0, toRead)
            if (n == -1) break
            currentOut?.write(buf, 0, n)
            until -= n

            if (until == 0) {
                val lenByte = input.read()
                if (lenByte == -1) break
                val metaLen = lenByte * 16
                // Skip the metadata block so it never lands in the audio file.
                if (metaLen > 0 && readExact(input, metaLen) == null) break
                until = metaInt
            }
        }
    }

    private fun readExact(input: InputStream, len: Int): ByteArray? {
        val out = ByteArray(len)
        var off = 0
        while (off < len) {
            val n = input.read(out, off, len - off)
            if (n == -1) return null
            off += n
        }
        return out
    }

    private fun openFile(baseName: String, ext: String) {
        val f = File(outputDir, "$baseName.$ext")
        currentFile = f
        currentOut = FileOutputStream(f)
        savedFiles.add(f)
    }

    private fun closeCurrent() {
        try { currentOut?.flush(); currentOut?.close() } catch (_: Exception) {}
        // Drop a zero-byte file (e.g. opened then immediately stopped).
        currentFile?.let {
            if (it.exists() && it.length() == 0L) {
                it.delete()
                savedFiles.remove(it)
            }
        }
        currentOut = null
        currentFile = null
    }

    private fun timestamp(): String =
        SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US).format(Date())

    private fun extensionFor(contentType: String?): String = when {
        contentType == null -> "mp3"
        contentType.contains("aac", true) -> "aac"
        contentType.contains("ogg", true) -> "ogg"
        else -> "mp3"
    }

    companion object {
        private const val BUFFER = 16384
    }
}
