package com.radixtrator.wall_e.ui

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.radixtrator.wall_e.data.TimeRule
import com.radixtrator.wall_e.databinding.ItemTimeRuleBinding

class TimeRuleAdapter(
    private val onToggleRule: (TimeRule, Boolean) -> Unit,
    private val onEditRule: (TimeRule) -> Unit,
    private val onDeleteRule: (TimeRule) -> Unit
) : RecyclerView.Adapter<TimeRuleAdapter.TimeRuleViewHolder>() {

    private val rules = mutableListOf<TimeRule>()

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): TimeRuleViewHolder {
        val binding = ItemTimeRuleBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return TimeRuleViewHolder(binding)
    }

    override fun onBindViewHolder(holder: TimeRuleViewHolder, position: Int) {
        holder.bind(rules[position])
    }

    override fun getItemCount(): Int = rules.size

    fun updateRules(newRules: List<TimeRule>?) {
        this.rules.clear()
        if (newRules != null) {
            this.rules.addAll(newRules)
        }
        notifyDataSetChanged()
    }

    inner class TimeRuleViewHolder(private val binding: ItemTimeRuleBinding) : RecyclerView.ViewHolder(binding.root) {
        fun bind(rule: TimeRule) {
            // Rule name
            binding.ruleName.text = rule.ruleName
            
            // Time range
            val ctx = binding.root.context
            binding.timeRange.text = if (rule.isAllDay()) ctx.getString(com.radixtrator.wall_e.R.string.rule_all_day)
                else "${ctx.formatClock(rule.startHour, rule.startMinute)} – ${ctx.formatClock(rule.endHour, rule.endMinute)}"
            
            // Days of week
            binding.daysOfWeek.text = rule.getFormattedDays()
            
            // Album count
            binding.albumInfo.text = binding.root.resources.getQuantityString(com.radixtrator.wall_e.R.plurals.rule_album_count, rule.albumIds.size, rule.albumIds.size)
            
            // Active indicator
            if (rule.isEnabled && rule.isActiveNow()) {
                binding.activeIndicator.visibility = android.view.View.VISIBLE
            } else {
                binding.activeIndicator.visibility = android.view.View.GONE
            }
            
            // Enable/Disable switch
            // Detach the recycled row's old listener first, or setting isChecked fires it
            // and toggles whichever rule this row showed before.
            binding.ruleEnabledSwitch.setOnCheckedChangeListener(null)
            binding.ruleEnabledSwitch.isChecked = rule.isEnabled
            binding.ruleEnabledSwitch.setOnCheckedChangeListener { _, isChecked ->
                onToggleRule(rule, isChecked)
            }
            
            // Edit button
            binding.editButton.setOnClickListener {
                onEditRule(rule)
            }
            
            // Delete button
            binding.deleteButton.setOnClickListener {
                onDeleteRule(rule)
            }
        }
    }
}
