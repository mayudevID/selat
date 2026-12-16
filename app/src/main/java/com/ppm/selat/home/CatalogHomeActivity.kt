package com.ppm.selat.home

import android.content.Intent
import android.graphics.BitmapFactory
import android.os.Bundle
import android.view.View
import android.widget.ArrayAdapter
import androidx.core.widget.doAfterTextChanged
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.lifecycle.lifecycleScope
import com.ppm.selat.SelatActivity
import com.ppm.selat.auth.login.LoginActivity
import com.ppm.selat.core.domain.model.AuthenticationState
import com.ppm.selat.core.domain.model.CarCatalogFilter
import com.ppm.selat.core.domain.result.Resource
import com.ppm.selat.databinding.ActivityCatalogHomeBinding
import com.ppm.selat.migration.SupabaseAccountActivity
import com.ppm.selat.detail_car.DetailCarActivity
import org.koin.androidx.viewmodel.ext.android.viewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

class CatalogHomeActivity : SelatActivity() {
    private val model: CatalogHomeViewModel by viewModel()
    private lateinit var binding: ActivityCatalogHomeBinding
    private val adapter = CatalogCarAdapter { item ->
        startActivity(Intent(this, DetailCarActivity::class.java).putExtra(DetailCarActivity.EXTRA_CAR_ID, item.id))
    }
    private var manufacturerIds: List<String?> = listOf(null)
    private var types: List<String?> = listOf(null)
    private var selectedManufacturer: String? = null
    private var selectedType: String? = null
    private var searchText = ""
    private var authenticationAccepted = false
    private var avatarRequest: Job? = null
    private var avatarOwner: String? = null
    private var avatarPath: String? = null
    private var updatingFilters = false
    private var paginationFailed = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        searchText = savedInstanceState?.getString(STATE_QUERY).orEmpty()
        selectedManufacturer = savedInstanceState?.getString(STATE_MANUFACTURER)
            ?: intent.getStringExtra(EXTRA_MANUFACTURER_ID)
        selectedType = savedInstanceState?.getString(STATE_TYPE)
            ?: intent.getStringExtra(EXTRA_VEHICLE_TYPE)
        binding = ActivityCatalogHomeBinding.inflate(layoutInflater)
        setContentView(binding.root)
        supportActionBar?.hide()
        binding.searchInput.setText(searchText)
        binding.carList.layoutManager = LinearLayoutManager(this)
        binding.carList.adapter = adapter
        binding.carList.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(view: RecyclerView, dx: Int, dy: Int) {
                if (dy > 0 && !view.canScrollVertically(1)) model.loadMore()
            }
        })
        binding.profileButton.setOnClickListener { startActivity(Intent(this, SupabaseAccountActivity::class.java)) }
        binding.locationButton.setOnClickListener { startActivity(Intent(this, CatalogLocationsActivity::class.java)) }
        binding.retry.setOnClickListener {
            if (paginationFailed) model.retryLoadMore() else model.search(currentFilter(), debounce = false)
        }
        binding.searchInput.doAfterTextChanged {
            searchText = it?.toString().orEmpty()
            model.search(currentFilter())
        }
        binding.manufacturerFilter.onItemSelectedListener = selection { position ->
            if (updatingFilters) return@selection
            val value = manufacturerIds.getOrNull(position)
            if (selectedManufacturer == value) return@selection
            selectedManufacturer = value
            model.search(currentFilter())
        }
        binding.typeFilter.onItemSelectedListener = selection { position ->
            if (updatingFilters) return@selection
            val value = types.getOrNull(position)
            if (selectedType == value) return@selection
            selectedType = value
            model.search(currentFilter())
        }
        model.user.observe(this) { user ->
            binding.greeting.text = user.name?.takeIf(String::isNotBlank)?.let { name -> "Selamat datang, $name" } ?: "Selamat datang"
            if (user.id != avatarOwner) {
                avatarOwner = user.id
                avatarPath = null
                avatarRequest?.cancel()
                binding.avatar.setImageResource(com.ppm.selat.core.R.drawable.temp_pp)
            }
            val path = user.photoUrl?.takeIf(String::isNotBlank) ?: return@observe
            if (avatarPath == path) return@observe
            val ownerId = user.id ?: return@observe
            avatarRequest?.cancel()
            avatarRequest = lifecycleScope.launch {
                model.downloadAvatar().collect { result ->
                    val current = model.user.value
                    if (result is Resource.Success && current?.id == ownerId && current.photoUrl == path && avatarOwner == ownerId) {
                        val bytes = result.data
                        if (bytes != null) BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.let { bitmap ->
                            binding.avatar.setImageBitmap(bitmap)
                            avatarPath = path
                        }
                    }
                }
            }
        }
        model.authentication.observe(this) { state ->
            when (state) {
                is AuthenticationState.Authenticated -> authenticationAccepted = true
                AuthenticationState.PasswordRecovery -> {
                    startActivity(Intent(this, SupabaseAccountActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)); finish()
                }
                AuthenticationState.Initializing, null -> Unit
                else -> if (!authenticationAccepted) {
                    startActivity(Intent(this, LoginActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)); finish()
                } else {
                    startActivity(Intent(this, LoginActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)); finish()
                }
            }
        }
        model.manufacturers.observe(this) { state ->
            if (state is Resource.Success) {
                val rows = state.data.orEmpty()
                val previousSelection = selectedManufacturer
                manufacturerIds = listOf(null) + rows.map { it.id }
                binding.manufacturerFilter.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, listOf("Semua merek") + rows.map { it.name })
                val selection = manufacturerIds.indexOf(previousSelection).takeIf { it >= 0 } ?: 0
                updatingFilters = true
                selectedManufacturer = manufacturerIds[selection]
                binding.manufacturerFilter.setSelection(selection, false)
                updatingFilters = false
            }
        }
        model.vehicleTypes.observe(this) { state ->
            if (state is Resource.Success) {
                val previousSelection = selectedType
                val values = state.data.orEmpty()
                types = listOf(null) + values
                val selection = types.indexOf(previousSelection).takeIf { it >= 0 } ?: 0
                updatingFilters = true
                selectedType = types[selection]
                binding.typeFilter.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, listOf("Semua tipe") + values)
                binding.typeFilter.setSelection(selection, false)
                updatingFilters = false
            }
        }
        model.cars.observe(this) { state ->
            when (state) {
                is Resource.Loading -> { binding.loading.visibility = View.VISIBLE; binding.retry.visibility = View.GONE; binding.status.visibility = View.GONE }
                is Resource.Success -> {
                    binding.loading.visibility = View.GONE
                    val items = state.data?.items.orEmpty()
                    adapter.setItems(items)
                    binding.status.text = if (items.isEmpty()) "Kendaraan tidak ditemukan." else ""
                    binding.status.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
                    paginationFailed = false
                }
                is Resource.Error -> {
                    paginationFailed = false
                    binding.loading.visibility = View.GONE
                    binding.status.text = state.message ?: "Katalog belum dapat dimuat."
                    binding.status.visibility = View.VISIBLE
                    binding.retry.visibility = View.VISIBLE
                }
            }
        }
        model.paginationError.observe(this) { error ->
            paginationFailed = error != null
            if (error != null) {
                binding.status.text = error
                binding.status.visibility = View.VISIBLE
                binding.retry.text = "Coba lagi"
                binding.retry.visibility = View.VISIBLE
            } else if (model.cars.value is Resource.Success) {
                binding.retry.visibility = View.GONE
                binding.retry.text = "Coba kembali"
                binding.status.visibility = View.GONE
            }
        }
        model.loadManufacturers()
        model.loadVehicleTypes()
        model.search(currentFilter(), debounce = false)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString(STATE_QUERY, searchText)
        selectedManufacturer?.let { outState.putString(STATE_MANUFACTURER, it) }
        selectedType?.let { outState.putString(STATE_TYPE, it) }
        super.onSaveInstanceState(outState)
    }

    private fun currentFilter() = CarCatalogFilter(searchText, selectedManufacturer, selectedType)

    private fun selection(onSelect: (Int) -> Unit) = object : android.widget.AdapterView.OnItemSelectedListener {
        override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
        override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) = onSelect(position)
    }

    companion object {
        const val EXTRA_MANUFACTURER_ID = "catalog_manufacturer_id"
        const val EXTRA_VEHICLE_TYPE = "catalog_vehicle_type"
        const val STATE_QUERY = "catalog_query"
        const val STATE_MANUFACTURER = "catalog_manufacturer"
        const val STATE_TYPE = "catalog_type"
    }
}
