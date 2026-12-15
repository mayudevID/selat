package com.ppm.selat.core.domain.result

sealed interface AppError {
    data object Unauthorized : AppError
    data object NetworkUnavailable : AppError
    data object Timeout : AppError
    data object NotFound : AppError
    data object Validation : AppError
    data object Conflict : AppError
    data object InvalidData : AppError
    data object Unknown : AppError
}
