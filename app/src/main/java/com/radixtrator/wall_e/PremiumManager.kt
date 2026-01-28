package com.radixtrator.wall_e

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Manages premium/paid features for the app.
 * Currently uses local storage - will be integrated with Google Play Billing later.
 */
object PremiumManager {
    
    private const val PREFS_NAME = "premium_prefs"
    private const val KEY_IS_PREMIUM = "is_premium"
    private const val KEY_PURCHASE_TOKEN = "purchase_token"
    private const val KEY_PURCHASE_TIME = "purchase_time"
    
    // Free tier limits
    const val FREE_ALBUM_LIMIT = 1
    
    // Premium features
    const val FEATURE_UNLIMITED_ALBUMS = "unlimited_albums"
    const val FEATURE_LOCATION_RULES = "location_rules"
    const val FEATURE_TIME_RULES = "time_rules"
    const val FEATURE_RULE_PRIORITY = "rule_priority"
    
    private lateinit var prefs: SharedPreferences
    
    private val _isPremium = MutableStateFlow(false)
    val isPremium: StateFlow<Boolean> = _isPremium.asStateFlow()
    
    /**
     * Initialize the PremiumManager. Call this in Application.onCreate()
     */
    fun init(context: Context) {
        prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        _isPremium.value = prefs.getBoolean(KEY_IS_PREMIUM, false)
    }
    
    /**
     * Check if user has premium status
     */
    fun isPremiumUser(): Boolean {
        return _isPremium.value
    }
    
    /**
     * Check if a specific feature is available
     */
    fun hasFeature(feature: String): Boolean {
        return when (feature) {
            FEATURE_UNLIMITED_ALBUMS,
            FEATURE_LOCATION_RULES,
            FEATURE_TIME_RULES,
            FEATURE_RULE_PRIORITY -> isPremiumUser()
            else -> true // Unknown features default to available
        }
    }
    
    /**
     * Check if user can add more albums
     */
    fun canAddAlbum(currentAlbumCount: Int): Boolean {
        return isPremiumUser() || currentAlbumCount < FREE_ALBUM_LIMIT
    }
    
    /**
     * Check if user can use automation rules
     */
    fun canUseRules(): Boolean {
        return isPremiumUser()
    }
    
    /**
     * Set premium status (called after successful purchase verification)
     */
    fun setPremiumStatus(isPremium: Boolean, purchaseToken: String? = null) {
        prefs.edit().apply {
            putBoolean(KEY_IS_PREMIUM, isPremium)
            if (isPremium && purchaseToken != null) {
                putString(KEY_PURCHASE_TOKEN, purchaseToken)
                putLong(KEY_PURCHASE_TIME, System.currentTimeMillis())
            } else if (!isPremium) {
                remove(KEY_PURCHASE_TOKEN)
                remove(KEY_PURCHASE_TIME)
            }
            apply()
        }
        _isPremium.value = isPremium
    }
    
    /**
     * Get stored purchase token (for verification/restore)
     */
    fun getPurchaseToken(): String? {
        return prefs.getString(KEY_PURCHASE_TOKEN, null)
    }
    
    /**
     * For testing purposes - toggle premium status
     * Remove this in production!
     */
    fun togglePremiumForTesting() {
        setPremiumStatus(!isPremiumUser())
    }
}
