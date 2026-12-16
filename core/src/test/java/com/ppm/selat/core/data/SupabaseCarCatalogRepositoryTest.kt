package com.ppm.selat.core.data

import com.ppm.selat.core.domain.model.CarCatalogFilter
import com.ppm.selat.core.domain.model.CatalogManufacturer
import com.ppm.selat.core.domain.model.RentalLocation
import com.ppm.selat.core.domain.result.AppError
import com.ppm.selat.core.domain.result.Resource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import java.net.SocketTimeoutException

class SupabaseCarCatalogRepositoryTest {
    private val manufacturer = CatalogManufacturer(MANUFACTURER_ID, "Toyota", "toyota")

    @Test fun `successful and empty catalog results are successful resources`() = runTest {
        val remote = FakeCatalogRemote().apply { page = CatalogRemotePage(listOf(remoteCar()), false) }
        val result = SupabaseCarCatalogRepository(remote).getCars(CarCatalogFilter(), 0, 20).toList().last()
        assertTrue(result is Resource.Success)
        assertEquals(listOf(CAR_ID), (result as Resource.Success).data?.items?.map { it.id })

        remote.page = CatalogRemotePage(emptyList(), false)
        val empty = SupabaseCarCatalogRepository(remote).getCars(CarCatalogFilter(), 0, 20).toList().last()
        assertTrue(empty is Resource.Success)
        assertTrue((empty as Resource.Success).data?.items.isNullOrEmpty())
    }

    @Test fun `detail retrieval maps matching vehicle and missing detail is not found`() = runTest {
        val remote = FakeCatalogRemote().apply { detail = remoteCar() }
        val repository = SupabaseCarCatalogRepository(remote)
        val found = repository.getCar(CAR_ID).toList().last()
        assertTrue(found is Resource.Success)
        assertEquals(CAR_ID, (found as Resource.Success).data?.id)

        remote.detail = null
        val missing = repository.getCar(CAR_ID).toList().last() as Resource.Error
        assertEquals(AppError.NotFound, missing.error)
    }

    @Test fun `repository maps network timeout authorization and invalid data safely`() = runTest {
        val remote = FakeCatalogRemote()
        val repository = SupabaseCarCatalogRepository(remote)
        val cases = listOf(
            SocketTimeoutException("private timeout detail") to AppError.Timeout,
            CatalogRemoteException(CatalogRemoteFailure.UNAUTHORIZED) to AppError.Unauthorized,
            CatalogRemoteException(CatalogRemoteFailure.NETWORK) to AppError.NetworkUnavailable,
            CatalogRemoteException(CatalogRemoteFailure.INVALID_DATA) to AppError.InvalidData,
        )
        for ((failure, expected) in cases) {
            remote.failure = failure
            val result = repository.getCars(CarCatalogFilter(), 0, 20).toList().last() as Resource.Error
            assertEquals(expected, result.error)
            assertFalse(result.message.orEmpty().contains("private timeout detail"))
        }
    }

    @Test fun `invalid UUIDs and invalid pagination are rejected before remote request`() = runTest {
        val remote = FakeCatalogRemote()
        val repository = SupabaseCarCatalogRepository(remote)
        val badId = repository.getCar("not-a-uuid").toList().last() as Resource.Error
        val badFilter = repository.getCars(CarCatalogFilter(manufacturerId = "bad"), 0, 20).toList().last() as Resource.Error
        val badPage = repository.getCars(CarCatalogFilter(), -1, 20).toList().last() as Resource.Error
        assertEquals(AppError.Validation, badId.error)
        assertEquals(AppError.Validation, badFilter.error)
        assertEquals(AppError.Validation, badPage.error)
        assertEquals(0, remote.carCalls)
        assertEquals(0, remote.carPageCalls)
    }

    @Test fun `manufacturer and vehicle type filters are combined and normalized`() = runTest {
        val remote = FakeCatalogRemote().apply {
            matchingManufacturers = listOf(manufacturer)
            page = CatalogRemotePage(emptyList(), false)
        }
        SupabaseCarCatalogRepository(remote).getCars(
            CarCatalogFilter("toy", MANUFACTURER_ID.uppercase(), " SUV "), 0, 20
        ).toList()
        assertEquals(listOf(MANUFACTURER_ID), remote.lastMatchingManufacturerIds)
        assertEquals(CarCatalogFilter("toy", MANUFACTURER_ID, "suv"), remote.lastFilter)
    }

