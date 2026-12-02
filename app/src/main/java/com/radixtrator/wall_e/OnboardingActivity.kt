package com.radixtrator.wall_e

import android.animation.ArgbEvaluator
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import android.view.animation.PathInterpolator
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import com.google.android.material.color.MaterialColors
import com.radixtrator.wall_e.databinding.ActivityOnboardingBinding
import com.radixtrator.wall_e.permissions.NotificationPermissionFlow
import com.radixtrator.wall_e.ui.applySystemBarPadding
import com.radixtrator.wall_e.ui.openLiveWallpaperPicker

/**
 * First-run tutorial.
 *
 * One page carries the setup flow's single donation ask, as an opt-in button.
 *
 * The last two pages carry the only two actions that actually matter for the app to work:
 * choosing Walley in the system live-wallpaper picker, and optionally allowing notifications.
 * Both are opt-in buttons on their own page rather than permission dialogs fired at the user
 * on the way out, so nothing is requested without the user asking for it first.
 */
class OnboardingActivity : AppCompatActivity() {

    private lateinit var binding: ActivityOnboardingBinding

    /** Registered here (not lazily) so the launcher exists before the activity starts. */
    private val notificationPermissionFlow = NotificationPermissionFlow(
        caller = this,
        activityProvider = { this }
    )

    companion object {
        private const val PREFS_NAME = "onboarding_prefs"
        private const val KEY_ONBOARDING_COMPLETE = "onboarding_complete"

        /** Set when onboarding was opened from the menu, so finishing returns instead of relaunching. */
        const val EXTRA_FROM_SETTINGS = "from_settings"

        fun shouldShowOnboarding(context: Context): Boolean {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            return !prefs.getBoolean(KEY_ONBOARDING_COMPLETE, false)
        }

        fun markOnboardingComplete(context: Context) {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            prefs.edit().putBoolean(KEY_ONBOARDING_COMPLETE, true).apply()
        }

        fun resetOnboarding(context: Context) {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            prefs.edit().putBoolean(KEY_ONBOARDING_COMPLETE, false).apply()
        }

        /** Intent for replaying the tutorial from the settings menu. */
        fun replayIntent(context: Context): Intent =
            Intent(context, OnboardingActivity::class.java)
                .putExtra(EXTRA_FROM_SETTINGS, true)
    }

    private val pages by lazy {
        listOf(
            OnboardingPage(
                R.drawable.ic_onboarding_welcome,
                getString(R.string.onboarding_welcome_title),
                getString(R.string.onboarding_welcome_body)
            ),
            OnboardingPage(
                R.drawable.ic_onboarding_albums,
                getString(R.string.onboarding_albums_title),
                getString(R.string.onboarding_albums_body)
            ),
            OnboardingPage(
                R.drawable.ic_onboarding_automation,
                getString(R.string.onboarding_automation_title),
                getString(R.string.onboarding_automation_body)
            ),
            OnboardingPage(
                R.drawable.ic_onboarding_support,
                getString(R.string.onboarding_support_title),
                getString(R.string.onboarding_support_body),
                actionLabel = getString(R.string.onboarding_support_action),
                action = { DonationPrompt.openDonationPage(this) }
            ),
            OnboardingPage(
                R.drawable.ic_onboarding_notifications,
                getString(R.string.onboarding_notifications_title),
                getString(R.string.onboarding_notifications_body),
                actionLabel = getString(R.string.onboarding_enable_notifications),
                action = { notificationPermissionFlow.request() }
            ),
            OnboardingPage(
                R.drawable.ic_onboarding_activate,
                getString(R.string.onboarding_activate_title),
                getString(R.string.onboarding_activate_body),
                actionLabel = getString(R.string.onboarding_set_wallpaper),
                action = { openLiveWallpaperPicker() }
            )
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        binding = ActivityOnboardingBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.root.applySystemBarPadding()

        setupViewPager()
        setupButtons()

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (binding.onboardingPager.currentItem > 0) {
                    binding.onboardingPager.currentItem--
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })
    }

    private fun setupViewPager() {
        binding.onboardingPager.adapter = OnboardingAdapter(pages)

        setupDotIndicators()
        updateDotIndicators(binding.onboardingPager.currentItem, animate = false)

        binding.onboardingPager.registerOnPageChangeCallback(
            object : ViewPager2.OnPageChangeCallback() {
                override fun onPageSelected(position: Int) {
                    binding.nextButton.text = getString(
                        if (position == pages.lastIndex) R.string.onboarding_done
                        else R.string.onboarding_next
                    )
                    binding.skipButton.visibility =
                        if (position == pages.lastIndex) View.INVISIBLE else View.VISIBLE
                    updateDotIndicators(position)
                }
            }
        )
    }

