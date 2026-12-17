package com.ppm.selat.core.domain.usecase

import com.ppm.selat.core.domain.repository.ISandboxPaymentRepository

class SandboxPaymentUseCase(private val repository: ISandboxPaymentRepository) {
    suspend fun prepare(owner: String, bookingId: String) = repository.prepare(owner, bookingId)
    suspend fun list(owner: String, bookingId: String) = repository.list(owner, bookingId)
    suspend fun verify(owner: String, bookingId: String, paymentId: String) = repository.verify(owner, bookingId, paymentId)
}
