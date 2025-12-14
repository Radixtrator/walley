package com.radixtrator.wall_e.ui

import android.app.Application
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider

class LocationRuleViewModelFactory(private val application: Application) : ViewModelProvider.Factory {
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        if (modelClass.isAssignableFrom(LocationRuleViewModel::class.java)) {
            @Suppress("UNCHECKED_CAST")
            return LocationRuleViewModel(application) as T
        }
        throw IllegalArgumentException("Unknown ViewModel class")
    }
}
