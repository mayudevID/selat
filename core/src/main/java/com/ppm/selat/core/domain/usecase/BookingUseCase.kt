package com.ppm.selat.core.domain.usecase

import com.ppm.selat.core.domain.model.*
import com.ppm.selat.core.domain.repository.IBookingRepository

class BookingUseCase(private val repository: IBookingRepository) {
    suspend fun locations(owner: String, carId: String) = repository.locations(owner, carId)
    suspend fun availability(owner: String, period: RentalPeriod) = repository.availability(owner, period)
    suspend fun quote(owner: String, period: RentalPeriod) = repository.quote(owner, period)
    suspend fun create(owner: String, attempt: BookingAttempt) = repository.create(owner, attempt)
    suspend fun history(owner: String, limit: Int, offset: Int) = repository.history(owner, limit, offset)
    suspend fun detail(owner: String, id: String) = repository.detail(owner, id)
    suspend fun cancel(owner: String, id: String) = repository.cancel(owner, id)
    suspend fun lifecycle(owner: String, ids: List<String>) = repository.lifecycle(owner, ids)
}
