package com.ppm.selat.core.domain.result

sealed interface AppError {
    data object Unauthorized : AppError
    data object InvalidCredentials : AppError
    data object EmailNotVerified : AppError
    data object RateLimited : AppError
    data object NetworkUnavailable : AppError
    data object Timeout : AppError
    data object NotFound : AppError
    data object Validation : AppError
    data object Conflict : AppError
    data object StorageFailure : AppError
    data object ConfigurationError : AppError
    data object InvalidData : AppError
    data object Unknown : AppError
}
