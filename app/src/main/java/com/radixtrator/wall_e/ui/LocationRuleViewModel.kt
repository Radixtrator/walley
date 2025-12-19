package com.radixtrator.wall_e.ui

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.radixtrator.wall_e.data.LocationRule

class LocationRuleViewModel(application: Application) : AndroidViewModel(application) {

    private val sharedPreferences = application.getSharedPreferences("location_rules_prefs", Context.MODE_PRIVATE)
    private val gson = Gson()

    private val _locationRules = MutableLiveData<MutableList<LocationRule>>(mutableListOf())
    val locationRules: LiveData<MutableList<LocationRule>> = _locationRules

    init {
        loadLocationRules()
    }

    fun addLocationRule(rule: LocationRule) {
        val currentRules = _locationRules.value ?: mutableListOf()
        currentRules.add(rule)
        _locationRules.value = currentRules
        saveLocationRules()
    }

    fun deleteLocationRule(ruleId: Long) {
        val currentRules = _locationRules.value ?: mutableListOf()
        currentRules.removeAll { it.id == ruleId }
        _locationRules.value = currentRules
        saveLocationRules()
    }

    fun updateLocationRule(updatedRule: LocationRule) {
        val currentRules = _locationRules.value ?: mutableListOf()
        val index = currentRules.indexOfFirst { it.id == updatedRule.id }
        if (index != -1) {
            currentRules[index] = updatedRule
            _locationRules.value = currentRules
            saveLocationRules()
        }
    }

    fun toggleLocationRule(ruleId: Long, enabled: Boolean) {
        val currentRules = _locationRules.value ?: mutableListOf()
        val index = currentRules.indexOfFirst { it.id == ruleId }
        if (index != -1) {
            currentRules[index] = currentRules[index].copy(isEnabled = enabled)
            _locationRules.value = currentRules
            saveLocationRules()
        }
    }

    fun getLocationRuleById(ruleId: Long): LocationRule? {
        return _locationRules.value?.find { it.id == ruleId }
    }

    fun getAllLocationRules(): List<LocationRule> {
        return _locationRules.value ?: emptyList()
    }

    private fun saveLocationRules() {
        val rulesJson = gson.toJson(_locationRules.value)
        sharedPreferences.edit().putString("location_rules", rulesJson).apply()
    }

    private fun loadLocationRules() {
        val rulesJson = sharedPreferences.getString("location_rules", null)
        if (rulesJson != null) {
            val type = object : TypeToken<MutableList<LocationRule>>() {}.type
            _locationRules.value = gson.fromJson(rulesJson, type)
        }
    }
}