    @Test fun `manufacturer search escapes metacharacters and scans complete result pages`() = runTest {
        val remote = FakeCatalogRemote().apply {
            matchingManufacturers = (0 until 450).map {
                manufacturer.copy(id = uuid(it + 10), name = "Brand $it")
            }
            page = CatalogRemotePage(emptyList(), false)
        }
        SupabaseCarCatalogRepository(remote).getCars(CarCatalogFilter("%_\\,()' 駅 🚗"), 0, 20).toList()
        assertEquals("%\\%\\_\\\\,()' 駅 🚗%", remote.searchPatterns.distinct().single())
        assertEquals(listOf(0, 200, 400), remote.searchOffsets)
        assertEquals(450, remote.lastMatchingManufacturerIds.size)
    }

    @Test fun `manufacturer scan fails closed at documented safety bound`() = runTest {
        val remote = FakeCatalogRemote().apply {
            manufacturerCount = 5_001
            page = CatalogRemotePage(emptyList(), false)
        }
        val result = SupabaseCarCatalogRepository(remote).getCars(CarCatalogFilter("brand"), 0, 20).toList().last() as Resource.Error
        assertEquals(AppError.InvalidData, result.error)
        assertEquals(5_001, remote.totalManufacturerRows)
        assertEquals(5_000, remote.searchOffsets.last())
    }

    @Test fun `pagination returns correct next offset only when another row exists`() = runTest {
        val remote = FakeCatalogRemote().apply {
            page = CatalogRemotePage(listOf(remoteCar(), remoteCar(id = SECOND_CAR_ID)), true)
        }
        val repository = SupabaseCarCatalogRepository(remote)
        val next = repository.getCars(CarCatalogFilter(), 40, 2).toList().last() as Resource.Success
        assertEquals(42, next.data?.nextOffset)
        assertEquals(2, next.data?.items?.size)
        remote.page = CatalogRemotePage(listOf(remoteCar()), false)
        val last = repository.getCars(CarCatalogFilter(), 42, 2).toList().last() as Resource.Success
        assertNull(last.data?.nextOffset)
    }

    @Test fun `published images are owner filtered and sorted deterministically`() = runTest {
        val result = SupabaseCarCatalogRepository(FakeCatalogRemote().apply {
            page = CatalogRemotePage(listOf(remoteCar(images = listOf(
                image(21, 1, true), image(20, 1, false), image(30, 0, true),
                image(40, 2, false, published = false),
                RemoteCatalogImage(uuid(50), "${SECOND_CAR_ID}/${uuid(50)}.png", 0, true, true),
            ))), false)
        }).getCars(CarCatalogFilter(), 0, 20).toList().last() as Resource.Success
        assertEquals(listOf(uuid(30), uuid(20), uuid(21)), result.data?.items?.single()?.images?.map { it.id })
    }

    @Test fun `long daily rate nullable specifications and empty gallery survive mapping`() = runTest {
        val rate = Int.MAX_VALUE.toLong() + 1
        val remote = FakeCatalogRemote().apply {
            page = CatalogRemotePage(listOf(remoteCar(dailyRate = rate, images = emptyList())), false)
        }
        val item = (SupabaseCarCatalogRepository(remote).getCars(CarCatalogFilter(), 0, 20).toList().last() as Resource.Success).data!!.items.single()
        assertEquals(rate, item.dailyRate)
        assertNull(item.productionYear)
        assertNull(item.transmission)
        assertNull(item.fuelType)
        assertNull(item.description)
        assertTrue(item.images.isEmpty())
    }

    @Test fun `invalid published image metadata maps to invalid data`() = runTest {
        val remote = FakeCatalogRemote().apply {
            page = CatalogRemotePage(listOf(remoteCar(images = listOf(
                RemoteCatalogImage("bad-id", "$CAR_ID/bad.png", -1, true, true)
            ))), false)
        }
        val result = SupabaseCarCatalogRepository(remote).getCars(CarCatalogFilter(), 0, 20).toList().last() as Resource.Error
        assertEquals(AppError.InvalidData, result.error)
    }

