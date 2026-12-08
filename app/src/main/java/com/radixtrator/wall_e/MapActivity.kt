package com.radixtrator.wall_e

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.preference.PreferenceManager
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.radixtrator.wall_e.databinding.ActivityMapBinding
import com.radixtrator.wall_e.permissions.PermissionsManager
import com.radixtrator.wall_e.permissions.PermissionsManager.AppPermission
import org.osmdroid.config.Configuration
import org.osmdroid.events.MapListener
import org.osmdroid.events.ScrollEvent
import org.osmdroid.events.ZoomEvent
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Polygon
import org.osmdroid.views.overlay.mylocation.GpsMyLocationProvider
import org.osmdroid.views.overlay.mylocation.MyLocationNewOverlay
import java.io.IOException
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Picks the centre and radius for a location rule.
 *
 * Never asks for location on open: if access already exists the map starts at the last known
 * position, otherwise at a world view with nothing selected. Location is only requested when
 * the user taps "My location", and the request is recorded with [PermissionsManager] so the
 * rules screen can still tell "never asked" from "permanently denied".
 */
class MapActivity : AppCompatActivity() {

    private lateinit var mapView: MapView
    private lateinit var binding: ActivityMapBinding
    private var locationManager: LocationManager? = null
    private lateinit var myLocationOverlay: MyLocationNewOverlay
    private var radiusCircle: Polygon? = null
    private var currentRadiusMeters: Float = DEFAULT_RADIUS

    /** False until the user has actually picked a spot (moved the map, searched, or located). */
    private var locationChosen = false

    private val geocoder by lazy { Geocoder(this, Locale.getDefault()) }
    private val geocoderExecutor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    private var lastGeocodedPoint: GeoPoint? = null

    private val locationPermissionRequest = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        PermissionsManager.markRequested(this, AppPermission.LOCATION_FOREGROUND)
        if (results.values.any { it }) {
            startMyLocation()
            goToMyLocation()
        } else {
            Toast.makeText(this, R.string.map_location_permission_denied, Toast.LENGTH_LONG).show()
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        try {
            // Initialize osmdroid configuration
            Configuration.getInstance().load(this, PreferenceManager.getDefaultSharedPreferences(this))
            Configuration.getInstance().userAgentValue = packageName
        } catch (e: Exception) {
            e.printStackTrace()
        }

        // Enable edge-to-edge display
        enableEdgeToEdge()

        binding = ActivityMapBinding.inflate(layoutInflater)
        setContentView(binding.root)

        // Handle window insets for status bar and navigation bar
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { _, windowInsets ->
            val insets = windowInsets.getInsets(WindowInsetsCompat.Type.systemBars())
            // Apply top margin to search card for status bar
            val searchCardParams = binding.searchCard.layoutParams as androidx.constraintlayout.widget.ConstraintLayout.LayoutParams
            searchCardParams.topMargin = insets.top + 16
            binding.searchCard.layoutParams = searchCardParams

            // Apply bottom padding to bottom panel content for navigation bar
            binding.bottomPanelContent.setPadding(
                binding.bottomPanelContent.paddingLeft,
                binding.bottomPanelContent.paddingTop,
                binding.bottomPanelContent.paddingRight,
                20 + insets.bottom
            )
            windowInsets
        }

        // Set up the map
        mapView = binding.map
        mapView.setTileSource(TileSourceFactory.MAPNIK)
        mapView.setMultiTouchControls(true)

        locationManager = getSystemService(LOCATION_SERVICE) as? LocationManager

        // "My location" dot. Turned on in onResume (only with permission) and off in onPause,
        // so GPS is never kept running while the picker is in the background.
        myLocationOverlay = MyLocationNewOverlay(GpsMyLocationProvider(this), mapView)
        mapView.overlays.add(myLocationOverlay)

        // Panning the map by hand counts as choosing a spot.
        mapView.setOnTouchListener { _, event ->
            if (event.actionMasked == MotionEvent.ACTION_MOVE) markChosen()
            false
        }

        // Set up map scroll listener to update coordinates in real-time
        mapView.addMapListener(object : MapListener {
            override fun onScroll(event: ScrollEvent?): Boolean {
                updateCoordinatesDisplay()
                return true
            }

            override fun onZoom(event: ZoomEvent?): Boolean {
                updateCoordinatesDisplay()
                return true
            }
        })

        // Set up search functionality
        binding.searchEditText.setOnEditorActionListener { textView, actionId, event ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH ||
                (event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN)) {
                val query = textView.text.toString().trim()
                if (query.isNotEmpty()) {
                    searchLocation(query)
                }
                // Hide keyboard
                val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
                imm.hideSoftInputFromWindow(textView.windowToken, 0)
                true
            } else {
                false
            }
        }

