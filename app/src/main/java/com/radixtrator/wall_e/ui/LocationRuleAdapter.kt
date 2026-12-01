package com.radixtrator.wall_e.ui

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.radixtrator.wall_e.data.LocationRule
import com.radixtrator.wall_e.databinding.ItemLocationRuleBinding

class LocationRuleAdapter(
    private val onToggleRule: (LocationRule, Boolean) -> Unit,
    private val onEditRule: (LocationRule) -> Unit,
    private val onDeleteRule: (LocationRule) -> Unit
) : RecyclerView.Adapter<LocationRuleAdapter.LocationRuleViewHolder>() {

    private val rules = mutableListOf<LocationRule>()

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): LocationRuleViewHolder {
        val binding = ItemLocationRuleBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return LocationRuleViewHolder(binding)
    }

    override fun onBindViewHolder(holder: LocationRuleViewHolder, position: Int) {
        holder.bind(rules[position])
    }

    override fun getItemCount(): Int = rules.size

    fun updateRules(newRules: List<LocationRule>?) {
        this.rules.clear()
        if (newRules != null) {
            this.rules.addAll(newRules)
        }
        notifyDataSetChanged()
    }

    fun addRule(rule: LocationRule) {
        rules.add(rule)
        notifyItemInserted(rules.size - 1)
    }

    inner class LocationRuleViewHolder(private val binding: ItemLocationRuleBinding) : RecyclerView.ViewHolder(binding.root) {
        fun bind(rule: LocationRule) {
            // Location name
            binding.locationName.text = rule.locationName
            
            // Trigger type
            binding.triggerType.text = if (rule.triggerOnArrive) {
                "▶ Activates when arriving"
            } else {
                "◀ Activates when leaving"
            }
            
            // Radius and album info
            val radiusText = if (rule.radiusMeters >= 1000) {
                String.format("%.1f km", rule.radiusMeters / 1000)
            } else {
                "${rule.radiusMeters.toInt()}m"
            }
            binding.albumInfo.text = "${rule.albumIds.size} albums • $radiusText radius"
            
            // Coordinates
            binding.coordinates.text = String.format(
                java.util.Locale.US,
                "%.4f° %s, %.4f° %s",
                kotlin.math.abs(rule.latitude), if (rule.latitude >= 0) "N" else "S",
                kotlin.math.abs(rule.longitude), if (rule.longitude >= 0) "E" else "W"
            )
            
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
