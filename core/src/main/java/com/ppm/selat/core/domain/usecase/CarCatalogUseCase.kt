package com.ppm.selat.core.domain.usecase

import com.ppm.selat.core.domain.model.CarCatalogFilter
import com.ppm.selat.core.domain.repository.ICarCatalogRepository

class CarCatalogUseCase(private val repository: ICarCatalogRepository) {
    fun manufacturers() = repository.getManufacturers()
    fun vehicleTypes() = repository.getVehicleTypes()
    fun cars(filter: CarCatalogFilter, offset: Int = 0, pageSize: Int = 20) = repository.getCars(filter, offset, pageSize)
    fun car(id: String) = repository.getCar(id)
    fun locations() = repository.getRentalLocations()
}
