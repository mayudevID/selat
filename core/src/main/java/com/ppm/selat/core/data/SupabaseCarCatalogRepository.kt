package com.ppm.selat.core.data

import com.ppm.selat.core.domain.model.*
import com.ppm.selat.core.domain.repository.ICarCatalogRepository
import com.ppm.selat.core.domain.result.AppError
import com.ppm.selat.core.domain.result.Resource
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
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

class SupabaseCarCatalogRepository(private val client: SupabaseClient) : ICarCatalogRepository {
    override fun getManufacturers(): Flow<Resource<List<CatalogManufacturer>>> = catalogFlow {
        val rows = client.from("manufacturers").select {
            filter { eq("is_active", true) }
            order("name", Order.ASCENDING)
            order("id", Order.ASCENDING)
        }.decodeList<ManufacturerRow>()
        rows.map { CatalogManufacturer(it.id.uuid(), it.name, it.slug) }
    }

    override fun getVehicleTypes(): Flow<Resource<List<String>>> = catalogFlow {
        // Read only the public active catalog; use bounded pages so this option list
        // does not depend on the current search, filters, or visible car page.
        val values = mutableSetOf<String>()
        var offset = 0L
        val pageSize = 500L
        while (true) {
            val page = client.from("cars").select(Columns.raw("vehicle_type")) {
                filter { eq("is_active", true) }
                order("vehicle_type", Order.ASCENDING)
                order("id", Order.ASCENDING)
                range(offset, offset + pageSize - 1)
            }.decodeList<VehicleTypeRow>()
            values += page.map { it.vehicle_type.trim().lowercase() }.filter(String::isNotEmpty)
            if (page.size.toLong() < pageSize) break
            offset += pageSize
        }
        values.sorted()
    }

    override fun getCars(filter: CarCatalogFilter, offset: Int, pageSize: Int): Flow<Resource<CarCatalogPage>> = catalogFlow {
        require(offset >= 0 && pageSize in 1..50) { "Kursor katalog tidak valid." }
        val normalizedQuery = filter.query.trim()
        val likePattern = "%${escapeLike(normalizedQuery)}%"
        // PostgREST cannot OR a root-table field with a related-table field. Resolve
        // matching active manufacturer UUIDs, then use a typed OR on cars columns.
        val matchingManufacturerIds = if (normalizedQuery.isEmpty()) emptyList() else {
            val ids = mutableListOf<String>()
            var offset = 0L
            val pageSize = 200L
            while (true) {
                val page = client.from("manufacturers").select(Columns.raw("id")) {
                    filter { eq("is_active", true); ilike("name", likePattern) }
                    order("id", Order.ASCENDING)
                    range(offset, offset + pageSize - 1)
                }.decodeList<IdRow>()
                ids += page.map { it.id.uuid() }
                if (page.size.toLong() < pageSize) break
                offset += pageSize
                if (offset >= MAX_MANUFACTURER_SCAN) {
                    val hasMore = client.from("manufacturers").select(Columns.raw("id")) {
                        filter { eq("is_active", true); ilike("name", likePattern) }
                        order("id", Order.ASCENDING)
                        range(offset, offset)
                    }.decodeList<IdRow>().isNotEmpty()
                    if (hasMore) throw IllegalStateException("Catalog manufacturer search exceeded its safety bound.")
                    break
                }
            }
            ids
        }
        val rows = client.from("cars").select(
            Columns.raw("id,name,vehicle_type,production_year,transmission,fuel_type,seating_capacity,daily_rate,description,manufacturer:manufacturers!inner(id,name,slug),images:car_images(id,storage_path,sort_order,is_primary,is_published)")
        ) {
            filter {
                eq("is_active", true)
                if (normalizedQuery.isNotEmpty() && matchingManufacturerIds.isNotEmpty()) or {
                    ilike("name", likePattern)
                    isIn("manufacturer_id", matchingManufacturerIds)
                } else if (normalizedQuery.isNotEmpty()) ilike("name", likePattern)
                filter.manufacturerId?.let { eq("manufacturer_id", it.uuid()) }
                filter.vehicleType?.trim()?.takeIf(String::isNotEmpty)?.let { eq("vehicle_type", it.lowercase()) }
            }
            order("name", Order.ASCENDING)
            order("id", Order.ASCENDING)
            range(offset.toLong(), (offset + pageSize).toLong())
        }.decodeList<CarRow>()
        val items = rows.map { it.toDomain(client) }
        CarCatalogPage(items, if (items.size > pageSize) offset + pageSize else null).let { page ->
            // The extra row detects a next page; it is never exposed to the caller.
            page.copy(items = page.items.take(pageSize))
        }
    }

