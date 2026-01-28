package com.radixtrator.wall_e

import android.graphics.Color
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView

class LogAdapter(private val logs: List<LogEntry>) : RecyclerView.Adapter<LogAdapter.LogViewHolder>() {

    class LogViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val timestamp: TextView = view.findViewById(R.id.log_timestamp)
        val level: TextView = view.findViewById(R.id.log_level)
        val tag: TextView = view.findViewById(R.id.log_tag)
        val message: TextView = view.findViewById(R.id.log_message)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): LogViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_log, parent, false)
        return LogViewHolder(view)
    }

    override fun onBindViewHolder(holder: LogViewHolder, position: Int) {
        val log = logs[position]
        holder.timestamp.text = log.timestamp
        holder.level.text = log.level
        holder.tag.text = log.tag
        holder.message.text = log.message

        // Color code by log level
        val color = when (log.level) {
            "E" -> Color.parseColor("#FF5252") // Red for error
            "W" -> Color.parseColor("#FFA726") // Orange for warning
            "I" -> Color.parseColor("#42A5F5") // Blue for info
            "D" -> Color.parseColor("#66BB6A") // Green for debug
            "V" -> Color.parseColor("#BDBDBD") // Gray for verbose
            else -> Color.WHITE
        }
        holder.level.setTextColor(color)
    }

    override fun getItemCount() = logs.size
}