    @Test fun `image path traversal and nested object paths are rejected`() = runTest {
        for (path in listOf("$CAR_ID/../another-car/image.png", "$CAR_ID/nested/image.png", "$CAR_ID/\\private.png")) {
            val remote = FakeCatalogRemote().apply {
                page = CatalogRemotePage(listOf(remoteCar(images = listOf(
                    RemoteCatalogImage(uuid(51), path, 0, true, true)
                ))), false)
            }
            val result = SupabaseCarCatalogRepository(remote).getCars(CarCatalogFilter(), 0, 20).toList().last() as Resource.Error
            assertEquals(AppError.InvalidData, result.error)
        }
    }

    @Test fun `cancellation is propagated to caller`() = runTest {
        val remote = FakeCatalogRemote().apply { failure = CancellationException("cancel") }
        try {
            SupabaseCarCatalogRepository(remote).getCars(CarCatalogFilter(), 0, 20).toList()
            fail("Expected cancellation")
        } catch (_: CancellationException) {
            // Expected. Cancellation must never be converted to a Resource.Error.
        }
    }

    private fun remoteCar(
        id: String = CAR_ID,
        dailyRate: Long = 42_000,
        images: List<RemoteCatalogImage> = emptyList(),
    ) = RemoteCatalogCar(id, manufacturer, "Avanza", "suv", null, null, null, 7, dailyRate, null, images)

    private fun image(id: Int, order: Int, primary: Boolean, published: Boolean = true) =
        RemoteCatalogImage(uuid(id), "$CAR_ID/${uuid(id)}.png", order, primary, published)

    private class FakeCatalogRemote : CatalogRemoteDataSource {
        var failure: Exception? = null
        var page = CatalogRemotePage(emptyList(), false)
        var detail: RemoteCatalogCar? = null
        var matchingManufacturers: List<CatalogManufacturer> = emptyList()
        var manufacturerCount = 0
        var lastFilter: CarCatalogFilter? = null
        var lastMatchingManufacturerIds = emptyList<String>()
        var searchPatterns = mutableListOf<String>()
        var searchOffsets = mutableListOf<Int>()
        var totalManufacturerRows = 0
        var carCalls = 0
        var carPageCalls = 0

        private fun checkFailure() { failure?.let { throw it } }
        override suspend fun manufacturers(): List<CatalogManufacturer> { checkFailure(); return emptyList() }
        override suspend fun searchManufacturers(likePattern: String, offset: Int, limit: Int): List<CatalogManufacturer> {
            checkFailure()
            searchPatterns += likePattern
            searchOffsets += offset
            val rows = if (manufacturerCount > 0) {
                (offset until minOf(offset + limit, manufacturerCount)).map { CatalogManufacturer(uuid(it + 100), "Brand $it", "brand-$it") }
            } else matchingManufacturers.drop(offset).take(limit)
            totalManufacturerRows += rows.size
            return rows
        }
        override suspend fun vehicleTypes(offset: Int, limit: Int): List<String> { checkFailure(); return emptyList() }
        override suspend fun cars(filter: CarCatalogFilter, matchingManufacturerIds: List<String>, offset: Int, pageSize: Int): CatalogRemotePage {
            checkFailure()
            carPageCalls++
            lastFilter = filter
            lastMatchingManufacturerIds = matchingManufacturerIds
            return page
        }
        override suspend fun car(id: String): RemoteCatalogCar? { checkFailure(); carCalls++; return detail }
        override suspend fun locations(): List<RentalLocation> { checkFailure(); return emptyList() }
        override fun publicImageUrl(path: String): String = "https://local.test/$path"
    }

    companion object {
        const val MANUFACTURER_ID = "20000000-0000-4000-8000-000000000001"
        const val CAR_ID = "30000000-0000-4000-8000-000000000001"
        const val SECOND_CAR_ID = "30000000-0000-4000-8000-000000000002"
        fun uuid(number: Int) = "40000000-0000-4000-8000-${number.toString().padStart(12, '0')}"
    }
}
