package com.ppm.selat.core.domain.repository

import com.ppm.selat.core.domain.model.*

interface IBookingRepository {
    suspend fun locations(owner: String, carId: String): BookingResult<List<BookingLocation>>
    suspend fun availability(owner: String, period: RentalPeriod): BookingResult<BookingAvailability>
    suspend fun quote(owner: String, period: RentalPeriod): BookingResult<BookingQuote>
    suspend fun create(owner: String, attempt: BookingAttempt): BookingResult<BookingReceipt>
    suspend fun history(owner: String, limit: Int, offset: Int): BookingResult<List<BookingRecord>>
    suspend fun detail(owner: String, id: String): BookingResult<BookingRecord>
    suspend fun cancel(owner: String, id: String): BookingResult<BookingReceipt>
    suspend fun lifecycle(owner: String, ids: List<String>): BookingResult<BookingLifecycleSnapshot>
}
