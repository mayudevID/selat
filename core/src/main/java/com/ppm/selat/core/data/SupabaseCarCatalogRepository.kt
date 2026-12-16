package com.ppm.selat.core.data

import com.ppm.selat.core.domain.model.CarCatalogFilter
import com.ppm.selat.core.domain.model.CarCatalogItem
import com.ppm.selat.core.domain.model.CarCatalogPage
import com.ppm.selat.core.domain.model.CatalogCarImage
import com.ppm.selat.core.domain.model.CatalogManufacturer
import com.ppm.selat.core.domain.model.RentalLocation
import com.ppm.selat.core.domain.repository.ICarCatalogRepository
import com.ppm.selat.core.domain.result.AppError
import com.ppm.selat.core.domain.result.Resource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flow

/** SDK boundary kept small so repository behavior can be tested without a live client. */
interface CatalogRemoteDataSource {
    suspend fun manufacturers(): List<CatalogManufacturer>
    suspend fun searchManufacturers(likePattern: String, offset: Int, limit: Int): List<CatalogManufacturer>
    suspend fun vehicleTypes(offset: Int, limit: Int): List<String>
    suspend fun cars(
        filter: CarCatalogFilter,
        matchingManufacturerIds: List<String>,
        offset: Int,
        pageSize: Int,
    ): CatalogRemotePage
    suspend fun car(id: String): RemoteCatalogCar?
    suspend fun locations(): List<RentalLocation>
    fun publicImageUrl(path: String): String
}

data class CatalogRemotePage(val cars: List<RemoteCatalogCar>, val hasMore: Boolean)
data class RemoteCatalogCar(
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
    val images: List<RemoteCatalogImage>,
)
data class RemoteCatalogImage(
    val id: String,
    val storagePath: String,
    val sortOrder: Int,
    val isPrimary: Boolean,
    val isPublished: Boolean,
)

enum class CatalogRemoteFailure { NETWORK, TIMEOUT, UNAUTHORIZED, INVALID_DATA }
class CatalogRemoteException(val failure: CatalogRemoteFailure, cause: Throwable? = null) :
    Exception("Katalog remote request failed", cause)

