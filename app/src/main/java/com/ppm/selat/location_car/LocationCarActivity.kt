package com.ppm.selat.location_car

import com.ppm.selat.SelatActivity

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.view.View
import androidx.core.content.ContextCompat
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.GoogleMap
import com.google.android.gms.maps.OnMapReadyCallback
import com.google.android.gms.maps.SupportMapFragment
import com.google.android.gms.maps.model.BitmapDescriptor
import com.google.android.gms.maps.model.BitmapDescriptorFactory
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.MarkerOptions
import com.ppm.selat.R
import com.ppm.selat.core.domain.model.Car
import com.ppm.selat.navigation.requireCarData
import com.ppm.selat.databinding.ActivityLocationCarBinding
import com.ppm.selat.home.CatalogHomeViewModel
import com.ppm.selat.core.domain.model.RentalLocation
import com.ppm.selat.core.domain.result.Resource
import com.ppm.selat.core.domain.model.AuthenticationState
import com.ppm.selat.auth.login.LoginActivity
import org.koin.androidx.viewmodel.ext.android.viewModel

class LocationCarActivity : SelatActivity(), OnMapReadyCallback {

    private val catalogViewModel: CatalogHomeViewModel by viewModel()

    private lateinit var mMap: GoogleMap
    private lateinit var binding: ActivityLocationCarBinding
    private lateinit var carData: Car
    private var locations: List<RentalLocation> = emptyList()
    private var catalogMap: GoogleMap? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (com.ppm.selat.BuildConfig.SUPABASE_AUTH_ENABLED) {
            if (!intent.getBooleanExtra(EXTRA_RENTAL_LOCATIONS, false)) {
                blockLegacyCatalogFlow()
                return
            }
            showRentalLocations()
            return
        }
        if (blockLegacyCatalogFlow()) return
        binding = ActivityLocationCarBinding.inflate(layoutInflater)
        setContentView(binding.root)

        carData = intent.requireCarData()

        supportActionBar?.hide()

        val mapFragment = supportFragmentManager
            .findFragmentById(R.id.map) as SupportMapFragment
        mapFragment.getMapAsync(this)

        setUpListener()
    }

    private fun showRentalLocations() {
        binding = ActivityLocationCarBinding.inflate(layoutInflater)
        setContentView(binding.root)
        supportActionBar?.hide()
        binding.locationTitle.visibility = View.VISIBLE
        binding.locationList.visibility = View.VISIBLE
        binding.backButton.setOnClickListener { finish() }
        catalogViewModel.authentication.observe(this) { state ->
            when (state) {
                is AuthenticationState.Authenticated, AuthenticationState.Initializing, null -> Unit
                AuthenticationState.PasswordRecovery -> {
                    startActivity(android.content.Intent(this, com.ppm.selat.migration.SupabaseAccountActivity::class.java))
                    finish()
                }
                else -> {
                    startActivity(android.content.Intent(this, LoginActivity::class.java).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK))
                    finish()
                }
            }
        }
        (supportFragmentManager.findFragmentById(R.id.map) as? SupportMapFragment)?.getMapAsync(this)
        catalogViewModel.locations().observe(this) { result ->
            when (result) {
                is Resource.Loading -> binding.locationList.text = "Memuat lokasi rental..."
                is Resource.Success -> {
                    locations = result.data.orEmpty()
                    binding.locationList.text = locations.takeIf { it.isNotEmpty() }?.joinToString("\n\n") {
                        "${it.name}\n${it.address}\n${it.city}, ${it.province}"
                    } ?: "Belum ada lokasi rental aktif."
                    renderRentalMarkers()
                }
                is Resource.Error -> binding.locationList.text = result.message ?: "Lokasi rental belum dapat dimuat."
            }
        }
    }

    override fun onMapReady(googleMap: GoogleMap) {
        if (com.ppm.selat.BuildConfig.SUPABASE_AUTH_ENABLED) {
            catalogMap = googleMap
            googleMap.uiSettings.isZoomControlsEnabled = true
            googleMap.uiSettings.isCompassEnabled = true
            renderRentalMarkers()
            return
        }
        mMap = googleMap

        mMap.uiSettings.isZoomControlsEnabled = true
        mMap.uiSettings.isIndoorLevelPickerEnabled = true
        mMap.uiSettings.isCompassEnabled = true
        mMap.uiSettings.isMapToolbarEnabled = true

        val locationCar = LatLng(carData.latLng[0], carData.latLng[1])

        val poiMarker = mMap.addMarker(
            MarkerOptions()
                .position(locationCar)
                .title("${carData.carManufacturer} - ${carData.carBrand}")
                .icon(bitmapFromVector(this@LocationCarActivity, R.drawable.car_marker))
        )
        mMap.moveCamera(CameraUpdateFactory.newLatLngZoom(locationCar, 15f))

        poiMarker?.showInfoWindow()
    }

    private fun renderRentalMarkers() {
        val map = catalogMap ?: return
        map.clear()
        val valid = locations.mapNotNull { location ->
            val lat = location.latitude ?: return@mapNotNull null
            val lng = location.longitude ?: return@mapNotNull null
            if (!lat.isFinite() || !lng.isFinite() || lat !in -90.0..90.0 || lng !in -180.0..180.0) return@mapNotNull null
            location to LatLng(lat, lng)
        }
        valid.forEach { (location, point) ->
            map.addMarker(MarkerOptions().position(point).title(location.name).snippet("${location.address}, ${location.city}, ${location.province}"))
        }
        valid.firstOrNull()?.second?.let { map.moveCamera(CameraUpdateFactory.newLatLngZoom(it, 10f)) }
    }

    companion object { const val EXTRA_RENTAL_LOCATIONS = "show_rental_locations" }

    private fun setUpListener() {
        binding.backButton.setOnClickListener {
            finish()
        }
    }

    private fun bitmapFromVector(context: Context, vectorResId: Int): BitmapDescriptor {
        val vectorDrawable: Drawable? = ContextCompat.getDrawable(context, vectorResId)
        vectorDrawable!!.setBounds(
            0,
            0,
            vectorDrawable.intrinsicWidth,
            vectorDrawable.intrinsicHeight
        )
        val bitmap: Bitmap = Bitmap.createBitmap(
            vectorDrawable.intrinsicWidth,
            vectorDrawable.intrinsicHeight,
            Bitmap.Config.ARGB_8888
        )
        val canvas = Canvas(bitmap)
        vectorDrawable.draw(canvas)
        return BitmapDescriptorFactory.fromBitmap(bitmap)
    }
}
