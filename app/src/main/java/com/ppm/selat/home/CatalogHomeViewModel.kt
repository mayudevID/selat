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
    private val mutableCars = MutableStateFlow<Resource<CarCatalogPage>>(Resource.Loading())
    val cars = mutableCars.asLiveData()
    private var request: Job? = null
    private var currentFilter = CarCatalogFilter()
    private var generation = 0
    private var nextOffset: Int? = null
    private var loadingMore = false

    fun loadManufacturers() = viewModelScope.launch {
        catalog.manufacturers().collect { mutableManufacturers.value = it }
    }

    fun search(filter: CarCatalogFilter, debounce: Boolean = true) {
        currentFilter = filter
        nextOffset = null
        loadingMore = false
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

    fun loadMore() {
        val offset = nextOffset ?: return
        if (loadingMore) return
        loadingMore = true
        val ownGeneration = generation
        request = viewModelScope.launch {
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
                    }
                    is Resource.Error -> { loadingMore = false; mutableCars.value = state }
                    is Resource.Loading -> Unit
                }
            }
        }
    }

    fun locations() = catalog.locations().asLiveData()
    fun car(id: String) = catalog.car(id).asLiveData()
    fun downloadAvatar() = authUseCase.downloadAvatar()
}
