package com.ppm.selat.detail_car

import java.util.Locale

/** Presentation labels for catalog specification codes; database values stay unchanged. */
internal object VehicleSpecificationLabels {
    fun transmission(value: String?): String = when (value.normalized()) {
        "automatic" -> "Otomatis"
        "manual" -> "Manual"
        "cvt" -> "CVT"
        "other" -> "Lainnya"
        else -> fallback(value)
    }

    fun fuelType(value: String?): String = when (value.normalized()) {
        "gasoline" -> "Bensin"
        "diesel" -> "Diesel"
        "hybrid" -> "Hibrida"
        "electric" -> "Listrik"
        "other" -> "Lainnya"
        else -> fallback(value)
    }

    private fun String?.normalized(): String = orEmpty().trim().lowercase(Locale.ROOT)

    private fun fallback(value: String?): String =
        value.orEmpty().trim().replaceFirstChar { it.titlecase(Locale.ROOT) }
}
