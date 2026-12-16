package com.ppm.selat.core.data

import com.ppm.selat.core.domain.model.CarCatalogFilter
import com.ppm.selat.core.domain.model.CatalogManufacturer
import com.ppm.selat.core.domain.model.RentalLocation
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.exceptions.RestException
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.query.Columns
import io.github.jan.supabase.postgrest.query.Order
import io.github.jan.supabase.storage.storage
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.client.plugins.ServerResponseException
import io.github.jan.supabase.exceptions.HttpRequestException
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** All Supabase table names, PostgREST filters, ranges and image URL construction live here. */
class SupabaseCatalogRemoteDataSource(private val client: SupabaseClient) : CatalogRemoteDataSource {
    override suspend fun manufacturers(): List<CatalogManufacturer> = request {
        client.from("manufacturers").select {
            filter { eq("is_active", true) }
            order("name", Order.ASCENDING)
            order("id", Order.ASCENDING)
        }.decodeList<ManufacturerRow>().map { it.toDomain() }
    }

    override suspend fun searchManufacturers(likePattern: String, offset: Int, limit: Int): List<CatalogManufacturer> = request {
        client.from("manufacturers").select(Columns.raw("id,name,slug")) {
            filter { eq("is_active", true); ilike("name", likePattern) }
            order("id", Order.ASCENDING)
            range(offset.toLong(), (offset + limit - 1).toLong())
        }.decodeList<ManufacturerRow>().map { it.toDomain() }
    }

    override suspend fun vehicleTypes(offset: Int, limit: Int): List<String> = request {
        client.from("cars").select(Columns.raw("vehicle_type")) {
            filter { eq("is_active", true) }
            order("vehicle_type", Order.ASCENDING)
            order("id", Order.ASCENDING)
            range(offset.toLong(), (offset + limit - 1).toLong())
        }.decodeList<VehicleTypeRow>().map { it.vehicleType }
    }

    override suspend fun cars(
        filter: CarCatalogFilter,
        matchingManufacturerIds: List<String>,
        offset: Int,
        pageSize: Int,
    ): CatalogRemotePage = request {
        val likePattern = "%${escapeLike(filter.query)}%"
        val rows = client.from("cars").select(
            Columns.raw("id,name,vehicle_type,production_year,transmission,fuel_type,seating_capacity,daily_rate,description,manufacturer:manufacturers!inner(id,name,slug),images:car_images(id,storage_path,sort_order,is_primary,is_published)")
        ) {
            filter {
                eq("is_active", true)
                if (filter.query.isNotEmpty() && matchingManufacturerIds.isNotEmpty()) or {
                    ilike("name", likePattern)
                    isIn("manufacturer_id", matchingManufacturerIds)
                } else if (filter.query.isNotEmpty()) ilike("name", likePattern)
                filter.manufacturerId?.let { eq("manufacturer_id", it) }
                filter.vehicleType?.trim()?.takeIf(String::isNotEmpty)?.let { eq("vehicle_type", it.lowercase()) }
            }
            order("name", Order.ASCENDING)
            order("id", Order.ASCENDING)
            range(offset.toLong(), (offset + pageSize).toLong())
        }.decodeList<CarRow>()
        CatalogRemotePage(rows.map { it.toDomain() }, rows.size > pageSize)
    }

    override suspend fun car(id: String): RemoteCatalogCar? = request {
        client.from("cars").select(
            Columns.raw("id,name,vehicle_type,production_year,transmission,fuel_type,seating_capacity,daily_rate,description,manufacturer:manufacturers!inner(id,name,slug),images:car_images(id,storage_path,sort_order,is_primary,is_published)")
        ) {
            filter { eq("id", id); eq("is_active", true) }
            limit(1)
        }.decodeSingleOrNull<CarRow>()?.toDomain()
    }

    override suspend fun locations(): List<RentalLocation> = request {
        client.from("rental_locations").select {
            filter { eq("is_active", true) }
            order("name", Order.ASCENDING)
            order("id", Order.ASCENDING)
        }.decodeList<LocationRow>().map {
            RentalLocation(it.id, it.name, it.address, it.city, it.province, it.latitude, it.longitude)
        }
    }

    override fun publicImageUrl(path: String): String = client.storage.from("car-images").publicUrl(path)

    private suspend fun <T> request(block: suspend () -> T): T = try {
        block()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        val failure = when {
            error is HttpRequestTimeoutException || error is java.net.SocketTimeoutException -> CatalogRemoteFailure.TIMEOUT
            error is RestException && error.statusCode in 401..403 -> CatalogRemoteFailure.UNAUTHORIZED
            error is RestException && error.statusCode >= 500 -> CatalogRemoteFailure.NETWORK
            error is HttpRequestException || error is ServerResponseException || error is java.net.UnknownHostException || error is java.io.IOException -> CatalogRemoteFailure.NETWORK
            error is kotlinx.serialization.SerializationException -> CatalogRemoteFailure.INVALID_DATA
            else -> CatalogRemoteFailure.INVALID_DATA
        }
        throw CatalogRemoteException(failure, error)
    }

    private fun escapeLike(value: String): String =
        value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")

    @Serializable private data class ManufacturerRow(val id: String, val name: String, val slug: String) {
        fun toDomain() = CatalogManufacturer(id, name, slug)
    }
    @Serializable private data class VehicleTypeRow(@SerialName("vehicle_type") val vehicleType: String)
    @Serializable private data class LocationRow(
        val id: String, val name: String, val address: String, val city: String, val province: String,
        val latitude: Double? = null, val longitude: Double? = null,
    )
    @Serializable private data class CarRow(
        val id: String,
        val name: String,
        @SerialName("vehicle_type") val vehicleType: String,
        @SerialName("production_year") val productionYear: Int? = null,
        val transmission: String? = null,
        @SerialName("fuel_type") val fuelType: String? = null,
        @SerialName("seating_capacity") val seatingCapacity: Int,
        @SerialName("daily_rate") val dailyRate: Long,
        val description: String? = null,
        val manufacturer: ManufacturerRow,
        val images: List<CarImageRow> = emptyList(),
    ) {
        fun toDomain() = RemoteCatalogCar(
            id, manufacturer.toDomain(), name, vehicleType, productionYear, transmission, fuelType,
            seatingCapacity, dailyRate, description,
            images.map { RemoteCatalogImage(it.id, it.storagePath, it.sortOrder, it.isPrimary, it.isPublished) },
        )
    }
    @Serializable private data class CarImageRow(
        val id: String,
        @SerialName("storage_path") val storagePath: String,
        @SerialName("sort_order") val sortOrder: Int,
        @SerialName("is_primary") val isPrimary: Boolean,
        @SerialName("is_published") val isPublished: Boolean,
    )
}
