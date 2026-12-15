package com.ppm.selat.core.domain.result

/** Result state shared by use cases and presentation; it has no transport dependency. */
sealed class Resource<T>(val data: T? = null, val message: String? = null) {
    class Success<T>(data: T) : Resource<T>(data)
    class Loading<T>(data: T? = null) : Resource<T>(data)
    class Error<T>(
        message: String,
        data: T? = null,
        val error: AppError = AppError.Unknown,
    ) : Resource<T>(data, message)
}
