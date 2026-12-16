package com.ppm.selat.core.domain.repository

import com.ppm.selat.core.domain.model.CarCatalogFilter
import com.ppm.selat.core.domain.model.CarCatalogItem
import com.ppm.selat.core.domain.model.CarCatalogPage
import com.ppm.selat.core.domain.model.CatalogManufacturer
import com.ppm.selat.core.domain.model.RentalLocation
import com.ppm.selat.core.domain.result.Resource
import kotlinx.coroutines.flow.Flow

interface ICarCatalogRepository {
    fun getManufacturers(): Flow<Resource<List<CatalogManufacturer>>>
    fun getVehicleTypes(): Flow<Resource<List<String>>>
    fun getCars(filter: CarCatalogFilter, offset: Int = 0, pageSize: Int = 20): Flow<Resource<CarCatalogPage>>
    fun getCar(id: String): Flow<Resource<CarCatalogItem>>
    fun getRentalLocations(): Flow<Resource<List<RentalLocation>>>
}
