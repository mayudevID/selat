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
import org.koin.androidx.viewmodel.ext.android.viewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

class CatalogHomeActivity : SelatActivity() {
    private val model: CatalogHomeViewModel by viewModel()
    private lateinit var binding: ActivityCatalogHomeBinding
    private val adapter = CatalogCarAdapter { item ->
        startActivity(Intent(this, CatalogDetailActivity::class.java).putExtra(CatalogDetailActivity.EXTRA_CAR_ID, item.id))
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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityCatalogHomeBinding.inflate(layoutInflater)
        setContentView(binding.root)
        supportActionBar?.hide()
        binding.carList.layoutManager = LinearLayoutManager(this)
        binding.carList.adapter = adapter
        binding.carList.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(view: RecyclerView, dx: Int, dy: Int) {
                if (dy > 0 && !view.canScrollVertically(1)) model.loadMore()
            }
        })
        binding.profileButton.setOnClickListener { startActivity(Intent(this, SupabaseAccountActivity::class.java)) }
        binding.locationButton.setOnClickListener { startActivity(Intent(this, CatalogLocationsActivity::class.java)) }
        binding.retry.setOnClickListener { model.search(currentFilter(), debounce = false) }
        binding.searchInput.doAfterTextChanged {
            searchText = it?.toString().orEmpty()
            model.search(currentFilter())
        }
        binding.manufacturerFilter.onItemSelectedListener = selection { position ->
            selectedManufacturer = manufacturerIds.getOrNull(position)
            model.search(currentFilter())
        }
        binding.typeFilter.onItemSelectedListener = selection { position ->
            selectedType = types.getOrNull(position)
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
                manufacturerIds = listOf(null) + rows.map { it.id }
                binding.manufacturerFilter.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, listOf("Semua merek") + rows.map { it.name })
                binding.manufacturerFilter.setSelection(0)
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
                    val found = items.map { it.vehicleType }.distinct().sorted()
                    val newTypes = listOf(null) + found.map { it }
                    if (newTypes != types) {
                        types = newTypes
                        binding.typeFilter.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, listOf("Semua tipe") + found)
                        binding.typeFilter.setSelection(0)
                    }
                }
                is Resource.Error -> {
                    binding.loading.visibility = View.GONE
                    binding.status.text = state.message ?: "Katalog belum dapat dimuat."
                    binding.status.visibility = View.VISIBLE
                    binding.retry.visibility = View.VISIBLE
                }
            }
        }
        model.loadManufacturers()
        model.search(CarCatalogFilter(), debounce = false)
    }

    private fun currentFilter() = CarCatalogFilter(searchText, selectedManufacturer, selectedType)

    private fun selection(onSelect: (Int) -> Unit) = object : android.widget.AdapterView.OnItemSelectedListener {
        override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
        override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) = onSelect(position)
    }

}
