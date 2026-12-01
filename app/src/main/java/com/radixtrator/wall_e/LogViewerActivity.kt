package com.radixtrator.wall_e

import android.os.Bundle
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import com.radixtrator.wall_e.ui.applySystemBarPadding
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.radixtrator.wall_e.databinding.ActivityLogViewerBinding
import java.io.BufferedReader
import java.io.InputStreamReader

class LogViewerActivity : AppCompatActivity() {

    private lateinit var binding: ActivityLogViewerBinding
    private lateinit var adapter: LogAdapter
    private val logEntries = mutableListOf<LogEntry>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        binding = ActivityLogViewerBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.root.applySystemBarPadding()

        setSupportActionBar(binding.toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        supportActionBar?.setTitle(R.string.log_viewer_title)

        adapter = LogAdapter(logEntries)
        binding.recyclerView.layoutManager = LinearLayoutManager(this)
        binding.recyclerView.adapter = adapter

        binding.btnRefresh.setOnClickListener {
            loadLogs()
        }

        binding.btnClear.setOnClickListener {
            MaterialAlertDialogBuilder(this)
                .setTitle(R.string.logs_clear_title)
                .setMessage(R.string.logs_clear_body)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.logs_clear) { _, _ -> clearLogs() }
                .show()
        }

        binding.btnFilter.setOnClickListener {
            // Toggle between showing all logs and just WallE logs
            val currentFilter = binding.btnFilter.tag as? Boolean ?: false
            binding.btnFilter.tag = !currentFilter
            binding.btnFilter.setText(if (!currentFilter) R.string.logs_show_all else R.string.logs_filter_app)
            loadLogs(!currentFilter)
        }
        
        binding.btnAppLog.setOnClickListener {
            // Show the app-specific log file
            loadAppLogs()
        }

        // Initial load
        loadLogs(filterWallE = true)
    }
    
    private fun clearLogs() {
        try {
            Runtime.getRuntime().exec(arrayOf("logcat", "-c"))
            logEntries.clear()
            adapter.notifyDataSetChanged()
            Toast.makeText(this, R.string.logs_cleared, Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            Toast.makeText(this, R.string.logs_clear_failed, Toast.LENGTH_SHORT).show()
        }
    }

    private fun loadAppLogs() {
        logEntries.clear()
        
        try {
            val logFile = AppLogger.getLogFile()
            if (logFile?.exists() == true) {
                val lines = logFile.readLines()
                
                lines.reversed().take(500).forEach { line ->
                    // Parse our custom format: [MM-dd HH:mm:ss.SSS] L/TAG: Message
                    val regex = """\[(\d{2}-\d{2}\s+\d{2}:\d{2}:\d{2}\.\d{3})\]\s+([DIWEF])/(.+?):\s+(.+)""".toRegex()
                    val matchResult = regex.find(line)
                    
                    if (matchResult != null) {
                        val (timestamp, level, tag, message) = matchResult.destructured
                        logEntries.add(LogEntry(
                            timestamp = timestamp,
                            level = level,
                            tag = tag.trim(),
                            message = message
                        ))
                    } else if (line.isNotBlank()) {
                        // Add non-matching lines as continuation
                        if (logEntries.isNotEmpty()) {
                            val last = logEntries.last()
                            logEntries[logEntries.size - 1] = last.copy(
                                message = last.message + "\n" + line
                            )
                        }
                    }
                }
                
                adapter.notifyDataSetChanged()
                binding.recyclerView.scrollToPosition(0)
                
                val count = logEntries.size
                Toast.makeText(
                    this,
                    resources.getQuantityString(R.plurals.logs_app_loaded, count, count),
                    Toast.LENGTH_SHORT
                ).show()
            } else {
                Toast.makeText(this, R.string.logs_no_app_file, Toast.LENGTH_SHORT).show()
            }
        } catch (e: Exception) {
            Toast.makeText(this, getString(R.string.logs_app_load_failed, e.message.orEmpty()), Toast.LENGTH_SHORT).show()
        }
    }

    private fun loadLogs(filterWallE: Boolean = false) {
        logEntries.clear()
        
        try {
            val command = if (filterWallE) {
                arrayOf("logcat", "-d", "-v", "time", "WallE:D", "*:S")
            } else {
                arrayOf("logcat", "-d", "-v", "time", "WallE:D", "AndroidRuntime:E", "*:W")
            }
            
            val process = Runtime.getRuntime().exec(command)
            val bufferedReader = BufferedReader(InputStreamReader(process.inputStream))
            
            var line: String?
            var count = 0
            val maxLines = 1000 // Limit to prevent memory issues
            
            while (bufferedReader.readLine().also { line = it } != null && count < maxLines) {
                line?.let {
                    val logEntry = parseLogLine(it)
                    if (logEntry != null) {
                        logEntries.add(logEntry)
                        count++
                    }
                }
            }
            
            bufferedReader.close()
            
            // Reverse to show newest first
            logEntries.reverse()
            
            adapter.notifyDataSetChanged()
            binding.recyclerView.scrollToPosition(0)
            
            val loaded = logEntries.size
            Toast.makeText(
                this,
                resources.getQuantityString(R.plurals.logs_loaded, loaded, loaded),
                Toast.LENGTH_SHORT
            ).show()
        } catch (e: Exception) {
            Toast.makeText(this, getString(R.string.logs_load_failed, e.message.orEmpty()), Toast.LENGTH_SHORT).show()
        }
    }

    private fun parseLogLine(line: String): LogEntry? {
        // Parse logcat line format: "01-18 12:34:56.789 D/WallE   (12345): Message"
        val regex = """(\d{2}-\d{2}\s+\d{2}:\d{2}:\d{2}\.\d{3})\s+([VDIWEF])/(.+?)\s*\(\s*\d+\):\s*(.+)""".toRegex()
        val matchResult = regex.find(line)
        
        return if (matchResult != null) {
            val (timestamp, level, tag, message) = matchResult.destructured
            LogEntry(
                timestamp = timestamp,
                level = level,
                tag = tag.trim(),
                message = message
            )
        } else {
            null
        }
    }

    override fun onSupportNavigateUp(): Boolean {
        finish()
        return true
    }
}

data class LogEntry(
    val timestamp: String,
    val level: String,
    val tag: String,
    val message: String
)
