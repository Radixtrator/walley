package com.radixtrator.wall_e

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

        // Colour-code by level from the theme, so it reads in light and dark mode alike.
        val view = holder.level
        val attr = when (log.level) {
            "E" -> androidx.appcompat.R.attr.colorError
            "W" -> com.google.android.material.R.attr.colorTertiary
            "I" -> androidx.appcompat.R.attr.colorPrimary
            "D" -> com.google.android.material.R.attr.colorSecondary
            else -> com.google.android.material.R.attr.colorOnSurfaceVariant
        }
        val color = com.google.android.material.color.MaterialColors.getColor(view, attr)
        holder.level.setTextColor(color)
    }

    override fun getItemCount() = logs.size
}