    /**
     * Builds the page indicator: one small dot per page, with the current page drawn as a
     * wider pill in the primary colour (the Material 3 carousel/pager indicator look).
     */
    private fun setupDotIndicators() {
        val dotsContainer = binding.dotsIndicator
        dotsContainer.removeAllViews()

        val dotSize = resources.getDimensionPixelSize(R.dimen.indicator_dot_size)
        val spacing = resources.getDimensionPixelSize(R.dimen.indicator_spacing)

        for (i in pages.indices) {
            val dot = View(this).apply {
                layoutParams = LinearLayout.LayoutParams(dotSize, dotSize).apply {
                    marginStart = spacing
                    marginEnd = spacing
                }
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dotSize / 2f
                    setColor(inactiveDotColor())
                }
            }
            dotsContainer.addView(dot)
        }
    }

    private fun updateDotIndicators(selectedPosition: Int, animate: Boolean = true) {
        val dotsContainer = binding.dotsIndicator
        val activeColor = activeDotColor()
        val inactiveColor = inactiveDotColor()
        val dotSize = resources.getDimensionPixelSize(R.dimen.indicator_dot_size)
        val pillWidth = resources.getDimensionPixelSize(R.dimen.indicator_pill_width)

        for (i in 0 until dotsContainer.childCount) {
            val dot = dotsContainer.getChildAt(i)
            val drawable = dot.background as? GradientDrawable ?: continue
            val selected = i == selectedPosition
            val targetWidth = if (selected) pillWidth else dotSize
            val targetColor = if (selected) activeColor else inactiveColor

            (dot.getTag(R.id.dots_indicator) as? ValueAnimator)?.cancel()
            val startWidth = dot.layoutParams.width
            val startColor = drawable.color?.defaultColor ?: inactiveColor
            if (!animate || (startWidth == targetWidth && startColor == targetColor)) {
                dot.layoutParams = dot.layoutParams.apply { width = targetWidth }
                drawable.setColor(targetColor)
                continue
            }

            val evaluator = ArgbEvaluator()
            val animator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = resources.getInteger(android.R.integer.config_shortAnimTime).toLong()
                interpolator = PathInterpolator(0.4f, 0f, 0.2f, 1f)
                addUpdateListener { anim ->
                    val f = anim.animatedFraction
                    dot.layoutParams = dot.layoutParams.apply {
                        width = (startWidth + (targetWidth - startWidth) * f).toInt()
                    }
                    drawable.setColor(evaluator.evaluate(f, startColor, targetColor) as Int)
                }
            }
            dot.setTag(R.id.dots_indicator, animator)
            animator.start()
        }

        binding.onboardingPager.contentDescription =
            getString(R.string.onboarding_page_indicator, selectedPosition + 1, pages.size)
    }

    // colorPrimary is declared by appcompat, not the Material library; with non-transitive R
    // classes it has to be referenced from the module that actually declares it.
    private fun activeDotColor(): Int = MaterialColors.getColor(
        binding.root,
        androidx.appcompat.R.attr.colorPrimary
    )

    private fun inactiveDotColor(): Int = MaterialColors.getColor(
        binding.root,
        com.google.android.material.R.attr.colorOutlineVariant
    )

    private fun setupButtons() {
        binding.skipButton.setOnClickListener { finishOnboarding() }

        binding.nextButton.setOnClickListener {
            if (binding.onboardingPager.currentItem == pages.lastIndex) {
                finishOnboarding()
            } else {
                binding.onboardingPager.currentItem++
            }
        }
    }

    private fun finishOnboarding() {
        markOnboardingComplete(this)

        // When replayed from the menu, MainActivity is still behind us — just come back to it.
        if (!intent.getBooleanExtra(EXTRA_FROM_SETTINGS, false)) {
            startActivity(Intent(this, MainActivity::class.java))
        }
        finish()
    }
}

data class OnboardingPage(
    val imageRes: Int,
    val title: String,
    val description: String,
    val actionLabel: String? = null,
    val action: (() -> Unit)? = null
)

class OnboardingAdapter(
    private val pages: List<OnboardingPage>
) : RecyclerView.Adapter<OnboardingAdapter.PageViewHolder>() {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): PageViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_onboarding_page, parent, false)
        return PageViewHolder(view)
    }

    override fun onBindViewHolder(holder: PageViewHolder, position: Int) {
        holder.bind(pages[position])
    }

    override fun getItemCount() = pages.size

    class PageViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        private val image: ImageView = view.findViewById(R.id.onboarding_image)
        private val title: TextView = view.findViewById(R.id.onboarding_title)
        private val description: TextView = view.findViewById(R.id.onboarding_description)
        private val actionButton: Button = view.findViewById(R.id.onboarding_action_button)

        fun bind(page: OnboardingPage) {
            image.setImageResource(page.imageRes)
            title.text = page.title
            description.text = page.description

            if (page.actionLabel != null && page.action != null) {
                actionButton.visibility = View.VISIBLE
                actionButton.text = page.actionLabel
                actionButton.setOnClickListener { page.action.invoke() }
            } else {
                actionButton.visibility = View.GONE
                actionButton.setOnClickListener(null)
            }
        }
    }
}