        // My location button: the only place this screen asks for location.
        binding.myLocationButton.setOnClickListener { onMyLocationClicked() }

        // Set up radius text input
        binding.radiusInput.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) {
                val value = s?.toString()?.toFloatOrNull() ?: DEFAULT_RADIUS
                binding.radiusInputLayout.error =
                    if (value < MIN_RADIUS) getString(R.string.map_radius_minimum, MIN_RADIUS.toInt()) else null
                currentRadiusMeters = value.coerceIn(MIN_RADIUS, MAX_RADIUS)
                updateRadiusDisplayText()
                updateRadiusCircle()
            }
        })

        // Set up preset radius buttons
        binding.radius100m.setOnClickListener { setRadius(100f) }
        binding.radius250m.setOnClickListener { setRadius(250f) }
        binding.radius500m.setOnClickListener { setRadius(500f) }
        binding.radius1km.setOnClickListener { setRadius(1000f) }
        binding.radius2km.setOnClickListener { setRadius(2000f) }

        binding.selectLocationButton.setOnClickListener {
            if (!locationChosen) return@setOnClickListener
            val center = mapView.mapCenter as GeoPoint
            val intent = Intent()
            intent.putExtra("latitude", center.latitude)
            intent.putExtra("longitude", center.longitude)
            intent.putExtra("radius", currentRadiusMeters)
            setResult(Activity.RESULT_OK, intent)
            finish()
        }

        if (savedInstanceState != null) {
            // Rotation etc.: keep the user's spot, zoom and choice.
            mapView.controller.setZoom(savedInstanceState.getDouble(STATE_ZOOM, WORLD_ZOOM))
            mapView.controller.setCenter(
                GeoPoint(savedInstanceState.getDouble(STATE_LAT), savedInstanceState.getDouble(STATE_LON))
            )
            currentRadiusMeters = savedInstanceState.getFloat(STATE_RADIUS, DEFAULT_RADIUS)
            if (savedInstanceState.getBoolean(STATE_CHOSEN)) markChosen()
        } else if (intent.hasExtra(EXTRA_LATITUDE) && intent.hasExtra(EXTRA_LONGITUDE)) {
            // Editing an existing rule: start on its spot and radius.
            val start = GeoPoint(
                intent.getDoubleExtra(EXTRA_LATITUDE, 0.0),
                intent.getDoubleExtra(EXTRA_LONGITUDE, 0.0)
            )
            setRadius(intent.getFloatExtra(EXTRA_RADIUS, DEFAULT_RADIUS).coerceIn(MIN_RADIUS, MAX_RADIUS))
            mapView.controller.setZoom(16.0)
            mapView.controller.setCenter(start)
            markChosen()
        } else {
            binding.radiusInput.setText(DEFAULT_RADIUS.toInt().toString())
            showInitialView()
        }

        updateRadiusDisplayText()
        updateCoordinatesDisplay()

        // Initial circle draw after a short delay to ensure map is ready
        mainHandler.postDelayed({ updateRadiusCircle() }, 500)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        val center = mapView.mapCenter
        outState.putDouble(STATE_LAT, center.latitude)
        outState.putDouble(STATE_LON, center.longitude)
        outState.putDouble(STATE_ZOOM, mapView.zoomLevelDouble)
        outState.putFloat(STATE_RADIUS, currentRadiusMeters)
        outState.putBoolean(STATE_CHOSEN, locationChosen)
    }

    /**
     * Last known position if location access already exists (no prompt), otherwise a world view
     * with nothing selected — never a made-up point such as 0,0 in the Atlantic.
     */
    private fun showInitialView() {
        mapView.controller.setZoom(WORLD_ZOOM)
        mapView.controller.setCenter(WORLD_CENTER)
        if (hasLocationAccess()) goToMyLocation(showUnavailable = false)
    }

    private fun markChosen() {
        if (locationChosen) return
        locationChosen = true
        binding.selectLocationButton.isEnabled = true
        updateCoordinatesDisplay()
    }

    private fun hasLocationAccess(): Boolean =
        PermissionsManager.isGranted(this, AppPermission.LOCATION_FOREGROUND)

    private fun onMyLocationClicked() {
        if (hasLocationAccess()) {
            startMyLocation()
            myLocationOverlay.enableFollowLocation()
            goToMyLocation()
            return
        }

        val showRationale = AppPermission.LOCATION_FOREGROUND.manifestPermissions.any {
            ActivityCompat.shouldShowRequestPermissionRationale(this, it)
        }
        if (PermissionsManager.isPermanentlyDenied(this, AppPermission.LOCATION_FOREGROUND, showRationale)) {
            MaterialAlertDialogBuilder(this)
                .setTitle(R.string.permission_denied_forever_title)
                .setMessage(R.string.permission_denied_forever_body)
                .setPositiveButton(R.string.permission_open_settings) { _, _ ->
                    PermissionsManager.openAppSettings(this)
                }
                .setNegativeButton(R.string.cancel, null)
                .show()
            return
        }

        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.permission_location_title)
            .setMessage(R.string.permission_location_body)
            .setPositiveButton(R.string.permission_continue) { _, _ ->
                locationPermissionRequest.launch(AppPermission.LOCATION_FOREGROUND.manifestPermissions)
            }
            .setNegativeButton(R.string.permission_not_now, null)
            .show()
    }

    private fun setRadius(meters: Float) {
        currentRadiusMeters = meters
        binding.radiusInput.setText(meters.toInt().toString())
        // Cursor to end
        binding.radiusInput.setSelection(binding.radiusInput.text?.length ?: 0)
        updateRadiusDisplayText()
        updateRadiusCircle()
    }

    private fun updateRadiusDisplayText() {
        binding.radiusDisplayText.text = if (currentRadiusMeters >= 1000) {
            getString(R.string.map_radius_about_km, currentRadiusMeters / 1000)
        } else {
            getString(R.string.map_radius_about_m, currentRadiusMeters.toInt())
        }
    }

    private fun updateRadiusCircle() {
        val center = mapView.mapCenter as GeoPoint

        // Remove old circle if exists
        radiusCircle?.let { mapView.overlays.remove(it) }

        // Create new circle
        radiusCircle = Polygon(mapView).apply {
            points = Polygon.pointsAsCircle(center, currentRadiusMeters.toDouble())
            fillPaint.color = Color.argb(50, 33, 150, 243)  // Semi-transparent blue
            outlinePaint.color = Color.argb(200, 33, 150, 243)  // More opaque blue border
            outlinePaint.strokeWidth = 3f
        }

        mapView.overlays.add(radiusCircle)
        mapView.invalidate()
    }

    private fun updateCoordinatesDisplay() {
        val center = mapView.mapCenter as GeoPoint

        // Update radius circle position
        updateRadiusCircle()

        if (!locationChosen) {
            binding.coordinatesText.setText(R.string.map_no_location_selected)
            binding.addressText.visibility = android.view.View.GONE
            return
        }

        binding.coordinatesText.text = String.format(
            Locale.US,
            "%.5f, %.5f",
            center.latitude,
            center.longitude
        )

        // Debounce reverse geocoding to avoid too many requests
        val currentPoint = GeoPoint(center.latitude, center.longitude)
        if (lastGeocodedPoint == null ||
            lastGeocodedPoint!!.distanceToAsDouble(currentPoint) > 50) { // Only geocode if moved > 50m
            lastGeocodedPoint = currentPoint
            reverseGeocode(center.latitude, center.longitude)
        }
    }

    /** Posts [block] to the UI thread, dropping it if the screen has gone in the meantime. */
    private fun postToUi(block: () -> Unit) {
        mainHandler.post { if (!isFinishing && !isDestroyed) block() }
    }

    private fun reverseGeocode(latitude: Double, longitude: Double) {
        if (geocoderExecutor.isShutdown) return
        geocoderExecutor.execute {
            try {
                @Suppress("DEPRECATION")
                val addresses = geocoder.getFromLocation(latitude, longitude, 1)
                if (!addresses.isNullOrEmpty()) {
                    val address = addresses[0]
                    val addressText = buildString {
                        address.thoroughfare?.let { append(it) }
                        address.locality?.let {
                            if (isNotEmpty()) append(", ")
                            append(it)
                        }
                        address.adminArea?.let {
                            if (isNotEmpty()) append(", ")
                            append(it)
                        }
                    }
                    postToUi {
                        if (addressText.isNotEmpty()) {
                            binding.addressText.text = addressText
                            binding.addressText.visibility = android.view.View.VISIBLE
                        } else {
                            binding.addressText.visibility = android.view.View.GONE
                        }
                    }
                }
            } catch (e: IOException) {
                postToUi { binding.addressText.visibility = android.view.View.GONE }
            }
        }
    }

    private fun searchLocation(query: String) {
        if (geocoderExecutor.isShutdown) return
        geocoderExecutor.execute {
            try {
                @Suppress("DEPRECATION")
                val addresses = geocoder.getFromLocationName(query, 1)
                if (!addresses.isNullOrEmpty()) {
                    val address = addresses[0]
                    val geoPoint = GeoPoint(address.latitude, address.longitude)
                    postToUi {
                        myLocationOverlay.disableFollowLocation()
                        mapView.controller.setZoom(16.0)
                        mapView.controller.animateTo(geoPoint)
                        markChosen()
                    }
                } else {
                    postToUi {
                        Toast.makeText(this, R.string.map_location_not_found, Toast.LENGTH_SHORT).show()
                    }
                }
            } catch (e: IOException) {
                postToUi {
                    Toast.makeText(this, R.string.map_search_failed, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    /** Shows the "my location" dot. Does nothing without permission. */
    @SuppressLint("MissingPermission")
    private fun startMyLocation() {
        if (hasLocationAccess()) myLocationOverlay.enableMyLocation()
    }

    /**
     * Centres the map on the phone's position. Never prompts.
     *
     * Uses the freshest last-known fix from any provider; with none (a phone that has not
     * located itself lately), asks once for a current one.
     */
    @SuppressLint("MissingPermission")
    private fun goToMyLocation(showUnavailable: Boolean = true) {
        if (!hasLocationAccess()) return
        val lm = locationManager ?: return
        val lastKnown = try {
            lm.getProviders(true)
                .mapNotNull { lm.getLastKnownLocation(it) }
                .maxByOrNull { it.time }
        } catch (e: SecurityException) {
            null
        }
        if (lastKnown != null) {
            centreOn(lastKnown)
            return
        }

        // "fused" is LocationManager.FUSED_PROVIDER, named only from API 31 but present earlier
        // on many phones.
        val enabled = lm.getProviders(true)
        val provider = listOf("fused", LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER)
            .firstOrNull { it in enabled }
        if (provider == null) {
            if (showUnavailable) showLocationUnavailable()
            return
        }
        LocationManagerCompat.getCurrentLocation(
            lm, provider, null as android.os.CancellationSignal?, ContextCompat.getMainExecutor(this)
        ) { location: Location? ->
            if (isFinishing || isDestroyed) return@getCurrentLocation
            if (location != null) centreOn(location)
            else if (showUnavailable) showLocationUnavailable()
        }
    }

    private fun centreOn(location: Location) {
        mapView.controller.setZoom(15.0)
        mapView.controller.setCenter(GeoPoint(location.latitude, location.longitude))
        markChosen()
    }

    private fun showLocationUnavailable() {
        Toast.makeText(this, R.string.map_location_unavailable, Toast.LENGTH_LONG).show()
    }

    override fun onResume() {
        super.onResume()
        mapView.onResume()
        startMyLocation()
    }

    override fun onPause() {
        super.onPause()
        myLocationOverlay.disableMyLocation()
        mapView.onPause()
    }

    override fun onDestroy() {
        super.onDestroy()
        mainHandler.removeCallbacksAndMessages(null)
        geocoderExecutor.shutdownNow()
    }

    companion object {
        /** Optional starting point when editing an existing rule. */
        const val EXTRA_LATITUDE = "latitude"
        const val EXTRA_LONGITUDE = "longitude"
        const val EXTRA_RADIUS = "radius"

        private const val MIN_RADIUS = 100f
        private const val MAX_RADIUS = 50_000f
        private const val DEFAULT_RADIUS = 100f
        private const val WORLD_ZOOM = 2.5
        private val WORLD_CENTER = GeoPoint(20.0, 0.0)

        private const val STATE_LAT = "lat"
        private const val STATE_LON = "lon"
        private const val STATE_ZOOM = "zoom"
        private const val STATE_RADIUS = "radius"
        private const val STATE_CHOSEN = "chosen"
    }
}