class SupabaseCarCatalogRepository(
    private val remote: CatalogRemoteDataSource,
) : ICarCatalogRepository {
    override fun getManufacturers(): Flow<Resource<List<CatalogManufacturer>>> = catalogFlow {
        remote.manufacturers().also { rows -> rows.forEach { validateUuid(it.id) } }
    }

    override fun getVehicleTypes(): Flow<Resource<List<String>>> = catalogFlow {
        val values = linkedSetOf<String>()
        var offset = 0
        while (true) {
            val page = remote.vehicleTypes(offset, TYPE_PAGE_SIZE)
            values += page.map { it.trim().lowercase() }.filter(String::isNotEmpty)
            if (page.size < TYPE_PAGE_SIZE) break
            offset = Math.addExact(offset, page.size)
        }
        values.sorted()
    }

    override fun getCars(filter: CarCatalogFilter, offset: Int, pageSize: Int): Flow<Resource<CarCatalogPage>> = catalogFlow {
        require(offset >= 0 && pageSize in 1..MAX_PAGE_SIZE && offset <= Int.MAX_VALUE - pageSize) {
            "Kursor katalog tidak valid."
        }
        val manufacturerId = filter.manufacturerId?.let(::validateUuid)
        val query = filter.query.trim()
        val manufacturerIds = if (query.isEmpty()) emptyList() else findMatchingManufacturers(query)
        val normalizedFilter = filter.copy(
            query = query,
            manufacturerId = manufacturerId,
            vehicleType = filter.vehicleType?.trim()?.lowercase()?.takeIf(String::isNotEmpty),
        )
        val page = remote.cars(normalizedFilter, manufacturerIds, offset, pageSize)
        CarCatalogPage(page.cars.take(pageSize).map(::toDomain), if (page.hasMore) offset + pageSize else null)
    }

    override fun getCar(id: String): Flow<Resource<CarCatalogItem>> = catalogFlow {
        val validId = validateUuid(id)
        val row = remote.car(validId) ?: throw NoSuchElementException("Vehicle not found")
        toDomain(row)
    }

    override fun getRentalLocations(): Flow<Resource<List<RentalLocation>>> = catalogFlow {
        remote.locations()
    }

    private suspend fun findMatchingManufacturers(query: String): List<String> {
        val pattern = "%${escapeLike(query)}%"
        val ids = ArrayList<String>()
        var offset = 0
        while (offset < MAX_MANUFACTURER_SCAN) {
            val limit = minOf(MANUFACTURER_PAGE_SIZE, MAX_MANUFACTURER_SCAN - offset)
            val page = remote.searchManufacturers(pattern, offset, limit)
            page.forEach { validateUuid(it.id); ids += it.id.lowercase() }
            if (page.size < limit) return ids
            offset += page.size
        }
        if (remote.searchManufacturers(pattern, MAX_MANUFACTURER_SCAN, 1).isNotEmpty()) {
            throw CatalogRemoteException(CatalogRemoteFailure.INVALID_DATA)
        }
        return ids
    }

    private fun toDomain(row: RemoteCatalogCar): CarCatalogItem {
        val carId = validateUuid(row.id)
        validateUuid(row.manufacturer.id)
        if (row.name.isBlank() || row.vehicleType.isBlank() || row.seatingCapacity <= 0 || row.dailyRate < 0) {
            throw CatalogRemoteException(CatalogRemoteFailure.INVALID_DATA)
        }
        val ownedPrefix = "$carId/"
        val images = row.images.filter { image -> image.isPublished && image.storagePath.startsWith(ownedPrefix) }
        if (images.any { image ->
                !UUID_PATTERN.matches(image.id) || image.sortOrder < 0 || !isSafeImagePath(ownedPrefix, image.storagePath)
            }
        ) throw CatalogRemoteException(CatalogRemoteFailure.INVALID_DATA)
        val visible = images.sortedWith(compareBy<RemoteCatalogImage> { it.sortOrder }.thenBy { it.id })
            .map { CatalogCarImage(it.id.lowercase(), remote.publicImageUrl(it.storagePath), it.sortOrder, it.isPrimary) }
        return CarCatalogItem(
            id = carId,
            manufacturer = row.manufacturer.copy(id = row.manufacturer.id.lowercase()),
            name = row.name,
            vehicleType = row.vehicleType.trim().lowercase(),
            productionYear = row.productionYear,
            transmission = row.transmission,
            fuelType = row.fuelType,
            seatingCapacity = row.seatingCapacity,
            dailyRate = row.dailyRate,
            description = row.description,
            images = visible,
        )
    }

    private fun validateUuid(value: String): String {
        require(UUID_PATTERN.matches(value)) { "Identifier katalog tidak valid." }
        return value.lowercase()
    }

    private fun isSafeImagePath(ownerPrefix: String, path: String): Boolean {
        if (!path.startsWith(ownerPrefix)) return false
        val objectName = path.removePrefix(ownerPrefix)
        return objectName.isNotBlank() && objectName != "." && objectName != ".." &&
            '/' !in objectName && '\\' !in objectName &&
            objectName.none { it.isWhitespace() || it.isISOControl() }
    }

    private fun escapeLike(value: String): String =
        value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")

    private fun <T> catalogFlow(request: suspend () -> T): Flow<Resource<T>> = flow {
        emit(Resource.Loading())
        emit(Resource.Success(request()))
    }.catch { error ->
        if (error is CancellationException) throw error
        val appError = when {
            error is NoSuchElementException -> AppError.NotFound
            error is IllegalArgumentException -> AppError.Validation
            error is CatalogRemoteException -> when (error.failure) {
                CatalogRemoteFailure.NETWORK -> AppError.NetworkUnavailable
                CatalogRemoteFailure.TIMEOUT -> AppError.Timeout
                CatalogRemoteFailure.UNAUTHORIZED -> AppError.Unauthorized
                CatalogRemoteFailure.INVALID_DATA -> AppError.InvalidData
            }
            error is java.net.SocketTimeoutException || error is io.ktor.client.plugins.HttpRequestTimeoutException -> AppError.Timeout
            error is java.net.UnknownHostException || error is java.io.IOException -> AppError.NetworkUnavailable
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

    private companion object {
        const val TYPE_PAGE_SIZE = 500
        const val MAX_PAGE_SIZE = 50
        const val MANUFACTURER_PAGE_SIZE = 200
        const val MAX_MANUFACTURER_SCAN = 5_000
        val UUID_PATTERN = Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")
    }
}
