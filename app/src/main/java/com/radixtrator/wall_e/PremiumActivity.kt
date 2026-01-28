package com.radixtrator.wall_e

import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.radixtrator.wall_e.databinding.ActivityPremiumBinding

/**
 * Activity for purchasing premium features.
 * Currently simulates purchase - integrate Google Play Billing for production.
 */
class PremiumActivity : AppCompatActivity() {

    private lateinit var binding: ActivityPremiumBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityPremiumBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setupToolbar()
        setupButtons()
        updateUI()
    }

    private fun setupToolbar() {
        binding.toolbar.setNavigationOnClickListener {
            finish()
        }
    }

    private fun setupButtons() {
        binding.purchaseButton.setOnClickListener {
            handlePurchase()
        }

        binding.restoreButton.setOnClickListener {
            handleRestore()
        }
    }

    private fun updateUI() {
        // If already premium, update the UI accordingly
        if (PremiumManager.isPremiumUser()) {
            binding.purchaseButton.text = "Already Premium"
            binding.purchaseButton.isEnabled = false
        }
    }

    private fun handlePurchase() {
        // TODO: Integrate Google Play Billing Library
        // For now, simulate a successful purchase for testing
        
        // In production, this would:
        // 1. Connect to BillingClient
        // 2. Launch the purchase flow
        // 3. Handle the purchase result
        // 4. Verify the purchase on a server
        // 5. Grant premium access
        
        // Simulated purchase for development/testing
        simulatePurchase()
    }

    private fun handleRestore() {
        // TODO: Integrate Google Play Billing Library to query purchases
        // For now, just show a message
        
        // In production, this would:
        // 1. Query the user's existing purchases
        // 2. Verify and restore any premium purchases
        
        Toast.makeText(
            this,
            "Checking for previous purchases...",
            Toast.LENGTH_SHORT
        ).show()

        // Simulate checking (would be async with real billing)
        binding.restoreButton.postDelayed({
            if (PremiumManager.isPremiumUser()) {
                Toast.makeText(this, "Premium already active!", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this, "No previous purchase found", Toast.LENGTH_SHORT).show()
            }
        }, 1500)
    }

    private fun simulatePurchase() {
        // Show loading state
        binding.purchaseButton.isEnabled = false
        binding.purchaseButton.text = "Processing..."

        // Simulate network delay
        binding.purchaseButton.postDelayed({
            // Grant premium access
            PremiumManager.setPremiumStatus(true)

            // Update UI
            binding.purchaseButton.text = "Already Premium"

            Toast.makeText(
                this,
                "Thank you for upgrading to Premium!",
                Toast.LENGTH_LONG
            ).show()

            // Close after a short delay so user sees the success
            binding.purchaseButton.postDelayed({
                setResult(RESULT_OK)
                finish()
            }, 1000)
        }, 1500)
    }

    companion object {
        const val REQUEST_CODE_PREMIUM = 1001
    }
}
