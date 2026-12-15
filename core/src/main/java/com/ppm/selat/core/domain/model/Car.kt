package com.ppm.selat.core.domain.model

data class Car(
    val id: String,
    val latLng: List<Double>,
    val carImage: CarImage,
    val carManufacturer: String,
    val carBrand: String,
    val typeCar: String,
    val price: Int,
    val spec: Spec,
    val rating: Double,
    val yearProduction: Int,
    val available: Int,
    val location: String,
)

data class CarImage(
    val primaryPhoto : String,
    val sidePhoto : String,
)

data class Spec(
    val a : String,
    val b : String,
    val c : String,
)
