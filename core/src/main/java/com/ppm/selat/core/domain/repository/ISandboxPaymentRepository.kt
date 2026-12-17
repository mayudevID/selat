package com.ppm.selat.core.domain.repository

import com.ppm.selat.core.domain.model.*

interface ISandboxPaymentRepository {
    suspend fun prepare(owner: String, bookingId: String): SandboxPaymentResult<PreparedSandboxPayment>
    suspend fun list(owner: String, bookingId: String): SandboxPaymentResult<List<SandboxPaymentAttempt>>
    suspend fun verify(owner: String, bookingId: String, paymentId: String): SandboxPaymentResult<VerifiedSandboxPayment>
}
