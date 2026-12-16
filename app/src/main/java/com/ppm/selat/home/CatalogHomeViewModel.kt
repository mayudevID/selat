package com.ppm.selat.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.asLiveData
import androidx.lifecycle.viewModelScope
import com.ppm.selat.core.domain.model.CarCatalogFilter
import com.ppm.selat.core.domain.model.CarCatalogPage
import com.ppm.selat.core.domain.model.CatalogManufacturer
import com.ppm.selat.core.domain.result.Resource
import com.ppm.selat.core.domain.usecase.AuthUseCase
import com.ppm.selat.core.domain.usecase.CarCatalogUseCase
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

class CatalogHomeViewModel(auth: AuthUseCase, private val catalog: CarCatalogUseCase) : ViewModel() {
    private val authUseCase = auth
    val user = auth.observeUser().asLiveData()
    val authentication = auth.observeAuthenticationState().asLiveData()
    private val mutableManufacturers = MutableStateFlow<Resource<List<CatalogManufacturer>>>(Resource.Loading())
    val manufacturers = mutableManufacturers.asLiveData()
    val manufacturerState = mutableManufacturers.asStateFlow()
    private val mutableCars = MutableStateFlow<Resource<CarCatalogPage>>(Resource.Loading())
    val cars = mutableCars.asLiveData()
    val carsState = mutableCars.asStateFlow()
    private var request: Job? = null
    private var currentFilter = CarCatalogFilter()
    private var generation = 0
    private var nextOffset: Int? = null
    private var loadingMore = false
    private val mutablePaginationLoading = MutableStateFlow(false)
    val paginationLoading = mutablePaginationLoading.asLiveData()
    val paginationLoadingState = mutablePaginationLoading.asStateFlow()
    private val mutablePaginationError = MutableStateFlow<String?>(null)
    val paginationError = mutablePaginationError.asLiveData()
    val paginationErrorState = mutablePaginationError.asStateFlow()
    private var manufacturerRequest: Job? = null

    fun loadManufacturers() {
        manufacturerRequest?.cancel()
        manufacturerRequest = viewModelScope.launch {
            catalog.manufacturers().collect { mutableManufacturers.value = it }
        }
    }

    private val mutableVehicleTypes = MutableStateFlow<Resource<List<String>>>(Resource.Loading())
    val vehicleTypes = mutableVehicleTypes.asLiveData()
    val vehicleTypeState = mutableVehicleTypes.asStateFlow()
    private var typeRequest: Job? = null
    fun loadVehicleTypes() {
        typeRequest?.cancel()
        typeRequest = viewModelScope.launch {
            catalog.vehicleTypes().collect { mutableVehicleTypes.value = it }
        }
    }

    fun search(filter: CarCatalogFilter, debounce: Boolean = true) {
        currentFilter = filter
        nextOffset = null
        loadingMore = false
        mutablePaginationLoading.value = false
        mutablePaginationError.value = null
        val ownGeneration = ++generation
        request?.cancel()
        request = viewModelScope.launch {
            if (debounce) delay(300)
            catalog.cars(filter).collect { state ->
                if (generation == ownGeneration) {
                    if (state is Resource.Success) nextOffset = state.data?.nextOffset
                    mutableCars.value = state
                }
            }
        }
    }

    /** Reload the current query and filters from the first page. */
    fun refresh() = search(currentFilter, debounce = false)

    fun clearResults() {
        ++generation
        request?.cancel()
        request = null
        nextOffset = null
        loadingMore = false
        mutablePaginationLoading.value = false
        currentFilter = CarCatalogFilter()
        mutablePaginationError.value = null
        mutableCars.value = Resource.Success(CarCatalogPage(emptyList(), null))
    }

    fun loadMore() {
        val offset = nextOffset ?: return
        if (loadingMore || mutablePaginationError.value != null) return
        loadingMore = true
        mutablePaginationLoading.value = true
        mutablePaginationError.value = null
        val ownGeneration = generation
        request = viewModelScope.launch {
            try {
                catalog.cars(currentFilter, offset).collect { state ->
                if (generation != ownGeneration) return@collect
                when (state) {
                    is Resource.Success -> {
                        val previous = (mutableCars.value as? Resource.Success)?.data?.items.orEmpty()
                        val page = state.data
                        if (page != null) {
                            val combined = (previous + page.items).distinctBy { it.id }
                            nextOffset = page.nextOffset
                            mutableCars.value = Resource.Success(CarCatalogPage(combined, page.nextOffset))
                        }
                        loadingMore = false
                        mutablePaginationLoading.value = false
                    }
                    is Resource.Error -> {
                        loadingMore = false
                        mutablePaginationLoading.value = false
                        mutablePaginationError.value = state.message ?: "Halaman berikutnya gagal dimuat."
                    }
                    is Resource.Loading -> Unit
                }
            }
            } finally {
                if (generation == ownGeneration && loadingMore) {
                    loadingMore = false
                    mutablePaginationLoading.value = false
                }
            }
        }
    }

    fun retryLoadMore() {
        mutablePaginationError.value = null
        loadMore()
    }

    fun locations() = catalog.locations().asLiveData()
    fun car(id: String) = catalog.car(id).asLiveData()
    fun downloadAvatar() = authUseCase.downloadAvatar()
}
