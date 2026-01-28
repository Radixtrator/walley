package com.radixtrator.wall_e

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.location.Geocoder
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.preference.PreferenceManager
import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationServices
import com.radixtrator.wall_e.databinding.ActivityMapBinding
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

class MapActivity : AppCompatActivity() {

    private lateinit var mapView: MapView
    private lateinit var binding: ActivityMapBinding
    private lateinit var fusedLocationClient: FusedLocationProviderClient
    private lateinit var myLocationOverlay: MyLocationNewOverlay
    private var radiusCircle: Polygon? = null
    private var currentRadiusMeters: Float = 100f
    
    private val geocoder by lazy { Geocoder(this, Locale.getDefault()) }
    private val geocoderExecutor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    private var lastGeocodedPoint: GeoPoint? = null

    private val locationPermissionRequest = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        when {
            permissions.getOrDefault(Manifest.permission.ACCESS_FINE_LOCATION, false) -> {
                enableMyLocation()
            }
            permissions.getOrDefault(Manifest.permission.ACCESS_COARSE_LOCATION, false) -> {
                enableMyLocation()
            }
            else -> {
                // No location access granted - show default location
                mapView.controller.setCenter(GeoPoint(0.0, 0.0))
            }
        }
    }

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
        mapView.controller.setZoom(15.0)

        fusedLocationClient = LocationServices.getFusedLocationProviderClient(this)

        // Set up my location overlay
        myLocationOverlay = MyLocationNewOverlay(GpsMyLocationProvider(this), mapView)
        myLocationOverlay.enableMyLocation()
        mapView.overlays.add(myLocationOverlay)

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

        // My location button
        binding.myLocationButton.setOnClickListener {
            enableMyLocation()
        }

        // Set up radius text input
        binding.radiusInput.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) {
                val value = s?.toString()?.toFloatOrNull() ?: 100f
                currentRadiusMeters = value.coerceIn(10f, 50000f) // Min 10m, max 50km
                updateRadiusDisplayText()
                updateRadiusCircle()
            }
        })
        
        // Set up preset radius buttons
        binding.radius50m.setOnClickListener { setRadius(50f) }
        binding.radius100m.setOnClickListener { setRadius(100f) }
        binding.radius250m.setOnClickListener { setRadius(250f) }
        binding.radius500m.setOnClickListener { setRadius(500f) }
        binding.radius1km.setOnClickListener { setRadius(1000f) }
        
        // Initialize radius display
        updateRadiusDisplayText()

        binding.selectLocationButton.setOnClickListener {
            val center = mapView.mapCenter as GeoPoint
            val intent = Intent()
            intent.putExtra("latitude", center.latitude)
            intent.putExtra("longitude", center.longitude)
            intent.putExtra("radius", currentRadiusMeters)
            setResult(Activity.RESULT_OK, intent)
            finish()
        }

        enableMyLocation()
        
        // Initial circle draw after a short delay to ensure map is ready
        mainHandler.postDelayed({ updateRadiusCircle() }, 500)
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
            String.format(Locale.US, "about %.1f km", currentRadiusMeters / 1000)
        } else {
            "about ${currentRadiusMeters.toInt()} m"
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
        binding.coordinatesText.text = String.format(
            Locale.US,
            "%.5f, %.5f",
            center.latitude,
            center.longitude
        )
        
        // Update radius circle position
        updateRadiusCircle()
        
        // Debounce reverse geocoding to avoid too many requests
        val currentPoint = GeoPoint(center.latitude, center.longitude)
        if (lastGeocodedPoint == null || 
            lastGeocodedPoint!!.distanceToAsDouble(currentPoint) > 50) { // Only geocode if moved > 50m
            lastGeocodedPoint = currentPoint
            reverseGeocode(center.latitude, center.longitude)
        }
    }
    
    private fun reverseGeocode(latitude: Double, longitude: Double) {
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
                    mainHandler.post {
                        if (addressText.isNotEmpty()) {
                            binding.addressText.text = addressText
                            binding.addressText.visibility = android.view.View.VISIBLE
                        } else {
                            binding.addressText.visibility = android.view.View.GONE
                        }
                    }
                }
            } catch (e: IOException) {
                mainHandler.post {
                    binding.addressText.visibility = android.view.View.GONE
                }
            }
        }
    }
    
    private fun searchLocation(query: String) {
        geocoderExecutor.execute {
            try {
                @Suppress("DEPRECATION")
                val addresses = geocoder.getFromLocationName(query, 1)
                if (!addresses.isNullOrEmpty()) {
                    val address = addresses[0]
                    val geoPoint = GeoPoint(address.latitude, address.longitude)
                    mainHandler.post {
                        mapView.controller.animateTo(geoPoint)
                        mapView.controller.setZoom(16.0)
                    }
                } else {
                    mainHandler.post {
                        android.widget.Toast.makeText(
                            this@MapActivity,
                            "Location not found",
                            android.widget.Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            } catch (e: IOException) {
                mainHandler.post {
                    android.widget.Toast.makeText(
                        this@MapActivity,
                        "Search failed. Check your connection.",
                        android.widget.Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun enableMyLocation() {
        if (ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.ACCESS_FINE_LOCATION
            ) == PackageManager.PERMISSION_GRANTED || ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.ACCESS_COARSE_LOCATION
            ) == PackageManager.PERMISSION_GRANTED
        ) {
            myLocationOverlay.enableMyLocation()
            myLocationOverlay.enableFollowLocation()
            
            fusedLocationClient.lastLocation.addOnSuccessListener { location ->
                if (location != null) {
                    val currentLocation = GeoPoint(location.latitude, location.longitude)
                    mapView.controller.setCenter(currentLocation)
                    mapView.controller.setZoom(15.0)
                } else {
                    // Default location if no location available
                    mapView.controller.setCenter(GeoPoint(0.0, 0.0))
                }
            }
        } else {
            locationPermissionRequest.launch(
                arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION
                )
            )
        }
    }

    override fun onResume() {
        super.onResume()
        mapView.onResume()
    }

    override fun onPause() {
        super.onPause()
        mapView.onPause()
    }
    
    override fun onDestroy() {
        super.onDestroy()
        geocoderExecutor.shutdown()
    }
}
