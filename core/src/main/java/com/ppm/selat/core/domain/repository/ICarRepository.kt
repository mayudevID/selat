package com.ppm.selat.core.domain.repository

import com.ppm.selat.core.domain.model.Manufacturer
import com.ppm.selat.core.domain.model.TypeCar
import com.ppm.selat.core.domain.result.Resource
import com.ppm.selat.core.domain.model.Car
import kotlinx.coroutines.flow.Flow

interface ICarRepository {
    fun getAllCars() : Flow<Resource<List<Car>>>
    fun getCarDataByParams(manufacturer: Manufacturer, typeCar: TypeCar) : Flow<Resource<List<Car>>>
    fun getAvailableCar(carId: String) : Flow<Resource<Int>>
    fun getSingleDataCar(id: String) : Flow<Resource<Car>>
    fun getCarBySearch(carName: String) : Flow<Resource<List<Car>>>
}
