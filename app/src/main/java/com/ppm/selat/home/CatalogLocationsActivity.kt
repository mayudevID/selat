package com.ppm.selat.home

import android.os.Bundle
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.GoogleMap
import com.google.android.gms.maps.OnMapReadyCallback
import com.google.android.gms.maps.SupportMapFragment
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.MarkerOptions
import com.ppm.selat.SelatActivity
import com.ppm.selat.core.domain.model.RentalLocation
import com.ppm.selat.core.domain.model.AuthenticationState
import com.ppm.selat.core.domain.result.Resource
import com.ppm.selat.databinding.ActivityCatalogLocationsBinding
import org.koin.androidx.viewmodel.ext.android.viewModel

class CatalogLocationsActivity : SelatActivity(), OnMapReadyCallback {
    private val model: CatalogHomeViewModel by viewModel()
    private lateinit var binding: ActivityCatalogLocationsBinding
    private var locations: List<RentalLocation> = emptyList()
    private var map: GoogleMap? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityCatalogLocationsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        supportActionBar?.hide()
        binding.back.setOnClickListener { finish() }
        model.authentication.observe(this) { state ->
            if (state != null && state !is AuthenticationState.Authenticated && state != AuthenticationState.Initializing) finish()
        }
        (supportFragmentManager.findFragmentById(com.ppm.selat.R.id.map) as? SupportMapFragment)?.getMapAsync(this)
        model.locations().observe(this) { result ->
            when (result) {
                is Resource.Loading -> binding.status.text = "Memuat lokasi..."
                is Resource.Success -> {
                    locations = result.data.orEmpty()
                    binding.status.text = if (locations.isEmpty()) "Belum ada lokasi aktif." else "Lokasi rental aktif"
                    binding.locationList.text = locations.joinToString("\n\n") {
                        "${it.name}\n${it.address}, ${it.city}, ${it.province}"
                    }
                    renderMarkers()
                }
                is Resource.Error -> binding.status.text = result.message ?: "Lokasi belum dapat dimuat."
            }
        }
    }

    override fun onMapReady(googleMap: GoogleMap) {
        map = googleMap
        googleMap.uiSettings.isZoomControlsEnabled = true
        googleMap.uiSettings.isCompassEnabled = true
        renderMarkers()
    }

    private fun renderMarkers() {
        val googleMap = map ?: return
        googleMap.clear()
        val withCoordinates = locations.mapNotNull { location ->
            val lat = location.latitude ?: return@mapNotNull null
            val lng = location.longitude ?: return@mapNotNull null
            if (lat !in -90.0..90.0 || lng !in -180.0..180.0) return@mapNotNull null
            location to LatLng(lat, lng)
        }
        withCoordinates.forEach { (location, point) ->
            googleMap.addMarker(MarkerOptions().position(point).title(location.name).snippet("${location.address}, ${location.city}"))
        }
        withCoordinates.firstOrNull()?.second?.let { googleMap.moveCamera(CameraUpdateFactory.newLatLngZoom(it, 10f)) }
    }
}
