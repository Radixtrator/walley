package com.radixtrator.wall_e.ui

import android.app.Application
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider

class TimeRuleViewModelFactory(private val application: Application) : ViewModelProvider.Factory {
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        if (modelClass.isAssignableFrom(TimeRuleViewModel::class.java)) {
            @Suppress("UNCHECKED_CAST")
            return TimeRuleViewModel(application) as T
        }
        throw IllegalArgumentException("Unknown ViewModel class")
    }
}