    override fun getCar(id: String): Flow<Resource<CarCatalogItem>> = catalogFlow {
        val validId = id.uuid()
        val row = client.from("cars").select(
            Columns.raw("id,name,vehicle_type,production_year,transmission,fuel_type,seating_capacity,daily_rate,description,manufacturer:manufacturers!inner(id,name,slug),images:car_images(id,storage_path,sort_order,is_primary,is_published)")
        ) {
            filter { eq("id", validId); eq("is_active", true) }
            limit(1)
        }.decodeSingleOrNull<CarRow>() ?: throw NoSuchElementException("Kendaraan tidak ditemukan.")
        row.toDomain(client)
    }

    override fun getRentalLocations(): Flow<Resource<List<RentalLocation>>> = catalogFlow {
        client.from("rental_locations").select {
            filter { eq("is_active", true) }
            order("name", Order.ASCENDING)
            order("id", Order.ASCENDING)
        }.decodeList<LocationRow>().map {
            RentalLocation(it.id.uuid(), it.name, it.address, it.city, it.province, it.latitude, it.longitude)
        }
    }

    private fun <T> catalogFlow(request: suspend () -> T): Flow<Resource<T>> = flow {
        emit(Resource.Loading())
        emit(Resource.Success(request()))
    }.catch { error ->
        if (error is CancellationException) throw error
        val appError = when {
            error is NoSuchElementException -> AppError.NotFound
            error is IllegalArgumentException -> AppError.Validation
            error is HttpRequestTimeoutException -> AppError.Timeout
            error is RestException && error.statusCode == 401 -> AppError.Unauthorized
            error is HttpRequestException || error is ServerResponseException -> AppError.NetworkUnavailable
            error is kotlinx.serialization.SerializationException -> AppError.InvalidData
            else -> AppError.Unknown
        }
        val message = when (appError) {
            AppError.NotFound -> "Kendaraan tidak ditemukan."
            AppError.Validation -> "Permintaan katalog tidak valid."
            AppError.Timeout -> "Katalog terlalu lama merespons. Coba lagi."
            AppError.NetworkUnavailable -> "Katalog tidak dapat dijangkau. Periksa koneksi lalu coba lagi."
            AppError.Unauthorized -> "Sesi perlu diperbarui sebelum katalog dapat dimuat."
            AppError.InvalidData -> "Data katalog tidak dapat dibaca."
            else -> "Katalog belum dapat dimuat. Coba lagi."
        }
        emit(Resource.Error(message, error = appError))
    }

    private fun String.uuid(): String {
        require(UUID_PATTERN.matches(this)) { "Identifier katalog tidak valid." }
        return lowercase()
    }

    /** Escape PostgREST LIKE metacharacters. SDK encodes the value as a query parameter. */
    private fun escapeLike(value: String) = value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")

    private suspend fun CarRow.toDomain(client: SupabaseClient): CarCatalogItem {
        val ownedPrefix = "${id.uuid()}/"
        val visibleImages = images.filter { it.is_published && it.storage_path.startsWith(ownedPrefix) }
            .sortedWith(compareBy<CarImageRow> { it.sort_order }.thenBy { it.id })
            .map { image ->
                CatalogCarImage(image.id.uuid(), client.storage.from("car-images").publicUrl(image.storage_path), image.sort_order, image.is_primary)
            }
        return CarCatalogItem(
            id.uuid(), CatalogManufacturer(manufacturer.id.uuid(), manufacturer.name, manufacturer.slug), name,
            vehicle_type.trim().lowercase(), production_year, transmission, fuel_type, seating_capacity,
            daily_rate, description, visibleImages
        )
    }

    @Serializable private data class ManufacturerRow(val id: String, val name: String, val slug: String)
    @Serializable private data class IdRow(val id: String)
    @Serializable private data class VehicleTypeRow(@SerialName("vehicle_type") val vehicle_type: String)
    @Serializable private data class LocationRow(
        val id: String, val name: String, val address: String, val city: String, val province: String,
        val latitude: Double? = null, val longitude: Double? = null,
    )
    @Serializable private data class CarRow(
        val id: String, val name: String, @SerialName("vehicle_type") val vehicle_type: String,
        @SerialName("production_year") val production_year: Int? = null, val transmission: String? = null,
        @SerialName("fuel_type") val fuel_type: String? = null,
        @SerialName("seating_capacity") val seating_capacity: Int,
        @SerialName("daily_rate") val daily_rate: Long, val description: String? = null,
        val manufacturer: ManufacturerRow, val images: List<CarImageRow> = emptyList(),
    )
    @Serializable private data class CarImageRow(
        val id: String, @SerialName("storage_path") val storage_path: String,
        @SerialName("sort_order") val sort_order: Int, @SerialName("is_primary") val is_primary: Boolean,
        @SerialName("is_published") val is_published: Boolean,
    )

    private companion object {
        const val MAX_MANUFACTURER_SCAN = 5_000L
        val UUID_PATTERN = Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")
    }
}
