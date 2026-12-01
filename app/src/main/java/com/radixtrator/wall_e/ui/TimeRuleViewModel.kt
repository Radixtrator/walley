package com.radixtrator.wall_e.ui

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import com.radixtrator.wall_e.data.AppStore
import com.radixtrator.wall_e.data.TimeRule

class TimeRuleViewModel(application: Application) : AndroidViewModel(application) {

    private val prefs =
        application.getSharedPreferences(AppStore.TIME_RULE_PREFS, Context.MODE_PRIVATE)

    private val _timeRules = MutableLiveData<MutableList<TimeRule>>(mutableListOf())
    val timeRules: LiveData<MutableList<TimeRule>> = _timeRules

    // Held as a field: SharedPreferences only keeps a weak reference to listeners.
    private val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == AppStore.KEY_TIME_RULES || key == null) reload()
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
        _timeRules.value = AppStore.loadTimeRules(getApplication()).toMutableList()
    }

    private fun update(transform: (List<TimeRule>) -> List<TimeRule>) {
        AppStore.updateTimeRules(getApplication(), transform)
            ?.let { _timeRules.value = it.toMutableList() }
    }

    /** Adds [rule] at [index] (e.g. to undo a delete), or at the end when [index] is -1. */
    fun addTimeRule(rule: TimeRule, index: Int = -1) = update { rules ->
        if (rules.any { it.id == rule.id }) rules
        else rules.toMutableList().apply { if (index in 0..size) add(index, rule) else add(rule) }
    }

    fun deleteTimeRule(ruleId: Long) = update { rules -> rules.filterNot { it.id == ruleId } }

    fun updateTimeRule(updatedRule: TimeRule) = update { rules ->
        rules.map { if (it.id == updatedRule.id) updatedRule else it }
    }

    fun toggleTimeRule(ruleId: Long, enabled: Boolean) = update { rules ->
        rules.map { if (it.id == ruleId) it.copy(isEnabled = enabled) else it }
    }

    fun getTimeRuleById(ruleId: Long): TimeRule? = _timeRules.value?.find { it.id == ruleId }

    fun getAllTimeRules(): List<TimeRule> = _timeRules.value ?: emptyList()

    /** Returns the currently active time rule based on current time and day. */
    fun getCurrentlyActiveRule(): TimeRule? = _timeRules.value?.find { it.isEnabled && it.isActiveNow() }
}
