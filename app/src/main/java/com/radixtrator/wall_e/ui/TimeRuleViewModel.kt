package com.radixtrator.wall_e.ui

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.radixtrator.wall_e.data.TimeRule

class TimeRuleViewModel(application: Application) : AndroidViewModel(application) {

    private val sharedPreferences = application.getSharedPreferences("time_rules_prefs", Context.MODE_PRIVATE)
    private val gson = Gson()

    private val _timeRules = MutableLiveData<MutableList<TimeRule>>(mutableListOf())
    val timeRules: LiveData<MutableList<TimeRule>> = _timeRules

    init {
        loadTimeRules()
    }

    fun addTimeRule(rule: TimeRule) {
        val currentRules = _timeRules.value ?: mutableListOf()
        currentRules.add(rule)
        _timeRules.value = currentRules
        saveTimeRules()
    }

    fun deleteTimeRule(ruleId: Long) {
        val currentRules = _timeRules.value ?: mutableListOf()
        currentRules.removeAll { it.id == ruleId }
        _timeRules.value = currentRules
        saveTimeRules()
    }

    fun updateTimeRule(updatedRule: TimeRule) {
        val currentRules = _timeRules.value ?: mutableListOf()
        val index = currentRules.indexOfFirst { it.id == updatedRule.id }
        if (index != -1) {
            currentRules[index] = updatedRule
            _timeRules.value = currentRules
            saveTimeRules()
        }
    }

    fun toggleTimeRule(ruleId: Long, enabled: Boolean) {
        val currentRules = _timeRules.value ?: mutableListOf()
        val index = currentRules.indexOfFirst { it.id == ruleId }
        if (index != -1) {
            currentRules[index] = currentRules[index].copy(isEnabled = enabled)
            _timeRules.value = currentRules
            saveTimeRules()
        }
    }

    fun getTimeRuleById(ruleId: Long): TimeRule? {
        return _timeRules.value?.find { it.id == ruleId }
    }

    fun getAllTimeRules(): List<TimeRule> {
        return _timeRules.value ?: emptyList()
    }
    
    /**
     * Returns the currently active time rule based on current time and day
     */
    fun getCurrentlyActiveRule(): TimeRule? {
        return _timeRules.value?.find { it.isEnabled && it.isActiveNow() }
    }

    private fun saveTimeRules() {
        val rulesJson = gson.toJson(_timeRules.value)
        sharedPreferences.edit().putString("time_rules", rulesJson).apply()
    }

    private fun loadTimeRules() {
        val rulesJson = sharedPreferences.getString("time_rules", null)
        if (rulesJson != null) {
            val type = object : TypeToken<MutableList<TimeRule>>() {}.type
            _timeRules.value = gson.fromJson(rulesJson, type)
        }
    }
}
