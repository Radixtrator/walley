package com.radixtrator.wall_e.ui

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import com.radixtrator.wall_e.data.AppStore
import com.radixtrator.wall_e.data.LocationRule

class LocationRuleViewModel(application: Application) : AndroidViewModel(application) {

    private val prefs =
        application.getSharedPreferences(AppStore.LOCATION_RULE_PREFS, Context.MODE_PRIVATE)

    private val _locationRules = MutableLiveData<MutableList<LocationRule>>(mutableListOf())
    val locationRules: LiveData<MutableList<LocationRule>> = _locationRules

    // Held as a field: SharedPreferences only keeps a weak reference to listeners.
    private val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == AppStore.KEY_LOCATION_RULES || key == null) reload()
    }

    init {
        reload()
        prefs.registerOnSharedPreferenceChangeListener(prefsListener)
    }

    override fun onCleared() {
        prefs.unregisterOnSharedPreferenceChangeListener(prefsListener)
    }

    /** Re-reads the stored rules, e.g. after a restore. */
    fun reload() {
        _locationRules.value = AppStore.loadLocationRules(getApplication()).toMutableList()
    }

    private fun update(transform: (List<LocationRule>) -> List<LocationRule>) {
        AppStore.updateLocationRules(getApplication(), transform)
            ?.let { _locationRules.value = it.toMutableList() }
    }

    /** Adds [rule] at [index] (e.g. to undo a delete), or at the end when [index] is -1. */
    fun addLocationRule(rule: LocationRule, index: Int = -1) = update { rules ->
        if (rules.any { it.id == rule.id }) rules
        else rules.toMutableList().apply { if (index in 0..size) add(index, rule) else add(rule) }
    }

    fun deleteLocationRule(ruleId: Long) = update { rules -> rules.filterNot { it.id == ruleId } }

    fun updateLocationRule(updatedRule: LocationRule) = update { rules ->
        rules.map { if (it.id == updatedRule.id) updatedRule else it }
    }

    fun toggleLocationRule(ruleId: Long, enabled: Boolean) = update { rules ->
        rules.map { if (it.id == ruleId) it.copy(isEnabled = enabled) else it }
    }

    fun getLocationRuleById(ruleId: Long): LocationRule? =
        _locationRules.value?.find { it.id == ruleId }

    fun getAllLocationRules(): List<LocationRule> = _locationRules.value ?: emptyList()
}
