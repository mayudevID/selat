package com.ppm.selat.core.domain.model

/** Relational catalog data. Availability and physical fleet inventory are intentionally absent. */
data class CatalogManufacturer(val id: String, val name: String, val slug: String)

data class CatalogCarImage(val id: String, val publicUrl: String, val sortOrder: Int, val isPrimary: Boolean)

data class CarCatalogItem(
    val id: String,
    val manufacturer: CatalogManufacturer,
    val name: String,
    val vehicleType: String,
    val productionYear: Int?,
    val transmission: String?,
    val fuelType: String?,
    val seatingCapacity: Int,
    val dailyRate: Long,
    val description: String?,
    val images: List<CatalogCarImage>,
) {
    val primaryImage: CatalogCarImage? get() = images.firstOrNull { it.isPrimary } ?: images.firstOrNull()
}

data class RentalLocation(
    val id: String,
    val name: String,
    val address: String,
    val city: String,
    val province: String,
    val latitude: Double?,
    val longitude: Double?,
)

data class CarCatalogFilter(val query: String = "", val manufacturerId: String? = null, val vehicleType: String? = null)
data class CarCatalogPage(val items: List<CarCatalogItem>, val nextOffset: Int?)
