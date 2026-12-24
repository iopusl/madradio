package com.radiostream

import android.content.ClipData
import android.content.ClipboardManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.radiostream.databinding.ActivityDebugBinding
import com.radiostream.service.FileLogger
import com.radiostream.service.RadioPlaybackService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Live playback state plus the end of the log, so problems can be checked without a PC. */
class DebugActivity : AppCompatActivity() {
    private lateinit var binding: ActivityDebugBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityDebugBinding.inflate(layoutInflater)
        setContentView(binding.root)
        supportActionBar?.title = "Debug"
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        FileLogger.init(this)

        binding.btnCopy.setOnClickListener {
            val text = "${binding.tvState.text}\n\n${binding.tvLog.text}"
            getSystemService(ClipboardManager::class.java)
                .setPrimaryClip(ClipData.newPlainText("MadRadio debug", text))
            Toast.makeText(this, "Copied", Toast.LENGTH_SHORT).show()
        }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (true) {
                    refresh()
                    delay(REFRESH_MS)
                }
            }
        }
    }

    private suspend fun refresh() {
        val app = "App" to "${BuildConfig.VERSION_NAME} (${BuildConfig.BUILD_TYPE}), Android ${Build.VERSION.RELEASE}"
        val engine = RadioPlaybackService.healthProvider?.invoke()
            ?: listOf("Service" to "not running")
        binding.tvState.text = (listOf(app) + engine).joinToString("\n") { (k, v) -> "$k: $v" }

        val log = withContext(Dispatchers.IO) { FileLogger.tail(LOG_LINES) }
        // Newest first, so the latest line is visible without scrolling.
        binding.tvLog.text = log.asReversed().joinToString("\n").ifBlank { "Log is empty." }
    }

    override fun onSupportNavigateUp(): Boolean { finish(); return true }

    private companion object {
        const val REFRESH_MS = 2000L
        const val LOG_LINES = 100
    }
}
